package com.asmsi.admin_system.service;

import com.asmsi.admin_system.accounting.PaymentApprover;
import com.asmsi.admin_system.accounting.PaymentApproverRepository;
import com.asmsi.admin_system.entity.FlowAssignment;
import com.asmsi.admin_system.entity.QuoteApprover;
import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.inventory.CanvassSigner;
import com.asmsi.admin_system.inventory.CanvassSignerRepository;
import com.asmsi.admin_system.repository.FlowAssignmentRepository;
import com.asmsi.admin_system.repository.QuoteApproverRepository;
import jakarta.annotation.PostConstruct;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.action.spi.AfterTransactionCompletionProcess;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.event.service.spi.EventListenerRegistry;
import org.hibernate.event.spi.*;
import org.hibernate.persister.entity.EntityPersister;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Who approves, checks and signs what, kept in memory.
 *
 * The database is far away (every query is a round trip), and these small lists were read several times on
 * every page: by the sidebar count, the access checks and the Approvals page. They change only when someone
 * edits a user or the org chart, so they are read once and kept until any of them is saved or deleted through
 * the app (then dropped at once, and again when that save commits). As a safety net, nothing is kept longer than
 * {@link #TTL_MS}, which also covers a second copy of the app writing to the same database.
 *
 * Only plain ids and step names are kept here, never entities. The list of approved users is kept for one
 * request only, so a page sees the same people it would have loaded itself.
 */
@Component
public class RosterCache implements PostInsertEventListener, PostUpdateEventListener, PostDeleteEventListener {

    static final long TTL_MS = 60_000;
    private static final String USERS_KEY = RosterCache.class.getName() + ".users";
    private static final Set<Class<?>> WATCHED = Set.of(FlowAssignment.class, QuoteApprover.class, PaymentApprover.class, CanvassSigner.class);

    private record Entry(Object value, long at) {}

    private final Map<String, Entry> kept = new ConcurrentHashMap<>();
    private final AtomicLong generation = new AtomicLong();
    private final EntityManagerFactory emf;
    private final FlowAssignmentRepository flows;
    private final QuoteApproverRepository quoteApprovers;
    private final PaymentApproverRepository paymentApprovers;
    private final CanvassSignerRepository canvassSigners;

    public RosterCache(EntityManagerFactory emf, @Lazy FlowAssignmentRepository flows, @Lazy QuoteApproverRepository quoteApprovers,
                       @Lazy PaymentApproverRepository paymentApprovers, @Lazy CanvassSignerRepository canvassSigners) {
        this.emf = emf; this.flows = flows; this.quoteApprovers = quoteApprovers;
        this.paymentApprovers = paymentApprovers; this.canvassSigners = canvassSigners;
    }

    @PostConstruct
    void register() {
        EventListenerRegistry r = emf.unwrap(SessionFactoryImplementor.class).getServiceRegistry().getService(EventListenerRegistry.class);
        r.appendListeners(EventType.POST_INSERT, this);
        r.appendListeners(EventType.POST_UPDATE, this);
        r.appendListeners(EventType.POST_DELETE, this);
    }

    // ---------------------------------------------------------------- the lists

    /** Flow step name → ids of the people ticked for it. Steps nobody is ticked for are absent. */
    public Map<String, Set<Long>> flowSteps() {
        return keep("flows", () -> group(flows.findAll(), a -> a.step, a -> a.userId));
    }

    /** Ids of the people ticked to approve quotations. */
    public Set<Long> quoteApproverIds() {
        return keep("quote", () -> ids(quoteApprovers.findAll(), a -> a.userId));
    }

    /** Ids of the people ticked to approve payment vouchers. */
    public Set<Long> paymentApproverIds() {
        return keep("payment", () -> ids(paymentApprovers.findAll(), a -> a.userId));
    }

    /** Canvass step → ids of the people set to sign it. */
    public Map<String, Set<Long>> canvassSteps() {
        return keep("canvass", () -> group(canvassSigners.findAll(), s -> s.step, s -> s.userId));
    }

    /** The approved users, loaded once per request (outside a request: every time). */
    @SuppressWarnings("unchecked")
    public List<User> approvedUsers(Supplier<List<User>> load) {
        RequestAttributes req = RequestContextHolder.getRequestAttributes();
        if (req == null) return load.get();
        Object have = req.getAttribute(USERS_KEY, RequestAttributes.SCOPE_REQUEST);
        if (have instanceof List<?> l) return (List<User>) l;
        List<User> got = List.copyOf(load.get());
        req.setAttribute(USERS_KEY, got, RequestAttributes.SCOPE_REQUEST);
        return got;
    }

    /** Drops everything kept, so the next read goes to the database. */
    public void clear() {
        generation.incrementAndGet();
        kept.clear();
        RequestAttributes req = RequestContextHolder.getRequestAttributes();
        if (req != null) req.removeAttribute(USERS_KEY, RequestAttributes.SCOPE_REQUEST);
    }

    @SuppressWarnings("unchecked")
    private <T> T keep(String key, Supplier<T> load) {
        long now = System.currentTimeMillis();
        Entry e = kept.get(key);
        if (e != null && now - e.at < TTL_MS) return (T) e.value;
        long gen = generation.get();
        T value = load.get();
        // Keep it only if nothing was saved while it loaded; otherwise it may already be out of date.
        if (generation.get() == gen) kept.put(key, new Entry(value, now));
        return value;
    }

    private static <A> Set<Long> ids(List<A> rows, java.util.function.Function<A, Long> id) {
        Set<Long> out = new HashSet<>();
        for (A a : rows) if (id.apply(a) != null) out.add(id.apply(a));
        return Collections.unmodifiableSet(out);
    }

    private static <A> Map<String, Set<Long>> group(List<A> rows, java.util.function.Function<A, String> step, java.util.function.Function<A, Long> id) {
        Map<String, Set<Long>> out = new HashMap<>();
        for (A a : rows) if (step.apply(a) != null && id.apply(a) != null) out.computeIfAbsent(step.apply(a), k -> new HashSet<>()).add(id.apply(a));
        out.replaceAll((k, v) -> Collections.unmodifiableSet(v));
        return Collections.unmodifiableMap(out);
    }

    // ---------------------------------------------------------------- dropping it when something changes

    @Override public void onPostInsert(PostInsertEvent e) { changed(e.getEntity(), e.getSession()); }
    @Override public void onPostUpdate(PostUpdateEvent e) { changed(e.getEntity(), e.getSession()); }
    @Override public void onPostDelete(PostDeleteEvent e) { changed(e.getEntity(), e.getSession()); }
    @Override public boolean requiresPostCommitHandling(EntityPersister persister) { return false; }

    private void changed(Object entity, EventSource session) {
        if (entity instanceof User) {
            RequestAttributes req = RequestContextHolder.getRequestAttributes();
            if (req != null) req.removeAttribute(USERS_KEY, RequestAttributes.SCOPE_REQUEST);
            return;
        }
        if (entity == null || !WATCHED.contains(entity.getClass())) return;
        clear();
        // Again once the change is committed, in case another page read the old list in between.
        session.getActionQueue().registerProcess((AfterTransactionCompletionProcess) (success, s) -> clear());
    }
}
