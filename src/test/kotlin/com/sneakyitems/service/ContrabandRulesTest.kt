package com.sneakyitems.service

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ContrabandRulesTest {
    @Test fun `ids match whole, prefixes match every finish`() {
        val rules = ContrabandRules.parse(sequenceOf("# note", "", "item item-dynamite  # boom", "item item-irondagger*", "key a:b", "contents c:d"))
        assertTrue(rules.lists("item-dynamite"))
        assertFalse(rules.lists("item-dynamitehelmet"))
        assertTrue(rules.lists("item-irondagger") && rules.lists("item-irondagger-ocean"))
        assertEquals(listOf("a:b"), rules.keys.map { it.toString() })
        assertEquals(listOf("c:d"), rules.contents.map { it.toString() })
    }

    @Test fun `a line that isn't a rule is refused`() {
        for (bad in listOf("item", "thing item-x", "key not a key", "item *")) {
            assertThrows(RuntimeException::class.java, { ContrabandRules.parse(sequenceOf(bad)) }, bad)
        }
    }

    @Test fun `the shipped rules`() {
        val rules = ContrabandRules.BUILT_IN
        for (id in listOf("item-dragondust", "item-swammiex", "item-stolengoldbar", "item-sneakycrime-lockpick", "item-sneakyvices-scale",
            "item-thedeep-cheesy", "item-knifecase-golden")) assertTrue(rules.lists(id), id)
        // tools, legal vices, cigarettes, and what waits for Rob's answer
        for (id in listOf("item-sneakydrugs-lighter-gold", "item-cigarette", "item-sneakyvices-fumewick", "item-sneakyvices-sniffer", "item-crowbar",
            "item-sneakycrime-forensics-kit", "item-graffiti-spraycan-red", "item-chocolate")) assertFalse(rules.lists(id), id)
        assertTrue(rules.keys.any { it.toString() == "sneakydrugs:weed_data" })
    }
}
