package dev.zombieworld.pda;

import dev.zombieworld.events.EventData;
import dev.zombieworld.events.EventManager;
import dev.zombieworld.events.EventType;
import dev.zombieworld.factions.Faction;
import dev.zombieworld.factions.FactionData;
import dev.zombieworld.factions.TrustTier;
import dev.zombieworld.items.ModItems;
import dev.zombieworld.items.WalletItem;
import dev.zombieworld.net.ModNetwork;
import dev.zombieworld.net.SyncPdaStatePacket;
import dev.zombieworld.net.SyncEventZonesPacket;
import dev.zombieworld.zones.ZoneManager;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.entity.player.PlayerEvent;

public final class PdaManager {
    private static final String STARTER_PDA_TAG = "zw_received_pda";
    private static final int MAX_LOG = 14;
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");

    private static PdaManager instance;
    private final Deque<String> radioLog = new ArrayDeque<>();

    public static void setInstance(PdaManager manager) {
        instance = manager;
    }

    public static PdaManager instance() {
        return instance;
    }

    public static void recordRadio(String rawMessage) {
        if (instance == null || rawMessage == null || rawMessage.isBlank()) {
            return;
        }
        String stripped = rawMessage.replaceAll("§[0-9a-fk-or]", "")
                .replace("[Метка на карту]", "")
                .trim();
        if (stripped.isEmpty()) {
            return;
        }
        if (stripped.length() > 96) {
            stripped = stripped.substring(0, 93) + "...";
        }
        String stamped = "[" + LocalTime.now().format(CLOCK) + "] " + stripped;
        synchronized (instance.radioLog) {
            instance.radioLog.addFirst(stamped);
            while (instance.radioLog.size() > MAX_LOG) {
                instance.radioLog.removeLast();
            }
        }
    }

    public void playerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        var pdata = player.getPersistentData();
        var persisted = pdata.getCompound(ServerPlayer.PERSISTED_NBT_TAG);
        if (!persisted.getBoolean(STARTER_PDA_TAG)) {
            persisted.putBoolean(STARTER_PDA_TAG, true);
            pdata.put(ServerPlayer.PERSISTED_NBT_TAG, persisted);
            ItemStack pda = new ItemStack(ModItems.PDA.get(), 1);
            if (!player.getInventory().add(pda)) {
                player.drop(pda, false);
            }
            player.sendSystemMessage(Component.literal("§a[104.2 FM] §fВам выдан §aПолевой КПК§f. Рынок доступен в SAFE-зонах."));
        }
    }

    public int bestDiscountPct(ServerPlayer player) {
        FactionData data = FactionData.get(player.server);
        int best = Math.max(
                data.getPlayerScore(player, Faction.OPLOT),
                Math.max(data.getPlayerScore(player, Faction.KORDON), data.getPlayerScore(player, Faction.STERVYATNIKI)));
        if (best >= 50) {
            return 20;
        }
        if (best >= 20) {
            return 10;
        }
        return 0;
    }

    public boolean isOnline(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        if (!level.dimension().location().equals(ZoneManager.CITY_ID)) {
            return false;
        }
        return ZoneManager.tierAt(player.server, player.getBlockX(), player.getBlockZ()).isSafe();
    }

    public void sendState(ServerPlayer player, boolean openScreen) {
        MinecraftServer server = player.server;
        ServerLevel city = server.getLevel(net.minecraft.resources.ResourceKey.create(
                net.minecraft.core.registries.Registries.DIMENSION, ZoneManager.CITY_ID));
        boolean inCity = player.serverLevel().dimension().location().equals(ZoneManager.CITY_ID);
        String zoneName = "Вне города";
        String zoneTierId = "none";
        boolean online = false;
        if (inCity && ZoneManager.instance() != null) {
            var rz = ZoneManager.instance().resolve(server, player.getBlockX(), player.getBlockZ());
            zoneName = rz.name();
            zoneTierId = rz.tier().id();
            online = rz.tier().isSafe();
        }
        long balance = WalletItem.totalPlayerBalance(player);
        int discount = bestDiscountPct(player);

        long now = city == null ? 0L : city.getGameTime();
        List<SyncPdaStatePacket.EventInfo> events = new ArrayList<>();
        for (EventData.ActiveEvent ev : EventData.get(server).active()) {
            String status;
            int eventState;
            int secondsLeft;
            if (ev.phase == EventData.Phase.WARNING) {
                eventState = SyncEventZonesPacket.STATE_WARNING;
                status = "Скоро";
                secondsLeft = (int) Math.max(0, (ev.triggerGameTime - now) / 20L);
            } else if (ev.type == EventType.AIRDROP && !ev.landed) {
                eventState = SyncEventZonesPacket.STATE_LOCKED;
                status = "Снижается";
                secondsLeft = 0;
            } else if (ev.guardLocked() && ev.guardsRemaining() > 0) {
                eventState = SyncEventZonesPacket.STATE_LOCKED;
                status = "Охрана: " + ev.guardsRemaining();
                secondsLeft = (int) Math.max(0, (ev.unlockGameTime - now) / 20L);
            } else if (now < ev.unlockGameTime) {
                eventState = SyncEventZonesPacket.STATE_LOCKED;
                status = "Заблокирован";
                secondsLeft = (int) Math.max(0, (ev.unlockGameTime - now) / 20L);
            } else if (ev.type == EventType.WAVE) {
                eventState = SyncEventZonesPacket.STATE_SIREN;
                status = "Волна " + ev.wavesSpawned + "/" + ev.totalWaves();
                secondsLeft = (int) Math.max(0, (ev.expireGameTime - now) / 20L);
            } else {
                eventState = SyncEventZonesPacket.STATE_UNLOCKED;
                status = "Активен";
                secondsLeft = (int) Math.max(0, (ev.expireGameTime - now) / 20L);
            }
            BlockPos showPos = ev.phase == EventData.Phase.WARNING
                    ? new BlockPos(ev.approxX, ev.pos.getY(), ev.approxZ)
                    : ev.pos;
            events.add(new SyncPdaStatePacket.EventInfo(
                    ev.id, ev.type.id(), ev.label(), ev.eventClass, eventState,
                    status, secondsLeft, showPos.getX(), showPos.getY(), showPos.getZ()));
        }

        FactionData fd = FactionData.get(server);
        List<SyncPdaStatePacket.FactionInfo> factions = new ArrayList<>();
        for (Faction f : Faction.values()) {
            int score = fd.getPlayerScore(player, f);
            factions.add(new SyncPdaStatePacket.FactionInfo(
                    f.id(), f.displayName(), score, TrustTier.fromScore(score).displayName()));
        }

        List<SyncPdaStatePacket.OfferInfo> offers = new ArrayList<>();
        for (int i = 0; i < MarketCatalog.OFFERS.size(); i++) {
            MarketCatalog.Offer o = MarketCatalog.OFFERS.get(i);
            offers.add(new SyncPdaStatePacket.OfferInfo(i, o.title(), o.discountedPrice(discount)));
        }

        List<String> logs;
        synchronized (radioLog) {
            logs = new ArrayList<>(radioLog);
        }

        ModNetwork.sendPdaState(player, new SyncPdaStatePacket(
                openScreen, online, zoneName, zoneTierId, balance, discount,
                events, factions, offers, logs));
    }

    public void handleOrder(ServerPlayer player, int offerIndex, int rawQuantity) {
        if (!isOnline(player)) {
            player.displayClientMessage(Component.literal("§c[КПК] Нет радиосигнала — вернитесь в SAFE-зону."), true);
            sendState(player, false);
            return;
        }
        if (offerIndex < 0 || offerIndex >= MarketCatalog.OFFERS.size()) {
            return;
        }
        int qty = Math.max(1, Math.min(10, rawQuantity));
        MarketCatalog.Offer offer = MarketCatalog.OFFERS.get(offerIndex);
        int discount = bestDiscountPct(player);
        int unitPrice = offer.discountedPrice(discount);
        int totalPrice = unitPrice * qty;
        if (!WalletItem.chargePlayer(player, totalPrice)) {
            player.displayClientMessage(Component.literal("§c[КПК] Недостаточно средств! Нужно $" + totalPrice + "."), true);
            player.playNotifySound(SoundEvents.NOTE_BLOCK_BASS.get(), SoundSource.PLAYERS, 0.8f, 0.6f);
            sendState(player, false);
            return;
        }
        ItemStack unit = offer.createStack();
        if (unit.isEmpty()) {
            player.sendSystemMessage(Component.literal("§c[КПК] Ошибка товара: " + offer.itemId()));
            sendState(player, false);
            return;
        }
        List<ItemStack> cargo = new ArrayList<>();
        int totalItems = unit.getCount() * qty;
        int maxStack = Math.max(1, unit.getMaxStackSize());
        while (totalItems > 0) {
            int take = Math.min(maxStack, totalItems);
            ItemStack part = unit.copy();
            part.setCount(take);
            cargo.add(part);
            totalItems -= take;
        }
        String label = qty > 1 ? (offer.title() + " ×" + qty) : offer.title();
        EventManager evm = EventManager.instance();
        if (evm != null) {
            evm.spawnMarketDrop(player.serverLevel(), player, cargo, label);
        } else {
            for (ItemStack part : cargo) {
                if (!player.getInventory().add(part)) {
                    player.drop(part, false);
                }
            }
        }
        player.playNotifySound(SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.8f, 1.25f);
        player.sendSystemMessage(Component.literal("§a[104.2 FM] §fЗаказ «" + label + "» оплачен ($"
                + totalPrice + "). Мини-аирдроп уже сбрасывается рядом!"));
        recordRadio("Заказ " + player.getGameProfile().getName() + ": " + label + " ($" + totalPrice + ")");
        sendState(player, false);
    }
}
