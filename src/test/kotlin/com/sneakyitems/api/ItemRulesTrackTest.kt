package com.sneakyitems.api

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class ItemRulesTrackTest {

  @Test
  fun `unique groups are tracked as legendary unless they choose`() {
    assertEquals("legendary", ItemRules.builder().unique(true).build().track)
    assertEquals("weapon", ItemRules.builder().unique(true).track("weapon").build().track)
    assertNull(ItemRules.builder().unique(true).track(null).build().track)
  }

  @Test
  fun `groups without unique are never tracked`() {
    assertNull(ItemRules.builder().build().track)
    assertNull(ItemRules.builder().track("weapon").build().track)
  }

  @Test
  fun `toBuilder keeps the choice, including opting out`() {
    assertNull(ItemRules.builder().unique(true).track(null).build().toBuilder().build().track)
    assertEquals("weapon", ItemRules.builder().unique(true).track("weapon").build().toBuilder().build().track)
  }

  @Test
  fun `a category must be a lower-case word`() {
    assertThrows(IllegalArgumentException::class.java) { ItemRules.builder().track("Legendary") }
  }
}
