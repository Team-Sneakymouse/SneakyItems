package com.sneakyitems.returns

/** A plugin's placed things of one kind that staff can take down in bulk with a [Takedown]. Server thread only. */
interface TakedownSource {
    /** What they're called: "Christmas lights". */
    fun name(): String
    /** All that are loaded. */
    fun loaded(): Collection<TakedownThing>
    /** [things], counted for staff: "12 plugs and 340 bulbs". */
    fun count(things: Collection<TakedownThing>): String
    /** One more line for staff about [things], or null. */
    fun note(things: Collection<TakedownThing>): String?
}
