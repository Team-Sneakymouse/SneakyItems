package com.sneakyitems.util.magicitems

import com.sneakyitems.util.magicitems.ColourLayers.Layer
import com.sneakyitems.util.magicitems.ColourLayers.Tint
import org.bukkit.Color
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ColourLayersParseTest {

    private val warnings = mutableListOf<String>()

    private fun parse(raw: Any?) = ColourLayers.parse(raw, "pen", warnings::add)

    @Test fun `parses several layers in order`() {
        val layers = parse(listOf(
            mapOf("name" to "Barrel", "tint" to "dye"),
            mapOf("name" to "Clip", "tint" to "custom-model-data", "index" to 1),
            mapOf("name" to "Tip", "tint" to "custom_model_data", "index" to "0"),
        ))
        assertEquals(listOf(
            Layer("Barrel", Tint.DYE, -1),
            Layer("Clip", Tint.CUSTOM_MODEL_DATA, 1),
            Layer("Tip", Tint.CUSTOM_MODEL_DATA, 0),
        ), layers)
        assertTrue(warnings.isEmpty())
    }

    @Test fun `invalid entries are reported and skipped, the rest kept`() {
        val layers = parse(listOf(
            "Barrel",                                                          // not a map
            mapOf("tint" to "dye"),                                            // no name
            mapOf("name" to "Glow", "tint" to "glow"),                         // unknown tint
            mapOf("name" to "Cap", "tint" to "custom-model-data"),             // no index
            mapOf("name" to "Big", "tint" to "custom-model-data", "index" to 64),
            mapOf("name" to "Half", "tint" to "custom-model-data", "index" to 1.5),
            mapOf("name" to "Barrel", "tint" to "dye"),
            mapOf("name" to "Barrel", "tint" to "custom-model-data", "index" to 0), // repeated name
            mapOf("name" to "Body", "tint" to "dye"),                          // second dye layer
            mapOf("name" to "Clip", "tint" to "custom-model-data", "index" to 2),
            mapOf("name" to "Grip", "tint" to "custom-model-data", "index" to 2),  // index taken
        ))
        assertEquals(listOf(Layer("Barrel", Tint.DYE, -1), Layer("Clip", Tint.CUSTOM_MODEL_DATA, 2)), layers)
        assertEquals(9, warnings.size)
        assertTrue(warnings.all { it.startsWith("Magic item 'pen': ") })
    }

    @Test fun `a value that is not a list gives no layers and a warning`() {
        assertTrue(parse("dye").isEmpty())
        assertEquals(1, warnings.size)
    }

    @Test fun `chosen colours round trip by name and drop malformed entries`() {
        val chosen = linkedMapOf("Barrel" to 0x2B4FD6, "Clip: top" to 0x000000)
        assertEquals(chosen, ColourLayers.decodeChosen(ColourLayers.encodeChosen(chosen)))
        assertEquals(mapOf("Ok" to 0xABCDEF), ColourLayers.decodeChosen(listOf("zzzzzz:Bad", "abc:Short", "abcdef:Ok")))
        assertEquals(listOf("000001:A", "000002:B"), ColourLayers.encodeChosen(linkedMapOf("B" to 2, "A" to 1)))
    }

    @Test fun `custom model data compares equal apart from the colours layers own`() {
        val layers = listOf(Layer("Clip", Tint.CUSTOM_MODEL_DATA, 1))
        fun values(vararg rgb: Int, floats: List<Float> = listOf(1f)) =
            CustomModelDataValues(floats, listOf("a"), listOf(), rgb.map { Color.fromRGB(it) })

        assertTrue(ColourLayers.sameExceptLayers(values(0x111111, 0x222222), values(0x111111, 0xFF0000), layers))
        assertTrue(ColourLayers.sameExceptLayers(values(0x111111), values(0x111111, 0xFF0000), layers))
        assertFalse(ColourLayers.sameExceptLayers(values(0x111111, 0x222222), values(0x333333, 0x222222), layers))
        assertFalse(ColourLayers.sameExceptLayers(values(0x111111, 0x222222, 0x444444), values(0x111111, 0x222222), layers))
        assertFalse(ColourLayers.sameExceptLayers(values(0x111111), values(0x111111, floats = listOf(2f)), layers))
        assertFalse(ColourLayers.sameExceptLayers(values(0x111111, 0x222222), values(0x111111, 0xFF0000), listOf()))
    }
}
