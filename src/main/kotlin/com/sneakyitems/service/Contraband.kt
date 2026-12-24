package com.sneakyitems.service

import com.sneakyitems.platform.SneakyItemsPlatform
import com.sneakyitems.util.ItemPdcKeys
import com.sneakyitems.util.ItemParseUtil
import com.sneakyitems.util.magicitems.MagicItem
import com.sneakyitems.util.magicitems.MagicItemBehaviorKeys
import com.sneakyitems.util.magicitems.MagicItemData.MagicItemAttribute
import com.sneakyitems.util.magicitems.MagicItemDefinitionVersions
import com.sneakyitems.util.magicitems.MagicItems
import io.papermc.paper.datacomponent.DataComponentTypes
import io.papermc.paper.persistence.PersistentDataContainerView
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType

/**
 * The one place that says what is contraband. The mark is permanent data of the definition (`contraband: "true"`), so
 * every copy gets it, and loses it again, with the definition; [ContrabandRules] adds it to items whose own definition
 * doesn't say it. Reached through `SneakyItemsAPI`.
 */
internal object Contraband {
    /** The permanent-data name; on a stack it is `magicspells:magicspellpermanentdata_contraband`. */
    const val MARK = "contraband"
    private const val YES = "true"
    private const val LORE = "&7This item is &4CONTRABAND."

    /** Items inside items inside items; deeper than players can pack them. */
    private const val DEEPEST = 8

    private val SAID = Regex("(?i)^\\s*(this item is )?contraband\\.")
    private val plain = PlainTextComponentSerializer.plainText()

    private val rules = ContrabandRules.BUILT_IN

    /** Always this key, whichever namespace the last owner registered under: other plugins read and write it too. */
    val markKey = NamespacedKey("magicspells", ItemPdcKeys.PERMANENT_PREFIX + MARK)

    /** Also under the active namespace, where permanent data of a definition is written. */
    private fun marked(data: PersistentDataContainerView): Boolean =
        data.get(markKey, PersistentDataType.STRING) == YES ||
            data.get(MagicItemBehaviorKeys.key(ItemPdcKeys.PERMANENT_PREFIX + MARK), PersistentDataType.STRING) == YES

    /**
     * Whether [stack] itself is contraband: it is marked, or it is an item the rules or its definition name. The last
     * covers copies from before the mark, which are not rebuilt until a player next meets them.
     */
    fun isContraband(stack: ItemStack?): Boolean {
        if (stack == null || stack.isEmpty) return false
        val data = stack.persistentDataContainer
        if (marked(data)) return true
        if (rules.keys.any(data::has)) return true
        val id = MagicItemBehaviorKeys.readMagicItemName(stack) ?: return false
        return rules.lists(id) || MagicItems.getMagicItemByInternalName(id)?.itemStack?.let { marked(it.persistentDataContainer) } == true
    }

    /** The first contraband in [stack]: itself, or something packed in it at any depth. */
    fun firstIn(stack: ItemStack?, inside: (ItemStack) -> List<ItemStack> = ::contentsOf): ItemStack? = firstIn(stack, inside, 0)

    private fun firstIn(stack: ItemStack?, inside: (ItemStack) -> List<ItemStack>, depth: Int): ItemStack? {
        if (stack == null || stack.isEmpty) return null
        if (isContraband(stack)) return stack
        if (depth >= DEEPEST) return null
        return inside(stack).firstNotNullOfOrNull { firstIn(it, inside, depth + 1) }
    }

    /** What is packed in [stack]: a box's or a bundle's items, and what plugins pack under a `contents` key. */
    private fun contentsOf(stack: ItemStack): List<ItemStack> = buildList {
        stack.getData(DataComponentTypes.CONTAINER)?.contents()?.let(::addAll)
        stack.getData(DataComponentTypes.BUNDLE_CONTENTS)?.contents()?.let(::addAll)
        val data = stack.persistentDataContainer
        for (key in rules.contents) {
            val bytes = data.get(key, PersistentDataType.BYTE_ARRAY) ?: continue
            // unreadable contents belong to the plugin that packed them; it reports them when it unpacks
            runCatching { ItemStack.deserializeItemsFromBytes(bytes) }.getOrNull()?.let { addAll(it) }
        }
    }

    /**
     * Marks the definition [internalName] when the rules or its own permanent data name it, before it is registered: the
     * mark, the lore line unless its lore says it already, and another version, so that copies are rebuilt.
     */
    fun applyTo(internalName: String, item: MagicItem) {
        val stack = item.itemStack.clone()
        val meta = stack.itemMeta ?: return
        val data = meta.persistentDataContainer
        val declared = marked(data)
        if (!declared && !rules.lists(internalName)) {
            // the lore alone marks nothing: regular NPCs would go on buying it
            if (withLine(meta.lore()) == null) SneakyItemsPlatform.error(
                "Magic item '$internalName' says CONTRABAND in its lore but isn't marked: add permanent data $MARK: \"$YES\" to its definition.",
            )
            return
        }
        val attributes = item.magicItemData
        data.set(markKey, PersistentDataType.STRING, YES)
        val permanent = HashMap<String, String>()
        attributes.getAttribute<Map<String, String>>(MagicItemAttribute.PERMANENT_DATA)?.let(permanent::putAll)
        permanent[MARK] = YES
        attributes.setAttribute(MagicItemAttribute.PERMANENT_DATA, permanent)
        withLine(meta.lore())?.let { lore ->
            meta.lore(lore)
            attributes.setAttribute(MagicItemAttribute.LORE, ArrayList(lore))
        }
        stack.itemMeta = meta
        item.itemStack = stack
        MagicItemDefinitionVersions.applyToMagicItem(item, MagicItemDefinitionVersions.fingerprintString("${item.definitionVersion}|contraband-1"))
    }

    /** Marks a stack that a plugin builds without a definition. False when it was marked and said so already. */
    fun mark(stack: ItemStack): Boolean {
        val meta = stack.itemMeta ?: return false
        val lore = withLine(meta.lore())
        if (lore == null && meta.persistentDataContainer.get(markKey, PersistentDataType.STRING) == YES) return false
        meta.persistentDataContainer.set(markKey, PersistentDataType.STRING, YES)
        lore?.let(meta::lore)
        stack.itemMeta = meta
        return true
    }

    /** [lore] with the line, or null when it has it. */
    private fun withLine(lore: List<Component>?): List<Component>? {
        val lines = lore.orEmpty()
        if (lines.any { SAID.containsMatchIn(plain.serialize(it)) }) return null
        return lines + ItemParseUtil.getMiniMessage(LORE)
    }
}
