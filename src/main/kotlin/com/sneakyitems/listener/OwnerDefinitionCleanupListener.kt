package com.sneakyitems.listener

import com.sneakyitems.api.MagicItemRegistry
import org.bukkit.Bukkit
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.server.PluginDisableEvent

/**
 * Drops magic-item definitions owned by a plugin when it disables or reloads. Not while the server stops: the event comes
 * before the plugin's onDisable, which may still give players its items back.
 */
class OwnerDefinitionCleanupListener : Listener {

  @EventHandler
  fun onDisable(event: PluginDisableEvent) {
    val plugin = event.plugin
    if (Bukkit.isStopping() || plugin.name.equals("SneakyItems", ignoreCase = true)) return
    MagicItemRegistry.clearOwner(plugin)
  }
}
