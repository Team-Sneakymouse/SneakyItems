package com.sneakyitems.api

import com.sneakyitems.SneakyItems
import com.sneakyitems.platform.SneakyItemsPlatform
import com.sneakyitems.util.magicitems.MagicItemUpdater
import com.sneakyitems.util.magicitems.MagicItems
import io.papermc.paper.datacomponent.DataComponentTypes
import org.bukkit.Color
import net.kyori.adventure.text.TextComponent
import org.bukkit.Material
import org.bukkit.inventory.ItemFlag
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit

/**
 * MockBukkit keeps `dyed_color` set with setData through meta edits but not through clone(), and doesn't tie it to
 * LeatherArmorMeta; the custom-model-data tests cover the definition defaults, the dye tests what SneakyItems writes.
 */
class ColourLayersApiTest {
    private var updateWas = false
    private lateinit var plugin: Plugin

    @BeforeEach fun setup() {
        MockBukkit.mock()
        updateWas = SneakyItemsPlatform.enableUpdateItemData()
        plugin = MockBukkit.load(SneakyItems::class.java)
        SneakyItemsPlatform.setEnableUpdateItemData(true)
    }

    @AfterEach fun cleanup() {
        SneakyItemsPlatform.setEnableUpdateItemData(updateWas)
        MockBukkit.unmock()
    }

    private fun define(name: String, body: String) {
        SneakyItemsAPI.clearOwner(plugin)
        val yaml = YamlConfiguration().apply { loadFromString("magic-items:\n  $name:\n" + body.trimIndent().prependIndent("    ")) }
        assertEquals(1, SneakyItemsAPI.registerFromRoot(plugin, "magicspells", yaml))
    }

    private fun colours(stack: ItemStack) = stack.itemMeta.customModelDataComponent.colors.map { it.asRGB() }
    private fun dye(stack: ItemStack) = stack.getData(DataComponentTypes.DYED_COLOR)?.color()?.asRGB()
    private fun rebuild(stack: ItemStack) = MagicItemUpdater.processItemStack(stack, null)

    @Test fun `layers report the definition's colours, white where it has none`() {
        define("pen-c1", """
            type: paper
            item-model: lom:pen
            custom-model-data:
              colors: ["#112233"]
            colour-layers:
              - {name: Barrel, tint: custom-model-data, index: 0}
              - {name: Tip, tint: custom-model-data, index: 2}
              - {name: Clip, tint: dye}
        """)
        val pen = SneakyItemsAPI.getItemStack("pen-c1")!!
        assertTrue(SneakyItemsAPI.isColourable(pen))
        assertEquals(listOf(ColourLayer("Barrel", 0, 0x112233), ColourLayer("Tip", 1, 0xFFFFFF), ColourLayer("Clip", 2, 0xFFFFFF)),
            SneakyItemsAPI.colourLayers(pen))
        // every layer has a colour on the stack, so the pack's tint default never decides
        assertEquals(listOf(0x112233, 0xFFFFFF, 0xFFFFFF), colours(pen))
    }

    @Test fun `setColour writes each kind of target in place`() {
        define("pen-c2", """
            type: paper
            custom-model-data:
              colors: ["#112233"]
            colour-layers:
              - {name: Barrel, tint: dye}
              - {name: Tip, tint: custom-model-data, index: 1}
        """)
        val pen = SneakyItemsAPI.getItemStack("pen-c2")!!
        assertTrue(SneakyItemsAPI.setColour(pen, 0, 0x2B4FD6))
        assertTrue(SneakyItemsAPI.setColour(pen, 1, 0x7FABCDEF)) // high bits ignored
        assertEquals(0x2B4FD6, dye(pen))
        assertEquals(listOf(0x112233, 0xABCDEF), colours(pen))
        assertEquals(listOf(ColourLayer("Barrel", 0, 0x2B4FD6), ColourLayer("Tip", 1, 0xABCDEF)), SneakyItemsAPI.colourLayers(pen))

        assertFalse(SneakyItemsAPI.setColour(pen, 2, 0xFFFFFF))
        assertFalse(SneakyItemsAPI.setColour(pen, -1, 0xFFFFFF))
    }

    @Test fun `stacks without layers are not colourable`() {
        define("stick-c3", "type: stick")
        val stick = SneakyItemsAPI.getItemStack("stick-c3")!!
        val plain = ItemStack(Material.PAPER)
        for (stack in listOf(stick, plain)) {
            assertFalse(SneakyItemsAPI.isColourable(stack))
            assertTrue(SneakyItemsAPI.colourLayers(stack).isEmpty())
            assertFalse(SneakyItemsAPI.setColour(stack, 0, 0xFF0000))
        }
        assertTrue(SneakyItemsAPI.colourLayers(null).isEmpty())
    }

    @Test fun `invalid layer entries are skipped and the item still registers`() {
        define("pen-c4", """
            type: paper
            colour-layers:
              - {name: Barrel, tint: dye}
              - {name: Broken, tint: sparkle}
              - {tint: dye}
              - {name: Tip, tint: custom-model-data, index: 0}
        """)
        assertEquals(listOf("Barrel", "Tip"), SneakyItemsAPI.colourLayers(SneakyItemsAPI.getItemStack("pen-c4")).map { it.name })
    }

    @Test fun `the data string form reads colour-layers too`() {
        val data = MagicItems.getMagicItemDataFromString(
            """paper{"colour-layers":[{"name":"Barrel","tint":"dye"},{"name":"Tip","tint":"custom-model-data","index":0}]}""")!!
        assertEquals(listOf("Barrel", "Tip"), data.colourLayers.map { it.name })
        val item = MagicItems.getMagicItemFromData(data)!!
        assertEquals(listOf(0xFFFFFF), colours(item.itemStack))
    }

    @Test fun `a recoloured copy matches its definition in every form of matches`() {
        define("pen-m1", """
            type: paper
            custom-model-data:
              floats: [3]
              colors: ["#112233", "#445566", "#778899"]
            colour-layers:
              - {name: Barrel, tint: dye}
              - {name: Clip, tint: custom-model-data, index: 1}
        """)
        val definition = SneakyItemsAPI.getByInternalName("pen-m1")!!.magicItemData
        val pen = SneakyItemsAPI.getItemStack("pen-m1")!!
        assertTrue(SneakyItemsAPI.setColour(pen, 0, 0xFF0000))
        assertTrue(SneakyItemsAPI.setColour(pen, 1, 0x00FF00))

        fun assertMatchesEveryWay(stack: ItemStack, expected: Boolean) {
            assertEquals(expected, MagicItems.matches(definition, stack, false), "attributes")
            assertEquals(expected, MagicItems.matches(definition, MagicItems.prepare(stack), false), "prepared")
            assertEquals(expected, definition.matches(MagicItems.getMagicItemDataFromItemStack(stack)), "data")
            // by name, as MagicSpells' item checks call it: true whatever the colours
            assertTrue(MagicItems.matches(definition, stack))
            assertTrue(SneakyItemsAPI.matches(definition, stack))
            assertTrue(MagicItems.matches(definition, MagicItems.prepare(stack), true))
        }
        assertMatchesEveryWay(pen, true)
        // a spec built on the definition ("pen-m1{...}") inherits its layers
        assertTrue(MagicItems.matches(MagicItems.getMagicItemDataFromString("""pen-m1{"amount":1}"""), pen, false))

        // colours outside the layers, and the rest of the component, still count
        val otherColour = pen.clone().apply {
            editMeta { m -> m.setCustomModelDataComponent(m.customModelDataComponent.apply {
                colors = listOf(Color.fromRGB(0x112234), Color.fromRGB(0x00FF00), Color.fromRGB(0x778899)) }) }
        }
        assertMatchesEveryWay(otherColour, false)
        val otherFloat = pen.clone().apply {
            editMeta { m -> m.setCustomModelDataComponent(m.customModelDataComponent.apply { floats = listOf(4f) }) }
        }
        assertMatchesEveryWay(otherFloat, false)
    }

    @Test fun `copies coloured alike stack whatever order the colours were set in`() {
        define("pen-s1", """
            type: paper
            max-stack-size: 16
            colour-layers:
              - {name: Barrel, tint: custom-model-data, index: 0}
              - {name: Clip, tint: custom-model-data, index: 1}
        """)
        val first = SneakyItemsAPI.getItemStack("pen-s1")!!
        val second = SneakyItemsAPI.getItemStack("pen-s1")!!
        SneakyItemsAPI.setColour(first, 0, 0xFF0000); SneakyItemsAPI.setColour(first, 1, 0x00FF00)
        SneakyItemsAPI.setColour(second, 1, 0x00FF00); SneakyItemsAPI.setColour(second, 0, 0xFF0000)
        assertTrue(first.isSimilar(second))
        SneakyItemsAPI.setColour(second, 0, 0x0000FF)
        assertFalse(first.isSimilar(second))
    }

    @Test fun `a recoloured copy is only re-stamped when nothing but the definition's version changed`() {
        val body = """
            type: paper
            custom-model-data:
              floats: [3]
              colors: ["#112233", "#445566"]
            colour-layers:
              - {name: Barrel, tint: custom-model-data, index: 0}
              - {name: Clip, tint: custom-model-data, index: 1}
        """
        define("pen-r1", body)
        val pen = SneakyItemsAPI.getItemStack("pen-r1")!!
        SneakyItemsAPI.setColour(pen, 1, 0x00FF00)
        // unmodelled and not on the definition: a rebuild would drop it, a re-stamp keeps it
        pen.editMeta { it.addItemFlags(ItemFlag.HIDE_ENCHANTS) }
        assertSame(pen, rebuild(pen))

        define("pen-r1", body.replace("type: paper", "type: paper\n            soulbound: false"))
        val restamped = rebuild(pen)
        assertTrue(restamped.itemMeta.hasItemFlag(ItemFlag.HIDE_ENCHANTS))
        assertEquals(listOf(0x112233, 0x00FF00), colours(restamped))
        assertSame(restamped, rebuild(restamped))
    }

    @Test fun `a rebuild keeps the colours of both target kinds`() {
        val body = """
            type: paper
            lore: ["Clicks."]
            custom-model-data:
              colors: ["#112233", "#445566"]
            colour-layers:
              - {name: Barrel, tint: dye}
              - {name: Clip, tint: custom-model-data, index: 1}
        """
        define("pen-r2", body)
        val pen = SneakyItemsAPI.getItemStack("pen-r2")!!
        SneakyItemsAPI.setColour(pen, 0, 0xFF0000)
        SneakyItemsAPI.setColour(pen, 1, 0x00FF00)

        define("pen-r2", body.replace("Clicks.", "Click, click."))
        val rebuilt = rebuild(pen)
        assertNotSame(pen, rebuilt)
        assertEquals("Click, click.", (rebuilt.itemMeta.lore()!!.single() as TextComponent).content())
        assertEquals(0xFF0000, dye(rebuilt))
        assertEquals(listOf(0x112233, 0x00FF00), colours(rebuilt))
        assertSame(rebuilt, rebuild(rebuilt))
    }

    @Test fun `layers the definition adds or removes keep the colours of those that remain`() {
        define("pen-c7", """
            type: paper
            colour-layers:
              - {name: Barrel, tint: custom-model-data, index: 0}
              - {name: Clip, tint: custom-model-data, index: 1}
        """)
        val pen = SneakyItemsAPI.getItemStack("pen-c7")!!
        SneakyItemsAPI.setColour(pen, 0, 0xAA0000)
        SneakyItemsAPI.setColour(pen, 1, 0x00BB00)

        // Barrel goes, Clip moves to index 0, Cap (dye) is new
        define("pen-c7", """
            type: paper
            colour-layers:
              - {name: Clip, tint: custom-model-data, index: 0}
              - {name: Cap, tint: dye}
        """)
        val second = rebuild(pen)
        assertEquals(listOf(ColourLayer("Clip", 0, 0x00BB00), ColourLayer("Cap", 1, 0xFFFFFF)), SneakyItemsAPI.colourLayers(second))
        assertEquals(listOf(0x00BB00), colours(second))

        // Barrel comes back: the colour chosen for it is still on the stack's record
        define("pen-c7", """
            type: paper
            colour-layers:
              - {name: Barrel, tint: custom-model-data, index: 1}
              - {name: Clip, tint: custom-model-data, index: 0}
        """)
        val third = rebuild(second)
        assertEquals(listOf(ColourLayer("Barrel", 0, 0xAA0000), ColourLayer("Clip", 1, 0x00BB00)), SneakyItemsAPI.colourLayers(third))
        assertEquals(listOf(0x00BB00, 0xAA0000), colours(third))
    }

    @Test fun `a definition's own colour on a layer target is its default`() {
        define("pen-c8", """
            type: paper
            custom-model-data:
              colors: ["#2B4FD6"]
            colour-layers:
              - {name: Barrel, tint: custom-model-data, index: 0}
        """)
        val pen = SneakyItemsAPI.getItemStack("pen-c8")!!
        assertEquals(0x2B4FD6, SneakyItemsAPI.colourLayers(pen).single().rgb)
        // an uncoloured copy follows a new default
        define("pen-c8", """
            type: paper
            custom-model-data:
              colors: ["#D62B4F"]
            colour-layers:
              - {name: Barrel, tint: custom-model-data, index: 0}
        """)
        assertEquals(Color.fromRGB(0xD62B4F), rebuild(pen).itemMeta.customModelDataComponent.colors.single())
    }
}
