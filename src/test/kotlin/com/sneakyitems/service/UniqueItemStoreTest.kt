package com.sneakyitems.service

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockbukkit.mockbukkit.MockBukkit
import java.nio.file.Files
import java.nio.file.Path

class UniqueItemStoreTest {

  @TempDir lateinit var dir: Path

  @BeforeEach fun setup() { MockBukkit.mock() }

  @AfterEach fun cleanup() = MockBukkit.unmock()

  /** A second link to the old file shows whether a save replaced the file whole or wrote over it in place. */
  private fun assertReplaced(write: (UniqueItemStore) -> Unit) {
    val file = dir.resolve("unique.yml")
    Files.writeString(file, "old")
    val old = Files.createLink(dir.resolve("old.yml"), file)
    val plugin = MockBukkit.createMockPlugin("Consumer")
    val store = UniqueItemStore(plugin, file.toFile(), listOf("clip"))
    write(store)
    assertEquals("old", Files.readString(old))
    val loaded = UniqueItemStore(plugin, file.toFile(), listOf("clip")).apply { load() }
    assertEquals(store.serial("clip"), loaded.serial("clip"))
  }

  @Test fun `a list saved by an older version loads and is saved the same`() {
    val file = dir.resolve("unique.yml")
    val holder = java.util.UUID.randomUUID()
    val old = """
      items:
        clip:
          serial: serial-1
          where: HELD
          holder: $holder
          world: world
          x: 1.5
          y: 64.0
          z: -3.25
          since: 1766000000000
    """.trimIndent() + "\n"
    Files.writeString(file, old)
    val store = UniqueItemStore(MockBukkit.createMockPlugin("Consumer"), file.toFile(), listOf("clip")).apply { load() }
    val state = store.state("clip")
    assertEquals("serial-1", state.serial)
    assertEquals(com.sneakyitems.api.UniqueWhere.HELD, state.where)
    assertEquals(holder, state.holder)
    assertEquals(1766000000000, store.since("clip"))
    store.saveNow()
    assertEquals(old, Files.readString(file))
  }

  @Test fun `saving replaces the file whole`() = assertReplaced {
    it.newSerial("clip")
    MockBukkit.getMock()!!.scheduler.waitAsyncTasksFinished()
  }

  @Test fun `saving at once replaces the file whole`() = assertReplaced {
    it.adopt("clip", "serial-1", com.sneakyitems.api.UniqueWhere.NONE, null)
    MockBukkit.getMock()!!.scheduler.waitAsyncTasksFinished()
    it.saveNow()
  }
}
