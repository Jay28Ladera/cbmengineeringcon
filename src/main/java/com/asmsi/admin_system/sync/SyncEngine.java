package com.asmsi.admin_system.sync;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.postgresql.PGConnection;
import org.postgresql.copy.CopyIn;
import org.postgresql.copy.CopyOut;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.Scheduled;

import javax.sql.DataSource;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Two-way sync between the office server's PostgreSQL ("local") and the website's Neon database ("cloud"), for every
 * table. Runs only on the office server (sync.enabled=true); the website needs no setting. Same design as the SMS
 * Girlstown portal, with extra protection for accounting records.
 *
 *  - Every table on both sides has one trigger (sync_capture_change) that writes each insert, update and delete into
 *    that side's sync_change_log. Writes made by this engine carry app.sync_origin, which the trigger ignores, so
 *    changes never echo back and forth.
 *  - A row is identified by its primary key, the same on both sides. New rows never clash: local hands out odd ids,
 *    the cloud even ids. Document numbers differ too: the office server's start with L (see {@link SyncSite}).
 *  - The very first time, the local database must have no user accounts. It becomes an exact copy of the cloud; the
 *    cloud's records are not touched. Until that copy is complete the portal stays closed on the office server.
 *  - At every later start, behind a loading screen (SyncGateFilter): the queued changes are exchanged, then every table
 *    is compared row by row and repaired. After that the queues are exchanged every few seconds.
 *  - When the same record was changed on both sides before they could sync, LOCAL WINS. The cloud's version is first
 *    copied into the cloud's sync_conflict_backup. Quantities on hand and customer balances are the exception: what each
 *    side added or took out is added up, so a sale on the website and one in the office both count.
 *  - Two different records with the same unique value (e.g. the same item code typed on both sides) are never deleted:
 *    both stay where they are and are reported in Admin > Settings > System.
 */
public class SyncEngine {

    private static final Logger log = LoggerFactory.getLogger(SyncEngine.class);

    /** app.sync_origin values: the capture trigger skips writes tagged with these. */
    private static final String INTO_CLOUD = "LOCAL_SYNC";
    private static final String INTO_LOCAL = "CLOUD_SYNC";

    private static final Set<String> NEVER_SYNC = Set.of(
            "sync_change_log", "sync_conflict_backup", "sync_state", "sync_merged", "flyway_schema_history");

    /** Lists each side fills in by itself and nothing refers to by id: a double is one record, so it can be merged. */
    private static final Set<String> MERGE_DOUBLES = Set.of("hr_holiday", "sys_number_seed");

    /**
     * Running figures: when both sides changed one, the changes are added up instead of one side winning.
     * The trigger function in createSyncTables names the same tables.
     */
    private static final Map<String, List<String>> COUNTERS = Map.of(
            "pos_stock", List.of("on_hand"),
            "pos_customer", List.of("balance"),
            "inv_material", List.of("on_hand"),
            "inv_batch", List.of("qty_in", "qty_left"));

    private static final String USERS_TABLE = "accounts";
    private static final String CAPTURE_TRIGGER = "trg_sync_capture";

    private static final int CHANGE_BATCH = 500;
    private static final int ROW_BATCH = 300;
    private static final int KEY_CHUNK = 1000;
    private static final int MAX_RETRIES = 10;
    private static final int DRAIN_ROUNDS_AT_STARTUP = 400;
    private static final int DRAIN_ROUNDS_PER_TICK = 5;
    private static final long RETRY_BOOTSTRAP_MS = 60_000;
    private static final long PURGE_EVERY_MS = 60 * 60_000;
    /** How often to look for tables a newer version created on both databases. */
    private static final long SCHEMA_CHECK_EVERY_MS = 5 * 60_000;
    private static final int KEEP_SYNCED_LOG_DAYS = 30;

    private final DataSource localDataSource;
    private final DataSource cloudDataSource;
    private final String cloudUrl;
    private final ObjectMapper objectMapper;
    private final SyncStatus status;
    private final Consumer<Set<String>> receivedTables;
    private final boolean replaceOfficeServer;
    private final ReentrantLock lock = new ReentrantLock();

    /** Tables present on both sides, parents before children. */
    private volatile Map<String, SyncTable> tables = Map.of();
    private volatile boolean bootstrapped;
    private volatile long nextBootstrapAt;
    private volatile long nextPurgeAt;
    private volatile long nextSchemaCheckAt;
    /** Rows the last full check could not copy. */
    private int uncopiedRows;
    /** Local tables that received rows in this round. */
    private final Set<String> received = new HashSet<>();

    /**
     * @param receivedTables      told which local tables got rows from the cloud, so what is kept in memory is read again
     * @param replaceOfficeServer allow this server to take over from another office server
     */
    public SyncEngine(DataSource localDataSource, DataSource cloudDataSource, String cloudUrl, ObjectMapper objectMapper,
                      SyncStatus status, Consumer<Set<String>> receivedTables, boolean replaceOfficeServer) {
        this.localDataSource = localDataSource;
        this.cloudDataSource = cloudDataSource;
        this.cloudUrl = cloudUrl;
        this.objectMapper = objectMapper;
        this.status = status;
        this.receivedTables = receivedTables;
        this.replaceOfficeServer = replaceOfficeServer;
    }

    /** The settings or databases don't fit together: nothing was changed, and a person has to fix it. */
    public static class SetupException extends RuntimeException {
        public SetupException(String message) { super(message); }
    }


    // =========================================================
    // STARTUP: full sync before anyone can use the system
    // =========================================================

    /** Last of the start-up tasks, so the lists they fill in are there before the comparison. */
    @EventListener(ApplicationReadyEvent.class)
    @Order(Ordered.LOWEST_PRECEDENCE)
    public void startOnReady() {
        Thread worker = new Thread(this::syncNow, "sync-startup");
        worker.setDaemon(true);
        worker.start();
    }

    /** One full sync, or one exchange of queued changes when the full sync is done. Also what the schedule runs. */
    @Scheduled(fixedDelayString = "${sync.interval-ms:10000}", initialDelay = 20_000)
    public void syncNow() {
        if (!lock.tryLock()) {
            return;
        }
        try {
            if (bootstrapped) {
                exchange();
            } else if (System.currentTimeMillis() >= nextBootstrapAt && !bootstrap()) {
                nextBootstrapAt = System.currentTimeMillis() + RETRY_BOOTSTRAP_MS;
            }
        } catch (Throwable t) {
            log.error("SYNC: round failed", t);
            status.cloudOnline(false, t.getMessage());
        } finally {
            tellReceived();
            lock.unlock();
        }
    }

    private void tellReceived() {
        if (received.isEmpty()) {
            return;
        }
        Set<String> names = Set.copyOf(received);
        received.clear();
        try {
            receivedTables.accept(names);
        } catch (RuntimeException e) {
            log.warn("SYNC: could not refresh what is kept in memory: {}", e.getMessage());
        }
    }

    /** Full sync. Returns false when the cloud could not be reached or something failed. */
    private boolean bootstrap() {
        long started = System.currentTimeMillis();
        boolean linked = false;
        status.phase("Preparing the office database…");

        try (Connection local = localDataSource.getConnection()) {

            createSyncTables(local);
            String localNode = nodeOf(local, "local");
            linked = localNode != null;
            SideSchema localSchema = readSchema(local);
            if (linked) {
                installCapture(local, localSchema);
            }

            status.phase("Connecting to the website's database…");
            Connection cloud;
            try {
                cloud = cloudDataSource.getConnection();
            } catch (SQLException e) {
                status.cloudOnline(false, "The website's database can't be reached: " + e.getMessage());
                if (linked) {
                    alignSequencesLocalOnly(local, localSchema);
                    log.warn("SYNC: cloud unreachable at startup, working offline ({})", e.getMessage());
                    status.open();
                } else {
                    status.phase("The first copy needs the internet. Trying again every minute…");
                    log.warn("SYNC: cloud unreachable, and this server has no copy yet ({})", e.getMessage());
                }
                return false;
            }

            try (cloud) {
                checkPair(local, cloud, localNode);

                status.phase("Preparing the website's database…");
                createSyncTables(cloud);
                SideSchema cloudSchema = readSchema(cloud);
                installCapture(cloud, cloudSchema);

                Map<String, SyncTable> catalog = buildCatalog(local, localSchema, cloudSchema);
                tables = catalog;

                if (!linked) {
                    status.phase("First time: copying the website's records to this server…");
                    localNode = firstCopy(local, cloud, catalog.values());
                    linked = true;
                    installCapture(local, localSchema);
                }
                saveNode(cloud, "cloud", localNode);

                status.phase("Reserving record numbers…");
                alignSequences(local, cloud, catalog.values());

                // Old failures are replaced by the full comparison below.
                retireOldFailures(local);
                retireOldFailures(cloud);

                status.phase("Receiving changes from the website…");
                drain(cloud, local, INTO_LOCAL, "CLOUD -> LOCAL", DRAIN_ROUNDS_AT_STARTUP);
                adoptNewColumns(local, cloud, catalog.values());

                status.phase("Sending changes to the website…");
                drain(local, cloud, INTO_CLOUD, "LOCAL -> CLOUD", DRAIN_ROUNDS_AT_STARTUP);

                status.phase("Checking every table…");
                List<FailedRow> failures = new ArrayList<>();
                int i = 0;
                for (SyncTable table : catalog.values()) {
                    status.progress(i++, catalog.size(), table.name());
                    reconcileTable(local, cloud, table, failures);
                }
                status.progress(catalog.size(), catalog.size(), "");

                retryFailedRows(local, cloud, failures);
                saveColumns(local, catalog.values());

                bootstrapped = true;
                status.cloudOnline(true, null);
                status.failedRows(uncopiedRows);
                status.open();
                log.info("SYNC: startup sync finished in {} s ({} tables)",
                        (System.currentTimeMillis() - started) / 1000, catalog.size());
                return true;
            }

        } catch (Exception e) {
            if (e instanceof SetupException) {
                log.error("SYNC: {}", e.getMessage());
                status.phase("Syncing is not set up correctly. See the message in the server's log.");
            } else {
                log.error("SYNC: startup sync failed", e);
            }
            status.cloudOnline(false, e.getMessage());
            // Without its copy of the records, this server must stay closed: people would work on an empty system.
            // A pair that doesn't belong together stays closed too.
            if (linked && !(e instanceof SetupException)) {
                status.open();
            }
            return false;
        }
    }


    // =========================================================
    // EVERY FEW SECONDS
    // =========================================================

    private void exchange() throws Exception {
        long now = System.currentTimeMillis();
        try (Connection local = localDataSource.getConnection();
             Connection cloud = cloudDataSource.getConnection()) {

            drain(cloud, local, INTO_LOCAL, "CLOUD -> LOCAL", DRAIN_ROUNDS_PER_TICK);
            drain(local, cloud, INTO_CLOUD, "LOCAL -> CLOUD", DRAIN_ROUNDS_PER_TICK);
            status.failedRows(uncopiedRows + failedChanges(local) + failedChanges(cloud));

            if (now >= nextPurgeAt) {
                purgeOldLog(local);
                purgeOldLog(cloud);
                nextPurgeAt = now + PURGE_EVERY_MS;
            }
            if (now >= nextSchemaCheckAt) {
                nextSchemaCheckAt = now + SCHEMA_CHECK_EVERY_MS;
                List<String> added = newSharedTables(local, cloud);
                if (!added.isEmpty()) {
                    // A new feature's tables appeared on the cloud after a deploy: run the full sync again so they
                    // are compared and kept in sync from now on.
                    log.info("SYNC: new tables on both databases {}, running a full sync to include them", added);
                    bootstrapped = false;
                    nextBootstrapAt = 0;
                }
            }
            status.cloudOnline(true, null);

        } catch (SQLException e) {
            status.cloudOnline(false, e.getMessage());
            log.warn("SYNC: skipped this round ({})", e.getMessage());
        }
    }

    private int failedChanges(Connection c) throws SQLException {
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT count(*) FROM sync_change_log WHERE sync_status = 'FAILED'")) {
            rs.next();
            return rs.getInt(1);
        }
    }


    // =========================================================
    // PAIRING: which office server belongs to which cloud database
    // =========================================================

    private void checkPair(Connection local, Connection cloud, String localNode) throws SQLException {
        if (nodeOf(local, "cloud") != null) {
            throw new SetupException("DB_URL is the website's database. On the office server it must be the PostgreSQL on this PC.");
        }
        SideSchema cs = readSchema(cloud);
        if (cs.columns().containsKey("sync_state") && nodeOf(cloud, "local") != null) {
            throw new SetupException("CLOUD_DB_URL is an office server's database. It must be the website's Neon database.");
        }
        if (!cs.columns().containsKey(USERS_TABLE) || count(cloud, USERS_TABLE) == 0) {
            throw new SetupException("The database in CLOUD_DB_URL has no portal records. Check that it is the website's database.");
        }
        String cloudNode = cs.columns().containsKey("sync_state") ? nodeOf(cloud, "cloud") : null;
        if (cloudNode != null && !cloudNode.equals(localNode) && !replaceOfficeServer) {
            throw new SetupException("The website already syncs with another office server; two would give out the same record numbers."
                    + " If this PC replaces the old one, turn the old one off for good and start once with SYNC_REPLACE_OFFICE_SERVER=true.");
        }
        if (localNode != null) {
            return;
        }
        if (readSchema(local).columns().containsKey(USERS_TABLE) && count(local, USERS_TABLE) > 0) {
            throw new SetupException("The first sync replaces everything in the local database with the website's records, but the local"
                    + " database already has user accounts. Create a new, empty database and use it in DB_URL.");
        }
    }

    private String nodeOf(Connection c, String side) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT node_id FROM sync_state WHERE side = ?")) {
            ps.setString(1, side);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private void saveNode(Connection c, String side, String node) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO sync_state (side, node_id) VALUES (?, ?) "
                + "ON CONFLICT (side) DO UPDATE SET node_id = EXCLUDED.node_id")) {
            ps.setString(1, side);
            ps.setString(2, node);
            ps.executeUpdate();
        }
    }

    private long count(Connection c, String table) throws SQLException {
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT count(*) FROM public." + quote(table))) {
            rs.next();
            return rs.getLong(1);
        }
    }

    /**
     * Makes the local tables an exact copy of the cloud's, in one transaction: it is complete, or nothing changed.
     * Only reads the cloud. Changes made there meanwhile are in its queue (the trigger is already on) and follow.
     */
    private String firstCopy(Connection local, Connection cloud, Collection<SyncTable> catalog) throws Exception {
        String node = UUID.randomUUID().toString();
        int isolation = cloud.getTransactionIsolation();
        cloud.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
        cloud.setAutoCommit(false);
        local.setAutoCommit(false);
        try (Statement st = local.createStatement()) {
            try {
                // Rows arrive table by table, so foreign keys are only right at the end. Also keeps the triggers quiet.
                st.execute("SET LOCAL session_replication_role = 'replica'");
            } catch (SQLException e) {
                throw new SetupException("The first copy needs PostgreSQL's administrator account: set DB_USERNAME=postgres on the office server.");
            }
            st.execute("SET LOCAL lock_timeout = '30s'");
            st.execute("TRUNCATE sync_change_log, " + catalog.stream().map(SyncTable::ref).collect(Collectors.joining(", ")));
            int i = 0;
            long rows = 0;
            for (SyncTable t : catalog) {
                status.progress(i++, catalog.size(), t.name());
                String cols = t.columns().stream().map(SyncEngine::quote).collect(Collectors.joining(", "));
                CopyOut out = cloud.unwrap(PGConnection.class).getCopyAPI()
                        .copyOut("COPY " + t.ref() + " (" + cols + ") TO STDOUT");
                CopyIn in = local.unwrap(PGConnection.class).getCopyAPI()
                        .copyIn("COPY " + t.ref() + " (" + cols + ") FROM STDIN");
                byte[] row;
                while ((row = out.readFromCopy()) != null) {
                    in.writeToCopy(row, 0, row.length);
                }
                rows += in.endCopy();
                received.add(t.name());
            }
            saveNode(local, "local", node);
            local.commit();
            log.info("SYNC: first copy done, {} rows in {} tables", rows, catalog.size());
            return node;
        } catch (Exception e) {
            received.clear();
            local.rollback();
            throw e;
        } finally {
            local.setAutoCommit(true);
            cloud.rollback();
            cloud.setAutoCommit(true);
            cloud.setTransactionIsolation(isolation);
        }
    }

    /**
     * A new version of the portal added columns, and the website had them first. "Local wins" would then wipe what
     * was filled in there, so for columns that were not synced before, the cloud's values are taken over first.
     */
    private void adoptNewColumns(Connection local, Connection cloud, Collection<SyncTable> catalog) throws Exception {
        JsonNode before;
        try (Statement st = local.createStatement();
             ResultSet rs = st.executeQuery("SELECT synced_columns::text FROM sync_state WHERE side = 'local'")) {
            before = rs.next() && rs.getString(1) != null ? objectMapper.readTree(rs.getString(1)) : null;
        }
        if (before == null) {
            return;     // just copied: everything already comes from the cloud
        }
        for (SyncTable t : catalog) {
            if (!before.has(t.name())) {
                continue;
            }
            Set<String> old = new HashSet<>();
            before.get(t.name()).forEach(c -> old.add(c.asText()));
            for (String col : t.columns()) {
                if (old.contains(col) || t.primaryKey().contains(col)) {
                    continue;
                }
                String keys = t.primaryKey().stream().map(SyncEngine::quote).collect(Collectors.joining(", "));
                String json;
                try (Statement st = cloud.createStatement();
                     ResultSet rs = st.executeQuery("SELECT COALESCE(jsonb_agg(to_jsonb(x)), '[]'::jsonb)::text FROM (SELECT "
                             + keys + ", " + quote(col) + " FROM " + t.ref() + " WHERE " + quote(col) + " IS NOT NULL) x")) {
                    rs.next();
                    json = rs.getString(1);
                }
                String match = t.primaryKey().stream().map(k -> "x." + quote(k) + " = r." + quote(k))
                        .collect(Collectors.joining(" AND "));
                local.setAutoCommit(false);
                try (PreparedStatement ps = local.prepareStatement("UPDATE " + t.ref() + " x SET " + quote(col) + " = r." + quote(col)
                        + " FROM jsonb_populate_recordset(NULL::" + t.ref() + ", ?::jsonb) r WHERE " + match)) {
                    setLocal(local, "app.sync_origin", INTO_LOCAL);
                    ps.setString(1, json);
                    int n = ps.executeUpdate();
                    local.commit();
                    received.add(t.name());
                    log.info("SYNC: new column {}.{}: took over {} values from the cloud", t.name(), col, n);
                } catch (SQLException e) {
                    local.rollback();
                    throw e;
                } finally {
                    local.setAutoCommit(true);
                }
            }
        }
    }

    private void saveColumns(Connection local, Collection<SyncTable> catalog) throws Exception {
        Map<String, List<String>> now = new LinkedHashMap<>();
        catalog.forEach(t -> now.put(t.name(), t.columns()));
        try (PreparedStatement ps = local.prepareStatement("UPDATE sync_state SET synced_columns = ?::jsonb WHERE side = 'local'")) {
            ps.setString(1, objectMapper.writeValueAsString(now));
            ps.executeUpdate();
        }
    }


    // =========================================================
    // SCHEMA: tables, primary keys, foreign-key order
    // =========================================================

    private record SideSchema(
            Map<String, List<String>> columns,
            Map<String, List<String>> primaryKeys
    ) {
        boolean eligible(String table) {
            return !NEVER_SYNC.contains(table)
                    && !primaryKeys.getOrDefault(table, List.of()).isEmpty();
        }
    }

    private record SyncTable(
            String name,
            List<String> columns,          // columns present on both sides
            List<String> primaryKey,
            List<String> localExtra,       // columns only the local table has
            List<String> cloudExtra,       // columns only the cloud table has
            List<List<String>> naturalKeys // unique columns other than the primary key
    ) {
        String ref() {
            return "public." + quote(name);
        }

        /** Text form of the primary key, used to match rows across the two databases. */
        String keyExpr(String alias) {
            if (primaryKey.size() == 1) {
                return alias + "." + quote(primaryKey.get(0)) + "::text";
            }
            return "jsonb_build_array(" + primaryKey.stream()
                    .map(c -> alias + "." + quote(c))
                    .collect(Collectors.joining(", ")) + ")::text";
        }

        List<String> extraOn(boolean localSide) {
            return localSide ? localExtra : cloudExtra;
        }
    }

    private SideSchema readSchema(Connection c) throws SQLException {
        Map<String, List<String>> columns = new LinkedHashMap<>();
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("""
                     SELECT c.table_name, c.column_name
                     FROM information_schema.columns c
                     JOIN information_schema.tables t
                       ON t.table_schema = c.table_schema AND t.table_name = c.table_name
                     WHERE c.table_schema = 'public' AND t.table_type = 'BASE TABLE'
                     ORDER BY c.table_name, c.ordinal_position
                     """)) {
            while (rs.next()) {
                columns.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(rs.getString(2));
            }
        }

        Map<String, List<String>> primaryKeys = new HashMap<>();
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("""
                     SELECT cl.relname, a.attname
                     FROM pg_index i
                     JOIN pg_class cl ON cl.oid = i.indrelid
                     JOIN pg_namespace n ON n.oid = cl.relnamespace
                     JOIN pg_attribute a ON a.attrelid = cl.oid AND a.attnum = ANY (i.indkey)
                     WHERE i.indisprimary AND n.nspname = 'public'
                     ORDER BY cl.relname, array_position(i.indkey::int2[], a.attnum)
                     """)) {
            while (rs.next()) {
                primaryKeys.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(rs.getString(2));
            }
        }
        return new SideSchema(columns, primaryKeys);
    }

    /** Tables that now exist on both sides (same primary key) but are not synced yet. */
    private List<String> newSharedTables(Connection local, Connection cloud) throws SQLException {
        SideSchema ls = readSchema(local);
        SideSchema cs = readSchema(cloud);
        List<String> added = new ArrayList<>();
        for (String name : ls.columns().keySet()) {
            if (tables.containsKey(name) || !ls.eligible(name) || !cs.eligible(name)) continue;
            if (java.util.Objects.equals(ls.primaryKeys().get(name), cs.primaryKeys().get(name))) added.add(name);
        }
        return added;
    }

    private Map<String, SyncTable> buildCatalog(Connection local, SideSchema ls, SideSchema cs)
            throws SQLException {

        // Unique constraints / indexes (plain columns, no WHERE) identify the same record on both sides.
        Map<String, List<List<String>>> uniqueKeys = new HashMap<>();
        try (Statement st = local.createStatement();
             ResultSet rs = st.executeQuery("""
                     SELECT cl.relname,
                            array_agg(a.attname::text ORDER BY array_position(i.indkey::int2[], a.attnum))
                     FROM pg_index i
                     JOIN pg_class cl ON cl.oid = i.indrelid
                     JOIN pg_namespace n ON n.oid = cl.relnamespace
                     JOIN pg_attribute a ON a.attrelid = cl.oid AND a.attnum = ANY (i.indkey)
                     WHERE i.indisunique AND NOT i.indisprimary
                       AND i.indpred IS NULL AND i.indexprs IS NULL
                       AND n.nspname = 'public'
                     GROUP BY cl.relname, i.indexrelid
                     """)) {
            while (rs.next()) {
                uniqueKeys.computeIfAbsent(rs.getString(1), k -> new ArrayList<>())
                        .add(List.of((String[]) rs.getArray(2).getArray()));
            }
        }

        Map<String, SyncTable> byName = new LinkedHashMap<>();
        for (String name : ls.columns().keySet()) {
            if (!ls.eligible(name) || !cs.eligible(name)) {
                continue;
            }
            List<String> pk = ls.primaryKeys().get(name);
            if (!pk.equals(cs.primaryKeys().get(name))) {
                log.warn("SYNC: table {} skipped, primary key differs (local {} / cloud {})",
                        name, pk, cs.primaryKeys().get(name));
                continue;
            }
            List<String> localCols = ls.columns().get(name);
            List<String> cloudCols = cs.columns().get(name);
            List<String> common = localCols.stream().filter(cloudCols::contains).toList();
            List<String> localExtra = localCols.stream().filter(c -> !cloudCols.contains(c)).toList();
            List<String> cloudExtra = cloudCols.stream().filter(c -> !localCols.contains(c)).toList();
            if (!localExtra.isEmpty() || !cloudExtra.isEmpty()) {
                log.info("SYNC: {} columns only local {} / only cloud {} are not synced",
                        name, localExtra, cloudExtra);
            }
            List<List<String>> naturalKeys = new ArrayList<>();
            for (List<String> unique : uniqueKeys.getOrDefault(name, List.of())) {
                if (common.containsAll(unique) && !unique.equals(pk)) {
                    naturalKeys.add(unique);
                }
            }
            byName.put(name, new SyncTable(name, common, pk, localExtra, cloudExtra, naturalKeys));
        }

        for (String name : ls.columns().keySet()) {
            if (ls.eligible(name) && !byName.containsKey(name)) {
                log.warn("SYNC: table {} exists only on the local database, not synced", name);
            }
        }
        for (String name : cs.columns().keySet()) {
            if (cs.eligible(name) && !ls.columns().containsKey(name)) {
                log.warn("SYNC: table {} exists only on the cloud database, not synced", name);
            }
        }

        // Parents first, so foreign keys are satisfied when rows are copied.
        Map<String, Set<String>> parents = new HashMap<>();
        try (Statement st = local.createStatement();
             ResultSet rs = st.executeQuery("""
                     SELECT ch.relname, pa.relname
                     FROM pg_constraint c
                     JOIN pg_class ch ON ch.oid = c.conrelid
                     JOIN pg_class pa ON pa.oid = c.confrelid
                     JOIN pg_namespace n ON n.oid = ch.relnamespace
                     WHERE c.contype = 'f' AND n.nspname = 'public'
                     """)) {
            while (rs.next()) {
                if (!rs.getString(1).equals(rs.getString(2))) {
                    parents.computeIfAbsent(rs.getString(1), k -> new HashSet<>()).add(rs.getString(2));
                }
            }
        }

        List<String> ordered = new ArrayList<>();
        Set<String> placed = new HashSet<>();
        boolean progress = true;
        while (progress && ordered.size() < byName.size()) {
            progress = false;
            for (String name : byName.keySet()) {
                if (placed.contains(name)) {
                    continue;
                }
                boolean ready = parents.getOrDefault(name, Set.of()).stream()
                        .allMatch(p -> placed.contains(p) || !byName.containsKey(p));
                if (ready) {
                    ordered.add(name);
                    placed.add(name);
                    progress = true;
                }
            }
        }
        for (String name : byName.keySet()) {     // foreign-key cycles, if any
            if (placed.add(name)) {
                ordered.add(name);
            }
        }

        Map<String, SyncTable> result = new LinkedHashMap<>();
        for (String name : ordered) {
            result.put(name, byName.get(name));
        }
        return result;
    }


    // =========================================================
    // CAPTURE TRIGGER (installed on every table, both sides)
    // =========================================================

    private boolean hasColumn(Connection c, String table, String column) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM information_schema.columns "
                + "WHERE table_schema = 'public' AND table_name = ? AND column_name = ?")) {
            ps.setString(1, table);
            ps.setString(2, column);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    /** The queue, the backup of replaced rows, the pairing and the trigger function. Only runs DDL when something is missing. */
    private void createSyncTables(Connection c) throws SQLException {
        c.setAutoCommit(false);
        try (Statement st = c.createStatement()) {
            st.execute("SET LOCAL lock_timeout = '15s'");
            st.execute("""
                    CREATE TABLE IF NOT EXISTS sync_change_log (
                        id BIGSERIAL PRIMARY KEY,
                        table_name VARCHAR(150) NOT NULL,
                        record_id TEXT,
                        operation VARCHAR(20) NOT NULL,
                        payload JSONB,
                        changed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
                        sync_status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
                        retry_count INTEGER NOT NULL DEFAULT 0,
                        last_error TEXT,
                        synced_at TIMESTAMP
                    )
                    """);
            st.execute("CREATE INDEX IF NOT EXISTS idx_sync_change_log_pending "
                    + "ON sync_change_log (sync_status, id)");
            st.execute("CREATE INDEX IF NOT EXISTS idx_sync_change_log_record "
                    + "ON sync_change_log (table_name, record_id, id)");
            st.execute("""
                    CREATE TABLE IF NOT EXISTS sync_conflict_backup (
                        id BIGSERIAL PRIMARY KEY,
                        table_name VARCHAR(150) NOT NULL,
                        record_key TEXT,
                        reason VARCHAR(80),
                        payload JSONB,
                        backed_up_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
                    )
                    """);
            st.execute("""
                    CREATE TABLE IF NOT EXISTS sync_state (
                        side VARCHAR(10) PRIMARY KEY,
                        node_id VARCHAR(40) NOT NULL,
                        synced_columns JSONB
                    )
                    """);
            // counters: how much an update added to each running figure of the row
            if (!hasColumn(c, "sync_change_log", "counters")) {
                st.execute("ALTER TABLE sync_change_log ADD COLUMN IF NOT EXISTS counters JSONB");
            }
            // On the office side: the website's changes whose figures were added here already
            st.execute("CREATE TABLE IF NOT EXISTS sync_merged (change_id BIGINT PRIMARY KEY)");
            // The trigger passes the primary key columns; record_id is their values joined with "|".
            st.execute("""
                    CREATE OR REPLACE FUNCTION sync_capture_change()
                    RETURNS trigger
                    LANGUAGE plpgsql
                    AS $fn$
                    DECLARE
                        v_payload JSONB;
                        v_key TEXT;
                        v_counters JSONB;
                    BEGIN
                        IF current_setting('app.sync_origin', true) IN ('LOCAL_SYNC', 'CLOUD_SYNC') THEN
                            RETURN NULL;
                        END IF;

                        IF TG_OP = 'DELETE' THEN
                            v_payload := to_jsonb(OLD);
                        ELSE
                            v_payload := to_jsonb(NEW);
                        END IF;
                        SELECT string_agg(v_payload ->> k, '|' ORDER BY n) INTO v_key
                        FROM unnest(TG_ARGV::text[]) WITH ORDINALITY AS a(k, n);

                        IF TG_OP = 'UPDATE' AND TG_TABLE_NAME IN ('pos_stock', 'pos_customer', 'inv_material', 'inv_batch') THEN
                            SELECT jsonb_object_agg(k, (v_payload ->> k)::numeric - COALESCE((to_jsonb(OLD) ->> k)::numeric, 0))
                            INTO v_counters
                            FROM unnest(ARRAY['on_hand', 'balance', 'qty_in', 'qty_left']) AS k
                            WHERE v_payload ->> k IS NOT NULL;
                        END IF;

                        INSERT INTO public.sync_change_log
                            (table_name, record_id, operation, payload, changed_at, sync_status, retry_count, counters)
                        VALUES
                            (TG_TABLE_NAME, v_key, TG_OP, v_payload, clock_timestamp(), 'PENDING', 0, v_counters);

                        RETURN NULL;
                    END;
                    $fn$
                    """);
            c.commit();
        } catch (SQLException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
        }
    }

    private void installCapture(Connection c, SideSchema schema) throws SQLException {
        Map<String, Map<String, String>> triggers = new HashMap<>();   // table -> trigger -> function
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("""
                     SELECT cl.relname, t.tgname, p.proname
                     FROM pg_trigger t
                     JOIN pg_class cl ON cl.oid = t.tgrelid
                     JOIN pg_namespace n ON n.oid = cl.relnamespace
                     JOIN pg_proc p ON p.oid = t.tgfoid
                     WHERE NOT t.tgisinternal AND n.nspname = 'public'
                     """)) {
            while (rs.next()) {
                triggers.computeIfAbsent(rs.getString(1), k -> new HashMap<>())
                        .put(rs.getString(2), rs.getString(3));
            }
        }

        c.setAutoCommit(false);
        try (Statement st = c.createStatement()) {
            st.execute("SET LOCAL lock_timeout = '15s'");
            int added = 0;
            for (String table : schema.columns().keySet()) {
                if (!schema.eligible(table)) {
                    continue;
                }
                Map<String, String> existing = triggers.getOrDefault(table, Map.of());
                if (!existing.containsKey(CAPTURE_TRIGGER)) {
                    st.execute("CREATE TRIGGER " + CAPTURE_TRIGGER
                            + " AFTER INSERT OR UPDATE OR DELETE ON public." + quote(table)
                            + " FOR EACH ROW EXECUTE FUNCTION sync_capture_change("
                            + schema.primaryKeys().get(table).stream().map(k -> "'" + k.replace("'", "''") + "'")
                            .collect(Collectors.joining(", ")) + ")");
                    added++;
                }
            }
            c.commit();
            if (added > 0) {
                log.info("SYNC: capture trigger added to {} tables on {}", added, side(c));
            }
        } catch (SQLException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
        }
    }


    // =========================================================
    // ID RANGES: local = odd ids, cloud = even ids
    // =========================================================

    private void alignSequences(Connection local, Connection cloud, Collection<SyncTable> catalog)
            throws SQLException {
        for (SyncTable t : catalog) {
            if (t.primaryKey().size() != 1) {
                continue;
            }
            String col = t.primaryKey().get(0);
            String localSeq = sequenceOf(local, t.name(), col);
            String cloudSeq = sequenceOf(cloud, t.name(), col);
            if (localSeq == null && cloudSeq == null) {
                continue;
            }
            long max = Math.max(maxId(local, t.name(), col), maxId(cloud, t.name(), col));
            if (localSeq != null) {
                alignSequence(local, localSeq, max, 1);
            }
            if (cloudSeq != null) {
                alignSequence(cloud, cloudSeq, max, 0);
            }
        }
    }

    private void alignSequencesLocalOnly(Connection local, SideSchema schema) throws SQLException {
        for (String table : schema.columns().keySet()) {
            List<String> pk = schema.primaryKeys().getOrDefault(table, List.of());
            if (!schema.eligible(table) || pk.size() != 1) {
                continue;
            }
            String seq = sequenceOf(local, table, pk.get(0));
            if (seq != null) {
                alignSequence(local, seq, maxId(local, table, pk.get(0)), 1);
            }
        }
    }

    private String sequenceOf(Connection c, String table, String column) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT pg_get_serial_sequence(?, ?)")) {
            ps.setString(1, "public." + quote(table));
            ps.setString(2, column);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private long maxId(Connection c, String table, String column) throws SQLException {
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT COALESCE(MAX(" + quote(column) + "), 0) FROM public."
                     + quote(table))) {
            return rs.next() ? rs.getLong(1) : 0;
        } catch (SQLException e) {
            return 0;   // non-numeric key: nothing to align
        }
    }

    /** Make the sequence step by 2, hand out ids of the given parity, and start above maxId. */
    private void alignSequence(Connection c, String seq, long maxId, int parity) throws SQLException {
        long increment;
        long last;
        boolean called;
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT s.last_value, s.is_called, q.seqincrement FROM " + seq + " s, pg_sequence q "
                             + "WHERE q.seqrelid = '" + seq.replace("'", "''") + "'::regclass")) {
            if (!rs.next()) {
                return;
            }
            last = rs.getLong(1);
            called = rs.getBoolean(2);
            increment = rs.getLong(3);
        }
        long next = called ? last + increment : last;
        if (increment == 2 && Math.floorMod(next, 2) == parity && next > maxId) {
            return;
        }
        long target = Math.max(next, maxId + 1);
        if (Math.floorMod(target, 2) != parity) {
            target++;
        }
        try (Statement st = c.createStatement()) {
            st.execute("ALTER SEQUENCE " + seq + " INCREMENT BY 2");
            st.execute("SELECT setval('" + seq.replace("'", "''") + "', " + target + ", false)");
        }
        log.info("SYNC: {} on {} now hands out {} ids from {}", seq, side(c),
                parity == 1 ? "odd" : "even", target);
    }


    // =========================================================
    // CHANGE QUEUE: apply one side's sync_change_log on the other
    // =========================================================

    private record Change(long id, String table, String recordId, String operation,
                          JsonNode payload, String status) {
    }

    private void drain(Connection src, Connection dst, String origin, String label, int maxRounds)
            throws Exception {
        // Changes that fail in this drain are not read again in it: otherwise the same failing batch
        // (e.g. one record saved with different ids on both sides) is retried round after round and
        // hides everything queued behind it. They stay FAILED and are retried on the next tick.
        Set<Long> failedNow = new HashSet<>();
        for (int round = 0; round < maxRounds; round++) {
            if (transfer(src, dst, origin, label, failedNow) < CHANGE_BATCH) {
                return;
            }
        }
    }

    /** Applies one batch of queued changes. Returns how many queue entries were read. */
    private int transfer(Connection src, Connection dst, String origin, String label, Set<Long> failedNow)
            throws Exception {
        List<Change> batch = readChanges(src, failedNow);
        if (batch.isEmpty()) {
            return 0;
        }

        // Several changes to the same row in one batch: only the last one matters.
        Map<String, Change> latest = new LinkedHashMap<>();
        List<Long> superseded = new ArrayList<>();
        Map<Long, String> failed = new LinkedHashMap<>();
        for (Change c : batch) {
            if (c.payload() == null) {
                failed.put(c.id(), "Unreadable payload");
                continue;
            }
            Change previous = latest.remove(c.table() + "|" + rowKey(c));
            if (previous != null) {
                superseded.add(previous.id());
            }
            latest.put(c.table() + "|" + rowKey(c), c);
        }

        List<Long> synced = new ArrayList<>();
        List<Long> skipped = new ArrayList<>();

        // Changed on both sides since the last exchange: the local change wins. Without this check each side would end
        // up with the other's version. The cloud's version is kept in its sync_conflict_backup.
        boolean intoLocal = INTO_LOCAL.equals(origin);
        List<Change> lost = new ArrayList<>();
        if (intoLocal) {
            Set<String> mine = waitingKeys(dst, latest.values());
            latest.values().removeIf(c -> {
                if (!mine.contains(c.table() + "|" + c.recordId())) return false;
                lost.add(c);
                return true;
            });
            backupChanges(src, lost);
            lost.forEach(c -> superseded.add(c.id()));
        } else {
            // Changed on the website after its changes were read: leave ours in the queue, so the next round sees both
            // and settles it as above. Sending it now would leave each side with the other's version.
            Set<String> theirs = waitingKeys(dst, latest.values());
            latest.values().removeIf(c -> theirs.contains(c.table() + "|" + c.recordId()));
        }

        dst.setAutoCommit(false);
        try {
            setLocal(dst, "app.sync_origin", origin);
            if (!lost.isEmpty()) {
                addCounters(src, dst, batch, lost);
            }
            // Consecutive inserts/updates of the same table and columns go to the other side as ONE
            // statement: one round trip for many rows instead of three per row. Over a slow internet
            // link this is the difference between minutes and hours when many changes are queued.
            // If the group fails, every change of it is applied on its own, as before.
            List<Change> run = new ArrayList<>();
            String runKey = null;
            for (Change c : latest.values()) {
                SyncTable t = tables.get(c.table());
                if (t == null) {
                    skipped.add(c.id());
                    continue;
                }
                if ("FAILED".equals(c.status()) && newerChangeSynced(src, c)) {
                    superseded.add(c.id());
                    continue;
                }
                String key = groupKey(t, c);
                if (runKey != null && !runKey.equals(key)) {
                    applyRun(dst, run, synced, failed);
                    run.clear();
                }
                run.add(c);
                runKey = key;
            }
            applyRun(dst, run, synced, failed);
            if (!waitingKeys(dst, latest.values()).isEmpty()) {
                // Someone on that side saved one of these records while they were being applied. Take it all back; the next
                // round sees that change and lets it win.
                throw new SQLException("a record was being edited at the same moment; trying again");
            }
            dst.commit();
            if (intoLocal) {
                Set<Long> done = new HashSet<>(synced);
                latest.values().stream().filter(c -> done.contains(c.id())).forEach(c -> received.add(c.table()));
            }
        } catch (Exception e) {
            try {
                dst.rollback();
            } catch (SQLException ignored) {
            }
            throw e;
        } finally {
            dst.setAutoCommit(true);
        }

        markChanges(src, synced, "SYNCED");
        markChanges(src, superseded, "SUPERSEDED");
        markChanges(src, skipped, "SKIPPED");
        markFailed(src, failed);
        failedNow.addAll(failed.keySet());

        log.info("SYNC {}: {} applied, {} merged, {} skipped, {} failed",
                label, synced.size(), superseded.size(), skipped.size(), failed.size());
        failed.entrySet().stream().limit(5).forEach(f ->
                log.warn("SYNC {} failed change #{}: {}", label, f.getKey(), limit(f.getValue(), 300)));
        return batch.size();
    }

    /** "table|key" of the records among these that still have a change of their own waiting on this side. */
    private Set<String> waitingKeys(Connection c, Collection<Change> changes) throws SQLException {
        Set<String> found = new HashSet<>();
        List<Change> keyed = changes.stream().filter(x -> x.recordId() != null).toList();
        if (keyed.isEmpty()) {
            return found;
        }
        try (PreparedStatement ps = c.prepareStatement("""
                SELECT DISTINCT s.table_name, s.record_id
                FROM sync_change_log s
                JOIN unnest(?::text[], ?::text[]) AS k(t, r) ON s.table_name = k.t AND s.record_id = k.r
                WHERE s.sync_status = 'PENDING' OR (s.sync_status = 'FAILED' AND s.retry_count < ?)
                """)) {
            ps.setArray(1, c.createArrayOf("text", keyed.stream().map(Change::table).toArray()));
            ps.setArray(2, c.createArrayOf("text", keyed.stream().map(Change::recordId).toArray()));
            ps.setInt(3, MAX_RETRIES);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    found.add(rs.getString(1) + "|" + rs.getString(2));
                }
            }
        }
        return found;
    }

    /**
     * Running figures of records changed on both sides: adds what the website added or took out to the local figure.
     * This counts as a change made here, so the total then goes to the website. Each change is added only once, also
     * when the connection drops before the website's queue is marked.
     */
    private void addCounters(Connection cloud, Connection local, List<Change> batch, List<Change> lost) throws SQLException {
        Set<String> keys = new HashSet<>();
        lost.stream().filter(c -> COUNTERS.containsKey(c.table())).forEach(c -> keys.add(c.table() + "|" + c.recordId()));
        Object[] ids = batch.stream().filter(c -> keys.contains(c.table() + "|" + c.recordId())).map(Change::id).toArray();
        if (ids.length == 0) {
            return;
        }
        try (PreparedStatement read = cloud.prepareStatement("SELECT id, table_name, record_id, counters::text FROM sync_change_log "
                + "WHERE id = ANY (?) AND counters IS NOT NULL ORDER BY id");
             PreparedStatement once = local.prepareStatement("INSERT INTO sync_merged (change_id) VALUES (?) ON CONFLICT DO NOTHING")) {
            read.setArray(1, cloud.createArrayOf("bigint", ids));
            setLocal(local, "app.sync_origin", "");
            try (ResultSet rs = read.executeQuery()) {
                while (rs.next()) {
                    SyncTable t = tables.get(rs.getString(2));
                    JsonNode added = readTree(rs.getString(4));
                    once.setLong(1, rs.getLong(1));
                    if (t == null || added == null || once.executeUpdate() == 0) {
                        continue;
                    }
                    for (String col : COUNTERS.get(t.name())) {
                        if (!t.columns().contains(col) || !added.hasNonNull(col) || added.get(col).decimalValue().signum() == 0) {
                            continue;
                        }
                        try (PreparedStatement ps = local.prepareStatement("UPDATE " + t.ref() + " x SET " + quote(col) + " = x."
                                + quote(col) + " + ? WHERE " + t.keyExpr("x") + " = ?")) {
                            ps.setBigDecimal(1, added.get(col).decimalValue());
                            ps.setString(2, rs.getString(3));
                            ps.executeUpdate();
                            received.add(t.name());
                        }
                    }
                }
            }
            setLocal(local, "app.sync_origin", INTO_LOCAL);
        }
    }

    private void backupChanges(Connection cloud, List<Change> lost) throws SQLException {
        if (lost.isEmpty()) {
            return;
        }
        try (PreparedStatement ps = cloud.prepareStatement("INSERT INTO sync_conflict_backup (table_name, record_key, reason, payload) "
                + "SELECT table_name, record_id, 'local wins: changed on both sides (' || operation || ')', payload "
                + "FROM sync_change_log WHERE id = ANY (?)")) {
            ps.setArray(1, cloud.createArrayOf("bigint", lost.stream().map(Change::id).toArray()));
            ps.executeUpdate();
        }
        log.warn("SYNC: {} records were changed on both sides; the office's version was kept, the website's is in sync_conflict_backup",
                lost.size());
    }

    /** Changes with the same key can be sent together; null-keyed ones (deletes) never are. */
    private String groupKey(SyncTable t, Change c) {
        if (!"INSERT".equals(c.operation()) && !"UPDATE".equals(c.operation())) {
            return "one|" + c.id();
        }
        return t.name() + "|" + String.join(",", t.columns().stream().filter(c.payload()::has).toList());
    }

    private void applyRun(Connection dst, List<Change> run, List<Long> synced, Map<Long, String> failed)
            throws SQLException {
        if (run.isEmpty()) {
            return;
        }
        SyncTable t = tables.get(run.get(0).table());
        boolean keys = run.stream().allMatch(c -> t.primaryKey().stream().allMatch(c.payload()::has));
        if (run.size() >= 4 && keys) {
            List<String> cols = t.columns().stream().filter(run.get(0).payload()::has).toList();
            String rows = run.stream().map(c -> c.payload().toString()).collect(Collectors.joining(",", "[", "]"));
            Savepoint sp = dst.setSavepoint();
            try {
                upsertRows(dst, t, cols, rows);
                dst.releaseSavepoint(sp);
                run.forEach(c -> synced.add(c.id()));
                return;
            } catch (SQLException e) {
                dst.rollback(sp);
            }
            // Some row of the group was refused: try each half, so the good rows still go in groups.
            int half = run.size() / 2;
            applyRun(dst, new ArrayList<>(run.subList(0, half)), synced, failed);
            applyRun(dst, new ArrayList<>(run.subList(half, run.size())), synced, failed);
            return;
        }
        for (Change c : run) {
            Savepoint sp = dst.setSavepoint();
            try {
                applyChange(dst, t, c);
                dst.releaseSavepoint(sp);
                synced.add(c.id());
            } catch (SQLException | IllegalStateException e) {
                dst.rollback(sp);
                failed.put(c.id(), e.getMessage());
            }
        }
    }

    private List<Change> readChanges(Connection src, Set<Long> exclude) throws SQLException {
        List<Change> changes = new ArrayList<>();
        try (PreparedStatement ps = src.prepareStatement("""
                SELECT id, table_name, record_id, operation, payload::text, sync_status
                FROM sync_change_log
                WHERE (sync_status = 'PENDING'
                   OR (sync_status = 'FAILED' AND retry_count < ?))
                  AND NOT (id = ANY (?))
                ORDER BY id
                LIMIT ?
                """)) {
            ps.setInt(1, MAX_RETRIES);
            ps.setArray(2, src.createArrayOf("bigint", exclude.toArray()));
            ps.setInt(3, CHANGE_BATCH);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    JsonNode payload;
                    try {
                        payload = rs.getString(5) == null ? null : objectMapper.readTree(rs.getString(5));
                    } catch (Exception e) {
                        payload = null;
                    }
                    changes.add(new Change(rs.getLong(1), rs.getString(2), rs.getString(3),
                            rs.getString(4), payload, rs.getString(6)));
                }
            }
        }
        return changes;
    }

    private String rowKey(Change c) {
        SyncTable t = tables.get(c.table());
        if (t == null) {
            return String.valueOf(c.recordId());
        }
        StringBuilder key = new StringBuilder();
        for (String col : t.primaryKey()) {
            key.append(c.payload().path(col).asText()).append('|');
        }
        return key.toString();
    }

    private boolean newerChangeSynced(Connection src, Change c) throws SQLException {
        try (PreparedStatement ps = src.prepareStatement("""
                SELECT EXISTS (
                    SELECT 1 FROM sync_change_log
                    WHERE table_name = ? AND record_id = ? AND id > ?
                      AND sync_status IN ('SYNCED', 'SUPERSEDED')
                )
                """)) {
            ps.setString(1, c.table());
            ps.setString(2, c.recordId());
            ps.setLong(3, c.id());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getBoolean(1);
            }
        }
    }

    private void applyChange(Connection dst, SyncTable t, Change c) throws SQLException {
        for (String pk : t.primaryKey()) {
            if (!c.payload().has(pk)) {
                throw new IllegalStateException("Payload has no primary key field " + pk);
            }
        }
        switch (c.operation()) {
            case "INSERT", "UPDATE" -> {
                List<String> cols = t.columns().stream().filter(c.payload()::has).toList();
                upsertRows(dst, t, cols, "[" + c.payload() + "]");
            }
            case "DELETE" -> deleteRow(dst, t, c.payload().toString());
            default -> throw new IllegalStateException("Unknown operation " + c.operation());
        }
    }

    private void markChanges(Connection src, List<Long> ids, String newStatus) throws SQLException {
        if (ids.isEmpty()) {
            return;
        }
        try (PreparedStatement ps = src.prepareStatement("""
                UPDATE sync_change_log
                SET sync_status = ?, synced_at = CURRENT_TIMESTAMP, last_error = NULL
                WHERE id = ANY (?)
                """)) {
            ps.setString(1, newStatus);
            ps.setArray(2, src.createArrayOf("bigint", ids.toArray()));
            ps.executeUpdate();
        }
    }

    /** Marks many failed changes in one statement (one round trip, not one per change). */
    private void markFailed(Connection src, Map<Long, String> failed) throws SQLException {
        if (failed.isEmpty()) {
            return;
        }
        List<Long> ids = new ArrayList<>(failed.keySet());
        List<String> errors = ids.stream().map(id -> limit(failed.get(id), 2000)).toList();
        try (PreparedStatement ps = src.prepareStatement("""
                UPDATE sync_change_log s
                SET sync_status = 'FAILED', retry_count = s.retry_count + 1, last_error = f.err
                FROM unnest(?::bigint[], ?::text[]) AS f(id, err)
                WHERE s.id = f.id
                """)) {
            ps.setArray(1, src.createArrayOf("bigint", ids.toArray()));
            ps.setArray(2, src.createArrayOf("text", errors.toArray()));
            ps.executeUpdate();
        }
    }

    private void retireOldFailures(Connection c) throws SQLException {
        try (Statement st = c.createStatement()) {
            int n = st.executeUpdate("UPDATE sync_change_log SET sync_status = 'STALE' "
                    + "WHERE sync_status = 'FAILED'");
            if (n > 0) {
                log.info("SYNC: {} old failed changes on {} replaced by the full check", n, side(c));
            }
        }
    }

    private void purgeOldLog(Connection c) {
        try (Statement st = c.createStatement()) {
            int n = st.executeUpdate("""
                    DELETE FROM sync_change_log
                    WHERE id IN (
                        SELECT id FROM sync_change_log
                        WHERE sync_status IN ('SYNCED', 'SUPERSEDED', 'SKIPPED', 'STALE')
                          AND changed_at < CURRENT_TIMESTAMP - INTERVAL '%d days'
                        LIMIT 20000
                    )
                    """.formatted(KEEP_SYNCED_LOG_DAYS));
            if (n > 0) {
                log.info("SYNC: removed {} old processed queue entries on {}", n, side(c));
            }
        } catch (SQLException e) {
            log.warn("SYNC: could not clean the queue on {}: {}", side(c), e.getMessage());
        }
    }


    // =========================================================
    // FULL COMPARISON (startup): repair drift, local wins
    // =========================================================

    private record FailedRow(SyncTable table, String rowJson, boolean toCloud, String error) {
    }

    private void reconcileTable(Connection local, Connection cloud, SyncTable t, List<FailedRow> failures)
            throws SQLException {

        if (MERGE_DOUBLES.contains(t.name()) && !t.naturalKeys().isEmpty()) {
            resolveSameRecordDifferentId(local, cloud, t);
        }

        Map<String, String> localRows = rowHashes(local, t, true);
        Map<String, String> cloudRows = rowHashes(cloud, t, false);

        // Edited since the queues were exchanged: those records follow through the queue, not here.
        Set<String> moving = pendingKeys(local, t);
        moving.addAll(pendingKeys(cloud, t));
        localRows.keySet().removeAll(moving);
        cloudRows.keySet().removeAll(moving);

        List<String> toCloud = new ArrayList<>();
        List<String> toLocal = new ArrayList<>();
        List<String> clashes = new ArrayList<>();
        for (Map.Entry<String, String> e : localRows.entrySet()) {
            String cloudHash = cloudRows.get(e.getKey());
            if (cloudHash == null) {
                toCloud.add(e.getKey());
            } else if (!cloudHash.equals(e.getValue())) {
                toCloud.add(e.getKey());
                clashes.add(e.getKey());
            }
        }
        for (String key : cloudRows.keySet()) {
            if (!localRows.containsKey(key)) {
                toLocal.add(key);
            }
        }

        if (toCloud.isEmpty() && toLocal.isEmpty()) {
            return;
        }

        if (!clashes.isEmpty()) {
            backupRows(cloud, t, clashes, "local wins: same id, different data");
        }
        int failedBefore = failures.size();
        copyRows(local, cloud, t, toCloud, true, failures);
        copyRows(cloud, local, t, toLocal, false, failures);

        log.info("SYNC check {}: {} sent to cloud ({} replaced, backed up), {} received from cloud, {} failed",
                t.name(), toCloud.size(), clashes.size(), toLocal.size(), failures.size() - failedBefore);
    }

    /**
     * Rows with the same natural key (a unique column such as the holiday's date)
     * but a different id on each side are one record stored twice. Local wins: the cloud copy
     * is backed up and removed, then the local row is sent up by the normal comparison.
     */
    private void resolveSameRecordDifferentId(Connection local, Connection cloud, SyncTable t)
            throws SQLException {
        Set<String> dropSet = new LinkedHashSet<>();
        for (List<String> naturalKey : t.naturalKeys()) {
            Map<String, String> localKeys = naturalKeyToId(local, t, naturalKey);
            Map<String, String> cloudKeys = naturalKeyToId(cloud, t, naturalKey);
            for (Map.Entry<String, String> e : localKeys.entrySet()) {
                String cloudKey = cloudKeys.get(e.getKey());
                if (cloudKey != null && !cloudKey.equals(e.getValue())) {
                    dropSet.add(cloudKey);
                }
            }
        }
        if (dropSet.isEmpty()) {
            return;
        }
        List<String> drop = new ArrayList<>(dropSet);
        backupRows(cloud, t, drop, "local wins: same record, different id");

        int removed = 0;
        cloud.setAutoCommit(false);
        try {
            setLocal(cloud, "app.sync_origin", INTO_CLOUD);
            for (String key : drop) {
                Savepoint sp = cloud.setSavepoint();
                try (PreparedStatement ps = cloud.prepareStatement(
                        "DELETE FROM " + t.ref() + " x WHERE " + t.keyExpr("x") + " = ?")) {
                    ps.setString(1, key);
                    removed += ps.executeUpdate();
                    cloud.releaseSavepoint(sp);
                } catch (SQLException e) {
                    cloud.rollback(sp);
                    log.warn("SYNC check {}: cloud duplicate id {} kept ({})", t.name(), key,
                            limit(e.getMessage(), 200));
                }
            }
            cloud.commit();
        } finally {
            cloud.setAutoCommit(true);
        }
        log.info("SYNC check {}: removed {} cloud duplicates that use a different id than local",
                t.name(), removed);
    }

    /** Keys (as in keyExpr) of a table's records with a change waiting in this side's queue. */
    private Set<String> pendingKeys(Connection c, SyncTable t) throws SQLException {
        String key = t.primaryKey().size() == 1
                ? "payload ->> '" + t.primaryKey().get(0).replace("'", "''") + "'"
                : "jsonb_build_array(" + t.primaryKey().stream().map(k -> "payload -> '" + k.replace("'", "''") + "'")
                        .collect(Collectors.joining(", ")) + ")::text";
        Set<String> keys = new HashSet<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT DISTINCT " + key + " FROM sync_change_log "
                + "WHERE table_name = ? AND sync_status = 'PENDING'")) {
            ps.setString(1, t.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    keys.add(rs.getString(1));
                }
            }
        }
        return keys;
    }

    /** natural key value -> primary key, for rows where the natural key is fully filled in. */
    private Map<String, String> naturalKeyToId(Connection c, SyncTable t, List<String> naturalKey)
            throws SQLException {
        Map<String, String> keys = new HashMap<>();
        String value = "jsonb_build_array(" + naturalKey.stream().map(col -> "x." + quote(col))
                .collect(Collectors.joining(", ")) + ")::text";
        String filled = naturalKey.stream().map(col -> "x." + quote(col) + " IS NOT NULL")
                .collect(Collectors.joining(" AND "));
        c.setAutoCommit(false);
        try (Statement st = c.createStatement()) {
            setLocal(c, "TimeZone", "UTC");
            try (ResultSet rs = st.executeQuery("SELECT " + value + ", " + t.keyExpr("x") + " FROM "
                    + t.ref() + " x WHERE " + filled)) {
                while (rs.next()) {
                    keys.put(rs.getString(1), rs.getString(2));
                }
            }
            c.commit();
        } finally {
            c.setAutoCommit(true);
        }
        return keys;
    }

    /** primary key -> fingerprint of the row (shared columns only, times in UTC). */
    private Map<String, String> rowHashes(Connection c, SyncTable t, boolean localSide) throws SQLException {
        Set<String> ignore = new LinkedHashSet<>(t.extraOn(localSide));
        Map<String, String> hashes = new HashMap<>();
        c.setAutoCommit(false);
        try {
            setLocal(c, "TimeZone", "UTC");
            try (PreparedStatement ps = c.prepareStatement("SELECT " + t.keyExpr("x")
                    + ", md5((to_jsonb(x) - ?::text[])::text) FROM " + t.ref() + " x")) {
                ps.setArray(1, c.createArrayOf("text", ignore.toArray()));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        hashes.put(rs.getString(1), rs.getString(2));
                    }
                }
            }
            c.commit();
        } finally {
            c.setAutoCommit(true);
        }
        return hashes;
    }

    private void backupRows(Connection cloud, SyncTable t, List<String> keys, String reason)
            throws SQLException {
        for (List<String> chunk : chunks(keys, KEY_CHUNK)) {
            try (PreparedStatement ps = cloud.prepareStatement(
                    "INSERT INTO sync_conflict_backup (table_name, record_key, reason, payload) "
                            + "SELECT ?, " + t.keyExpr("x") + ", ?, to_jsonb(x) FROM " + t.ref() + " x "
                            + "WHERE " + t.keyExpr("x") + " = ANY (?)")) {
                ps.setString(1, t.name());
                ps.setString(2, reason);
                ps.setArray(3, cloud.createArrayOf("text", chunk.toArray()));
                ps.executeUpdate();
            }
        }
    }

    private void copyRows(Connection src, Connection dst, SyncTable t, List<String> keys,
                          boolean toCloud, List<FailedRow> failures) throws SQLException {
        String origin = toCloud ? INTO_CLOUD : INTO_LOCAL;
        Array srcExtra = src.createArrayOf("text", t.extraOn(!toCloud).toArray());

        for (List<String> chunk : chunks(keys, ROW_BATCH)) {
            String rowsJson;
            try (PreparedStatement ps = src.prepareStatement(
                    "SELECT COALESCE(jsonb_agg(to_jsonb(x) - ?::text[]), '[]'::jsonb)::text FROM "
                            + t.ref() + " x WHERE " + t.keyExpr("x") + " = ANY (?)")) {
                ps.setArray(1, srcExtra);
                ps.setArray(2, src.createArrayOf("text", chunk.toArray()));
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    rowsJson = rs.getString(1);
                }
            }

            if (!toCloud) {
                received.add(t.name());
            }
            dst.setAutoCommit(false);
            try {
                setLocal(dst, "app.sync_origin", origin);
                Savepoint whole = dst.setSavepoint();
                try {
                    upsertRows(dst, t, t.columns(), rowsJson);
                    dst.releaseSavepoint(whole);
                } catch (SQLException batchError) {
                    // Find the rows that fail and keep the rest.
                    dst.rollback(whole);
                    for (JsonNode row : readArray(rowsJson)) {
                        Savepoint one = dst.setSavepoint();
                        try {
                            upsertRows(dst, t, t.columns(), "[" + row + "]");
                            dst.releaseSavepoint(one);
                        } catch (SQLException rowError) {
                            dst.rollback(one);
                            failures.add(new FailedRow(t, row.toString(), toCloud, rowError.getMessage()));
                        }
                    }
                }
                dst.commit();
            } catch (SQLException e) {
                dst.rollback();
                throw e;
            } finally {
                dst.setAutoCommit(true);
            }
        }
    }

    /** Rows that failed (usually a parent that arrived later) get one more try at the end. */
    private void retryFailedRows(Connection local, Connection cloud, List<FailedRow> failures)
            throws SQLException {
        List<FailedRow> stillFailing = new ArrayList<>();
        for (FailedRow f : failures) {
            Connection dst = f.toCloud() ? cloud : local;
            dst.setAutoCommit(false);
            try {
                setLocal(dst, "app.sync_origin", f.toCloud() ? INTO_CLOUD : INTO_LOCAL);
                upsertRows(dst, f.table(), f.table().columns(), "[" + f.rowJson() + "]");
                dst.commit();
            } catch (SQLException e) {
                dst.rollback();
                stillFailing.add(new FailedRow(f.table(), f.rowJson(), f.toCloud(), e.getMessage()));
            } finally {
                dst.setAutoCommit(true);
            }
        }
        uncopiedRows = stillFailing.size();
        for (FailedRow f : stillFailing) {
            JsonNode row = readTree(f.rowJson());
            String key = f.table().primaryKey().stream()
                    .map(c -> row == null ? "?" : row.path(c).asText())
                    .collect(Collectors.joining(","));
            log.warn("SYNC check {}: row {} could not be copied {}: {}", f.table().name(), key,
                    f.toCloud() ? "to the cloud" : "to local", limit(f.error(), 300));
        }
    }


    // =========================================================
    // SQL HELPERS
    // =========================================================

    /** INSERT … ON CONFLICT (primary key) DO UPDATE for a JSON array of rows. */
    private void upsertRows(Connection c, SyncTable t, List<String> cols, String rowsJson) throws SQLException {
        String colList = cols.stream().map(SyncEngine::quote).collect(Collectors.joining(", "));
        List<String> updates = cols.stream()
                .filter(col -> !t.primaryKey().contains(col))
                .map(col -> quote(col) + " = EXCLUDED." + quote(col))
                .toList();
        String sql = "INSERT INTO " + t.ref() + " (" + colList + ") OVERRIDING SYSTEM VALUE "
                + "SELECT " + colList + " FROM jsonb_populate_recordset(NULL::" + t.ref() + ", ?::jsonb) "
                + "ON CONFLICT (" + t.primaryKey().stream().map(SyncEngine::quote)
                .collect(Collectors.joining(", ")) + ") "
                + (updates.isEmpty() ? "DO NOTHING" : "DO UPDATE SET " + String.join(", ", updates));
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, rowsJson);
            ps.executeUpdate();
        }
    }

    private void deleteRow(Connection c, SyncTable t, String rowJson) throws SQLException {
        String match = t.primaryKey().stream()
                .map(col -> "x." + quote(col) + " = r." + quote(col))
                .collect(Collectors.joining(" AND "));
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + t.ref()
                + " x USING jsonb_populate_record(NULL::" + t.ref() + ", ?::jsonb) r WHERE " + match)) {
            ps.setString(1, rowJson);
            ps.executeUpdate();
        }
    }

    /** set_config(…, true): lasts only until the current transaction ends. */
    private static void setLocal(Connection c, String name, String value) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT set_config(?, ?, true)")) {
            ps.setString(1, name);
            ps.setString(2, value);
            ps.execute();
        }
    }

    private static String quote(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    private String side(Connection c) {
        try {
            String url = c.getMetaData().getURL();
            return url != null && url.equals(cloudUrl) ? "cloud" : "local";
        } catch (SQLException e) {
            return "?";
        }
    }

    private List<JsonNode> readArray(String json) {
        List<JsonNode> rows = new ArrayList<>();
        JsonNode node = readTree(json);
        if (node != null) {
            node.forEach(rows::add);
        }
        return rows;
    }

    private JsonNode readTree(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    private static <T> List<List<T>> chunks(List<T> items, int size) {
        List<List<T>> out = new ArrayList<>();
        for (int i = 0; i < items.size(); i += size) {
            out.add(items.subList(i, Math.min(items.size(), i + size)));
        }
        return out;
    }

    private static String limit(String text, int max) {
        if (text == null) {
            return null;
        }
        return text.length() <= max ? text : text.substring(0, max);
    }
}
