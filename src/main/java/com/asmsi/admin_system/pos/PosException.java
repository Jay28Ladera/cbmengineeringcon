package com.asmsi.admin_system.pos;

/** Something the cashier can fix; the message is shown to them. */
public class PosException extends RuntimeException {
    /** True when a supervisor's PIN would allow it. */
    public final boolean approval;
    public PosException(String message) { this(message, false); }
    public PosException(String message, boolean approval) { super(message); this.approval = approval; }
}
