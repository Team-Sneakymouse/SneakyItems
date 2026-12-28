package com.sneakyitems

import com.sneakyitems.commands.SneakyItemsCommand
import com.sneakyitems.events.SneakyItemsLoadedEvent
import com.sneakyitems.api.MagicItemRegistry
import com.sneakyitems.integration.Probe
import com.sneakyitems.listener.CarriedItemListener
import com.sneakyitems.listener.ItemRecheckService
import com.sneakyitems.listener.MagicItemClickListener
import com.sneakyitems.listener.OwnerDefinitionCleanupListener
import com.sneakyitems.platform.SneakyItemsPlatform
import com.sneakyitems.returns.Returns
import com.sneakyitems.returns.ReturnsBook
import com.sneakyitems.service.CarriedItemIndex
import com.sneakyitems.service.HeldItemIndex
import com.sneakyitems.service.ItemRulesService
import com.sneakyitems.service.ItemWatchService
import com.sneakyitems.service.LegacyItemTagMappings
import com.sneakyitems.util.items.CharacterExpirationHook
import com.sneakyitems.util.items.ItemExpirationListener
import com.sneakyitems.util.items.ItemExpirationScheduler
import com.sneakyitems.util.items.ItemSoulboundListener
import com.sneakyitems.util.magicitems.MagicItemBehaviorKeys
import com.sneakyitems.util.magicitems.MagicItemBehaviorReceiveListener
import com.sneakyitems.util.magicitems.MagicItemUpdater
import com.sneakyitems.util.performance.PerformanceDiagnostics
import com.sneakyutils.SneakyUtils
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents
import org.bukkit.Bukkit
import org.bukkit.event.HandlerList
import org.bukkit.plugin.java.JavaPlugin
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

open class SneakyItems : JavaPlugin() {

    companion object {
        const val IDENTIFIER = "sneakyitems"
        lateinit var instance: SneakyItems

        fun log(message: String) {
            instance.logger.info(message)
        }
    }

    /** SneakyDiagnostics measurements (optional); sections and counts are listed in the README. */
    val probe = Probe(this, "sneakyitems-ticks-1")

    /** Queued, rate-limited re-checks of loaded item entities, item displays and online players. */
    val recheck = ItemRecheckService(this, MagicItemRegistry.changes)

    /** Fires `MagicItemClickEvent`; `click-events.*` config is applied on reload. */
    val clicks = MagicItemClickListener(this)

    /** Per-player counts of carried magic items; queried through `SneakyItemsAPI.carriedCount` and friends. */
    val carried = CarriedItemIndex(this)

    /** Held-slot ids (main hand, offhand, armor); off until the first `SneakyItemsAPI.whileHolding`. */
    internal val held = HeldItemIndex(this)

    /** `SneakyItemsAPI.whileCarrying` / `whileHolding` subscriptions (SneakyUtils per-player timers). */
    internal val watches = ItemWatchService(this, carried, held) { SneakyUtils.getTriggers() }

    /** `SneakyItemsAPI.itemRules` groups (carry limit, no containers, unique serials, placing...). */
    internal val rules = ItemRulesService(this) { runCatching { SneakyUtils.getTriggers() }.getOrNull() }

    /** Gives players back what was taken down for them (`com.sneakyitems.returns`). */
    lateinit var returns: Returns
        private set
    private val returnsIo = Executors.newSingleThreadExecutor { Thread(it, "SneakyItems returns").apply { isDaemon = true } }

    override fun onLoad() {
        instance = this
        SneakyItemsPlatform.init(this)
    }

    override fun onEnable() {
        saveDefaultConfig()
        LegacyItemTagMappings.ensureDataFile(this)
        reloadPlugin()
        val book = ReturnsBook(dataFolder.toPath().resolve("data/returns.log"), returnsIo) { logger.warning(it) }
        returns = Returns(this, book, Returns.Server)
        server.scheduler.runTaskTimer(this, Runnable { returns.pass() }, 20L, 20L)
        lifecycleManager.registerEventHandler(LifecycleEvents.COMMANDS) { event ->
            event.registrar().register(
                SneakyItemsCommand(this).create(),
                "SneakyItems reload and legacy item-tag controls",
            )
        }
        PerformanceDiagnostics.attach(probe)
        probe.hook()
        logger.info("SneakyItems enabled.")
    }

    /** Shared configuration entry point for startup and reload. Resets runtime legacy-tag enablement from config. */
    fun reloadPlugin() {
        reloadConfig()
        SneakyItemsPlatform.setEnableUpdateItemData(config.getBoolean("update-item-data", true))
        SneakyItemsPlatform.setHideMagicItemTooltips(config.getBoolean("hide-magic-item-tooltips", false))
        if (config.getBoolean("load-legacy-item-tag-mappings", true)) {
            LegacyItemTagMappings.reload(this)
        } else {
            LegacyItemTagMappings.clear(this)
        }
        registerRuntimeListeners()
        clicks.castOnAnimate = config.getBoolean("click-events.cast-on-animate", false)
        recheck.entitiesPerTick = config.getInt("item-recheck.entities-per-tick", 10).coerceAtLeast(1)
        recheck.playersPerTick = config.getInt("item-recheck.players-per-tick", 1).coerceAtLeast(1)
        MagicItemRegistry.changes.settleTicks = config.getInt("item-recheck.definition-settle-ticks", 20).coerceAtLeast(1)
        Bukkit.getPluginManager().callEvent(SneakyItemsLoadedEvent())
    }

    override fun onDisable() {
        if (::returns.isInitialized) returns.close()
        returnsIo.shutdown()
        if (!returnsIo.awaitTermination(10, TimeUnit.SECONDS)) logger.severe("Returned items: the last changes took too long to write.")
        recheck.stop()
        watches.clear()
        rules.clear()
        held.clear()
        carried.clear()
        MagicItemBehaviorKeys.setNamespaceListener(null)
        probe.unhook()
        PerformanceDiagnostics.detach()
        ItemExpirationScheduler.shutdown()
        HandlerList.unregisterAll(this)
        logger.info("SneakyItems disabled.")
    }

    private var listenersRegistered = false

    private fun registerRuntimeListeners() {
        if (listenersRegistered) return
        val pm = server.pluginManager
        val expiration = ItemExpirationListener()
        pm.registerEvents(expiration, this)
        pm.registerEvents(CharacterExpirationHook(this, expiration), this)
        pm.registerEvents(ItemSoulboundListener(), this)
        // Dependents register during enable before the first server tick.
        val initialPlayers = server.onlinePlayers.toList()
        if (initialPlayers.isNotEmpty()) {
            server.scheduler.runTask(this, Runnable {
                if (isEnabled) {
                    initialPlayers.filter { it.isOnline }.forEach { expiration.joinOrLoadCharacter(it) }
                }
            })
        }
        pm.registerEvents(MagicItemUpdater.PersistentDataUpdater(), this)
        pm.registerEvents(MagicItemUpdater.ChunkMagicItemListener(), this)
        pm.registerEvents(recheck, this)
        recheck.start()
        pm.registerEvents(MagicItemUpdater.CharacterPersistentDataUpdater(), this)
        pm.registerEvents(MagicItemBehaviorReceiveListener(), this)
        pm.registerEvents(OwnerDefinitionCleanupListener(), this)
        pm.registerEvents(clicks, this)
        pm.registerEvents(CarriedItemListener(carried), this)
        pm.registerEvents(watches, this)
        pm.registerEvents(rules, this)
        MagicItemBehaviorKeys.setNamespaceListener {
            carried.onNamespaceChanged()
            held.onNamespaceChanged()
        }
        server.onlinePlayers.forEach { carried.join(it) }
        listenersRegistered = true
    }
}
