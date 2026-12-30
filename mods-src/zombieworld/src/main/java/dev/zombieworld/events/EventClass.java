package dev.zombieworld.events;

import dev.zombieworld.zones.ZoneTier;
import java.util.Locale;
import java.util.Random;
import net.minecraft.ChatFormatting;
import net.minecraft.util.StringRepresentable;

public enum EventClass implements StringRepresentable {
    C1(4, 6, 0, 2, 2, 1, 20, 30, 40, 90, ChatFormatting.GREEN),
    C2(8, 8, 1, 4, 5, 1, 45, 60, 120, 250, ChatFormatting.YELLOW),
    C3(12, 12, 1, 6, 7, 2, 60, 75, 280, 500, ChatFormatting.GOLD),
    C4(14, 16, 3, 8, 8, 3, 90, 90, 550, 900, ChatFormatting.RED);

    final int zombiesMin, zombiesMax, elites, soldiersMin, soldiersMax;
    final int waves;
    private final int delayMin, delayMax, rewardMin, rewardMax;
    private final ChatFormatting chatColor;

    EventClass(int zombiesMin, int zombiesMax, int elites, int soldiersMin, int soldiersMax,
               int waves, int delayMin, int delayMax, int rewardMin, int rewardMax, ChatFormatting chatColor) {
        this.zombiesMin = zombiesMin;
        this.zombiesMax = zombiesMax;
        this.elites = elites;
        this.soldiersMin = soldiersMin;
        this.soldiersMax = soldiersMax;
        this.waves = waves;
        this.delayMin = delayMin;
        this.delayMax = delayMax;
        this.rewardMin = rewardMin;
        this.rewardMax = rewardMax;
        this.chatColor = chatColor;
    }

    @Override
    public String getSerializedName() {
        return name().toLowerCase(Locale.ROOT);
    }

    public ChatFormatting chatColor() {
        return chatColor;
    }

    int unlockDelayTicks(EventType type, Random random) {
        if (type == EventType.AIRDROP && this == C3) {
            return 90 * 20;
        }
        return between(random, delayMin, delayMax) * 20;
    }

    int reward(Random random) {
        return between(random, rewardMin / 10, rewardMax / 10) * 10;
    }

    static int between(Random random, int min, int max) {
        return min + random.nextInt(max - min + 1);
    }

    public static EventClass byId(String id) {
        for (EventClass value : values()) {
            if (value.name().equalsIgnoreCase(id)) {
                return value;
            }
        }
        return null;
    }

    static EventClass choose(ZoneTier tier, Random random) {
        int roll = random.nextInt(100);
        return switch (tier) {
            case SAFE, T1 -> roll < 68 ? C1 : roll < 97 ? C2 : C3;
            case T2 -> roll < 10 ? C1 : roll < 60 ? C2 : roll < 95 ? C3 : C4;
            case T3 -> roll < 12 ? C2 : roll < 60 ? C3 : C4;
        };
    }
}
