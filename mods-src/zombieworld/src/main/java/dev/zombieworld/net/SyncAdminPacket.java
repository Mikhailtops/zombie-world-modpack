package dev.zombieworld.net;

import dev.zombieworld.client.AdminScreen;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

public record SyncAdminPacket(
        boolean open,
        boolean muted,
        double tps,
        double mspt,
        int usedMemMb,
        int maxMemMb,
        int activeEvents,
        int groupCount,
        long totalOnlineCash,
        int loadedEntities,
        List<PlayerRow> players,
        List<AlertRow> alerts,
        List<String> groups,
        UUID inspectedId,
        String inspectedName,
        List<ItemStack> inspectedItems
) {
    public record PlayerRow(
            UUID id, String name, int ping, int hp, int maxHp,
            String mode, String dim, int x, int y, int z,
            long totalCash, long walletCash, long looseCash,
            String group, String skill, int alerts, boolean frozen
    ) {}

    public record AlertRow(String time, boolean high, String player, String reason) {}

    public static void encode(SyncAdminPacket p, FriendlyByteBuf buf) {
        buf.writeBoolean(p.open);
        buf.writeBoolean(p.muted);
        buf.writeDouble(p.tps);
        buf.writeDouble(p.mspt);
        buf.writeVarInt(p.usedMemMb);
        buf.writeVarInt(p.maxMemMb);
        buf.writeVarInt(p.activeEvents);
        buf.writeVarInt(p.groupCount);
        buf.writeLong(p.totalOnlineCash);
        buf.writeVarInt(p.loadedEntities);

        buf.writeVarInt(p.players.size());
        for (PlayerRow r : p.players) {
            buf.writeUUID(r.id);
            buf.writeUtf(r.name, 32);
            buf.writeVarInt(r.ping);
            buf.writeVarInt(r.hp);
            buf.writeVarInt(r.maxHp);
            buf.writeUtf(r.mode, 16);
            buf.writeUtf(r.dim, 48);
            buf.writeInt(r.x);
            buf.writeInt(r.y);
            buf.writeInt(r.z);
            buf.writeLong(r.totalCash);
            buf.writeLong(r.walletCash);
            buf.writeLong(r.looseCash);
            buf.writeUtf(r.group, 32);
            buf.writeUtf(r.skill, 40);
            buf.writeVarInt(r.alerts);
            buf.writeBoolean(r.frozen);
        }

        buf.writeVarInt(p.alerts.size());
        for (AlertRow a : p.alerts) {
            buf.writeUtf(a.time, 16);
            buf.writeBoolean(a.high);
            buf.writeUtf(a.player, 32);
            buf.writeUtf(a.reason, 160);
        }

        buf.writeVarInt(p.groups.size());
        for (String g : p.groups) {
            buf.writeUtf(g, 32);
        }

        buf.writeBoolean(p.inspectedId != null);
        if (p.inspectedId != null) {
            buf.writeUUID(p.inspectedId);
            buf.writeUtf(p.inspectedName, 32);
            buf.writeVarInt(p.inspectedItems.size());
            for (ItemStack stack : p.inspectedItems) {
                buf.writeItem(stack == null ? ItemStack.EMPTY : stack);
            }
        }
    }

    public static SyncAdminPacket decode(FriendlyByteBuf buf) {
        boolean open = buf.readBoolean();
        boolean muted = buf.readBoolean();
        double tps = buf.readDouble();
        double mspt = buf.readDouble();
        int usedMem = buf.readVarInt();
        int maxMem = buf.readVarInt();
        int activeEvents = buf.readVarInt();
        int groupCount = buf.readVarInt();
        long totalCash = buf.readLong();
        int loadedEntities = buf.readVarInt();

        int pCount = Math.min(64, buf.readVarInt());
        List<PlayerRow> players = new ArrayList<>(pCount);
        for (int i = 0; i < pCount; i++) {
            players.add(new PlayerRow(
                    buf.readUUID(), buf.readUtf(32), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                    buf.readUtf(16), buf.readUtf(48), buf.readInt(), buf.readInt(), buf.readInt(),
                    buf.readLong(), buf.readLong(), buf.readLong(),
                    buf.readUtf(32), buf.readUtf(40), buf.readVarInt(), buf.readBoolean()));
        }

        int aCount = Math.min(60, buf.readVarInt());
        List<AlertRow> alerts = new ArrayList<>(aCount);
        for (int i = 0; i < aCount; i++) {
            alerts.add(new AlertRow(buf.readUtf(16), buf.readBoolean(), buf.readUtf(32), buf.readUtf(160)));
        }

        int gCount = Math.min(64, buf.readVarInt());
        List<String> groups = new ArrayList<>(gCount);
        for (int i = 0; i < gCount; i++) {
            groups.add(buf.readUtf(32));
        }

        UUID inspectedId = null;
        String inspectedName = "";
        List<ItemStack> inspectedItems = List.of();
        if (buf.readBoolean()) {
            inspectedId = buf.readUUID();
            inspectedName = buf.readUtf(32);
            int iCount = Math.min(45, buf.readVarInt());
            inspectedItems = new ArrayList<>(iCount);
            for (int i = 0; i < iCount; i++) {
                inspectedItems.add(buf.readItem());
            }
        }
        return new SyncAdminPacket(open, muted, tps, mspt, usedMem, maxMem, activeEvents, groupCount,
                totalCash, loadedEntities, players, alerts, groups, inspectedId, inspectedName, inspectedItems);
    }

    public static void handle(SyncAdminPacket pkt, Supplier<NetworkEvent.Context> ctx) {
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> AdminScreen.receive(pkt));
        ctx.get().setPacketHandled(true);
    }
}
