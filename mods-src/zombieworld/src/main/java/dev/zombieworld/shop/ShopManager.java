package dev.zombieworld.shop;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.zombieworld.economy.MarketEconomy;
import dev.zombieworld.factions.Faction;
import dev.zombieworld.factions.FactionData;
import dev.zombieworld.factions.FactionNpcs;
import dev.zombieworld.factions.TrustTier;
import dev.zombieworld.items.WalletItem;
import dev.zombieworld.net.ModNetwork;
import dev.zombieworld.net.ShopActionPacket;
import dev.zombieworld.net.SyncShopStatePacket;
import dev.zombieworld.quests.ContractManager;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;

public final class ShopManager {
    private static final double REACH_SQUARED = 64;
    private static final int CONTACT_TICKS = 6000;
    private static ShopManager instance;

    private record Contact(UUID npc, FactionNpcs.Merchant merchant, int tick) {}

    private static final class Session {
        final UUID id = UUID.randomUUID();
        final Faction faction;
        final FactionNpcs.Merchant merchant;
        final UUID npc;
        int lastAction;
        int revision;
        int economyRevision;
        int quoteRevision;
        int reputation;
        int completedContracts;
        long balance;

        Session(FactionNpcs.Merchant merchant, UUID npc, int now) {
            this.faction = merchant.faction();
            this.merchant = merchant;
            this.npc = npc;
            lastAction = now - 4;
        }
    }

    private final Map<UUID, Contact> contacts = new HashMap<>();
    private final Map<UUID, Session> sessions = new HashMap<>();
    private ShopCatalog catalog = new ShopCatalog();
    private int revision;

    public ShopManager() {
        instance = this;
    }

    public static ShopManager instance() {
        return instance;
    }

    public void serverStarted(ServerStartedEvent event) {
        reload();
    }

    public void serverStopping(ServerStoppingEvent event) {
        contacts.clear();
        sessions.clear();
    }

    private void reload() {
        catalog = ShopCatalog.load();
        revision++;
    }

    public void register(RegisterCommandsEvent event) {
        LiteralArgumentBuilder<CommandSourceStack> open = Commands.literal("open");
        for (Faction faction : ShopCatalog.FACTIONS) {
            open.then(Commands.literal(faction.id()).executes(ctx -> openCommand(ctx.getSource(), faction)));
        }
        event.getDispatcher().register(Commands.literal("zwshop").then(open)
                .then(Commands.literal("reload").requires(source -> source.hasPermission(2)).executes(ctx -> {
                    reload();
                    ctx.getSource().sendSuccess(() -> Component.literal("Каталог фракций перезагружен."), false);
                    return 1;
                })));
    }

    private int openCommand(CommandSourceStack source, Faction faction) {
        if (!(source.getEntity() instanceof ServerPlayer player) || !player.isAlive() || player.isSpectator()) {
            source.sendFailure(Component.literal("Для открытия магазина нужен игрок."));
            return 0;
        }
        Contact contact = contacts.get(player.getUUID());
        if (contact != null && contact.merchant.faction() == faction
                && player.server.getTickCount() - contact.tick <= CONTACT_TICKS
                && validMerchant(player, contact.npc, contact.merchant)) {
            open(player, contact.merchant, contact.npc);
            return 1;
        }
        if (player.hasPermissions(2)) {
            open(player, new FactionNpcs.Merchant(faction, faction.id()), null);
            return 1;
        }
        source.sendFailure(Component.literal("Подойдите к торговцу этой фракции и взаимодействуйте с ним."));
        return 0;
    }

    public void interact(PlayerInteractEvent.EntityInteract event) {
        interact(event, event.getTarget());
    }

    public void interactSpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        interact(event, event.getTarget());
    }

    private void interact(PlayerInteractEvent event, Entity npc) {
        if (event.getHand() != InteractionHand.MAIN_HAND || !(event.getEntity() instanceof ServerPlayer player)
                || !player.isAlive() || player.isSpectator() || player.distanceToSqr(npc) > REACH_SQUARED) {
            return;
        }
        FactionNpcs.Merchant merchant = FactionNpcs.merchant(npc);
        if (merchant == null) {
            contacts.remove(player.getUUID());
            return;
        }
        contacts.put(player.getUUID(), new Contact(npc.getUUID(), merchant, player.server.getTickCount()));
        // Regular right-click opens the NPC dialog (with the "Торговать" button).
        // Shift + right-click is a fast shortcut directly into the shop (unless holding an Easy NPC tool).
        boolean holdingEasyNpcTool = BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem())
                .getNamespace().equals("easy_npc");
        if (!player.isShiftKeyDown() || holdingEasyNpcTool || FactionNpcs.keepDefaultDialogue(npc)) {
            return;
        }
        open(player, merchant, npc.getUUID());
        event.setCancellationResult(InteractionResult.SUCCESS);
        event.setCanceled(true);
    }

    private static boolean validMerchant(ServerPlayer player, UUID npc, FactionNpcs.Merchant merchant) {
        Entity entity = player.serverLevel().getEntity(npc);
        return entity != null && entity.distanceToSqr(player) <= REACH_SQUARED && merchant.equals(FactionNpcs.merchant(entity));
    }

    private static boolean valid(ServerPlayer player, Session session) {
        return player.isAlive() && !player.isSpectator() && player.containerMenu == player.inventoryMenu
                && (session.npc == null ? player.hasPermissions(2) : validMerchant(player, session.npc, session.merchant));
    }

    private void open(ServerPlayer player, FactionNpcs.Merchant merchant, UUID npc) {
        if (merchant.faction() == Faction.KORDON && !player.hasPermissions(2)) {
            int rep = FactionData.get(player.server).getPlayerScore(player, Faction.KORDON);
            if (rep < 15) {
                player.sendSystemMessage(Component.literal("§9[Кордон] §cДопуск закрыт. §fНужно §e15 репутации §f(сейчас §e"
                        + rep + "§f). Ликвидируйте бойцов ЧР или бандитов в городе, либо выполните контракт Громова."));
                return;
            }
        }
        if (player.containerMenu != player.inventoryMenu) {
            player.closeContainer();
        }
        var session = new Session(merchant, npc, player.server.getTickCount());
        sessions.put(player.getUUID(), session);
        ModNetwork.openShop(player, snapshot(player, session, "", false, false));
    }

    public void act(ServerPlayer player, ShopActionPacket action) {
        Session session = sessions.get(player.getUUID());
        if (session == null || !session.id.equals(action.session())) {
            return;
        }
        if (action.action() == ShopActionPacket.Action.CLOSE) {
            sessions.remove(player.getUUID());
            return;
        }
        if (!valid(player, session)) {
            close(player, session);
            return;
        }
        int now = player.server.getTickCount();
        if (now - session.lastAction < 4) {
            respond(player, session, "Подождите перед следующей сделкой.", false);
            return;
        }
        session.lastAction = now;
        if (action.revision() != session.quoteRevision || session.revision != revision
                || session.economyRevision != MarketEconomy.revision(player.server)
                || session.reputation != score(player, session)) {
            respond(player, session, "Каталог обновился. Проверьте цену и повторите.", false);
            return;
        }
        TrustTier trust = TrustTier.fromScore(score(player, session));
        if (trust == TrustTier.HOSTILE) {
            respond(player, session, "Враждебная фракция", false);
            return;
        }
        boolean selling = action.action() == ShopActionPacket.Action.SELL;
        ShopCatalog.Offer offer = catalog.get(session.faction, session.merchant.catalog()).offers(selling).get(action.offerId());
        int lots = action.quantity();
        if (offer == null || lots != 1 && lots != 5 && lots != 10) {
            respond(player, session, "Товар или количество недоступны.", false);
            return;
        }
        if (!offer.allowed(trust)) {
            respond(player, session, "Недостаточно доверия фракции.", false);
            return;
        }
        if (completedContracts(player, session.faction) < offer.minContracts()) {
            respond(player, session, "Нужно выполнить контрактов: " + offer.minContracts() + ".", false);
            return;
        }
        int count = offer.count() * lots;
        int unitPrice = quote(player, session.faction, offer, trust, selling);
        if (unitPrice == 0) {
            respond(player, session, "Цена скупки ниже минимальной суммы сделки.", false);
            return;
        }
        long price = (long) unitPrice * lots;
        if (selling) {
            if (!takeItems(player, offer, count)) {
                respond(player, session, "В инвентаре недостаточно подходящих предметов.", false);
                return;
            }
            WalletItem.creditPlayer(player, price);
        } else {
            if (!WalletItem.chargePlayer(player, price)) {
                respond(player, session, "Недостаточно денег.", false);
                return;
            }
            giveItems(player, offer, count);
        }
        MarketEconomy.recordTrade(player.server, session.faction,
                BuiltInRegistries.ITEM.getKey(offer.item().getItem()), selling, count);
        player.containerMenu.broadcastChanges();
        respond(player, session, (selling ? "Продано: +$" : "Куплено: −$") + price, true);
    }

    private static boolean takeItems(ServerPlayer player, ShopCatalog.Offer offer, int count) {
        var inventory = player.getInventory();
        int available = 0;
        for (ItemStack stack : inventory.items) {
            if (offer.matches(stack)) {
                available += stack.getCount();
            }
        }
        if (available < count) {
            return false;
        }
        for (int i = 0; i < inventory.items.size() && count > 0; i++) {
            ItemStack stack = inventory.items.get(i);
            if (offer.matches(stack)) {
                int take = Math.min(count, stack.getCount());
                inventory.removeItem(i, take);
                count -= take;
            }
        }
        inventory.setChanged();
        return true;
    }

    private static void giveItems(ServerPlayer player, ShopCatalog.Offer offer, int count) {
        while (count > 0) {
            ItemStack stack = offer.item().copy();
            int batch = Math.min(count, stack.getMaxStackSize());
            stack.setCount(batch);
            count -= batch;
            player.getInventory().placeItemBackInInventory(stack, false);
        }
    }

    private static int score(ServerPlayer player, Session session) {
        return FactionData.get(player.server).getPlayerScore(player, session.faction);
    }

    private static int completedContracts(ServerPlayer player, Faction faction) {
        return ContractManager.get(player.server).completedTotal(player.getUUID(), faction);
    }

    private void respond(ServerPlayer player, Session session, String message, boolean success) {
        ModNetwork.syncShop(player, snapshot(player, session, message, success, false));
    }

    private void close(ServerPlayer player, Session session) {
        sessions.remove(player.getUUID());
        ModNetwork.syncShop(player, snapshot(player, session, "Торговец больше недоступен.", false, true));
    }

    private SyncShopStatePacket snapshot(ServerPlayer player, Session session, String message,
                                         boolean success, boolean closed) {
        session.revision = revision;
        session.economyRevision = MarketEconomy.revision(player.server);
        session.reputation = score(player, session);
        session.completedContracts = completedContracts(player, session.faction);
        session.balance = WalletItem.totalPlayerBalance(player);
        TrustTier trust = TrustTier.fromScore(session.reputation);
        var shop = catalog.get(session.faction, session.merchant.catalog());
        return new SyncShopStatePacket(session.id, ++session.quoteRevision, shop.title(), shop.subtitle(), shop.theme(), shop.accent(),
                session.balance, session.reputation, trust,
                closed ? List.of() : offers(player, session.faction, shop.buy(), trust, session.completedContracts, false),
                closed ? List.of() : offers(player, session.faction, shop.sell(), trust, session.completedContracts, true),
                message, success, closed);
    }

    private int quote(ServerPlayer player, Faction faction, ShopCatalog.Offer offer, TrustTier trust, boolean selling) {
        var item = BuiltInRegistries.ITEM.getKey(offer.item().getItem());
        int price = MarketEconomy.price(player.server, faction, item, offer.basePrice(), selling,
                ShopCatalog.Offer.reputationPercent(trust), 0);
        if (selling) {
            // Compare price per physical item across all merchant roles, including the best buyer discount.
            for (var purchase : catalog.matchingPurchases(faction, offer)) {
                int buy = MarketEconomy.price(player.server, faction, item, purchase.basePrice(), false,
                        ShopCatalog.Offer.reputationPercent(TrustTier.ALLY), 0);
                int cap = (int) Math.floor(buy * MarketEconomy.sellRatio() * offer.count() / purchase.count());
                price = Math.min(price, cap);
            }
        }
        return price;
    }

    private List<SyncShopStatePacket.Offer> offers(ServerPlayer player, Faction faction,
                                                   Map<String, ShopCatalog.Offer> offers, TrustTier trust, int contracts, boolean selling) {
        return offers.values().stream().map(offer -> {
            int price = quote(player, faction, offer, trust, selling);
            int reference = selling ? offer.basePrice()
                    : Math.max(1, (offer.basePrice() * ShopCatalog.Offer.reputationPercent(trust) + 50) / 100);
            String trend = MarketEconomy.trend(price, reference);
            String label = trend.isEmpty() ? offer.label() : trend + " " + offer.label();
            if (label.length() > 96) {
                label = label.substring(0, 96);
            }
            boolean contractsMet = contracts >= offer.minContracts();
            return new SyncShopStatePacket.Offer(offer.id(), offer.item().copy(), label, offer.count(),
                    offer.basePrice(), price, offer.minTrust(), offer.minContracts(), contractsMet,
                    price > 0 && offer.allowed(trust) && contractsMet);
        }).toList();
    }

    public void serverTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.getServer().getTickCount() % 35 != 0 || sessions.isEmpty()) {
            return;
        }
        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
            Session session = sessions.get(player.getUUID());
            if (session == null) {
                continue;
            }
            if (!valid(player, session)) {
                close(player, session);
            } else if (session.revision != revision || session.economyRevision != MarketEconomy.revision(player.server)
                    || session.reputation != score(player, session)
                    || session.completedContracts != completedContracts(player, session.faction)
                    || session.balance != WalletItem.totalPlayerBalance(player)) {
                respond(player, session, "", false);
            }
        }
    }

    public void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        contacts.remove(id);
        sessions.remove(id);
    }
}
