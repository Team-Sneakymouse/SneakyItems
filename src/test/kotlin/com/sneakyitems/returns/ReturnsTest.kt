package com.sneakyitems.returns

import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.entity.PlayerMock
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

class ReturnsTest {
    @TempDir lateinit var dir: Path
    private lateinit var server: ServerMock
    private lateinit var plugin: Plugin
    private lateinit var ann: PlayerMock
    private lateinit var book: ReturnsBook
    private lateinit var returns: Returns
    private val plays = HashMap<Player, String?>()
    private var busy: String? = null
    private val missing = HashSet<String>()
    private var saving: () -> CompletableFuture<*> = { CompletableFuture.completedFuture(null) }

    private inner class Fake : Returns.World {
        override fun owners(p: Player) = plays[p]?.let { listOf(it, p.uniqueId.toString()) }.orEmpty()
        override fun busy(p: Player) = busy
        override fun create(p: Player, item: String) = if (item in missing) null else ItemStack(if (item == "bulb") Material.PAPER else Material.STICK)
        override fun save(p: Player) = saving()
    }

    @BeforeEach
    fun setUp() {
        server = MockBukkit.mock()
        plugin = MockBukkit.createMockPlugin()
        ann = server.addPlayer("ann").also { plays[it] = "char-a" }
        start()
    }

    @AfterEach fun tearDown() = MockBukkit.unmock()

    /** A server start; the last one may have crashed. */
    private fun start() {
        book = ReturnsBook(dir.resolve("returns.log"), { it.run() }) { throw AssertionError(it) }
        returns = Returns(plugin, book, Fake())
    }

    private var n = 0
    private fun owe(item: String, amount: Int, owner: String = "char-a") {
        val o = Owed("piece${n++}", owner, item, amount)
        returns.claim(listOf(o)) { assertEquals(null, it) }
        returns.confirm(o.piece)
    }

    private fun seconds(n: Int = 20) = repeat(n) { returns.pass() }
    private fun has(m: Material, p: Player = ann) = p.inventory.contents.filterNotNull().filter { it.type == m }.sumOf { it.amount }
    private fun marked(p: Player = ann) = p.inventory.contents.filterNotNull().count { it.persistentDataContainer.has(Returns.BATCH, PersistentDataType.STRING) }
    private fun fill(p: Player = ann, leave: Int = 0) = (0 until 36 - leave).forEach { p.inventory.setItem(it, ItemStack(Material.DIRT, 64)) }

    @Test
    fun `somebody online gets it all, once, unmarked`() {
        owe("bulb", 70); owe("bulb", 1); owe("plug", 2)
        seconds()
        assertEquals(71, has(Material.PAPER))
        assertEquals(2, has(Material.STICK))
        assertEquals(0, marked())
        start(); seconds()
        assertEquals(71, has(Material.PAPER))
    }

    @Test
    fun `an owner who's offline gets it when they come, after a restart too`() {
        owe("bulb", 3, "char-b")
        seconds()
        start(); seconds()
        val bob = server.addPlayer("bob").also { plays[it] = "char-b" }
        seconds()
        assertEquals(3, has(Material.PAPER, bob))
        assertEquals(0, has(Material.PAPER))
    }

    @Test
    fun `another character of the same account gets nothing`() {
        owe("bulb", 3, "char-b")
        seconds()
        assertEquals(0, has(Material.PAPER))
        plays[ann] = "char-b"
        returns.pass()
        assertEquals(0, has(Material.PAPER), "the bag may still be the last character's")
        seconds()
        assertEquals(3, has(Material.PAPER))
    }

    @Test
    fun `what an account owns goes to any of its characters`() {
        owe("bulb", 3, ann.uniqueId.toString())
        seconds()
        assertEquals(3, has(Material.PAPER))
    }

    @Test
    fun `after a crash only the character who got the account's things can say so`() {
        saving = { CompletableFuture<Any>() }
        owe("bulb", 3, ann.uniqueId.toString())
        seconds()
        assertEquals(3, has(Material.PAPER))
        val bagOfA = ann.inventory.contents
        // their bag was saved, that it was isn't written down; the other character comes first
        saving = { CompletableFuture.completedFuture(null) }
        start()
        ann.inventory.clear()
        plays[ann] = "char-b"
        seconds()
        assertEquals(0, has(Material.PAPER))
        plays[ann] = "char-a"
        ann.inventory.contents = bagOfA
        seconds()
        assertEquals(3, has(Material.PAPER))
        assertEquals(0, marked())
        assertEquals(0, book.things())
    }

    @Test
    fun `a full bag loses nothing and drops nothing`() {
        fill()
        owe("bulb", 200)
        seconds()
        assertEquals(0, has(Material.PAPER))
        assertEquals(200, book.things())
        ann.inventory.setItem(4, null)
        seconds()
        assertEquals(64, has(Material.PAPER))
        assertEquals(136, book.things())
        ann.inventory.setItem(5, null); ann.inventory.setItem(6, null); ann.inventory.setItem(7, null)
        seconds()
        assertEquals(200, has(Material.PAPER))
        assertEquals(0, book.things())
        assertTrue(ann.world.entities.none { it is org.bukkit.entity.Item })
    }

    @Test
    fun `it waits while the bag is another one`() {
        busy = "creative"
        owe("bulb", 1)
        seconds()
        assertEquals(0, has(Material.PAPER))
        busy = null
        seconds(1)
        assertEquals(1, has(Material.PAPER))
    }

    @Test
    fun `a crash before the save brings it again`() {
        saving = { CompletableFuture<Any>() }
        owe("bulb", 3)
        seconds()
        assertEquals(3, has(Material.PAPER))
        // the bag that comes back is the one from before
        ann.inventory.clear()
        saving = { CompletableFuture.completedFuture(null) }
        start(); seconds()
        assertEquals(3, has(Material.PAPER))
        start(); seconds()
        assertEquals(3, has(Material.PAPER))
    }

    @Test
    fun `a crash after the save doesn't bring it twice`() {
        saving = { CompletableFuture<Any>() }
        owe("bulb", 3)
        seconds()
        assertEquals(1, marked())
        saving = { CompletableFuture.completedFuture(null) }
        start(); seconds()
        assertEquals(3, has(Material.PAPER))
        assertEquals(0, marked())
        assertEquals(0, book.things())
    }

    @Test
    fun `a save that fails is tried again, and nothing is given twice`() {
        var tries = 0
        saving = { if (tries++ < 2) CompletableFuture.failedFuture<Any>(IllegalStateException("no")) else CompletableFuture.completedFuture(null) }
        owe("bulb", 3)
        seconds(60)
        assertEquals(3, tries)
        assertEquals(3, has(Material.PAPER))
        assertEquals(0, marked())
        assertEquals(0, book.things())
    }

    @Test
    fun `leaving right after counts as saved, and the marks go when they're back`() {
        saving = { CompletableFuture.failedFuture<Any>(IllegalStateException("no")) }
        owe("bulb", 3)
        seconds(6)
        assertEquals(1, marked())
        plays[ann] = "char-b"
        seconds()
        assertEquals(0, book.things())
        plays[ann] = "char-a"
        seconds()
        assertEquals(3, has(Material.PAPER))
        assertEquals(0, marked())
    }

    @Test
    fun `an item no plugin has now stays owed, and the others still come`() {
        missing += "plug"
        owe("plug", 1); owe("bulb", 2)
        seconds()
        assertEquals(2, has(Material.PAPER))
        assertEquals(1, book.things())
        missing.clear()
        seconds(70)
        assertEquals(1, has(Material.STICK))
    }
}
