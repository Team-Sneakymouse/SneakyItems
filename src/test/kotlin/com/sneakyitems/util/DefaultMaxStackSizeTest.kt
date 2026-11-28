package com.sneakyitems.util

import com.sneakyitems.SneakyItems
import com.sneakyitems.api.SneakyItemsAPI
import com.sneakyitems.util.itemreader.MaxStackSizeHandler
import com.sneakyitems.util.magicitems.MagicItemData.MagicItemAttribute.MAX_STACK_SIZE
import com.sneakyitems.util.magicitems.MagicItemUpdater
import org.bukkit.Material
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit

class DefaultMaxStackSizeTest {
    @BeforeEach fun setup() { MockBukkit.mock() }
    @AfterEach fun cleanup() { MockBukkit.unmock() }

    private fun registerYaml(yaml: String) {
        val plugin = MockBukkit.load(SneakyItems::class.java)
        SneakyItemsAPI.registerFromRoot(plugin, "magicspells", YamlConfiguration().apply { loadFromString(yaml) })
    }

    private fun maxStack(name: String): Int? {
        val meta = SneakyItemsAPI.getByInternalName(name)!!.itemStack.itemMeta
        return if (meta.hasMaxStackSize()) meta.maxStackSize else null
    }

    @Test fun `decision rules`() {
        assertTrue(MaxStackSizeHandler.needsDefault(64, null, false, false))
        assertFalse(MaxStackSizeHandler.needsDefault(64, 64, false, false), "explicit in config is kept")
        assertTrue(MaxStackSizeHandler.needsDefault(64, 64, true, false), "from a stack, the material default is unset")
        assertFalse(MaxStackSizeHandler.needsDefault(64, 16, true, false))
        assertTrue(MaxStackSizeHandler.needsDefault(16, null, false, false))
        assertFalse(MaxStackSizeHandler.needsDefault(1, null, false, false), "unstacking materials stay unstacking")
        assertFalse(MaxStackSizeHandler.needsDefault(64, null, false, true), "damageable items cannot stack")
    }

    @Test fun `config sections without max-stack-size get 99, explicit ones and tools keep theirs`() {
        registerYaml(
            """
            item-plain:
              type: paper
            item-explicit:
              type: paper
              max-stack-size: 64
            item-sword:
              type: diamond_sword
            """.trimIndent(),
        )
        assertEquals(99, maxStack("item-plain"))
        assertEquals(99, SneakyItemsAPI.getByInternalName("item-plain")!!.magicItemData.getAttribute(MAX_STACK_SIZE))
        assertEquals(64, maxStack("item-explicit"))
        assertEquals(null, maxStack("item-sword"))
    }

    @Test fun `copies held before the default are rebuilt with 99`() {
        registerYaml("item-plain:\n  type: paper\n")
        val def = SneakyItemsAPI.getByInternalName("item-plain")!!
        // a copy made before the default: no max stack size, stamped with the section's old version
        val held = def.itemStack.clone()
        val meta = held.itemMeta
        meta.setMaxStackSize(null)
        held.itemMeta = meta

        val updated = MagicItemUpdater.updateItem(held, def)
        assertEquals(99, updated.itemMeta.maxStackSize)
    }

    @Test fun `registerFromStack treats the material default as unset`() {
        val plugin = MockBukkit.load(SneakyItems::class.java)
        SneakyItemsAPI.registerFromStack(plugin, "magicspells", "item-plain-stack", ItemStack(Material.ENDER_EYE))

        val explicitDefault = ItemStack(Material.ENDER_EYE).apply { itemMeta = itemMeta.apply { setMaxStackSize(64) } }
        SneakyItemsAPI.registerFromStack(plugin, "magicspells", "item-default-stack", explicitDefault)

        val small = ItemStack(Material.ENDER_EYE).apply { itemMeta = itemMeta.apply { setMaxStackSize(16) } }
        SneakyItemsAPI.registerFromStack(plugin, "magicspells", "item-small-stack", small)

        SneakyItemsAPI.registerFromStack(plugin, "magicspells", "item-sword-stack", ItemStack(Material.DIAMOND_SWORD))

        assertEquals(99, maxStack("item-plain-stack"))
        assertEquals(99, maxStack("item-default-stack"))
        assertEquals(16, maxStack("item-small-stack"))
        assertEquals(null, maxStack("item-sword-stack"))
    }

    @Test fun `registerFromStack leaves the template's cached data alone`() {
        val plugin = MockBukkit.load(SneakyItems::class.java)
        val template = ItemStack(Material.ENDER_EYE)
        SneakyItemsAPI.registerFromStack(plugin, "magicspells", "item-plain-stack", template)
        val templateData = SneakyItemsAPI.getDataFromStack(template)!!
        assertFalse(templateData.hasAttribute(MAX_STACK_SIZE))
        assertNotEquals(templateData, SneakyItemsAPI.getByInternalName("item-plain-stack")!!.magicItemData)
    }
}
