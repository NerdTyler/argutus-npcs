# §68 — Dense housing and the ruler's seat (NPCs 1.5.26)

**Tyler's orders, main chat, 2026-11-29 16:47 EST:** "Can you add an
apartment block as an eventual upgrade" + "and a mayors mansion" +
"and office included" — the mayor's mansion includes an office.

**Refinement, main chat, 2026-11-29 16:48 EST:** "Or govenor or
whatever faction type." The building is NOT literally a mayor's
mansion: it is the **ruler's seat** — residence + office as one
building mechanically — with its NAME and flavor following the
town's government type.

**Status:** DESIGN ONLY — commissioned 2026-11-29. This is the NEXT
NPCs build (§68) after the 1.5.25 parity train lands; the re-audit
gates that push on the staged code, so nothing here touches build
outputs. Builds on the 1.5.25 tree (baseline 872/872 per variant).
Stage to `staged-parity/` successor dir per the batch convention —
deploy in the next batch, not piecemeal.

All mechanics below are grounded in the shipped code: project
templates and bills (`logic/BuildMaterials`, `logic/Templates`),
the planner (`logic/TownPlanner`), bed capacity
(`NpcManager.bedCapacityOf`), the property rails (`logic/PropertyMath`,
`store/PropertyData`), rent law (§53 config), maintenance (§60,
`logic/MaintenanceMath`), tourism draws (§63, `logic/TourismMath`),
the §65 ledgers and runway rule (SPEC §65.2/§65.5), and the town
leadership rail (`model/Town`: `mayorKind` / `mayorId` / `mayorName`).

## 0. The two templates at a glance

| | APARTMENT_BLOCK | RULERS_SEAT |
|---|---|---|
| Role | housing line's dense successor | ruler's residence + office, one per town |
| Tier gate | TOWN (10 qualifying) | TOWN (10 qualifying) |
| Units | **6** home units (+6 beds) | **1** reserved unit (the ruler's residence) |
| Footprint | 11×9, wall height 5 | 9×7, wall height 4 (the TOWN_HALL/HOSPITAL shell) |
| Bill | PRIMARY 120 · OAK_LOG 45 · GLASS 12 · WOOL 12 = 189 | PRIMARY 150 · OAK_LOG 45 · GLASS 16 · WOOL 8 = 219 |
| Layout blocks | ≈ 390 (≈ 3¼ h at the shipped 120 blocks/hour) | ≈ 245 (≈ 2 h at 120 blocks/hour) |
| §52 investment | yes — rent pool exists, houses' rails | **no** — no rent pool (decision S5) |
| Runway class | SECURE_HOUSING (kept under short runway) | institution/prestige (paused under short runway) |

For scale: CITIZEN_HOUSE is PRIMARY 40 · OAK_LOG 20 · GLASS 4 ·
WOOL 6 = 70 items, 98 layout blocks, +2 beds. TOWN_HALL bills 210,
the government signature buildings bill 212 — the seat at 219 sits
deliberately at signature scale, the apartment at 189 just under
civic scale.

## 1. The apartment block

**A1 — Six units per plot.** `PropertyMath.unitsForTemplate`
returns 6 for APARTMENT_BLOCK and `NpcManager.bedCapacityOf` gains
the same completed-count term it already carries for CITIZEN_HOUSE
and HUT (+6 per completed apartment block). Units are §52 units —
the abstraction is already the shipped one (a 5×5 cottage holds 2
units); the block's 11×9 two-storey shell holds 6 the same way.
Six, not eight: at 6 the per-unit bill is 31.5 items against the
house's 35 (~10% cheaper per bed before counting plots and queue
slots); at 8 the shell would have to grow past the warehouse's
footprint and the "one plot, one project" economy starts lying
about the building's size.

**A2 — Bill and build.** PRIMARY 120 · OAK_LOG 45 · GLASS 12 ·
WOOL 12, PRIMARY resolving through `BuildMaterials.styleFor` like
every template (a collective block is timber, a fascist block is
stone brick — §19 skinning is automatic, see S8). The savings are
structural, and the brief names all three: one plot instead of
three, one project slot under the build-concurrency caps
(hamlet 1 / town 2 / city 3) instead of three, and one §60 block
map to maintain instead of three. The honest cost: wall-clock. One
apartment takes ≈ 3¼ h in a single slot; three houses in three
slots deliver their 6 beds in ~50 minutes of wall-clock at CITY
concurrency. Apartments are how a town densifies when plots,
slots, or land — not hours — are the constraint.

**A3 — Tier gate: TOWN.** The bootstrap house stays the only
housing below TOWN: the §62 NONE queue is untouched (A7) and the
HAMLET queue (2 houses) gains nothing. Housing pressure is a
TOWN→CITY problem — the shipped queue carries 4 houses at TOWN and
8 at CITY — so the density tool arrives exactly when the sprawl
does. Gating at CITY instead would withhold it through the whole
growth stretch where plots are actually consumed.

**A4 — "Eventual upgrade" = both paths, one mechanism.**
(a) *Fresh-plot queueing (the default):* in the planner's housing
segment, once tier ≥ TOWN, a remaining housing deficit of **4 or
more** is covered by one APARTMENT_BLOCK instead of two more
houses; smaller deficits still draw houses. Completed-template
subtraction (the callers' existing mechanism) nets finished
apartments out of the queue exactly as it nets houses.
(b) *In-place upgrade:* a completed CITIZEN_HOUSE plot can be
upgraded — a new project on the same plot whose completion
replaces the house's recorded block map with the apartment's
(§60 truth follows the new map from completion day). The dip is
real and is handled on existing rails: at upgrade START the
house's 2 units decommission, their tenants rehome into free town
units via the shipped §53 rehome path, and bed capacity drops by
2 for the ≈ 3¼ h build; at completion the plot yields 6. The
Director auto-upgrades **only** when spare capacity covers the
dip (bedCapacity after −2 still ≥ citizens); a player-ordered
upgrade is warned about the dip on both legs before confirming
(surface list, §3). No third path and no teleporting residents:
during an upgrade the plot is a building site, and the town
carries its people in its other beds or not at all.

**A5 — Property rails, unchanged.** Apartment units are created at
completion by the shipped `PropertyData.createUnits` path
(TOWN-owned, untenanted, unlisted until the daily pass prices
them). Appraisal is **per unit** on the existing formula —
`PropertyMath.appraisal(bill, prices, units)` already divides the
priced bill by the unit count, so an apartment unit appraises at
its 1/6 share with no new math. Rent is per unit under the §53
per-government table, including §65's rent-at-cap auto-pricing for
unset town units. §52 investment extends to apartment projects on
the houses' exact terms (escrow into the queued project, position
share capped 49%, rent-pool payouts under the 150% ROI retirement)
— the rent pool exists, so the rail honestly applies. §60
maintenance covers the block's recorded map like any project
building.

**A6 — §65 ledger verdict: the loop still closes, and density
doesn't inflate it.** In the §65.2 reference city (20 citizens,
Fascist), rent income is per *tenanted unit*: 20 units × 4 (the
fascist cap) = 80/day whether those units sit in ten houses or in
three apartment blocks and change. The good-day ledger is
therefore **unchanged: OUT 707.5, IN 749.2, NET +41.7/day
(+5.9%)**. What apartments move sits outside the operating
account by §65's own definition: one-time build spend is
investment (189 items ≈ priced in the §50 band of a few hundred
money, once, against a +41.7/day margin), and plot/slot economy
is capital efficiency, not income. Two effects are named but
deliberately **not counted**: fewer house plots *may* let a town
hold fewer claims (the 140/day upkeep is the Factions plugin's
per-chunk line — density does not mechanically shrink claims, so
no saving is booked), and one large block map draws marginally
less §60 repair material than three house maps (shared walls —
real, small, unbooked). The badly-run ledger is likewise
unchanged: unstaffed industries and unset rents drain an
apartment town at the same −300/day. Sustainability stays earned.

**A7 — Bootstrap safety.** Neither template can appear below
TOWN. The NONE-tier bootstrap path (`TownPlanner.bootstrapHouses`
and the §62 queue) is byte-identical; the HAMLET queue gains no
entries. The first house of a founding town is unreachable by
either building — by construction, not by a check that could
regress.

## 2. The ruler's seat

One template — `RULERS_SEAT` — one building mechanically: a
residence with a working office in it. Everything government-
specific about it is *derived*, never stored (S7, S8).

**S1 — One per town, enforced at two points.** (a) The planner
emits RULERS_SEAT at most once per town queue, and the callers'
completed-template subtraction nets out a completed or active
seat — the same mechanism that keeps one TAVERN and one HOSPITAL
per town. (b) A hard guard at project start, mirroring
`completedCountForNeeds`: BuildEngine refuses to start a seat
project for a town that already holds a completed or ACTIVE
RULERS_SEAT, and the player designate path (S9/§3) checks the
same guard. One seat per town; a faction with three towns has
three seats, which is correct — each town's ruler sits somewhere.

**S2 — Tier gate: TOWN.** The seat joins the planner's civic
segment at the tier where towns already raise the WAREHOUSE and
HOSPITAL. It precedes TOWN_HALL (CITY-only in the shipped queue)
on purpose: the ruler presides before the hall exists — in a
TOWN-tier town the seat *is* the government building. Queue
position: the civic tail, after the government signature
building and before TOWN_HALL — prestige never outranks beds,
shops, the warehouse, or the hospital for materials or slots.

**S3 — Bill and build.** PRIMARY 150 · OAK_LOG 45 · GLASS 16 ·
WOOL 8 = 219 items, ≈ 245 layout blocks, ≈ 2 h at 120
blocks/hour. Prestige scale set against the shipped table:
signature buildings bill 212, TOWN_HALL 210 — the seat is the
town's landmark residence and prices like one. The WOOL line is
the residence's soft furnishing (the HOSPITAL's bedding idiom);
GLASS 16 matches MARKET_HALL's glazing. Layout flavour on the
9×7 hall shell: a bed pair in the residence wing (the house/ward
wool convention) and the counter row read as the office's desk
front — the office is a working part of the floor plan, not a
sign on the door.

**S4 — The residence: the ruler's, local or visiting (amended
2026-11-29 17:01 EST, Tyler's ruling).** Tyler's words: "Ruler
needs a residence of some kind to use when visiting and maybe
even when ruling from the city or town or whatever." The
reserved unit is therefore **the ruler's residence for that
town**: the local mayor's seat day-to-day, AND the faction
ruler's residence and office when visiting or ruling from that
town. The reservation logic is unchanged (never listed, never
sold, never rented); only the occupancy story broadens, from
"the mayor lives here" to "this is where rulership stays and
works when it is in this town." The town's leadership rail
already exists: `Town.mayorKind`
(NONE / LEADER / PLAYER / NPC) + `mayorId` + `mayorName`, seated
and re-seated by government mode through `TownManager`
(appointment, election, dismissal, conquest vacancy). The seat
rides it exactly:
- On completion the seat registers **one** §52 unit through
  `PropertyData.createUnits` (`unitsForTemplate(RULERS_SEAT)` =
  1) carrying a **reserved** flag: never listed, never sold,
  never rented, exempt from the §53 eviction-rehome machinery.
- If `mayorKind` is **NPC**, the sitting mayor-citizen is the
  unit's tenant at zero rent, assigned by the daily property
  pass like any tenancy, and their bed assignment follows the
  occupied unit as it does for every housed citizen — the mayor
  is housed, counts toward the tier ladder as housed, and that
  is the whole mechanical content of "the mansion houses the
  mayor." No new housing system.
- If `mayorKind` is **PLAYER** or **LEADER** (the capital's
  faction leader), the unit stands reserved and untenanted: the
  seat is that ruler's residence in name, draw, and readout —
  and under the 17:01 ruling this is the normal case, not an
  edge: the residence exists for the ruler's use when visiting
  or ruling from the town, whether the ruler is the local
  mayor, the faction leader in the capital, or the faction
  leader visiting a subject town (the seat in THAT town is
  their residence while they are there — readout and draw say
  so; no tenancy mechanics attach, because players hold no bed
  assignment anywhere in the system and the seat invents none).
- **On a mayor change** (appointment, dismissal, election,
  vacancy) the daily pass moves the tenancy to whoever the rail
  names next; the outgoing mayor-citizen returns to the general
  housing pool and is re-bedded by the ordinary assignment pass
  if a unit is free — no eviction protection is invented for
  ex-rulers.
- **On a government change** the resident is simply whoever the
  mayor rail names under the new government (the rail already
  re-seats mayors by the new mode); the building, its unit, and
  its block map do not move. Only the name changes (S7).

**S5 — Funding: treasury rails; §52 investment deliberately NOT
extended.** The seat builds from faction storage through the
ordinary build rails, shortfall to §50 buy contracts — exactly
how the signature buildings and TOWN_HALL are funded today. §52
investment positions pay out of a project's **rent pool** and
retire at 150% of principal; the seat's only unit is reserved
at zero rent, so it has no pool and a position in it could
never retire. Extending investment to the seat would require
inventing a payout, so it is not extended. A player who wants
to fund the seat donates materials to storage — a rail that
already exists.

**S6 — The office: functions kept, each on its named rail.**
1. **§63 tourism landmark draw — KEPT.** A completed seat gives
   its town a new `TourismMath` draw: `DestFacts` gains a
   `seat` fact and the Draw table gains SEAT at **weight 2** —
   the MARKET/TAVERN class, below CAPITAL (3): a ruler's seat
   is worth the road, but the capital itself is the bigger
   fact, and `headlineDraw` keeps CAPITAL ahead of SEAT (the
   seat adds weight; it does not steal the headline). The
   draw's spoken noun is the *derived seat name* (S7) — a
   tourist talks about "the Governor's Residence," never
   about "the ruler's seat."
2. **§60 maintenance — KEPT, trivially.** The seat is a
   completed project with a recorded block map; §60 maintains
   it like every project building, at no special priority. A
   government seat that crumbles when nobody repairs it is the
   system's ordinary honesty.
3. **The existing mayor readouts — KEPT.** `/town info` and
   the TownHub town detail already print the mayor line
   (`mayorLine`); the seat adds its occupancy state to those
   same readouts (§3), not a new screen.
**Rejected, named (no rail exists — inventing one is out of
scope for this build):**
- *Civic/planning anchor.* Nothing in `TownPlanner` or the
  Director keys off a seat today — queues derive from tier,
  industries, and doctrine; plots are leadership-marked. The
  seat grants no planner bonus, range, or anchor effect.
- *§49/Director proposal desk.* Annexation proposals and
  Director approvals already surface through the hub buttons
  and `/npc approveannex` / `denyannex`. The office is not a
  second inbox.
- *A §52 property class of its own.* The seat registers one
  reserved unit on the ordinary unit rail (S4) — that is the
  whole property content. It is not listable, not a company
  asset, not collateral.
- *Tier credit, treasury effects, staff.* The seat counts
  toward nothing in the tier ladder beyond its resident being
  housed (S4), pays nothing, and employs nobody. No servants
  system, no court, no audience queue.

**S7 — The name table (derived, per government).** The stored
project record carries only the template id `RULERS_SEAT`. The
display name resolves at render time from the town's **current**
government through a small pure logic class, `logic/SeatNames`
(`seatName(governmentId)` / `officeName(governmentId)`), called
by every surface that names the building: the planner queue and
its readouts, BuildEngine project lines, TownHub project rows,
`/town` text readouts, the §52 reserved unit's listing line,
the §63 draw noun, and completion/gazette lines. A government
change therefore renames the seat on the next render with no
migration and no stored string to go stale.

| Government | Seat name | Office name |
|---|---|---|
| Republic | Mayor's Residence | Mayor's Office |
| Fascist | Governor's Residence | Governor's Office |
| Monarchy | Monarch's Manor | Royal Office |
| Theocracy | High Priest's Residence | Consistory |
| Collective | Coordinator's Quarters | Communal Office |
| Oligarchy | Magistrate's Residence | Magistrate's Office |
| Anarchist | Commons House | Commons Desk |
| Warband | Chieftain's Hall-House | War Table |
| Junta | Commander's Headquarters-Residence | Command Office |
| Feudal | Lord's Hall | Estate Office |
| Technocracy | Administrator's Residence | Administrative Office |

Notes on the honest fits: Fascist takes Tyler's "governor" (a
state-appointed administrator is the fascist idiom, and Argutus
itself is a Fascist imperium); Feudal's seat is the *town*
lord's hall, distinct from the faction-landmark MANOR signature
— a feudal faction can hold both, in different roles; Junta
takes Tyler's "commander's headquarters-residence" verbatim,
because a junta's seat really is a headquarters that is also a
residence.
**Where the concept strains — flagged, not smoothed over:**
- **Anarchist.** There is no ruler, and there is no planner:
  `TownPlanner.buildQueue` returns an empty queue for anarchist
  towns (§19.2 — citizens self-build). So the anarchist seat is
  **never Director-queued and houses nobody as ruler**: it
  exists only if players designate and build it (S9), it is a
  Commons House — a civic seat with **no reserved unit** (its
  unit registers as an ordinary town unit), and the Commons
  Desk is a desk. If even that is too much state for an
  anarchist town, the alternative is excluding anarchist
  entirely — Tyler's call (Q3).
- **Collective.** A collective has no ruler either, but it does
  have the mayor rail (a coordinator seated by its mode) and a
  planner. The seat therefore works mechanically — resident =
  the sitting coordinator, tenancy moving as the rail moves —
  and only the *name* carries the humility: quarters, not a
  mansion. The bricks are the same bill; a collective that finds
  the prestige obscene can simply never queue it (the planner
  queues it, but a player-led faction's leader can leave the
  project unbuilt — and see Q1 on the gate).

**S8 — Skinning: §19 already keys off government — confirmed.**
`Templates.layout(template, governmentId)` resolves the primary
material through `BuildMaterials.styleFor`, and bills resolve
PRIMARY the same way, so RULERS_SEAT and APARTMENT_BLOCK skin
per government with no new table: fascist stone brick, theocracy
sandstone, warband/collective/anarchist timber, technocracy
smooth stone. One asymmetry, stated plainly: materials are fixed
at **queue time** (the recorded block map is §60 truth), while
the **name** re-derives at every render (S7). A seat built under
a monarchy keeps its bricks under a republic — it is renamed,
not re-skinned. That matches every other building in the system.

**S9 — Anarchist path, and designation generally.** Both new
templates join the player **designate** family (the §66
hospital/tavern pattern, text leg completed by §67): a player
designates a standing building as APARTMENT_BLOCK or
RULERS_SEAT and `BuildingValidator` judges it (beds/units read
from the structure as it does for houses — apartment validation
requires the unit count its template promises; the seat
requires a bed and a desk-row interior, the validator's
existing vocabulary). Designation is the only path by which
either building exists in an anarchist town, and an alternate
path everywhere else. The seat's one-per-town guard (S1b) binds
designation exactly as it binds the queue.

## 3. Interface parity — surfaces from birth

Tyler's interface law (GUI path · text path · same data, same
rules) applies to every new surface. Existing template-driven
readouts (project lists, Town Needs beds line, property unit
lists) carry both buildings automatically and are named as
carried, not rebuilt.

**Apartment block**
- Director queueing: automatic (A4a) — visible in TownHub
  projects panel ↔ `/town` project readout lines (carried).
- Player queue/designate: TownHub designate panel gains
  APARTMENT_BLOCK ↔ `/npc designate APARTMENT_BLOCK` (S9);
  both judge through `BuildingValidator`, both name the same
  refusal lines.
- In-place upgrade: TownHub town-projects row action "Upgrade
  to apartment block" on a completed house ↔ `/town
  upgradeapartment <town>` with tab completion — one manager
  call, the A4 dip warning printed/clicked identically on both
  legs, the spare-bed guard identical (the Director's stricter
  auto rule is Director-only because it is a *scheduling*
  choice, not an access gate — named here so the re-audit
  doesn't flag it).
- Readouts: `/town info` beds/units lines ↔ TownHub town
  detail (carried); property unit lists on both legs (carried
  — apartment units are ordinary units).

**Ruler's seat**
- Director queueing: automatic (S2) — TownHub projects panel
  ↔ `/town` project readout lines (carried), under the derived
  name on both.
- Player designate: TownHub designate panel gains RULERS_SEAT
  ↔ `/npc designate RULERS_SEAT` (S9); the one-per-town refusal
  is the same sentence on both legs.
- Resident readout: `/town info` gains "Seat: <derived name> —
  <resident line>" beside the existing mayor line ↔ TownHub
  town detail lore gains the same line; both read
  `mayorLine` + the seat unit's tenancy, one data source.
- Completion/gazette: the project-completion line and the §63
  bark/gazette noun use the derived name (S6.1, S7) — chat
  text on both, since these surfaces are text-native already.

## 4. Planner integration and the runway rule

Queue order after this build (planner, HAMLET+): houses
(housing segment, A4's apartment rule inside it) → industry
shops → doctrine overlays → market stall → tavern → warehouse
→ hospital → mercantile hall → signature → **ruler's seat** →
town hall (CITY). The seat is last-but-one among prestige:
nothing a town *needs* ever waits behind it.

Runway treatment (§65.5): the GrowthLoop runway gate keeps
SECURE_FOOD, SECURE_HOUSING, ASSIGN_JOBS and pauses growth and
QUEUE_INSTITUTION under short runway. **Apartments are housing**
— an apartment project is SECURE_HOUSING business (deficit-
driven, A4), queued and continued under short runway like a
house. **The seat is QUEUE_INSTITUTION-class**: under short
runway the Director will not start it, and a queued seat waits
for the buffer like the institutions it sits with. A seat
already ACTIVE when the runway shortens finishes (buildings
under construction are never abandoned mid-map — the §60
record would be a ruin); the pause binds *starts*, as it does
everywhere else in the gate.

## 5. What does NOT change (locked numbers)

Silence would mean none moved; stated explicitly instead: the
25/day wage, §65's industry output (28) and per-gov multipliers,
the §56 sell caps (incl. fascist/collective 4%), the §53 rent
caps and the 2/day default, the §52 share cap (49%) and ROI
line (150%), the tier ladder (HAMLET 5 / TOWN 10 / CITY 20
qualifying citizens), the 120 blocks/hour build rate, and the
§62 bootstrap are all untouched. Everything in §68 is a **new**
table entry — two templates, two bills, two unit counts (6, 1),
one draw weight (2) — not a move of an existing number. The §65
ledgers close on the shipped numbers with both buildings in the
world (A6); the seat's one-time 219-item bill is investment
spend, ≈ 3–4 days of the reference city's good-day margin,
once, with zero operating lines after (no rent, no wage, no
upkeep of its own — §60 repair draws from the town's ordinary
maintenance stock like every building).

## Open questions for Tyler — ANSWERED 2026-11-29 17:01 EST

Q1. Seat tier gate: **TOWN stands.** Tyler did not answer in so
    many words; his residence phrasing — usable "from the city
    or town or whatever" — points at the seat existing at town
    level. The TOWN gate ships as designed; the §68 build report
    must flag that this leg rests on that reading so he can
    reverse it.
Q2. In-place house→apartment upgrade: **YES — ships as
    designed**, with the spare-bed guard (Director auto-upgrades
    only when the −2 dip is covered; players may force it
    warned).
Q3. Anarchist Commons House: **YES as designed** — Tyler: "Yep,
    anarchists are anarchists." Designation-only, no reserved
    resident: no ruler, no ruler's residence; that is the point
    of them.
Plus the S4 amendment above (same ruling): the seat's reserved
unit is the RULER'S residence for the town — local mayor
day-to-day, faction ruler when visiting or ruling from there.
§68 is approved as spec'd; it builds after the current train
lands.
