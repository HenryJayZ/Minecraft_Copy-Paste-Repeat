package com.copypasterepeat.util;

import java.util.Locale;
import net.minecraft.util.Identifier;

/** Server-side readable names built from registry IDs (no client language files required). */
public final class PrettyNames {
    private PrettyNames() {
    }

    public static String pretty(Identifier id) {
        if (id == null) {
            return "Unknown";
        }
        return prettyPath(id.getPath());
    }

    public static String pretty(String rawId) {
        if (rawId == null || rawId.isBlank()) {
            return "Unknown";
        }
        Identifier id = Identifier.tryParse(rawId);
        return id != null ? pretty(id) : prettyPath(rawId);
    }

    public static String prettyPath(String path) {
        String cleaned = path;
        int colon = cleaned.indexOf(':');
        if (colon >= 0) {
            cleaned = cleaned.substring(colon + 1);
        }
        String[] parts = cleaned.split("_");
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            String lower = part.toLowerCase(Locale.ROOT);
            sb.append(switch (lower) {
                case "tnt" -> "TNT";
                case "none" -> "Unemployed";
                case "armorer" -> "Armorer";
                case "weaponsmith" -> "Weaponsmith";
                case "tools" -> "Tools";
                default -> Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
            });
        }
        return sb.length() == 0 ? "Unknown" : sb.toString();
    }
}
