package com.sneakyitems.api

import com.sneakyitems.util.magicitems.ColourLayers
import com.sneakyitems.util.magicitems.MagicItemData.MagicItemAttribute
import java.util.Collections
import java.util.EnumSet

/**
 * Extra inputs for [SneakyItemsAPI.registerTemplate]. Fluent and Java-friendly:
 * `new TemplateItemOptions().storeValue("gold", 40).ignoreAttribute(MagicItemAttribute.CUSTOM_MODEL_DATA)`.
 */
class TemplateItemOptions {
    private val permanent = LinkedHashMap<String, String>()
    private val ignored = EnumSet.noneOf(MagicItemAttribute::class.java)
    private val layers = LinkedHashMap<String, Pair<Int, Int>>()

    /**
     * Definition-owned value written as `<namespace>:magicspellpermanentdata_<key>` (the YAML `permanent-data:`
     * keys). Every copy gets the definition's value back when it is rebuilt.
     */
    fun permanentData(key: String, value: String): TemplateItemOptions {
        require(key.isNotBlank()) { "permanent data key is blank" }
        permanent[key] = value
        return this
    }

    /** Shorthand for the `store_value_currency` / `store_value_amount` permanent data pair. */
    fun storeValue(currency: String, amount: Long): TemplateItemOptions =
        permanentData("store_value_currency", currency).permanentData("store_value_amount", amount.toString())

    /**
     * Per-copy attribute: a rebuild keeps the copy's own value (e.g. [MagicItemAttribute.CUSTOM_MODEL_DATA] for
     * paint) instead of the template's. [NEVER_PER_COPY] (AMOUNT, TYPE, MAGIC_ITEM_NAME, PERSISTENT_DATA,
     * PERMANENT_DATA, TAGS) is refused: the updater handles those itself (amount and PDC always stay per copy,
     * permanent data and tags always come from the definition).
     */
    fun ignoreAttribute(attribute: MagicItemAttribute): TemplateItemOptions {
        require(attribute !in NEVER_PER_COPY) { "$attribute can't be a per-copy attribute" }
        ignored.add(attribute)
        return this
    }

    /**
     * A tint players may recolour, as an entry of the YAML's `colour-layers:` with `tint: custom-model-data`: entry [index]
     * of the item's `custom_model_data` colours, called [name], [defaultRgb] (`0xRRGGBB`) until somebody picks another. The
     * default is written onto the template.
     */
    fun colourLayer(name: String, index: Int, defaultRgb: Int): TemplateItemOptions {
        require(name.isNotBlank() && name !in layers) { "a colour layer needs a name of its own, not '$name'" }
        require(index in 0..ColourLayers.MAX_INDEX && layers.values.none { it.first == index }) { "custom_model_data colour $index is taken or out of range" }
        layers[name] = index to (defaultRgb and 0xFFFFFF)
        return this
    }

    internal val colourLayers: List<ColourLayers.Layer>
        get() = layers.map { (name, at) -> ColourLayers.Layer(name, ColourLayers.Tint.CUSTOM_MODEL_DATA, at.first) }

    internal val layerDefaults: List<Int> get() = layers.values.map { it.second }

    val permanentData: Map<String, String> get() = Collections.unmodifiableMap(LinkedHashMap(permanent))

    val ignoredAttributes: Set<MagicItemAttribute> get() = Collections.unmodifiableSet(EnumSet.copyOf(ignored))

    companion object {
        /** Attributes [ignoreAttribute] refuses. */
        @JvmField
        val NEVER_PER_COPY: Set<MagicItemAttribute> = Collections.unmodifiableSet(
            EnumSet.of(
                MagicItemAttribute.AMOUNT,
                MagicItemAttribute.TYPE,
                MagicItemAttribute.MAGIC_ITEM_NAME,
                MagicItemAttribute.PERSISTENT_DATA,
                MagicItemAttribute.PERMANENT_DATA,
                MagicItemAttribute.TAGS,
            ),
        )
    }
}
