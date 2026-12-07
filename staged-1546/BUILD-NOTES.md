# ArgutusNPCs 1.5.46 (§82 + §83 + §84) — the auto-pay fix, zombie citizens, the CEO cap exemption

Built on `gord/industry-sites` @ b413fbd (NPCs 1.5.45). SPEC §82, §83, §84.
Suites: **1211/1211 green in BOTH trees** (1.5.45's 1185 + 26 new: WageDayMathTest 7,
ZombieGuardMathTest +11, BodyReconcileMathTest rewritten to the §83 law,
CompanyEmploymentMathTest +4, PlayerCompanyDirectorMathTest +4). House recipe
(Maven 3.9.11 offline `-o`, MAVEN_OPTS with IPv4 + user.home; JDK 25 vanilla /
JDK 21 hybrid). Jars carry plugin.yml 1.5.46 / 1.5.46-hybrid1 (verified
post-build, inside the jars). No push, no deploy, no live-server contact.

All three items built as specified. Nothing was stopped as unbuildable.

## §82 — the exact runDaily settlement order after the fix

1. `playerCoupleBirths()`, `fosterDaily()`, day-index advance, standing
   maintenance, migration arrivals — unchanged.
2. **Director food pre-pass** (`directorFoodPrePass`, NEW): for every NPC
   faction and every mandated player faction, the SECURE_FOOD step of its
   Director runner runs NOW — same dashboards, same reserve targets
   (`npc-faction.food-reserve-days` / `director.food-reserve-days`, default 5),
   same capital-AI and mandate gates. A food contract's reward leaves the
   treasury here, in the open, before wages are judged.
3. **The judgement** (`judgeWageDay` → `logic.WageDayMath.judge`, NEW pure
   class): the roster is every record the wage loop's main path settles (the
   loop's own classification: no dead/quit/disabled, no bands, no prisoners;
   children/elders/injured/touring keep their own paths; §83 zombies excluded).
   Each due = wage (same modifiers + §57 union floor the loop computes) +
   citizens' admin fee + food draw in items. Owners are judged in roster
   order against the FRESH treasury (§82.3 below) and the edible count of the
   owner's food chest. Verdicts: SETTLED / SHORT. The simulation deducts only
   for SETTLED citizens. Shortfalls are logged immediately, naming names: a
   food-short owner gets `the food chest of <owner> cannot feed its whole
   roster today — <names> will go unfed (atomic settlement: their wages are
   NOT withdrawn — §82)`; a money-short owner gets the matching treasury line
   naming the unpaid.
4. **The wage loop executes the plan.** Children/elders/injured/touring paths
   unchanged in shape, with one §82 rider: the admin fee is taken only on a
   day that actually paid (injured: only when the stipend landed; touring:
   only when the wage withdrawal succeeded). Main path per citizen:
   - SHORT → nothing is withdrawn, nothing is eaten, no fee; the unpaid-days
     machinery (warnings, strikes, migration pressure) runs exactly as for
     any unpaid day.
   - SETTLED → `settleWage`: withdraw, then draw food. If the draw still
     fails (a same-morning race), the wage is **refunded to the owner in
     full on the spot** and the day counts unpaid. A paid-but-unfed wage can
     no longer be destroyed. On success the purse is credited, the day
     counts, and the citizens' admin fee is withdrawn (it was inside the
     precompute).
   - `drawFood` itself is now count-then-take (see seams): a failed draw
     consumes nothing, for every caller.
5. Everything after the loop is unchanged in order — dread/migration,
   standing payouts, caravans — except the **full Director cycle now runs
   with SECURE_FOOD suppressed** (`suppressDirectorFoodStep`, set only around
   `runDaily`'s `directorDaily()` call): the food step already ran in step 2,
   so no faction posts two food contracts in a day from this beat. The §55
   decision passes never route through `runDaily` and are untouched.
   Note: money a settled citizen spends later in the same beat (shops,
   contracts) lands after the judgement and is judged tomorrow — the day is
   judged once, at its start, against fresh figures.

### How the fresh-treasury read works (§82c)

- Judging read: `FactionsHook.treasuryBalanceFresh(factionId)` — invokes the
  already-resolved `unitarySharedRecordFresh` seam on the Factions plugin and
  reads the returned shared record's public `treasury` field. Any failure,
  absence, or null record falls back to the local ledger balance (in a
  no-shared-record world the local copy is all there is — Factions' own
  doctrine).
- Movement path: `treasuryWithdraw` / `treasuryDeposit` now wrap the existing
  local-ledger mutation in the unitary seam: **freshApply → mutate →
  writeThrough**. The hook resolves, lazily and separately (the §71/§80 seam
  pattern), `ArgutusFactions.unitary()` and the service's
  `freshApply(Faction, FactionManager)` / `writeThrough(Faction, FactionManager)`.
  freshApply pulls the shared record over the live faction (Factions' own §5
  judging read), so the balance check inside the withdraw reads the ledger
  the shared record just set; writeThrough merges the mutation back onto the
  shared record under Factions' revision discipline. NPC money therefore
  lands on the shared record the moment it moves.
- Failure posture: a freshApply that throws REFUSES the movement (logged) —
  refuse-don't-guess, a half-applied record is never mutated blind. A
  writeThrough failure is logged; the local mutation stands and Factions'
  own save path runs the same writeThrough, healing it. Seam absent
  (pre-unitary Factions / unitary disabled): both operations degrade to the
  pre-1.5.46 local path exactly.

## §83 — the zombie-existence representation chosen

**A flag on the record, not a state.** `NpcRecord` gains `zombie` (boolean)
and `zombieFleshlessDays` (int), persisted as `zombie` /
`zombie-fleshless-days` (absent keys read as living/0 — the §66/§69
migration pattern). The record's living `NpcState` is untouched by the flag,
so the cure restores it exactly, and role/owner/level/XP/purse ride through
the existence unchanged. A state was rejected: states are mutually exclusive
with the living lifecycle (ON_STRIKE, UNPAID_WARNING…) the cure must restore,
and every state switch in the codebase would have needed a zombie carve-out;
the flag localises the §83 carve-outs to the passes that must exclude a
zombie existence (wage judgement + loop, weekly purse tax, dread/migration,
§37 away-work) — each exclusion is one explicit line.

Wiring: `BodyReconcileMath.Plan.autoCure` is renamed `zombieStands` — a
zombie-only plan keeps the first zombie as survivor (further zombies are
DUPLICATE removals); `reconcileBodies` links it, sets the flag, zeroes the
counter, logs one line, saves. `spawn()` refuses zombie-flagged records, so
no spawn road ever re-bodies an existence as a villager. Targeting:
`NpcManager.onNpcTargeting` (the manager is its own Listener) resolves both
entities to records on any identity road (new `recordOfEntity` helper: map →
PDC → stored ref → name) and cancels when `ZombieGuardMath.blocksTargeting`
judges the pair — both sides linked, zombie body on either side. Sustenance:
`zombieDailyBeat` in the wage loop draws 1 ROTTEN_FLESH via the new
`drawRottenFlesh` (same chest resolution as food); the counter runs through
`ZombieGuardMath.fleshlessDaysAfter` / `starved` against
`zombie.starve-days` (default 3, new config section); starvation clears the
flag and calls `dieNaturally` — the ordinary death settlement, memorial +
waterfall. Sunlight: the §77 shield (`onSunCombustion`) already covers every
identity-linked zombie villager, and a standing zombie is linked by
construction — the shield stays UNCONDITIONAL (Tyler's standing ruling: the
turned do not burn); flesh governs starvation only. Cure: `cureZombie`
clears flag + counter BEFORE `spawn(r)` on the ordinary road (spawn refuses
a flagged record by design), and gains a bodiless-existence road (flag set,
no bodies standing → clear the mark and re-body). §77 transform immunity
untouched.

## §84 — the CEO cap exemption

Config `caps.unlimited-ceos` (UUID string list, default empty, read live,
matched case-insensitively). §76 door: `CompanyEmploymentMath.hireCheck`
gains a trailing `capExempt` parameter (the 13-arg form delegates with
false); the cap gate is the only gate lifted. §78 Director:
`PlayerCompanyDirectorMath.effectiveCap(cap, exempt)` (MAX_VALUE when
exempt) feeds the per-company snapshot AND the shed loop's cap variable in
`runPlayerCompanyDirectors`; reserve-based shedding (`shedNeeded`) is
untouched, so an exempt company still sheds a roster it cannot afford. The
NPC-company director's cap (NPC companies have no player CEO) is out of
scope and unchanged, as is `/npc hire`'s separate CapChecks path (not a
company door).

## Seams invented (complete list)

1. **Factions unitary treasury seam** (FactionsHook): lazy reflective
   resolution of `unitary()` + `freshApply`/`writeThrough`, following the
   file's own §71 tradition-seam pattern; degrades to the local path when
   absent.
2. **`WageDayMath`** (new pure class): the judge-before-spending simulation;
   the manager executes its verdicts.
3. **Food-draw extraction** (NpcManager): `foodItemsFor` (the judged draw
   size), `foodInventoryFor` (the chest a record eats from), `countEdible`
   (non-destructive count). `drawFood` rebuilt on them as count-then-take —
   this also fixes the old partial-eat for children/elders/injured draws.
4. **Director food pre-pass + suppression flag**: `directorFoodPrePass()`
   replicates the two runners' SECURE_FOOD gates at the top of `runDaily`;
   `suppressDirectorFoodStep` keeps the later full cycle from double-posting.
5. **`recordOfEntity`** (NpcManager): any-identity-road entity → record
   resolution for the targeting handler, mirroring `reconcileAllBodies`'
   resolution order.
6. **`capExemptCeo`** (NpcManager): the §84 config read, shared by the §76
   check and the §78 Director.
