package com.oep.coremodel.util;

/** Sanitizes CSV cell values against spreadsheet formula injection (=, +, -, @, tab, CR). */
public final class CsvSanitizer {

    private CsvSanitizer() {}

    public static String escape(String value) {
        if (value == null) return "";
        String s = value;
        if (!s.isEmpty()) {
            char first = s.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
                s = "'" + s;
            }
        }
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }
}
