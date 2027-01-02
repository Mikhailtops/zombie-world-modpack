package dev.zombieworld.pda;

import com.google.gson.Gson;
import com.mojang.logging.LogUtils;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.fml.loading.FMLPaths;

public final class MarketCatalog {
    public record Offer(String id, String category, String title, ResourceLocation itemId,
                        ItemStack stack, List<ItemStack> extraStacks, int basePrice, int minRep) {}

    private record Category(String id, String title) {}
    private record ExtraItem(String item, String nbt, int count) {}
    private record Row(String id, String category, String title, String item, String nbt, int count,
                       List<ExtraItem> extraItems, int basePrice, int minRep) {}
    private record CatalogFile(List<Category> categories, List<Row> offers) {}

    private MarketCatalog() {}

    public static List<Offer> load() {
        var path = FMLPaths.CONFIGDIR.get().resolve("zombieworld-pda-market.json");
        var logger = LogUtils.getLogger();
        Map<String, String> categories = new LinkedHashMap<>();
        List<Offer> offers = new ArrayList<>();
        var ids = new HashSet<String>();
        try (var reader = Files.newBufferedReader(path)) {
            CatalogFile file = new Gson().fromJson(reader, CatalogFile.class);
            for (Category entry : file.categories()) {
                if (entry != null && entry.id() != null && entry.title() != null && !entry.title().isBlank()) {
                    categories.putIfAbsent(entry.id(), trim(entry.title(), 32));
                }
            }
            for (Row row : file.offers()) {
                if (offers.size() >= 32) {
                    break;
                }
                try {
                    String category = categories.get(row.category());
                    var id = ResourceLocation.tryParse(row.item());
                    var item = id == null ? Items.AIR : BuiltInRegistries.ITEM.get(id);
                    if (category == null || row.id() == null || !row.id().matches("[a-z0-9_.-]{1,48}")
                            || ids.contains(row.id()) || row.title() == null || row.title().isBlank()
                            || item == Items.AIR || ResourceLocation.parse("zombieworld:wallet").equals(id)
                            || row.count() < 1 || row.count() > 64 || row.basePrice() < 1 || row.basePrice() > 1_000_000) {
                        throw new IllegalArgumentException("unknown item/category, duplicate ID or invalid quantity/price");
                    }
                    var stack = new ItemStack(item, row.count());
                    if (row.nbt() != null && !row.nbt().isBlank()) {
                        stack.setTag(TagParser.parseTag(row.nbt()));
                    }
                    List<ItemStack> extraStacks = new ArrayList<>();
                    if (row.extraItems() != null) {
                        for (ExtraItem extra : row.extraItems()) {
                            var extraId = ResourceLocation.tryParse(extra.item());
                            var extraItem = extraId == null ? Items.AIR : BuiltInRegistries.ITEM.get(extraId);
                            if (extraItem == Items.AIR || ResourceLocation.parse("zombieworld:wallet").equals(extraId)
                                    || extra.count() < 1 || extra.count() > 64) {
                                throw new IllegalArgumentException("invalid extraItems entry: " + extra.item());
                            }
                            var extraStack = new ItemStack(extraItem, extra.count());
                            if (extra.nbt() != null && !extra.nbt().isBlank()) {
                                extraStack.setTag(TagParser.parseTag(extra.nbt()));
                            }
                            extraStacks.add(extraStack);
                        }
                    }
                    ids.add(row.id());
                    offers.add(new Offer(row.id(), category, trim(row.title(), 64), id, stack,
                            List.copyOf(extraStacks), row.basePrice(), row.minRep()));
                } catch (Exception invalid) {
                    logger.warn("Skipping PDA offer {}: {}", row == null ? "<empty>" : row.id(), invalid.toString());
                }
            }
        } catch (Exception invalid) {
            logger.warn("Cannot load zombieworld-pda-market.json: {}", invalid.toString());
            return List.of();
        }
        logger.info("Loaded zombieworld-pda-market.json: {} categories, {} offers.", categories.size(), offers.size());
        return List.copyOf(offers);
    }

    private static String trim(String text, int length) {
        return text.length() <= length ? text : text.substring(0, length);
    }
}
