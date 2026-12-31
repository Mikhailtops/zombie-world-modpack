package dev.zombieworld.shop;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import dev.zombieworld.factions.Faction;
import dev.zombieworld.factions.TrustTier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.fml.loading.FMLPaths;

final class ShopCatalog {
    static final int MAX_OFFERS = 128;
    static final List<Faction> FACTIONS = List.of(Faction.OPLOT, Faction.KORDON, Faction.STERVYATNIKI);
    private static final Map<String, Faction> CATALOGS = Map.of(
            "oplot", Faction.OPLOT, "oplot_karp", Faction.OPLOT,
            "oplot_sokolov", Faction.OPLOT, "oplot_lavrov", Faction.OPLOT,
            "kordon", Faction.KORDON, "kordon_klimov", Faction.KORDON,
            "kordon_shram", Faction.KORDON, "stervyatniki", Faction.STERVYATNIKI);

    record Offer(String id, ItemStack item, int count, int basePrice, int minTrust, int minContracts, String label) {
        boolean matches(ItemStack stack) {
            return !stack.isEmpty() && stack.is(item.getItem())
                    && (!item.hasTag() || NbtUtils.compareNbt(item.getTag(), stack.getTag(), true));
        }

        static int reputationPercent(TrustTier trust) {
            return switch (trust) {
                case DISTRUST -> 125;
                case TRUSTED -> 90;
                case ALLY -> 80;
                default -> 100;
            };
        }

        boolean allowed(TrustTier trust) {
            return switch (trust) {
                case HOSTILE -> false;
                case DISTRUST, NEUTRAL -> minTrust == 0;
                case TRUSTED -> minTrust <= 1;
                case ALLY -> true;
            };
        }
    }

    record Shop(String title, String subtitle, String theme, int accent,
                Map<String, Offer> buy, Map<String, Offer> sell) {
        Map<String, Offer> offers(boolean selling) {
            return selling ? sell : buy;
        }
    }

    private final Map<String, Shop> shops = new HashMap<>();

    Shop get(Faction faction, String key) {
        Shop selected = shops.get(key);
        return selected != null ? selected : shops.getOrDefault(faction.id(), empty(faction));
    }

    List<Offer> matchingPurchases(Faction faction, Offer sale) {
        return shops.entrySet().stream().filter(entry -> CATALOGS.get(entry.getKey()) == faction)
                .flatMap(entry -> entry.getValue().buy().values().stream())
                .filter(purchase -> sale.matches(purchase.item())).toList();
    }

    private static Shop empty(Faction faction) {
        String theme = faction == Faction.STERVYATNIKI ? "sterv" : faction.id();
        return new Shop(faction.displayName(), "", theme, 0xFF89978D, Map.of(), Map.of());
    }

    static ShopCatalog load() {
        var result = new ShopCatalog();
        var logger = LogUtils.getLogger();
        var path = FMLPaths.CONFIGDIR.get().resolve("zombieworld-shops.json");
        if (Files.notExists(path)) {
            logger.warn("Missing zombieworld-shops.json; faction shops use an empty catalog.");
            return result;
        }
        try (var reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            JsonObject shops = JsonParser.parseReader(reader).getAsJsonObject().getAsJsonObject("shops");
            for (var catalog : CATALOGS.entrySet()) {
                String key = catalog.getKey();
                Faction faction = catalog.getValue();
                if (shops.has(key)) {
                    try {
                        var json = shops.getAsJsonObject(key);
                        var fallback = empty(faction);
                        String theme = string(json, "theme", fallback.theme(), 16);
                        if (!List.of("oplot", "kordon", "sterv").contains(theme)) {
                            theme = fallback.theme();
                        }
                        String color = string(json, "accent", "#89978D", 7);
                        int accent = color.matches("#[0-9a-fA-F]{6}")
                                ? 0xFF000000 | Integer.parseInt(color.substring(1), 16) : fallback.accent();
                        result.shops.put(key, new Shop(string(json, "title", fallback.title(), 96),
                                string(json, "subtitle", "", 120), theme, accent,
                                readOffers(json.getAsJsonArray("buy"), key, "buy"),
                                readOffers(json.getAsJsonArray("sell"), key, "sell")));
                    } catch (RuntimeException invalid) {
                        logger.warn("Invalid shop '{}' in zombieworld-shops.json: {}", key, invalid.getMessage());
                    }
                }
            }
            int buying = result.shops.values().stream().mapToInt(s -> s.buy().size()).sum();
            int selling = result.shops.values().stream().mapToInt(s -> s.sell().size()).sum();
            logger.info("Loaded zombieworld-shops.json: {} shops, {} buy offers, {} sell offers.",
                    result.shops.size(), buying, selling);
        } catch (Exception invalid) {
            logger.warn("Cannot load zombieworld-shops.json; faction shops use an empty catalog: {}", invalid.getMessage());
            return new ShopCatalog();
        }
        return result;
    }

    private static Map<String, Offer> readOffers(JsonArray entries, String key, String direction) {
        Map<String, Offer> offers = new LinkedHashMap<>();
        if (entries == null) {
            return offers;
        }
        for (int i = 0; i < Math.min(entries.size(), MAX_OFFERS); i++) {
            try {
                var json = entries.get(i).getAsJsonObject();
                String id = json.get("id").getAsString();
                if (!id.matches("[a-z0-9_-]{1,48}") || offers.containsKey(id)) {
                    throw new IllegalArgumentException("invalid or repeated id " + id);
                }
                var item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(json.get("item").getAsString()));
                if (item == Items.AIR) {
                    throw new IllegalArgumentException("unknown item " + json.get("item").getAsString());
                }
                var icon = new ItemStack(item);
                if (json.has("nbt")) {
                    String nbt = json.get("nbt").getAsString();
                    if (nbt.length() > 4096) {
                        throw new IllegalArgumentException("NBT exceeds 4096 characters");
                    }
                    icon.setTag(TagParser.parseTag(nbt));
                }
                int count = integer(json, "count", 1, 1, 64);
                int price = integer(json, "price", 0, 1, 1_000_000);
                int trust = integer(json, "minTrust", 0, 0, 2);
                int contracts = integer(json, "minContracts", 0, 0, Integer.MAX_VALUE);
                offers.put(id, new Offer(id, icon, count, price, trust, contracts,
                        string(json, "label", icon.getHoverName().getString(), 96)));
            } catch (Exception invalid) {
                LogUtils.getLogger().warn("Skipping shop {} {} offer #{}: {}", key, direction, i + 1,
                        invalid.getMessage());
            }
        }
        return offers;
    }

    private static int integer(JsonObject json, String key, int fallback, int min, int max) {
        int value = json.has(key) ? json.get(key).getAsBigDecimal().intValueExact() : fallback;
        if (value < min || value > max) {
            throw new IllegalArgumentException("invalid " + key + " " + value);
        }
        return value;
    }

    private static String string(JsonObject json, String key, String fallback, int max) {
        String value = json.has(key) ? json.get(key).getAsString() : fallback;
        return value.length() <= max ? value : value.substring(0, max);
    }
}
