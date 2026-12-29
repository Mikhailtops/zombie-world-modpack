package dev.zombieworld.client;

import dev.zombieworld.events.EventManager;
import dev.zombieworld.net.SyncEventZonesPacket;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import xaero.map.highlight.ChunkHighlighter;

final class XaeroWorldMapZones extends ChunkHighlighter {
    // Color format verified against Xaero's World Map TestHighlighter: 0xRR_GG_BB_AA
    private static final int WARN_FILL = 0xD98A2B55;
    private static final int WARN_BORDER = 0xF5A623DD;

    private static final int LOCK_FILL = 0xCC333362;
    private static final int LOCK_BORDER = 0xFF4444EE;

    private static final int AIRDROP_OPEN_FILL = 0x38C7595C;
    private static final int AIRDROP_OPEN_BORDER = 0x4CE670EE;

    private static final int CONVOY_FILL = 0x3A6F9E5E;
    private static final int CONVOY_BORDER = 0xE5A91AE8;

    private static final int SOS_FILL = 0x2FA7C25E;
    private static final int SOS_BORDER = 0x5CE1E6EA;

    private static final int SIREN_FILL = 0xD92B2B72;
    private static final int SIREN_BORDER = 0xFF3333F0;

    XaeroWorldMapZones() {
        super(true);
    }

    private static boolean isCity(ResourceKey<Level> dimension) {
        return dimension != null && dimension.location().equals(EventManager.CITY_ID);
    }

    @Override
    public boolean regionHasHighlights(ResourceKey<Level> dimension, int regionX, int regionZ) {
        if (!isCity(dimension)) {
            return false;
        }
        int minCx = regionX << 5;
        int minCz = regionZ << 5;
        int maxCx = minCx + 31;
        int maxCz = minCz + 31;
        for (SyncEventZonesPacket.Zone z : ClientZones.all()) {
            if (z.chunkX() + z.radiusChunks() >= minCx && z.chunkX() - z.radiusChunks() <= maxCx
                    && z.chunkZ() + z.radiusChunks() >= minCz && z.chunkZ() - z.radiusChunks() <= maxCz) {
                return true;
            }
        }
        return false;
    }

    @Override
    public int calculateRegionHash(ResourceKey<Level> dimension, int regionX, int regionZ) {
        if (!regionHasHighlights(dimension, regionX, regionZ)) {
            return 0;
        }
        long hash = 17L * 31L + ClientZones.version();
        for (SyncEventZonesPacket.Zone z : ClientZones.all()) {
            hash = hash * 31L + z.id();
            hash = hash * 31L + z.typeId().hashCode();
            hash = hash * 31L + z.state();
            hash = hash * 31L + z.radiusChunks();
        }
        return (int) (hash ^ (hash >>> 32));
    }

    @Override
    public boolean chunkIsHighlit(ResourceKey<Level> dimension, int chunkX, int chunkZ) {
        return isCity(dimension) && ClientZones.findAtChunk(chunkX, chunkZ) != null;
    }

    @Override
    protected int[] getColors(ResourceKey<Level> dimension, int chunkX, int chunkZ) {
        if (!isCity(dimension)) {
            return null;
        }
        SyncEventZonesPacket.Zone z = ClientZones.findAtChunk(chunkX, chunkZ);
        if (z == null) {
            return null;
        }
        int fill;
        int border;
        if (z.state() == SyncEventZonesPacket.STATE_WARNING) {
            fill = WARN_FILL;
            border = WARN_BORDER;
        } else if (z.state() == SyncEventZonesPacket.STATE_LOCKED) {
            fill = LOCK_FILL;
            border = LOCK_BORDER;
        } else if (z.state() == SyncEventZonesPacket.STATE_SIREN) {
            fill = SIREN_FILL;
            border = SIREN_BORDER;
        } else {
            switch (z.typeId()) {
                case "convoy" -> {
                    fill = CONVOY_FILL;
                    border = CONVOY_BORDER;
                }
                case "sos" -> {
                    fill = SOS_FILL;
                    border = SOS_BORDER;
                }
                default -> {
                    fill = AIRDROP_OPEN_FILL;
                    border = AIRDROP_OPEN_BORDER;
                }
            }
        }
        boolean topEdge = z.chunkZ() - z.radiusChunks() == chunkZ;
        boolean rightEdge = z.chunkX() + z.radiusChunks() == chunkX;
        boolean bottomEdge = z.chunkZ() + z.radiusChunks() == chunkZ;
        boolean leftEdge = z.chunkX() - z.radiusChunks() == chunkX;
        resultStore[0] = fill;
        resultStore[1] = topEdge ? border : fill;
        resultStore[2] = rightEdge ? border : fill;
        resultStore[3] = bottomEdge ? border : fill;
        resultStore[4] = leftEdge ? border : fill;
        return resultStore;
    }

    @Override
    public Component getChunkHighlightSubtleTooltip(ResourceKey<Level> dimension, int chunkX, int chunkZ) {
        if (!isCity(dimension)) {
            return null;
        }
        SyncEventZonesPacket.Zone z = ClientZones.findAtChunk(chunkX, chunkZ);
        if (z == null) {
            return null;
        }
        return Component.literal(formatLabel(z));
    }

    @Override
    public Component getChunkHighlightBluntTooltip(ResourceKey<Level> dimension, int chunkX, int chunkZ) {
        return getChunkHighlightSubtleTooltip(dimension, chunkX, chunkZ);
    }

    @Override
    public void addMinimapBlockHighlightTooltips(List<Component> list, ResourceKey<Level> dimension,
                                                 int blockX, int blockZ, int width) {
        if (!isCity(dimension)) {
            return;
        }
        SyncEventZonesPacket.Zone z = ClientZones.findAtChunk(blockX >> 4, blockZ >> 4);
        if (z != null) {
            list.add(Component.literal(formatLabel(z)));
        }
    }

    private static String formatLabel(SyncEventZonesPacket.Zone z) {
        String stateText = switch (z.state()) {
            case SyncEventZonesPacket.STATE_WARNING -> "§e[Скоро]";
            case SyncEventZonesPacket.STATE_LOCKED -> "§c[Заблокирован]";
            case SyncEventZonesPacket.STATE_SIREN -> "§c[Тревога — отключи!]";
            default -> switch (z.typeId()) {
                case "convoy" -> "§6[Груз конвоя]";
                case "sos" -> "§b[Мед. схрон]";
                default -> "§a[Открыт]";
            };
        };
        return z.label() + " " + stateText;
    }
}
