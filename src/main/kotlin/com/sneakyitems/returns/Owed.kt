package com.sneakyitems.returns

/**
 * [amount] of the magic item [item] that goes back to [owner] (a character's UUID, or an account's for what an account
 * owns), for the placed thing [piece]. A piece's id is unique across plugins and worlds (an entity's UUID, say) and is
 * paid for once, ever.
 */
data class Owed(val piece: String, val owner: String, val item: String, val amount: Int) {
    init {
        require(amount > 0) { "amount $amount" }
        for (s in listOf(piece, owner, item)) require(s.isNotEmpty() && s.none { it == '\t' || it == '\n' || it == '\r' }) { "bad field: '$s'" }
    }
}
