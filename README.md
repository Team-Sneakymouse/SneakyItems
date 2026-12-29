# SneakyItems

Paper plugin that owns the LoM **magic item** platform: definition registry, YAML/stack parsing, PDC stamping,
inventory updater, legacy ItemTag mappings, and soulbound/expiration enforcement. Other plugins (notably
**MagicSpells**) register definitions via the public API without embedding item parsers.

**Legendary items:** the generic behaviours they need (one per player, no chests, never lost, unique copies, set
down on blocks) are [item rules](#item-rules); the items themselves live in their own plugins (SneakyLegendarys).

## API (for consumers)

| Entry | Purpose |
|-------|---------|
| `com.sneakyitems.api.SneakyItemsAPI` | Register/clear defs, resolve items, match stacks, menu-inventory skip hook |
| `SneakyItemsAPI.registerMagicItemsFile` | MagicsSpells-style YAML (`magic-items:` wrapper or flat keys) |
| `com.sneakyitems.api.MagicItemRegistry` | Owner-scoped registration with global internal-name uniqueness |
| `com.sneakyitems.util.magicitems.MagicItems` | Parser/match/create (MagicSpells-compatible behavior) |
| `com.sneakyitems.util.items.ItemBehaviors` | Soulbound + expiration apply/update (PDC keys stay `magicspells:*`) |
| `com.sneakyitems.events.ItemExpireEvent` | Fired before inventory removal of an expired stack |
| `com.sneakyitems.events.SneakyItemsLoadedEvent` | Fired after SneakyItems reload (MagicSpells can refresh stacks) |
| `com.sneakyitems.events.SneakyItemsDefinitionsChangedEvent` | Fired once a burst of registrations settles, with the added/changed/removed names |
| `com.sneakyitems.events.MagicItemClickEvent` | Left/right click with a magic item; see [Magic item clicks](#magic-item-clicks) |
| `com.sneakyitems.events.MagicItemSwingEvent` | Raw main-hand arm swing with a magic item |
| `SneakyItemsAPI.registerTemplate`, `TemplateItemOptions` | Register an exact clone of another plugin's built item (e.g. CraftEngine); see [Items built by another plugin](#items-built-by-another-plugin) |
| `SneakyItemsAPI.registerLegacyKey` / `registerLegacyPattern` | Migrate copies made before an item was a magic item; see [Migrating existing items](#migrating-existing-items) |
| `SneakyItemsAPI.keyOf` / `isItem` / `inMainHand` / `inOffHand` / `inEitherHand` / `onHotbar` / `inInventory` / `wearing` / `findSlots` / `count` | Find a magic item by internal name on a stack or player |
| `SneakyItemsAPI.carriedCount` / `carries` / `carriedIds` / `refreshCarried`, `com.sneakyitems.events.CarriedItemChangeEvent` | Live index of the magic items a player carries; see [Carried items](#carried-items) |
| `SneakyItemsAPI.registerCarriedSource` / `invalidateCarried` | Count items held outside the inventory (an equipment page) as carried; see [Carried items](#carried-items) |
| `SneakyItemsAPI.whileCarrying` / `whileHolding`, `com.sneakyitems.api.ItemWatch` / `HeldSlot` | SneakyUtils per-player timer for just the players carrying or holding an item; see [Timers while carrying or holding](#timers-while-carrying-or-holding) |
| `WatchMembership` (the `whileCarrying` / `whileHolding` overloads that take one) | `entered` / `left` callbacks when a player joins or leaves a watch's timer |
| `SneakyItemsAPI.colourLayers` / `setColour` / `resetColour` / `isColourable`, `com.sneakyitems.api.ColourLayer` | Read and set the player-colourable tints a definition declares; see [Colour layers](#colour-layers) |
| `SneakyItemsAPI.itemRules`, `ItemRules` / `ItemRuleGroup` / `ItemRuleHooks` | Carry limit, no containers, protected on the ground, drop on leave, unique serials, set down on blocks, shown on the Dashboard; see [Item rules](#item-rules) |

Creative soulbound bypass: `sneakyitems.nosoulbound` **and** Creative mode.

## Usage

Run `/sneakyitems reload` in-game or `sneakyitems reload` from the console to re-read `plugins/SneakyItems/config.yml`.
The permission is `sneakyitems.command.reload` (default: operators).

### Item re-checks

SneakyItems re-checks loaded item entities, item displays, the hand and armor slots of other living entities
(mobs, armor stands, player-type Citizens NPCs) and online players itself. Owner plugins don't
need to trigger it. The work goes through one queue, drained a few entries per tick (`item-recheck` in
`config.yml`, default 10 entities and 1 player per tick):

- **Entities load** (`EntitiesLoadEvent`): their item entities, item displays and living entities that wear or
  hold something are queued.
- **Definitions change** (any register/clear, for example `/ms reload`): once no change has arrived for
  `definition-settle-ticks`, the definition versions are compared with the previous settle. Only stacks
  tagged with a changed name are rebuilt. The first full startup re-check includes legacy matching;
  subsequent definition-only re-checks skip it, including inside rebuilt container items. An unchanged
  definition reload queues nothing.
- **Legacy mappings change** (registration/replacement/removal): queue a full legacy-aware re-check.
- **`/sneakyitems reload`** queues everything, including legacy matching.

Coalesced requests retain legacy matching if **any** request requires it. Normal entity loads, item
spawns, joins, character loads, inventory opens and explicit player refreshes retain legacy matching;
this optimization never disables the mapping registry globally.

The queue doesn't drain while definitions are still changing, or before the server starts ticking, so
entities loaded at boot wait until all plugins have registered their items. Item spawns, joins, character
loads and inventory opens are still handled right away.

Legacy tagging skips stacks already tagged with a registered name, and only compares a stack against
mappings with the same item type and model (custom model data or item model).

### Items built by another plugin

`registerFromStack` reads the attributes SneakyItems models from a stack and builds a new one, so anything else
on the stack is lost: CraftEngine's own id (a root `minecraft:custom_data` key, outside Bukkit's PDC) or
unmodelled components. When the item belongs to another plugin, use `registerTemplate`:

```java
ItemStack built = ceItem.buildItemStack();   // CraftEngine's own stack
SneakyItemsAPI.registerTemplate(plugin, "magicspells", "furniture_oak_chair", built,
    new TemplateItemOptions()
        .storeValue("gold", 40)                                  // permanent data, owned by the definition
        .ignoreAttribute(MagicItemAttribute.CUSTOM_MODEL_DATA)); // per copy (paint)
```

- The definition stack is the template cloned, stamped with the name and the permanent data.
- Its version is a hash of that stamped stack's bytes, so any change to the template reaches held copies.
- An outdated copy is always rebuilt from the template (not only when a modelled attribute differs). The copy keeps
  its own PDC keys (except permanent data, name and version), amount, durability and the ignored attributes;
  everything else, root `custom_data` included, comes from the template.
- Don't register such items from YAML with a `components:` string: it is applied after the PDC, and a
  `custom_data` in it replaces the whole `minecraft:custom_data` (the other plugin's id, SneakyItems' own keys and
  the permanent data). Template items must use `registerTemplate`.

### Migrating existing items

Every custom item a player can hold is a magic item. When a plugin turns an item it used to build itself into a
registered definition, copies already in inventories, chests and on the ground still carry only the old identity.
Register a legacy mapping next to the definition and the updater stamps those copies (`magicitem`) the next time it
sees them, then rebuilds them from the definition:

- **Own PDC key** (`registerLegacyKey(owner, key, internalName)`): any stack carrying that key, whatever its value.
  The rebuild keeps the stack's other PDC keys, so per-copy data (an award's winner, a polaroid's photo) survives; add
  `ignored-attributes` to the definition for per-copy name, lore or texture. Checked before pattern mappings, and
  only once the definition is registered.
- **Look only** (`registerLegacyPattern(owner, internalName, pattern)`): stacks matching a magic-item data string,
  for example `paper{"item-model":"lom:coach_whistle"}`; only the attributes it names are compared. The same
  mechanism as `legacy-item-tag-mappings.yml`, shipped by the owning plugin instead of edited on the server.

When items or models are taken out for good:

- **Items** (`registerRetiredItems(owner, mapOf("hat-old" to "hat-new"))`): copies of an item nobody registers any more
  become the other item.
- **Models** (`registerRetiredModels(owner, mapOf(oldModel to function))`): whatever still has a model that left the pack
  (CraftEngine items, items players made) goes through the function, which gives it another. Item frames with
  a retired item or model in them are re-checked on load as well; other framed items are left alone.

`clearOwner` drops an owner's mappings with its definitions (so register both again on reload); the YAML file's
mappings and the `legacy-tags on|off` switch are separate and unaffected. It runs by itself when an owner disables,
except while the server stops, so an owner can still make its items in `onDisable`.

### Colour layers

A definition can name tints players may recolour, for example a pen's barrel and clip. Each layer targets either the
item's `dyed_color` component (`tint: dye`, at most one per item; the pack's tint source is `minecraft:dye`) or one
entry of the `custom_model_data` component's `colors` (`tint: custom-model-data`, `index` 0-63; the pack's tint source
is `minecraft:custom_model_data` with that `index`). Layers are listed in order; their position is how the API names
them.

```yaml
item-sneakytoys-stim_clicky_pen:
  type: paper
  item-model: lom:sneakytoys_stim_clicky_pen
  components: "dyed_color=2838486"      # the Barrel's default, #2B4FD6
  custom-model-data:
    colors: ["#C0C0C0"]                 # the Clip's default
  colour-layers:
    - {name: Barrel, tint: dye}
    - {name: Clip, tint: custom-model-data, index: 0}
```

- **Defaults** are the definition's own colour on the target: its `dyed_color` (`color:` on leather items, else a
  `components:` string) or its `custom-model-data` `colors` entry. Without one, a layer is white (`#FFFFFF`, a tinted
  texture as drawn), and lower `colors` entries the definition leaves empty are white too. The defaults are written
  onto the definition's stack, so every copy carries a colour for every layer.
- **Invalid entries** (no name, a repeated name, an unknown tint, a second `dye` layer, a missing, taken or out-of-range
  index) are logged and skipped; the item still registers. The `{...}` data-string form reads `colour-layers` too.
- **API:** `colourLayers(stack)` gives each layer's `name`, `position` and current `rgb` (`0xRRGGBB`), empty when the
  stack isn't a magic item or has no layers; `setColour(stack, position, rgb)` colours one layer in place and returns
  false when there is no such layer; `resetColour(stack, position)` gives a layer its original colour back;
  `isColourable(stack)`. A `registerTemplate` item gets layers with `TemplateItemOptions().colourLayer(name, index, rgb)`.
- **Kept through rebuilds.** `setColour` writes the component and records the colour by layer name in the PDC key
  `sneakyitems:colour_layers` (`rrggbb:Name` strings). A rebuild from the definition (definition change, `/ms reload`,
  legacy update, the re-check queue) carries that key over and puts each recorded colour back on the layer of that
  name, wherever the definition now points it. Layers the definition drops keep their record, so one that comes back
  gets its colour back; new layers start at their default.
- **Still the same item.** Matching (`MagicItems.matches` in every form, so MagicSpells item checks and legacy
  matching too) doesn't compare the colours on a definition's layer targets: a dye layer's colour (`color` on leather)
  and the declared `custom_model_data` `colors` indices. The rest of the component (floats, strings, flags, other
  colours) still has to match. Copies coloured alike stack; differently coloured ones don't.
- **No needless rebuilds.** When the definition's version changes, a copy that matches is only re-stamped if each layer
  already shows its recorded colour (or the default); one that doesn't (a layer came back, a default changed) is
  rebuilt.
- Colour layers are separate from `ignored-attributes`: ignoring `custom-model-data` per copy would keep the whole
  component (floats, flags, strings) from the copy, and `dyed_color` is not a modelled attribute on most items.

### Magic item clicks

`MagicItemClickEvent` fires when a player clicks with a stack whose `magicitem` PDC key is set. Listen to it instead of
`PlayerInteractEvent` so every plugin handles clicks the same way. It carries the item's internal name (`itemKey`),
the live stack, the hand, `click` (`LEFT`/`RIGHT`) and `trigger` (`AIR`, `BLOCK`, `ENTITY`, `ARM_SWING`) with the
clicked block/face or entity, and `getInteractionPoint()` when the client sent an exact block hit (same as
`PlayerInteractEvent.getInteractionPoint()`).

Listeners choose their own priority on the event. SneakyItems fires it while handling the vanilla event at `NORMAL`,
after protection plugins (`LOWEST`/`LOW`). `isAlreadyDenied()` says whether one of them already denied the action: item
use set to `DENY` for interacts (an air click arriving "cancelled" doesn't count), or the entity event cancelled.

The timing builds on MagicSpells' `CastListener` (left) and `RightClickListener` (right):

- **Right:** fired at once, per hand holding a magic item, for block/air and entity interacts. One physical click is
  reported once: the interact-at/interact pair Paper fires for an entity, and the client's air/block click right after
  an entity click, are the same click (and the follow-up is cancelled too when the entity click was).
- **Left:** main hand only.
  - Block hits (`BLOCK`) and attacks on any entity (`ENTITY`, from Paper's `PrePlayerAttackEntityEvent`, so hitboxes
    and item frames count) fire at once and can be cancelled.
  - Clicks only known from the arm swing fire a tick later: left-click air (`AIR`, default) or, with
    `click-events.cast-on-animate: true`, the main-hand arm swing itself (`ARM_SWING`, only with no container open).
    They're ignored within 150 ms of dropping an item or of a right-click on a container/door/button/bed/etc. or with a
    block item, and when a block/entity hit happened within a tick (that swing belonged to the hit).

Cancelling the event cancels the vanilla action for every trigger fired at once. A late `AIR`/`ARM_SWING` left click
was already handled by vanilla; cancelling it only marks it as consumed for listeners with `ignoreCancelled = true`.
Interact triggers (`hasInteractResults()`) also take `setUseItemInHand` / `setUseInteractedBlock` to deny one side only.

`MagicItemSwingEvent` is the raw alternative: every main-hand arm swing with a magic item, whatever `cast-on-animate`
says, except the swing of a drop. Fired a tick late and not cancellable. A swing isn't always a left click
(right-clicking a block swings too), so use it only when "any swing" is what you want.

### Carried items

SneakyItems keeps a per-player count of the magic items in the player's own inventory (storage, hotbar, armor,
offhand; not the cursor, open containers or bags) so plugins don't scan inventories themselves. An item counts when
`keyOf` says it is that id.

- `carriedCount(player, id)`, `carries(player, id)`, `carriedIds(player)` (an unmodifiable snapshot that never changes
  after it is returned). Main thread only: other threads get an `IllegalStateException`. Reads are cached.
- `CarriedItemChangeEvent(player, itemId, oldCount, newCount)` fires, synchronously, for each id whose count changed.
  It is only built when something listens.
- Counts follow Paper's `PlayerInventorySlotChangeEvent`, which fires when Paper syncs the player's menu (the same tick
  or the next), not when a plugin calls `setItem`. A slot change involving a magic item marks the player stale and
  one 41-slot recount runs at the next query, or on the next tick when the change event has listeners. Call
  `refreshCarried(player)` to see a change made earlier in the same tick. Joining scans once; quitting frees the state.
- Events are delivered one batch at a time: a listener that changes inventories and calls `refreshCarried` has that
  recount deferred until the batch has reached every listener, so for each player and id the events chain
  (each old count is the previous new count). Changing the active PDC namespace (any owner registering under a new one)
  recounts every tracked player, so event-only consumers get the transitions.
- **Carried sources.** `registerCarriedSource(owner, player -> Map<id, amount>)` adds items held outside the
  inventory, such as SneakyWardrobe's equipped trinkets, to every recount, so `carries`, `carriedCount`,
  `whileCarrying` and `CarriedItemChangeEvent` treat them as carried. A source is read only on recounts: its owner
  calls `invalidateCarried(playerUuid)` when what it returns changes (equip, unequip, character switch). Sources must
  be cheap (answer from memory, no scans or database calls); one that throws is logged and counts as empty, and
  zero or negative amounts are ignored. Registering marks every tracked player stale, and an owner's sources are
  removed when it disables.
- Cost (estimate, not measured on a live server): with a listener on `PlayerInventorySlotChangeEvent` Paper clones the
  old and new stack and builds the event for every slot change of every player, roughly 1-3 microseconds per change
  including our two PDC reads (a plain stack allocates one empty tag; a magic one adds a 41-slot recount, about the
  same again, when it is next read). Slot changes in normal play are about 0-3 per player per second (placing or
  using stack items, pickups, drops), in bursts of a few dozen when a container opens (up to 36 stacks reported at
  once). Nothing here runs per tick or per movement. Hooking `InventoryClick`/pickup/drop instead would be cheaper but
  misses plugin `setItem`/`addItem`, consumption and crafting, so it is not equally reliable.

### Timers while carrying or holding

Don't poll every online player's hand or inventory every few ticks to find the few holding a magic item. Ask
SneakyItems for a [SneakyUtils per-player timer](https://github.com/Team-Sneakymouse/SneakyUtils/blob/main/docs/triggers.md#timers)
that contains exactly the players who have it:

```java
// every 5 ticks for each player with a lantern anywhere in their own inventory
ItemWatch glow = SneakyItemsAPI.whileCarrying(plugin, "item-lantern", 5, p -> lantern.glow(p));
// every 2 ticks for each player with the wand in the selected hotbar slot
ItemWatch aim = SneakyItemsAPI.whileHolding(plugin, "item-wand", HeldSlot.MAIN_HAND, 2, p -> wand.showAim(p),
    PlayerTimerOptions.builder().label("myplugin:wand-aim").build());
// later, when the feature stops
glow.close();
```

- `whileCarrying(owner, itemId, intervalTicks, handler[, options])`: players with `carries(player, itemId)` (storage,
  hotbar, armor, offhand). `whileHolding(owner, itemId, where, intervalTicks, handler[, options])`: players with the
  item in `where`: `MAIN_HAND` (selected hotbar slot), `OFF_HAND`, `EITHER_HAND`, `ARMOR` (any armor slot) or `ANY`
  (hands or armor). The handler is SneakyUtils' `PlayerTick`; `options` are its `PlayerTimerOptions` (`label`,
  `skipDead`), scope `ADDED` only. Interval 1..72,000 ticks.
- The result is an `ItemWatch` (`AutoCloseable`) around a SneakyUtils per-player timer owned by `owner`: `close()` it
  to stop (idempotent, main thread); it also ends when `owner` disables, and when SneakyItems disables. `isActive()`,
  `contains(player)`, `getSize()`, and read-only diagnostics `getTimerId()` (the `/triggers` id) and `getLabel()`.
  The timer itself is never handed out; SneakyItems alone adds and removes the players. Watches are independent of
  each other. (It is not a SneakyUtils `Subscription` itself: only SneakyUtils may implement that interface.)
- Subscribing reads every online player's inventory fresh (a carried recount, a held re-read), so a `setItem` made just
  before counts; differences found that way also update the existing watches. Subscribing from a
  `CarriedItemChangeEvent` listener works too: the new watch starts from a live read, and once the current batch of
  events (and the recounts it deferred) has been delivered, its players are set to the recounted state. If a
  `CarriedItemChangeEvent` listener changes the inventory in response to those recounts, SneakyItems recounts again
  (comparing with the live inventory) before setting the players, so every watch ends up matching the inventory. Afterwards a player enters when the item
  arrives and leaves when it goes or they quit; rejoining with it adds them again. A player whose quit has started is
  never enrolled, even by a watch made from a `PlayerQuitEvent` handler (Paper still lists them as online then).
  - Carrying follows the [carried index](#carried-items): the change is seen on the next scheduler pass after Paper
    reports the slot change (pickup, drop, crafting, a plugin's `setItem`, ...).
  - Holding re-reads the six places (selected slot, offhand, four armor slots) from the live inventory: hotbar
    scrolls and hand swaps apply in the event itself (after other plugins could cancel it); inventory moves, pickups
    into the held slot and armor equips when Paper reports the slot change or equipment change (right-click equip
    included); item breaks, dispenser equips, deaths, respawns and world changes are checked on the next tick.
    Paper's spurious slot events (unchanged slots re-reported when a container opens) change nothing.
- Dead players: SneakyUtils pauses dead players in per-player timers by default. A death that keeps the inventory
  leaves the player in the timer, not called until the respawn; a death that drops the item removes them. Pass
  `PlayerTimerOptions.builder().skipDead(false)` to keep calling dead holders.
- Membership follows SneakyItems' own indexes, not the public `CarriedItemChangeEvent` (anyone can fire one; a forged
  event changes nothing). That event is still fired for listeners as before.
- Cost: nothing per tick for players without the item (they are in no timer), and nothing at all while no watch
  exists. Held tracking runs from the first `whileHolding` until the last one ends, with handlers for slot, equipment,
  held-slot and swap events that read at most six slots when an item id changes (durability loss on a held tool costs
  two PDC reads). While a `whileCarrying` exists, the carried index recounts a player on the tick after a magic-item
  slot change (as when the change event has listeners).

- Enter / leave callbacks: pass a `WatchMembership` to the overloads that take one. `entered(player)` runs when a player
  joins the timer (the item arrived, or they had it when you subscribed), before their first tick from it; `left(player)`
  when they leave (the item went, they quit, or you closed the watch), after their last. No `left` runs when the owner
  disables. Keep them short; one that throws is logged and ignored.

### Item rules

Generic rules for special items, so a plugin keeps only what is special about its items (the Dragon Orbs in
SneakyLegendarys use all of them). Items are matched by magic item id; register the definitions first.

```kotlin
val orbs = SneakyItemsAPI.itemRules(plugin, "dragon_orbs", (1..9).map { "legendary_dragon_orb_$it" },
    ItemRules.builder()
        .carryLimit(1).bypassPermission("myplugin.admin").bypass { p -> hasTag(p, "monica") }
        .noContainers(true).protectOnGround(true).dropOnLeave(true)
        .unique(true).placement(Placement())
        .hooks(object : ItemRuleHooks {
          override fun refused(player: Player, itemId: String, reason: RuleRefusal) = player.sendActionBar(...)
        })
        .build())
orbs.give("legendary_dragon_orb_3", player)   // a new live copy; older copies go stale
orbs.locate("legendary_dragon_orb_3")         // holder, entity, or last saved spot
```

| Rule | Effect |
|------|--------|
| `carryLimit(n)` | At most `n` items of the group per player (inventory, armor, offhand, cursor and crafting grid together). Pickups and taking a placed one back past it are refused. `bypassPermission` / `bypass` exempt players (check characters, not accounts, in `bypass`). |
| `noContainers` | Never in a container (ender chest and the 2x2 crafting grid included), a bundle, an item frame or other entity, an armour stand, a hopper, or an insert block (decorated pot, shelves, chiseled bookshelf, lectern, jukebox, flower pot, campfire, composter, vault). The creative tab is exempt. |
| `protectOnGround` | Dropped copies never despawn, can't be hurt, and no mob or hopper picks them up. Copies get `magicspells:magicspellpermanentdata_grounditem_placeable = "false"` so SneakyGroundItems leaves them vanilla drops (its display pickup would skip the carry limit). |
| `dropOnLeave` | Death (even with keepInventory) and quit drop them where the player is. |
| `unique` | One live copy per item id. Copies made by the group carry a serial (`serialKey`, default `sneakyitems:serial`); any copy whose serial isn't the newest vanishes when seen (inventory click, join, pickup, chunk load, character switch). The group keeps where each item is in `plugins/SneakyItems/unique/<owner>-<group>.yml` and checks every 5 s: an item whose holder no longer has it, or whose ground entity is gone from a loaded chunk, comes back on the ground where it was last (lifted out of the void). With `dropOnLeave`, a SneakyCharacterManager character switch puts the held one back on the ground too. A stack without a serial (a plain give of the definition) is never live: make copies with `create` / `give` / `respawn`. `adopt(id, serial)` keeps copies from before the group existed live. |
| `placement(Placement(scale, lift, hitbox))` | Right-click the top of a block to set it down as an `ItemDisplay` with an `Interaction` hitbox (tag `sneakyitems_placed`); sneak to place on blocks with their own use. Click it (either button) to take it back. `place(id, location)` places from code. |
| `track(category)` | The category a `unique` group's items appear under on the Dashboard's map and Entities page: `legendary` unless set, `null` keeps them off it. Groups without `unique` keep no positions and are never tracked. |

Every `unique` group's items appear on the Dashboard (live map and Entities page) unless the group opts out with
`track(null)`. SneakyItems registers one SneakyUtils `TrackedThings` source for all of them (SneakyUtils
`docs/tracking.md`): kind `item`, id and type the magic item id (so the Dashboard links each one to its
`ChronicleEvent` history as `item:<id>`), label the definition's display name as plain text (else the id), state
`held` (on the holder's marker), `ground`, `placed` or `gone` (no position), and the place where the holder is now or
where it was last seen. "Since" is when its where or holder last changed, kept as `since` in the group's file. A
pickup, drop, placing or taking tells the Dashboard at once; movement shows within a second.

`ItemRuleHooks` (all optional) hear `refused` (at most once per 2 s per player, so it can message as is), `pickedUp`,
`dropped` (thrown, dropped on leave, respawned), `placed` and `taken`. A group ends with `close()`, when its owner
disables, and when SneakyItems disables; registering the same owner + group id again replaces it. Main thread only.

`SneakyItemsAPI` lookups take the internal name. "Inventory" (`inInventory`, `findSlots`, `count`) means the main
inventory plus the offhand; armor slots (`wearing`, optionally one slot) and the cursor don't count.

### Contraband

One mark says an item is contraband: permanent data `contraband: "true"`, on a stack
`magicspells:magicspellpermanentdata_contraband`. Regular NPCs don't buy such an item (SneakyNPCs); nothing else reacts
to the mark, so carrying it is no crime by itself.

An item is contraband when any of these says so:

- its definition: `contraband: "true"` under `permanent-data` / `pdc-permanent`, or
  `TemplateItemOptions().permanentData("contraband", "true")`;
- [`contraband.txt`](src/main/resources/contraband.txt) in the jar, by item id (`item-knife*` for every id that starts so)
  or by a data key that only contraband carries, for items without a magic item id such as weed;
- the mark on the stack itself, set with `SneakyItemsAPI.markContraband(stack)` by a plugin that builds its own stacks.

A definition that is contraband gets the mark and, unless its lore says it already, the lore line "This item is
CONTRABAND." when it is registered. Its version changes with that, so copies players hold are rebuilt like after any
other change and stack with new ones. Until then a copy without the mark counts by its id.

The lore line alone marks nothing; an item that has only that is reported in the console when it is registered. A new
item says it in its own definition, so its plugin stays the one place that describes it. `contraband.txt` is for the
items that were there before the mark, and for those known by a data key.

Ask with `SneakyItemsAPI.isContraband(stack)` for the item itself, or `contrabandIn(stack)` for what a player hands over:
that also looks inside boxes, bundles, wrapped presents and furniture with something in it, at any depth, and returns the
contraband it found. A plugin that packs items inside an item of its own adds its data key as a `contents` line.

### Taking placed things down in bulk

A plugin whose players put up magic items (light bulbs, trees) can let staff take them all down, with everything going
back to its owners. `com.sneakyitems.returns.Takedown` does the subcommand (`<radius | all>`, `confirm`, `status`,
`stop`), the count, the confirm (60 seconds, only for who asked), the work a few things at a time, and the orders that
stand for what isn't loaded. The plugin describes its things (`TakedownSource`, `TakedownThing`), checks its own
permission, and:

- passes every thing that loads to `arrived`;
- removes a thing that loads although `settled(piece)` is true: it was paid for, and a crash brought it back;
- stamps things with the time they're put up (`placedAt`), so an order never touches what's put up after it.

What's owed is in `data/returns.log`, on disk before a thing goes. `Returns` puts it into the bag of the character that
owned it, now or when they next play it, in survival, without a menu open. What doesn't fit waits; nothing is dropped.
A thing whose owner isn't known stays up.

### On the ground and in item frames

Every magic item must sit right in an item frame and on the ground, and be as big on the ground as in a hand
(team rule, Rob 2026-12-10). SneakyGroundItems draws ground items with the item-frame (`FIXED`) view, so the frame
look is the ground look. Two settings per item, both described in team-development-policy
[`policy/paper-items.md`, "On the ground and in item frames"](https://github.com/Team-Sneakymouse/team-development-policy/blob/main/policy/paper-items.md#on-the-ground-and-in-item-frames):

- the model's `display.fixed`: a model built standing on its base gets `rotation [-90, 180, 0]` and
  `translation [0, 0, -8 * scale]`, so its bottom rests on the frame or floor;
- the magic item's `pdc-permanent` `grounditem_min_scale` (third-person hand scale / fixed scale) and
  `grounditem_max_scale` (a full stack, about twice that; equal to the minimum for unstackable items).

## Diagnostics

Measured by [SneakyDiagnostics](https://github.com/Team-Sneakymouse/SneakyDiagnostics) when it is installed (optional): `/diagnostics plugins start 60 SneakyItems`.
Setup and rules: [plugin-providers.md](https://github.com/Team-Sneakymouse/SneakyDiagnostics/blob/main/docs/plugin-providers.md).
Sections: `event.inventory-open`, `event.item-spawn`, `task.recheck`, `player.load-inventories`, `player.process-inventories`, `inventory.process` (with `inventory.read-contents`, `inventory.items`, `inventory.write-contents`), per item `item.tag`, `item.update`, `item.rebuild`, `item.rebuild.container-contents`, and `item-data.extract` (reading the meta on an item-data cache miss); counts: `items.processed`, `items.magic`, `items.version-current`, `items.stamped`, `items.rebuilt`, `items.tagged`, `inventory.slots`, `match.calls`, `tag.mapping-checks`, `tag.known-name-skips`, `tag.type-skips`, `recheck.entities`, `recheck.entities-filtered`, `recheck.entities-gone`, `recheck.players`, `item-data.cache-hits`, `item-data.cache-misses`; levels: `item-data.cache-size`, `tag.mappings`, `magic-items.registered` (sampled while inventories are processed, so idle seconds have no sample).
Items inside a rebuilt container item are counted but not timed per item (their time is in `item.rebuild.container-contents`).
Cache lookups (each hashes the stack and compares equal keys) are counted (`item-data.cache-hits` + `item-data.cache-misses`), not timed one by one: legacy tagging can check an untagged item against many mappings (about 1.5k in total, fewer after the type and model index), and a timer per lookup (~40 ns while recording) would inflate the path it measures. Their cost is in `item.tag` self time: divide by `tag.mapping-checks` for the cost per mapping check (lookup and comparison together). `match.calls` and the cache counts include calls from other plugins (MagicSpells matching) on the server thread; calls from other threads are not recorded.

## Development

| Task | Command |
|------|---------|
| Build, unit tests and publish preflight | `./gradlew check` |
| Local Paper server | `./gradlew runServer` |

Builds need a git checkout with at least one commit: the version is `yyyy.MM.dd-<12-char-git-hash>` of `HEAD`.
Build output goes to `~/.cache/SneakyItems-gradle-build`, which keeps Gradle off slow FUSE/NTFS checkouts.
Coding agents follow [AGENTS.md](./AGENTS.md).

## Publishing

Every push to `main` publishes `io.github.team-sneakymouse:sneakyitems:<version>` to `https://maven.sneakyrp.com/sneakymouse`
through the shared [`Team-Sneakymouse/ci`](https://github.com/Team-Sneakymouse/ci) workflow
(`.github/workflows/publish.yml`). The repository must be allowlisted for Infisical OIDC; private repositories
also need the `INFISICAL_IDENTITY_ID` and `INFISICAL_DOMAIN` secrets.
