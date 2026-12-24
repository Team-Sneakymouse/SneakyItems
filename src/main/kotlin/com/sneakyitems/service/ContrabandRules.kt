package com.sneakyitems.service

import org.bukkit.NamespacedKey

/** The rules of `contraband.txt`, read from the jar. The file explains its lines. */
class ContrabandRules private constructor(
    private val ids: Set<String>,
    private val prefixes: List<String>,
    /** A stack that carries one of these is contraband, whatever it is. */
    val keys: List<NamespacedKey>,
    /** Where plugins pack items inside an item. */
    val contents: List<NamespacedKey>,
) {
    fun lists(itemId: String): Boolean = itemId in ids || prefixes.any(itemId::startsWith)

    companion object {
        fun parse(lines: Sequence<String>): ContrabandRules {
            val ids = HashSet<String>()
            val prefixes = ArrayList<String>()
            val keys = ArrayList<NamespacedKey>()
            val contents = ArrayList<NamespacedKey>()
            for (raw in lines) {
                val line = raw.substringBefore('#').trim()
                if (line.isEmpty()) continue
                val (kind, value) = line.split(Regex("\\s+"), 2).also { require(it.size == 2) { "contraband.txt: '$line'" } }
                when (kind) {
                    "item" -> if (value.endsWith('*')) prefixes += value.dropLast(1) else ids += value
                    "key" -> keys += key(value)
                    "contents" -> contents += key(value)
                    else -> error("contraband.txt: unknown rule '$kind'")
                }
            }
            require(prefixes.none { it.length < 6 }) { "contraband.txt: a prefix is too short" }
            return ContrabandRules(ids, prefixes, keys, contents)
        }

        private fun key(text: String) = requireNotNull(NamespacedKey.fromString(text)) { "contraband.txt: '$text' is not a key" }

        val BUILT_IN: ContrabandRules by lazy {
            checkNotNull(ContrabandRules::class.java.getResourceAsStream("/contraband.txt")) { "contraband.txt is not in the jar" }
                .bufferedReader(Charsets.UTF_8).useLines(::parse)
        }
    }
}
