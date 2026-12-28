package com.sneakyitems.service

import com.sneakyitems.util.magicitems.MagicItemBehaviorKeys
import com.sneakyitems.util.magicitems.MagicItemTagging
import com.sneakyitems.util.magicitems.MagicItems
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import java.util.function.UnaryOperator

/**
 * Items and models that are gone, and what took their place: `SneakyItemsAPI.registerRetiredItem` and
 * `registerRetiredModel`. The updater asks it for every stack it checks, so copies in inventories, opened chests and
 * loaded entities follow. By owner; an owner's entries go with its definitions.
 */
object RetiredItems {
    private data class Name(val owner: Any, val now: String)
    private data class Model(val owner: Any, val replace: UnaryOperator<ItemStack>)

    @Volatile private var names: Map<String, Name> = emptyMap()
    @Volatile private var models: Map<NamespacedKey, Model> = emptyMap()

    @JvmStatic
    fun isEmpty(): Boolean = names.isEmpty() && models.isEmpty()

    @Synchronized
    fun addNames(owner: Any, renamed: Map<String, String>) {
        names = names + renamed.mapValues { Name(owner, it.value) }
        MagicItemTagging.mappingsChanged()
    }

    @Synchronized
    fun addModels(owner: Any, replaced: Map<NamespacedKey, UnaryOperator<ItemStack>>) {
        models = models + replaced.mapValues { Model(owner, it.value) }
        MagicItemTagging.mappingsChanged()
    }

    @JvmStatic
    @Synchronized
    fun removeOwner(owner: Any) {
        if (names.values.none { it.owner == owner } && models.values.none { it.owner == owner }) return
        names = names.filterValues { it.owner != owner }
        models = models.filterValues { it.owner != owner }
        MagicItemTagging.mappingsChanged()
    }

    /** The item [name] is called now, or null: a name that is registered isn't retired, and its successor must be there. */
    fun nameNow(name: String): String? {
        val now = names[name]?.now ?: return null
        val items = MagicItems.getMagicItems()
        return now.takeIf { name !in items && it in items }
    }

    /** [stack] under its item's new name (the updater then rebuilds it), or [stack] itself. */
    @JvmStatic
    fun rename(stack: ItemStack): ItemStack {
        if (names.isEmpty()) return stack
        val now = nameNow(MagicItemBehaviorKeys.readMagicItemName(stack) ?: return stack) ?: return stack
        return stack.clone().apply {
            editPersistentDataContainer { it.set(MagicItemBehaviorKeys.magicItem(), PersistentDataType.STRING, now) }
        }
    }

    /** [stack] with its retired model replaced by the owner's function, or [stack] itself. */
    @JvmStatic
    fun replaceModel(stack: ItemStack): ItemStack {
        if (models.isEmpty() || !stack.hasItemMeta()) return stack
        val meta = stack.itemMeta
        if (!meta.hasItemModel()) return stack
        val model = models[meta.itemModel ?: return stack] ?: return stack
        return model.replace.apply(stack.clone())
    }

    /** Whether [rename] or [replaceModel] would change [stack]. */
    @JvmStatic
    fun isRetired(stack: ItemStack): Boolean {
        if (isEmpty() || stack.isEmpty) return false
        if (MagicItemBehaviorKeys.readMagicItemName(stack)?.let(::nameNow) != null) return true
        if (models.isEmpty() || !stack.hasItemMeta()) return false
        val meta = stack.itemMeta
        return meta.hasItemModel() && meta.itemModel in models
    }
}
