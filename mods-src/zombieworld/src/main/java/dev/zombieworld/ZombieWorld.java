package dev.zombieworld;

import dev.zombieworld.audit.AuditEvents;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

@Mod(ZombieWorld.ID)
public final class ZombieWorld {
    public static final String ID = "zombieworld";

    public ZombieWorld(FMLJavaModLoadingContext context) {
        var modBus = context.getModEventBus();
        CurrencyItems.ITEMS.register(modBus);
        modBus.addListener(CurrencyItems::addToIngredients);

        var audit = new AuditEvents();
        var forgeBus = MinecraftForge.EVENT_BUS;
        forgeBus.addListener(audit::registerCommands);
        forgeBus.addListener(audit::serverStarted);
        forgeBus.addListener(audit::serverStopping);
        forgeBus.addListener(audit::command);
        forgeBus.addListener(EventPriority.LOWEST, audit::gameModeChanged);
    }
}
