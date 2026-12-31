package dev.zombieworld.net;

import dev.zombieworld.client.ContractScreen;
import dev.zombieworld.quests.ContractManager.Difficulty;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

public record SyncContractsPacket(boolean open, String selected, List<FactionInfo> factions, Active active) {
    public record FactionInfo(String id, String name, int cooldown, int daily, int limit, int total, List<Row> offers) {}
    public record Row(String id, String title, int goal, int cash, int reputation, Difficulty difficulty) {}
    public record Active(String faction, String title, int progress, int goal, Difficulty difficulty, int cash, int reputation) {}

    public static void encode(SyncContractsPacket packet, FriendlyByteBuf buffer) {
        buffer.writeBoolean(packet.open);
        buffer.writeUtf(packet.selected, 24);
        buffer.writeCollection(packet.factions, (buf, tab) -> {
            buf.writeUtf(tab.id, 24);
            buf.writeUtf(tab.name, 32);
            buf.writeVarInt(tab.cooldown);
            buf.writeVarInt(tab.daily);
            buf.writeVarInt(tab.limit);
            buf.writeVarInt(tab.total);
            buf.writeCollection(tab.offers, (rowBuf, row) -> {
                rowBuf.writeUtf(row.id, 48);
                rowBuf.writeUtf(row.title, 96);
                rowBuf.writeVarInt(row.goal);
                rowBuf.writeVarInt(row.cash);
                rowBuf.writeVarInt(row.reputation);
                rowBuf.writeEnum(row.difficulty);
            });
        });
        buffer.writeNullable(packet.active, (buf, value) -> {
            buf.writeUtf(value.faction, 24);
            buf.writeUtf(value.title, 96);
            buf.writeVarInt(value.progress);
            buf.writeVarInt(value.goal);
            buf.writeEnum(value.difficulty);
            buf.writeVarInt(value.cash);
            buf.writeVarInt(value.reputation);
        });
    }

    public static SyncContractsPacket decode(FriendlyByteBuf buffer) {
        boolean open = buffer.readBoolean();
        String selected = buffer.readUtf(24);
        var factions = buffer.readCollection(FriendlyByteBuf.limitValue(java.util.ArrayList::new, 3),
                buf -> new FactionInfo(buf.readUtf(24), buf.readUtf(32), buf.readVarInt(), buf.readVarInt(),
                        buf.readVarInt(), buf.readVarInt(), buf.readCollection(FriendlyByteBuf.limitValue(java.util.ArrayList::new, 64),
                                row -> new Row(row.readUtf(48), row.readUtf(96), row.readVarInt(), row.readVarInt(),
                                        row.readVarInt(), row.readEnum(Difficulty.class)))));
        Active active = buffer.readNullable(buf -> new Active(buf.readUtf(24), buf.readUtf(96), buf.readVarInt(),
                buf.readVarInt(), buf.readEnum(Difficulty.class), buf.readVarInt(), buf.readVarInt()));
        return new SyncContractsPacket(open, selected, factions, active);
    }

    public static void handle(SyncContractsPacket packet, Supplier<NetworkEvent.Context> context) {
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ContractScreen.receive(packet));
        context.get().setPacketHandled(true);
    }
}
