package dev.zombieworld.patrols;

import com.mojang.logging.LogUtils;
import dev.zombieworld.factions.Faction;
import dev.zombieworld.factions.FactionNpcs;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;

public final class EasyNpcSpawner {
    public static final String PATROL = "zw_patrol";
    public static final String PATROL_GROUP = "zw_patrol_group";
    public static final String GUARD_ID = "zw_guard_id";
    public static final String SKIRMISH = "zw_skirmish";
    public static final String ROAMING_BANDIT = "zw_roaming_bandit";

    private record Api(Object presetType, Object actor, Method resolve, Method decode, Method spawn,
                       Method getEntity, Method setFaction, Method removeStoredNpc, Field persistence) {}

    private final Api api;
    private final Set<String> failed = new HashSet<>();

    public EasyNpcSpawner() {
        Api found = null;
        if (ModList.get().isLoaded("easy_npc")) {
            try {
                String base = "de.markusbordihn.easynpc.";
                Class<?> handler = Class.forName(base + "handler.PresetHandler");
                Class<?> data = Class.forName(base + "data.preset.PresetData");
                Class<?> type = Class.forName(base + "data.preset.PresetType");
                Class<?> actor = Class.forName(base + "security.ActorSecurityContext");
                Class<?> permission = Class.forName(base + "security.CommandPermissionLevel");
                Class<?> npc = Class.forName(base + "entity.easynpc.EasyNPC");
                Class<?> faction = Class.forName(base + "entity.easynpc.data.FactionDataCapable");
                Class<?> storage = Class.forName(base + "entity.NPCEntityManager");
                found = new Api(type.getField("LOCAL").get(null),
                        actor.getConstructor(ServerPlayer.class, boolean.class, permission, boolean.class)
                                .newInstance(null, false, permission.getField("ALL").get(null), false),
                        handler.getMethod("resolveParentPresets", CompoundTag.class, ResourceLocation.class,
                                type, MinecraftServer.class),
                        data.getMethod("fromCompoundTag", ResourceLocation.class, type, CompoundTag.class),
                        handler.getMethod("importPresetAndGetEntity", ServerLevel.class, data, Vec3.class,
                                UUID.class, actor, ServerPlayer.class),
                        npc.getMethod("getEntity"), faction.getMethod("setFactionName", String.class),
                        storage.getMethod("removeNPC", UUID.class),
                        ObfuscationReflectionHelper.findField(Mob.class, "f_21353_"));
            } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
                LogUtils.getLogger().warn("Easy NPC preset spawning unavailable.", incompatible);
            }
        }
        api = found;
    }

    public boolean available() {
        return api != null;
    }

    public static boolean validId(String id) {
        return id.matches("[a-z0-9_-]{1,80}");
    }

    public Mob spawn(ServerLevel level, String preset, BlockPos pos, Faction faction, UUID patrol, int event,
                     boolean skirmish) {
        if (api == null || !validId(preset) || !level.hasChunkAt(pos)) {
            return null;
        }
        UUID identity = UUID.randomUUID();
        try {
            var path = FMLPaths.CONFIGDIR.get().resolve("easy_npc/preset/humanoid").resolve(preset + ".npc.nbt");
            if (!Files.isRegularFile(path) || Files.size(path) > 1024 * 1024) {
                throw new IOException("Missing or oversized preset " + path.getFileName());
            }
            var key = ResourceLocation.fromNamespaceAndPath("easy_npc", "humanoid/" + preset);
            var root = (CompoundTag) api.resolve().invoke(null, NbtIo.readCompressed(path.toFile()), key,
                    api.presetType(), level.getServer());
            if (root == null) {
                throw new IOException("Preset data or its parent is unavailable");
            }
            Object parsed = api.decode().invoke(null, key, api.presetType(), root);
            var result = (Optional<?>) api.spawn().invoke(null, level, parsed, Vec3.atBottomCenterOf(pos),
                    identity, api.actor(), null);
            if (result.isEmpty() || !(api.getEntity().invoke(result.get()) instanceof Mob mob)) {
                throw new IOException("Easy NPC refused the preset");
            }
            if (!identity.equals(mob.getUUID())) {
                throw new IOException("Easy NPC did not use a fresh entity identity");
            }
            var state = mob.getPersistentData();
            state.putString("FactionName", faction.id());
            if (api.setFaction().getDeclaringClass().isInstance(mob)) {
                api.setFaction().invoke(mob, faction.id());
            }
            api.persistence().setBoolean(mob, false);
            // The importer has already indexed the NPC while it still qualified for Easy NPC backups.
            api.removeStoredNpc().invoke(null, identity);
            if (patrol != null) {
                mob.addTag(PATROL);
                state.putUUID(PATROL_GROUP, patrol);
            }
            if (event > 0) {
                mob.addTag(GUARD_ID);
                state.putInt(GUARD_ID, event);
            }
            if (skirmish) {
                mob.addTag(SKIRMISH);
            }
            if (faction == Faction.STERVYATNIKI) {
                mob.addTag(ROAMING_BANDIT);
                FactionNpcs.trackSpawnedBandit(mob);
            }
            return mob;
        } catch (IOException | ReflectiveOperationException | RuntimeException failure) {
            if (level.getEntity(identity) instanceof Mob npc) {
                npc.discard();
            }
            if (failed.add(preset)) {
                LogUtils.getLogger().warn("Could not spawn Easy NPC preset '{}'.", preset, failure);
            }
            return null;
        }
    }
}
