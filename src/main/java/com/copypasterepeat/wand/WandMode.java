package com.copypasterepeat.wand;

import java.util.Locale;

/** The three wand modes; the id is also the custom_model_data string used by the client item model. */
public enum WandMode {
    COPY("copy", "tooltip.copy_paste_repeat.mode.copy"),
    PASTE_BLOCK("paste_block", "tooltip.copy_paste_repeat.mode.paste_block"),
    PASTE_ENTITY("paste_entity", "tooltip.copy_paste_repeat.mode.paste_entity");

    private final String id;
    private final String tooltipKey;

    WandMode(String id, String tooltipKey) {
        this.id = id;
        this.tooltipKey = tooltipKey;
    }

    public String id() {
        return id;
    }

    /** Custom model data string (index 0) read by the 1.21.11 select item model. */
    public String modelKey() {
        return id;
    }

    public String tooltipKey() {
        return tooltipKey;
    }

    public static WandMode fromId(String raw) {
        if (raw == null) {
            return COPY;
        }
        String normalized = raw.toLowerCase(Locale.ROOT);
        for (WandMode mode : values()) {
            if (mode.id.equals(normalized)) {
                return mode;
            }
        }
        return COPY;
    }
}
