package dev.zombieworld.groups;

import java.util.Locale;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public final class GroupCatalog {
    public static final int CREATION_PRICE = 2000;
    public static final int RESUPPLY_PRICE = 50;
    public static final int REFIT_FEE = 75;
    public static final int EMBLEM_COUNT = 8;
    public static final int SKINS_PER_PALETTE = 8;
    public static final int SKIN_COUNT = 32;
    private static final int[] RANKS = {0, 120, 330, 700, 1200};

    public enum Palette {
        OLIVE(0xBDD387), STEEL(0x80D1E5), AMBER(0xF0B970), WINE(0xF690AD);

        public final int color;

        Palette(int color) {
            this.color = color;
        }
    }

    public enum Armor {
        LEATHER(0, Items.LEATHER_HELMET, Items.LEATHER_CHESTPLATE, Items.LEATHER_LEGGINGS, Items.LEATHER_BOOTS),
        CHAIN(85, Items.CHAINMAIL_HELMET, Items.CHAINMAIL_CHESTPLATE, Items.CHAINMAIL_LEGGINGS, Items.CHAINMAIL_BOOTS),
        IRON(170, Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS);

        public final int price;
        private final Item[] pieces;

        Armor(int price, Item... pieces) {
            this.price = price;
            this.pieces = pieces;
        }

        public void equip(GroupRecruit recruit) {
            recruit.setItemSlot(EquipmentSlot.HEAD, new ItemStack(pieces[0]));
            recruit.setItemSlot(EquipmentSlot.CHEST, new ItemStack(pieces[1]));
            recruit.setItemSlot(EquipmentSlot.LEGS, new ItemStack(pieces[2]));
            recruit.setItemSlot(EquipmentSlot.FEET, new ItemStack(pieces[3]));
        }

        public ItemStack icon() {
            return new ItemStack(pieces[1]);
        }
    }

    public enum Weapon {
        AXE(0, 0, Items.IRON_AXE), BOW(65, 24, Items.BOW), PISTOL(130, 30, Items.CROSSBOW);

        public final int price;
        public final int supply;
        private final Item fallback;

        Weapon(int price, int supply, Item fallback) {
            this.price = price;
            this.supply = supply;
            this.fallback = fallback;
        }

        public ItemStack item() {
            if (this == PISTOL) {
                ItemStack pistol = RecruitGuns.pistol();
                if (!pistol.isEmpty()) return pistol;
            }
            return new ItemStack(fallback);
        }
    }

    public enum Role {
        MEMBER(700, 1, 24), SCOUT(1350, 1, 26), MEDIC(1550, 3, 30), ASSAULT(1800, 4, 36);

        public final int price;
        public final int rank;
        public final int health;

        Role(int price, int rank, int health) {
            this.price = price;
            this.rank = rank;
            this.health = health;
        }
    }

    public enum Order { POST, FOLLOW, CLEAR, HOME }

    public enum Operation {
        CACHE(Role.SCOUT, 5, 65, 40),
        EVACUATION(Role.MEDIC, 7, 100, 55),
        ROADBLOCK(Role.ASSAULT, 9, 135, 65);

        public final Role role;
        public final int minutes;
        public final int reward;
        public final int xp;

        Operation(Role role, int minutes, int reward, int xp) {
            this.role = role;
            this.minutes = minutes;
            this.reward = reward;
            this.xp = xp;
        }
    }

    public static int price(Role role, Armor armor, Weapon weapon) {
        return role.price + armor.price + weapon.price;
    }

    public static int refitPrice(Armor oldArmor, Weapon oldWeapon, Armor armor, Weapon weapon) {
        return REFIT_FEE + Math.max(0, armor.price - oldArmor.price) + Math.max(0, weapon.price - oldWeapon.price);
    }

    public static int rank(int xp) {
        int rank = 1;
        while (rank < RANKS.length && xp >= RANKS[rank]) rank++;
        return rank;
    }

    public static int next(int xp) {
        int rank = rank(xp);
        return rank == RANKS.length ? RANKS[rank - 1] : RANKS[rank];
    }

    public static int rankStart(int xp) {
        return RANKS[rank(xp) - 1];
    }

    public static int capacity(int xp) {
        return Math.min(4, rank(xp) + 1);
    }

    public static String key(Enum<?> value) {
        return "group.zombieworld." + value.getDeclaringClass().getSimpleName().toLowerCase(Locale.ROOT)
                + "." + value.name().toLowerCase(Locale.ROOT);
    }

    public static ResourceLocation skin(int index) {
        return ResourceLocation.fromNamespaceAndPath("zombieworld",
                "textures/entity/group/skin_" + Math.floorMod(index, SKIN_COUNT) + ".png");
    }

    private GroupCatalog() {}
}
