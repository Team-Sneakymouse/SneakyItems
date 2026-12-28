package com.sneakyitems.api

import com.sneakyitems.SneakyItems
import com.sneakyitems.platform.SneakyItemsPlatform
import com.sneakyitems.util.magicitems.MagicItemBehaviorKeys
import com.sneakyitems.util.magicitems.MagicItemUpdater
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import java.util.function.UnaryOperator

class RetiredItemsTest {
    private lateinit var server: ServerMock
    private lateinit var plugin: SneakyItems
    private val old = NamespacedKey("lom", "old_hat")
    private val new = NamespacedKey("lom", "new_hat")
    private val own = NamespacedKey("test", "own")

    @BeforeEach
    fun setup() {
        server = MockBukkit.mock()
        plugin = MockBukkit.load(SneakyItems::class.java)
    }

    @AfterEach
    fun cleanup() {
        SneakyItemsAPI.clearOwner(plugin)
        SneakyItemsPlatform.setEnableUpdateItemData(false)
        MockBukkit.unmock()
    }

    private fun hat(model: NamespacedKey, name: String, tag: String? = null) = ItemStack(Material.PAPER).apply {
        editMeta {
            it.itemModel = model
            it.itemName(Component.text(name))
            if (tag != null) it.persistentDataContainer.set(MagicItemBehaviorKeys.magicItem(), PersistentDataType.STRING, tag)
        }
    }

    private fun swapModel() = SneakyItemsAPI.registerRetiredModels(plugin, mapOf(old to UnaryOperator { s -> s.apply { editMeta { it.itemModel = new } } }))

    @Test
    fun `a retired item becomes the other one, with updates off too`() {
        SneakyItemsAPI.registerTemplate(plugin, "magicspells", "hat-new", hat(new, "New"))
        SneakyItemsAPI.registerRetiredItems(plugin, mapOf("hat-old" to "hat-new", "hat-lost" to "hat-nowhere"))
        val stack = hat(old, "Old", "hat-old").apply {
            amount = 3
            editPersistentDataContainer { it.set(own, PersistentDataType.STRING, "kept") }
        }
        val now = MagicItemUpdater.processItemStack(stack, null)
        assertEquals("hat-new", SneakyItemsAPI.keyOf(now))
        assertEquals(new, now.itemMeta.itemModel)
        assertEquals(Component.text("New"), now.itemMeta.itemName())
        assertEquals(3, now.amount)
        assertEquals("kept", now.persistentDataContainer.get(own, PersistentDataType.STRING))

        val lost = hat(old, "Lost", "hat-lost")
        assertSame(lost, MagicItemUpdater.processItemStack(lost, null), "its successor isn't registered")
        assertSame(stack, MagicItemUpdater.processItemStack(stack, null, false))
    }

    @Test
    fun `a name that is registered isn't retired`() {
        SneakyItemsAPI.registerTemplate(plugin, "magicspells", "hat-new", hat(new, "New"))
        SneakyItemsAPI.registerTemplate(plugin, "magicspells", "hat-old", hat(old, "Old"))
        SneakyItemsAPI.registerRetiredItems(plugin, mapOf("hat-old" to "hat-new"))
        assertEquals("hat-old", SneakyItemsAPI.keyOf(MagicItemUpdater.processItemStack(SneakyItemsAPI.getItemStack("hat-old")!!.clone(), null)))
    }

    @Test
    fun `a retired model is replaced on any item, and only the model`() {
        swapModel()
        val made = hat(old, "Player's own thing")
        val now = MagicItemUpdater.processItemStack(made, null)
        assertEquals(new, now.itemMeta.itemModel)
        assertEquals(Component.text("Player's own thing"), now.itemMeta.itemName())
        assertEquals(old, made.itemMeta.itemModel, "the function gets a copy")
        val other = hat(NamespacedKey("lom", "other"), "Other")
        assertSame(other, MagicItemUpdater.processItemStack(other, null))
    }

    @Test
    fun `a definition that still has the retired model doesn't bring it back`() {
        SneakyItemsPlatform.setEnableUpdateItemData(true)
        SneakyItemsAPI.registerTemplate(plugin, "magicspells", "summoned", hat(old, "Summoned"))
        swapModel()
        var stack = SneakyItemsAPI.getItemStack("summoned")!!.clone()
        repeat(2) { stack = MagicItemUpdater.processItemStack(stack, null) }
        assertEquals(new, stack.itemMeta.itemModel)
    }

    @Test
    fun `it ends with its owner`() {
        swapModel()
        assertEquals(new, MagicItemUpdater.processItemStack(hat(old, "a"), null).itemMeta.itemModel)

        SneakyItemsAPI.clearOwner(plugin)
        val stack = hat(old, "c")
        assertSame(stack, MagicItemUpdater.processItemStack(stack, null))
        assertNull(SneakyItemsAPI.keyOf(stack))
    }

    @Test
    fun `an item handed out by name has the new model though its definition has the old one`() {
        SneakyItemsAPI.registerTemplate(plugin, "magicspells", "summoned", hat(old, "Summoned"))
        swapModel()
        assertEquals(new, SneakyItemsAPI.getItemStack("summoned")!!.itemMeta.itemModel)
        assertEquals("summoned", SneakyItemsAPI.keyOf(SneakyItemsAPI.getItemStack("summoned")))
    }

    @Test
    fun `a check for changed definitions only doesn't leave a retired model either`() {
        SneakyItemsPlatform.setEnableUpdateItemData(true)
        SneakyItemsAPI.registerTemplate(plugin, "magicspells", "summoned", hat(old, "Summoned"))
        swapModel()
        assertEquals(new, MagicItemUpdater.processItemStack(hat(old, "Older", "summoned"), null, false).itemMeta.itemModel)
    }

    @Test
    fun `a framed item is only touched when it is retired`() {
        SneakyItemsPlatform.setEnableUpdateItemData(true)
        SneakyItemsAPI.registerTemplate(plugin, "magicspells", "hat-new", hat(new, "New"))
        swapModel()
        val world = server.addSimpleWorld("frames")
        fun framed(stack: ItemStack) = world.spawn(world.spawnLocation, org.bukkit.entity.ItemFrame::class.java).apply { setItem(stack, false) }
        val retired = framed(hat(old, "Framed"))
        val outdated = framed(hat(NamespacedKey("lom", "older"), "Outdated", "hat-new"))
        plugin.recheck.queueAllLoaded(com.sneakyitems.service.RecheckFilter.All)
        server.scheduler.performTicks(com.sneakyitems.api.MagicItemRegistry.changes.settleTicks + 10L)
        assertEquals(new, retired.item.itemMeta.itemModel)
        assertEquals(Component.text("Outdated"), outdated.item.itemMeta.itemName())
    }
}
