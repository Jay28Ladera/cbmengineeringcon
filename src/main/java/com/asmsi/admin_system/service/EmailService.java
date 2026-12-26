package com.asmsi.admin_system.service;

import com.resend.Resend;
import com.resend.services.emails.model.CreateEmailOptions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@Service
public class EmailService {

    private static final Logger log = LoggerFactory.getLogger(EmailService.class);

    @Value("${resend.api.key}")
    private String resendApiKey;

    @Value("${resend.from.email}")
    private String fromEmail;

    /** Public address of the app, e.g. https://portal.cbm.com. Blank = use the address of the current request. */
    @Value("${app.base-url:}")
    private String baseUrl;

    /** The notification bell (looked up when needed, as it uses services that send email themselves). */
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.beans.factory.ObjectProvider<NoticeService> noticeService;

    public void sendApprovalEmail(String toEmail, String fullName) {
        String subject = "Your CBM portal account is approved";
        String body =
                "Dear " + safe(fullName) + ",\n\n" +
                "Your account on the CBM Engineering & Construction management portal has been approved.\n" +
                "You can now sign in at " + appUrl("/login") + "\n\n" +
                "Regards,\nCBM Engineering & Construction";
        sendPlainText(toEmail, subject, body);
    }

    public boolean sendPasswordResetEmail(String toEmail, String token) {
        String resetLink = appUrl("/reset-password?token=" + token);
        String subject = "Reset your CBM portal password";
        String body =
                "Hello,\n\n" +
                "We received a request to reset the password for your CBM portal account.\n" +
                "Open the link below to choose a new password (valid for 15 minutes):\n\n" +
                resetLink + "\n\n" +
                "If you did not request this, you can ignore this email.\n\n" +
                "Regards,\nCBM Engineering & Construction";
        return sendPlainText(toEmail, subject, body);
    }

    /**
     * Sends a plain-text email. Returns false instead of throwing, so a mail outage never
     * blocks the action that triggered it (approving a user used to fail completely).
     */
    public boolean sendPlainText(String toEmail, String subject, String body) {
        if (toEmail == null || toEmail.isBlank()) return false;
        if (resendApiKey == null || resendApiKey.isBlank()) {
            log.warn("Email not sent to {}: resend.api.key is not set", toEmail);
            record(toEmail, subject, "not set up here (RESEND_API_KEY is empty)");
            return false;
        }
        try {
            CreateEmailOptions params = CreateEmailOptions.builder()
                    .from(fromEmail)
                    .to(toEmail.trim())
                    .subject(subject)
                    .text(body)
                    .build();
            new Resend(resendApiKey).emails().send(params);
            log.info("Email sent to {}: {}", toEmail, subject);
            record(toEmail, subject, null);
            return true;
        } catch (Exception e) {
            log.error("Email to {} failed: {}", toEmail, e.getMessage());
            record(toEmail, subject, "Resend said: " + e.getMessage() + " (sender " + fromEmail + ")");
            return false;
        }
    }

    /** Optional "From" for client-facing mail, e.g. "CBM Engineering &lt;quotes@cbm.ph&gt;". Blank = resend.from.email. */
    @Value("${quote.mail.from:}")
    private String quoteFrom;

    /**
     * Sends an HTML email with a plain-text copy, optional CC and Reply-To.
     * Returns false instead of throwing. Without an API key nothing is sent, and the subject and
     * links are written to the log so the flow can still be tried on a developer machine.
     */
    public boolean sendHtml(String to, java.util.List<String> cc, String replyTo, String subject, String html, String text) {
        if (to == null || to.isBlank()) return false;
        // The same message goes to the bell of each recipient who has a portal account, even if the email fails.
        if (noticeService != null) noticeService.ifAvailable(n -> n.fromEmail(to, cc, subject, text));
        if (resendApiKey == null || resendApiKey.isBlank()) return trySendHtml(to, cc, replyTo, subject, html, text) == null; // logs it
        java.util.List<String> ccCopy = cc == null ? null : java.util.List.copyOf(cc);
        Runnable job = () -> {
            // A few tries: Resend refuses bursts (several approvers at once) and the network can drop
            String why = null;
            for (int attempt = 1; attempt <= tries; attempt++) {
                pace();
                why = trySendHtml(to, ccCopy, replyTo, subject, html, text);
                if (why == null || why.contains("API key is invalid") || why.contains("not verified") || attempt == tries) return;
                try { Thread.sleep(attempt * 2000L); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
            }
        };
        // Approval notices go out after the change is saved (never for a change that was rolled back), in the
        // background, so clicking Approve does not wait for the mail server.
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCommit() { queue(job); }
                    });
        } else {
            queue(job);
        }
        return true;
    }

    // ------------------------------------------------------------------ the background queue and the recent list

    /** How many times a background email is tried before it is given up (each try shows in Admin › Settings). */
    @Value("${mail.tries:3}")
    private int tries = 3;

    /** One email at a time, a little apart, so Resend's limit of a few requests a second is never hit. */
    private final java.util.concurrent.ExecutorService outbox = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "email-outbox"); t.setDaemon(true); return t;
    });
    private volatile long lastSend;

    private void queue(Runnable job) {
        try { outbox.submit(job); } catch (java.util.concurrent.RejectedExecutionException e) { job.run(); } // shutting down: send now
    }

    private synchronized void pace() {
        long wait = lastSend + 600 - System.currentTimeMillis();
        if (wait > 0) try { Thread.sleep(wait); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        lastSend = System.currentTimeMillis();
    }

    /** Lets queued emails finish (up to 20 seconds) when the app stops or restarts. */
    @jakarta.annotation.PreDestroy
    void flush() {
        outbox.shutdown();
        try { outbox.awaitTermination(20, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    /** One send attempt, for Admin › Settings. */
    public record Sent(java.time.LocalDateTime at, String to, String subject, String error) {
        public boolean isOk() { return error == null; }
    }

    private final java.util.Deque<Sent> recent = new java.util.concurrent.ConcurrentLinkedDeque<>();

    private void record(String to, String subject, String error) {
        recent.addFirst(new Sent(java.time.LocalDateTime.now(), to, subject, error));
        while (recent.size() > 40) recent.pollLast();
    }

    /** The latest send attempts since the app started, newest first. */
    public java.util.List<Sent> getRecent() { return java.util.List.copyOf(recent); }

    /** Emails waiting in the background queue. */
    public int getQueued() { return outbox instanceof java.util.concurrent.ThreadPoolExecutor x ? x.getQueue().size() : 0; }

    /** Same as {@link #sendHtml}, but returns null when sent, or a short reason it was not sent. */
    public String trySendHtml(String to, java.util.List<String> cc, String replyTo, String subject, String html, String text) {
        if (to == null || to.isBlank()) return "there is no recipient address";
        if (resendApiKey == null || resendApiKey.isBlank()) {
            log.warn("Email NOT sent (resend.api.key is not set) to {} cc {}: {}\n{}", to, cc, subject, text);
            record(to, subject, "not set up here (RESEND_API_KEY is empty)");
            return "email is not set up here (RESEND_API_KEY is empty)";
        }
        String from = quoteFrom == null || quoteFrom.isBlank() ? fromEmail : quoteFrom;
        try {
            var b = CreateEmailOptions.builder()
                    .from(from)
                    .to(to.trim())
                    .subject(subject)
                    .html(html)
                    .text(text);
            if (cc != null && !cc.isEmpty()) b.cc(cc);
            if (replyTo != null && !replyTo.isBlank()) b.replyTo(replyTo.trim());
            new Resend(resendApiKey).emails().send(b.build());
            log.info("Email sent from {} to {} (cc {}): {}", from, to, cc, subject);
            record(to, subject, null);
            return null;
        } catch (Exception e) {
            log.error("Email from {} to {} (cc {}) failed: {}", from, to, cc, e.getMessage());
            String why = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage().replaceAll("\\s+", " ").trim();
            String reason = "Resend said: " + (why.length() > 300 ? why.substring(0, 300) + "…" : why) + " (sender " + from + ")";
            record(to, subject, reason);
            return reason;
        }
    }

    public String link(String path) { return appUrl(path); }

    /** For Admin › Settings: whether mail can be sent here, and from which addresses (no keys shown). */
    public boolean isConfigured() { return resendApiKey != null && !resendApiKey.isBlank(); }
    public String getFromAddress() { return fromEmail; }
    public String getQuoteFromAddress() { return quoteFrom == null || quoteFrom.isBlank() ? fromEmail : quoteFrom; }
    public String getBaseUrl() { return baseUrl; }

    private String appUrl(String path) {
        String root = (baseUrl == null || baseUrl.isBlank())
                ? ServletUriComponentsBuilder.fromCurrentContextPath().build().toUriString()
                : baseUrl.replaceAll("/+$", "");
        return root + path;
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
