package dev.bladejava.internal.model;

import java.util.Locale;

/** Suggests a Settings record declaration when startup rules catch a direct {@code System.getenv} call. */
public final class SettingsNaming {
    private SettingsNaming() {}

    public static String suggestRecord(String envVar) {
        if (envVar == null || envVar.isBlank()) {
            return "record AppConfig(String value) implements Settings {}";
        }
        var clean = envVar.replaceAll("[^A-Za-z0-9_]", "_");
        var parts = clean.split("_", 2);
        String recordName = pascal(parts[0]);
        String fieldName = parts.length > 1 && !parts[1].isEmpty() ? camel(parts[1]) : "value";
        boolean likelySecret = clean.contains("SECRET") || clean.contains("KEY") || clean.contains("TOKEN") || clean.contains("PASSWORD");
        String fieldType = likelySecret ? "Secret" : "String";
        return "record " + recordName + "(" + fieldType + " " + fieldName + ") implements Settings {}";
    }

    private static String pascal(String word) {
        var lower = word.toLowerCase(Locale.ROOT);
        if (lower.isEmpty()) return "Config";
        return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }

    private static String camel(String raw) {
        var words = raw.split("_+");
        var out = new StringBuilder();
        for (var word : words) {
            if (word.isEmpty()) continue;
            var lower = word.toLowerCase(Locale.ROOT);
            if (out.isEmpty()) out.append(lower);
            else out.append(Character.toUpperCase(lower.charAt(0))).append(lower.substring(1));
        }
        return out.isEmpty() ? "value" : out.toString();
    }
}
