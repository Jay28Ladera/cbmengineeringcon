package com.asmsi.admin_system.sync;

import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What the sync engine is doing right now. The loading screen polls this
 * (via /sync/status) while the server finishes its startup sync.
 */
@Component
public class SyncStatus {

    private volatile boolean ready;
    private volatile String phase = "Starting the server…";
    private volatile String detail = "";
    private volatile int done;
    private volatile int total;
    private volatile boolean cloudOnline;
    private volatile String lastError;
    private volatile int failedRows;
    private volatile LocalDateTime lastSyncAt;

    /** True once the startup sync has finished (or given up), so people may use the system. */
    public boolean isReady() {
        return ready;
    }

    public void open() {
        ready = true;
        detail = "";
    }

    public void phase(String phase) {
        this.phase = phase;
        this.detail = "";
    }

    public void progress(int done, int total, String detail) {
        this.done = done;
        this.total = total;
        this.detail = detail;
    }

    public void cloudOnline(boolean online, String error) {
        this.cloudOnline = online;
        this.lastError = error;
        if (online) {
            lastSyncAt = LocalDateTime.now();
        }
    }

    public void failedRows(int count) {
        this.failedRows = count;
    }

    public boolean isCloudOnline() { return cloudOnline; }
    public String getLastError() { return lastError; }
    public int getFailedRows() { return failedRows; }
    public LocalDateTime getLastSyncAt() { return lastSyncAt; }

    /** For the loading screen, which shows before anyone signs in: progress only, no error details. */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ready", ready);
        m.put("phase", phase);
        m.put("detail", detail);
        m.put("done", done);
        m.put("total", total);
        m.put("percent", total > 0 ? Math.min(100, Math.round(done * 100f / total)) : 0);
        return m;
    }
}
