package dev.zombieworld.skills;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;

public final class SkillsData extends SavedData {
    public enum Cooldown {
        ADRENALINE("adrenalineCdUntil"), COURAGE("courageCdUntil"), SNIPER("sniperCdUntil"),
        MARK("markCdUntil"), FIELD_MEDIC("fieldMedicCdUntil"), SECOND_CHANCE("secondChanceCdUntil"),
        HEAL_XP("healXpCdUntil");

        final String key;
        Cooldown(String key) {
            this.key = key;
        }
    }

    public static final class Profile {
        SkillBranch branch = SkillBranch.NONE;
        int level;
        int xp;
        int dailyXp;
        long day = Long.MIN_VALUE;
        boolean freeResetUsed;
        long extraContractUsedDay = Long.MIN_VALUE;
        final EnumMap<Cooldown, Long> cooldowns = new EnumMap<>(Cooldown.class);

        void setBranch(SkillBranch next, int level) {
            branch = next;
            this.level = next == SkillBranch.NONE ? 0 : level;
            xp = 0;
        }

        public int nextLevelXp() {
            return xpToNext(level);
        }

        public int remainingSeconds(Cooldown cooldown, long now) {
            return (int) Math.min(Integer.MAX_VALUE, Math.max(0, cooldowns.getOrDefault(cooldown, 0L) - now + 19) / 20);
        }

        public boolean canFreeReset() {
            return branch != SkillBranch.NONE && level < 4 && !freeResetUsed;
        }

        public int dailyXp() {
            return day == today() ? dailyXp : 0;
        }
    }

    private static final int[] NEXT = {0, 120, 200, 280, 380, 500, 650, 850, 0};
    private final Map<UUID, Profile> profiles = new HashMap<>();

    public static SkillsData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(SkillsData::load, SkillsData::new, "zombieworld_skills");
    }

    public static int xpToNext(int level) {
        return NEXT[level];
    }

    public static long today() {
        return LocalDate.now().toEpochDay();
    }

    public Profile profile(ServerPlayer player) {
        return profiles.computeIfAbsent(player.getUUID(), key -> new Profile());
    }

    public int award(ServerPlayer player, int raw) {
        Profile profile = profile(player);
        if (raw <= 0 || profile.level == 0 || profile.level == 8) {
            return 0;
        }
        long today = today();
        if (profile.day != today) {
            profile.day = today;
            profile.dailyXp = 0;
        }
        int rate = rate(profile.dailyXp);
        int adjusted = (int) Math.max(1, (long) raw * rate / 100);
        int needed = NEXT[profile.level] - profile.xp;
        for (int level = profile.level + 1; level < 8; level++) {
            needed += NEXT[level];
        }
        int gained = Math.min(needed, adjusted);
        profile.dailyXp = (int) Math.min(Integer.MAX_VALUE, (long) profile.dailyXp + gained);
        profile.xp += gained;
        while (profile.level < 8 && profile.xp >= NEXT[profile.level]) {
            profile.xp -= NEXT[profile.level++];
        }
        if (profile.level == 8) {
            profile.xp = 0;
        }
        setDirty();
        return gained;
    }

    public static int rate(int dailyXp) {
        return dailyXp < 400 ? 100 : dailyXp < 800 ? 40 : 15;
    }

    private static SkillsData load(CompoundTag root) {
        var data = new SkillsData();
        var rows = root.getCompound("players");
        for (String id : rows.getAllKeys()) {
            try {
                UUID uuid = UUID.fromString(id);
                var row = rows.getCompound(id);
                var profile = new Profile();
                profile.branch = SkillBranch.valueOf(row.getString("branch"));
                profile.level = profile.branch == SkillBranch.NONE ? 0 : Math.max(1, Math.min(8, row.getInt("level")));
                profile.xp = Math.max(0, Math.min(row.getInt("xp"), Math.max(0, NEXT[profile.level] - 1)));
                profile.dailyXp = Math.max(0, row.getInt("dailyXp"));
                profile.day = row.contains("day") ? row.getLong("day") : Long.MIN_VALUE;
                profile.freeResetUsed = row.getBoolean("freeResetUsed");
                profile.extraContractUsedDay = row.contains("extraContractUsedDay")
                        ? row.getLong("extraContractUsedDay") : Long.MIN_VALUE;
                for (Cooldown cooldown : Cooldown.values()) {
                    if (row.contains(cooldown.key)) {
                        profile.cooldowns.put(cooldown, row.getLong(cooldown.key));
                    }
                }
                data.profiles.put(uuid, profile);
            } catch (IllegalArgumentException invalid) {
                // Ignore malformed UUIDs and unknown branch names.
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag root) {
        var rows = new CompoundTag();
        profiles.forEach((id, profile) -> {
            var row = new CompoundTag();
            row.putString("branch", profile.branch.name());
            row.putInt("level", profile.level);
            row.putInt("xp", profile.xp);
            row.putInt("dailyXp", profile.dailyXp);
            row.putLong("day", profile.day);
            row.putBoolean("freeResetUsed", profile.freeResetUsed);
            row.putLong("extraContractUsedDay", profile.extraContractUsedDay);
            profile.cooldowns.forEach((key, until) -> row.putLong(key.key, until));
            rows.put(id.toString(), row);
        });
        root.put("players", rows);
        return root;
    }
}
