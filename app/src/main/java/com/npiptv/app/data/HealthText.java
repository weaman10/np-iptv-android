package com.npiptv.app.data;

import com.npiptv.app.Lang;

/** Swedish wording for a channel test result (shared by the menus and Kanaltest). */
public final class HealthText {
    private HealthText() {}

    public static String stateWord(String state) {
        if ("ok".equals(state)) return Lang.t("Works");
        if ("slow".equals(state)) return Lang.t("Slow");
        if ("bad".equals(state)) return Lang.t("Broken");
        if ("unclear".equals(state)) return Lang.t("Uncertain");
        return Lang.t("Unknown");
    }

    public static String resultText(String name, String state, String label, long ms) {
        StringBuilder out = new StringBuilder();
        if (name != null && !name.isEmpty()) out.append(name).append(": ");
        // The label of an unclear result already starts with "Oklar".
        if ("unclear".equals(state) && label != null && !label.isEmpty()) return out.append(label).toString();
        out.append(stateWord(state));
        if ("bad".equals(state)) {
            if (label != null && !label.isEmpty()) out.append(" – ").append(label);
        } else if (ms > 0) {
            out.append(" (").append(ms).append(" ms)");
        }
        return out.toString();
    }
}
