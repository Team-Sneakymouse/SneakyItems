package com.sneakyitems.returns

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class ReturnsBookTest {
    @TempDir lateinit var dir: Path
    private val problems = ArrayList<String>()
    private val file get() = dir.resolve("data/returns.log")
    private fun open() = ReturnsBook(file, { it.run() }, problems::add)

    private fun ReturnsBook.take(vararg o: Owed) { claim(o.toList()).join(); o.forEach { confirm(it.piece) } }

    @Test
    fun `what was taken down is owed once, also after restarts`() {
        open().take(Owed("p1", "ann", "bulb", 1), Owed("p2", "ann", "bulb", 1), Owed("p3", "bob", "plug", 1))
        repeat(2) {
            val b = open()
            assertEquals(mapOf("bulb" to 2), b.owed("ann"))
            assertEquals(mapOf("plug" to 1), b.owed("bob"))
            assertTrue(b.settled("p1"))
            assertFalse(b.settled("p4"))
            assertEquals(2, b.owners())
            assertEquals(3, b.things())
            assertThrows(IllegalArgumentException::class.java) { b.claim(listOf(Owed("p1", "ann", "bulb", 1))) }
        }
    }

    @Test
    fun `nothing is owed before the thing is gone, or when it stays`() {
        val b = open()
        b.claim(listOf(Owed("p1", "ann", "bulb", 1))).join()
        assertTrue(b.owed("ann").isEmpty())
        assertFalse(b.settled("p1"))
        b.drop(listOf("p1")).join()
        assertTrue(open().owed("ann").isEmpty())
        // and it can come down later
        b.take(Owed("p1", "ann", "bulb", 1))
        assertEquals(mapOf("bulb" to 1), open().owed("ann"))
    }

    @Test
    fun `a crash between writing down and taking down pays, and settles the piece`() {
        open().claim(listOf(Owed("p1", "ann", "bulb", 1))).join()
        val b = open()
        assertEquals(mapOf("bulb" to 1), b.owed("ann"))
        assertTrue(b.settled("p1"))
    }

    @Test
    fun `a batch is owed no more while it's handed out, and comes back only when it didn't arrive`() {
        val b = open()
        b.take(Owed("p1", "ann", "bulb", 5))
        b.hand("h1", "ann", "ann", mapOf("bulb" to 3)).join()
        assertEquals(mapOf("bulb" to 2), b.owed("ann"))
        assertThrows(IllegalArgumentException::class.java) { b.hand("h2", "ann", "ann", mapOf("bulb" to 3)) }

        val crashed = open()
        assertEquals("h1", crashed.handing("ann")!!.id)
        assertEquals(mapOf("bulb" to 2), crashed.owed("ann"))
        crashed.back(crashed.handing("ann")!!).join()
        assertEquals(mapOf("bulb" to 5), crashed.owed("ann"))
        assertEquals(mapOf("bulb" to 5), open().owed("ann"))

        crashed.hand("h3", "ann", "ann", mapOf("bulb" to 5)).join()
        crashed.taken(crashed.handing("ann")!!).join()
        val after = open()
        assertTrue(after.owed("ann").isEmpty())
        assertNull(after.handing("ann"))
        assertTrue(after.served("ann"))
        assertEquals(0, after.things())
    }

    @Test
    fun `half a line of a crash doesn't count and doesn't spoil the next one`() {
        open().take(Owed("p1", "ann", "bulb", 1))
        Files.writeString(file, Files.readString(file) + "C\tp2\tann\tbul")
        val b = open()
        assertEquals(mapOf("bulb" to 1), b.owed("ann"))
        b.take(Owed("p3", "ann", "plug", 1))
        assertEquals(mapOf("bulb" to 1, "plug" to 1), open().owed("ann"))
        assertTrue(problems.isEmpty(), "$problems")
    }

    @Test
    fun `a line that can't be read is told and skipped`() {
        Files.createDirectories(file.parent)
        Files.writeString(file, "C\tp1\tann\tbulb\t1\nwhat\nC\tp2\tann\tbulb\tx\nC\tp3\tann\tbulb\t1\n")
        assertEquals(mapOf("bulb" to 2), open().owed("ann"))
        assertEquals(2, problems.size)
    }

    @Test
    fun `a write that fails says so`() {
        Files.createDirectories(file)   // a folder where the file should be
        val b = open()
        val claim = b.claim(listOf(Owed("p1", "ann", "bulb", 1)))
        assertNotNull(assertThrows(Exception::class.java) { claim.join() })
    }
}
