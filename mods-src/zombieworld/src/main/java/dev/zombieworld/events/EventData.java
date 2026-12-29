package dev.zombieworld.events;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

public final class EventData extends SavedData {
    public static final String DATA_NAME = "zombieworld_events";

    public enum Phase { WARNING, ACTIVE }

    public static final class ActiveEvent {
        public final int id;
        public final EventType type;
        public final BlockPos pos;
        public final int approxX;
        public final int approxZ;
        public Phase phase;
        public long triggerGameTime;
        public long unlockGameTime;
        public long expireGameTime;
        public boolean unlockAnnounced;

        public ActiveEvent(int id, EventType type, BlockPos pos, int approxX, int approxZ,
                           Phase phase, long triggerGameTime, long unlockGameTime, long expireGameTime) {
            this.id = id;
            this.type = type;
            this.pos = pos;
            this.approxX = approxX;
            this.approxZ = approxZ;
            this.phase = phase;
            this.triggerGameTime = triggerGameTime;
            this.unlockGameTime = unlockGameTime;
            this.expireGameTime = expireGameTime;
            this.unlockAnnounced = false;
        }
    }

    private final List<ActiveEvent> active = new ArrayList<>();
    private int nextId = 1;
    private long nextAutoGameTime = 0;
    private boolean autoEnabled = true;

    public static EventData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                EventData::load, EventData::new, DATA_NAME);
    }

    public List<ActiveEvent> active() {
        return active;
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
        root.putBoolean("autoEnabled", autoEnabled);
        ListTag list = new ListTag();
        for (ActiveEvent e : active) {
            CompoundTag t = new CompoundTag();
            t.putInt("id", e.id);
            t.putString("type", e.type.id());
            t.putLong("pos", e.pos.asLong());
            t.putInt("approxX", e.approxX);
            t.putInt("approxZ", e.approxZ);
            t.putString("phase", e.phase.name());
            t.putLong("trigger", e.triggerGameTime);
            t.putLong("unlock", e.unlockGameTime);
            t.putLong("expire", e.expireGameTime);
            t.putBoolean("unlockAnnounced", e.unlockAnnounced);
            list.add(t);
        }
        root.put("active", list);
        return root;
    }

    private static EventData load(CompoundTag root) {
        EventData data = new EventData();
        data.nextId = Math.max(1, root.getInt("nextId"));
        data.nextAutoGameTime = root.getLong("nextAutoGameTime");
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
            ActiveEvent ev = new ActiveEvent(
                    t.getInt("id"),
                    type,
                    BlockPos.of(t.getLong("pos")),
                    t.getInt("approxX"),
                    t.getInt("approxZ"),
                    phase,
                    t.getLong("trigger"),
                    t.getLong("unlock"),
                    t.getLong("expire")
            );
            ev.unlockAnnounced = t.getBoolean("unlockAnnounced");
            data.active.add(ev);
        }
        return data;
    }
}
