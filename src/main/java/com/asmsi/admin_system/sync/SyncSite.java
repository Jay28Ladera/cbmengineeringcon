package com.asmsi.admin_system.sync;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Where this copy of the portal runs: the website, or the office server that syncs with it (sync.enabled=true).
 *
 * Both can create documents at the same time, even without internet between them, so each has its own number series:
 * the website issues PO-2026-0001 and the office server LPO-2026-0001. Neither series has gaps or doubles.
 */
@Component
public class SyncSite {

    private final boolean office;

    public SyncSite(@Value("${sync.enabled:false}") boolean office) { this.office = office; }

    /** True on the office server. Its starting lists come from the website, so it must not create its own. */
    public boolean isOffice() { return office; }

    /** The prefix this copy issues numbers with: unchanged on the website, with an L in front on the office server. */
    public String prefix(String prefix) { return office ? "L" + prefix : prefix; }
}
