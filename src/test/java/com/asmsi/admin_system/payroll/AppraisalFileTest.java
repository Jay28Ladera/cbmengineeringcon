package com.asmsi.admin_system.payroll;

import com.asmsi.admin_system.service.AppraisalFile;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.*;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The appraisal workbook, laid out like CBM's with made-up people. */
class AppraisalFileTest {
    private static void put(Sheet s, int row, int col, Object v) {
        Row r = s.getRow(row) == null ? s.createRow(row) : s.getRow(row);
        if (v instanceof Number n) r.createCell(col).setCellValue(n.doubleValue()); else r.createCell(col).setCellValue(String.valueOf(v));
    }
    private static AppraisalFile.Book sample() throws IOException {
        try (Workbook wb = new XSSFWorkbook()) {
            wb.createSheet("evaluation");
            Sheet o = wb.createSheet("OVERALL-JUNE 2026"); int r = 8;
            for (int g = 0; g < 2; g++) {
                put(o, r, 3, "EMPLOYEES"); put(o, r, 4, "RATERS WEIGHT (100% / 1.0 )");
                put(o, r + 2, 6, g == 0 ? "OM-Miko " : "HR & F-GM- Jane"); put(o, r + 2, 7, g == 0 ? "HR-Ana" : "OM-Miko"); put(o, r + 2, 8, g == 0 ? "HR & F-GM- Jane" : "HR-Ana"); put(o, r + 2, 12, "RATERS TOTAL");
                put(o, r + 3, 6, 0.6); put(o, r + 3, 7, 0.3); put(o, r + 3, 8, 0.1); put(o, r + 3, 12, "0.1 / 100%");
                put(o, r + 4, 3, g == 0 ? "DELA CRUZ, JUAN PEDRO" : "PEÑA, ROSA"); r += 6;
                if (g == 0) put(o, r++, 3, "CRITERIA   (SCALE: 1-10)");
            }
            Sheet t = wb.createSheet("HR");
            String[] h = {"RATER", "RATERS WEIGHT", "Quality of Work ", "Teamwork", "TOTAL", "GENERAL REMARKS"}; for (int i = 0; i < h.length; i++) put(t, 2, 4 + i, h[i]);
            put(t, 3, 4, "CRITERIA WEIGHT"); put(t, 3, 6, 0.6); put(t, 3, 7, 0.4); put(t, 5, 4, "OM - MIKO"); put(t, 5, 5, 0.6); put(t, 6, 7, "Notes"); put(t, 10, 4, "EMPLOYEES");
            put(t, 11, 4, 1); put(t, 11, 5, "DELA CRUZ, JUAN PEDRO"); put(t, 11, 6, 8); put(t, 11, 7, 6.5); put(t, 11, 9, "Good."); put(t, 12, 4, 2); put(t, 12, 5, "PEÑA, ROSA");
            var out = new ByteArrayOutputStream(); wb.write(out); return AppraisalFile.read(new ByteArrayInputStream(out.toByteArray()));
        }
    }

    @Test void readsScoresAndWeights() throws IOException {
        var b = sample(); assertEquals(1, b.tabs().size()); var t = b.tabs().get(0);
        assertEquals(List.of("Quality of Work", "Teamwork"), t.criteria().stream().map(AppraisalFile.Criterion::name).toList());
        assertEquals("60.00", t.criteria().get(0).weight().toPlainString());
        assertEquals(2, t.entries().size()); assertEquals("6.5", t.entries().get(0).scores().get(1).toPlainString()); assertEquals("Good.", t.entries().get(0).remarks());
        assertTrue(t.entries().get(1).scores().isEmpty());
    }
    @Test void readsTheRatersWeightsOfBothTeams() throws IOException {
        var o = sample().overall(); assertEquals("JUNE 2026", o.title());
        assertEquals(List.of("DELA CRUZ, JUAN PEDRO"), o.site()); assertEquals(List.of("PEÑA, ROSA"), o.office());
        assertEquals("[OM-Miko 60.00 30.00, HR-Ana 30.00 10.00, HR & F-GM- Jane 10.00 60.00]", o.raters().stream().map(r -> r.label() + " " + r.site() + " " + r.office()).toList().toString());
    }
    @Test void findsTheRaterOfATab() {
        var l = List.of("OM-Miko", "HR & F-GM- Jane", "HR-Ana");
        assertEquals(2, AppraisalFile.raterOf("HR", l)); assertEquals(1, AppraisalFile.raterOf("GM-JANE", l)); assertEquals(0, AppraisalFile.raterOf("MIKO", l)); assertEquals(-1, AppraisalFile.raterOf("LEO", l));
    }
    @Test void matchesNames() {
        assertTrue(AppraisalFile.sameName("PEÑA, ROSA", "Rosa M. Pena") > 0); assertTrue(AppraisalFile.sameName("DELA CRUZ, JUAN PEDRO", "Juan P. Dela Cruz Jr.") > 0);
        assertTrue(AppraisalFile.sameName("CRUZ, ANA MAE", "Ana Mae Cruz") > AppraisalFile.sameName("CRUZ, ANA MAE", "Ana Liza Cruz"));
        assertEquals(0, AppraisalFile.sameName("CRUZ, ANA", "Anabel Cruz")); assertEquals(0, AppraisalFile.sameName("CRUZ, ANA", "Ana Reyes"));
    }
}
