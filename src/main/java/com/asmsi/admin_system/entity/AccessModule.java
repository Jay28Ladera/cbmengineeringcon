package com.asmsi.admin_system.entity;

import java.util.List;

/**
 * Parts of the portal that can be switched on per department or per person.
 * Dashboard, My Profile and the Organizational Chart are open to everyone signed in;
 * Administration is for admins only.
 */
public enum AccessModule {
    INQUIRY("Inquiry", "Client inquiries and quotations", "bi-inboxes", List.of("/Clients", "/Quotations", "/inquiries")),
    SALES("Sales & Marketing", "Prospects, activities and sales reports", "bi-megaphone", List.of("/Sales")),
    IMPLEMENTATION("Implementation", "Job orders, subcontractors, safety and QA", "bi-diagram-3", List.of("/JobOrders", "/Implementation", "/Subcontractors", "/Safety", "/QA")),
    PURCHASING("Purchasing", "Suppliers, canvasses, procurements", "bi-cart3", List.of("/Purchasing")),
    INVENTORY("Inventory", "Materials, stock, tools, equipment and vehicles", "bi-boxes", List.of("/Inventory", "/Vehicles")),
    POS("Store POS", "Counter sales, shifts and store stock", "bi-shop", List.of("/POS")),
    ACCOUNTING("Accounting", "Payments, billings, expenses", "bi-calculator", List.of("/Accounting")),
    HR("Human Resources", "Employees, time logs, payroll", "bi-people", List.of("/HR")),
    REPORTS("Reports", "All report listings", "bi-bar-chart-line", List.of("/Reports"));

    private final String label;
    private final String description;
    private final String icon;
    private final List<String> pathPrefixes;

    AccessModule(String label, String description, String icon, List<String> pathPrefixes) {
        this.label = label;
        this.description = description;
        this.icon = icon;
        this.pathPrefixes = pathPrefixes;
    }

    public String getLabel() { return label; }
    public String getDescription() { return description; }
    public String getIcon() { return icon; }
    public String getKey() { return name(); }

    /** The module that guards a URL path, or null if the path is open to everyone signed in. */
    public static AccessModule forPath(String path) {
        if (path == null) return null;
        String lower = path.toLowerCase();
        for (AccessModule m : values()) {
            for (String prefix : m.pathPrefixes) {
                String p = prefix.toLowerCase();
                if (lower.equals(p) || lower.startsWith(p + "/")) return m;
            }
        }
        return null;
    }

    public static AccessModule parse(String value) {
        if (value == null) return null;
        try { return valueOf(value.trim().toUpperCase()); } catch (IllegalArgumentException e) { return null; }
    }
}
