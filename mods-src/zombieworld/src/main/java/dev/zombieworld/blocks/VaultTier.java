package dev.zombieworld.blocks;

import dev.zombieworld.ZombieWorld;
import dev.zombieworld.items.ModItems;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.Item;

public enum VaultTier implements StringRepresentable {
    GREEN("green"), BLUE("blue"), RED("red");

    private final String id;
    private final ResourceLocation lootTable;

    VaultTier(String id) {
        this.id = id;
        lootTable = ResourceLocation.fromNamespaceAndPath(ZombieWorld.ID, "chests/vault_" + id);
    }

    @Override
    public String getSerializedName() {
        return id;
    }

    public ResourceLocation lootTable() {
        return lootTable;
    }

    public Item keycard() {
        return switch (this) {
            case GREEN -> ModItems.KEYCARD_GREEN.get();
            case BLUE -> ModItems.KEYCARD_BLUE.get();
            case RED -> ModItems.KEYCARD_RED.get();
        };
    }
}
