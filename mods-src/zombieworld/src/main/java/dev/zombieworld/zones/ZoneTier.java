package dev.zombieworld.zones;

import java.util.Locale;

public enum ZoneTier {
    // Verified Xaero World Map 1.39.12 color format: 0xBB_GG_RR_AA (R and B are swapped vs standard RGBA!)
    // uiColor stays standard Minecraft 0xAA_RR_GG_BB for GuiGraphics overlays.
    SAFE("safe", "Безопасная", "§a", 0x6DB54B48, 0x72E66CE8, 0xFF4BB56D),
    T1("t1", "T1 • Окраина", "§2", 0x52B85218, 0x52E668D0, 0xFF6CE07F),
    T2("t2", "T2 • Средняя", "§e", 0x1AA9E546, 0x14C8FFE8, 0xFFE5A91A),
    T3("t3", "T3 • Опасная", "§c", 0x3030E05E, 0x2020FFF5, 0xFFE04545);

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
