package com.sneakyitems.service

import com.sneakyitems.TestServer
import com.sneakyitems.SneakyItems
import com.sneakyitems.api.SneakyItemsAPI
import com.sneakyitems.events.CarriedItemChangeEvent
import com.sneakyitems.util.magicitems.MagicItemBehaviorKeys
import com.sneakyutils.SneakyUtils
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.entity.PlayerMock
import java.util.UUID
import java.util.function.Function

/** `SneakyItemsAPI.registerCarriedSource` / `invalidateCarried`: items held outside the inventory count as carried. */
class CarriedSourceTest {

    private lateinit var server: ServerMock
    private lateinit var plugin: SneakyItems
    private lateinit var owner: Plugin
    private lateinit var player: PlayerMock

    /** What the fake equipment page holds, per player. */
    private val equipped = HashMap<UUID, MutableMap<String, Int>>()
    private val changes = mutableListOf<CarriedItemChangeEvent>()
    private val recorder = object : Listener {
        @EventHandler
        fun on(event: CarriedItemChangeEvent) {
            changes.add(event)
        }
    }

    @BeforeEach
    fun setup() {
        server = TestServer.mock()
        server.addSimpleWorld("world")
        MockBukkit.load(SneakyUtils::class.java)
        plugin = MockBukkit.load(SneakyItems::class.java)
        owner = MockBukkit.createMockPlugin("Wardrobe")
        player = server.addPlayer("alice")
    }

    @AfterEach
    fun cleanup() {
        HandlerList.unregisterAll(recorder)
        MockBukkit.unmock()
    }

    private fun magic(id: String, amount: Int = 1): ItemStack {
        val stack = ItemStack(Material.STICK, amount)
        stack.editPersistentDataContainer { it.set(MagicItemBehaviorKeys.magicItem(), PersistentDataType.STRING, id) }
        return stack
    }

    private val source = Function<Player, Map<String, Int>> { p -> equipped[p.uniqueId] ?: emptyMap() }

    private fun equip(id: String, amount: Int = 1) {
        equipped.getOrPut(player.uniqueId) { HashMap() }[id] = amount
        SneakyItemsAPI.invalidateCarried(player.uniqueId)
    }

    private fun unequip(id: String) {
        equipped[player.uniqueId]?.remove(id)
        SneakyItemsAPI.invalidateCarried(player.uniqueId)
    }

    @Test
    fun `source items count as carried and add to the inventory's`() {
        SneakyItemsAPI.registerCarriedSource(owner, source)
        assertFalse(SneakyItemsAPI.carries(player, "fob"))

        equip("fob")
        assertTrue(SneakyItemsAPI.carries(player, "fob"))
        assertEquals(setOf("fob"), SneakyItemsAPI.carriedIds(player))

        player.inventory.setItem(3, magic("fob", 2))
        SneakyItemsAPI.refreshCarried(player)
        assertEquals(3, SneakyItemsAPI.carriedCount(player, "fob"))

        unequip("fob")
        assertEquals(2, SneakyItemsAPI.carriedCount(player, "fob"))
    }

    @Test
    fun `registering marks players already tracked stale`() {
        equipped[player.uniqueId] = mutableMapOf("fob" to 1)
        assertFalse(SneakyItemsAPI.carries(player, "fob")) // tracked, no source yet
        SneakyItemsAPI.registerCarriedSource(owner, source)
        assertTrue(SneakyItemsAPI.carries(player, "fob"))
    }

    @Test
    fun `equip and unequip fire change events on the next tick`() {
        server.pluginManager.registerEvents(recorder, plugin)
        SneakyItemsAPI.registerCarriedSource(owner, source)
        SneakyItemsAPI.carriedIds(player) // start tracking
        server.scheduler.performOneTick()
        changes.clear()

        equip("lipstick")
        server.scheduler.performOneTick()
        assertEquals(listOf(Triple("lipstick", 0, 1)), changes.map { Triple(it.itemId, it.oldCount, it.newCount) })
        changes.clear()

        unequip("lipstick")
        server.scheduler.performOneTick()
        assertEquals(listOf(Triple("lipstick", 1, 0)), changes.map { Triple(it.itemId, it.oldCount, it.newCount) })
    }

    @Test
    fun `whileCarrying watches see equipped items`() {
        SneakyItemsAPI.registerCarriedSource(owner, source)
        var calls = 0
        val consumer = MockBukkit.createMockPlugin("Consumer")
        val watch = SneakyItemsAPI.whileCarrying(consumer, "tamagotchi", 1, { calls++ })
        server.scheduler.performTicks(3)
        assertEquals(0, watch.size)

        equip("tamagotchi")
        server.scheduler.performOneTick()
        assertTrue(watch.contains(player))
        val before = calls
        server.scheduler.performTicks(3)
        assertTrue(calls > before)

        unequip("tamagotchi")
        server.scheduler.performOneTick()
        assertFalse(watch.contains(player))
    }

    @Test
    fun `sources are dropped when their plugin disables`() {
        SneakyItemsAPI.registerCarriedSource(owner, source)
        equip("fob")
        assertTrue(SneakyItemsAPI.carries(player, "fob"))
        assertEquals(1, plugin.carried.sourceCount)

        server.pluginManager.disablePlugin(owner)
        assertEquals(0, plugin.carried.sourceCount)
        assertFalse(SneakyItemsAPI.carries(player, "fob"))
    }

    @Test
    fun `a throwing source counts as empty, zero and negative amounts are ignored`() {
        SneakyItemsAPI.registerCarriedSource(owner, Function { throw IllegalStateException("boom") })
        SneakyItemsAPI.registerCarriedSource(owner, Function { mapOf("ring" to 0, "dagger" to -2, "joker" to 1) })
        assertEquals(setOf("joker"), SneakyItemsAPI.carriedIds(player))
        assertEquals(0, SneakyItemsAPI.carriedCount(player, "ring"))
    }
}
