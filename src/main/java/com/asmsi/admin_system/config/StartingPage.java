package com.asmsi.admin_system.config;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import org.springframework.boot.web.context.WebServerGracefulShutdownLifecycle;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Answers on the portal's port with a short "starting" page while the portal starts on Render.
 *
 * On Render's small server the portal takes minutes to start, and Render gives up on a deploy whose port is not open
 * within about five minutes. This page opens the port within seconds; it closes just before the real web server
 * takes the port over. It answers 503 (with Retry-After), so a health check keeps waiting for the real portal.
 *
 * Only on Render (the RENDER variable it sets) or with -Dportal.starting-page: never on a PC or in the checks.
 */
@Component
public class StartingPage implements SmartLifecycle {

    private static final byte[] PAGE = ("<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\">"
            + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><meta http-equiv=\"refresh\" content=\"15\">"
            + "<title>CBM Portal is starting</title><style>body{margin:0;min-height:100vh;display:flex;align-items:center;"
            + "justify-content:center;background:#0e1a2d;color:#fff;font-family:Segoe UI,Arial,sans-serif;text-align:center}"
            + "main{padding:24px;max-width:460px}h1{font-size:26px;margin:0 0 12px}p{color:#b8c2d3;line-height:1.5;margin:0}"
            + "b{color:#fff}</style></head><body><main><h1>CBM Portal is starting</h1><p>This takes a few minutes after an update. "
            + "<b>This page refreshes by itself</b> and opens the portal when it is ready.</p></main></body></html>")
            .getBytes(StandardCharsets.UTF_8);

    private static volatile HttpServer server;
    private volatile boolean running;

    /** Called first thing in main(), before Spring starts. */
    public static void open(String[] args) {
        if (System.getenv("RENDER") == null && System.getProperty("portal.starting-page") == null) return;
        int port = port(args);
        if (port <= 0) return;
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress(port), 50);
            s.setExecutor(Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "starting-page"); t.setDaemon(true); return t; }));
            s.createContext("/", ex -> {
                ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
                ex.getResponseHeaders().set("Retry-After", "15");
                ex.getResponseHeaders().set("Cache-Control", "no-store");
                boolean head = "HEAD".equalsIgnoreCase(ex.getRequestMethod());
                ex.sendResponseHeaders(503, head ? -1 : PAGE.length);
                if (!head) ex.getResponseBody().write(PAGE);
                ex.close();
            });
            s.start();
            server = s;
            System.out.println("Starting page open on port " + port + " until the portal is ready");
        } catch (IOException | RuntimeException | LinkageError e) { // never stop the portal from starting
            System.out.println("Starting page not opened on port " + port + ": " + e.getMessage());
        }
    }

    /** Frees the port. Safe to call more than once. */
    public static void close() {
        HttpServer s = server;
        server = null;
        if (s != null) { s.stop(0); System.out.println("Starting page closed; the portal takes over the port"); }
    }

    private static int port(String[] args) {
        String p = null;
        for (String a : args) if (a.startsWith("--server.port=")) p = a.substring("--server.port=".length());
        if (p == null) p = System.getProperty("server.port");
        if (p == null) p = System.getenv("SERVER_PORT");
        try { return p == null ? 8080 : Integer.parseInt(p.trim()); } catch (NumberFormatException e) { return -1; }
    }

    // Started just before the web server (whose phase is SMART_LIFECYCLE_PHASE - 1024), so the port is free for it.
    @Override public int getPhase() { return WebServerGracefulShutdownLifecycle.SMART_LIFECYCLE_PHASE - 1025; }
    @Override public void start() { close(); running = true; }
    @Override public void stop() { running = false; }
    @Override public boolean isRunning() { return running; }
}
