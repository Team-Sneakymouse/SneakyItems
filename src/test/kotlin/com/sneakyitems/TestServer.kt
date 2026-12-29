package com.sneakyitems

import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock

/** For tests in which other plugins disable: MockBukkit has no `isStopping`, which SneakyItems asks then. */
object TestServer {
    @JvmStatic
    @JvmOverloads
    fun mock(stopping: Boolean = false): ServerMock = MockBukkit.mock(object : ServerMock() {
        override fun isStopping() = stopping
    })
}
