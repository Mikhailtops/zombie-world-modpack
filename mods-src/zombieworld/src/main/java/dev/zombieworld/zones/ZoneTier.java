package dev.zombieworld.zones;

import java.util.Locale;

public enum ZoneTier {
    // 0xRR_GG_BB_AA (verified against Xaero's World Map 1.39.12 bytecode)
    SAFE("safe", "Безопасная", "§a", 0x33D97748, 0x38E888EC, 0xFF4BB56D),
    T1("t1", "T1 • Окраина", "§2", 0x45B85928, 0x4CE670C8, 0xFF6CE07F),
    T2("t2", "T2 • Средняя", "§e", 0xF0B4294A, 0xFFC029E0, 0xFFE5A91A),
    T3("t3", "T3 • Опасная", "§c", 0xE5393564, 0xFF332BF0, 0xFFE04545);

    private final String id;
    private final String displayName;
    private final String chatColor;
    private final int mapFill;
    private final int mapBorder;
    private final int uiColor;

    ZoneTier(String id, String displayName, String chatColor, int mapFill, int mapBorder, int uiColor) {
        this.id = id;
        this.displayName = displayName;
        this.chatColor = chatColor;
        this.mapFill = mapFill;
        this.mapBorder = mapBorder;
        this.uiColor = uiColor;
    }

    public String id() { return id; }
    public String displayName() { return displayName; }
    public String chatColor() { return chatColor; }
    public int mapFill() { return mapFill; }
    public int mapBorder() { return mapBorder; }
    public int uiColor() { return uiColor; }
    public boolean isSafe() { return this == SAFE; }

    public static ZoneTier byId(String raw) {
        if (raw == null) {
            return null;
        }
        String key = raw.toLowerCase(Locale.ROOT);
        for (ZoneTier t : values()) {
            if (t.id.equals(key)) {
                return t;
            }
        }
        return null;
    }
}
