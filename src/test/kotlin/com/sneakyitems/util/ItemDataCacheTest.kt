package com.sneakyitems.util

import com.sneakyitems.SneakyItems
import com.sneakyitems.util.magicitems.MagicItems
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit

class ItemDataCacheTest {
    @BeforeEach fun setup() {
        MockBukkit.mock()
        MockBukkit.load(SneakyItems::class.java)
        MagicItems.clearItemStackCache()
    }

    @AfterEach fun cleanup() {
        MagicItems.clearItemStackCache()
        MockBukkit.unmock()
    }

    /** A key that changes with the live stack can't be found again, so the cache could never evict it. */
    @Test fun `changing a stack leaves its cache entry intact`() {
        val stack = ItemStack(Material.STONE, 5)
        val before = stack.clone()
        val data = MagicItems.getMagicItemDataFromItemStack(stack)
        stack.amount = 6
        assertSame(data, MagicItems.getMagicItemDataFromItemStack(before))
    }
}
