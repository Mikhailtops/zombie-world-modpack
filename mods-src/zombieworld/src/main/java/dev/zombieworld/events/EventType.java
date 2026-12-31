package dev.zombieworld.events;

import java.util.Locale;

public enum EventType {
    AIRDROP("airdrop", "Аирдроп"),
    CONVOY("convoy", "Разбитый конвой"),
    SOS("sos", "Сигнал SOS"),
    WAVE("wave", "Волна шума"),
    SKIRMISH("skirmish", "Стычка фракций"),
    HORDE("horde", "Кровавая волна");

    private final String id;
    private final String displayName;

    EventType(String id, String displayName) {
        this.id = id;
        this.displayName = displayName;
    }

    public String id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    public static EventType byId(String raw) {
        String key = raw.toLowerCase(Locale.ROOT);
        for (EventType type : values()) {
            if (type.id.equals(key)) {
                return type;
            }
        }
        return null;
    }
}
