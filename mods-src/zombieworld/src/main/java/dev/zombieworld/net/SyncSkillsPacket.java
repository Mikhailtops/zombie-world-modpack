package dev.zombieworld.net;

import dev.zombieworld.client.SkillsScreen;
import dev.zombieworld.skills.SkillBranch;
import dev.zombieworld.skills.SkillsData.Cooldown;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

public record SyncSkillsPacket(boolean open, SkillBranch branch, int level, int xp, int nextXp, int dailyXp,
                               int rate, boolean freeReset, boolean extraContract, List<Integer> cooldowns) {
    public SyncSkillsPacket {
        cooldowns = List.copyOf(cooldowns);
    }

    public static void encode(SyncSkillsPacket packet, FriendlyByteBuf buf) {
        buf.writeBoolean(packet.open);
        buf.writeEnum(packet.branch);
        buf.writeVarInt(packet.level);
        buf.writeVarInt(packet.xp);
        buf.writeVarInt(packet.nextXp);
        buf.writeVarInt(packet.dailyXp);
        buf.writeVarInt(packet.rate);
        buf.writeBoolean(packet.freeReset);
        buf.writeBoolean(packet.extraContract);
        packet.cooldowns.forEach(buf::writeVarInt);
    }

    public static SyncSkillsPacket decode(FriendlyByteBuf buf) {
        boolean open = buf.readBoolean();
        SkillBranch branch = buf.readEnum(SkillBranch.class);
        int level = buf.readVarInt();
        int xp = buf.readVarInt();
        int next = buf.readVarInt();
        int daily = buf.readVarInt();
        int rate = buf.readVarInt();
        boolean free = buf.readBoolean();
        boolean extra = buf.readBoolean();
        var cooldowns = new ArrayList<Integer>();
        for (Cooldown ignored : Cooldown.values()) {
            cooldowns.add(buf.readVarInt());
        }
        return new SyncSkillsPacket(open, branch, level, xp, next, daily, rate, free, extra, cooldowns);
    }

    public static void handle(SyncSkillsPacket packet, Supplier<NetworkEvent.Context> context) {
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> SkillsScreen.receive(packet));
        context.get().setPacketHandled(true);
    }
}
