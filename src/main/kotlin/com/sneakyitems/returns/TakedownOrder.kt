package com.sneakyitems.returns

import java.io.File

/**
 * What is to come down: everything of its kind that was put up by [at], in [world] within [radius] of the spot, or
 * everywhere when [world] is null. It stands until staff end it, so what isn't loaded comes down when it loads. What's
 * put up later is left alone.
 */
class TakedownOrder(
    val world: String?, val x: Double, val y: Double, val z: Double, val radius: Double, val at: Long, val by: String,
    /** The groups with a part inside the radius: all of them come down, wherever the rest is. */
    val groups: MutableSet<String> = LinkedHashSet(),
) {
    /** Whether a thing at this spot is inside. */
    fun covers(world: String, x: Double, y: Double, z: Double, placedAt: Long): Boolean {
        if (placedAt > at) return false
        if (this.world == null) return true
        val dx = x - this.x; val dy = y - this.y; val dz = z - this.z
        return world == this.world && dx * dx + dy * dy + dz * dz <= radius * radius
    }

    fun line(): String = listOf(world ?: "", x, y, z, radius, at, by, groups.joinToString(",")).joinToString("\t")

    companion object {
        fun parse(line: String): TakedownOrder {
            val f = line.split('\t')
            return TakedownOrder(
                f[0].ifEmpty { null }, f[1].toDouble(), f[2].toDouble(), f[3].toDouble(), f[4].toDouble(), f[5].toLong(), f[6],
                f[7].split(',').filterTo(LinkedHashSet()) { it.isNotEmpty() },
            )
        }

        fun read(file: File): List<TakedownOrder> = if (file.isFile) file.readLines().filter { it.isNotBlank() }.map(::parse) else emptyList()
    }
}
