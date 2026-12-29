package dev.zombieworld.net;

import dev.zombieworld.ZombieWorld;
import java.util.List;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

public final class ModNetwork {
    private static final String PROTOCOL = "1";
    private static SimpleChannel channel;

    private ModNetwork() {}

    public static void init() {
        channel = NetworkRegistry.newSimpleChannel(
                ResourceLocation.fromNamespaceAndPath(ZombieWorld.ID, "main"),
                () -> PROTOCOL,
                PROTOCOL::equals,
                PROTOCOL::equals
        );
        channel.messageBuilder(SyncEventZonesPacket.class, 0, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(SyncEventZonesPacket::encode)
                .decoder(SyncEventZonesPacket::decode)
                .consumerMainThread(SyncEventZonesPacket::handle)
                .add();
    }

    public static void sendZonesToAll(MinecraftServer server, List<SyncEventZonesPacket.Zone> zones) {
        if (channel != null && server != null) {
            channel.send(PacketDistributor.ALL.noArg(), new SyncEventZonesPacket(zones));
        }
    }

    public static void sendZonesToPlayer(ServerPlayer player, List<SyncEventZonesPacket.Zone> zones) {
        if (channel != null && player != null) {
            channel.send(PacketDistributor.PLAYER.with(() -> player), new SyncEventZonesPacket(zones));
        }
    }
}
