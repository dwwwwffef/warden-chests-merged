package wardenchests;

import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.tag.TagKey;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;

/** Loot rules from the config, in addition to the items remembered in game. */
final class LootRules {
    private LootRules() {
    }

    /** Entries of extraLootIds: "namespace:item", "item", "namespace:*" or "#namespace:tag". */
    static boolean listed(ItemStack stack) {
        Identifier id = Registries.ITEM.getId(stack.getItem());
        for (String raw : ChestConfig.get().extraLootIds) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String entry = raw.trim();
            if (entry.startsWith("#")) {
                Identifier tag = Identifier.tryParse(entry.substring(1));
                if (tag != null && stack.isIn(TagKey.of(RegistryKeys.ITEM, tag))) {
                    return true;
                }
            } else if (entry.endsWith(":*")) {
                if (id.getNamespace().equals(entry.substring(0, entry.length() - 2))) {
                    return true;
                }
            } else if (id.equals(Identifier.tryParse(entry))) {
                return true;
            }
        }
        return false;
    }

    static boolean wanted(ItemStack stack) {
        ChestConfig config = ChestConfig.get();
        if (listed(stack)) {
            return true;
        }
        if (config.lootAllValuable && (stack.getRarity() != Rarity.COMMON || stack.hasEnchantments()
                || stack.get(DataComponentTypes.STORED_ENCHANTMENTS) != null
                        && !stack.get(DataComponentTypes.STORED_ENCHANTMENTS).isEmpty()
                || stack.get(DataComponentTypes.CUSTOM_NAME) != null)) {
            return true;
        }
        // Modded items, and server items drawn with their own model on top of a vanilla one.
        return config.lootUnknownItems && (!"minecraft".equals(Registries.ITEM.getId(stack.getItem()).getNamespace())
                || stack.get(DataComponentTypes.CUSTOM_MODEL_DATA) != null);
    }

    static boolean active() {
        ChestConfig config = ChestConfig.get();
        return config.lootAllValuable || config.lootUnknownItems || !config.extraLootIds.isEmpty();
    }
}
