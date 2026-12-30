package com.asmsi.admin_system.entity;

import jakarta.persistence.*;

/**
 * Per-person access settings. When {@link #followDepartment} is true the person gets their
 * department's modules; otherwise they get {@link #modules}. Admins always have full access.
 */
@Entity
@Table(name = "user_access")
public class UserAccess {
    @Id
    @Column(name = "user_id")
    private Long userId;

    @Column(name = "follow_department", nullable = false)
    private boolean followDepartment = true;

    /** Comma-separated {@link AccessModule} names, used when not following the department. */
    @Column(length = 400)
    private String modules = "";

    /** Pages switched off inside those modules, used when not following the department. */
    @Column(name = "pages_off", length = 3000)
    private String pagesOff;
    public String getPagesOff() { return pagesOff; }
    public void setPagesOff(String v) { pagesOff = v; }

    /** Account created from the org chart, waiting for the person to set a password. */
    @Column(name = "invite_pending", nullable = false)
    private boolean invitePending = false;

    /**
     * Department of the box this person had when it was removed from the chart ("" when it had none). Their menu access
     * stays the same until they are in a box again; without it, someone not on the chart opens everything.
     */
    @Column(name = "last_department", length = 120)
    private String lastDepartment;
    public String getLastDepartment() { return lastDepartment; }
    public void setLastDepartment(String v) { lastDepartment = v; }

    public UserAccess() {}
    public UserAccess(Long userId) { this.userId = userId; }

    public Long getUserId() { return userId; }
    public boolean isFollowDepartment() { return followDepartment; }
    public void setFollowDepartment(boolean v) { followDepartment = v; }
    public String getModules() { return modules == null ? "" : modules; }
    public void setModules(String v) { modules = v; }
    public boolean isInvitePending() { return invitePending; }
    public void setInvitePending(boolean v) { invitePending = v; }
}
