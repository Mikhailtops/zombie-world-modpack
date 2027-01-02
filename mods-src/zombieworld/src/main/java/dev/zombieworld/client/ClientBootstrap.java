package dev.zombieworld.client;

import com.mojang.logging.LogUtils;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;
import dev.zombieworld.net.SkillActionPacket.Action;
import dev.zombieworld.skills.SkillBranch;
import dev.zombieworld.groups.GroupEntities;
import dev.zombieworld.net.AdminActionPacket;
import dev.zombieworld.net.GroupActionPacket;
import dev.zombieworld.net.ModNetwork;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import xaero.map.WorldMapSession;
import xaero.map.highlight.AbstractHighlighter;
import xaero.map.highlight.HighlighterRegistry;

public final class ClientBootstrap {
    private static WorldMapSession lastSession;
    private static Object highlighter;
    private static Object cityHighlighter;
    private static boolean xaeroFailed;
    private static final KeyMapping SKILLS = new KeyMapping("key.zombieworld.skills", GLFW.GLFW_KEY_K, "key.categories.zombieworld");
    private static final KeyMapping MARK = new KeyMapping("key.zombieworld.mark", GLFW.GLFW_KEY_V, "key.categories.zombieworld");
    private static final KeyMapping GROUP = new KeyMapping("key.zombieworld.group", GLFW.GLFW_KEY_F7, "key.categories.zombieworld");
    private static final KeyMapping ADMIN = new KeyMapping("key.zombieworld.admin", GLFW.GLFW_KEY_F8, "key.categories.zombieworld");

    private ClientBootstrap() {}

    public static void init() {
        FMLJavaModLoadingContext.get().getModEventBus().addListener(ClientBootstrap::onRegisterOverlays);
        FMLJavaModLoadingContext.get().getModEventBus().addListener(ClientBootstrap::registerKeys);
        FMLJavaModLoadingContext.get().getModEventBus().addListener(ClientBootstrap::registerRenderers);
        MinecraftForge.EVENT_BUS.addListener(ClientBootstrap::onClientLogout);
        MinecraftForge.EVENT_BUS.addListener(ClientBootstrap::skillKeys);
        MinecraftForge.EVENT_BUS.addListener(GroupOrderInput::click);
        if (ModList.get().isLoaded("xaeroworldmap")) {
            MinecraftForge.EVENT_BUS.addListener(ClientBootstrap::onClientTick);
        }
    }

    private static void registerKeys(RegisterKeyMappingsEvent event) {
        event.register(SKILLS);
        event.register(MARK);
        event.register(GROUP);
        event.register(ADMIN);
    }

    private static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(GroupEntities.RECRUIT.get(), GroupRecruitRenderer::new);
    }

    private static void skillKeys(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || Minecraft.getInstance().player == null) {
            return;
        }
        while (SKILLS.consumeClick()) {
            SkillsScreen.send(Action.REFRESH, SkillBranch.NONE, true);
        }
        while (MARK.consumeClick()) {
            SkillsScreen.send(Action.MARK_TARGET, SkillBranch.NONE, false);
        }
        while (GROUP.consumeClick()) {
            ModNetwork.sendGroupAction(GroupActionPacket.simple(GroupActionPacket.Action.OPEN));
        }
        while (ADMIN.consumeClick()) {
            ModNetwork.sendAdminAction(AdminActionPacket.simple(AdminActionPacket.Action.OPEN));
        }
        GroupOrderInput.tick();
    }

    private static void onRegisterOverlays(RegisterGuiOverlaysEvent event) {
        event.registerAboveAll("zone_banner", new ZoneBannerOverlay());
        event.registerAboveAll("event_hud", new EventHudOverlay());
    }

    private static void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        ClientZones.clear();
        ClientCityZones.clear();
        ClientPda.clear();
        ZoneBannerOverlay.clear();
        GroupOrderInput.clear();
        lastSession = null;
    }

    static void invalidateXaeroHashes() {
        if (!ModList.get().isLoaded("xaeroworldmap") || xaeroFailed) {
            return;
        }
        try {
            WorldMapSession session = WorldMapSession.getCurrentSession();
            if (session == null || session.getMapProcessor() == null) {
                return;
            }
            var mapWorld = session.getMapProcessor().getMapWorld();
            if (mapWorld == null || mapWorld.getCurrentDimension() == null) {
                return;
            }
            var handler = mapWorld.getCurrentDimension().getHighlightHandler();
            if (handler != null) {
                handler.clearCachedHashes();
            }
        } catch (Throwable ignored) {
        }
    }

    private static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || xaeroFailed) {
            return;
        }
        try {
            WorldMapSession session = WorldMapSession.getCurrentSession();
            if (session == null || session == lastSession || session.getMapProcessor() == null) {
                return;
            }
            HighlighterRegistry registry = session.getMapProcessor().getHighlighterRegistry();
            if (registry == null) {
                return;
            }
            if (cityHighlighter == null) {
                cityHighlighter = new CityZoneHighlighter();
            }
            if (highlighter == null) {
                highlighter = new XaeroWorldMapZones();
            }
            registerSafely(registry, (AbstractHighlighter) cityHighlighter);
            registerSafely(registry, (AbstractHighlighter) highlighter);
            lastSession = session;
            invalidateXaeroHashes();
        } catch (Throwable ex) {
            xaeroFailed = true;
            LogUtils.getLogger().warn("Could not register Zombie World map zone highlighter with Xaero's World Map.", ex);
        }
    }

    @SuppressWarnings("unchecked")
    private static void registerSafely(HighlighterRegistry registry, AbstractHighlighter h)
            throws ReflectiveOperationException {
        if (registry.getHighlighters().contains(h)) {
            return;
        }
        try {
            registry.register(h);
        } catch (UnsupportedOperationException frozen) {
            Field f = HighlighterRegistry.class.getDeclaredField("highlighters");
            f.setAccessible(true);
            List<AbstractHighlighter> current = (List<AbstractHighlighter>) f.get(registry);
            List<AbstractHighlighter> updated = new ArrayList<>(current);
            updated.add(h);
            f.set(registry, Collections.unmodifiableList(updated));
        }
    }
}
