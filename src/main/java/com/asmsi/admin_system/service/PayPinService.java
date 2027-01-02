package com.asmsi.admin_system.service;

import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.entity.UserPayPin;
import com.asmsi.admin_system.repository.UserPayPinRepository;
import com.asmsi.admin_system.repository.UserRepository;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.function.BooleanSupplier;

/**
 * The PIN in front of a person's own pay (My HR, payslips and their contract), so someone else using their
 * open account does not see it. The amounts are left out of the page until the PIN is entered, and are hidden
 * again after {@link #MINUTES} minutes. The first PIN needs the password; a forgotten one also a code by email,
 * or an administrator resets it on the Users page.
 */
@Service
public class PayPinService {

    public static final int MINUTES = 5;
    private static final int MAX_TRIES = 5, LOCK_MINUTES = 15, CODE_MINUTES = 10, RESEND_SECONDS = 45;
    private static final String OPEN = "cbm.payOpen", CODE = "cbm.payCode", NEXT = "cbm.payNext";

    private record Open(Long userId, long until) implements java.io.Serializable {}
    private record Code(Long userId, String code, String to, long at) implements java.io.Serializable {}

    private final UserPayPinRepository pins;
    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final EmailService email;

    public PayPinService(UserPayPinRepository pins, UserRepository users, PasswordEncoder encoder, EmailService email) {
        this.pins = pins; this.users = users; this.encoder = encoder; this.email = email;
    }

    private static long now() { return Instant.now().getEpochSecond(); }

    public boolean hasPin(Long userId) { return pins.findById(userId).map(p -> p.pinHash != null).orElse(false); }
    /** Accounts with a PIN. */
    public java.util.Set<Long> withPin() {
        java.util.Set<Long> s = new java.util.HashSet<>();
        pins.findAll().forEach(p -> { if (p.pinHash != null) s.add(p.userId); });
        return s;
    }
    public boolean canEmail() { return email.isConfigured(); }

    /** Seconds the amounts stay visible; 0 = hidden. */
    public long secondsLeft(User me, HttpSession session) {
        return me != null && session.getAttribute(OPEN) instanceof Open o && o.userId().equals(me.getId()) ? Math.max(0, o.until() - now()) : 0;
    }
    public boolean isOpen(User me, HttpSession session) { return secondsLeft(me, session) > 0; }
    public void hide(HttpSession session) { session.removeAttribute(OPEN); }
    private void open(User me, HttpSession session) { session.setAttribute(OPEN, new Open(me.getId(), now() + MINUTES * 60L)); }

    /** Sends the person to the PIN, and back to this page of ours after it. */
    public String ask(String next, HttpSession session) { session.setAttribute(NEXT, next); return "redirect:/MyHR?pin=1"; }
    public void forgetNext(HttpSession session) { session.removeAttribute(NEXT); }
    public String takeNext(HttpSession session) {
        Object n = session.getAttribute(NEXT);
        session.removeAttribute(NEXT);
        return n instanceof String s ? s : "/MyHR";
    }

    public void enter(User me, String pin, HttpSession session) {
        UserPayPin p = row(me.getId());
        if (p.pinHash == null) throw new IllegalArgumentException("Create your PIN first.");
        check(p.userId, "That PIN isn't right.", () -> encoder.matches(digits(pin), p.pinHash));
        open(me, session);
    }

    /** The first PIN. Needs the password, so someone at an open account can't make one. */
    public void create(User me, String password, String pin, String again, HttpSession session) {
        if (hasPin(me.getId())) throw new IllegalArgumentException("You already have a PIN.");
        checkNew(pin, again);
        password(me, password);
        save(me, pin, session);
    }

    public void change(User me, String current, String pin, String again, HttpSession session) {
        checkNew(pin, again);
        enter(me, current, session);
        save(me, pin, session);
    }

    /** Emails a code for a forgotten PIN. */
    public void sendCode(User me, HttpSession session) {
        if (!canEmail()) throw new IllegalArgumentException("Ask an administrator to reset your PIN.");
        User u = users.findById(me.getId()).orElseThrow();
        if (session.getAttribute(CODE) instanceof Code c && c.userId().equals(u.getId()) && c.to().equals(u.getEmail()) && now() - c.at() < RESEND_SECONDS) return;
        String code = Totp.randomDigits();
        String html = "<p>Hello " + MailLayout.esc(u.getName()) + ",</p><p>Your code to make a new payslip PIN is</p>"
                + "<p style='font-size:28px;font-weight:700;letter-spacing:.2em'>" + code + "</p>"
                + "<p>It works for " + CODE_MINUTES + " minutes. If you didn't ask for it, someone may be using your account: change your password.</p>";
        String why = email.trySendHtml(u.getEmail(), null, null, "Your CBM Portal payslip PIN code", MailLayout.page(html, null, null),
                "Your code to make a new payslip PIN is " + code + ". It works for " + CODE_MINUTES + " minutes.");
        if (why != null) throw new IllegalArgumentException("The code couldn't be emailed. Try again, or ask an administrator to reset your PIN.");
        session.setAttribute(CODE, new Code(u.getId(), code, u.getEmail(), now()));
    }

    public void renew(User me, String code, String password, String pin, String again, HttpSession session) {
        checkNew(pin, again);
        password(me, password);
        check(me.getId(), "That code isn't right, or it has expired.", () -> session.getAttribute(CODE) instanceof Code c && c.userId().equals(me.getId())
                && now() - c.at() <= CODE_MINUTES * 60L && Totp.same(c.code(), digits(code)));
        session.removeAttribute(CODE);
        save(me, pin, session);
    }

    /** By an administrator, or when the account is removed: the person makes a new PIN with their password. */
    public void reset(Long userId) { if (pins.existsById(userId)) pins.deleteById(userId); }

    // ---- helpers

    private UserPayPin row(Long userId) {
        return pins.findById(userId).orElseGet(() -> { UserPayPin p = new UserPayPin(); p.userId = userId; return p; });
    }

    private void password(User me, String typed) {
        String hash = users.findById(me.getId()).orElseThrow().getPassword();
        check(me.getId(), "That isn't your portal password.", () -> typed != null && encoder.matches(typed, hash));
    }

    /** One try: wrong ones are counted, and after a few in a row nothing is accepted for a while. One at a time, so tries can't be sent together. */
    private synchronized void check(Long userId, String wrong, BooleanSupplier right) {
        UserPayPin p = row(userId);
        if (p.lockedUntil != null && p.lockedUntil.isAfter(LocalDateTime.now()))
            throw new IllegalArgumentException("Too many wrong tries. Try again after " + LOCK_MINUTES + " minutes.");
        if (right.getAsBoolean()) {
            if (p.lockedUntil != null || p.failedTries != null && p.failedTries > 0) { p.failedTries = 0; p.lockedUntil = null; pins.save(p); }
            return;
        }
        p.failedTries = (p.failedTries == null ? 0 : p.failedTries) + 1;
        if (p.failedTries >= MAX_TRIES) { p.failedTries = 0; p.lockedUntil = LocalDateTime.now().plusMinutes(LOCK_MINUTES); }
        pins.save(p);
        throw new IllegalArgumentException(wrong);
    }

    private static void checkNew(String pin, String again) {
        if (pin == null || !pin.matches("\\d{6}")) throw new IllegalArgumentException("The PIN must be 6 digits.");
        if (!pin.equals(again)) throw new IllegalArgumentException("The two PINs are not the same.");
        if (pin.chars().distinct().count() < 3 || "0123456789".contains(pin) || "9876543210".contains(pin)) throw new IllegalArgumentException("Choose a PIN that is harder to guess.");
    }

    private void save(User me, String pin, HttpSession session) {
        UserPayPin p = row(me.getId());
        p.pinHash = encoder.encode(pin); p.failedTries = 0; p.lockedUntil = null; p.updatedAt = LocalDateTime.now();
        pins.save(p);
        open(me, session);
        users.findById(me.getId()).ifPresent(u -> email.sendHtml(u.getEmail(), null, null, "Your payslip PIN was set",
                MailLayout.page("<p>Hello " + MailLayout.esc(u.getName()) + ",</p><p>A new PIN was set for your pay in My HR. If this wasn't you, change your password and tell an administrator.</p>", email.link("/MyHR"), "Open My HR"),
                "A new PIN was set for your pay in My HR. If this wasn't you, change your password and tell an administrator.\n\n" + email.link("/MyHR")));
    }

    private static String digits(String s) { return s == null ? "" : s.replaceAll("\\D", ""); }
}
