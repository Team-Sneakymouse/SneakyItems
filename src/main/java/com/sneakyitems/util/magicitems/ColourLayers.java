package com.sneakyitems.util.magicitems;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import org.bukkit.Color;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.CustomModelDataComponent;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.Nullable;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.DyedItemColor;

import com.sneakyitems.platform.SneakyItemsPlatform;

import static com.sneakyitems.util.magicitems.MagicItemData.MagicItemAttribute.CUSTOM_MODEL_DATA;

/**
 * Colour layers: named tints of a magic item that players can recolour (the {@code colour-layers:} definition key).
 * <p>
 * A layer tints either the item's {@code dyed_color} component (the pack's {@code minecraft:dye} tint source; at
 * most one such layer) or one entry of the {@code custom_model_data} component's {@code colors} list (the pack's
 * {@code minecraft:custom_model_data} tint source with that index).
 * <p>
 * The colour players see is the component on the stack. The colours a player chose are also kept by layer name in
 * {@link #CHOSEN_KEY}, so a rebuild from the definition ({@link MagicItemUpdater#updateItem}) puts them back on
 * whatever target the layer has now. Colours of layers the definition no longer declares stay in that list unused,
 * so a layer that comes back (a definition typo fixed, say) gets its colour back.
 * <p>
 * A layer's default is the definition's own colour on that target (its {@code dyed_color}, or the
 * {@code custom-model-data} {@code colors} entry); without one it is white ({@link #DEFAULT_RGB}, a tinted texture
 * as drawn). The defaults are written onto the definition's stack, so every copy carries a colour on every layer and
 * the pack's tint-source {@code default} is never what decides the look.
 */
public final class ColourLayers {

	public static final String CONFIG_KEY = "colour-layers";
	/** White: a tinted greyscale texture shows as drawn. */
	public static final int DEFAULT_RGB = 0xFFFFFF;
	/** Highest {@code custom_model_data} colour index a layer may use (a typo can't pad thousands of colours). */
	public static final int MAX_INDEX = 63;
	/** The colours players chose, one {@code rrggbb:Layer name} string per layer. */
	public static final NamespacedKey CHOSEN_KEY = new NamespacedKey("sneakyitems", "colour_layers");

	public enum Tint {
		/** The {@code dyed_color} component. */
		DYE,
		/** One entry of the {@code custom_model_data} component's {@code colors}. */
		CUSTOM_MODEL_DATA
	}

	/** A declared layer; {@code index} is the {@code colors} index, -1 for {@link Tint#DYE}. */
	public record Layer(String name, Tint tint, int index) {
	}

	private ColourLayers() {
	}

	// --- definition parsing (no Bukkit state) ---

	/**
	 * Parses a {@code colour-layers:} list: each entry a map with {@code name}, {@code tint} ({@code dye} or
	 * {@code custom-model-data}) and, for {@code custom-model-data}, {@code index}. Invalid entries are reported to
	 * {@code warn} and skipped; the rest keep their order.
	 */
	public static List<Layer> parse(@Nullable Object raw, String itemName, Consumer<String> warn) {
		List<Layer> layers = new ArrayList<>();
		if (raw == null) return layers;
		if (!(raw instanceof List<?> entries)) {
			warn.accept(prefix(itemName) + CONFIG_KEY + " must be a list; no colour layers.");
			return layers;
		}

		Set<String> names = new HashSet<>();
		Set<Integer> indices = new HashSet<>();
		boolean dye = false;
		for (int i = 0; i < entries.size(); i++) {
			String where = prefix(itemName) + "colour layer " + (i + 1);
			Map<?, ?> entry = asMap(entries.get(i));
			if (entry == null) {
				warn.accept(where + " is not a map (name, tint, index); skipped.");
				continue;
			}

			Object nameValue = entry.get("name");
			String name = nameValue == null ? "" : String.valueOf(nameValue).trim();
			if (name.isEmpty()) {
				warn.accept(where + " has no name; skipped.");
				continue;
			}
			where += " '" + name + "'";
			if (names.contains(name)) {
				warn.accept(where + " repeats a name; skipped.");
				continue;
			}

			Tint tint = parseTint(entry.get("tint"));
			if (tint == null) {
				warn.accept(where + " has tint '" + entry.get("tint") + "' (use dye or custom-model-data); skipped.");
				continue;
			}

			int index = -1;
			if (tint == Tint.DYE) {
				if (dye) {
					warn.accept(where + ": an item has one dyed_color, already used by another layer; skipped.");
					continue;
				}
				dye = true;
			} else {
				Integer parsed = parseIndex(entry.get("index"));
				if (parsed == null || parsed < 0 || parsed > MAX_INDEX) {
					warn.accept(where + " needs an index from 0 to " + MAX_INDEX + " (got '" + entry.get("index")
						+ "'); skipped.");
					continue;
				}
				if (!indices.add(parsed)) {
					warn.accept(where + " uses custom-model-data index " + parsed + " of another layer; skipped.");
					continue;
				}
				index = parsed;
			}

			names.add(name);
			layers.add(new Layer(name, tint, index));
		}
		return layers;
	}

	private static String prefix(String itemName) {
		return "Magic item '" + itemName + "': ";
	}

	private static Map<?, ?> asMap(Object entry) {
		if (entry instanceof Map<?, ?> map) return map;
		if (entry instanceof ConfigurationSection section) return section.getValues(false);
		return null;
	}

	private static Tint parseTint(Object value) {
		if (value == null) return null;
		return switch (String.valueOf(value).trim().toLowerCase(Locale.ROOT)) {
			case "dye" -> Tint.DYE;
			case "custom-model-data", "custom_model_data" -> Tint.CUSTOM_MODEL_DATA;
			default -> null;
		};
	}

	private static Integer parseIndex(Object value) {
		if (value instanceof Number number) {
			double d = number.doubleValue();
			return d == Math.rint(d) && Math.abs(d) <= Integer.MAX_VALUE ? (int) d : null;
		}
		if (value instanceof String string) {
			try {
				return Integer.parseInt(string.trim());
			} catch (NumberFormatException e) {
				return null;
			}
		}
		return null;
	}

	static boolean hasDyeLayer(List<Layer> layers) {
		for (Layer layer : layers)
			if (layer.tint() == Tint.DYE) return true;
		return false;
	}

	/**
	 * True when two {@code custom_model_data} values are equal apart from the {@code colors} entries a layer owns (a
	 * player's colour there is per copy). Floats, strings, flags and the other colours must be equal; an entry missing
	 * on one side only matches one missing on the other.
	 */
	static boolean sameExceptLayers(@Nullable CustomModelDataValues a, @Nullable CustomModelDataValues b,
			List<Layer> layers) {
		if (a == null || b == null) return a == b;
		Set<Integer> owned = new HashSet<>();
		for (Layer layer : layers)
			if (layer.tint() == Tint.CUSTOM_MODEL_DATA) owned.add(layer.index());
		if (owned.isEmpty()) return a.equals(b);
		if (!a.getFloats().equals(b.getFloats()) || !a.getStrings().equals(b.getStrings())
				|| !a.getFlags().equals(b.getFlags()))
			return false;
		List<Color> colorsA = a.getColors();
		List<Color> colorsB = b.getColors();
		for (int i = 0; i < Math.max(colorsA.size(), colorsB.size()); i++) {
			if (owned.contains(i)) continue;
			Color colorA = i < colorsA.size() ? colorsA.get(i) : null;
			Color colorB = i < colorsB.size() ? colorsB.get(i) : null;
			if (!java.util.Objects.equals(colorA, colorB)) return false;
		}
		return true;
	}

	/** The chosen colours as stored: {@code rrggbb:Layer name}, in order. Malformed entries are dropped. */
	static Map<String, Integer> decodeChosen(@Nullable List<String> entries) {
		Map<String, Integer> chosen = new LinkedHashMap<>();
		if (entries == null) return chosen;
		for (String entry : entries) {
			if (entry == null || entry.length() < 8 || entry.charAt(6) != ':') continue;
			try {
				chosen.put(entry.substring(7), Integer.parseInt(entry.substring(0, 6), 16));
			} catch (NumberFormatException ignored) {
			}
		}
		return chosen;
	}

	/** Sorted by name, so copies coloured alike carry the same record (and stack) whatever order it was set in. */
	static List<String> encodeChosen(Map<String, Integer> chosen) {
		List<String> entries = new ArrayList<>(chosen.size());
		for (Map.Entry<String, Integer> entry : new java.util.TreeMap<>(chosen).entrySet())
			entries.add(String.format("%06x:%s", entry.getValue() & 0xFFFFFF, entry.getKey()));
		return entries;
	}

	// --- definitions ---

	/**
	 * Reads {@code colour-layers:} from a definition section onto {@code data} and writes the layers' defaults onto
	 * the definition's {@code item} (see {@link #applyDefaults}).
	 */
	static void load(ConfigurationSection section, ItemStack item, MagicItemData data) {
		if (!section.contains(CONFIG_KEY)) return;
		data.setColourLayers(parse(section.get(CONFIG_KEY), section.getName(), SneakyItemsPlatform::error));
		applyDefaults(item, data);
	}

	/** Writes each layer's default ({@code rgbs}, in the same order) onto a definition's {@code item}. */
	public static void writeDefaults(ItemStack item, List<Layer> layers, List<Integer> rgbs) {
		for (int i = 0; i < layers.size(); i++) write(item, layers.get(i), rgbs.get(i), null);
	}

	/**
	 * Gives every layer of {@code data} a colour on the definition's {@code item}: layers without one get white (and
	 * lower {@code colors} indices the definition left empty too). The definition's custom model data attribute is
	 * refreshed from the stack, so fresh copies still match it.
	 */
	static void applyDefaults(ItemStack item, MagicItemData data) {
		if (item == null || !data.hasColourLayers()) return;
		boolean customModelData = false;
		for (Layer layer : data.getColourLayers()) {
			if (layer.tint() == Tint.CUSTOM_MODEL_DATA) customModelData = true;
			if (read(item, layer) == null) write(item, layer, DEFAULT_RGB, null);
		}
		if (!customModelData) return;
		CustomModelDataValues values = CustomModelDataValues.fromMeta(item.getItemMeta());
		if (values != null) data.setAttribute(CUSTOM_MODEL_DATA, values);
	}

	// --- stacks ---

	/** The colour on {@code layer}'s target of {@code stack}, or null when the stack has none there. */
	static @Nullable Integer read(ItemStack stack, Layer layer) {
		if (layer.tint() == Tint.DYE) {
			DyedItemColor dyed = stack.getData(DataComponentTypes.DYED_COLOR);
			return dyed == null ? null : dyed.color().asRGB();
		}
		ItemMeta meta = stack.getItemMeta();
		if (meta == null) return null;
		List<Color> colors = meta.getCustomModelDataComponent().getColors();
		return layer.index() < colors.size() ? colors.get(layer.index()).asRGB() : null;
	}

	/** {@code layer}'s colour on {@code stack}, else the definition's, else white. */
	public static int colourOf(ItemStack stack, Layer layer, @Nullable ItemStack definition) {
		Integer rgb = read(stack, layer);
		if (rgb != null) return rgb;
		return defaultOf(definition, layer);
	}

	private static int defaultOf(@Nullable ItemStack definition, Layer layer) {
		Integer rgb = definition == null ? null : read(definition, layer);
		return rgb == null ? DEFAULT_RGB : rgb;
	}

	/** The definition's {@code custom_model_data} colour at {@code index}, else white. */
	private static int defaultColourAt(@Nullable ItemStack definition, int index) {
		ItemMeta meta = definition == null ? null : definition.getItemMeta();
		if (meta == null) return DEFAULT_RGB;
		List<Color> colors = meta.getCustomModelDataComponent().getColors();
		return index < colors.size() ? colors.get(index).asRGB() : DEFAULT_RGB;
	}

	/**
	 * Puts {@code rgb} on {@code layer}'s target. Lower {@code colors} indices the stack lacks are filled from
	 * {@code definition} (white without one), so other layers keep their look.
	 */
	static void write(ItemStack stack, Layer layer, int rgb, @Nullable ItemStack definition) {
		Color color = Color.fromRGB(rgb & 0xFFFFFF);
		if (layer.tint() == Tint.DYE) {
			stack.setData(DataComponentTypes.DYED_COLOR, DyedItemColor.dyedItemColor(color));
			return;
		}
		stack.editMeta(meta -> {
			CustomModelDataComponent component = meta.getCustomModelDataComponent();
			List<Color> colors = new ArrayList<>(component.getColors());
			while (colors.size() <= layer.index())
				colors.add(Color.fromRGB(defaultColourAt(definition, colors.size())));
			colors.set(layer.index(), color);
			component.setColors(colors);
			meta.setCustomModelDataComponent(component);
		});
	}

	/** The colours a player chose for {@code stack}, by layer name (layers no longer declared included). */
	static Map<String, Integer> chosen(ItemStack stack) {
		ItemMeta meta = stack.getItemMeta();
		if (meta == null) return new LinkedHashMap<>();
		return decodeChosen(meta.getPersistentDataContainer().get(CHOSEN_KEY, PersistentDataType.LIST.strings()));
	}

	/**
	 * Sets layer {@code position} (0-based, in definition order) of {@code stack} to {@code rgb} (its low 24 bits) and
	 * remembers it as the player's choice. False when the definition has no such layer.
	 */
	public static boolean set(ItemStack stack, MagicItem definition, int position, int rgb) {
		List<Layer> layers = definition.getMagicItemData().getColourLayers();
		if (position < 0 || position >= layers.size()) return false;
		Layer layer = layers.get(position);
		int colour = rgb & 0xFFFFFF;
		write(stack, layer, colour, definition.getItemStack());

		Map<String, Integer> chosen = chosen(stack);
		chosen.put(layer.name(), colour);
		List<String> encoded = encodeChosen(chosen);
		stack.editMeta(meta -> meta.getPersistentDataContainer().set(CHOSEN_KEY, PersistentDataType.LIST.strings(), encoded));
		return true;
	}

	/**
	 * Gives layer {@code position} of {@code stack} the definition's own colour back and forgets the player's choice, so
	 * the copy is like a fresh one again. False when the definition has no such layer.
	 */
	public static boolean reset(ItemStack stack, MagicItem definition, int position) {
		List<Layer> layers = definition.getMagicItemData().getColourLayers();
		if (position < 0 || position >= layers.size()) return false;
		Layer layer = layers.get(position);
		write(stack, layer, defaultOf(definition.getItemStack(), layer), definition.getItemStack());
		Map<String, Integer> chosen = chosen(stack);
		if (chosen.remove(layer.name()) == null) return true;
		List<String> encoded = encodeChosen(chosen);
		stack.editMeta(meta -> {
			if (encoded.isEmpty()) meta.getPersistentDataContainer().remove(CHOSEN_KEY);
			else meta.getPersistentDataContainer().set(CHOSEN_KEY, PersistentDataType.LIST.strings(), encoded);
		});
		return true;
	}

	// --- the updater ---

	/**
	 * True when every layer of {@code definition} shows on {@code stack} what {@link #restore} would put there: the
	 * player's chosen colour, else the definition's. Matching ignores layer colours, so the updater asks this too: a
	 * copy that doesn't (a layer came back, a default changed) is rebuilt even when the rest still matches.
	 */
	static boolean showsExpectedColours(ItemStack stack, MagicItemData definition, @Nullable ItemStack definitionStack) {
		if (stack == null || definition == null || !definition.hasColourLayers()) return true;
		Map<String, Integer> chosen = chosen(stack);
		for (Layer layer : definition.getColourLayers()) {
			Integer expected = chosen.get(layer.name());
			if (expected == null) expected = defaultOf(definitionStack, layer);
			if (!expected.equals(read(stack, layer))) return false;
		}
		return true;
	}

	/**
	 * After a rebuild from {@code definition}: puts the player's chosen colours (carried over in the PDC) back on the
	 * layers that still exist, and fills any layer the rebuilt stack has no colour for with the definition's default.
	 */
	static void restore(ItemStack rebuilt, MagicItemData definition, @Nullable ItemStack definitionStack) {
		if (rebuilt == null || definition == null || !definition.hasColourLayers()) return;
		Map<String, Integer> chosen = chosen(rebuilt);
		for (Layer layer : definition.getColourLayers()) {
			Integer rgb = chosen.get(layer.name());
			if (rgb == null) {
				if (read(rebuilt, layer) != null) continue;
				rgb = defaultOf(definitionStack, layer);
			}
			write(rebuilt, layer, rgb, definitionStack);
		}
	}
}
