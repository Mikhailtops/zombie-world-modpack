package dev.zombieworld.client;

import dev.zombieworld.zones.ZoneManager;
import dev.zombieworld.zones.ZoneTier;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import xaero.map.highlight.ChunkHighlighter;

final class CityZoneHighlighter extends ChunkHighlighter {
    CityZoneHighlighter() {
        super(true);
    }

    private static boolean isCity(ResourceKey<Level> dimension) {
        return dimension != null && dimension.location().equals(ZoneManager.CITY_ID);
    }

    @Override
    public boolean regionHasHighlights(ResourceKey<Level> dimension, int regionX, int regionZ) {
        if (!isCity(dimension)) {
            return false;
        }
        return ClientCityZones.showRings() || !ClientCityZones.entries().isEmpty();
    }

    @Override
    public int calculateRegionHash(ResourceKey<Level> dimension, int regionX, int regionZ) {
        if (!regionHasHighlights(dimension, regionX, regionZ)) {
            return 0;
        }
        return 31 * 17 + ClientCityZones.version();
    }

    private static ClientCityZones.Resolved atChunk(int chunkX, int chunkZ) {
        // Always yield cleanly to live event zones so they stay on top.
        if (ClientZones.findAtChunk(chunkX, chunkZ) != null) {
            return null;
        }
        int bx = (chunkX << 4) + 8;
        int bz = (chunkZ << 4) + 8;
        return ClientCityZones.resolveBlock(bx, bz);
    }

    @Override
    public boolean chunkIsHighlit(ResourceKey<Level> dimension, int chunkX, int chunkZ) {
        if (!isCity(dimension)) {
            return false;
        }
        ClientCityZones.Resolved r = atChunk(chunkX, chunkZ);
        if (r == null) {
            return false;
        }
        // Keep T1 interior clear unless it's a manual zone or border chunk.
        if (!r.manual() && r.tier() == ZoneTier.T1) {
            return hasDifferentNeighbor(chunkX, chunkZ, r);
        }
        return true;
    }

    private static boolean hasDifferentNeighbor(int chunkX, int chunkZ, ClientCityZones.Resolved self) {
        return different(chunkX, chunkZ - 1, self)
                || different(chunkX + 1, chunkZ, self)
                || different(chunkX, chunkZ + 1, self)
                || different(chunkX - 1, chunkZ, self);
    }

    private static boolean different(int cx, int cz, ClientCityZones.Resolved self) {
        ClientCityZones.Resolved other = ClientCityZones.resolveBlock((cx << 4) + 8, (cz << 4) + 8);
        return other == null || other.tier() != self.tier() || !other.name().equals(self.name());
    }

    @Override
    protected int[] getColors(ResourceKey<Level> dimension, int chunkX, int chunkZ) {
        if (!isCity(dimension)) {
            return null;
        }
        ClientCityZones.Resolved r = atChunk(chunkX, chunkZ);
        if (r == null) {
            return null;
        }
        boolean top = different(chunkX, chunkZ - 1, r);
        boolean right = different(chunkX + 1, chunkZ, r);
        boolean bottom = different(chunkX, chunkZ + 1, r);
        boolean left = different(chunkX - 1, chunkZ, r);
        if (!r.manual() && r.tier() == ZoneTier.T1 && !top && !right && !bottom && !left) {
            return null;
        }
        int fill = (!r.manual() && r.tier() == ZoneTier.T1) ? 0x00000000 : r.tier().mapFill();
        int border = r.tier().mapBorder();
        setResult(0, fill, 0);
        setResult(1, top ? border : fill, 0);
        setResult(2, right ? border : fill, 0);
        setResult(3, bottom ? border : fill, 0);
        setResult(4, left ? border : fill, 0);
        return resultStore;
    }

    @Override
    public Component getChunkHighlightSubtleTooltip(ResourceKey<Level> dimension, int chunkX, int chunkZ) {
        if (!isCity(dimension)) {
            return null;
        }
        ClientCityZones.Resolved r = atChunk(chunkX, chunkZ);
        if (r == null) {
            return null;
        }
        return Component.literal(r.tier().chatColor() + r.name() + " §7[" + r.tier().displayName() + "]");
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
        ClientCityZones.Resolved r = atChunk(blockX >> 4, blockZ >> 4);
        if (r != null) {
            list.add(Component.literal(r.tier().chatColor() + r.name() + " §7[" + r.tier().displayName() + "]"));
        }
    }
}
