package com.sneakyitems.returns

import org.bukkit.Location

/** One placed thing that comes down as a whole: a light bulb, a tree with all that hangs on it. */
interface TakedownThing {
    /** The same for the same thing, however often it's looked at. */
    fun key(): String
    /** What it's part of (a light string), or null. A part inside a radius takes all of it down. */
    fun group(): String?
    fun location(): Location
    /** When it was put up, epoch milliseconds; 0 when it doesn't say. */
    fun placedAt(): Long
    /** Whether it still stands, and is loaded. */
    fun stands(): Boolean
    /** Whether all of it is loaded. It waits until it is. */
    fun whole(): Boolean
    /** All that goes back, and to whom. Empty when that isn't known: then it stays. */
    fun owed(): List<Owed>
    /** Out of the world, giving nothing. */
    fun remove()
}
