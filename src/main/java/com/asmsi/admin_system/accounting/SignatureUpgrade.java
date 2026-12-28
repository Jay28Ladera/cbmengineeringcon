package com.asmsi.admin_system.accounting;

import com.asmsi.admin_system.sync.SyncSite;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Client billing signatures used to be PostgreSQL large objects (column approved_sig), which stay behind when rows are
 * copied to another database. Copies them into the row, once. The old column and objects are left as they were. Only on
 * the website, which has the objects; the office server gets the result through the sync.
 */
@Component
public class SignatureUpgrade implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(SignatureUpgrade.class);
    private final JdbcTemplate jdbc;
    private final SyncSite site;
    public SignatureUpgrade(JdbcTemplate jdbc, SyncSite site) { this.jdbc = jdbc; this.site = site; }

    @Override @Transactional
    public void run(ApplicationArguments args) {
        if (site.isOffice()) return;
        Integer old = jdbc.queryForObject("select count(*) from information_schema.columns where table_schema = 'public'"
                + " and table_name = 'acc_client_billing' and column_name = 'approved_sig' and udt_name = 'oid'", Integer.class);
        if (old == null || old == 0) return;
        int n = jdbc.update("update acc_client_billing b set approved_sig_data = lo_get(b.approved_sig) where b.approved_sig is not null"
                + " and b.approved_sig_data is null and exists (select 1 from pg_largeobject_metadata m where m.oid = b.approved_sig)");
        if (n > 0) log.info("Client billing: {} signatures moved into their records", n);
    }
}
