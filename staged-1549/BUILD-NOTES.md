# ArgutusNPCs 1.5.49 (§87) — the store-key mismatch fix: designations write the store the workers eat from

Branch `gord/npcs-storekey-fix` from `40c2d9f` (NPCs 1.5.48, `gord/npcs-mint-fix`). Not pushed,
not deployed, no live-server contact. House recipe: Maven 3.9.11, JDK 25 (vanilla tree) /
JDK 21 (hybrid tree), MAVEN_OPTS with `-Djava.net.preferIPv4Stack=true` and
`-Duser.home=/home/hatch`, Maven run inside each tree.
**Tests: 1248/1248 in BOTH trees** (1236 baseline + 12 new: 6 `StoreDesignationTest` + 6
`StoreKeyAgreementTest`; NO pre-existing test or assertion changed). The five touched/new
Java files are byte-identical across the two trees (verified by `diff -rq` over the full src
trees: only plugin.yml's version line differs, as always).

**Stacking: 1.5.49 carries the 1.5.48 (§51.11) backup-market mint fix unchanged** — this
branch forks from the mint-fix tip and does not touch its settlement code, its tests, or any
§51 file. Deploying 1.5.49 deploys both fixes; deploying 1.5.48 remains possible and
unaffected.

## The bug (audit §2.2 B2, fix-list #4 — CONFIRMED in code, both halves)

Every food/material READ in the daily economy resolves per RECORD owner:
`NpcManager.foodInventoryFor` (the §82 draw + wage-day precompute) reads
`town.storeFor(ownerKeyOf(r))`, and `ownerKeyOf` maps a PLAYER-owned record to
`PLAYER:<uuid>`, a FACTION record to `FACTION:<uuid>` (COMPANY/BAND likewise). The baker's
sources (`bakerSources`), the worker output chest (`outputChest`) and the simulated deposit
read the same owner store. Store buckets are keyed verbatim by that string
(`store/TownStore.java` `storeFor`).

But the two designation WRITES resolved by the DESIGNATOR's faction membership:

- `command/NpcCommand.java` (`/npc store`): `key = f != null ? factionKey(f.id()) : playerKey(p)`
- `gui/NpcHub.java` (Stores panel click handler): the identical ternary

So a faction member with personal (PLAYER-owned) workers who ran `/npc store food` while
looking at a stocked chest designated the FACTION's food chest; his own workers kept drawing
from his never-designated PLAYER store (empty `food` ref → per-record chest fallback → unfed
→ strike track). The reply was a bare `§aDesignated.` — nothing named which store was set.
This is the trap behind Tyler's builder Rowan (player-owned, wage 25) failing the food half
of the 04:00 beat. Tyler's order: "Fix it."

## What changed (SPEC §87)

New pure seam **`logic/StoreDesignation.java`** shared by both surfaces:

- `chestTargets(playerKey, factionKey)` — for the two CHEST fields (material, food), a
  designation now writes EVERY owner store the designator feeds through this surface: his
  own PLAYER store always, plus his FACTION store when he has one. The faction write is
  byte-for-byte the write the old code made (faction/company behaviour unchanged); the
  PLAYER write is the one the readers always expected.
- `singleTarget(playerKey, factionKey)` — plot/prison/cancelMode keep the pre-fix
  single-store resolution, pinned: their readers resolve exactly that way (faction projects
  read the faction store's plot/cancelMode; a prisoner's holder key in `capturePrisoner`
  is the same ternary). Only their confirmations changed (below).
- `chestName(field, factionIncluded)` / `possessive(faction)` — the confirmation naming.

File-by-file (identical in both trees unless noted):

- `logic/StoreDesignation.java` — NEW. The resolution + naming seam above.
- `command/NpcCommand.java` — `/npc store`: material/food writes loop over
  `chestTargets` and reply `§aDesignated as YOUR food chest.` /
  `§aDesignated as YOUR food chest and your FACTION's food chest.`; plot/prison/cancelmode
  write the `singleTarget` store as before and their messages now name it
  (`(your FACTION's)` / `(YOUR)`); the bare readout for a faction member now prints two
  labelled lines — YOUR stores (material/food, where his own workers eat and deliver) and
  his FACTION's stores (all five fields). The factionless readout is unchanged.
- `gui/NpcHub.java` — Stores panel: the click handler makes the identical writes/messages
  as the text leg; `openStores` lore now names the targets (Material/Food buttons:
  "Designates YOUR chest + your FACTION's" for a faction member, "Designates YOUR chest"
  solo; plot/cancel/prison buttons name the single store).
- `SPEC.md` — §87 documents the fix, the not-the-same-bug analysis, and the untouched law.
- `pom.xml` ×2 + `plugin.yml` ×2 — version 1.5.49 / 1.5.49-hybrid1.

Checked and deliberately NOT changed (same surface, not the same bug):

- `plot`, `prison`, `cancelMode` write resolution — readers match it exactly (above).
- Per-TOWN stores (`/town store`, TownHub, `TownManager.designateStore`) — a different
  bucket system, already canManage-gated and already named ("Designated for <town>.").
- Internal faction writers: Phase 9 seeding, Director auto-chest + its undo — faction-keyed
  on both sides already.
- `NpcManager.setPoint` — points are read only by `designateBuilding`, which is
  faction-only and reads the faction store; a faction member's points land there today.
- COMPANY-owned workers: no player surface designates a company store (company food comes
  through company storage/director rails); `ownerKeyOf` COMPANY reads are untouched.

Untouched law: wage law, 2 food units/day defaults, the 04:00 America/Detroit beat, and the
§82 atomic settlement (judge whole day, settle atomically) — no draw or settlement code
moved; only designation writes and confirmation text changed.

## Tests

- `logic/StoreDesignationTest` (6) — chest targets: solo player → own store only; faction
  member → [PLAYER, FACTION] in that order; never empty, never duplicated, blank keys are
  no target. Single-target resolution pinned on both branches. Confirmation names for both
  fields × both cases; possessive naming both branches.
- `store/StoreKeyAgreementTest` (6) — at the TownStore seam, running the fixed write path
  verbatim and then the draw's own read expression (`storeFor(ownerKeyOf(record))`):
  a faction member's PLAYER-owned worker resolves the designated food chest (Rowan's case);
  a FACTION citizen still resolves the faction store; material agrees the same way; a solo
  player's designation lands in his own store; the verbatim-keying fact the bug rested on
  (a faction-only write leaves the PLAYER store's food ref blank); designations survive a
  save/load round-trip.
- Full suites: **1248/1248 in both trees**, zero pre-existing assertions changed.

## One nuance for the deploy conversation (not a contradiction)

Rowan's record also carries a per-NPC chest (`world;-25;74;-45`), which `foodInventoryFor`
falls back to when the owner store's food ref does not resolve. Whether Rowan's Dec 8 miss
was the store-key bug, an empty/unloaded fallback chest, or a wallet under 25 at 04:00 is
not determinable from the code — all three remain possible. What §87 guarantees is that
from deployment on, `/npc store food` and the Stores panel put the designation in the store
Rowan's draw actually reads first, and the confirmation says so by name.
