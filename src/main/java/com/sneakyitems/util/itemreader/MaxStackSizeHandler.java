package com.sneakyitems.util.itemreader;

import com.sneakyitems.util.magicitems.MagicItemData;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;

import static com.sneakyitems.util.magicitems.MagicItemData.MagicItemAttribute.MAX_STACK_SIZE;

public class MaxStackSizeHandler {
    private static final String CONFIG_NAME = MAX_STACK_SIZE.toString();

    /** Max stack size of a magic item whose definition does not set one (materials that do not stack stay at 1). */
    public static final int DEFAULT_MAX_STACK_SIZE = 99;

    public static void process(ConfigurationSection config, ItemMeta meta, MagicItemData data) {
        Integer maxStackSize = null;
        if (config.isInt(CONFIG_NAME)) {
            maxStackSize = config.getInt(CONFIG_NAME);
        } else if (config.isString(CONFIG_NAME)) {
            try {
                maxStackSize = Integer.valueOf(config.getString(CONFIG_NAME));
            } catch (NumberFormatException ignored) {}
        } else return;


        meta.setMaxStackSize(maxStackSize);
        data.setAttribute(MAX_STACK_SIZE, maxStackSize);
    }

    public static void processItemMeta(ItemMeta meta, MagicItemData data) {
        if (data.hasAttribute(MAX_STACK_SIZE)) meta.setMaxStackSize((int) data.getAttribute(MAX_STACK_SIZE));
    }

    public static void processMagicItemData(ItemMeta meta, MagicItemData data) {
        if (meta.hasMaxStackSize()) data.setAttribute(MAX_STACK_SIZE, meta.getMaxStackSize());
    }

    /**
     * Whether a definition gets {@link #DEFAULT_MAX_STACK_SIZE}.
     *
     * @param materialDefault        the material's own max stack size; 1 (does not stack) never gets the default
     * @param explicit               the max stack size the definition sets, or null
     * @param materialDefaultIsUnset true for definitions read from an ItemStack, where a max stack size equal to the
     *                               material's own cannot be told apart from an unset one
     * @param hasMaxDamage           the item has a max damage component (Minecraft rejects stackable damageable items)
     */
    public static boolean needsDefault(int materialDefault, Integer explicit, boolean materialDefaultIsUnset,
                                       boolean hasMaxDamage) {
        if (materialDefault <= 1 || hasMaxDamage) return false;
        if (explicit == null) return true;
        return materialDefaultIsUnset && explicit == materialDefault;
    }

    /**
     * Gives a built definition stack the default max stack size when it does not set one, recording it in
     * {@code data}. Returns whether it did, so the caller can change the definition version and held copies are
     * rebuilt.
     */
    public static boolean applyDefault(ItemStack item, MagicItemData data, boolean materialDefaultIsUnset) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return false;
        Integer explicit = meta.hasMaxStackSize() ? meta.getMaxStackSize() : null;
        if (!needsDefault(materialMaxStackSize(item.getType()), explicit, materialDefaultIsUnset, hasMaxDamage(meta)))
            return false;
        meta.setMaxStackSize(DEFAULT_MAX_STACK_SIZE);
        item.setItemMeta(meta);
        data.setAttribute(MAX_STACK_SIZE, DEFAULT_MAX_STACK_SIZE);
        return true;
    }

    /**
     * {@link #applyDefault} for data read from an ItemStack template (before the definition stack is built from it):
     * a max stack size equal to the material's own counts as unset.
     */
    public static boolean applyDefault(ItemStack template, MagicItemData data) {
        ItemMeta meta = template.getItemMeta();
        if (meta == null) return false;
        Integer explicit = data.hasAttribute(MAX_STACK_SIZE) ? (Integer) data.getAttribute(MAX_STACK_SIZE) : null;
        if (!needsDefault(materialMaxStackSize(template.getType()), explicit, true, hasMaxDamage(meta))) return false;
        data.setAttribute(MAX_STACK_SIZE, DEFAULT_MAX_STACK_SIZE);
        return true;
    }

    private static int materialMaxStackSize(Material type) {
        return type.getMaxStackSize();
    }

    private static boolean hasMaxDamage(ItemMeta meta) {
        return meta instanceof Damageable damageable && damageable.hasMaxDamage();
    }

}
