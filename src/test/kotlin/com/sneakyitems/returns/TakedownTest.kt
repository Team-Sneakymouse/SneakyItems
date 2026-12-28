package com.sneakyitems.returns

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.entity.PlayerMock
import java.io.File
import java.util.concurrent.CompletableFuture

class TakedownTest {
    @TempDir lateinit var dir: File
    private lateinit var server: ServerMock
    private lateinit var plugin: Plugin
    private lateinit var world: World
    private lateinit var staff: PlayerMock
    private lateinit var other: PlayerMock
    private lateinit var book: ReturnsBook
    private lateinit var takedown: Takedown
    private var clock = 1_000_000L
    private var diskFull = false
    /** Runs between the write and the takedown. */
    private var meanwhile: () -> Unit = {}

    private inner class Bulb(val id: String, val x: Double, val string: String? = null, val owner: String? = "ann", val at: Long = 0) : TakedownThing {
        var up = true
        var whole = true
        var extra = 0
        override fun key() = id
        override fun group() = string
        override fun location() = Location(world, x, 64.0, 0.0)
        override fun placedAt() = at
        override fun stands() = up
        override fun whole() = whole
        override fun owed() = if (owner == null) emptyList() else listOf(Owed(id, owner, "bulb", 1 + extra))
        override fun remove() { up = false }
    }

    private val all = ArrayList<Bulb>()
    private fun bulb(id: String, x: Double, string: String? = null, owner: String? = "ann", at: Long = 0) = Bulb(id, x, string, owner, at).also(all::add)

    private object NoWorld : Returns.World {
        override fun owners(p: Player) = emptyList<String>()
        override fun busy(p: Player): String? = null
        override fun create(p: Player, item: String) = ItemStack(Material.PAPER)
        override fun save(p: Player): CompletableFuture<*> = CompletableFuture.completedFuture(null)
    }

    @BeforeEach
    fun setUp() {
        server = MockBukkit.mock()
        plugin = MockBukkit.createMockPlugin()
        world = server.addSimpleWorld("w")
        staff = server.addPlayer("staff").also { it.teleport(Location(world, 0.0, 64.0, 0.0)) }
        other = server.addPlayer("other").also { it.teleport(Location(world, 0.0, 64.0, 0.0)) }
        start()
    }

    @AfterEach fun tearDown() = MockBukkit.unmock()

    private fun start() {
        if (::takedown.isInitialized) takedown.close()
        book = ReturnsBook(dir.toPath().resolve("returns.log"), { if (diskFull) throw java.util.concurrent.RejectedExecutionException("full"); it.run(); meanwhile() }) { throw AssertionError(it) }
        val source = object : TakedownSource {
            override fun name() = "Christmas lights"
            override fun loaded() = all.toList()
            override fun count(things: Collection<TakedownThing>) = "${things.size} bulbs"
            override fun note(things: Collection<TakedownThing>): String? = null
        }
        takedown = Takedown(plugin, File(dir, "orders.txt"), "/x", source, Returns(plugin, book, NoWorld), { clock })
    }

    private fun run(who: CommandSender, vararg args: String) = takedown.run(who, args.toList())
    private fun ticks(n: Int = 200) = repeat(n) { takedown.tick() }
    private fun said(p: PlayerMock = staff): String = generateSequence { p.nextComponentMessage() }.joinToString("\n") { PlainTextComponentSerializer.plainText().serialize(it) }
    private fun up() = all.filter { it.up }.map { it.id }

    @Test
    fun `it counts, and nothing happens before the confirm`() {
        bulb("a", 1.0); bulb("b", 200.0); bulb("c", 2.0, owner = null)
        run(staff, "10")
        ticks()
        assertEquals(listOf("a", "b", "c"), up())
        val told = said()
        assertTrue("within 10 blocks of here, loaded now: 1 bulbs." in told, told)
        assertTrue("1 more have no known owner. They stay." in told, told)
        run(staff, "confirm"); ticks()
        assertEquals(listOf("b", "c"), up())
        assertEquals(mapOf("bulb" to 1), book.owed("ann"))
        assertTrue("Done: 1 taken down. 1 with no known owner stay." in said())
    }

    @Test
    fun `the confirm is for who asked, once, and for a minute`() {
        bulb("a", 1.0)
        run(staff, "all")
        run(other, "confirm"); run(server.consoleSender, "confirm"); ticks()
        assertEquals(listOf("a"), up())
        clock += Takedown.CONFIRM_MS + 1
        run(staff, "confirm"); ticks()
        assertEquals(listOf("a"), up())
        run(staff, "all"); run(staff, "confirm"); ticks()
        assertTrue(up().isEmpty())
        bulb("b", 1.0)
        run(staff, "confirm"); ticks()
        assertEquals(listOf("b"), up())
    }

    @Test
    fun `what's added to a string after the count stays`() {
        bulb("a", 1.0, "s1")
        run(staff, "10")
        bulb("b", 2.0, "s1", at = clock + 1)
        run(staff, "confirm"); ticks()
        assertEquals(listOf("b"), up())
        takedown.arrived(bulb("c", 3.0, "s1", at = clock + 1)); takedown.arrived(bulb("d", 40.0, "s1")); ticks()
        assertEquals(listOf("b", "c"), up())
    }

    @Test
    fun `the confirm is for what was shown last`() {
        bulb("a", 1.0); bulb("b", 200.0)
        run(staff, "all"); run(staff, "10"); run(staff, "confirm"); ticks()
        assertEquals(listOf("b"), up())
    }

    @Test
    fun `a string with one part inside comes down whole, also the part that loads later`() {
        bulb("a", 9.0, "s1"); bulb("b", 15.0, "s1"); bulb("c", 15.0, "s2")
        run(staff, "10"); run(staff, "confirm"); ticks()
        assertEquals(listOf("c"), up())
        start()   // the order is still there after a restart
        val far = bulb("d", 30.0, "s1")
        takedown.arrived(far); takedown.arrived(all[2]); ticks()
        assertEquals(listOf("c"), up())
        assertEquals(mapOf("bulb" to 3), book.owed("ann"))
    }

    @Test
    fun `what loads later comes down, what's put up later stays`() {
        run(staff, "all"); run(staff, "confirm"); ticks()
        start()
        val old = bulb("old", 500.0); val new = bulb("new", 500.0, at = clock + 5)
        takedown.arrived(old); takedown.arrived(new); ticks()
        assertEquals(listOf("new"), up())
        run(staff, "stop")
        val late = bulb("late", 500.0)
        takedown.arrived(late); ticks()
        assertTrue(late.up)
        takedown.close()
        assertTrue(TakedownOrder.read(File(dir, "orders.txt")).isEmpty())
    }

    @Test
    fun `it goes a few at a time`() {
        repeat(500) { bulb("b$it", 1.0) }
        run(staff, "all"); run(staff, "confirm")
        var most = 0
        while (up().isNotEmpty()) { val was = up().size; takedown.tick(); most = maxOf(most, was - up().size) }
        assertEquals(Takedown.AT_ONCE, most)
        assertEquals(500, book.things())
    }

    @Test
    fun `one that's taken by hand meanwhile isn't owed too`() {
        val a = bulb("a", 1.0); val b = bulb("b", 1.0); val c = bulb("c", 1.0)
        meanwhile = { a.up = false; c.extra = 1 }
        run(staff, "all"); run(staff, "confirm"); ticks()
        assertFalse(b.up)
        assertFalse(book.settled("a"))
        assertEquals(mapOf("bulb" to 3), book.owed("ann"), "b, and c with what was added to it")
        meanwhile = {}
        start()
        assertEquals(mapOf("bulb" to 3), book.owed("ann"))
    }

    @Test
    fun `one that isn't all loaded waits till it is`() {
        val a = bulb("a", 1.0).apply { whole = false }
        run(staff, "all"); run(staff, "confirm"); ticks()
        assertTrue(a.up)
        assertTrue("1 are only partly loaded" in said())
        a.whole = true
        ticks()
        assertFalse(a.up)
    }

    @Test
    fun `when it can't be written down nothing comes down`() {
        bulb("a", 1.0)
        run(staff, "all")
        diskFull = true
        run(staff, "confirm"); ticks()
        assertEquals(listOf("a"), up())
        assertEquals(0, book.things())
        assertTrue("It stopped" in said())
        diskFull = false
        run(staff, "all"); run(staff, "confirm"); ticks()
        assertTrue(up().isEmpty())
        assertEquals(1, book.things())
    }

    @Test
    fun `the console can do everywhere but not around it, and nonsense does nothing`() {
        bulb("a", 1.0)
        for (bad in listOf("10", "-1", "nan", "infinity", "999", "x")) { run(server.consoleSender, bad); run(server.consoleSender, "confirm") }
        for (bad in listOf("-1", "0", "nan", "infinity", "999", "x")) { run(staff, bad); run(staff, "confirm") }
        ticks()
        assertEquals(listOf("a"), up())
        run(server.consoleSender, "all"); run(server.consoleSender, "confirm"); ticks()
        assertTrue(up().isEmpty())
    }
}
