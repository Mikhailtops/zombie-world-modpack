package dev.zombieworld.zones;

import java.util.Locale;

public enum ZoneTier {
    SAFE("safe", "Безопасная", "§a", 0x33D19E38, 0x2CE5A8E0),
    T1("t1", "T1 • Окраина", "§2", 0x3BA65912, 0x3BA65988),
    T2("t2", "T2 • Средняя", "§e", 0xE5A91A18, 0xE5A91AA0),
    T3("t3", "T3 • Опасная", "§c", 0xD92B2B22, 0xE03030B8);

    private final String id;
    private final String displayName;
    private final String chatColor;
    private final int mapFill;
    private final int mapBorder;

    ZoneTier(String id, String displayName, String chatColor, int mapFill, int mapBorder) {
        this.id = id;
        this.displayName = displayName;
        this.chatColor = chatColor;
        this.mapFill = mapFill;
        this.mapBorder = mapBorder;
    }

    public String id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    public String chatColor() {
        return chatColor;
    }

    public int mapFill() {
        return mapFill;
    }

    public int mapBorder() {
        return mapBorder;
    }

    public boolean isSafe() {
        return this == SAFE;
    }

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
