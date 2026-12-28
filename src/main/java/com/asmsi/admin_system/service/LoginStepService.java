package com.asmsi.admin_system.service;

import com.asmsi.admin_system.entity.LoginDevice;
import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.entity.UserLoginStep;
import com.asmsi.admin_system.repository.UserLoginStepRepository;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.qrcode.QRCodeWriter;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Base64;

/**
 * Second step at sign-in: a code from an authenticator app (set up under My profile) or a code sent by
 * email. Admin › Settings makes it required for everyone, by email unless they use the app; otherwise each
 * person chooses. Once entered, that browser isn't asked again for the number of days set there. An
 * administrator can reset it for someone who lost their phone (Users page).
 */
@Service
public class LoginStepService {

    public static final int MAX_TRIES = 5;
    /** Set at sign-in until the code is entered; see LoginStepFilter. */
    public static final String PENDING = "cbm.loginStep";
    /** Set when the emailed code couldn't be sent, so the code page says so. */
    public static final String SEND_ERROR = "cbm.loginCodeNotSent";
    private static final String CODE = "cbm.loginCode";
    private static final int CODE_MINUTES = 10, LOCK_MINUTES = 15, RESEND_SECONDS = 45;

    private final UserLoginStepRepository repo;
    private final EmailService email;
    private final com.asmsi.admin_system.admin.SettingsService settings;
    private final com.asmsi.admin_system.repository.LoginDeviceRepository devices;

    /** LOGIN_CODE_REQUIRED=false on the server lets people in again when the portal's email stops working. */
    @org.springframework.beans.factory.annotation.Value("${login.code.required:true}")
    private boolean allowRequired = true;

    public LoginStepService(UserLoginStepRepository repo, EmailService email, com.asmsi.admin_system.admin.SettingsService settings,
                            com.asmsi.admin_system.repository.LoginDeviceRepository devices) {
        this.repo = repo; this.email = email; this.settings = settings; this.devices = devices;
    }

    /** Everyone needs a code. Not while email isn't set up, because nobody could receive one. */
    public boolean isRequired() { return allowRequired && email.isConfigured() && settings.app().isLoginCodeRequired(); }

    /** This account is asked for a code: it turned one on, or everyone needs one. */
    public boolean needed(Long userId) { return isRequired() || isOn(userId); }

    // ---- browsers where the code was already entered

    public int days() { return settings.app().getLoginCodeDays(); }

    private static String cookieName(User u) { return "cbm_device_" + u.getId(); }

    private String deviceHash(String token, User u) {
        try {
            String all = token + "|" + u.getPassword() + "|" + u.getEmail() + "|" + (of(u.getId()).isApp() ? UserLoginStep.APP : UserLoginStep.EMAIL);
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(all.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    /** The code was entered in this browser within the last {@link #days()} days. */
    public boolean knownDevice(User u, HttpServletRequest request) {
        if (days() == 0 || request.getCookies() == null) return false;
        for (Cookie c : request.getCookies()) {
            if (!cookieName(u).equals(c.getName()) || c.getValue() == null || c.getValue().length() < 32) continue;
            String hash = deviceHash(c.getValue(), u);
            for (LoginDevice d : devices.findByUserId(u.getId()))
                if (d.expiresAt.isAfter(LocalDateTime.now()) && Totp.same(d.tokenHash, hash)) return true;
        }
        return false;
    }

    /** Remembers this browser after a correct code. */
    @Transactional
    public void rememberDevice(User u, HttpServletRequest request, HttpServletResponse response) {
        int days = days();
        if (days == 0) return;
        devices.deleteByExpiresAtBefore(LocalDateTime.now());
        byte[] raw = new byte[32];
        new java.security.SecureRandom().nextBytes(raw);
        String token = java.util.HexFormat.of().formatHex(raw);
        LoginDevice d = new LoginDevice();
        d.userId = u.getId(); d.tokenHash = deviceHash(token, u); d.expiresAt = LocalDateTime.now().plusDays(days);
        devices.save(d);
        response.addHeader("Set-Cookie", org.springframework.http.ResponseCookie.from(cookieName(u), token).httpOnly(true).secure(request.isSecure())
                .sameSite("Lax").path("/").maxAge(java.time.Duration.ofDays(days)).build().toString());
    }

    /** Asks for a code again on every browser. */
    @Transactional
    public void forgetDevices(Long userId) { devices.deleteByUserId(userId); }

    public UserLoginStep of(Long userId) {
        return repo.findById(userId).orElseGet(() -> { UserLoginStep s = new UserLoginStep(); s.userId = userId; return s; });
    }

    public boolean isOn(Long userId) { return repo.findById(userId).map(UserLoginStep::isOn).orElse(false); }

    private record Sent(String code, String to, long at) implements java.io.Serializable {}

    /** Emails a code and keeps it in the session. Not sent again within 45 seconds. Returns null, or why it wasn't sent. */
    public String sendCode(User u, HttpSession session) {
        if (session.getAttribute(CODE) instanceof Sent s && s.to().equals(u.getEmail()) && Instant.now().getEpochSecond() - s.at() < RESEND_SECONDS) return null;
        String code = Totp.randomDigits();
        String html = "<p>Hello " + MailLayout.esc(u.getName()) + ",</p><p>Your CBM Portal sign-in code is</p>"
                + "<p style='font-size:28px;font-weight:700;letter-spacing:.2em'>" + code + "</p>"
                + "<p>It works for " + CODE_MINUTES + " minutes. If you didn't try to sign in, change your password.</p>";
        String why = email.trySendHtml(u.getEmail(), null, null, "Your CBM Portal sign-in code", MailLayout.page(html, null, null),
                "Your CBM Portal sign-in code is " + code + ". It works for " + CODE_MINUTES + " minutes.");
        if (why == null) session.setAttribute(CODE, new Sent(code, u.getEmail(), Instant.now().getEpochSecond()));
        return why;
    }

    private boolean emailCodeOk(User u, String code, HttpSession session) {
        if (!(session.getAttribute(CODE) instanceof Sent s) || !s.to().equals(u.getEmail())) return false;
        if (Instant.now().getEpochSecond() - s.at() > CODE_MINUTES * 60L || !Totp.same(s.code(), code)) return false;
        session.removeAttribute(CODE);
        return true;
    }

    /** Checks the code at sign-in. Throws with the message to show when it isn't accepted. */
    @Transactional(noRollbackFor = IllegalArgumentException.class)
    public void verify(User u, String typed, HttpSession session) {
        UserLoginStep s = of(u.getId());
        if (!needed(u.getId())) return;
        if (s.lockedUntil != null && s.lockedUntil.isAfter(LocalDateTime.now()))
            throw new IllegalArgumentException("Too many wrong codes. Try again after " + LOCK_MINUTES + " minutes, or ask an administrator to reset your sign-in code.");
        String code = typed == null ? "" : typed.replaceAll("\\D", "");
        boolean ok;
        if (s.isApp()) {
            Long step = Totp.match(s.secret, code, Instant.now().getEpochSecond(), s.lastStep);
            ok = step != null;
            if (ok) s.lastStep = step;
        } else ok = emailCodeOk(u, code, session);
        if (ok) { s.failedTries = 0; s.lockedUntil = null; repo.save(s); return; }
        s.failedTries = (s.failedTries == null ? 0 : s.failedTries) + 1;
        if (s.failedTries >= MAX_TRIES) { s.failedTries = 0; s.lockedUntil = LocalDateTime.now().plusMinutes(LOCK_MINUTES); session.removeAttribute(CODE); }
        repo.save(s);
        throw new IllegalArgumentException("That code isn't right, or it has expired.");
    }

    // ---- setting it up (My profile)

    @Transactional
    public void startApp(Long userId) {
        UserLoginStep s = of(userId);
        s.pendingSecret = Totp.newSecret();
        repo.save(s);
    }

    @Transactional
    public void confirmApp(Long userId, String typed) {
        UserLoginStep s = of(userId);
        if (s.pendingSecret == null) throw new IllegalArgumentException("Start again: show the QR code first.");
        Long step = Totp.match(s.pendingSecret, typed == null ? "" : typed.replaceAll("\\D", ""), Instant.now().getEpochSecond(), null);
        if (step == null) throw new IllegalArgumentException("That code doesn't match. Check that the phone's time is set automatically, then type the newest code.");
        s.secret = s.pendingSecret; s.pendingSecret = null; s.lastStep = step;
        turnOn(s, UserLoginStep.APP);
    }

    @Transactional
    public void confirmEmail(User u, String typed, HttpSession session) {
        if (!emailCodeOk(u, typed == null ? "" : typed.replaceAll("\\D", ""), session))
            throw new IllegalArgumentException("That code isn't right, or it has expired. Send a new one.");
        UserLoginStep s = of(u.getId());
        s.secret = null; s.pendingSecret = null; s.lastStep = null;
        turnOn(s, UserLoginStep.EMAIL);
    }

    private void turnOn(UserLoginStep s, String method) {
        s.method = method; s.failedTries = 0; s.lockedUntil = null; s.turnedOnAt = LocalDateTime.now();
        repo.save(s);
        forgetDevices(s.userId);
    }

    @Transactional
    public void turnOff(Long userId) { repo.findById(userId).ifPresent(repo::delete); forgetDevices(userId); }

    /** QR code (PNG data URL) that the authenticator app scans. */
    public String qr(String username, String secret) {
        try {
            String label = URLEncoder.encode("CBM Portal:" + username, StandardCharsets.UTF_8).replace("+", "%20");
            String uri = "otpauth://totp/" + label + "?secret=" + secret + "&issuer=CBM%20Portal";
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            MatrixToImageWriter.writeToStream(new QRCodeWriter().encode(uri, BarcodeFormat.QR_CODE, 220, 220), "PNG", out);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
        } catch (Exception e) { throw new IllegalStateException("The QR code couldn't be made.", e); }
    }
}
