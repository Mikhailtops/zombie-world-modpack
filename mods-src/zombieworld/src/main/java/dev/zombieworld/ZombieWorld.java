package dev.zombieworld;

import dev.zombieworld.abilities.AbilityManager;
import dev.zombieworld.abilities.AirstrikeManager;
import dev.zombieworld.abilities.SuperbWarfareCompatibility;
import dev.zombieworld.audit.AuditEvents;
import dev.zombieworld.blocks.ModBlocks;
import dev.zombieworld.blocks.RadioTowerBlock;
import dev.zombieworld.blocks.RadioTowerData;
import dev.zombieworld.client.ClientBootstrap;
import dev.zombieworld.economy.MarketEconomy;
import dev.zombieworld.events.EventManager;
import dev.zombieworld.factions.FactionCommands;
import dev.zombieworld.factions.FactionNpcs;
import dev.zombieworld.items.ModItems;
import dev.zombieworld.loot.LootEvents;
import dev.zombieworld.net.ModNetwork;
import dev.zombieworld.pda.PdaManager;
import dev.zombieworld.patrols.PatrolManager;
import dev.zombieworld.quests.ContractManager;
import dev.zombieworld.shop.ShopManager;
import dev.zombieworld.skills.Skills;
import dev.zombieworld.skills.SkillCombat;
import dev.zombieworld.skills.SkillMedicine;
import dev.zombieworld.vault.Vaults;
import dev.zombieworld.zones.ZoneManager;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

@Mod(ZombieWorld.ID)
public final class ZombieWorld {
    public static final String ID = "zombieworld";

    public ZombieWorld(FMLJavaModLoadingContext context) {
        var modBus = context.getModEventBus();
        CurrencyItems.ITEMS.register(modBus);
        ModItems.ITEMS.register(modBus);
        ModBlocks.BLOCKS.register(modBus);
        ModBlocks.ITEMS.register(modBus);
        ModBlocks.BLOCK_ENTITIES.register(modBus);
        ModCreativeTab.TABS.register(modBus);
        modBus.addListener(CurrencyItems::addToIngredients);
        modBus.addListener(ModItems::addToCreative);
        modBus.addListener(ModBlocks::addToCreative);
        context.registerConfig(ModConfig.Type.SERVER, Vaults.CONFIG, "zombieworld-vaults.toml");
        ModNetwork.init();

        var audit = new AuditEvents();
        var forgeBus = MinecraftForge.EVENT_BUS;
        forgeBus.addListener(AirstrikeManager::tick);
        forgeBus.addListener(AirstrikeManager::started);
        forgeBus.addListener(AirstrikeManager::entityJoined);
        forgeBus.addListener(SuperbWarfareCompatibility::starting);
        forgeBus.addListener(AirstrikeManager::stopping);
        forgeBus.addListener(AbilityManager::register);
        forgeBus.addListener(Skills::register);
        forgeBus.addListener(Skills::loggedIn);
        forgeBus.addListener(Skills::respawned);
        forgeBus.addListener(SkillCombat::hurt);
        forgeBus.addListener(EventPriority.LOWEST, SkillCombat::damaged);
        forgeBus.addListener(EventPriority.HIGH, SkillCombat::secondChance);
        forgeBus.addListener(EventPriority.LOWEST, SkillCombat::killed);
        forgeBus.addListener(EventPriority.LOWEST, SkillCombat::changeTarget);
        forgeBus.addListener(SkillCombat::tick);
        forgeBus.addListener(SkillCombat::stopping);
        forgeBus.addListener(EventPriority.LOWEST, SkillMedicine::useTick);
        forgeBus.addListener(SkillMedicine::modifyHeal);
        forgeBus.addListener(EventPriority.LOWEST, SkillMedicine::observeHeal);
        forgeBus.addListener(SkillMedicine::tick);
        forgeBus.addListener(SkillMedicine::stopping);
        forgeBus.addListener(ContractManager::register);
        forgeBus.addListener(ContractManager::serverStarted);
        forgeBus.addListener(EventPriority.LOWEST, ContractManager::onEntityDeath);
        forgeBus.addListener(MarketEconomy::register);
        forgeBus.addListener(MarketEconomy::start);
        forgeBus.addListener(MarketEconomy::tick);
        forgeBus.addListener(RadioTowerData::register);
        forgeBus.addListener(RadioTowerData::start);
        forgeBus.addListener(RadioTowerData::tick);
        forgeBus.addListener(EventPriority.HIGH, RadioTowerBlock::protectBreak);
        forgeBus.addListener(Vaults::register);
        forgeBus.addListener(Vaults::serverTick);
        forgeBus.addListener(EventPriority.HIGH, Vaults::protectBreak);
        forgeBus.addListener(audit::registerCommands);
        forgeBus.addListener(audit::serverStarted);
        forgeBus.addListener(audit::serverStopping);
        forgeBus.addListener(audit::command);
        forgeBus.addListener(EventPriority.LOWEST, audit::gameModeChanged);

        var loot = new LootEvents();
        forgeBus.addListener(loot::registerCommands);
        forgeBus.addListener(loot::serverStarted);
        forgeBus.addListener(loot::serverStopping);
        forgeBus.addListener(EventPriority.LOWEST, loot::placed);
        forgeBus.addListener(EventPriority.LOWEST, loot::broken);
        forgeBus.addListener(EventPriority.LOWEST, loot::rememberLootTable);
        forgeBus.addListener(loot::opened);

        forgeBus.addListener(FactionCommands::register);
        var shops = new ShopManager();
        forgeBus.addListener(shops::register);
        forgeBus.addListener(shops::serverStarted);
        forgeBus.addListener(shops::serverStopping);
        forgeBus.addListener(shops::serverTick);
        forgeBus.addListener(shops::logout);
        forgeBus.addListener(EventPriority.HIGH, shops::interact);
        forgeBus.addListener(EventPriority.HIGH, shops::interactSpecific);

        var factionNpcs = new FactionNpcs();
        forgeBus.addListener(factionNpcs::serverStarted);
        forgeBus.addListener(factionNpcs::onHurt);
        forgeBus.addListener(EventPriority.LOWEST, factionNpcs::protectFriendlyBanditTarget);
        forgeBus.addListener(factionNpcs::tick);
        forgeBus.addListener(factionNpcs::logout);
        forgeBus.addListener(EventPriority.LOWEST, FactionNpcs::drops);
        forgeBus.addListener(EventPriority.LOWEST, factionNpcs::onRoamingDeath);
        forgeBus.addListener(EventPriority.LOWEST, factionNpcs::entityJoined);
        forgeBus.addListener(factionNpcs::entityLeft);
        forgeBus.addListener(factionNpcs::serverStopping);

        var events = new EventManager();
        EventManager.setInstance(events);
        forgeBus.addListener(events::registerCommands);
        forgeBus.addListener(events::serverStarted);
        forgeBus.addListener(events::serverStopping);
        forgeBus.addListener(events::playerLoggedIn);
        forgeBus.addListener(events::playerChangedDimension);
        forgeBus.addListener(events::serverTick);
        forgeBus.addListener(events::interactBlock);
        forgeBus.addListener(events::onEntityDeath);
        forgeBus.addListener(EventPriority.LOWEST, events::onGuardDeath);
        forgeBus.addListener(EventPriority.LOWEST, events::onGuardJoin);
        forgeBus.addListener(events::onGuardLeave);
        forgeBus.addListener(EventPriority.LOWEST, events::onSkirmishDeath);

        var zones = new ZoneManager();
        ZoneManager.setInstance(zones);
        forgeBus.addListener(zones::registerCommands);
        forgeBus.addListener(zones::serverStarted);
        forgeBus.addListener(zones::serverStopping);
        forgeBus.addListener(zones::playerLoggedIn);
        forgeBus.addListener(zones::playerLoggedOut);
        forgeBus.addListener(zones::serverTick);
        forgeBus.addListener(EventPriority.HIGH, zones::onBreak);
        forgeBus.addListener(EventPriority.HIGH, zones::onPlace);
        forgeBus.addListener(EventPriority.LOWEST, zones::onExplosion);
        forgeBus.addListener(EventPriority.LOWEST, true, zones::onFinalizeSpawn);
        forgeBus.addListener(EventPriority.HIGH, zones::onMonsterJoin);
        forgeBus.addListener(EventPriority.LOWEST, zones::onEliteDeath);

        var patrols = new PatrolManager();
        forgeBus.addListener(patrols::register);
        forgeBus.addListener(patrols::started);
        forgeBus.addListener(patrols::stopping);
        forgeBus.addListener(patrols::tick);
        forgeBus.addListener(patrols::joined);
        forgeBus.addListener(EventPriority.LOWEST, patrols::onDeath);

        var pda = new PdaManager();
        PdaManager.setInstance(pda);
        forgeBus.addListener(pda::register);
        forgeBus.addListener(pda::serverStarted);
        forgeBus.addListener(pda::playerLoggedIn);

        DistExecutor.safeRunWhenOn(Dist.CLIENT, () -> ClientBootstrap::init);
    }
}
