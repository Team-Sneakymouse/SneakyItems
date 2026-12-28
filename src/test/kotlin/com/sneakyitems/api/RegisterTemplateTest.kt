package com.sneakyitems.api

import com.sneakyitems.platform.SneakyItemsPlatform
import com.sneakyitems.util.magicitems.MagicItemBehaviorKeys
import com.sneakyitems.util.magicitems.MagicItemData.MagicItemAttribute
import com.sneakyitems.util.magicitems.MagicItemUpdater
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.inventory.ItemStackMock

/**
 * MockBukkit has no root `minecraft:custom_data` (Paper keeps keys outside `PublicBukkitValues` as unhandled
 * tags that survive clone and meta round trips, but not `new ItemStack`). [RootDataStack] models exactly that:
 * a root `craftengine:id`-style entry that clone() and serializeAsBytes() carry and a fresh stack lacks.
 */
class RegisterTemplateTest {
    private var updateWas = false

    @BeforeEach fun setup() {
        MockBukkit.mock()
        updateWas = SneakyItemsPlatform.enableUpdateItemData()
    }

    @AfterEach fun cleanup() {
        SneakyItemsPlatform.setEnableUpdateItemData(updateWas)
        MockBukkit.unmock()
    }

    /** The plugin reads `update-item-data` on enable; the updater tests need it on. */
    private fun load() = MockBukkit.load(com.sneakyitems.SneakyItems::class.java)
        .also { SneakyItemsPlatform.setEnableUpdateItemData(true) }

    class RootDataStack : ItemStackMock {
        val rootCustomData = sortedMapOf<String, String>()

        constructor(type: Material) : super(type)
        constructor(source: ItemStack) : super(source) {
            if (source is RootDataStack) rootCustomData.putAll(source.rootCustomData)
        }

        override fun clone(): ItemStack = RootDataStack(this)

        override fun serializeAsBytes(): ByteArray = super.serializeAsBytes() + rootCustomData.toString().toByteArray()
    }

    private val ownerKey = NamespacedKey("sneakyfurniture", "owner")

    private fun template(ceId: String, lore: String): RootDataStack {
        val stack = RootDataStack(Material.PAPER)
        stack.rootCustomData["craftengine:id"] = ceId
        stack.editMeta {
            it.itemName(Component.text("Oak Chair"))
            it.lore(listOf(Component.text(lore)))
            it.setItemModel(NamespacedKey("lom", "furniture_oak_chair"))
        }
        return stack
    }

    private fun options() = TemplateItemOptions().storeValue("gold", 40)
        .ignoreAttribute(MagicItemAttribute.CUSTOM_MODEL_DATA)

    private fun permanent(stack: ItemStack, key: String): String? =
        stack.itemMeta.persistentDataContainer.get(
            MagicItemBehaviorKeys.key("magicspellpermanentdata_$key"), PersistentDataType.STRING,
        )

    private fun ceId(stack: ItemStack) = (stack as RootDataStack).rootCustomData["craftengine:id"]

    @Test fun `first creation keeps the template's root custom_data and stamps identity and permanent data`() {
        val plugin = load()
        val def = SneakyItemsAPI.registerTemplate(plugin, "magicspells", "furniture-oak-chair-t1",
            template("lom:oak_chair", "A chair."), options())!!
        assertTrue(def.isTemplatePreserving)
        assertNotEquals(0L, def.definitionVersion)

        val made = SneakyItemsAPI.getItemStack("furniture-oak-chair-t1")!!
        assertEquals("lom:oak_chair", ceId(made))
        assertEquals("furniture-oak-chair-t1", SneakyItemsAPI.keyOf(made))
        assertEquals("gold", permanent(made, "store_value_currency"))
        assertEquals("40", permanent(made, "store_value_amount"))
        assertEquals(NamespacedKey("lom", "furniture_oak_chair"), made.itemMeta.itemModel)
        assertEquals(def.definitionVersion, made.itemMeta.persistentDataContainer
            .get(MagicItemBehaviorKeys.magicItemVersion(), PersistentDataType.LONG))
    }

    @Test fun `registerFromStack still rebuilds from attributes and drops root custom_data`() {
        val plugin = load()
        SneakyItemsAPI.registerFromStack(plugin, "magicspells", "old-route-t2", template("lom:oak_chair", "A chair."))
        val made = SneakyItemsAPI.getItemStack("old-route-t2")!!
        assertFalse(made is RootDataStack && made.rootCustomData.isNotEmpty())
        assertFalse(SneakyItemsAPI.getByInternalName("old-route-t2")!!.isTemplatePreserving)
    }

    @Test fun `outdated copy is rebuilt from the template keeping per-copy pdc and paint`() {
        val plugin = load()
        SneakyItemsAPI.registerTemplate(plugin, "magicspells", "furniture-oak-chair-t3",
            template("lom:oak_chair_v1", "Old."), TemplateItemOptions().storeValue("gold", 10)
                .ignoreAttribute(MagicItemAttribute.CUSTOM_MODEL_DATA))
        val held = SneakyItemsAPI.getItemStack("furniture-oak-chair-t3")!!
        held.amount = 3
        held.editMeta {
            it.persistentDataContainer.set(ownerKey, PersistentDataType.STRING, "char-123")
            @Suppress("DEPRECATION") it.setCustomModelData(7)
        }

        SneakyItemsAPI.clearOwner(plugin)
        val newDef = SneakyItemsAPI.registerTemplate(plugin, "magicspells", "furniture-oak-chair-t3",
            template("lom:oak_chair", "New."), options())!!

        val updated = MagicItemUpdater.processItemStack(held, null)
        assertNotSame(held, updated)
        assertEquals("lom:oak_chair", ceId(updated))
        assertEquals(listOf<Component>(Component.text("New.")), updated.itemMeta.lore())
        assertEquals("40", permanent(updated, "store_value_amount"))
        assertEquals("char-123", updated.itemMeta.persistentDataContainer.get(ownerKey, PersistentDataType.STRING))
        @Suppress("DEPRECATION") assertEquals(7, updated.itemMeta.customModelData)
        assertEquals(3, updated.amount)
        assertEquals(newDef.definitionVersion, updated.itemMeta.persistentDataContainer
            .get(MagicItemBehaviorKeys.magicItemVersion(), PersistentDataType.LONG))
        // current now: left alone
        assertSame(updated, MagicItemUpdater.processItemStack(updated, null))
    }

    @Test fun `a template change seen only in root custom_data still reaches held copies`() {
        val plugin = load()
        SneakyItemsAPI.registerTemplate(plugin, "magicspells", "chair-t4", template("lom:chair_v1", "Same."), options())
        val old = SneakyItemsAPI.getByInternalName("chair-t4")!!.definitionVersion
        val held = SneakyItemsAPI.getItemStack("chair-t4")!!

        SneakyItemsAPI.clearOwner(plugin)
        SneakyItemsAPI.registerTemplate(plugin, "magicspells", "chair-t4", template("lom:chair_v2", "Same."), options())
        assertNotEquals(old, SneakyItemsAPI.getByInternalName("chair-t4")!!.definitionVersion)

        // every modelled attribute matches, so the attribute shortcut would only re-stamp the version
        assertEquals("lom:chair_v2", ceId(MagicItemUpdater.processItemStack(held, null)))
    }

    @Test fun `same template and options give the same version`() {
        val plugin = load()
        SneakyItemsAPI.registerTemplate(plugin, "magicspells", "chair-t5", template("lom:chair", "Same."), options())
        val first = SneakyItemsAPI.getByInternalName("chair-t5")!!.definitionVersion
        SneakyItemsAPI.clearOwner(plugin)
        SneakyItemsAPI.registerTemplate(plugin, "magicspells", "chair-t5", template("lom:chair", "Same."), options())
        assertEquals(first, SneakyItemsAPI.getByInternalName("chair-t5")!!.definitionVersion)

        SneakyItemsAPI.clearOwner(plugin)
        SneakyItemsAPI.registerTemplate(plugin, "magicspells", "chair-t5", template("lom:chair", "Same."),
            TemplateItemOptions().storeValue("gold", 41).ignoreAttribute(MagicItemAttribute.CUSTOM_MODEL_DATA))
        assertNotEquals(first, SneakyItemsAPI.getByInternalName("chair-t5")!!.definitionVersion)
    }

    @Test fun `a copy survives a Bukkit serialization round trip and stays current`() {
        val plugin = load()
        val def = SneakyItemsAPI.registerTemplate(plugin, "magicspells", "chair-t6",
            template("lom:chair", "A chair."), options())!!
        val copy = SneakyItemsAPI.getItemStack("chair-t6")!!
        copy.editMeta { it.persistentDataContainer.set(ownerKey, PersistentDataType.STRING, "char-9") }

        val yaml = YamlConfiguration()
        // plain mock stack: MockBukkit serializes the meta (PDC, components) but has no root custom_data to carry
        yaml.set("item", ItemStackMock(copy))
        val loaded = YamlConfiguration().apply { loadFromString(yaml.saveToString()) }.getItemStack("item")!!

        assertEquals("chair-t6", SneakyItemsAPI.keyOf(loaded))
        assertEquals("gold", permanent(loaded, "store_value_currency"))
        assertEquals("40", permanent(loaded, "store_value_amount"))
        assertEquals("char-9", loaded.itemMeta.persistentDataContainer.get(ownerKey, PersistentDataType.STRING))
        assertEquals(def.definitionVersion, loaded.itemMeta.persistentDataContainer
            .get(MagicItemBehaviorKeys.magicItemVersion(), PersistentDataType.LONG))
        assertSame(loaded, MagicItemUpdater.processItemStack(loaded, null))
    }

    @Test fun `ignoreAttribute refuses attributes that are never per copy`() {
        for (attr in TemplateItemOptions.NEVER_PER_COPY) {
            assertThrows(IllegalArgumentException::class.java) { TemplateItemOptions().ignoreAttribute(attr) }
        }
    }

    @Test fun colourLayersKeepTheirColourAndGoBack() {
        val plugin = load()
        fun register(lore: String, band: Int = 0x222222) = SneakyItemsAPI.registerTemplate(plugin, "magicspells", "hat", template("lom:hat", lore),
            TemplateItemOptions().colourLayer("Hat", 0, 0x7A1F2B).colourLayer("Band", 1, band))
        register("one")
        val fresh = SneakyItemsAPI.getItemStack("hat")!!.clone()
        assertEquals(listOf(ColourLayer("Hat", 0, 0x7A1F2B), ColourLayer("Band", 1, 0x222222)), SneakyItemsAPI.colourLayers(fresh))

        val dyed = fresh.clone()
        assertTrue(SneakyItemsAPI.setColour(dyed, 1, 0xFF8FC0))
        assertEquals(0x7A1F2B, SneakyItemsAPI.colourLayers(dyed)[0].rgb, "the other layer stays")

        register("two") // a new definition: held copies are rebuilt
        val rebuilt = MagicItemUpdater.processItemStack(dyed, null)
        assertEquals(listOf(0x7A1F2B, 0xFF8FC0), SneakyItemsAPI.colourLayers(rebuilt).map { it.rgb })

        assertTrue(SneakyItemsAPI.resetColour(rebuilt, 1))
        assertEquals(listOf(0x7A1F2B, 0x222222), SneakyItemsAPI.colourLayers(rebuilt).map { it.rgb })
        assertFalse(SneakyItemsAPI.resetColour(rebuilt, 2))
        register("three", band = 0x333333)
        assertEquals(0x333333, SneakyItemsAPI.colourLayers(MagicItemUpdater.processItemStack(rebuilt, null))[1].rgb, "nobody's choice any more")
        assertThrows(IllegalArgumentException::class.java) { TemplateItemOptions().colourLayer("A", 0, 0).colourLayer("B", 0, 0) }
    }
}
