package dev.zombieworld.pda;

import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public final class MarketCatalog {
    public record Offer(String title, String itemId, String nbt, int count, int basePrice, int minRep) {
        public int discountedPrice(int discountPct) {
            return Math.max(1, (int) Math.round(basePrice * (100 - discountPct) / 100.0));
        }

        public ItemStack createStack() {
            ResourceLocation rl = ResourceLocation.tryParse(itemId);
            if (rl == null) {
                return ItemStack.EMPTY;
            }
            Item item = BuiltInRegistries.ITEM.getOptional(rl).orElse(Items.AIR);
            if (item == Items.AIR) {
                return ItemStack.EMPTY;
            }
            ItemStack stack = new ItemStack(item, Math.max(1, count));
            if (nbt != null && !nbt.isEmpty()) {
                try {
                    CompoundTag tag = TagParser.parseTag(nbt);
                    stack.setTag(tag);
                } catch (Exception ignored) {
                }
            }
            return stack;
        }
    }

    public static final List<Offer> OFFERS = List.of(
            new Offer("Аптечка", "marbledsfirstaid:first_aid_kit", "", 1, 55, 0),
            new Offer("Патроны 9mm ×24", "tacz:ammo", "{AmmoId:\"tacz:9mm\"}", 24, 30, 0),
            new Offer("Патроны 12g ×12", "tacz:ammo", "{AmmoId:\"tacz:12g\"}", 12, 35, 0),
            new Offer("Патроны 5.56 ×24", "tacz:ammo", "{AmmoId:\"tacz:556x45\"}", 24, 65, 0),
            new Offer("Патроны 7.62 ×24", "tacz:ammo", "{AmmoId:\"tacz:762x39\"}", 24, 65, 0),
            new Offer("Красная шашка", "zombieworld:flare_red", "", 1, 75, 0),
            new Offer("Вакцина", "cure:vaccine", "", 1, 300, 0),
            new Offer("Зелёная шашка (аирдроп)", "zombieworld:flare_green", "", 1, 450, 0)
    );

    private MarketCatalog() {}
}
