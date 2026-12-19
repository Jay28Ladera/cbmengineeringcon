package com.asmsi.admin_system.pos;

import java.util.*;

/** Ways to pay. ACCOUNT = charged to the customer's account (utang). */
public final class PosMethod {
    private PosMethod() {}
    public static final String CASH = "CASH", ACCOUNT = "ACCOUNT";
    private static final Map<String, String> LABELS = new LinkedHashMap<>();
    static {
        LABELS.put(CASH, "Cash"); LABELS.put("GCASH", "GCash"); LABELS.put("MAYA", "Maya"); LABELS.put("CARD", "Card");
        LABELS.put("BANK", "Bank transfer"); LABELS.put("CHEQUE", "Cheque"); LABELS.put(ACCOUNT, "On account");
    }
    public static Map<String, String> all() { return LABELS; }
    public static boolean known(String m) { return m != null && LABELS.containsKey(m); }
    public static String label(String m) { return LABELS.getOrDefault(m, m); }
}
