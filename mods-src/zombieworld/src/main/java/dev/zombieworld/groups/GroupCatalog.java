package dev.zombieworld.groups;

import java.util.Locale;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.registries.BuiltInRegistries;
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
        LEATHER(0, null),
        SWAT(170, "marbledsarsenal:swat_armor"),
        RIOT(125, "marbledsarsenal:riot_armor"),
        DESERT(140, "marbledsarsenal:desert_military_armor"),
        WINTER(150, "marbledsarsenal:winter_military_armor"),
        STEEL(205, "mcore:steel"),
        HEAVY(245, "marbledsarsenal:swat_armor");

        public final int price;
        private final String prefix;

        Armor(int price, String prefix) {
            this.price = price;
            this.prefix = prefix;
        }

        public void equip(GroupRecruit recruit) {
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                if (slot.getType() == EquipmentSlot.Type.ARMOR) recruit.setItemSlot(slot, new ItemStack(piece(slot)));
            }
        }

        private Item piece(EquipmentSlot slot) {
            String suffix = switch (slot) {
                case HEAD -> "helmet";
                case CHEST -> "chestplate";
                case LEGS -> "leggings";
                case FEET -> "boots";
                default -> throw new IllegalArgumentException("Not an armor slot");
            };
            String id = this == HEAVY && slot == EquipmentSlot.HEAD ? "marbledsarsenal:olive_combat_helmet"
                    : this == HEAVY && slot == EquipmentSlot.CHEST ? "marbledsarsenal:black_plate_carrier_heavy"
                    : prefix == null ? "minecraft:leather_" + suffix : prefix + "_" + suffix;
            return BuiltInRegistries.ITEM.getOptional(ResourceLocation.tryParse(id))
                    .orElseGet(() -> BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("minecraft", "iron_" + suffix)));
        }
    }

    public enum Weapon {
        AXE(0, 0, 3, 23, Items.IRON_AXE), BOW(65, 24, 21, 32, Items.BOW),
        GLOCK_17(130, 51, 19, 13, "glock_17", "SEMI", 17),
        M1911(145, 35, 18, 16, "m1911", "SEMI", 7),
        DB_SHORT(155, 24, 12, 24, "db_short", "BURST", 2),
        M870(190, 30, 16, 26, "m870", "SEMI", 5),
        UZI(220, 60, 19, 8, "uzi", "AUTO", 20),
        MP5A5(255, 90, 24, 15, "hk_mp5a5", "BURST", 30),
        M16A1(290, 60, 31, 10, "m16a1", "AUTO", 20),
        AK47(320, 90, 30, 9, "ak47", "AUTO", 30),
        G36K(335, 90, 33, 10, "g36k", "AUTO", 30),
        M4A1(345, 90, 32, 8, "m4a1", "AUTO", 30),
        AUG(365, 90, 34, 11, "aug", "AUTO", 30),
        M700(395, 25, 42, 34, "m700", "SEMI", 5);

        public final int price, supply, range, cadence, magazine;
        final String gunId, mode;
        private final Item vanilla;

        Weapon(int price, int supply, int range, int cadence, Item vanilla) {
            this(price, supply, range, cadence, null, null, 0, vanilla);
        }

        Weapon(int price, int supply, int range, int cadence, String gunId, String mode, int magazine) {
            this(price, supply, range, cadence, gunId, mode, magazine, null);
        }

        Weapon(int price, int supply, int range, int cadence, String gunId, String mode, int magazine, Item vanilla) {
            this.price = price;
            this.supply = supply;
            this.range = range;
            this.cadence = cadence;
            this.gunId = gunId;
            this.mode = mode;
            this.magazine = magazine;
            this.vanilla = vanilla;
        }

        public boolean firearm() { return gunId != null; }

        public ItemStack item() { return firearm() ? RecruitGuns.item(this) : new ItemStack(vanilla); }
    }

    public enum Post { GATE, REST, BENCH, RADIO }
    public enum Profile { NONE, OUTPOST, WORKSHOP, RADIO_NODE }
    public enum Relation { NEUTRAL, ALLY, WAR }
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
        ROADBLOCK(Role.ASSAULT, 9, 135, 65),
        DEFENSE(Role.ASSAULT, 7, 125, 55), PARTS(Role.SCOUT, 6, 95, 48), SOS(Role.MEDIC, 6, 110, 58);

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
                "textures/entity/group/skin_" + Math.floorMod(index, SKIN_COUNT + 6) + ".png");
    }

    private GroupCatalog() {}
}
