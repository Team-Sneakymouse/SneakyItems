package com.sneakyitems.api;

import org.jetbrains.annotations.NotNull;

/**
 * One colour layer of a magic item stack, as {@link SneakyItemsAPI#colourLayers} reports it.
 *
 * @param name     the layer's display name from the definition (e.g. "Barrel")
 * @param position the layer's place in the definition's {@code colour-layers:} list, from 0; pass it to
 *                 {@link SneakyItemsAPI#setColour}
 * @param rgb      the colour the stack shows on the layer now, {@code 0xRRGGBB}
 */
public record ColourLayer(@NotNull String name, int position, int rgb) {
}
