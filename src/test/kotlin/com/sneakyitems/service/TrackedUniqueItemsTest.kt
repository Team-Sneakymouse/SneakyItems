package com.sneakyitems.service

import com.sneakyitems.TestServer
import com.sneakyitems.SneakyItems
import com.sneakyitems.api.ItemRuleGroup
import com.sneakyitems.api.ItemRules
import com.sneakyitems.api.SneakyItemsAPI
import com.sneakyutils.SneakyUtils
import com.sneakyutils.tracking.TrackedThing
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.entity.PlayerMock
import org.mockbukkit.mockbukkit.world.WorldMock

/** Unique rule groups in SneakyUtils' `TrackedThings` snapshot (what the Dashboard's map reads). */
class TrackedUniqueItemsTest {

  private lateinit var server: ServerMock
  private lateinit var world: WorldMock
  private lateinit var owner: Plugin
  private lateinit var player: PlayerMock

  @BeforeEach
  fun setup() {
    server = TestServer.mock()
    world = server.addSimpleWorld("world")
    MockBukkit.load(SneakyUtils::class.java)
    MockBukkit.load(SneakyItems::class.java)
    owner = MockBukkit.createMockPlugin("Consumer")
    val named = ItemStack(Material.PAPER).apply {
      editMeta { it.displayName(Component.text("Hair Clip of ", NamedTextColor.GOLD).append(Component.text("Ilse"))) }
    }
    SneakyItemsAPI.registerFromStack(owner, "magicspells", "clip", named)
    for (id in listOf("sword", "plain", "common")) {
      SneakyItemsAPI.registerFromStack(owner, "magicspells", id, ItemStack(Material.PAPER))
    }
    player = server.addPlayer("alice")
  }

  @AfterEach
  fun cleanup() = MockBukkit.unmock()

  private fun group(id: String, items: List<String>, rules: ItemRules.Builder): ItemRuleGroup =
      SneakyItemsAPI.itemRules(owner, id, items, rules.build())

  private fun snapshot(): Map<String, TrackedThing> =
      SneakyUtils.getTrackedThings().snapshot().associateBy { it.key }

  @Test
  fun `each item of a unique group is a thing with its where, holder and place`() {
    val g = group("uniques", listOf("clip", "sword", "plain"), ItemRules.builder().unique(true))
    g.give("clip", player)
    g.respawn("sword", Location(world, 5.0, 70.0, 5.0))

    val things = snapshot()
    val clip = things.getValue("item:clip")
    assertEquals("legendary", clip.category)
    assertEquals("clip", clip.type)
    assertEquals("Hair Clip of Ilse", clip.label)
    assertEquals("held", clip.state)
    assertEquals(player.uniqueId, clip.holder)
    assertEquals(player.location.x, clip.place!!.x, 0.01)
    assertNotNull(clip.since)

    val sword = things.getValue("item:sword")
    assertEquals("ground", sword.state)
    assertNull(sword.holder)
    assertEquals(5.0, sword.place!!.x, 0.01)
    assertEquals("sword", sword.label, "no display name: the id")

    val plain = things.getValue("item:plain")
    assertEquals("gone", plain.state)
    assertNull(plain.place)
    assertNull(plain.since)
  }

  @Test
  fun `the holder's current position is the place while online`() {
    val g = group("uniques", listOf("clip"), ItemRules.builder().unique(true))
    g.give("clip", player)
    player.teleport(Location(world, 100.0, 64.0, -40.0))
    assertEquals(100.0, snapshot().getValue("item:clip").place!!.x, 0.01)
  }

  @Test
  fun `the category is chosen per group, null and groups without unique stay off the map`() {
    group("swords", listOf("sword"), ItemRules.builder().unique(true).track("weapon"))
    group("hidden", listOf("plain"), ItemRules.builder().unique(true).track(null))
    group("commons", listOf("common"), ItemRules.builder().carryLimit(1))
    val things = snapshot()
    assertEquals("weapon", things.getValue("item:sword").category)
    assertEquals(setOf("item:sword"), things.keys)
  }

  @Test
  fun `a closed group leaves the snapshot`() {
    val g = group("uniques", listOf("clip"), ItemRules.builder().unique(true))
    assertTrue("item:clip" in snapshot())
    g.close()
    assertTrue(snapshot().isEmpty())
  }

  @Test
  fun `a change of where or holder tells the readers, since survives a reload`() {
    var told = 0
    SneakyUtils.getTrackedThings().onChanged(owner) { told++ }
    val g = group("uniques", listOf("clip"), ItemRules.builder().unique(true))
    server.scheduler.performOneTick()
    told = 0

    g.give("clip", player)
    server.scheduler.performOneTick()
    assertEquals(1, told)

    val since = g.store.since("clip")
    g.close()
    val again = group("uniques", listOf("clip"), ItemRules.builder().unique(true))
    assertEquals(since, again.store.since("clip"))
  }
}
