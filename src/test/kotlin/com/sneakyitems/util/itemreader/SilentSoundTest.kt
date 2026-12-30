package com.sneakyitems.util.itemreader

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SilentSoundTest {
    private val byId = """{sound_id:"minecraft:intentionally_empty"}"""
    private fun fixed(s: String) = DataComponentsHandler.silentSoundById(s)

    @Test
    fun `the silent sound is named by its id and the rest stays`() {
        assertEquals("""[consumable={animation:"bow",sound:$byId,a:1}]""", fixed("""[consumable={animation:"bow",sound:"minecraft:intentionally_empty",a:1}]"""))
        assertEquals("""[consumable={sound: $byId}]""", fixed("""[consumable={"sound": "intentionally_empty"}]"""))
        assertEquals("""[equippable={slot:"head",equip_sound:$byId}]""", fixed("""[equippable={slot:"head",'equip_sound':'minecraft:intentionally_empty'}]"""))
        assertEquals("""[consumable={sound:$byId},break_sound=$byId]""", fixed("""[consumable={sound:intentionally_empty},break_sound="minecraft:intentionally_empty"]"""))
        assertEquals("""[kinetic_weapon={hit_sound:$byId}]""", fixed("""[kinetic_weapon={hit_sound:"minecraft:intentionally_empty"}]"""))
    }

    @Test
    fun `another sound and another field stay`() {
        for (s in listOf("""[consumable={sound:"minecraft:entity.generic.drink"}]""", """[custom_data={my_sound:"minecraft:intentionally_empty"}]""", """[consumable={sound:intentionally_empty_x}]""")) assertEquals(s, fixed(s))
    }
}
