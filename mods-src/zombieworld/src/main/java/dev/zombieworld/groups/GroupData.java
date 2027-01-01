package dev.zombieworld.groups;

import dev.zombieworld.groups.GroupCatalog.*;
import static dev.zombieworld.groups.GroupCatalog.*;
import java.util.LinkedHashMap;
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
            String[] callsigns = {"Quartz", "Dusk", "Hawk", "Flint", "North", "Moss", "Cinder", "Rook",
                    "Ash", "Frost", "Pike", "Sable", "Wren", "Lynx", "Echo", "Reed"};
            return callsigns[Math.floorMod(id.hashCode() + skin * 17 + role.ordinal() * 5, callsigns.length)];
        }

        private CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("Id", id);
            tag.putUUID("Owner", owner);
            tag.putString("Name", name);
            tag.putString("Palette", palette.name());
            tag.putInt("Emblem", emblem);
            if (headquarters != null) {
                tag.putString("Dimension", dimension.toString());
                tag.put("Headquarters", NbtUtils.writeBlockPos(headquarters));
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
            }
            group.xp = Math.max(0, tag.getInt("XP"));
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
            if (operation != null) {
                tag.putString("Operation", operation.name());
                tag.putLong("Returns", returns);
                tag.put("OperationPoint", NbtUtils.writeBlockPos(operationPoint));
            }
            return tag;
        }

        private static Recruit load(CompoundTag tag) {
            Recruit recruit = new Recruit(tag.getUUID("Id"), read(Role.class, tag.getString("Role"), Role.MEMBER),
                    tag.getInt("Skin"), read(Armor.class, tag.getString("Armor"), Armor.LEATHER),
                    read(Weapon.class, tag.getString("Weapon"), Weapon.AXE));
            recruit.order = read(Order.class, tag.getString("Order"), Order.HOME);
            if (tag.contains("Point", Tag.TAG_COMPOUND)) recruit.point = NbtUtils.readBlockPos(tag.getCompound("Point"));
            if (tag.hasUUID("Following")) recruit.following = tag.getUUID("Following");
            if (tag.hasUUID("Entity")) recruit.entity = tag.getUUID("Entity");
            if (tag.contains("Absent", Tag.TAG_COMPOUND)) recruit.absent = tag.getCompound("Absent");
            recruit.operation = read(Operation.class, tag.getString("Operation"), null);
            if (recruit.operation != null) {
                recruit.returns = tag.getLong("Returns");
                recruit.operationPoint = NbtUtils.readBlockPos(tag.getCompound("OperationPoint"));
            }
            return recruit;
        }
    }

    private static <T extends Enum<T>> T read(Class<T> type, String name, T fallback) {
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
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag root) {
        ListTag entries = new ListTag();
        groups.values().forEach(group -> entries.add(group.save()));
        root.put("Groups", entries);
        return root;
    }
}
