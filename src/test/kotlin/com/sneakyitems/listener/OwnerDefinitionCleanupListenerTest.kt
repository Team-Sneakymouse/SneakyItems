package com.sneakyitems.listener

import com.sneakyitems.TestServer
import com.sneakyitems.api.SneakyItemsAPI
import com.sneakyitems.util.magicitems.MagicItems
import org.bukkit.Material
import org.bukkit.event.server.PluginDisableEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit

class OwnerDefinitionCleanupListenerTest {
    private lateinit var owner: Plugin

    @AfterEach
    fun cleanup() {
        SneakyItemsAPI.clearOwner(owner)
        MockBukkit.unmock()
    }

    /** A plugin with an item is told to disable, on a server that is [stopping] or not. */
    private fun disableOwner(stopping: Boolean) {
        TestServer.mock(stopping)
        owner = MockBukkit.createMockPlugin("Pottery")
        SneakyItemsAPI.registerTemplate(owner, "magicspells", "pot", ItemStack(Material.PAPER))
        assertNotNull(MagicItems.getMagicItemByInternalName("pot"))
        OwnerDefinitionCleanupListener().onDisable(PluginDisableEvent(owner))
    }

    @Test
    fun `a plugin that disables loses its items`() {
        disableOwner(stopping = false)
        assertNull(MagicItems.getMagicItemByInternalName("pot"))
    }

    @Test
    fun `a plugin can still make its items while the server stops`() {
        disableOwner(stopping = true)
        assertNotNull(MagicItems.getMagicItemByInternalName("pot"))
    }
}
