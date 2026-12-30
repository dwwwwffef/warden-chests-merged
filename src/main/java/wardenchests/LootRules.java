package wardenchests;

import java.util.List;
import java.util.Set;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.ArrowItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.SpawnEggItem;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.registry.tag.TagKey;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;

/** Loot rules from the config, supporting blacklist mode, junk filtering, tags, IDs, and item classes. */
final class LootRules {
    /** Plain vanilla trash skipped automatically when filterJunk is enabled (never skips custom/enchanted items). */
    private static final Set<String> JUNK_PATHS = Set.of(
            "arrow", "spectral_arrow", "tipped_arrow",
            "rotten_flesh", "poisonous_potato",
            "wheat_seeds", "beetroot_seeds", "melon_seeds", "pumpkin_seeds",
            "dirt", "cobblestone", "cobbled_deepslate", "gravel",
            "andesite", "diorite", "granite", "tuff",
            "stick", "bowl", "glass_bottle",
            "bone", "spider_eye", "string", "feather", "flint",
            "dead_bush", "poppy", "dandelion");

    private LootRules() {
    }

    /** Entries: "namespace:item", "item", "namespace:*", "#namespace:tag", or "class:ClassName". */
    private static boolean matches(ItemStack stack, List<String> entries) {
        if (entries == null || entries.isEmpty()) {
            return false;
        }
        Item item = stack.getItem();
        Identifier id = Registries.ITEM.getId(item);
        for (String raw : entries) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String entry = raw.trim();
            if (entry.startsWith("#")) {
                Identifier tag = Identifier.tryParse(entry.substring(1));
                if (tag != null && stack.isIn(TagKey.of(RegistryKeys.ITEM, tag))) {
                    return true;
                }
            } else if (entry.startsWith("class:")) {
                String target = entry.substring("class:".length()).trim();
                if (!target.isEmpty() && (item.getClass().getSimpleName().equalsIgnoreCase(target)
                        || item.getClass().getName().equalsIgnoreCase(target))) {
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

    static boolean listed(ItemStack stack) {
        return matches(stack, ChestConfig.get().extraLootIds);
    }

    static boolean blacklisted(ItemStack stack) {
        ChestConfig config = ChestConfig.get();
        return config.blacklist.containsKey(Loot.key(stack)) || matches(stack, config.blacklistIds);
    }

    /** True for obvious junk (arrows, spawn eggs, plain trash) unless the item is special/custom/enchanted. */
    static boolean isJunk(ItemStack stack) {
        if (!ChestConfig.get().filterJunk || stack.isEmpty() || Route.keyKind(stack) != 0) {
            return false;
        }
        // Keep enchanted, renamed, or custom-modeled items (e.g., special server items).
        if (stack.hasEnchantments()
                || stack.get(DataComponentTypes.STORED_ENCHANTMENTS) != null
                        && !stack.get(DataComponentTypes.STORED_ENCHANTMENTS).isEmpty()
                || stack.get(DataComponentTypes.CUSTOM_NAME) != null
                || stack.get(DataComponentTypes.CUSTOM_MODEL_DATA) != null) {
            return false;
        }
        Item item = stack.getItem();
        if (stack.isIn(ItemTags.ARROWS) || item instanceof ArrowItem || item instanceof SpawnEggItem) {
            return true;
        }
        Identifier id = Registries.ITEM.getId(item);
        String path = id.getPath();
        if (path.endsWith("_spawn_egg") || path.equals("arrow") || path.endsWith("_arrow")) {
            return true;
        }
        return "minecraft".equals(id.getNamespace()) && JUNK_PATHS.contains(path);
    }

    static boolean wanted(ItemStack stack) {
        ChestConfig config = ChestConfig.get();
        if (stack.isEmpty()) {
            return false;
        }
        if (Route.keyKind(stack) != 0) {
            return true;
        }
        if (blacklisted(stack)) {
            return false;
        }
        if (config.valuables.containsKey(Loot.key(stack)) || listed(stack)) {
            return true;
        }
        if (config.lootBlacklistMode) {
            return !isJunk(stack);
        }
        if (isJunk(stack)) {
            return false;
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
        return config.lootBlacklistMode || config.lootAllValuable || config.lootUnknownItems
                || !config.extraLootIds.isEmpty();
    }
}
