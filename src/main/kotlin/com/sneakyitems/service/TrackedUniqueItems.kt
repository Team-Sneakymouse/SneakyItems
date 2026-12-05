package com.sneakyitems.service

import com.sneakyitems.api.ItemRuleGroup
import com.sneakyitems.api.SneakyItemsAPI
import com.sneakyitems.api.UniqueWhere
import com.sneakyitems.util.ItemParseUtil
import com.sneakyitems.util.magicitems.MagicItemData.MagicItemAttribute
import com.sneakyutils.tracking.TrackedThing
import net.kyori.adventure.text.Component

/**
 * The items of tracked unique rule groups ([com.sneakyitems.api.ItemRules.track]) as SneakyUtils tracked things, for
 * the Dashboard's map: kind `item`, id and type the magic item id. Reads only the groups' stores, the online players
 * and loaded entities, so it is cheap enough for the once-a-second snapshot. Main thread.
 */
internal object TrackedUniqueItems {

  fun things(groups: Collection<ItemRuleGroup>): List<TrackedThing> {
    val out = ArrayList<TrackedThing>()
    for (g in groups) {
      val category = g.rules.track ?: continue
      for (id in g.itemIds) {
        val s = g.state(id)
        out += TrackedThing.builder(category, KIND, id)
            .type(id)
            .label(label(id))
            .state(state(s.where))
            .holder(if (s.where == UniqueWhere.HELD) s.holder else null)
            .place(g.locate(id))
            .since(g.store.since(id))
            .build()
      }
    }
    return out
  }

  /** The tracked state word for [where]. */
  fun state(where: UniqueWhere): String = when (where) {
    UniqueWhere.HELD -> "held"
    UniqueWhere.GROUND -> "ground"
    UniqueWhere.PLACED -> "placed"
    UniqueWhere.NONE -> "gone"
  }

  /** The definition's display name (custom name, else item name) as plain text, or [id] without one. */
  private fun label(id: String): String {
    val data = SneakyItemsAPI.getByInternalName(id)?.magicItemData ?: return id
    val name = data.getAttribute<Component?>(MagicItemAttribute.NAME)
        ?: data.getAttribute<Component?>(MagicItemAttribute.ITEM_NAME)
    return ItemParseUtil.getPlainString(name).trim().ifEmpty { id }
  }

  const val KIND = "item"
}
