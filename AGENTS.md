# Agent instructions (Team Sneakymouse / Lords of Minecraft)

This repo is a **Paper plugin** (Kotlin, Paper 26.2, Gradle). All coding agents (Cursor, Claude Code, Codex, Antigravity, Hermes, etc.) should follow this file.

<!-- BEGIN TEAM-POLICY MANAGED BOOTSTRAP -->
This project follows the Team-Sneakymouse development policy, kept in a sibling checkout that `.team-policy/pointer.json` names.

The policy root is the first `local_candidates` path in the pointer, resolved from this project's root, that exists. If none exists, clone the pointer's `remote` into the first candidate with the developer's Git credentials and say so. Before implementation work (not for read-only investigation), run `git fetch` in the checkout, then fast-forward it to `origin/<track_branch>` if it is behind and clean; if the fetch fails or local changes block the fast-forward, report it and ask.

Before implementing, read `<policy-root>/README.md`. It is the policy index and says which documents apply to which kind of change. If the policy root can't be resolved or read, stop and report that instead of working from memory or another copy.

Build commands, architecture facts and recorded local exceptions in this file are authoritative for this repository. Where this file and the policy require incompatible actions, say so before expanding the work. Running checks and writing tests are separate decisions: a source edit does not by itself require a new test.
<!-- END TEAM-POLICY MANAGED BOOTSTRAP -->

## Project facts

| | |
|--|--|
| Project | SneakyItems (Paper plugin — magic item registry/updater) |
| Runtime targets | Paper API 26.2, Java/Kotlin JVM 25 |
| Shared Paper utils | SneakyUtils `compileOnly` + runtime `depend` (see team policy `sneakyutils.md`) |
| Deployment | push to `main` triggers publish via `.github/workflows/publish.yml` |
| Build output | `~/.cache/SneakyItems-gradle-build` (keeps Gradle off FUSE/NTFS checkouts; see README) |

Custom item look, CraftEngine/pack model id, server resource pack, or ItemDisplay place/orient → read `<policy-root>/policy/paper-items.md`.

## Magic items (this plugin)

```text
src/main/kotlin/com/sneakyitems/
  SneakyItems.kt              # Bootstrap, reload, listeners
  api/SneakyItemsAPI.kt       # Consumer registration API
  api/MagicItemRegistry.kt    # Owner + PDC namespace registry
  service/LegacyItemTagMappings.kt  # data-folder legacy-item-tag-mappings.yml
  service/CarriedItemIndex.kt       # per-player carried magic-item counts (main thread only; dirty flag + recount)
  listener/CarriedItemListener.kt   # feeds the index; PlayerInventorySlotChangeEvent only marks dirty, never does deltas
  service/HeldItemIndex.kt          # main hand / offhand / armor magic-item ids; re-reads live slots, never deltas
  listener/HeldItemListener.kt      # feeds it; registered with the first whileHolding
  service/ItemWatchService.kt       # whileCarrying / whileHolding: SneakyUtils per-player timers kept to the holders
  service/ItemRulesService.kt       # itemRules groups: carry limit, no containers, ground, leave, unique, placing
  service/UniqueItemStore.kt        # unique items' live serial + last place, data/unique/<owner>-<group>.yml
  service/TrackedUniqueItems.kt     # tracked unique groups as SneakyUtils TrackedThings (the Dashboard's map)
  returns/ReturnsBook.kt            # journal data/returns.log: who is owed what for things that were taken down
  returns/Returns.kt                # puts it into the owners' bags, once, when they play that character
  returns/Takedown.kt               # staff take down all of a plugin's placed things (count, confirm, orders that stand)
  commands/SneakyItemsCommand.kt    # /sneakyitems reload | legacy-tags
src/main/java/com/sneakyitems/
  platform/SneakyItemsPlatform.java
  util/magicitems/            # Ported MagicSpells magic-item core
  util/itemreader/            # Item meta readers
  util/                       # ItemUtil, parsers, PDC helpers
```

Soulbound/expiration: owned here (`com.sneakyitems.util.items.*`, `com.sneakyitems.events.ItemExpireEvent`).
PDC keys stay `magicspells:soulbound_owner` / `magicspells:expires_at`. Creative bypass: `sneakyitems.nosoulbound` + Creative.

**Legendary** items: their generic behaviours are item rules (`api/ItemRules.kt`, Momo 2026-11-18); the items
themselves stay in their plugins.

## Commands

| Task | Command |
|------|---------|
| Build + unit tests | `./gradlew check` (includes `publishPreflight`) |
| Publish preflight only | `./gradlew publishPreflight` or `bash scripts/publish-preflight.sh` |
| Unit tests only | `./gradlew test` |
| Local Paper server | `./gradlew runServer` (stages `paper-plugin.yml` server deps from matching `compileOnly` jars) |
| Preview staged deps | `./gradlew resolveRunServerPlugins` |
| Publish (CI) | `./gradlew publishMavenPublicationToSneakyrpRepository` (requires Maven credentials) |

Builds require a **git checkout** with at least one commit (version is derived from `HEAD`).

## Architecture (keep plugins testable)

Put code where it can be tested without a live server when possible. Add a package when the plugin needs it:

```text
src/main/kotlin/<package>/
  SneakyItems.kt       # Bootstrap only: config, register commands/listeners
  commands/            # Parse args, call services, send messages
  service/             # Rules, calculations, domain logic — no org.bukkit imports
  listener/            # Events → services
  util/                # Plugin-specific pure helpers (do not copy TextUtility here)
src/test/kotlin/<package>/   # Mirror packages; *Test.kt next to the unit under test
```

Shared text helpers (`com.sneakyutils.util.TextUtility`) come from the **SneakyUtils**
`compileOnly` dependency — keep the `paper-plugin.yml` server dependency on `SneakyUtils`.

Guidelines:

- **Business logic** belongs in `service/` or `util/`, not in listeners or command `execute` bodies.
- **Commands and listeners** are thin adapters over services.
- Avoid global plugin singletons; prefer constructor parameters (`JavaPlugin`, services) so tests stay simple.
- Classes loaded by MockBukkit (plugin, commands) must be **`open`** in Kotlin.

## Testing

Run `./gradlew check` before finishing. Do not rely on `./gradlew runServer` as the only verification for logic changes.

### What to test how

| Kind of code | Approach |
|--------------|----------|
| `util/`, `service/` (no Bukkit) | Plain **JUnit 5** (no `MockBukkit` import) |
| Permissions, command wiring, enable/disable | **MockBukkit** (`mockbukkit-v26.2`) |
| Full gameplay / integration | Manual **`runServer`** smoke tests |

MockBukkit lifecycle in every MockBukkit test class:

- `@BeforeEach`: `MockBukkit.mock()`, or `TestServer.mock()` when another plugin disables in the test (without it the test is skipped)
- `@AfterEach`: `MockBukkit.unmock()`

Failing tests are not acceptable. A skipped test does not demonstrate the behavior it skips. If MockBukkit lacks a needed API, use another suitable check and report the evidence gap.

Team-wide Paper rules (threads, reload, public hooks, stable ids, docs) live in `<policy-root>/policy/paper-conventions.md`.
