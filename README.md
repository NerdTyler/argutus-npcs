# ArgutusNpcs — an addon for ArgutusFactions

Citizens and paid workers for the Argutus Minecraft stack: towns that
feel inhabited, work crews that do the chores, NPC companies that
trade on the contract board, and factions that literally build
themselves houses, shops and roads — all as an **optional addon**.
ArgutusFactions runs fully and unchanged without this jar; drop
ArgutusNpcs in alongside it and the NPC layer turns on.

**Install:** put `ArgutusNpcs.jar` in `plugins/` next to
ArgutusFactions. Optional unlocks:

- **+ ArgutusCompanies** → NPC companies, flavor contracts, contract
  supply for town building.
- **+ ArgutusCore** → the shopkeeper desk opens the real market GUI.
- **+ Vault** → player-wallet wages, fees and reparations.

Without ArgutusFactions the addon still loads and player-owned
workers run; every faction-dependent system stays off with a clear
console message (see SPEC §1.1 for the full dependency matrix).

## Status (2026-11-27): v1.3.0 — Phase 10 (SPEC §28.20)

Great Projects (§30, all seven types incl. THE GREAT WORK with the
Artifacts mint hook), mercenary fleet service (§29.11), the Faith
pilgrimage request kind in /npc requests (§F13.11), the Schemes /
Tournaments seam exposures, and Tradition deed-progress producers
for Factions 1.6.0. 355/355 tests per variant.

## Status (2026-11-27): v1.1.0 "Generations" — IMPLEMENTED

Everything in v1.0.0, plus (SPEC §28): **Generations & families**
(households, children, aging, elders/pensions, children as first
heirs), **Seasons** (fully integrated — farming, caravans, fares,
migration, festivals — but shipped **disabled**: `seasons.enabled:
false`; flip that one key to turn it on), **Health & plague** (a
per-government health table, HEALER desk, quarantine + care
responses), **Prisoners & ransom** (war capture, ransom/exchange/
work/release/escape, execution as the worst atrocity), **Crime &
smuggling** (theft, toll evasion, shadow-board black market),
**Ports & ships** (fifth transport mode; freight, migration and
trade by sea — player passage is freight-only in 1.1), the Phase 8
runtime (citizen requests, festivals, caravans, veterans, the full
transport network with tolls/upgrades/requests), the **ArgutusFaith
core runtime** (separate addon jar, repo `argutus-faith`) and
**religious war** in ArgutusFactions 1.3.0. Phase 9/10 runtime
(NPC factions, Director, ideology distributions) remains specced
only (SPEC §25/§26).

## Status (2026-11-27): v1.0.0 — IMPLEMENTED

- Full design + implementation record in [SPEC.md](SPEC.md).
- Citizens (housing, food, purses, service desks), workers (Farmer,
  Woodcutter, Fisher, Miner, Digger, Guard, Hauler, Builder at 28% of
  player rate, output to chests only — no Jobs money, no Skill XP, no
  auto-sell, config-locked), the money loop with population tiers,
  the government/doctrine/company trait stack, self-founding NPC
  companies with a daily director, town building + roads from real
  materials, atrocity & outlaw punishment for civilian kills, Dread
  (fear tactics) for own kills, the death-purse waterfall, and
  inter-faction migration.
- Both modules ship `enabled: true` in config; every number is a
  config key.

## Builds

- `plugin-vanilla-build/` — Paper 26.3 (JDK 25), version `1.3.0`
- `plugin-hybrid-1.21.1/` — MC 1.21.1 / Youer (JDK 21 target), version `1.3.0-hybrid1`

Build (per variant, from its directory):

```bash
export JAVA_HOME=~/workspace/jdks/jdk-25.0.5.1+2
export MAVEN_OPTS="-Djava.net.preferIPv4Stack=true"
~/workspace/tools/apache-maven-3.9.11/bin/mvn \
  -s /home/hatch/.m2/settings.xml \
  -Dmaven.repo.local=/home/hatch/.m2/repository \
  clean package
```

The unit tests per variant cover the pure logic (economy, trait
stack, town planner, atrocity, Dread, death waterfall, migration,
transport ladder/tolls/upgrades).

## Roadmap — beyond v1.1

Shipped in 1.0.0 and still here: the on-demand **Gazette** (`/npc
gazette`, `/gazette` — never auto-posted, never bridged) and
**Barks** (local in-game flavor speech keyed to real NPC state,
structurally excluded from the bridge). Next candidates, all
specced: Phase 9 NPC factions + the Faction Director (SPEC §25),
Phase 10 ideology distributions (SPEC §26), Faith prophets/schisms
in full (FAITH-SPEC), physical player sailing on ship routes, and
enabling Seasons (one config flip — the system is live-tested
logic, just switched off).
