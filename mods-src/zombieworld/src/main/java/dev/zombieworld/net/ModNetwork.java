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
    private static final String PROTOCOL = "14";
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
        channel.messageBuilder(SyncCityZonesPacket.class, 1, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(SyncCityZonesPacket::encode)
                .decoder(SyncCityZonesPacket::decode)
                .consumerMainThread(SyncCityZonesPacket::handle)
                .add();
        channel.messageBuilder(SyncPdaStatePacket.class, 2, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(SyncPdaStatePacket::encode)
                .decoder(SyncPdaStatePacket::decode)
                .consumerMainThread(SyncPdaStatePacket::handle)
                .add();
        channel.messageBuilder(PdaOrderPacket.class, 3, NetworkDirection.PLAY_TO_SERVER)
                .encoder(PdaOrderPacket::encode)
                .decoder(PdaOrderPacket::decode)
                .consumerMainThread(PdaOrderPacket::handle)
                .add();
        channel.messageBuilder(PdaRefreshPacket.class, 4, NetworkDirection.PLAY_TO_SERVER)
                .encoder(PdaRefreshPacket::encode)
                .decoder(PdaRefreshPacket::decode)
                .consumerMainThread(PdaRefreshPacket::handle)
                .add();
        channel.messageBuilder(ZoneEnterPacket.class, 5, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(ZoneEnterPacket::encode)
                .decoder(ZoneEnterPacket::decode)
                .consumerMainThread(ZoneEnterPacket::handle)
                .add();
        channel.messageBuilder(OpenShopPacket.class, 6, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(OpenShopPacket::encode)
                .decoder(OpenShopPacket::decode)
                .consumerMainThread(OpenShopPacket::handle)
                .add();
        channel.messageBuilder(ShopActionPacket.class, 7, NetworkDirection.PLAY_TO_SERVER)
                .encoder(ShopActionPacket::encode)
                .decoder(ShopActionPacket::decode)
                .consumerMainThread(ShopActionPacket::handle)
                .add();
        channel.messageBuilder(SyncShopStatePacket.class, 8, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(SyncShopStatePacket::encode)
                .decoder(SyncShopStatePacket::decode)
                .consumerMainThread(SyncShopStatePacket::handle)
                .add();
        channel.messageBuilder(ContractActionPacket.class, 9, NetworkDirection.PLAY_TO_SERVER)
                .encoder(ContractActionPacket::encode).decoder(ContractActionPacket::decode)
                .consumerMainThread(ContractActionPacket::handle).add();
        channel.messageBuilder(SyncContractsPacket.class, 10, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(SyncContractsPacket::encode).decoder(SyncContractsPacket::decode)
                .consumerMainThread(SyncContractsPacket::handle).add();
        channel.messageBuilder(SyncSkillsPacket.class, 11, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(SyncSkillsPacket::encode).decoder(SyncSkillsPacket::decode)
                .consumerMainThread(SyncSkillsPacket::handle).add();
        channel.messageBuilder(SkillActionPacket.class, 12, NetworkDirection.PLAY_TO_SERVER)
                .encoder(SkillActionPacket::encode).decoder(SkillActionPacket::decode)
                .consumerMainThread(SkillActionPacket::handle).add();
        channel.messageBuilder(GroupActionPacket.class, 13, NetworkDirection.PLAY_TO_SERVER)
                .encoder(GroupActionPacket::encode).decoder(GroupActionPacket::decode)
                .consumerMainThread(GroupActionPacket::handle).add();
        channel.messageBuilder(SyncGroupPacket.class, 14, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(SyncGroupPacket::encode).decoder(SyncGroupPacket::decode)
                .consumerMainThread(SyncGroupPacket::handle).add();
        channel.messageBuilder(GroupNoticePacket.class, 15, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(GroupNoticePacket::encode).decoder(GroupNoticePacket::decode)
                .consumerMainThread(GroupNoticePacket::handle).add();
        channel.messageBuilder(AdminActionPacket.class, 16, NetworkDirection.PLAY_TO_SERVER)
                .encoder(AdminActionPacket::encode).decoder(AdminActionPacket::decode)
                .consumerMainThread(AdminActionPacket::handle).add();
        channel.messageBuilder(SyncAdminPacket.class, 17, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(SyncAdminPacket::encode).decoder(SyncAdminPacket::decode)
                .consumerMainThread(SyncAdminPacket::handle).add();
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

    public static void sendCityZonesToAll(MinecraftServer server, SyncCityZonesPacket pkt) {
        if (channel != null && server != null) {
            channel.send(PacketDistributor.ALL.noArg(), pkt);
        }
    }

    public static void sendCityZonesToPlayer(ServerPlayer player, SyncCityZonesPacket pkt) {
        if (channel != null && player != null) {
            channel.send(PacketDistributor.PLAYER.with(() -> player), pkt);
        }
    }

    public static void sendPdaState(ServerPlayer player, SyncPdaStatePacket pkt) {
        if (channel != null && player != null) {
            channel.send(PacketDistributor.PLAYER.with(() -> player), pkt);
        }
    }

    public static void sendZoneEnter(ServerPlayer player, ZoneEnterPacket pkt) {
        if (channel != null && player != null) {
            channel.send(PacketDistributor.PLAYER.with(() -> player), pkt);
        }
    }

    public static void sendPdaOrder(String offerId, int quantity, int shownPrice) {
        if (channel != null) {
            channel.sendToServer(new PdaOrderPacket(offerId, quantity, shownPrice));
        }
    }

    public static void sendPdaRefresh() {
        if (channel != null) {
            channel.sendToServer(new PdaRefreshPacket());
        }
    }

    public static void openShop(ServerPlayer player, SyncShopStatePacket state) {
        channel.send(PacketDistributor.PLAYER.with(() -> player), new OpenShopPacket(state));
    }

    public static void syncShop(ServerPlayer player, SyncShopStatePacket state) {
        channel.send(PacketDistributor.PLAYER.with(() -> player), state);
    }

    public static void sendShopAction(ShopActionPacket action) {
        channel.sendToServer(action);
    }

    public static void sendContractAction(ContractActionPacket.Action action, String faction, String id) {
        channel.sendToServer(new ContractActionPacket(action, faction, id));
    }

    public static void sendContracts(ServerPlayer player, SyncContractsPacket packet) {
        channel.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    public static void syncSkills(ServerPlayer player, SyncSkillsPacket packet) {
        channel.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    public static void sendSkillAction(SkillActionPacket packet) {
        channel.sendToServer(packet);
    }

    public static void sendGroupAction(GroupActionPacket packet) {
        channel.sendToServer(packet);
    }

    public static void sendGroup(ServerPlayer player, SyncGroupPacket packet) {
        channel.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    public static void noticeGroup(ServerPlayer player, net.minecraft.network.chat.Component message) {
        if (player.connection != null) {
            channel.send(PacketDistributor.PLAYER.with(() -> player), new GroupNoticePacket(message));
        }
    }

    public static void sendAdmin(ServerPlayer player, SyncAdminPacket packet) {
        if (player != null && player.connection != null) {
            channel.send(PacketDistributor.PLAYER.with(() -> player), packet);
        }
    }

    public static void sendAdminAction(AdminActionPacket packet) {
        if (channel != null) {
            channel.sendToServer(packet);
        }
    }
}
