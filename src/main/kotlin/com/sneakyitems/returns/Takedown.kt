package com.sneakyitems.returns

import com.sneakyitems.SneakyItems
import com.sneakyutils.util.io.AtomicFiles
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.bukkit.scheduler.BukkitTask
import java.io.File
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.function.LongSupplier
import java.util.logging.Level

/**
 * Staff take down all placed things of one kind ([source]), around them or everywhere, and their owners get them back
 * through [Returns]. The owning plugin makes one while it's enabled, passes its subcommand on to [run], hands over
 * every thing that loads later with [arrived], and calls [close] when it stops. It also removes a thing that loads
 * although [settled] says it was paid for (it came back in a crash).
 *
 * A few things go at a time, with a write to disk between them. Server thread only.
 *
 * @param file where the orders that stand are kept
 * @param command how staff type it, for the messages: "/appliances takedownlights"
 */
class Takedown @JvmOverloads constructor(
    private val plugin: Plugin,
    private val file: File,
    private val command: String,
    private val source: TakedownSource,
    private val returns: Returns = SneakyItems.instance.returns,
    private val clock: LongSupplier = LongSupplier(System::currentTimeMillis),
) {
    private class Asked(val order: TakedownOrder, val until: Long)

    private val orders = ArrayList<TakedownOrder>()
    /** By who asked (a player's UUID, or the console's name): what they were shown last. */
    private val asked = HashMap<String, Asked>()
    private val queue = LinkedHashMap<String, TakedownThing>()
    /** Not all loaded yet. */
    private val partly = LinkedHashMap<String, TakedownThing>()
    private val arrivals = ArrayList<TakedownThing>()
    private var writing = false
    private var task: BukkitTask? = null
    private var ticks = 0L
    private var closed = false
    private var saving: CompletableFuture<Void> = CompletableFuture.completedFuture(null)

    /** Who gets told how the one that's running goes, or null when none is. */
    private var teller: String? = null
    private var done = 0
    private var stayed = 0
    private var lastTold = 0L

    init {
        try {
            orders += TakedownOrder.read(file)
        } catch (e: Exception) {
            plugin.logger.log(Level.SEVERE, "$file can't be read: nothing more comes down until staff ask again", e)
        }
    }

    /** Whether [piece] was paid for: if it stands, a crash brought it back, and it has to go. */
    fun settled(piece: String): Boolean = returns.settled(piece)

    /** [thing] loaded. */
    fun arrived(thing: TakedownThing) {
        if (orders.isEmpty()) return
        arrivals += thing
        wake()
    }

    fun close() {
        closed = true
        task?.cancel()
        task = null
        runCatching { saving.join() }
    }

    // ------------------------------------------------------------------ the subcommand

    /** The subcommand with what's typed after it. The caller has checked the permission. */
    fun run(sender: CommandSender, args: List<String>) {
        when (val what = args.firstOrNull()?.lowercase()) {
            "all" -> ask(sender, TakedownOrder(null, 0.0, 0.0, 0.0, 0.0, now(), sender.name))
            "confirm" -> confirm(sender)
            "status" -> status(sender)
            "stop" -> stop(sender)
            null -> usage(sender)
            else -> {
                val radius = what.toDoubleOrNull()
                when {
                    radius == null || !radius.isFinite() || radius <= 0 -> usage(sender)
                    radius > MAX_RADIUS -> say(sender, "The radius can be $MAX_RADIUS blocks at most. For everything, everywhere: $command all", BAD)
                    sender !is Player -> say(sender, "Only a player has things around them. From the console: $command all", BAD)
                    else -> sender.location.let { ask(sender, TakedownOrder(it.world.name, it.x, it.y, it.z, radius, now(), sender.name)) }
                }
            }
        }
    }

    fun complete(args: List<String>): List<String> =
        if (args.size != 1) emptyList() else listOf("all", "32", "64", "128", "confirm", "status", "stop").filter { it.startsWith(args[0], true) }

    private fun usage(sender: CommandSender) {
        say(sender, "$command <radius | all>: count the ${source.name()} around you (or everywhere), then take them down. Their owners get them back.")
        say(sender, "$command status | stop: how it's going, or no more of it.")
    }

    private fun now() = clock.asLong

    private fun id(sender: CommandSender) = (sender as? Player)?.uniqueId?.toString() ?: sender.name

    private fun ask(sender: CommandSender, order: TakedownOrder) {
        val found = inside(order)
        val known = found.filter { it.owed().isNotEmpty() }
        asked[id(sender)] = Asked(order, now() + CONFIRM_MS)
        val where = if (order.world == null) "everywhere on this server" else "within ${number(order.radius)} blocks of here"
        say(sender, "${source.name()} $where, loaded now: ${source.count(known)}.", NamedTextColor.GOLD)
        if (known.size < found.size) say(sender, "${found.size - known.size} more have no known owner. They stay.")
        source.note(known)?.let { say(sender, it) }
        say(sender, "What isn't loaded can't be counted. It comes down by itself when somebody gets near, until you type $command stop.")
        say(sender, "Owners get everything back in their bag, now or when they next play that character.")
        sender.sendMessage(
            Component.text("[Take them down]", NamedTextColor.RED, TextDecoration.BOLD).clickEvent(ClickEvent.runCommand("$command confirm"))
                .append(Component.text(" or type $command confirm within ${CONFIRM_MS / 1000} seconds.", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false)),
        )
    }

    private fun confirm(sender: CommandSender) {
        val a = asked.remove(id(sender))
        if (a == null || now() > a.until) return say(sender, "There's nothing to confirm, or it's too long ago. Count them again: $command <radius | all>", BAD)
        // everything everywhere covers what was asked before
        if (a.order.world == null) orders.clear()
        orders += a.order
        inside(a.order).forEach { queue[it.key()] = it }
        save()
        plugin.logger.info("${sender.name} takes down ${source.name()} ${a.order.world?.let { "in $it, ${number(a.order.radius)} blocks around ${a.order.x.toInt()} ${a.order.y.toInt()} ${a.order.z.toInt()}" } ?: "everywhere"}: ${queue.size} loaded.")
        teller = id(sender)
        done = 0
        stayed = 0
        lastTold = ticks
        say(sender, "Taking them down, a few at a time.", GOOD)
        wake()
    }

    private fun status(sender: CommandSender) {
        say(sender, if (teller == null) "No takedown of ${source.name()} is running." else "$done down, ${queue.size + partly.size} to go.")
        if (orders.isNotEmpty()) say(sender, "${orders.size} order${if (orders.size == 1) " stands" else "s stand"} for what isn't loaded (${orders.joinToString { o -> o.world?.let { "${number(o.radius)} blocks around ${o.x.toInt()} ${o.y.toInt()} ${o.z.toInt()} in $it" } ?: "everywhere" }}). To end: $command stop")
        say(sender, "Waiting for their owners, from all takedowns: ${returns.waiting()}.")
    }

    private fun stop(sender: CommandSender) {
        val any = orders.isNotEmpty() || queue.isNotEmpty()
        orders.clear()
        queue.clear()
        partly.clear()
        arrivals.clear()
        asked.clear()
        teller = null
        save()
        say(sender, if (any) "Stopped. What's still up stays up. What came down still goes back to its owners." else "Nothing to stop.", if (any) GOOD else BAD)
    }

    // ------------------------------------------------------------------ what is meant

    /** The loaded things [order] is about; it learns the groups it touches. */
    private fun inside(order: TakedownOrder): List<TakedownThing> {
        val all = source.loaded().filter { it.stands() }
        if (order.world == null) return all.filter { covers(order, it) }
        all.forEach { t -> t.group()?.let { if (covers(order, t)) order.groups += it } }
        return all.filter { t -> t.group()?.let { it in order.groups && t.placedAt() <= order.at } ?: covers(order, t) }
    }

    private fun covers(order: TakedownOrder, t: TakedownThing) = t.location().let { order.covers(it.world.name, it.x, it.y, it.z, t.placedAt()) }

    private fun meet() {
        if (arrivals.isEmpty()) return
        val new = arrivals.filter { it.stands() }
        arrivals.clear()
        for (order in orders) {
            var wider = false
            for (t in new) {
                val group = t.group()
                if (t.placedAt() > order.at) continue
                if (group != null && group in order.groups) queue[t.key()] = t
                else if (covers(order, t)) {
                    queue[t.key()] = t
                    if (order.world != null && group != null) wider = order.groups.add(group) || wider
                }
            }
            if (wider) {
                source.loaded().forEach { t -> if (t.placedAt() <= order.at && t.group().let { it != null && it in order.groups }) queue[t.key()] = t }
                save()
            }
        }
    }

    // ------------------------------------------------------------------ taking down

    private fun wake() {
        if (task == null && !closed) task = Bukkit.getScheduler().runTaskTimer(plugin, Runnable { tick() }, 1L, EVERY_TICKS)
    }

    internal fun tick() {
        ticks++
        if (closed || writing) return
        meet()
        if (ticks % PARTLY_AGAIN == 0L) {
            partly.values.filter { it.stands() }.forEach { if (it.whole()) queue[it.key()] = it }
            partly.values.removeIf { !it.stands() || it.key() in queue }
        }
        tell()
        if (queue.isEmpty()) {
            finish()
            if (partly.isEmpty()) { task?.cancel(); task = null }
            return
        }
        val batch = ArrayList<Pair<TakedownThing, List<Owed>>>()
        var size = 0
        val all = queue.values.iterator()
        while (all.hasNext() && size < AT_ONCE) {
            val t = all.next()
            all.remove()
            if (!t.stands()) continue
            if (!t.whole()) { partly[t.key()] = t; continue }
            val owed = t.owed()
            if (owed.isEmpty() || owed.any { returns.settled(it.piece) }) { stayed++; continue }
            batch += t to owed
            size += owed.size
        }
        if (batch.isEmpty()) return
        writing = true
        returns.claim(batch.flatMap { it.second }) { e ->
            writing = false
            if (e != null) {
                returns.drop(batch.flatMap { (_, o) -> o.map { it.piece } })
                plugin.logger.log(Level.SEVERE, "Takedown of ${source.name()}: what's owed couldn't be written down, so nothing more comes down", e)
                queue.clear()
                partly.clear()
                teller()?.let { say(it, "It stopped: what's owed can't be written to disk (the log says why). What's still up stays up.", BAD) }
                teller = null
            } else batch.forEach { (t, owed) -> takeDown(t, owed) }
        }
    }

    /** What's owed for [t] is on disk. Meanwhile somebody may have taken it, changed what's on it, or stopped this. */
    private fun takeDown(t: TakedownThing, owed: List<Owed>) {
        val same = !closed && orders.isNotEmpty() && t.stands() && t.whole() && t.owed().toSet() == owed.toSet()
        if (!same) {
            returns.drop(owed.map { it.piece })
            if (t.stands() && orders.isNotEmpty()) queue[t.key()] = t
            return
        }
        try {
            t.remove()
        } catch (e: Exception) {
            plugin.logger.log(Level.SEVERE, "Takedown of ${source.name()}: ${t.key()} didn't come down cleanly; what's left goes when it next loads", e)
        }
        owed.forEach { returns.confirm(it.piece) }
        done++
    }

    private fun teller(): CommandSender? = teller?.let { who ->
        runCatching { UUID.fromString(who) }.getOrNull()?.let(Bukkit::getPlayer) ?: Bukkit.getConsoleSender().takeIf { it.name == who }
    }

    private fun tell() {
        if (teller == null || queue.isEmpty() || ticks - lastTold < TELL_EVERY) return
        lastTold = ticks
        teller()?.let { say(it, "$done down, ${queue.size + partly.size} to go.") }
    }

    private fun finish() {
        if (teller == null) return
        val rest = listOfNotNull(
            if (stayed > 0) "$stayed with no known owner stay." else null,
            if (partly.isNotEmpty()) "${partly.size} are only partly loaded and come down when somebody gets near." else null,
        ).joinToString(" ")
        teller()?.let { say(it, "Done: $done taken down. $rest".trim(), GOOD); say(it, "Waiting for their owners, from all takedowns: ${returns.waiting()}.") }
        plugin.logger.info("Takedown of ${source.name()}: $done down. $rest".trim())
        teller = null
    }

    private fun save() {
        val text = orders.joinToString("") { it.line() + "\n" }
        saving = saving.handle { _, _ -> }.thenRunAsync {
            try {
                file.parentFile?.mkdirs()
                AtomicFiles.writeUtf8(file.toPath(), text)
            } catch (e: Exception) {
                plugin.logger.log(Level.SEVERE, "$file can't be written: after a restart, what isn't loaded now stays up", e)
            }
        }
    }

    private fun number(d: Double) = if (d == Math.rint(d)) d.toLong().toString() else d.toString()
    private fun say(to: CommandSender, text: String, colour: TextColor = NamedTextColor.GRAY) = to.sendMessage(Component.text(text, colour))

    companion object {
        const val CONFIRM_MS = 60_000L
        const val MAX_RADIUS = 256
        private const val EVERY_TICKS = 2L
        /** Items of a batch: what goes in one tick. */
        const val AT_ONCE = 40
        /** In rounds of [EVERY_TICKS]. */
        private const val PARTLY_AGAIN = 20L
        private const val TELL_EVERY = 100L
        private val GOOD = NamedTextColor.GREEN
        private val BAD = NamedTextColor.RED
    }
}
