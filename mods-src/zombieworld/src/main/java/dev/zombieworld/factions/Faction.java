package dev.zombieworld.factions;

import java.util.Locale;

public enum Faction {
    OPLOT("oplot", "Оплот", 0),
    KORDON("kordon", "Кордон", 0),
    STERVYATNIKI("stervyatniki", "Стервятники", 0),
    BLACK_DAWN("black_dawn", "Чёрный Рассвет", -100);

    private final String id;
    private final String displayName;
    private final int defaultScore;

    Faction(String id, String displayName, int defaultScore) {
        this.id = id;
        this.displayName = displayName;
        this.defaultScore = defaultScore;
    }

    public String id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    public int defaultScore() {
        return defaultScore;
    }

    public static Faction byId(String raw) {
        String key = raw.toLowerCase(Locale.ROOT);
        for (Faction faction : values()) {
            if (faction.id.equals(key)) {
                return faction;
            }
        }
        return null;
    }
}
