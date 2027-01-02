package dev.zombieworld.groups;

import dev.zombieworld.groups.GroupCatalog.*;
import static dev.zombieworld.groups.GroupCatalog.*;
import java.util.LinkedHashMap;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

public final class GroupData extends SavedData {
    public static final int MAX_MEMBERS = 8;
    public static final int MAX_RECRUITS = 7;
    final Map<UUID, Group> groups = new LinkedHashMap<>();

    final Map<GroupDiplomacy.Pair, GroupDiplomacy.Pact> relations = new LinkedHashMap<>();

    static GroupData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(GroupData::load, GroupData::new, "zombieworld_groups");
    }

    Group forMember(UUID player) {
        return groups.values().stream().filter(group -> group.members.contains(player)).findFirst().orElse(null);
    }

    boolean nameTaken(String name) {
        return groups.values().stream().anyMatch(group -> group.name.equalsIgnoreCase(name));
    }

    static final class Group {
        final UUID id;
        final UUID owner;
        final String name;
        final Palette palette;
        final int emblem;
        final Set<UUID> members = new LinkedHashSet<>();
        final Map<UUID, Recruit> recruits = new LinkedHashMap<>();
        ResourceLocation dimension;
        BlockPos headquarters;
        boolean adminSite;
        final Map<Post, BlockPos> posts = new EnumMap<>(Post.class);
        Armor defaultArmor = Armor.LEATHER;
        Weapon defaultWeapon = Weapon.AXE;
        Profile profile = Profile.NONE;
        long treasury;
        long alarmUntil;
        BlockPos alarmPos;
        long raidAfter, heavyRaidAfter, raidStarts, raidEnds;
        int raidTier = 1;
        int raidCaptureTicks;
        boolean raidFinalWarned;
        boolean raidUnguardedWarned;
        int mortarsLeft;
        long nextMortarTick;
        long waveAfter, waveStarts, waveEnds;
        int waveTier = 1;
        BlockPos wavePos;
        final Set<UUID> waveMobs = new LinkedHashSet<>();
        BlockPos dogCamp, lastDogs;
        final Set<UUID> raiders = new LinkedHashSet<>();
        int reportEscorts;
        int xp;
        long killDay = Long.MIN_VALUE;
        int killXp;
        long nextDispatch;
        int reports;
        Operation report;
        BlockPos reportPos;

        Group(UUID id, UUID owner, String name, Palette palette, int emblem) {
            this.id = id;
            this.owner = owner;
            this.name = name;
            this.palette = palette;
            this.emblem = emblem;
            members.add(owner);
        }

        int skin(int index) {
            int band = Math.floorMod(palette.ordinal() + index / SKINS_PER_PALETTE, Palette.values().length);
            return band * SKINS_PER_PALETTE + Math.floorMod(index + id.hashCode(), SKINS_PER_PALETTE);
        }

        String callsign(Role role, int skin) {
            String[][] callsigns = {
                    {"Moss", "Hawk", "Wren", "Lynx", "Ivy", "Reed", "Bear", "Wolfsbane"},
                    {"Quartz", "Flint", "Rivet", "Sleet", "North", "Slate", "Pike", "Frost"},
                    {"Cinder", "Ember", "Copper", "Tinder", "Beacon", "Flare", "Torch", "Spark"},
                    {"Dusk", "Sable", "Rook", "Echo", "Ash", "Thorn", "Moth", "Wisp"}
            };
            String[] pool = callsigns[palette.ordinal()];
            return pool[Math.floorMod(id.hashCode() + skin * 17 + role.ordinal() * 5, pool.length)];
        }

        private CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("Id", id);
            tag.putUUID("Owner", owner);
            tag.putString("Name", name);
            tag.putString("Palette", palette.name());
            tag.putInt("Emblem", emblem);
            tag.putString("DefaultArmor", defaultArmor.name());
            tag.putString("DefaultWeapon", defaultWeapon.name());
            tag.putString("Profile", profile.name());
            tag.putLong("Treasury", treasury);
            var spots = new CompoundTag();
            posts.forEach((spot, pos) -> spots.put(spot.name(), NbtUtils.writeBlockPos(pos)));
            tag.put("Posts", spots);
            tag.putLong("AlarmUntil", alarmUntil);
            if (alarmPos != null) tag.put("AlarmPos", NbtUtils.writeBlockPos(alarmPos));
            tag.putLong("RaidAfter", raidAfter);
            tag.putLong("HeavyRaidAfter", heavyRaidAfter);
            tag.putLong("RaidStarts", raidStarts);
            tag.putLong("RaidEnds", raidEnds);
            tag.putInt("RaidTier", raidTier);
            tag.putInt("RaidCaptureTicks", raidCaptureTicks);
            tag.putBoolean("RaidFinalWarned", raidFinalWarned);
            tag.putBoolean("RaidUnguardedWarned", raidUnguardedWarned);
            tag.putInt("MortarsLeft", mortarsLeft);
            tag.putLong("NextMortarTick", nextMortarTick);
            tag.putLong("WaveAfter", waveAfter);
            tag.putLong("WaveStarts", waveStarts);
            tag.putLong("WaveEnds", waveEnds);
            tag.putInt("WaveTier", waveTier);
            if (wavePos != null) tag.put("WavePos", NbtUtils.writeBlockPos(wavePos));
            ListTag waveUnits = new ListTag();
            waveMobs.forEach(mob -> waveUnits.add(NbtUtils.createUUID(mob)));
            tag.put("WaveMobs", waveUnits);
            if (dogCamp != null) tag.put("DogCamp", NbtUtils.writeBlockPos(dogCamp));
            if (lastDogs != null) tag.put("LastDogs", NbtUtils.writeBlockPos(lastDogs));
            ListTag raidUnits = new ListTag();
            raiders.forEach(raider -> raidUnits.add(NbtUtils.createUUID(raider)));
            tag.put("Raiders", raidUnits);
            tag.putInt("ReportEscorts", reportEscorts);
            if (headquarters != null) {
                tag.putString("Dimension", dimension.toString());
                tag.put("Headquarters", NbtUtils.writeBlockPos(headquarters));
                if (adminSite) tag.putBoolean("AdminSite", true);
            }
            tag.putInt("XP", xp);
            tag.putLong("KillDay", killDay);
            tag.putInt("KillXP", killXp);
            tag.putLong("NextDispatch", nextDispatch);
            tag.putInt("Reports", reports);
            if (report != null && reportPos != null) {
                tag.putString("Report", report.name());
                tag.put("ReportPos", NbtUtils.writeBlockPos(reportPos));
            }
            ListTag people = new ListTag();
            members.forEach(member -> people.add(NbtUtils.createUUID(member)));
            tag.put("Members", people);
            ListTag roster = new ListTag();
            recruits.values().forEach(recruit -> roster.add(recruit.save()));
            tag.put("Recruits", roster);
            return tag;
        }

        private static Group load(CompoundTag tag) {
            Group group = new Group(tag.getUUID("Id"), tag.getUUID("Owner"), tag.getString("Name"),
                    read(Palette.class, tag.getString("Palette"), Palette.OLIVE),
                    Math.floorMod(tag.getInt("Emblem"), EMBLEM_COUNT));
            for (Tag entry : tag.getList("Members", Tag.TAG_INT_ARRAY)) {
                if (group.members.size() < MAX_MEMBERS) group.members.add(NbtUtils.loadUUID(entry));
            }
            group.dimension = ResourceLocation.tryParse(tag.getString("Dimension"));
            if (group.dimension != null && tag.contains("Headquarters", Tag.TAG_COMPOUND)) {
                group.headquarters = NbtUtils.readBlockPos(tag.getCompound("Headquarters"));
                group.adminSite = tag.getBoolean("AdminSite");
            }
            group.xp = Math.max(0, tag.getInt("XP"));
            group.defaultArmor = armor(tag.getString("DefaultArmor"));
            group.defaultWeapon = weapon(tag.getString("DefaultWeapon"));
            group.profile = read(Profile.class, tag.getString("Profile"), Profile.NONE);
            group.treasury = Math.max(0, Math.min(GroupHeadquarters.MAX_TREASURY, tag.getLong("Treasury")));
            var spots = tag.getCompound("Posts");
            for (Post post : Post.values()) if (spots.contains(post.name(), Tag.TAG_COMPOUND))
                group.posts.put(post, NbtUtils.readBlockPos(spots.getCompound(post.name())));
            group.alarmUntil = tag.getLong("AlarmUntil");
            if (tag.contains("AlarmPos")) group.alarmPos = NbtUtils.readBlockPos(tag.getCompound("AlarmPos"));
            group.raidAfter = tag.getLong("RaidAfter");
            group.heavyRaidAfter = tag.getLong("HeavyRaidAfter");
            group.raidStarts = tag.getLong("RaidStarts");
            group.raidEnds = tag.getLong("RaidEnds");
            group.raidTier = Math.max(1, Math.min(3, tag.contains("RaidTier") ? tag.getInt("RaidTier") : 1));
            group.raidCaptureTicks = Math.max(0, tag.getInt("RaidCaptureTicks"));
            group.raidFinalWarned = tag.getBoolean("RaidFinalWarned");
            group.raidUnguardedWarned = tag.getBoolean("RaidUnguardedWarned");
            group.mortarsLeft = Math.max(0, tag.getInt("MortarsLeft"));
            group.nextMortarTick = tag.getLong("NextMortarTick");
            group.waveAfter = tag.getLong("WaveAfter");
            group.waveStarts = tag.getLong("WaveStarts");
            group.waveEnds = tag.getLong("WaveEnds");
            group.waveTier = Math.max(1, Math.min(3, tag.contains("WaveTier") ? tag.getInt("WaveTier") : 1));
            if (tag.contains("WavePos")) group.wavePos = NbtUtils.readBlockPos(tag.getCompound("WavePos"));
            for (Tag entry : tag.getList("WaveMobs", Tag.TAG_INT_ARRAY)) group.waveMobs.add(NbtUtils.loadUUID(entry));
            if (tag.contains("DogCamp")) group.dogCamp = NbtUtils.readBlockPos(tag.getCompound("DogCamp"));
            if (tag.contains("LastDogs")) group.lastDogs = NbtUtils.readBlockPos(tag.getCompound("LastDogs"));
            for (Tag entry : tag.getList("Raiders", Tag.TAG_INT_ARRAY)) group.raiders.add(NbtUtils.loadUUID(entry));
            group.reportEscorts = tag.getInt("ReportEscorts");
            group.killDay = tag.getLong("KillDay");
            group.killXp = tag.getInt("KillXP");
            group.nextDispatch = tag.getLong("NextDispatch");
            group.reports = tag.getInt("Reports");
            group.report = read(Operation.class, tag.getString("Report"), null);
            if (group.report != null) group.reportPos = NbtUtils.readBlockPos(tag.getCompound("ReportPos"));
            for (Tag entry : tag.getList("Recruits", Tag.TAG_COMPOUND)) {
                Recruit recruit = Recruit.load((CompoundTag) entry);
                if (group.recruits.size() < MAX_RECRUITS) group.recruits.put(recruit.id, recruit);
            }
            return group;
        }
    }

    static final class Recruit {
        final UUID id;
        final Role role;
        final int skin;
        Armor armor;
        Weapon weapon;
        Order order = Order.HOME;
        BlockPos point;
        UUID following;
        UUID entity;
        CompoundTag absent;
        Operation operation;
        long returns;
        BlockPos operationPoint;
        UUID expedition;
        int escorts;
        boolean missing;
        String callsign = "";

        Recruit(UUID id, Role role, int skin, Armor armor, Weapon weapon) {
            this.id = id;
            this.role = role;
            this.skin = skin;
            this.armor = armor;
            this.weapon = weapon;
        }

        private CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("Id", id);
            tag.putString("Role", role.name());
            tag.putInt("Skin", skin);
            tag.putString("Armor", armor.name());
            tag.putString("Weapon", weapon.name());
            tag.putString("Order", order.name());
            if (point != null) tag.put("Point", NbtUtils.writeBlockPos(point));
            if (following != null) tag.putUUID("Following", following);
            if (entity != null) tag.putUUID("Entity", entity);
            if (absent != null) tag.put("Absent", absent);
            if (!callsign.isBlank()) tag.putString("Callsign", callsign);
            if (expedition != null) tag.putUUID("Expedition", expedition);
            tag.putInt("Escorts", escorts);
            tag.putBoolean("Missing", missing);
            if (operation != null) {
                tag.putString("Operation", operation.name());
                tag.putLong("Returns", returns);
                tag.put("OperationPoint", NbtUtils.writeBlockPos(operationPoint));
            }
            return tag;
        }

        private static Recruit load(CompoundTag tag) {
            Recruit recruit = new Recruit(tag.getUUID("Id"), read(Role.class, tag.getString("Role"), Role.MEMBER),
                    tag.getInt("Skin"), armor(tag.getString("Armor")), weapon(tag.getString("Weapon")));
            recruit.order = read(Order.class, tag.getString("Order"), Order.HOME);
            if (tag.contains("Point", Tag.TAG_COMPOUND)) recruit.point = NbtUtils.readBlockPos(tag.getCompound("Point"));
            if (tag.hasUUID("Following")) recruit.following = tag.getUUID("Following");
            if (tag.hasUUID("Entity")) recruit.entity = tag.getUUID("Entity");
            if (tag.contains("Absent", Tag.TAG_COMPOUND)) recruit.absent = tag.getCompound("Absent");
            recruit.callsign = tag.getString("Callsign");
            recruit.expedition = tag.hasUUID("Expedition") ? tag.getUUID("Expedition") : null;
            recruit.escorts = tag.getInt("Escorts");
            recruit.missing = tag.getBoolean("Missing");
            recruit.operation = read(Operation.class, tag.getString("Operation"), null);
            if (recruit.operation != null) {
                recruit.returns = tag.getLong("Returns");
                recruit.operationPoint = NbtUtils.readBlockPos(tag.getCompound("OperationPoint"));
            }
            return recruit;
        }
    }

    private static Armor armor(String name) {
        return switch (name) {
            case "CHAIN" -> Armor.RIOT;
            case "IRON" -> Armor.SWAT;
            default -> read(Armor.class, name, Armor.LEATHER);
        };
    }

    private static Weapon weapon(String name) {
        return "PISTOL".equals(name) ? Weapon.GLOCK_17 : read(Weapon.class, name, Weapon.AXE);
    }

    static <T extends Enum<T>> T read(Class<T> type, String name, T fallback) {
        try {
            return Enum.valueOf(type, name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            return fallback;
        }
    }

    public static GroupData load(CompoundTag root) {
        GroupData data = new GroupData();
        for (Tag entry : root.getList("Groups", Tag.TAG_COMPOUND)) {
            Group group = Group.load((CompoundTag) entry);
            data.groups.put(group.id, group);
        }
        for (Tag entry : root.getList("Relations", Tag.TAG_COMPOUND)) {
            var tag = (CompoundTag) entry;
            var pair = new GroupDiplomacy.Pair(tag.getUUID("A"), tag.getUUID("B"));
            if (data.groups.containsKey(pair.a()) && data.groups.containsKey(pair.b()))
                data.relations.put(pair, GroupDiplomacy.Pact.load(tag));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag root) {
        ListTag entries = new ListTag();
        groups.values().forEach(group -> entries.add(group.save()));
        root.put("Groups", entries);
        ListTag pacts = new ListTag();
        relations.forEach((pair, pact) -> pacts.add(pact.save(pair)));
        root.put("Relations", pacts);
        return root;
    }
}
