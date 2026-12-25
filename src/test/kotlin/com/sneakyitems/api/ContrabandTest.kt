package com.sneakyitems.api

import com.sneakyitems.platform.SneakyItemsPlatform
import com.sneakyitems.service.Contraband
import com.sneakyitems.util.magicitems.MagicItemUpdater
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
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
import org.mockbukkit.mockbukkit.plugin.PluginMock

class ContrabandTest {
    private var updateWas = false
    private lateinit var owner: PluginMock

    @BeforeEach fun setup() {
        MockBukkit.mock()
        updateWas = SneakyItemsPlatform.enableUpdateItemData()
        MockBukkit.load(com.sneakyitems.SneakyItems::class.java)
        SneakyItemsPlatform.setEnableUpdateItemData(true)
        owner = MockBukkit.createMockPlugin("Goods")
    }

    @AfterEach fun cleanup() {
        SneakyItemsAPI.clearOwner(owner)
        SneakyItemsPlatform.setEnableUpdateItemData(updateWas)
        MockBukkit.unmock()
    }

    private fun register(id: String, vararg lore: String, more: String = ""): ItemStack {
        val yaml = YamlConfiguration()
        yaml.loadFromString("magic-items:\n  $id:\n    type: paper\n    name: Thing\n    lore:\n" + lore.joinToString("") { "      - \"$it\"\n" } + more)
        assertEquals(1, SneakyItemsAPI.registerFromRoot(owner, "magicspells", yaml))
        return SneakyItemsAPI.getItemStack(id)!!
    }

    private fun lore(stack: ItemStack) = stack.itemMeta.lore().orEmpty().map { PlainTextComponentSerializer.plainText().serialize(it) }

    private fun marked(stack: ItemStack) = stack.persistentDataContainer.has(Contraband.markKey, PersistentDataType.STRING)

    /** A copy as it was handed out before the mark: the same item without mark, line and today's version. */
    private fun oldCopy(id: String, vararg lore: String): ItemStack = ItemStack(Material.PAPER).apply {
        editMeta {
            it.displayName(SneakyItemsAPI.getItemStack(id)!!.itemMeta.displayName())
            it.lore(lore.map(com.sneakyitems.util.ItemParseUtil::getMiniMessage))
            it.persistentDataContainer.set(NamespacedKey("magicspells", "magicitem"), PersistentDataType.STRING, id)
            it.persistentDataContainer.set(NamespacedKey("magicspells", "magicitem_version"), PersistentDataType.LONG, 5L)
        }
    }

    @Test fun `a listed item gets the mark and the line`() {
        val lockpick = register("item-sneakycrime-lockpick", "&7A bent bit of wire.")
        assertTrue(marked(lockpick))
        assertEquals(listOf("A bent bit of wire.", "This item is CONTRABAND."), lore(lockpick))
        assertTrue(SneakyItemsAPI.isContraband(lockpick))
    }

    @Test fun `an item that says so already isn't told twice`() {
        assertEquals(listOf("This item is CONTRABAND.", "Boom"), lore(register("item-dynamite", "&7This item is &4CONTRABAND.", "Boom")))
        assertEquals(listOf("Contraband. Paladins can sniff it out."),
            lore(register("item-sneakyvices-scale", "&cContraband. &7Paladins can sniff it out.")))
    }

    @Test fun `a crate that may hold contraband isn't taken for saying it is`() {
        val crate = register("item-crate", "&7crate that may contain &cContraband.", more = "    permanent-data:\n      contraband: \"true\"\n")
        assertEquals("This item is CONTRABAND.", lore(crate).last())
        assertTrue(SneakyItemsAPI.isContraband(crate))
    }

    @Test fun `other items stay as they are`() {
        val soap = register("item-soap", "&7Clean.")
        assertFalse(marked(soap))
        assertFalse(SneakyItemsAPI.isContraband(soap))
        assertEquals(listOf("Clean."), lore(soap))
        assertNull(SneakyItemsAPI.contrabandIn(soap))
        assertFalse(SneakyItemsAPI.isContraband(null))
        assertFalse(SneakyItemsAPI.isContraband(ItemStack(Material.AIR)))
    }

    @Test fun `an old copy counts at once, and stacks with new ones when it is next seen`() {
        for ((id, line) in listOf("item-sneakycrime-lockpick" to "&7Wire.", "item-dynamite" to "&7This item is &4CONTRABAND.")) {
            val fresh = register(id, line)
            val old = oldCopy(id, line)
            assertFalse(marked(old))
            assertTrue(SneakyItemsAPI.isContraband(old), id)
            val seen = MagicItemUpdater.processItemStack(old, null)
            assertTrue(marked(seen), id)
            assertTrue(seen.isSimilar(fresh), "$id: $seen / $fresh")
        }
    }

    @Test fun `an old copy of a listed item counts even while its plugin is off`() {
        val old = ItemStack(Material.PAPER)
        old.editMeta { it.persistentDataContainer.set(NamespacedKey("magicspells", "magicitem"), PersistentDataType.STRING, "item-dragondust") }
        assertTrue(SneakyItemsAPI.isContraband(old))
    }

    @Test fun `registering again changes nothing`() {
        val first = register("item-blood", "&7Red.")
        SneakyItemsAPI.clearOwner(owner)
        assertEquals(first, register("item-blood", "&7Red."))
    }

    @Test fun `weed is known by what it holds`() {
        val key = NamespacedKey("sneakydrugs", "weed_data")
        val joint = ItemStack(Material.FLINT).apply { editMeta { it.persistentDataContainer.set(key, PersistentDataType.STRING, "purple:20") } }
        val emptyPipe = ItemStack(Material.FLINT).apply {
            editMeta { it.persistentDataContainer.set(NamespacedKey("sneakydrugs", "weed_kind"), PersistentDataType.STRING, "pipe") }
        }
        assertTrue(SneakyItemsAPI.isContraband(joint))
        assertFalse(SneakyItemsAPI.isContraband(emptyPipe))
    }

    @Test fun `marking a stack a plugin built itself`() {
        val stack = ItemStack(Material.FLINT)
        assertTrue(SneakyItemsAPI.markContraband(stack))
        assertTrue(SneakyItemsAPI.isContraband(stack))
        assertEquals(listOf("This item is CONTRABAND."), lore(stack))
        assertFalse(SneakyItemsAPI.markContraband(stack))
        assertEquals(1, lore(stack).size)
    }

    @Test fun `a mark still counts after another plugin registered under its own namespace`() {
        val stack = ItemStack(Material.FLINT)
        SneakyItemsAPI.markContraband(stack)
        val was = com.sneakyitems.util.magicitems.MagicItemBehaviorKeys.getPdcNamespace()
        try {
            com.sneakyitems.util.magicitems.MagicItemBehaviorKeys.setPdcNamespace("elsewhere")
            assertTrue(SneakyItemsAPI.isContraband(stack))
            assertFalse(SneakyItemsAPI.markContraband(stack))
        } finally {
            com.sneakyitems.util.magicitems.MagicItemBehaviorKeys.setPdcNamespace(was)
        }
    }

    @Test fun `contraband is found in a box in a bag, and what isn't there isn't`() {
        val dust = register("item-dragondust", "&7Shiny.")
        val soap = register("item-soap", "&7Clean.")
        val box = ItemStack(Material.SHULKER_BOX)
        val bag = ItemStack(Material.BUNDLE)
        var packed = mapOf(Material.BUNDLE to listOf(soap, box), Material.SHULKER_BOX to listOf(ItemStack(Material.AIR), dust))
        assertEquals(dust, Contraband.firstIn(bag, { packed[it.type].orEmpty() }))
        assertFalse(SneakyItemsAPI.isContraband(bag))
        packed = mapOf(Material.BUNDLE to listOf(soap, box), Material.SHULKER_BOX to listOf(soap))
        assertNull(Contraband.firstIn(bag, { packed[it.type].orEmpty() }))
        // a bag that somehow holds itself ends
        assertNull(Contraband.firstIn(bag, { listOf(bag) }))
    }
}
