package com.asmsi.admin_system.service;

import com.asmsi.admin_system.entity.AccessModule;
import java.util.*;

/** The pages of the menu, for the sub-checks inside a module (Department Access and Users): an unticked page is hidden and refused. */
public final class PortalPages {
    private PortalPages() {}
    public record Item(AccessModule module, String path, String label) {}
    private static final List<Item> ALL = new ArrayList<>();
    private static void add(String path, String label) { ALL.add(new Item(AccessModule.forPath(path), path, label)); }
    static {
        add("/Clients", "Clients");
        add("/Quotations", "Quotations");
        add("/Clients/Services", "Services");
        add("/Sales", "Prospects");
        add("/Sales/Activities", "Activities");
        add("/Sales/Reports", "Sales Reports");
        add("/JobOrders", "Job Orders");
        add("/JobOrders/SiteReports", "Site Reports");
        add("/Subcontractors", "Subcontractors");
        add("/Safety", "Safety Overview");
        add("/Safety/Toolbox", "Toolbox Meetings");
        add("/Safety/Inspections", "Inspections");
        add("/Safety/Hazards", "Hazards");
        add("/Safety/Incidents", "Incident Reports");
        add("/QA", "QA Monitoring");
        add("/Purchasing/Suppliers", "Suppliers");
        add("/Purchasing/Canvasses", "Canvasses");
        add("/Purchasing/Procurements", "Procurements");
        add("/Purchasing/MarketPrices", "Market Prices");
        add("/Inventory/Categories", "Categories");
        add("/Inventory/Materials", "Materials");
        add("/Inventory/StockReceiving", "Stock Receiving");
        add("/Inventory/StockIssuance", "Stock Issuance");
        add("/Inventory/Transfers", "Stock Transfer");
        add("/Inventory/WarehouseReport", "Warehouse Report");
        add("/Inventory/StockAdjustment", "Stock Adjustment");
        add("/Inventory/ToolsAndEquipments", "Tools & Equipment");
        add("/Vehicles", "Vehicle Checklist");
        add("/Vehicles/Repairs", "Vehicle Repairs & Expenses");
        add("/POS/Shifts", "Shifts");
        add("/POS/Sales", "Sales");
        add("/POS/Customers", "Customers");
        add("/POS/Products", "Products & Prices");
        add("/POS/Stock", "Store Stock");
        add("/POS/Deliveries", "Deliveries & Suppliers");
        add("/POS/Expenses", "Store Expenses");
        add("/POS/Reports", "Store Reports");
        add("/POS/Settings", "Settings");
        add("/Accounting/Dashboard", "Dashboard");
        add("/Accounting/Billing", "Client Billing");
        add("/Accounting/Collections", "Collections");
        add("/Accounting/Payables", "Payables");
        add("/Accounting/Payments", "Payments");
        add("/Accounting/SubconBillings", "Subcon Billings");
        add("/Accounting/AdminExpenses", "Admin Expenses");
        add("/Accounting/PettyCash", "Petty Cash");
        add("/Accounting/Receipts", "Missing Receipts");
        add("/Accounting/Payroll", "Payroll Posting");
        add("/Accounting/PayrollTaxes", "Payroll Taxes");
        add("/Accounting/FixedAssets", "Fixed Assets");
        add("/Accounting/Remittances", "Remittances");
        add("/Accounting/Bir", "BIR Reports");
        add("/Accounting/BankRecon", "Bank Reconciliation");
        add("/Accounting/Banks", "Banks & Cash");
        add("/Accounting/Journal", "Journal");
        add("/Accounting/Accounts", "Chart of Accounts");
        add("/Accounting/IncomeStatement", "Income Statement");
        add("/Accounting/CashFlow", "Cash Flow");
        add("/Accounting/BalanceSheet", "Balance Sheet");
        add("/Accounting/TrialBalance", "Trial Balance");
        add("/Accounting/Closing", "Closing");
        add("/Accounting/Opening", "Opening Balances");
        add("/HR/Employees", "Employees");
        add("/HR/Contracts", "Contracts");
        add("/HR/Memos", "Memos & Warnings");
        add("/HR/BiometricDevice", "Biometric Device");
        add("/HR/TimeLogs", "Time Logs");
        add("/HR/PayrollPeriod", "Payroll Periods");
        add("/HR/TimeSheets", "Time Sheets");
        add("/HR/Leave", "Leave");
        add("/HR/OtApprovals", "Overtime");
        add("/HR/PaySheets", "Pay Sheets");
        add("/HR/Loans", "Loans & Deductions");
        add("/HR/Holidays", "Holidays");
        add("/HR/Jobs", "Job Openings");
        add("/HR/Applicants", "Applicants");
        add("/HR/Evaluations", "Evaluations");
        add("/Reports/NetProfit", "Net Profit");
        add("/Reports/QuotationListing", "Quotation Listing");
        add("/Reports/JobOrderListing", "Job Order Listing");
        add("/Reports/PaymentListing", "Payment Listing");
        add("/Reports/SubconBillingListing", "Subcon Billing Listing");
        add("/Reports/AdminExpenseListing", "Admin Expense Listing");
        add("/Reports/InventorySummary", "Inventory Summary");
        add("/Reports/InventoryMovement", "Inventory Movement");
        add("/Reports/ProjectSalaryCost", "Project Salary Cost");
        add("/Reports/BillingMonitoring", "Billing Monitoring");
        add("/Reports/ProjectProfitability", "Project Profitability");
        add("/Reports/ProjectExpenseBreakdown", "Project Expense Breakdown");
        add("/Reports/ProjectMonthlySummary", "Project Monthly Summary");
    }
    public static List<Item> all() { return ALL; }

    /** Pages per module, in menu order. */
    public static Map<AccessModule, List<Item>> byModule() {
        Map<AccessModule, List<Item>> m = new LinkedHashMap<>();
        for (Item i : ALL) m.computeIfAbsent(i.module(), k -> new ArrayList<>()).add(i);
        return m;
    }

    /** The menu page a URL belongs to: the longest one it starts with, or null. */
    public static String of(String url) {
        String u = url.toLowerCase(Locale.ROOT), best = null;
        for (Item i : ALL) {
            String p = i.path().toLowerCase(Locale.ROOT);
            if ((u.equals(p) || u.startsWith(p + "/")) && (best == null || p.length() > best.length())) best = i.path();
        }
        return best;
    }

    /** Everything not ticked, as saved. */
    public static String offFrom(Collection<String> ticked) {
        Set<String> on = ticked == null ? Set.of() : new HashSet<>(ticked);
        return ALL.stream().map(Item::path).filter(p -> !on.contains(p)).collect(java.util.stream.Collectors.joining(","));
    }
    public static Set<String> parse(String csv) {
        Set<String> s = new LinkedHashSet<>();
        if (csv != null) for (String p : csv.split(",")) if (!p.isBlank()) s.add(p.trim());
        return s;
    }
}
