package com.asmsi.admin_system.pos;

import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.service.FlowService;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Supervisor approval at the till: voids, returns, cash taken out and discounts above the store's limit.
 * Supervisors are the people with the step "Approves store voids, returns and discounts" (org chart or Users)
 * and administrators. They approve with their own PIN, so they never type their password on the cashier's computer.
 */
@Service
public class PosApprovalService {
    private static final int TRIES = 5, LOCK_MINUTES = 15;
    private final FlowService flows;
    private final PosPinRepository pins;
    private final PasswordEncoder encoder;

    public PosApprovalService(FlowService flows, PosPinRepository pins, PasswordEncoder encoder) { this.flows = flows; this.pins = pins; this.encoder = encoder; }

    public boolean supervisor(User u) { return flows.canOrAdmin(u, FlowService.Step.POS_SUPERVISE); }

    public record Approver(Long id, String name) {}
    /** People who can approve and have set a PIN. */
    public List<Approver> approvers() {
        Set<Long> set = new HashSet<>();
        pins.findAll().forEach(p -> set.add(p.userId));
        return flows.people(FlowService.Step.POS_SUPERVISE).stream().filter(u -> set.contains(u.getId())).map(u -> new Approver(u.getId(), nameOf(u))).toList();
    }
    public boolean hasPin(User u) { return pins.existsById(u.getId()); }

    /** The approver's name; null when no approval was given. Saved in its own step, so wrong tries count even if the sale fails. */
    public String authorize(User actor, Long approverId, String pin) {
        if (supervisor(actor)) return nameOf(actor);
        if (approverId == null || PosFmt.blank(pin)) return null;
        User a = flows.people(FlowService.Step.POS_SUPERVISE).stream().filter(u -> u.getId().equals(approverId)).findFirst()
                .orElseThrow(() -> new PosException("That person can't approve store transactions.", true));
        PosPin p = pins.findById(approverId).orElseThrow(() -> new PosException(nameOf(a) + " has not set a PIN yet (Store POS › Settings).", true));
        LocalDateTime now = LocalDateTime.now();
        if (p.lockedUntil != null && now.isBefore(p.lockedUntil)) throw new PosException("Too many wrong PINs. Try again in " + LOCK_MINUTES + " minutes, or ask another supervisor.", true);
        if (!encoder.matches(pin, p.pinHash)) {
            p.failed++;
            if (p.failed >= TRIES) { p.failed = 0; p.lockedUntil = now.plusMinutes(LOCK_MINUTES); }
            pins.save(p);
            throw new PosException("Wrong PIN.", true);
        }
        if (p.failed != 0 || p.lockedUntil != null) { p.failed = 0; p.lockedUntil = null; pins.save(p); }
        return nameOf(a);
    }

    public void setPin(User u, String pin) {
        if (pin == null || !pin.matches("\\d{6}")) throw new PosException("The PIN must be 6 digits.");
        if (pin.chars().distinct().count() < 3) throw new PosException("Choose a PIN that is harder to guess.");
        PosPin p = pins.findById(u.getId()).orElseGet(PosPin::new);
        p.userId = u.getId(); p.pinHash = encoder.encode(pin); p.failed = 0; p.lockedUntil = null;
        pins.save(p);
    }

    static String nameOf(User u) { return PosFmt.cut(PosFmt.blank(u.getName()) ? u.getUsername() : u.getName(), 120); }
}
