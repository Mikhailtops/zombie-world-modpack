package dev.zombieworld.net;

import dev.zombieworld.client.ZoneBannerOverlay;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

public final class ZoneEnterPacket {
    public final String zoneName;
    public final String tierLabel;
    public final int accentColor;
    public final boolean safe;

    public ZoneEnterPacket(String zoneName, String tierLabel, int accentColor, boolean safe) {
        this.zoneName = zoneName;
        this.tierLabel = tierLabel;
        this.accentColor = accentColor;
        this.safe = safe;
    }

    public static void encode(ZoneEnterPacket p, FriendlyByteBuf buf) {
        buf.writeUtf(p.zoneName, 64);
        buf.writeUtf(p.tierLabel, 32);
        buf.writeInt(p.accentColor);
        buf.writeBoolean(p.safe);
    }

    public static ZoneEnterPacket decode(FriendlyByteBuf buf) {
        return new ZoneEnterPacket(buf.readUtf(64), buf.readUtf(32), buf.readInt(), buf.readBoolean());
    }

    public static void handle(ZoneEnterPacket pkt, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() ->
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ZoneBannerOverlay.trigger(pkt)));
        ctx.get().setPacketHandled(true);
    }
}
