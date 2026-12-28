package com.sneakyitems.returns

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

/**
 * Who is owed what for placed things that were taken down. No server needed. One thread uses it; only the writes to
 * [file] run on [io], which has to run them one after another.
 *
 * [file] is a journal that is only ever added to, one event a line, fields apart by tabs:
 * - `C piece owner item amount`: the piece is about to be taken down and is owed
 * - `D piece`: it wasn't taken down after all
 * - `H batch owner bag item amount [item amount ...]`: these are being put into the bag of the character [Batch.bag]
 * - `T batch`: they are in the bag, and the bag is saved
 * - `B batch`: they aren't in it, and are owed again
 *
 * A crash can't lose or double anything: `C` is on disk before a piece goes, so a piece that comes back with an older
 * chunk is one that [settled] knows. `H` is on disk before the bag is touched, and its items are marked with the batch
 * until `T` is on disk, so the bag that comes back tells whether they arrived ([Returns]).
 */
class ReturnsBook(private val file: Path, private val io: Executor, private val problem: (String) -> Unit) {

    /** [bag]: the character whose bag it goes into. For what an account owns that can be any of its characters. */
    class Batch(val id: String, val owner: String, val bag: String, val items: Map<String, Int>)

    /** Written down, but not taken down yet. */
    private val claimed = HashMap<String, Owed>()
    private val paid = HashSet<String>()
    private val owed = HashMap<String, LinkedHashMap<String, Int>>()
    private val handing = LinkedHashMap<String, Batch>()
    /** Everybody who was ever handed something. */
    private val served = HashSet<String>()

    init { load() }

    private fun load() {
        if (!Files.isRegularFile(file)) return
        val text = Files.readString(file)
        // a crash in the middle of a write leaves half a line, whose event didn't count yet
        val whole = text.substring(0, text.lastIndexOf('\n') + 1)
        val claims = LinkedHashMap<String, Owed>()
        val batches = LinkedHashMap<String, Batch>()
        whole.lineSequence().filter { it.isNotEmpty() }.forEach { line ->
            try {
                val f = line.split('\t')
                when (f[0]) {
                    "C" -> claims[f[1]] = Owed(f[1], f[2], f[3], f[4].toInt())
                    "D" -> claims.remove(f[1])
                    "H" -> batches[f[1]] = Batch(f[1], f[2], f[3], f.drop(4).chunked(2).associate { it[0] to it[1].toInt() })
                    "T" -> {
                        val b = requireNotNull(batches.remove(f[1])) { "no such batch" }
                        served += b.owner
                        b.items.forEach { (i, n) -> add(b.owner, i, -n) }
                    }
                    "B" -> batches.remove(f[1])
                    else -> error("unknown event")
                }
            } catch (e: Exception) {
                problem("$file has a line that can't be read (left as it is): $line")
            }
        }
        for (c in claims.values) { paid += c.piece; add(c.owner, c.item, c.amount) }
        for (b in batches.values) { handing[b.id] = b; served += b.owner; b.items.forEach { (i, n) -> add(b.owner, i, -n) } }
    }

    private fun add(owner: String, item: String, n: Int) {
        val mine = owed.getOrPut(owner) { LinkedHashMap() }
        mine.merge(item, n, Int::plus)
        if (mine[item] == 0) mine.remove(item)
        if (mine.isEmpty()) owed.remove(owner)
    }

    // ------------------------------------------------------------------ taking down

    /** Whether [piece] was paid for: it's owed or handed out already, and must not stand in the world any more. */
    fun settled(piece: String): Boolean = piece in paid

    /** Writes [claims] down. Only once that's done may their things go, each followed by [confirm], or by [drop] if it stays. */
    fun claim(claims: Collection<Owed>): CompletableFuture<Void> {
        for (c in claims) require(c.piece !in paid && c.piece !in claimed) { "${c.piece} is claimed already" }
        require(claims.distinctBy { it.piece }.size == claims.size) { "a piece twice" }
        claims.forEach { claimed[it.piece] = it }
        return write(claims.map { "C\t${it.piece}\t${it.owner}\t${it.item}\t${it.amount}" })
    }

    /** The thing is gone from the world: its owner has it to come. */
    fun confirm(piece: String) {
        val c = claimed.remove(piece) ?: return
        paid += piece
        add(c.owner, c.item, c.amount)
    }

    /** It wasn't taken down. */
    fun drop(pieces: Collection<String>): CompletableFuture<Void> =
        write(pieces.filter { claimed.remove(it) != null }.map { "D\t$it" })

    // ------------------------------------------------------------------ handing out

    fun owed(owner: String): Map<String, Int> = owed[owner].orEmpty()
    fun handing(owner: String): Batch? = handing.values.firstOrNull { it.owner == owner }
    fun isHanding(batch: String): Boolean = batch in handing
    fun served(owner: String): Boolean = owner in served
    /** Nobody is owed anything, or ever was handed anything. */
    val untouched: Boolean get() = owed.isEmpty() && served.isEmpty()
    fun owners(): Int = (owed.keys + handing.values.map { it.owner }).size
    fun things(): Int = owed.values.sumOf { it.values.sum() } + handing.values.sumOf { it.items.values.sum() }

    /** [items] of what [owner] is owed go into the batch [id]. The bag may be touched once that's done. */
    fun hand(id: String, owner: String, bag: String, items: Map<String, Int>): CompletableFuture<Void> {
        val mine = owed(owner)
        require(items.isNotEmpty() && items.all { (i, n) -> n > 0 && n <= (mine[i] ?: 0) }) { "more than $owner is owed" }
        handing[id] = Batch(id, owner, bag, items)
        served += owner
        items.forEach { (i, n) -> add(owner, i, -n) }
        return write(listOf("H\t$id\t$owner\t$bag\t" + items.entries.joinToString("\t") { "${it.key}\t${it.value}" }))
    }

    /** Writes down that [batch] is in its owner's saved bag. It's over with [finished], once that's done. */
    fun taken(batch: Batch): CompletableFuture<Void> = write(listOf("T\t${batch.id}"))
    fun finished(batch: Batch) { handing.remove(batch.id) }

    /** [batch] never got into the bag: it's owed again. */
    fun back(batch: Batch): CompletableFuture<Void> {
        if (handing.remove(batch.id) == null) return CompletableFuture.completedFuture(null)
        batch.items.forEach { (i, n) -> add(batch.owner, i, n) }
        return write(listOf("B\t${batch.id}"))
    }

    // ------------------------------------------------------------------ the file

    private fun write(lines: List<String>): CompletableFuture<Void> {
        if (lines.isEmpty()) return CompletableFuture.completedFuture(null)
        val bytes = lines.joinToString("") { it + "\n" }.toByteArray()
        return try {
            CompletableFuture.runAsync({ append(bytes) }, io)
        } catch (e: RejectedExecutionException) {   // the server stops
            CompletableFuture.failedFuture(e)
        }
    }

    /** All of [bytes], on disk, or none of it: what a failed write (a full disk) left is cut off again. */
    private fun append(bytes: ByteArray) {
        file.parent?.let(Files::createDirectories)
        FileChannel.open(file, CREATE, WRITE, READ).use { ch ->
            var end = ch.size()
            // half a line of a crash
            val one = ByteBuffer.allocate(1)
            while (end > 0) {
                one.clear()
                ch.read(one, end - 1)
                if (one.get(0) == '\n'.code.toByte()) break
                end--
            }
            if (end < ch.size()) ch.truncate(end)
            try {
                ch.position(end)
                val buffer = ByteBuffer.wrap(bytes)
                while (buffer.hasRemaining()) ch.write(buffer)
                ch.force(true)
            } catch (e: IOException) {
                runCatching { ch.truncate(end); ch.force(true) }
                throw e
            }
        }
    }
}
