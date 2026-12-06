# §70 — The Construction Law: a started build does not stop (NPCs post-train wave)

**Tyler's order, main chat, 2026-11-29 18:25 EST:** "once started
let it continue even if players build something or remove
something, especially if its just a tree or bush or something.
they might be doing it to get it out of the way."

**Status:** DESIGN ONLY — commissioned 2026-11-29. This brief
reserves **§70**; SPEC.md gains the section when §70 builds, in
the post-train wave (the parity audit is running on the train's
final code — no behaviour code enters under it). Do NOT edit
SPEC.md from this brief. Builds on the post-train tree, both
variants, staged per the batch convention.

**The incident behind it (diagnosed live, 2026-11-29):** Tyler
felled a tree at his capital's plot and the CITIZEN_HOUSE build
appeared to stop. The diagnosis read the live data: the project
was ACTIVE at 71/98 placed, its next layout entry was the first
OAK_PLANKS entry, the material chest held **zero** oak planks,
and the project's `contractPostedFor` read OAK_PLANKS — the
engine had hit a material stock-out and halted the *whole build*
at the first unpayable entry, never even looking at the entries
behind it. The tree was innocent of that stall. But reading the
stall against the law exposes the real foliage defect too: had
that tree stood in a not-yet-placed footprint cell, `placeOne`
would have skipped those entries **permanently** — silent holes
in the finished house. Both defects are §70's to kill.

All mechanics below are grounded in the shipped code:
`build/BuildEngine` (`placeOne`, `stepProject`,
`remoteStepProject`, `maybePostShortfallContract`, the §60
scan/repair pair), `build/SitePrep` (§35), `logic/TerraformMath`
(the protection predicates and the natural-materials whitelist),
`logic/MaintenanceMath` (§60 diffing), `logic/NeedsMath`
(the Town Needs bill), and the project readouts (`NpcManager.
projectLines`, `gui/NpcHub.openProjects`, the §45 Town Needs
pair).

---

## 0. The law

**L0 — the law, verbatim in effect.** Once a project has
started, it continues until it is complete or lawfully stopped
(§70.5). The world changing under it is never a stop:

- A player **removing** blocks at the site — plan blocks,
  foliage, terrain — never halts construction.
- A player **placing** blocks at the site — in the footprint,
  on top of placed work, anywhere — never halts construction.
- **Foliage removal is a non-event.** A tree or bush the plan
  expected to clear, already gone when the builder arrives,
  reads as already-cleared. A player felling a tree on the plot
  may be *helping*; the build treats their work as its own
  prep, shrunk.
- A **material stock-out** idles a build only when nothing it
  still owes is payable from stock on hand — and idling is not
  stopping: the project stays ACTIVE, its contracts stay
  posted, and it resumes the step stock returns.

"Construction stopped" is never the outcome of a player's
edits. The sections below name how each case resolves; §70.5
names the short list of things that still stop a build, and
player edits are not on it.

## 1. Grounding — what the shipped engine does today

Verified against `plugin-vanilla-build` sources (the hybrid
tree is identical but for the API surface):

1. **Strict layout order, monotonic cursor.** `placeOne` walks
   the persisted `blocks` string from the persisted `placed`
   counter. Nothing behind the cursor is ever revisited.
2. **Obstruction = permanent skip.** A target cell whose block
   is not in `BuildEngine.REPLACEABLE` — {AIR, CAVE_AIR,
   SHORT_GRASS, TALL_GRASS, FERN, LARGE_FERN, SNOW, DEAD_BUSH,
   DANDELION, POPPY, OXEYE_DAISY, AZURE_BLUET}; **logs and
   leaves are not in it** — is passed over with `placed++;
   continue`, commented in code "skipped permanently
   (conservative: never replace an existing block)". The plan
   block is never built. No record of the skip survives.
3. **Stock-out = whole-build halt.** When `consume` fails on
   the current entry, `placeOne` posts the shortfall contract
   and returns `false`; the live step ends and the §37 remote
   step breaks its loop. Every later entry — payable or not —
   waits behind the one missing material.
4. **Removed plan blocks are invisible.** The cursor never
   goes back, so a placed block broken by a player mid-build
   is simply absent from the finished building. §60
   maintenance diffs recorded maps only for **COMPLETED**
   buildings (`scanProjectDamage` is invoked on completed
   projects), so the hole is permanent until completion —
   and completion itself never notices it (point 5).
5. **Completion = cursor exhausted.** `completeProject` fires
   when `placed >= blocks.length` — all entries *visited*,
   not all entries *standing*. A house can complete with
   skipped holes and still mint its §52 units.
6. **SitePrep runs once.** §35 prep (`SitePrep.
   prepareBuilding` / `prepareRoad`) fells trees and levels
   at project start, inside the faction's own claims, under
   TerraformMath's three-layer protection (Core placed-block
   registry + seed-diff oracle + tree rule over the natural
   whitelist); with no protection layer available prep
   disables itself — "protection is not optional". Prep
   never runs per step, so anything growing, standing, or
   placed in a cell after start is the build's problem, and
   today the build's answer is point 2.
7. **The §60 rails already exist.** Completed buildings carry
   a persisted repair bill (`repair-blocks`, encoded entries)
   fed by a round-robin scan (`maintenance-scan-cap`, default
   2048 entries per Director pass, loaded chunks only —
   unobserved is unknown, never damage). `repairStepProject`
   restores into REPLACEABLE cells only, consumes from the
   town material chest, and treats a cell occupied by a
   different solid as **altered: hands off, never billed**.
   Shortfall contracts dedupe per project through a single
   string key (`contractPostedFor` for builds,
   `repairContractPostedFor` for repairs), qty 64 at
   `DeliveryMath` prices, §52 escrow-first, delivery-stamped
   (§67) to the project's own town chest.
8. **Rates.** Live steps place one block per
   `building.blocks-per-hour` (120 → one per 30 s) behind a
   builder-presence gate; the §37 remote step places a
   budgeted number per daily pass with no presence gate.
   §70 changes neither rate nor gate.

## 2. The model change — from a cursor to a bill

§70 keeps the cursor and adds the missing half of the truth,
in the §60 shape:

- **`placed`** stays the high-water cursor: entries before it
  have been *visited*.
- **`pending-blocks`** (new persisted field on the project,
  space-joined encoded entries, exactly the `repair-blocks`
  encoding) is the project's **construction bill**: entries
  visited but not standing — skipped, unpayable, or knocked
  out after placement. Absent field = empty bill; old saves
  load unchanged.
- **`held-entries`** (new persisted field) records pending
  entries the builder's hands are off (§70.2 protected
  classes), encoded `x,y,z,MATERIAL>STANDING` so the readout
  can name what stands in the way. A held entry is also on
  the construction bill; the held set is its annotated
  subset.
- **Completion** is redefined (§70.6): cursor exhausted AND
  bill empty-or-held-only AND a verification scan finds the
  recorded map standing. *All entries standing, not all
  entries visited.*

The step algorithm (`placeOne`, reworked; the pure planning
half lives in a new `logic/BuildMath` so it pins without a
server, mirroring `MaintenanceMath` / `NeedsMath`):

1. **Bill first.** Each step attempts the construction bill
   in bill order before touching the cursor — what the build
   already owes is older work than anything new.
2. **Then the cursor**, advancing through unvisited entries.
3. **Bounded scan.** One step attempts at most
   `building.skip-window` (default **64**) entries past its
   last placement across bill + cursor combined, so a deep
   stock-out cannot make a step scan a 2,000-entry layout
   end-to-end (the per-entry chest probe is the cost being
   bounded). Unattempted entries are simply not visited yet.
4. **Every failure is a bill entry, never a return-false.**
   An entry that cannot be placed this attempt — obstructed
   and not clearable, unpayable, liquid in the cell, chunk
   unobserved — joins (or stays on) the bill and the scan
   moves on. A step that places nothing changes no state:
   the project idles, ACTIVE, exactly as it does today when
   no builder is present.

Both steppers (live `stepProject`, §37 `remoteStepProject`)
run the same reworked core, as they already share `placeOne`
today. SHIPBUILD consume-entries (`C:MATERIAL`) and TUNNEL
excavation entries (`R:`) flow through the same bill: a
shipbuild stock-out pends its consume entry and the scan
continues; excavation entries never stock out, and their
lava/water rule is untouched (§70.5).

## 3. Case 1 — Foliage in a footprint cell

**Resolution: the builder clears foliage at the step that
needs the cell; a player who cleared it first is a non-event.**

- **The foliage set** (one definition, shared): everything in
  `BuildEngine.REPLACEABLE` (already clearable today) ∪
  `SitePrep.VEGETATION` (the broader plant list — tulips,
  orchid, allium, sunflower, lilac, rose bush, peony,
  torchflower, pitcher plant, vine, glow lichen, sweet berry
  bush, and kin) ∪ every material with
  `TerraformMath.isLog(m) || isLeaves(m)` that appears in
  `TerraformMath.DEFAULT_WHITELIST` — the natural logs and
  leaves of every wood type. **Stripped logs are not
  foliage**: the whitelist deliberately excludes them (an axe
  made them — they are player work, §70.4). The set lives in
  one home (`TerraformMath` or `BuildMath`) that SitePrep and
  BuildEngine both read; today `SitePrep.VEGETATION` is
  private to SitePrep, and §70 hoists it rather than copying
  it.
- **The act is cell-local.** When a step's target cell holds
  foliage, the builder sets it to AIR and places the plan
  block **in the same step** — clearing is not separately
  rate-charged (a tree in every cell must not halve the
  build's pace). There is no flood-fill: only the layout's
  own cells are ever cleared. A trunk whose upper logs never
  intersect a cell is scenery; trunk cells clear one by one
  as the layout reaches them. SitePrep's whole-tree felling
  stays a start-of-project act; §70 adds the per-step
  remainder for whatever prep missed, whatever grew back,
  and whatever stood in a cell prep's budget never reached.
- **Protection still governs.** Per-step clearing judges the
  cell through `TerraformMath.removalRejection` with the
  project's faction facts (own claims, block-entity,
  Core registry, seed-diff) whenever the protection layers
  are available — the same predicate prep uses. Any
  rejection → the cell is **not** cleared; the entry pends
  as held (§70.4). If no protection layer is available,
  foliage clearing stands down entirely — prep's posture,
  inherited verbatim: *protection is not optional*. The
  named edge is a player-planted sapling grown into the
  footprint: registry and seed-diff judge it, doubt protects
  it, and it pends as held rather than being felled on
  suspicion. Foliage clearing also follows the terraform
  master switch (`director.terraform.enabled` and the
  per-faction toggle): a faction that turned prep off gets
  pending foliage, not a builder who fells against orders.
- **Drops ride prep's haul rail.** Cleared logs accumulate
  and route to the project's material chest
  (`storeForProject`, the §36 town store) exactly as
  `SitePrep.routeHaul` does; logs that don't fit drop at
  the cell (prep drops at the stump); **leaves and plants
  vanish** — leaves by prep's standing ruling, plants
  because cell-clearing is not earthworks and hauls nothing
  but logs.
- **The player's axe is a non-event by construction.** If a
  player fells the tree first, the cell reads AIR (already
  REPLACEABLE) when the step arrives and nothing anywhere
  records that anything happened. There is no code path
  that distinguishes "prep cleared it", "the builder
  cleared it", and "a player cleared it" — which is the
  point of the law.

## 4. Case 2 — A player-placed block in a footprint cell

**Resolution: the builder removes the obstruction and
places the plan block — except the protected classes, which
pend as held and are never touched.**

The shipped permanent skip is the defect this case replaces.
Under §70 every non-REPLACEABLE cell occupant is classified
by a pure predicate (`BuildMath.clearableClass`, judging the
standing material plus the TerraformMath facts) into:

- **CLEAR** — foliage (§70.3), or an ordinary solid. The
  builder removes it and places the plan block in the same
  step. This includes a block the Core registry records as
  player-placed: the registry protects player work from
  *terrain prep* (§35); it does not outrank the project's
  own recorded layout, which predates the edit. Tyler's law
  names this case directly — "even if players build
  something" — and a player who walls off an active,
  visibly-rising build has built into the plan's way.
- **HELD** — the builder's hands stay off; the entry joins
  the bill as held (recorded in `held-entries` with the
  standing material named) and the build continues with
  everything else. The held classes, exhaustively:
  - **Any block entity** (TileState): chests, furnaces,
    signs, spawners, beds, banners, skulls — **a placed
    chest is never opened, read, spilled, or voided by the
    build**. Its contents are not the build's business.
    This is §60's BLOCK_ENTITY posture and §35's, kept.
  - **Unbreakables**: bedrock and its kin.
  - **Another plan's cells**: any cell recorded in a
    COMPLETED project's block map (§60's records) or in
    another ACTIVE project's layout. Plan-vs-plan resolves
    first-come; the later plan pends, never demolishes.
  - **Liquid** (water/lava) standing in the cell: nothing
    can be placed into it; the entry pends until the cell
    drains or dries, held if it never does.
  - **Cells outside the faction's own claims** (prep's
    rule, kept) and **foliage the protection layers
    reject** (§70.3).
- **Drops.** A removed obstruction that the Core registry
  proves player-placed **drops at the cell** — it is the
  player's property, recoverable where it stood, never
  silently destroyed. An unrecorded solid vanishes (it
  reads as terrain, and prep's spoil precedent hauls only
  naturals — §70.3 already routes those). No obstruction
  drop ever enters the material chest.
- **Visibility.** The first time an entry is held, the
  project emits an `NpcEvents` line naming the project, the
  cell, and what stands in the way (deduped per
  project+cell while continuously held) — a player learns
  their chest is in the doorway from the same event
  surfaces everything else uses (§70.10). Moving the chest
  frees the entry at the next step that attempts it; no
  human has to tell the build.
- **Switch.** `building.clear-obstructions` (default
  `true`) restores the conservative posture for CLEAR-class
  solids if Tyler ever wants it — but as *pending*, never
  again as permanent skips: the bill is §70's regardless of
  the switch.

## 5. Case 3 — A player removes a block the build already placed

**Resolution: the build re-places what's missing, found by
the §60 scan turned on ACTIVE projects.**

- **Detection reuses §60 wholesale.** `scanProjectDamage`
  already diffs any project's recorded map against the live
  world (round-robin window, `director.maintenance-scan-cap`
  per pass, loaded chunks only); §70 runs it for ACTIVE
  BUILDING projects on the same Director surfaces and
  cadence §60 already runs on (the daily cycle and the §59
  decision passes). The fold-in is restricted to the
  **visited prefix** (entry index < `placed`): entries never
  visited are the cursor's business, not damage. A visited
  entry observed missing joins the construction bill; a
  visited entry observed **altered** (a different solid
  stands there) also joins the bill, and §70.4's classifier
  judges the standing block when the bill is worked.
- **The named divergence from §60.** After completion,
  altered means hands-off forever (§60's shipped rule,
  unchanged). *During* construction the plan outranks the
  edit: an altered cell is cleared and re-placed unless the
  standing block is a §70.4 held class. The boundary is the
  completion flip (§70.9) and it is deliberately sharp.
- **Cost arithmetic.** The scan cap (2048 entries/pass)
  against the build rate (120 blocks/hour): the capital's
  98-block house is swept whole on every pass with ~20×
  headroom; a ~2,000-block great project sweeps whole at
  cap; beyond cap, the round-robin covers the visited
  prefix within ⌈visited / 2048⌉ passes while construction
  adds at most 120 new visited entries per hour. The scan
  outruns the build by an order of magnitude at every
  realistic size; no new budget is needed.
- **Material accounting is honest double-pay.** Re-placement
  consumes from the project chest through the same
  `consume` call as first placement — the town pays again
  for a block a player broke, and the broken block's drop
  was the player's salvage. If the chest can't pay, §70.6
  governs the entry (it pends; its contract posts; §70.7's
  clock runs). Nothing about a removal halts anything else.
- **Self-healing closes the loop.** If anyone — a player,
  the Director's own later step — restores the cell before
  the bill is worked, the next scan reads it intact and the
  entry leaves the bill unworked, exactly §60's
  off-the-bill rule.

## 6. Case 4 — Material stock-out: keep building what's payable

**Resolution: a stock-out pends the entries it starves and
the build continues with every entry it can pay for; it
idles only when nothing pending is payable.**

This is the mechanism that stopped the capital's house
(§0), read against the law: the shipped halt-at-first-
unpayable-entry is the defect. Under §70's step model (§2):

- An entry whose material the chest can't pay joins the
  bill, its shortfall contract posts (the shipped
  `maybePostShortfallContract` rail, unchanged in price and
  funding), and the scan moves to the next entry **within
  the same step**. The step ends on a placement, on its
  budget (remote step), or on the skip-window bound — never
  on a refusal.
- **Pending-first ordering** (§2) means the moment stock
  lands — a hauler's delivery, a player's deposit, §70.7's
  import — the next step works the bill before new layout.
- **Ordering risk, argued.** Layout order is structural in
  appearance only: every entry's cell and material are fixed
  in the recorded layout, and `setType` placement simulates
  no support physics, so the *final standing set is
  identical* whatever order entries place in. What skip-
  ahead changes is the mid-build silhouette — a roof plane
  can hang before its last wall block lands. Completion
  correctness is what the law protects, and it is order-
  independent here. The real costs of skipping are scan cost
  and contract spam, and both are bounded: the skip-window
  (default 64 attempted entries per step) caps the scan,
  and the dedupe set (below) caps contracts at one per
  material per project. A bounded window was chosen over
  unbounded skipping for exactly those two costs — not for
  looks.
- **Dedupe becomes a set.** `contractPostedFor` today holds
  ONE material name; a build short on planks *and* glass
  can only have one contract on the board. §70 makes the
  key set-valued (comma-joined material names; a legacy
  single value parses as a one-element set): one open
  contract per missing material per project, each riding
  its own §70.7 clock. A material leaves the set when an
  entry of that material places again, so a later second
  stock-out of the same material can post afresh. The
  shared helper's compare becomes set-contains; §60's
  `repairContractPostedFor` takes the same set semantics
  (its step behaviour is otherwise untouched — §70 governs
  builds, and §60's per-step stall already resumes next
  pass without halting anything else).

## 7. Case 5 — The buy clock: "if it doesn't get it in enough time, it will buy it"

**Tyler's addition, main chat, 2026-11-29 18:28 EST:** "if it
doesnt get it in enough time, it will buy it." A build's
missing material doesn't wait forever on the chest or on a
hauler: past the deadline, the town buys it and construction
proceeds.

### 7.1 The verdict — the buy-it rule already exists on this rail

**§50 VERDICT: COVERED.** Traced end to end in the shipped
sources; the capital house's OAK_PLANKS ×64 contract is
exactly the shape §50's import pass selects:

1. **Posting.** A stock-out in `placeOne` calls
   `maybePostShortfallContract` (`BuildEngine.java:615, 642`),
   which posts through `CompaniesHook.postDeliveryContract`
   (`CompaniesHook.java:242`) with posterType **FACTION**,
   kind **DELIVERY** (forced in the hook), item = the missing
   material, amount **64**, description **`"Town project
   supply: " + template`**, reward at `DeliveryMath` prices,
   expiry **72 hours** (`BuildEngine.java:662`); the
   Companies `Contract` constructor stamps it **OPEN**
   (`Contract.java:66`).
2. **Selection.** `NpcManager.directorDeadlineImports`
   (`NpcManager.java:4805–4820`) walks
   `companies.openContracts()` and keeps contracts that are
   FACTION-posted by this faction, DELIVERY, OPEN,
   unaccepted, undelivered, and whose description starts
   with `"Director materials for "` **or
   `"Town project supply: "`** — the javadoc says it in so
   many words: "Director-posted or BuildEngine-posted; the
   two description prefixes are the whole Director family"
   (`NpcManager.java:4789–4795`). The engine's contracts are
   not merely eligible; they are named.
3. **The clock.** `TradeMath.deadlineHit` (`TradeMath.
   java:58`) fires when a remainder is owed and the
   contract's whole-wall-clock-day age reaches
   `director.procure-after-days` — **default 2 days**
   (`NpcManager.java:4809`). The 72-hour contract expiry
   leaves a full day of window after the 48-hour deadline.
   `directorTrade` runs on every Director pass (the 04:00
   cycle, the §59 decision passes, manual passes) under the
   same mandate/AI gates as contract posting — the
   capital's VICEROY Director with town AI on is inside
   them.
4. **The price fence.** The import unit price is
   `max(importMult × market, the contract's own unit
   price)` with `director.import-price-mult` default
   **1.5** (`TradeMath.java:17, 79`; `NpcManager.
   java:4810`) — an import never undercuts the contract it
   replaces, so the buy clock can never make the Director
   the rational first resort over a real hauler.
5. **Delivery.** `importChestFor` (`NpcManager.
   java:4871`) resolves a `"Town project supply: "` contract
   to the ACTIVE project of that faction and template and
   returns **the project's own store chest** — the same
   chest `placeOne` consumes from. The pass withdraws the
   cost from the treasury as a burn (no counterparty),
   cancels the contract so it can never also be filled,
   refunds its escrow, `addItem`s the goods into that chest
   (`NpcManager.java:4850–4858`), and clears the project's
   posted-flag (`clearEngineContractFlag`, `NpcManager.
   java:4888`) so a remainder can re-post. The build's
   pending entries then place on the next step, because the
   chest they draw from now holds the goods.

So §70 does not build the buy-it rule; it **names** it
(§70.7.2) and repairs three edge gaps where the shipped
chain breaks (§70.7.3).

### 7.2 The clock, named

- **Start.** The clock starts at the shortfall contract's
  `createdAt` — the first failed placement that posted it.
  Under §70's bill model that is the same instant the first
  entry pends for stock: posting *is* the shortfall's
  public birth, and TradeMath already rides the contract's
  own clock. There is one clock per material per project
  (the §70.6 dedupe set carries one contract per material).
- **Length: §50's shipped 2 full days, kept.** A §70-
  specific shorter clock was considered and rejected. A
  house places in ~50 minutes of builder time, but real
  builds already wait on presence gates and away-work
  budgets measured in days, and under §70.6 the two days
  cost the build *nothing but the starved entries
  themselves* — everything payable keeps rising meanwhile.
  Against that, the contract market needs a real chance to
  fill: the price fence exists so imports never undercut
  haulers, and a hair-trigger clock would quietly repeal
  it, making the Director the default supplier and the
  board decorative. For a multi-day great project, two
  days is proportionally small. One clock, §50's, already
  config (`director.procure-after-days`).
- **Composition.** Pending entries (§70.6) + the purchase
  deadline (this section) bound every material's worst
  case to *deadline + one step*: stock or hauler cures it
  sooner, the import cures it at the deadline, and the
  bill-first step places it immediately after. A build's
  worst case is a delay, never a stall.
- **Who pays.** The faction treasury, at the §70.7.1 fence,
  money burned to no counterparty — §50's shipped rule.
  Player-faction Directors spend inside their daily budget
  and per-action caps above the reserve floor; NPC
  Directors against the reserve floor alone (the shipped
  `importQuote` bounds, `TradeMath.java:97`).

### 7.3 The three edge gaps, and §70's fixes

- **GAP-1 — partial delivery is import-proof.** The
  selection skips any contract with `delivered() > 0`
  (`NpcManager.java:4814`): a hauler who delivers 63 of 64
  leaves a remainder no import will ever cover.
  **Fix:** the deadline verdict stops excluding partial
  contracts — `TradeMath.remaining` already computes the
  owed slice, and an unaccepted OPEN contract can be
  cancelled and its remainder imported exactly like a
  whole one. **Accepted** contracts stay untouchable
  (Republic law: a poster cannot cancel an accepted
  contract — the shipped comment stands); for those, the
  deadline's arrival is logged in the Director's briefing
  on the existing activity-log rail, and the shortfall's
  effective deadline extends to the contract's own 72-hour
  expiry, at which point GAP-2's fix lets the engine
  re-post and the fresh contract runs its own clock.
  Worst case for an accepted-and-abandoned contract:
  72 h + 2 days, bounded and named — never forever.
- **GAP-2 — the dedupe flag outlives its contract.**
  `contractPostedFor` is cleared only at project creation
  (`BuildEngine.java:438, 492, 943`) and after a successful
  import (`NpcManager.java:4898`) — never when a hauler
  fills the contract, and never when it expires
  (Companies flips it EXPIRED at `CompanyManager.
  java:1603` and NPCs is not told). A second stock-out of
  the same material in the same project is then suppressed
  by the dedupe compare (`BuildEngine.java:644`) — no
  contract, no import, a silent wait with no clock at all.
  **Fix (flag hygiene):** when the stall path finds the
  chest short and the flag (set) names the material, it
  verifies the board — a live OPEN/ACCEPTED contract
  carrying this project's prefix and item — before
  honouring the dedupe. No live contract → the flag is
  stale → the material leaves the set and re-posts on the
  spot. Local to the engine, no Companies change.
- **GAP-3 — delivery can feed the wrong twin.**
  `importChestFor` and `clearEngineContractFlag` match
  projects by **template name alone**; two ACTIVE
  same-template projects in one faction (two CITIZEN_HOUSEs
  in two towns) can see the import land in the first
  match's chest and both flags clear, while the stalled
  twin re-stalls and re-posts. Self-correcting over
  passes, but the first buy can feed the wrong chest.
  **Fix:** prefer the project whose store chest equals the
  contract's §67-stamped delivery point (the stamp already
  rides every engine contract); template match remains the
  fallback when no stamp resolves.

### 7.4 When the treasury can't cover it

The import is sliced by `importQuote` to what the caps
allow: a partial slice buys what fits, cancels the
contract, and the remainder re-enters the normal flow —
re-posted at the next stall, its clock restarting with the
new contract. If the treasury sits at or below the reserve
floor, the quote is zero and the contract simply stands,
pass after pass, until it expires at 72 hours — where
GAP-2's hygiene lets the engine re-post and the clock runs
again. So the deadline **slips; it does not disappear, and
it never reaches through the floor**: §70 does not let a
roof bankrupt a town, and it creates no credit, no debt,
and no priority queue among starved materials beyond the
shipped oldest-contract-first order. The build idles on
that one material; its other entries, its town, and its
Director all keep working. That is the whole of the
interaction — no new economy was needed, and none is
designed.

## 8. What still stops a build

The survivors, named so the law is never read as "nothing
can ever stop":

- **Governance.** Cancellation, pause, and abandonment by
  the town/Director rails that own the project (§30.5
  pause/resume, §30.8 abandon/demolish) — human and
  Director acts, untouched. A project never approved was
  never started and is outside the law entirely.
- **Geology.** A TUNNEL/SUBWAY excavation entry that hits
  lava or water sets the shipped terminal **BLOCKED**
  state and reports (`BuildEngine.java:585`) — the ground
  refused, not a player.
- **The world ending.** An origin whose world is gone:
  the live step CANCELS (shipped), the remote step waits
  silently for a world that may return (shipped).

And the non-stops, in so many words: **builder absence**
is a pace gate (the project stays ACTIVE; the §37 pass is
the backstop), **stock-out** is an idle (§70.6–70.7), and
**any block placed or removed by any player at any cell of
the site is not on this list and never joins it.**

## 9. §60 interplay — the handoff at completion

§60 and §70 are the same instinct at two ages of a
building: the plan outranks the world's edits while the
build is young; the recorded map is defended once it is
done. The seam is the completion flip, and §70 defines it:

- **Completion judge.** A project completes when (a) the
  cursor has swept the full layout, (b) the construction
  bill holds no unheld entries, and (c) a verification
  scan — the §60 scan, run on the Director passes —
  finds no missing entries among **observed** cells.
  Unobserved cells (unloaded chunks) defer the verdict to
  a later pass: under §60 unknown is not damage; under
  §70 unknown is not *standing*, either. In practice the
  builder's presence loads the site; the verdict lands on
  a subsequent pass at the latest.
- **Completion with holds.** If every remaining bill entry
  is **held** (§70.4), the project completes *with holds*:
  state COMPLETE, `held-entries` persisting on the record.
  A building is not hostage to a player's chest standing
  in one cell. From the flip, §60 treats held cells
  exactly as altered — reported, hands off — and §52 unit
  minting proceeds on the template as shipped (a held cell
  inside a unit is §60-altered from that unit's first day;
  named, accepted).
- **The handoff is clean by construction.** §70's
  completion definition guarantees the bill is empty of
  everything but holds at the flip, so §60 inherits
  nothing but the recorded map it already reads. Damage
  an hour after the flip is maintenance under §60's rules
  — including its hands-off altered rule, so a swap made
  an hour *after* completion stands where the same swap
  an hour *before* would have been cleared under §70.5.
  The boundary is the state flip; it is named here as the
  known seam, not discovered later as a bug.

## 10. Parity — surfaces

§70 needs no new surface. Its three touch-points are
existing pairs, each fed by one source — the §45 pattern,
where parity holds because both legs render the same
report:

- **Town Needs** (TownHub GUI panel ↔ `/town needs` text):
  `NeedsMath.remainingBill` becomes bill-aware — a
  project's needs are its cursor-remaining entries **plus**
  its construction bill (deduped by entry), and held
  entries gain their own line naming the obstruction
  ("held: OAK_LOG — a CHEST stands in the way"). Both legs
  change together because both render the one NeedsMath
  report; neither leg is touched independently.
- **Project lines** (`NpcManager.projectLines`, feeding
  both the NpcHub Great Projects lore and the text project
  readout): the per-project line gains the standing count —
  "83/98 standing · 3 pending · 1 held" — from the one
  manager source both legs already consume.
- **Events**: the first-hold line (§70.4) and §50's import
  lines ride `NpcEvents` and the Director activity log,
  which the Gazette and event surfaces already render on
  both legs. Parity by construction; no new log, no new
  panel.

The standing rule, stated for the build: **any §70 surface
ships both legs in the same change or it does not ship.**
If implementation finds a readout this design missed, it
follows the same rule or it waits.

## 11. Config and persistence — summary

**New config** (both trees' `config.yml`, commented in the
house style):

- `building.skip-window: 64` — entries one step may attempt
  past its last placement (§70.2, §70.6).
- `building.clear-obstructions: true` — the §70.4 CLEAR
  class master switch (default = the law's posture).

**Reused, unmoved:** `building.blocks-per-hour` (120),
`director.procure-after-days` (2), `director.
import-price-mult` (1.5), `director.terraform.enabled` +
per-faction toggle + `director.terraform.clear-leaves`
(§70.3's posture), `director.maintenance-scan-cap`
(2048).

**Persistence** (project map; absent = empty/default, old
saves load unchanged):

- `pending-blocks` — the construction bill, encoded as
  §60's `repair-blocks` are.
- `held-entries` — `x,y,z,MATERIAL>STANDING` records.
- `contractPostedFor` — becomes a comma-joined **set** of
  material names (legacy single value = one-element set);
  `repairContractPostedFor` takes the same semantics in
  the shared helper.

**Pure-math home:** `logic/BuildMath` — the cell classifier
(CLEAR / FOLIAGE / HELD / OPEN, from material + TerraformMath
facts), the step scan planner (bill-first, window-bounded
attempt order over cursor + bill), and the completion judge
(standing / pending / held accounting). `BuildEngine` keeps
the world-touching shell, as `MaintenanceMath` /
`BuildEngine` already split §60.

## 12. Test pins for the build

**Case 1 — foliage (§70.3)**
- P1. A log cell and a leaf cell in a layout place their
  plan blocks in the step that reaches them, protection
  layers active and the tree natural; the log hauls to
  the project chest, the leaf vanishes.
- P2. The same cells with the tree already felled by a
  "player" (cells AIR at step time) place identically —
  byte-for-byte the same project record afterward.
- P3. A registry-recorded (player-placed) log in a cell is
  NOT foliage-cleared: it classifies under §70.4, and a
  stripped log likewise never enters the foliage set.
- P4. With no protection layer available, a foliage cell
  pends (held) and the build places the next payable
  entry instead — no clearing, no halt.
- P5. Foliage clearing follows the terraform master
  switch: switch off → pend, not fell.

**Case 2 — obstructions (§70.4)**
- P6. A player-placed cobblestone in a cell is removed,
  drops at the cell when registry-provable (vanishes when
  not), and the plan block stands in the same step.
- P7. A chest in a cell is never touched: entry held with
  `>CHEST` recorded, contents untouched, build completes
  other entries; removing the chest frees the entry on a
  later step with no human signal to the build.
- P8. A cell recorded in a completed project's map, and a
  cell in another active project's layout, both classify
  HELD for the later project.
- P9. `building.clear-obstructions: false` → CLEAR-class
  solids pend (not skipped-permanent); the bill records
  them either way.

**Case 3 — removals (§70.5)**
- P10. A placed block broken mid-build is detected by the
  Director-pass scan (visited prefix only) and re-placed
  from chest stock; the material is consumed twice in
  total, once per standing.
- P11. A visited cell whose block was *replaced* by a
  different solid is cleared + re-placed under
  construction, but the identical fact pattern on a
  COMPLETED building is §60-altered (hands off) — the
  seam pinned from both sides.
- P12. A cell restored by anyone before the bill is
  worked leaves the bill unworked at the next scan.

**Case 4 — stock-out (§70.6)**
- P13. Layout [A×2, B×1, A×1] with B unstocked: both A
  entries around the gap place in order around a pending
  B; B places first at the next step after stock lands
  (bill-first), and the final standing set equals the
  in-order build's.
- P14. Two missing materials → two contracts, one per
  material (dedupe set); restocking one removes only its
  name from the set.
- P15. A step attempts at most `building.skip-window`
  entries past its last placement, however deep the
  stock-out runs.
- P16. A fully unpayable layout idles with state ACTIVE,
  no state change, no event spam — and resumes on stock.

**Case 5 — the buy clock (§70.7)**
- P17. An engine shortfall contract ("Town project
  supply: …", FACTION/DELIVERY/OPEN) untouched for
  `procure-after-days` imports at max(1.5 × market,
  contract unit) into the **project's own** chest, is
  cancelled exactly once, and the pending entries place
  at the next step. (Pins the §70.7.1 COVERED chain.)
- P18. A partially delivered unaccepted contract imports
  its remainder at the deadline (GAP-1 fix); an ACCEPTED
  contract is never cancelled by the pass (its deadline
  extends to expiry, briefing-logged).
- P19. Flag hygiene: contract filled by a hauler, then
  the same material stocks out again in the same project
  → a fresh contract posts (GAP-2 fix); same after the
  first contract expires unfilled.
- P20. Two ACTIVE same-template projects: the import
  lands in the chest matching the contract's stamped
  delivery point, not the first template match (GAP-3
  fix).
- P21. Treasury at the reserve floor → zero quote, no
  withdrawal, contract stands; floor never breached for
  an import at any treasury level.

**Survivors and completion (§70.8, §70.9)**
- P22. Tunnel entry meeting lava still sets BLOCKED and
  reports; cancellation and pause behave exactly as
  shipped.
- P23. Completion requires standing, not visiting: a
  project whose cursor is exhausted with one payable
  entry pending does NOT complete; it completes the pass
  the entry stands.
- P24. A project whose only bill entries are held
  completes WITH holds; §60 thereafter reports the held
  cell as altered and never bills it.
- P25. Parity: Town Needs (both legs) and the project
  line (both legs) show identical pending/held numbers
  for the same project state — one NeedsMath/projectLines
  fixture rendered through both.

---

*End of brief. §70 builds post-train, on Tyler's word, in
the same wave discipline as §68/§69: SPEC gains §70 at
build time, both variants, full suites, staged not
deployed piecemeal.*
