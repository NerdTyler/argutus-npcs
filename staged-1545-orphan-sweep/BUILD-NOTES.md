# ArgutusNPCs 1.5.45 (§51.10) — identity reconciliation: one record, one body

Built on `gord/industry-sites` @ 156209e (the verified 1.5.44). SPEC §51.10.
Suites: **1185/1185 green in BOTH trees** (1.5.44's 1174 + 11 new
BodyReconcileMathTest). House recipe (Maven 3.9.11 offline; JDK 25 vanilla /
JDK 21 hybrid). Jars carry plugin.yml 1.5.45 / 1.5.45-hybrid1 (verified
post-build). No push, no deploy, no live-server contact.

## Root cause (found in code, not just netted)

Three cooperating defects, all in `NpcManager`'s entity model:

1. **The map was treated as an existence proof.** `entityToRecord` is a
   LOADED-entity index: it only ever holds bodies that are loaded right
   now and linked (minted by `spawn()`, or adopted from their PDC stamp
   by `adopt()` at enable / chunk load). But `spawn()`'s guard
   (`entityOf(r) != null`) and `onChunkLoad`'s respawn pass
   (`!entityToRecord.containsValue(r.id())`) both read "no map entry" as
   "no body exists". A record whose body stood in an UNLOADED chunk away
   from its anchor (villagers wander; anchors are homes) had no map
   entry — so when the ANCHOR chunk loaded, the respawn pass minted a
   SECOND body. The map then held both (`adopt()` links any PDC body it
   meets; nothing ever asked "does this record already have one?"), and
   each body lived, died and turned independently. This is the duplicate
   generator behind both brawls (2026-12-06 13:37 and 20:26) and the
   double memorials 1.5.39 stopped from double-settling.
2. **Transforms orphan by UUID.** A villager→zombie-villager conversion
   replaces the entity under a NEW entity UUID. A body turned before
   §77 (1.5.38) could be left with no working linkage: §77's
   transform-cancel and sun-shield checks keyed only to the entity map
   and the PDC stamp (`onInfectionTransform`, `onSunCombustion`), and a
   zombie whose only surviving identity was its custom NAME (Dagna,
   Onira, Tide, Mashka, Coral, Sigrun on vanilla) was invisible to both
   — not sun-shielded, not findable by linkage, and free to attack the
   town on chunk load while its record lived in the duplicate villager
   body defect 1 had minted. (Dagna's villager body died in the first
   brawl while zombie Dagna persisted — two bodies, one record.)
3. **The §77 cure could mint body #3.** `cureZombie` on a record with a
   living body plus a turned duplicate removed ALL map entries for the
   record and respawned — unlinking the living body (instant orphan)
   and minting a fresh villager beside it.

## The fix

**Identity is three roads** (new pure verdicts in
`logic/BodyReconcileMath`, manager gathers and executes): the entity
map, the PDC stamp, the record's stored entity ref (UUID roads) — plus
the display name (name road: colour-stripped head before the " — "
separator of the plugin's own display format must be the record's name
or name + title; the separator is required, so a plain name-tagged
vanilla mob is never claimed).

- **Reconciliation sweep** (`reconcileBodies` / `reconcileAllBodies`):
  runs at enable, on chunk load for every record the chunk touches
  (before the respawn pass), and on the minute beat (guarded — a sweep
  failure logs a WARNING and never takes the daily cycle down). Per
  record, bodies are judged in preference order (UUID-linked first,
  villagers before zombies, then UUID order): exactly one body
  survives, the healthy villager. Extras are removed with
  `Entity.remove()` — no EntityDeathEvent, so NO memorial, NO estate
  waterfall, NO drops, NO NPC_EVENT died line; one INFO line per
  removal (`record`, entity type/UUID, reason `duplicate` |
  `orphan-zombie`). A zombie-only record is AUTO-CURED: zombie
  removed, villager respawned at the anchor via the ordinary spawn
  path (profession/role from the record), state ACTIVE — §77 fulfilled
  retroactively for pre-§77 orphans. Auto-cure respawns only for
  ACTIVE / UNPAID_WARNING; for other living states the turned body is
  removed and the ordinary missing-body roads re-body the record under
  its own rules (logged). A DEAD record's bodies are removed as
  residue — the death and memorial stand; the sweep never resurrects
  (the §77 cure remains the deliberate road back). QUIT / DISABLED
  records are untouched. Idempotent by construction.
- **Spawn lock:** `spawn()` identity-scans the anchor's loaded world
  on every road before minting; any matching body blocks the spawn
  and hands the record to reconciliation instead. (The auto-cure's
  respawn re-enters with no body standing and proceeds.)
- **§77 hardening:** `onInfectionTransform` and `onSunCombustion` now
  judge linkage via `identityLinked` — map, PDC, or name — and a
  name-road match re-links the entity into the map on the spot
  (self-healing linkage). An orphan can never be treated as a wild
  zombie villager again.
- **Cure hardening:** `cureZombie` gathers the record's whole loaded
  body set first (standing gate extracted unchanged into
  `cureStanding`). Living body + turned body → orphan removal only:
  every orphan zombie removed silently, the living body never
  unlinked, nobody respawns. Otherwise the ordinary §77 road, now
  removing EVERY turned body rather than the first one found. The
  no-body refusal texts are unchanged.

## Tests (BodyReconcileMathTest, 11)

Villager+zombie → villager survives, zombie removed as ORPHAN_ZOMBIE,
no auto-cure (the manager's removal is `Entity.remove()`, which cannot
enter the death pipeline — silence is by construction); two villagers →
extra is DUPLICATE; preference order decides the survivor; zombie-only
→ auto-cure plan (one and two zombies); idempotence (plan over its own
result is empty); spawn blocked by any matching body, either kind,
linked or not; name-matched orphan is linked for §77 (feeds
ZombieGuardMath's sun/transform verdicts true); the name road matches
the plugin display format incl. titles and multi-word names, and
rejects bare name-tags, strangers and prefix lookalikes; the
cure-orphan verdict fires only when both bodies exist.

## Deploy notes

- No config changes; no data migration. The first boot reconciles
  whatever is loaded; bodies in unloaded chunks are reconciled when
  their chunk next loads (the standing §77 limit — loaded bodies are
  where duplicates do their damage).
- Gord's NoAI-frozen orphans on vanilla are ordinary loaded zombie
  villagers to this sweep: on the first pass after deploy they are
  removed as `orphan-zombie` (or auto-cured if a record has no living
  body) — no manual cleanup needed.
- Watch the log on first boot for `body reconciliation: removed …`
  lines — one per duplicate/orphan found, and the auto-cure respawns.
