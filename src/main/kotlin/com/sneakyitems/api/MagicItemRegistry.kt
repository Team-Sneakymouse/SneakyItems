package com.sneakyitems.api

import com.sneakyitems.platform.SneakyItemsPlatform
import com.sneakyitems.service.DefinitionChangeTracker
import com.sneakyitems.util.magicitems.MagicItem
import com.sneakyitems.util.magicitems.MagicItems
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Global magic-item definitions keyed by internal name.
 * Owner plugins may replace only their own entries; foreign conflicts are logged and rejected.
 */
object MagicItemRegistry {

    private val ownersByName = ConcurrentHashMap<String, Plugin>()
    private val namespaceByOwner = ConcurrentHashMap<Plugin, String>()
    private val defsByOwner = ConcurrentHashMap<Plugin, MutableSet<String>>()

    /** Marked on every register and clear. SneakyItems re-checks stacks once changes settle. */
    @JvmStatic
    val changes = DefinitionChangeTracker()

    @JvmStatic
    fun register(owner: Plugin, pdcNamespace: String, internalName: String, item: MagicItem): Boolean {
        val existingOwner = ownersByName[internalName]
        if (existingOwner != null && existingOwner !== owner) {
            SneakyItemsPlatform.error(
                "Magic item '$internalName' already registered by ${existingOwner.name}; " +
                    "${owner.name} cannot replace it.",
            )
            return false
        }
        val prior = MagicItems.getMagicItems()[internalName]
        if (prior != null && existingOwner == null) {
            SneakyItemsPlatform.error(
                "Magic item '$internalName' has no owner record but is present; refusing replace from ${owner.name}.",
            )
            return false
        }
        namespaceByOwner[owner] = pdcNamespace
        SneakyItemsPlatform.applyOwnerNamespace(pdcNamespace)
        com.sneakyitems.service.Contraband.applyTo(internalName, item)
        val parsed = stampFromStackIfNeeded(internalName, item) ?: return false
        MagicItems.getMagicItems()[internalName] = parsed
        ownersByName[internalName] = owner
        defsByOwner.computeIfAbsent(owner) { ConcurrentHashMap.newKeySet() }.add(internalName)
        changes.markDirty()
        return true
    }

    @JvmStatic
    fun register(
        owner: Plugin,
        pdcNamespace: String,
        section: ConfigurationSection,
    ): MagicItem? {
        val internalName = section.name
        SneakyItemsPlatform.applyOwnerNamespace(pdcNamespace)
        val magicItem = MagicItems.getMagicItemFromSection(section) ?: return null
        return if (register(owner, pdcNamespace, internalName, magicItem)) magicItem else null
    }

    @JvmStatic
    fun registerFromYaml(owner: Plugin, pdcNamespace: String, yamlFile: File): Int {
        if (!yamlFile.isFile) return 0
        val yaml = YamlConfiguration.loadConfiguration(yamlFile)
        return registerFromRoot(owner, pdcNamespace, yaml)
    }

    /**
     * Registers MagicsSpells-style item YAML: prefers a top-level `magic-items:` map,
     * otherwise treats each top-level key as an item section (flat file).
     */
    @JvmStatic
    fun registerMagicItemsFile(owner: Plugin, pdcNamespace: String, yamlFile: File): Int =
        registerFromYaml(owner, pdcNamespace, yamlFile)

    @JvmStatic
    fun registerFromRoot(owner: Plugin, pdcNamespace: String, root: ConfigurationSection): Int {
        val items = root.getConfigurationSection("magic-items") ?: root
        var count = 0
        for (key in items.getKeys(false)) {
            val section = items.getConfigurationSection(key) ?: continue
            SneakyItemsPlatform.applyOwnerNamespace(pdcNamespace)
            val magicItem = MagicItems.getMagicItemFromSection(section) ?: continue
            if (register(owner, pdcNamespace, key, magicItem)) count++
        }
        return count
    }

    @JvmStatic
    fun registerFromStack(
        owner: Plugin,
        pdcNamespace: String,
        internalName: String,
        template: ItemStack,
    ): MagicItem? {
        SneakyItemsPlatform.applyOwnerNamespace(pdcNamespace)
        // a copy: the lookup returns the cached data of the template stack
        val data = MagicItems.getMagicItemDataFromItemStack(template)?.clone() ?: return null
        // a template's max stack size equal to the material's own counts as unset
        com.sneakyitems.util.itemreader.MaxStackSizeHandler.applyDefault(template, data)
        data.setAttribute(
            com.sneakyitems.util.magicitems.MagicItemData.MagicItemAttribute.MAGIC_ITEM_NAME,
            internalName,
        )
        val magicItem = MagicItems.getMagicItemFromData(data) ?: return null
        // a version from the template's data, so held copies are rebuilt when the owner changes the template
        // (left at 0, a copy stamped once is skipped by the updater forever)
        com.sneakyitems.util.magicitems.MagicItemDefinitionVersions.applyToMagicItem(
            magicItem,
            com.sneakyitems.util.magicitems.MagicItemDefinitionVersions.fingerprintString(data.toString()),
        )
        return if (register(owner, pdcNamespace, internalName, magicItem)) magicItem else null
    }

    /**
     * Template-preserving registration: the definition stack is an exact clone of [template] (every data component,
     * including data outside Bukkit's PDC such as CraftEngine's root `custom_data` id), stamped with the magic-item
     * name, [options]' permanent data and a version hashed from the stamped template's serialized bytes.
     * Held copies are rebuilt from that clone whenever the version differs; see [MagicItem.isTemplatePreserving].
     */
    @JvmStatic
    fun registerTemplate(
        owner: Plugin,
        pdcNamespace: String,
        internalName: String,
        template: ItemStack,
        options: TemplateItemOptions,
    ): MagicItem? {
        if (template.type.isAir) return null
        SneakyItemsPlatform.applyOwnerNamespace(pdcNamespace)
        val stack = template.clone()
        stack.amount = 1
        val meta = stack.itemMeta ?: return null
        val pdc = meta.persistentDataContainer
        pdc.remove(com.sneakyitems.util.magicitems.MagicItemBehaviorKeys.magicItemVersion())
        pdc.set(
            com.sneakyitems.util.magicitems.MagicItemBehaviorKeys.magicItem(),
            org.bukkit.persistence.PersistentDataType.STRING,
            internalName,
        )
        for ((key, value) in options.permanentData) {
            pdc.set(
                com.sneakyitems.util.magicitems.MagicItemBehaviorKeys.key(
                    com.sneakyitems.util.ItemPdcKeys.PERMANENT_PREFIX + key,
                ),
                org.bukkit.persistence.PersistentDataType.STRING,
                value,
            )
        }
        stack.itemMeta = meta
        com.sneakyitems.util.magicitems.ColourLayers.writeDefaults(stack, options.colourLayers, options.layerDefaults)

        // read from a throwaway clone: the lookup caches by stack
        val data = MagicItems.getMagicItemDataFromItemStack(stack.clone())?.clone() ?: return null
        data.setAttribute(
            com.sneakyitems.util.magicitems.MagicItemData.MagicItemAttribute.MAGIC_ITEM_NAME,
            internalName,
        )
        data.ignoredAttributes.addAll(options.ignoredAttributes)
        data.colourLayers = options.colourLayers

        val magicItem = MagicItem(stack, data)
        magicItem.isTemplatePreserving = true
        com.sneakyitems.util.magicitems.MagicItemDefinitionVersions.applyToMagicItem(
            magicItem,
            templateFingerprint(stack, options),
        )
        return if (register(owner, pdcNamespace, internalName, magicItem)) magicItem else null
    }

    /**
     * Hash of the stamped template's bytes plus the per-copy attribute set and the colour layers (permanent data is in the bytes).
     * The bytes include the server's DataVersion, so a Minecraft/Paper data version bump changes every template
     * version and rebuilds each held copy once. Accepted: a rebuild keeps all per-copy state.
     */
    private fun templateFingerprint(stamped: ItemStack, options: TemplateItemOptions): Long {
        val bytes = java.util.Base64.getEncoder().encodeToString(stamped.serializeAsBytes())
        val ignored = options.ignoredAttributes.map { it.name }.sorted() + options.colourLayers.map { "layer ${it.index} ${it.name}" }
        return com.sneakyitems.util.magicitems.DefinitionFingerprinter.fingerprintValue(
            mapOf("kind" to "template-v1", "template" to bytes, "ignored" to ignored),
        )
    }

    @JvmStatic
    fun clearOwner(owner: Plugin) {
        com.sneakyitems.util.magicitems.MagicItemTagging.unregisterAll(legacyOwner(owner))
        com.sneakyitems.util.magicitems.RetiredItems.removeOwner(legacyOwner(owner))
        val names = defsByOwner.remove(owner) ?: return
        namespaceByOwner.remove(owner)
        val map = MagicItems.getMagicItems()
        for (name in names) {
            if (ownersByName[name] === owner) {
                ownersByName.remove(name)
                map.remove(name)
            }
        }
        MagicItems.clearItemStackCache()
        changes.markDirty()
    }

    @JvmStatic
    fun ownerOf(internalName: String): Plugin? = ownersByName[internalName]

    /** Registry key for a plugin's API legacy mappings; kept apart from SneakyItems' own YAML mappings. */
    data class LegacyOwner(val plugin: String)

    @JvmStatic
    fun legacyOwner(owner: Plugin): LegacyOwner = LegacyOwner(owner.name)

    @JvmStatic
    fun pdcNamespace(owner: Plugin): String? = namespaceByOwner[owner]

    private fun stampFromStackIfNeeded(internalName: String, item: MagicItem): MagicItem? {
        val stack = item.itemStack.clone()
        val meta = stack.itemMeta ?: return item
        meta.persistentDataContainer.set(
            com.sneakyitems.util.magicitems.MagicItemBehaviorKeys.magicItem(),
            org.bukkit.persistence.PersistentDataType.STRING,
            internalName,
        )
        stack.itemMeta = meta
        item.setItemStack(stack)
        return item
    }
}
