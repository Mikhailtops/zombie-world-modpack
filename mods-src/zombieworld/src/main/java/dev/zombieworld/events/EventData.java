package dev.zombieworld.events;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

public final class EventData extends SavedData {
    public static final String DATA_NAME = "zombieworld_events";

    public enum Phase { WARNING, ACTIVE }

    public static final class ActiveEvent {
        public final int id;
        public final EventType type;
        public final EventClass eventClass;
        public final int unlockDelayTicks;
        public final long guardSeed;
        public final BlockPos pos;
        public final int approxX;
        public final int approxZ;
        public Phase phase;
        public long triggerGameTime;
        public long unlockGameTime;
        public long expireGameTime;
        public boolean unlockAnnounced;
        public boolean landed;
        public boolean sirenDisabled;
        public int wavesSpawned;
        public long lastWaveTick;
        public boolean blackDawnAirdrop;
        final Set<UUID> guards = new HashSet<>();
        final Set<UUID> lootedBy = new HashSet<>();
        final Map<UUID, Integer> hordePlayers = new HashMap<>();
        boolean needsGuardScan;
        Skirmish skirmish;
        public final List<BlockPos> debris = new ArrayList<>();

        public ActiveEvent(int id, EventType type, EventClass eventClass, int unlockDelayTicks, long guardSeed,
                           BlockPos pos, int approxX, int approxZ,
                           Phase phase, long triggerGameTime, long unlockGameTime, long expireGameTime) {
            this.id = id;
            this.type = type;
            this.eventClass = eventClass;
            this.unlockDelayTicks = unlockDelayTicks;
            this.guardSeed = guardSeed;
            this.pos = pos;
            this.approxX = approxX;
            this.approxZ = approxZ;
            this.phase = phase;
            this.triggerGameTime = triggerGameTime;
            this.unlockGameTime = unlockGameTime;
            this.expireGameTime = expireGameTime;
            this.unlockAnnounced = false;
            this.landed = type != EventType.AIRDROP;
            this.sirenDisabled = false;
            this.wavesSpawned = 0;
            this.lastWaveTick = 0;
        }

        public String label() {
            return type.displayName() + " [" + eventClass.name() + "] #" + id;
        }

        public boolean guardLocked() {
            return type == EventType.AIRDROP && eventClass.ordinal() >= EventClass.C3.ordinal() && !unlockAnnounced;
        }

        public int guardsRemaining() {
            return guards.size();
        }

        public int totalWaves() {
            return type == EventType.HORDE ? 3 : type == EventType.SKIRMISH ? 1 : blackDawnAirdrop ? 2 : eventClass.waves;
        }
    }

    private final List<ActiveEvent> active = new ArrayList<>();
    private final List<BlockPos> pendingCleanup = new ArrayList<>();
    private int nextId = 1;
    private long nextAutoGameTime = 0;
    private long nextHordeGameTime;
    private boolean autoEnabled = true;

    public static EventData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                EventData::load, EventData::new, DATA_NAME);
    }

    static EventData marketCleanup(ServerLevel level) {
        if (level.dimension().location().equals(dev.zombieworld.zones.ZoneManager.CITY_ID)) {
            return get(level.getServer());
        }
        return level.getDataStorage().computeIfAbsent(EventData::load, EventData::new, "zombieworld_market_cleanup");
    }

    public List<ActiveEvent> active() {
        return active;
    }

    public List<BlockPos> pendingCleanup() {
        return pendingCleanup;
    }

    public void queueCleanup(BlockPos pos) {
        BlockPos imm = pos.immutable();
        if (!pendingCleanup.contains(imm)) {
            pendingCleanup.add(imm);
            setDirty();
        }
    }

    public int nextId() {
        int id = nextId++;
        setDirty();
        return id;
    }

    public long nextAutoGameTime() {
        return nextAutoGameTime;
    }

    public void setNextAutoGameTime(long tick) {
        this.nextAutoGameTime = tick;
        setDirty();
    }

    public long nextHordeGameTime() {
        return nextHordeGameTime;
    }

    public void setNextHordeGameTime(long tick) {
        nextHordeGameTime = tick;
        setDirty();
    }

    public boolean isAutoEnabled() {
        return autoEnabled;
    }

    public void setAutoEnabled(boolean enabled) {
        this.autoEnabled = enabled;
        setDirty();
    }

    public void add(ActiveEvent event) {
        active.add(event);
        setDirty();
    }

    public void remove(ActiveEvent event) {
        if (active.remove(event)) {
            setDirty();
        }
    }

    public void markDirty() {
        setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag root) {
        root.putInt("nextId", nextId);
        root.putLong("nextAutoGameTime", nextAutoGameTime);
        root.putLong("nextHordeGameTime", nextHordeGameTime);
        root.putBoolean("autoEnabled", autoEnabled);
        ListTag list = new ListTag();
        for (ActiveEvent e : active) {
            CompoundTag t = new CompoundTag();
            t.putInt("id", e.id);
            t.putString("type", e.type.id());
            t.putString("eventClass", e.eventClass.getSerializedName());
            t.putInt("unlockDelayTicks", e.unlockDelayTicks);
            t.putLong("guardSeed", e.guardSeed);
            t.putLong("pos", e.pos.asLong());
            t.putInt("approxX", e.approxX);
            t.putInt("approxZ", e.approxZ);
            t.putString("phase", e.phase.name());
            t.putLong("trigger", e.triggerGameTime);
            t.putLong("unlock", e.unlockGameTime);
            t.putLong("expire", e.expireGameTime);
            t.putBoolean("unlockAnnounced", e.unlockAnnounced);
            t.putBoolean("landed", e.landed);
            t.putBoolean("sirenDisabled", e.sirenDisabled);
            t.putInt("wavesSpawned", e.wavesSpawned);
            t.putLong("lastWaveTick", e.lastWaveTick);
            t.putBoolean("blackDawnAirdrop", e.blackDawnAirdrop);
            if (!e.needsGuardScan && (e.guardLocked() || !e.guards.isEmpty())) {
                ListTag guards = new ListTag();
                e.guards.forEach(uuid -> guards.add(NbtUtils.createUUID(uuid)));
                t.put("guards", guards);
            }
            if (e.skirmish != null) {
                t.put("skirmish", e.skirmish.save());
            }
            if (!e.hordePlayers.isEmpty()) {
                var participants = new CompoundTag();
                e.hordePlayers.forEach((id, kills) -> participants.putInt(id.toString(), kills));
                t.put("hordePlayers", participants);
            }
            if (!e.lootedBy.isEmpty()) {
                var players = new ListTag();
                e.lootedBy.forEach(id -> players.add(NbtUtils.createUUID(id)));
                t.put("lootedBy", players);
            }
            if (!e.debris.isEmpty()) {
                long[] raw = new long[e.debris.size()];
                for (int i = 0; i < e.debris.size(); i++) {
                    raw[i] = e.debris.get(i).asLong();
                }
                t.putLongArray("debris", raw);
            }
            list.add(t);
        }
        root.put("active", list);
        if (!pendingCleanup.isEmpty()) {
            long[] raw = new long[pendingCleanup.size()];
            for (int i = 0; i < pendingCleanup.size(); i++) {
                raw[i] = pendingCleanup.get(i).asLong();
            }
            root.putLongArray("pendingCleanup", raw);
        }
        return root;
    }

    private static EventData load(CompoundTag root) {
        EventData data = new EventData();
        data.nextId = Math.max(1, root.getInt("nextId"));
        data.nextAutoGameTime = root.getLong("nextAutoGameTime");
        data.nextHordeGameTime = root.getLong("nextHordeGameTime");
        data.autoEnabled = !root.contains("autoEnabled") || root.getBoolean("autoEnabled");
        ListTag list = root.getList("active", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag t = list.getCompound(i);
            EventType type = EventType.byId(t.getString("type"));
            if (type == null) {
                continue;
            }
            Phase phase;
            try {
                phase = Phase.valueOf(t.getString("phase"));
            } catch (IllegalArgumentException ex) {
                phase = Phase.ACTIVE;
            }
            EventClass eventClass = EventClass.byId(t.getString("eventClass"));
            int delay = t.contains("unlockDelayTicks") ? t.getInt("unlockDelayTicks")
                    : type == EventType.AIRDROP ? 1200 : 0;
            long unlock = t.getLong("unlock");
            if (type == EventType.AIRDROP && eventClass == EventClass.C3 && delay < 1800) {
                unlock += 1800 - delay;
                delay = 1800;
            }
            ActiveEvent ev = new ActiveEvent(
                    t.getInt("id"),
                    type,
                    eventClass == null ? EventClass.C2 : eventClass,
                    delay,
                    t.contains("guardSeed") ? t.getLong("guardSeed") : t.getInt("id"),
                    BlockPos.of(t.getLong("pos")),
                    t.getInt("approxX"),
                    t.getInt("approxZ"),
                    phase,
                    t.getLong("trigger"),
                    unlock,
                    t.getLong("expire")
            );
            ev.unlockAnnounced = t.getBoolean("unlockAnnounced")
                    || eventClass == null && (type == EventType.CONVOY || type == EventType.SOS)
                    && phase == Phase.ACTIVE;
            ev.landed = !t.contains("landed") || t.getBoolean("landed");
            ev.sirenDisabled = t.getBoolean("sirenDisabled");
            ev.wavesSpawned = eventClass == null && ev.phase == Phase.ACTIVE && ev.landed
                    ? ev.totalWaves() : t.getInt("wavesSpawned");
            ev.lastWaveTick = t.getLong("lastWaveTick");
            ev.blackDawnAirdrop = t.getBoolean("blackDawnAirdrop");
            ev.needsGuardScan = ev.guardLocked() && ev.landed && !t.contains("guards", Tag.TAG_LIST);
            for (Tag guard : t.getList("guards", Tag.TAG_INT_ARRAY)) {
                try {
                    ev.guards.add(NbtUtils.loadUUID(guard));
                } catch (IllegalArgumentException malformed) {
                    ev.needsGuardScan = true;
                }
            }
            if (t.contains("skirmish", Tag.TAG_COMPOUND)) {
                ev.skirmish = Skirmish.load(t.getCompound("skirmish"));
            }
            var participants = t.getCompound("hordePlayers");
            for (String id : participants.getAllKeys()) {
                try {
                    ev.hordePlayers.put(UUID.fromString(id), participants.getInt(id));
                } catch (IllegalArgumentException ignored) {}
            }
            for (Tag player : t.getList("lootedBy", Tag.TAG_INT_ARRAY)) {
                try {
                    ev.lootedBy.add(NbtUtils.loadUUID(player));
                } catch (IllegalArgumentException ignored) {}
            }
            if (t.contains("debris", Tag.TAG_LONG_ARRAY)) {
                for (long raw : t.getLongArray("debris")) {
                    ev.debris.add(BlockPos.of(raw));
                }
            }
            data.active.add(ev);
        }
        if (root.contains("pendingCleanup", Tag.TAG_LONG_ARRAY)) {
            for (long raw : root.getLongArray("pendingCleanup")) {
                data.pendingCleanup.add(BlockPos.of(raw));
            }
        }
        return data;
    }
}
