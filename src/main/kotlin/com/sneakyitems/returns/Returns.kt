package com.sneakyitems.returns

import com.sneakyitems.SneakyItems
import com.sneakyitems.api.SneakyItemsAPI
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.sneakycharactermanager.paper.handlers.character.Character
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.event.inventory.InventoryType
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.logging.Level

/**
 * Gives players back the magic items of placed things that were taken down for them ([Takedown]), now or whenever they
 * next play the character that owned them. Everything is kept in a [ReturnsBook], so nothing is lost or given twice,
 * whatever the server does in between. What doesn't fit in a bag waits until it does; nothing is ever dropped.
 *
 * Server thread only.
 */
class Returns(private val plugin: Plugin, private val book: ReturnsBook, private val world: World) {

    /** What it asks and does outside; tests put their own in. */
    interface World {
        /** Whom [p] can take things for: the character they play (whose bag it is), then the account. Empty while that's not settled. */
        fun owners(p: Player): List<String>
        /** Why nothing may go into [p]'s bag now, or null. */
        fun busy(p: Player): String?
        /** One of [item], or null while no plugin has it. */
        fun create(p: Player, item: String): ItemStack?
        /** Done once [p]'s bag, as it is now, is on disk. */
        fun save(p: Player): CompletableFuture<*>
    }

    /** What's known of somebody online, until their character changes. */
    private class Guest(val owners: List<String>) {
        var seconds = 0
        var swept = false
        var toldFull = false
    }

    private val guests = HashMap<UUID, Guest>()
    /** Batches put into a bag since the server started. Any other one that's still open is from before a crash. */
    private val given = HashSet<String>()
    /** Batches being written down or saved right now. */
    private val working = HashSet<String>()
    private val unknown = HashSet<String>()
    private var seconds = 0L
    private var closed = false

    // ------------------------------------------------------------------ for takedowns

    /** Whether the placed thing [piece] was taken down and paid for. One that still stands came back in a crash: remove it. */
    fun settled(piece: String): Boolean = book.settled(piece)

    /** See [ReturnsBook.claim]; [then] runs on the server thread, with what went wrong or null. */
    internal fun claim(claims: Collection<Owed>, then: (Throwable?) -> Unit) = after(book.claim(claims), then)
    internal fun confirm(piece: String) = book.confirm(piece)
    internal fun drop(pieces: Collection<String>) = after(book.drop(pieces)) { it?.let { e -> failed("what stayed", e) } }

    /** "120 things for 14 owners", for staff. */
    fun waiting(): String = "${book.things()} item${if (book.things() == 1) "" else "s"} for ${book.owners()} owner${if (book.owners() == 1) "" else "s"}"

    private fun after(f: CompletableFuture<*>, then: (Throwable?) -> Unit) {
        f.whenComplete { _, e ->
            if (Bukkit.isPrimaryThread()) then(e)
            else runCatching { Bukkit.getScheduler().runTask(plugin, Runnable { if (!closed) then(e) }) }   // refused: the server stops
        }
    }

    private fun failed(what: String, e: Throwable) = plugin.logger.log(Level.SEVERE, "Returned items: $what couldn't be written down", e)

    // ------------------------------------------------------------------ once a second

    fun pass() {
        seconds++
        if (book.untouched) return
        val online = Bukkit.getOnlinePlayers()
        guests.keys.retainAll(online.mapTo(HashSet()) { it.uniqueId })
        for (p in online) look(p)
        // leaving, and switching character, saves the bag
        for (id in given.toList()) {
            val batch = batches[id] ?: continue
            if (id !in working && online.none { world.owners(it).firstOrNull() == batch.bag }) finish(batch, null)
        }
    }

    private val batches = HashMap<String, ReturnsBook.Batch>()

    private fun look(p: Player) {
        val owners = world.owners(p)
        val guest = guests[p.uniqueId]?.takeIf { it.owners == owners } ?: Guest(owners).also { guests[p.uniqueId] = it }
        // a character's bag comes a moment after the character
        if (owners.isEmpty() || guest.seconds++ < SETTLE_SECONDS) return
        for (owner in owners) {
            val batch = book.handing(owner)
            when {
                batch == null -> continue
                // into another character's bag (the account owns it): only that bag tells whether it arrived
                batch.bag != owners.first() -> continue
                batch.id in working -> return
                batch.id in given -> { if (seconds % SAVE_AGAIN == 0L) save(p, batch); return }
                // before a crash
                world.busy(p) != null -> return
                p.inventory.contents.any { it.batch() == batch.id } || p.itemOnCursor.batch() == batch.id -> { given += batch.id; batches[batch.id] = batch; finish(batch, p); return }
                else -> {
                    plugin.logger.warning("Returned items: the server went down as ${p.name} got ${batch.items}, and they don't have it. It comes again.")
                    after(book.back(batch)) { it?.let { e -> failed("a batch that goes back", e) } }
                    return
                }
            }
        }
        if (!guest.swept && world.busy(p) == null) {
            guest.swept = true
            if (owners.any(book::served)) unmark(p) { !book.isHanding(it) }
        }
        val owner = owners.firstOrNull { o -> book.handing(o) == null && book.owed(o).keys.any { it !in unknown || seconds % UNKNOWN_AGAIN == 0L } } ?: return
        if (world.busy(p) == null) hand(p, guest, owner)
    }

    private fun ItemStack?.batch(): String? = if (this == null || isEmpty) null else persistentDataContainer.get(BATCH, PersistentDataType.STRING)

    private fun free(p: Player): List<Int> = p.inventory.storageContents.indices.filter { p.inventory.getItem(it).let { s -> s == null || s.isEmpty } }

    private fun hand(p: Player, guest: Guest, owner: String) {
        val room = free(p).size
        if (room == 0) {
            if (!guest.toldFull) p.sendMessage(Component.text(FULL, NamedTextColor.GRAY))
            guest.toldFull = true
            return
        }
        val items = LinkedHashMap<String, Int>()
        val stacks = ArrayList<ItemStack>()
        for ((item, n) in book.owed(owner)) {
            if (n <= 0) continue
            val one = world.create(p, item)
            if (one == null || one.isEmpty) {
                if (unknown.add(item)) plugin.logger.warning("Returned items: there's no magic item $item now; it stays owed.")
                continue
            }
            unknown -= item
            var left = n
            while (left > 0 && stacks.size < room) {
                val size = minOf(left, one.maxStackSize)
                stacks += one.clone().apply { amount = size }
                left -= size
            }
            if (left < n) items[item] = n - left
            if (stacks.size == room) break
        }
        if (items.isEmpty()) return
        val id = UUID.randomUUID().toString()
        working += id
        val written = book.hand(id, owner, guest.owners.first(), items)
        val batch = book.handing(owner)!!
        after(written) { e ->
            working -= id
            val slots = if (p.isOnline) free(p) else emptyList()
            if (e != null || world.owners(p) != guest.owners || world.busy(p) != null || slots.size < stacks.size) {
                if (e != null) failed("a batch", e)
                after(book.back(batch)) { it?.let { x -> failed("a batch that goes back", x) } }
                return@after
            }
            given += id
            batches[id] = batch
            stacks.forEachIndexed { i, s ->
                s.editPersistentDataContainer { it.set(BATCH, PersistentDataType.STRING, id) }
                p.inventory.setItem(slots[i], s)
            }
            tell(p, stacks, book.owed(owner).isNotEmpty())
            plugin.logger.info("Returned items: ${p.name} ($owner) got $items.")
            save(p, batch)
        }
    }

    private fun tell(p: Player, stacks: List<ItemStack>, more: Boolean) {
        var text: Component = Component.text(BACK, NamedTextColor.GREEN)
        val names = LinkedHashMap<Component, Int>()
        stacks.forEach { names.merge(it.effectiveName(), it.amount, Int::plus) }
        names.entries.forEachIndexed { i, (name, n) ->
            text = text.append(Component.text((if (i == 0) "" else ", ") + "${n}x ", NamedTextColor.WHITE)).append(name)
        }
        p.sendMessage(text.append(Component.text(".", NamedTextColor.WHITE)))
        if (more) p.sendMessage(Component.text(MORE, NamedTextColor.GRAY))
    }

    private fun save(p: Player, batch: ReturnsBook.Batch) {
        if (!working.add(batch.id)) return
        val saving = try { world.save(p) } catch (e: Exception) { CompletableFuture.failedFuture<Any>(e) }
        after(saving) { e ->
            working -= batch.id
            if (e == null) finish(batch, p)
            else plugin.logger.warning("Returned items: ${p.name} couldn't be saved yet: ${e.message}")
        }
    }

    /** [batch] is in a bag that's saved. The marks go once that's written down, not before: they're the proof. */
    private fun finish(batch: ReturnsBook.Batch, p: Player?) {
        if (!working.add(batch.id)) return
        after(book.taken(batch)) { e ->
            working -= batch.id
            if (e != null) return@after failed("a batch that arrived", e)   // the next seconds try again
            book.finished(batch)
            given -= batch.id
            batches -= batch.id
            if (p != null && p.isOnline) unmark(p) { it == batch.id }
        }
    }

    private fun unmark(p: Player, which: (String) -> Boolean) {
        val inv = p.inventory
        for (i in 0 until inv.size) {
            val s = inv.getItem(i) ?: continue
            if (s.batch()?.let(which) != true) continue
            s.editPersistentDataContainer { it.remove(BATCH) }
            inv.setItem(i, s)
        }
        val cursor = p.itemOnCursor
        if (cursor.batch()?.let(which) == true) p.setItemOnCursor(cursor.apply { editPersistentDataContainer { it.remove(BATCH) } })
    }

    /** The server stops. A batch that isn't known to be saved is looked up in the bag at the next start. */
    fun close() { closed = true }

    /** The real one. */
    object Server : World {
        private val ROYALE = NamespacedKey("sneakyroyale", "transform_stash")

        private fun characters() = Bukkit.getPluginManager().isPluginEnabled("SneakyCharacterManager")

        override fun owners(p: Player): List<String> {
            if (!characters()) return listOf(p.uniqueId.toString())
            val character = Scm.character(p) ?: return emptyList()
            return listOf(character, p.uniqueId.toString())
        }

        override fun busy(p: Player): String? = when {
            p.isDead -> "dead"
            // creative has a bag of its own (SneakyAdmins)
            p.gameMode != GameMode.SURVIVAL && p.gameMode != GameMode.ADVENTURE -> "not in survival"
            p.openInventory.type != InventoryType.CRAFTING && p.openInventory.type != InventoryType.CREATIVE -> "in a menu"
            p.persistentDataContainer.has(ROYALE) -> "transformed, with the bag put away"
            isGodDragon(p) -> "the God Dragon, with the bag put away"
            else -> null
        }

        override fun create(p: Player, item: String): ItemStack? {
            val magic = SneakyItemsAPI.getByInternalName(item) ?: return null
            return (magic.createFor(p, 1) ?: magic.itemStack?.clone())?.apply { amount = 1 }
        }

        override fun save(p: Player): CompletableFuture<*> {
            p.saveData()
            return if (characters()) Scm.save(p) else CompletableFuture.completedFuture(null)
        }

        /** SneakySDG isn't on the class path here, and orders itself after this plugin. */
        private fun isGodDragon(p: Player): Boolean {
            val sdg = Bukkit.getPluginManager().getPlugin("SneakySDG")?.takeIf { it.isEnabled } ?: return false
            return runCatching {
                Class.forName("com.sneakymouse.sneakysdg.SneakySDGApi", true, sdg.javaClass.classLoader)
                    .getMethod("isGodDragon", Player::class.java).invoke(null, p) == true
            }.getOrDefault(false)
        }
    }

    /** The only code here that touches SneakyCharacterManager, which keeps each character's bag. */
    private object Scm {
        fun character(p: Player): String? = Character.get(p)?.characterUUID
        fun save(p: Player): CompletableFuture<*> =
            Character.get(p)?.saveAndWait() ?: CompletableFuture.failedFuture<Any>(IllegalStateException("${p.name} plays no character"))
    }

    companion object {
        /** On an item that was just put into a bag, until that's saved: its batch. */
        val BATCH = NamespacedKey(SneakyItems.IDENTIFIER, "returned_batch")
        /** How long somebody has to play a character before their bag is touched. */
        const val SETTLE_SECONDS = 5
        private const val SAVE_AGAIN = 10L
        private const val UNKNOWN_AGAIN = 60L
        const val BACK = "Your things were taken down and are back in your bag: "
        const val MORE = "There's more to come. Make some room in your bag for it."
        const val FULL = "Some of your things were taken down and are waiting for you. Make some room in your bag and they'll come back to you."
    }
}
