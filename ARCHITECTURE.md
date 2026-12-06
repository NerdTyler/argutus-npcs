# ArgutusNPCs — Architecture

*Companion to `SPEC.md` (the design law). This file is the map: where things
live, who calls whom, and where state is stored. Written for agents and
humans picking the codebase up cold. Current version: see `pom.xml` /
`plugin.yml` in either tree.*

## What it is

An optional addon plugin for ArgutusFactions: NPC citizens and workers with
needs, wages, strikes, households, marriages, education and illness;
multiple towns per faction with an AI Director; construction projects built
block-by-block; mercenary bands; villages; tourism; industry, unions and
requisition; property & investment; a price backup market. It
**softdepends** on ArgutusFactions / ArgutusCompanies / ArgutusCore /
ArgutusFaith / Vault and degrades gracefully when one is absent (console
note, affected systems off, the rest runs).

## The two trees

| Tree | Target | JDK |
|---|---|---|
| `plugin-vanilla-build/` | Paper 26.3 (vanilla server) | 25 |
| `plugin-hybrid-1.21.1/` | 1.21.1 hybrid server | 21 |

The trees are **byte-identical except `plugin.yml`'s version line and the
known Paper/Spigot API lines**. Any source change is made in the vanilla
tree and mirrored; a `diff -rq` between the trees must show only
`plugin.yml` differing before a build. Package: `com.argutus.npcs`.

## Entry point & wiring

`ArgutusNpcs.onEnable()` (the plugin class) is the only wiring site:

1. `saveDefaultConfig()`, read the module toggles.
2. Construct the three hooks (`FactionsHook`, `CompaniesHook`, `FaithHook`).
3. `new NpcManager(plugin, factions, companies, faith)` → `manager.enable()`
   (loads all state, restores entities, schedules the per-second `tick()`
   and the per-minute `minuteTick()`).
4. Register GUIs as listeners and commands as executors:
   `/npc` (+ `/gazette` alias) → `NpcCommand`/`NpcHub`; `/merc` →
   `MercCommand`/`MercenaryHub`; `/town` → `TownCommand`/`TownHub`;
   `/backupmarket` → `BackupMarketCommands`/`BackupMarketHub`;
   `/property` + `/invest` → `PropertyCommands`/`HousingBoard`;
   `/union` → `UnionCommands`/`UnionHub`; `ChatPrompt` listener (§67
   typed-name GUI doors); a join listener delivering mercenary login
   notices; a delayed `seedBandsIfNeeded()`.
5. `onDisable()` → `manager.disable()` (saves everything).

Public API other plugins call **reflectively** (names/signatures are
contracts — pinned by `SeamSurfaceTest`, do not rename):
`openMercenaryBoard(Player)`, `citizenDefendersAt(UUID, String)`,
`citizenPopulationOf(UUID)` on `ArgutusNpcs`.

## Manager map

One orchestrator, several focused managers. `NpcManager` owns the citizen
records and the daily cycle; the others own their domains and reach back
into `NpcManager` for records/stores through its accessors.

| Class | Owns | SPEC |
|---|---|---|
| `NpcManager` | Citizen/worker records, wages & welfare daily passes, households, marriages, strikes, seasons, toggles, Director passes, tick behaviour | §1–§35, §50, §53–§55, §59–§62 |
| `TownManager` | Towns, plots, annexation, elections, tier math, Director building queue | §36, §48, §49, §54 |
| `VillageManager` | Seeded villages, leaning, tribute, charters | §64 |
| `MercenaryManager` | Bands, contracts (escort/garrison/labour), hirers, desertion | §29 |
| `HealingManager` | Injury state, hospital/temple healing, tavern recovery | §66 |
| `TourismManager` | Tourist visits, spend, reviews | §63 |
| `TownDirector` | Per-town Director plans & decisions (called by the passes) | §15+ |
| `DirectorMandate` | Mandate/posture/target state per faction | §15 |
| `build/BuildEngine` | Block-by-block project construction, site prep, stock-out contracts | §19, §20 |
| `build/SitePrep` | Ground reading / clearing for a plot footprint | §19 |
| `build/BuildMaterials` | Per-government palettes & styles | §19 |
| `build/LayoutFactory` | Building layouts per project template | §19 |

Domain data shapes live in `model/` (`NpcRecord` is the citizen; its YAML
codec is `NpcRecordCodec`). Industry/property shapes are `IndustryData` /
`PropertyData` (in `store/`, they are persisted list shapes, not stores).

## Logic package — the pure core

`logic/` holds ~70 Bukkit-free math/policy classes (`WageMath`,
`StrikeMath`, `TierMath`, `DecisionCadenceMath`, `ReserveMath`,
`TourismMath`, …). Rules: no Bukkit imports, no state, static functions —
everything unit-testable. **The 902-test suite is almost entirely logic +
codec tests**; Bukkit-bound behaviour is verified live on the servers, not
in unit tests. When a rule changes, it changes here first, with its SPEC §
named in the class javadoc.

## State — where it lives

All under the plugin data folder, YAML, written through `AtomicFiles`
(temp-file + move) by the stores in `store/`:

| File | Store | Contents |
|---|---|---|
| `npcs.yml` | `NpcStore` | Citizen/worker records (`records`), households, board, gazette, events, `director:*` settings |
| `town.yml` | `TownStore` | Per-owner town stores: towns, plots, projects, caravans, stores designation, industry/property lists |
| `npc-factions.yml` | `NpcFactionStore` | Per-faction NPC state: mandates, toggles, espionage, Phase-9 posture |
| `mercenaries.yml` | `MercenaryStore` | Bands, hirer balances, contracts |
| `espionage.yml` | `EspionageStore` | Espionage state |
| `projects.yml` | `ProjectStore` | Standalone project shapes (town projects live in `town.yml`) |
| `price-backup.yml` | `PriceBackupStore` | §51 price backup snapshot |

In-memory truth is the managers' maps; stores are load/save only.
`NpcManager.save()` fans out to all stores; saves happen on disable, after
daily passes, and after mutations (GUI/command paths call `save()`).

## Hooks & seams

`hook/` — every cross-plugin call goes through a hook, never a direct
import of a sibling plugin:

- `FactionsHook` — factions, treasuries (with the §61 escrow/refund
  contract), claims, soldiers, war state.
- `CompaniesHook` — companies, treasuries, contracts board, market prices.
- `FaithHook` — religions, temples, blessings (§66 healing presence).
- `CoreHook` (constructed inside `NpcManager`) — ArgutusCore services.

Each hook exposes `available()`; callers check before use. Economy is
Vault via `NpcManager.economy()`.

Outbound seam to the **MC Bridge**: the manager posts `NPC_EVENT …` console
log lines (`postEvent`); the bridge tails the log and relays them. The
format is a contract — keep the `NPC_EVENT` prefix and shape.

## The cycles

- **Per second** — `NpcManager.tick()`: embodied-NPC behaviour only
  (follow/leash/guard drift/workplace presence, project builder presence).
  Runs on the main thread; builds one per-world player-location snapshot
  per tick (1.5.33) instead of re-reading locations per record.
- **Per minute** — `NpcManager.minuteTick()`: watchers (strike
  reconciliation, contract expiry, caravan arrivals, tourism sessions,
  healing watch) and the cadence clock:
  - **Daily cycle** fires once when local time reaches `daily.hour`
    (config, default 4 = 04:00 America/Detroit): `runDaily()` runs its
    passes **in a fixed, load-bearing order** — per-town Director daily
    (`TownManager.dailyTowns`), wages/welfare (`welfareDaily`), Phase-9,
    villages, personal citizens, marriages, natural death, mercenary
    daily, director daily, industry/unions/requisition, maintenance,
    tourism. Do not reorder casually: later passes read state earlier
    passes settled (paid/fed day counts drive tiers and strikes).
  - **Hourly decisions pass** (§59): for each Director-enabled town,
    `DecisionCadenceMath` decides whether a decisions-only pass is due
    (hourly at most); manual trigger `/npc director decide` shares the
    same entry (`decisionsPass`).

## Conventions

- **§ markers**: every class implementing a SPEC section names it in its
  class javadoc; every SPEC section names its classes. Keep both sides
  true when you touch either.
- **One name per concept**: a store is `…Store`, its manager `…Manager`;
  in `NpcManager`, `mercStore` is the `MercenaryStore` and `merc` (in
  commands/GUIs) is the `MercenaryManager` — the 1.5.33 rename that ended
  the collision. Cross-suite shared concepts keep the suite's names
  (hooks, `ArmGate`, `ChatCapture`).
- **Frozen surfaces**: commands, permissions, config keys and persisted
  YAML keys never change in a quality pass — a rename that breaks saved
  data is a bug, not legibility.
- **Build** (offline): Maven at `~/workspace/tools/apache-maven-3.9.11`,
  `-o -Dmaven.repo.local=/home/hatch/.m2/repository
  -s /home/hatch/.m2/settings.xml`, `MAVEN_OPTS=-Djava.net.preferIPv4Stack=true`,
  JDK per the tree table above. `mvn test` must end 902/902 per tree.
