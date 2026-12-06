# §69 — Tourism lodging: the hotel and the B&B (NPCs 1.5.26 buildings wave)

**Tyler's order, main chat, 2026-11-29 17:06 EST:** "I guess also
add a hotel and stuff and bnbs — for tourism."

**Status:** DESIGN ONLY — commissioned 2026-11-29. §69 builds in
the same wave as §68 (apartment block + ruler's seat, approved
17:01 EST), on the post-parity-train tree, after the train lands.
Nothing here touches build outputs.

All mechanics below are grounded in the shipped code: the §63
trip flow (`TourismManager` phases OUT → STAY → RETURN;
`TourismMath` draws, stay, spend), the §16-pattern stay-day spend
into the destination's §52 pool, the §66 station rails
(`HealingManager.stationsOf` / `operatorOf` / `payOperator`;
TAVERN and HOSPITAL as the two station kinds), the §52 property
books (`PropertyData` units, positions, the town pool), the
planner (`TownPlanner.buildQueue`), bills and footprints
(`BuildMaterials`, `Templates`), the §64 village census
(`SiteSurvey`) and village purse, and the §65 ledgers (SPEC
§65.2). Template name is **HOTEL**; the B&B adds **no template**
(L2). No §68 name, slot, or draw weight is reused or moved.

## 0. The two scales at a glance

| | HOTEL | B&B |
|---|---|---|
| Scale | project building — the town's commercial house | household — one §52 unit, spare rooms |
| Comes to exist by | planner queue or player designation | owner designates their own unit (L2) |
| Footprint | 13×9, wall height 5 | — (the unit already stands) |
| Bill | PRIMARY 160 · OAK_LOG 55 · GLASS 20 · WOOL 16 = 251 | none — no build, no plot, no queue slot |
| Layout blocks | ≈ 460 (≈ 3¾ h at the shipped 120 blocks/hour) | — |
| Guest rooms | **8** (`lodging.hotel-rooms`) | **2** per unit (`lodging.bnb-rooms`) |
| Tier gate | TOWN (L3) | none — any town with §52 units |
| Staff | SHOPKEEPER citizen (the innkeeper, L4) | the householder is the staff (L4) |
| Nightly rate | 5 (`lodging.hotel-nightly-rate`) | 4 (`lodging.bnb-nightly-rate`) |
| §52 investment | yes — real income pool (L5) | **no** — a household takes no investors (L5) |
| §63 draw | HOTEL, weight 2 (L6) | none — a spare room pulls nobody (L6) |
| Runway class | QUEUE_INSTITUTION (paused under short runway) | outside the queue entirely |

For scale: TOWN_HALL bills 210 items, the §68 seat 219,
MARKET_HALL 166 — the hotel at 251 is the largest commercial
build short of a §30 Great Project, priced like the town's
grand house because that is what it is. The B&B bills nothing:
its whole point is that the building already exists.

## 1. Lodging on the §63 rails — capture, not a new system

**L1 — What §63 already does, and the one seam §69 cuts.**
Today a tourist's stay-day spend — `TourismMath.dailySpend` =
min(purse, daily cap 15, purse × 0.25) — is already *fictioned*
as "lodging, food and shopping in one §16-pattern transfer"
(SPEC §63.2), and the whole of it lands in the destination's
§52 pool, the tavern till, or the village purse. There is no
lodging business; the lodging share dissolves into the pool.
§69 cuts exactly one seam into `TourismManager.stayDay`:

1. At **arrival** (the OUT → STAY transition), the tourist is
   assigned a lodging house if the destination has one with a
   free room that night (fill order, L2). The assignment —
   house kind + project/unit id — is recorded on the trip
   record beside the existing tour fields, and the room is
   **held for the whole stay**. A lodged tourist's stay gains
   `lodging.stay-bonus-days` (default 1) at arrival, on the
   `TavernMath.stayDays` pattern (the tavern bonus is decided
   at generation; the lodging bonus can only be judged at
   arrival, when occupancy is a fact — the phase-day is
   recomputed there, nowhere else).
2. Each **stay day**, the planned spend is computed exactly as
   today (cap and purse fraction untouched — the tavern's
   ×1.5 cap multiplier still applies first where a tavern is
   open; lodging adds **no** cap change of its own). The
   lodging charge is then **carved out of that planned
   spend**, never added on top: `charge = min(nightly rate,
   planned spend)`, paid to the assigned house's operator on
   the §66 rail (L4). The remainder follows today's routing
   untouched (tavern till → village purse → §52 pool →
   dissolution fallback). The purse is debited once, for the
   same total as today. Transfers only; no mint anywhere.
3. A tourist who finds no free room is **unlodged**: their
   trip is byte-identical to shipped §63 — same stay, same
   spend, same routing. Lodging is therefore **not a gate on
   visiting**: every town that draws tourists today keeps
   drawing them, and a town with no lodging loses nothing it
   has. What lodging changes is who *captures* the lodging
   share, how long a lodged guest stays, and the draw (L6).

**Capacity** is a per-town, per-night count, derived — never
stored as a depleting resource: capacity = Σ standing hotel
rooms + Σ B&B guest rooms (open houses only, L4); occupancy =
touring records in STAY phase with this destination and a
lodging assignment. One room holds one tourist (a trip is one
citizen; there are no parties on the §63 rail and §69 invents
none).

**Pilgrims — the named gap.** §63's flow is the trip source
NPCs runs; Faith's pilgrims travel on the Faith plugin's own
rails and NPCs never sees their arrivals (the §63.5 honesty
pattern — NPCs reads proxies, it does not reach into Faith).
§69 lodging therefore serves the visitors NPCs' rails bring:
§63 tourists (and any future NPCs-side visitor source) lodge;
pilgrims do not, until Faith exposes a visitor-arrival hook —
at which point pilgrims lodge on these exact rails with no
design change. The houses are built for them; the seam is
named, not faked.

## 2. How each scale comes to exist

**L2 — The hotel: a template on the shipped rails.** HOTEL
joins `Templates.footprint` (13×9×5), `BuildMaterials.bill`
(PRIMARY resolving per §19 government style like every
template — a fascist hotel is stone brick, a collective one
timber), the planner, and the designate family, exactly as
HOSPITAL and TAVERN did in §66. A completed HOTEL project is a
**station** in `HealingManager`'s sense: `stationsOf(t,
"HOTEL")`, capacity = `lodging.hotel-rooms` (8) for a built
hotel, or the validator's counted beds (min 4, cap 12) for a
designated one — the designated-capacity pattern §66 set for
hospital beds and tavern seats. Planner emits at most one per
town (completed-template subtraction, the tavern/hospital
mechanism); players may designate further hotels and their
rooms stack — capacity is a sum, not a flag (Q2).

**L3 — Tier gate: TOWN.** The hotel joins the planner's civic
segment at TOWN/CITY, on the HOSPITAL's tier and for the
§68 A3 reason: lodging demand is a growth-stretch fact. Below
TOWN the B&B covers the small end (a hamlet's two spare rooms
are its lodging industry), and gating the hotel at CITY would
withhold it through exactly the TOWN stretch where visitor
flow becomes worth housing. Queue position: after HOSPITAL,
before the mercantile hall — the §68 order becomes houses →
industry shops → doctrine overlays → market stall → tavern →
warehouse → hospital → **hotel** → mercantile hall →
signature → ruler's seat → town hall (CITY). Nothing a town
*needs* waits behind it. Doctrine: the ascetic doctrine that
removes the market row and the tavern does **not** remove the
hotel — shelter for travellers and pilgrims is hospitality,
not indulgence; that is a named judgment call, reversible in
one planner line.

**L4 — The B&B: a designated §52 unit, not a building.**
Three routes were considered:
- *A small template* (a plotted, billed B&B project): reuses
  the build rails but spends a plot, a queue slot, and a bill
  to produce what is supposed to be a spare room — and the
  result is just a small hotel with a folksier name. The
  household character Tyler asked for ("bnbs" next to
  "hotel") is precisely what it loses.
- *Any citizen house, designated as a structure*: designation
  needs an owner of record to pay and to gate on, and houses
  as structures have none — ownership lives in the §52 unit
  registry, not in project records.
- ***A §52 unit, designated by its owner* — the chosen
  route.** Units are the shipped registry of who owns what;
  §52.3 already pays a citizen unit-owner rent into their
  purse and a player owner into their Vault. A B&B flag on
  the unit record (absent-safe, the §52 field pattern) is the
  whole new storage. No template, no bill, no plot, no queue,
  no planner line — the B&B exists the day its owner flags
  it, and stops the day they unflag it.

Rules of the flag: the unit must be **owned by a CITIZEN or a
PLAYER** — a TOWN-owned unit cannot be a B&B (the town's
scale is the hotel; a town does not run spare rooms). A
citizen B&B's householder is its owner-tenant: the unit's
tenant must be the owning citizen themselves — they live
there and let the spare rooms; a citizen-owned unit tenanted
by someone else is a rental, and its landlord does not keep
a B&B in somebody else's home. A player-owned unit carries
no tenancy condition (the player's house, the player's
spare rooms). Guest rooms per B&B: 2 (`lodging.bnb-rooms`) —
the unit abstraction already holds a household bed-set; two
guest beds ride the same abstraction the §68 house/ward
convention uses. One B&B per unit; a citizen who owns two
units may flag both (each is a household with a door).

## 3. Operators, staff, and where the coin lands

**L5 — The hotel runs on §66.8's derivation, verbatim.** A
hotel's operator is read off the §52 books exactly as a
hospital's or tavern's is (`HealingManager.operatorOf`): the
largest live §52 investment position on the HOTEL project
operates it (PLAYER or COMPANY, paid on their own rails); a
designated hotel is its designator's business; an unfunded
public build is the TOWN's. The nightly charge pays through
the same `payOperator` switch §66 built: COMPANY → company
treasury, PLAYER → Vault wallet, TOWN → the §52 town pool,
where the §52 protocol pays the project's investors their
shares and the remainder reaches the treasury. One extension
the B&B forces, made in the shared switch so all stations
gain it honestly: a **CITIZEN** case → the citizen's purse
(the §52.3 citizen-rent precedent — purses are how citizens
are paid everywhere in this system).

**Staffing.** A built hotel is OPEN when an ACTIVE, uninjured
**SHOPKEEPER** citizen of the town is on staff — the
innkeeper, the existing role set's honest equivalent, on the
barkeep precedent (`barkeepStaffed` is the same check for the
tavern). Named plainly: the §66 predicates are town-level
booleans, so one shopkeeper satisfies both the tavern and
the hotel checks; §69 follows the pattern rather than
inventing a staffing ledger, and says so. An unstaffed hotel
takes no guests (there is no unstaffed-shelter tier — a
hotel is a business, not a ward; capacity that night is 0).
Stock: an open hotel draws `lodging.hotel-food-per-day`
(default 4) food units from the town's real food chest at
the daily beat, the tavern's stock rail at hotel scale; a
dry chest closes the hotel to *new* assignments that night —
guests already holding rooms finish their stay (their
breakfast is the house's problem, priced into the rate; no
new rule is invented for it). A B&B is staffed by its
householder by definition: a citizen B&B is open while its
householder is ACTIVE, uninjured, and home (not touring,
not away — a B&B whose keeper is on the road takes no
guests); a player B&B is open while flagged (a player's
comings and goings are not simulated anywhere in this
system, and §69 does not start). A B&B with guests booked
draws `lodging.bnb-food-per-day` (default 1) from the town
food chest per occupied night; a dry or unreadable chest
means no guests that night — the tavern's rule at household
scale.

**Fill order.** When a tourist arrives and several houses
have rooms: the hotel first (it is the commercial house,
built for this), then B&Bs in unit-registry order. Within
multiple hotels, project order. The order is fixed and
testable, not a roll — a town's grand house fills before its
spare rooms, which is both the fiction and the economics
(the hotel's investors and staff eat first).

**§52 investment: extended to the hotel, refused to the
B&B.** The seat (§68 S5) refused investment because its only
unit is reserved at zero rent — no pool, a position could
never retire. The hotel is the opposite case: it has a real,
nightly income stream. So HOTEL is **not** added to §52.4's
institution exclusion list; it is investable like any queued
build — escrow into the queued project, queue priority,
position formation at completion, all verbatim. Its income
reaches positions on the two rails §66.8 already runs:
town-operated, the nightly charges land in the §52 pool and
`townPoolDaily` splits them pro-rata under the shipped caps
(incomeShareTotal ≤ 49%, payouts capped at the 150% ROI
retirement); investor-operated, the operator *is* the
largest position and takes the coin directly — the §66.8
settlement, unchanged. The B&B takes no positions: there is
no project to escrow into, and a household's spare-room
income is the householder's, whole. Named, not an oversight.

**If the operator cannot be paid** (a PLAYER operator while
Vault has no live economy): the night's charge is not taken
— the guest lodges free that night rather than coin entering
limbo, on §52.6(4)'s precedent (rent to player owners is
skipped, never accrued, while the economy is down).

## 4. The draw picture

**L6 — HOTEL joins `TourismMath.Draw` at weight 2** — the
MARKET / TAVERN / SEAT class, below CAPITAL (3): a grand
house is worth the road, level with the market that feeds it
and the tavern that waters it; it does not outrank the
capital, a holy site, or a great work. `DestFacts` gains a
`hotel` fact (a completed HOTEL project standing in the
town; open-or-not is a nightly fact and the draw reads
standing, exactly as the TAVERN draw reads `tavernPresent`,
not `tavernOpen`). Headline order: HOTEL slots after TAVERN
and before CITY — among the weight-2 peers the order is
cosmetic, and a tourist who came for the hotel says so: the
spoken noun is **"the hotel"** (bark and gazette wording ride
`Draw.noun()` as today). No §63 weight moves; SEAT (2, §68)
and HOTEL (2) are peers and coexist — a capital with a seat
and a hotel is simply a heavier destination, which is true.

**The B&B draws nothing** — named decision: one household's
spare rooms do not pull a traveller across the map. A B&B
earns from the flow other draws bring. This keeps the small
end honest and the draw table meaningful.

**Villages.** A free village's lodging earns its purse on
the tourist rail exactly like its census tavern (§66.12):
the nightly charge of a lodged tourist whose house is the
village's lodging lands in the **village purse**, and the
generic pool credit is skipped for that share — the
`tavernTillSpend` village branch is the pattern, mirrored.
Village lodging is read by the §64 census the way the census
reads everything — a building it can point at: the census
already counts real beds in real houses (`bedRefs`); a
village B&B is read as **spare beds — beds in village houses
beyond the village's resident count, capped at 4** — a spare
room a villager actually keeps. The census puts `lodging` =
that count; a village-born town annexed into a faction keeps
the credit the way it keeps its census tavern (§66.12's
completedCount credit pattern: census lodging is never
replaced by a queued duplicate — the Director builds a HOTEL
in such a town only as the town-scale step up, and both
capacities sum). **The reading the brief was asked to
confirm: lodging is a service, not culture.** A village
never *originates* a lodging draw (no new VILLAGE_SIGHT
source — the sights stay church / library / cartographer);
it hosts the flow those draws and its tavern bring, and
earns for hosting. Copy-and-relay is untouched: nothing
about a village's inn makes it a landmark, a style source,
or a culture origin. §64's law holds verbatim.

## 5. §65 reconciliation — the ledgers still close

Lodging moves **no new money into existence and no new
money into a tourist's day**: the nightly charge is carved
from the stay-day spend whose cap (15, or 22.5 in a tavern
town) and purse fraction §69 does not touch. §65.3 lever 6
counted tourism "at shipped §63 rates (≈ +5/day for a capital
city) — not inflated, not tuned"; §69 keeps that promise
arithmetically. The §65.2 good-day ledger is therefore
**unchanged: OUT 707.5, IN 749.2, NET +41.7/day (+5.9%)** —
the tourism line inside it is the same 5, differently
*routed*. Shown as §65 honesty requires, as a memo line
under the ledger, never folded in:

  MEMO — lodging, reference city, stated occupancy: the
  +5/day tourism line implies ≈ 0.4 lodged-or-not stay-days
  per day at the shipped spend plan (≈ 10–15/day spend).
  IF the reference city runs a TOWN-operated hotel and its
  guests lodge there, ≈ 5 × 0.4 ≈ **2/day of that line
  routes through the hotel's books into the same §52
  pool** — same account, same total, a named door. IF a
  PRIVATE operator runs the hotel, that ≈ 2/day leaves the
  treasury loop to the operator — an honest leak of exactly
  the §66.11 private-tavern kind (the operator's business
  income); worst case, every tourist night captured
  privately, the leak is the whole tourism line (≈ 5/day)
  and the good day reads ≈ +36.7 — still inside the band,
  stated, not hidden.

Two §69 effects are real income the ledger does **not**
book, named so nobody books them later by accident: (1) the
lodged stay extension (+1 night) adds purse-bounded
stay-days — a lodged tourist spends another day, bounded by
the purse they carried and the 14-day cooldown; it is an
import of other towns' coin, worth roughly +1–2/day to a
lodging capital at shipped arrival rates, and §65's
discipline (counted at shipped rates, not inflated) leaves
it **unbooked upside**; (2) B&B income lands in citizen
purses and player wallets — household income outside the
treasury ledger entirely, like §52.3 citizen rent; it
sustains households, not the town account, and appears in
no §65 line.

**The badly-run case does not change: −300/day stands.** Its
ledger already assumes tourism 0 — no visitors, no lodging
income; a badly-run town that builds a grand hotel owns an
empty grand hotel (its build bill is one-time investment
spend, ≈ 4–5 days of the good-day margin, and §65's runway
rule already pauses QUEUE_INSTITUTION starts — the hotel's
class — when the buffer thins). Lodging income is
visitor-dependent by construction; it rewards towns that
draw, and it rescues nobody. Sustainability stays earned.

## 6. Interface parity — surfaces from birth

Tyler's interface law (GUI path · text path · same data,
same rules) applies to every new surface. Readouts that
already carry stations and units (Town Needs, property
lists, project lists) gain lodging by extension of their
existing records and are named as carried, not rebuilt.

- **Designate a hotel**: TownHub/NpcHub designate panel
  gains HOTEL ↔ `/npc designate HOTEL` — the §66/§67
  designate family, both legs judging through
  `BuildingValidator` (beds → rooms), both printing the
  same refusal lines.
- **Flag a B&B**: HousingBoard unit row action "Run as
  B&B" / "Stop running as B&B" on units the viewer owns ↔
  `/property bnb <unit> [on|off]` with tab completion —
  one manager call; the ownership / town-owned /
  tenant-mismatch refusals are the same sentences on both
  legs. The board's unit rows show the B&B flag and last
  night's guests on both legs (the property list text
  parity already exists, §52.2).
- **Operate**: no daily player action exists or is needed —
  the operator derivation (L5) is automatic on both legs
  because there is only one derivation. The operator's
  identity is *read out* on both legs (below), never set
  through a second door.
- **Readouts**: Town Needs gains a **Lodging** section from
  one `NeedsMath` record, printed identically in the
  TownHub panel and `/town needs`: hotel standing/rooms/
  operator, B&Bs standing and their keepers, tonight's
  occupancy (lodged / capacity), and lifetime guest-nights
  (a new TownStore counter beside `townVisitors`, which
  already counts arrivals). Lodging, like §66.7's Care, is
  REPORTED, never gated: the Needs `allMet` verdict ignores
  it — a lodging-less town is a town whose visitors sleep
  informal, not an unmet need.
- **Invest**: a queued HOTEL appears in `/invest` targets
  and the housing board's Investments page by the existing
  rails (carried — it is a queued project not on the
  exclusion list); positions on a completed hotel read out
  through `/invest info` and the board identically, as
  today.
- **The tourist's side**: no new surface — the trip-report
  bark and gazette gain "the hotel" as a headline noun
  through `Draw.noun()` (L6), chat text on both, as §63's
  story layer already is.

## 7. What does NOT change (locked numbers)

Stated explicitly: the 25/day wage; the §63 trip numbers
(min-purse 40, daily-chance 0.05, cooldown 14, stay 1–2,
daily-spend-cap 15, spend fraction 0.25) and every existing
§63 draw weight; the tavern's stay bonus (+1) and cap
multiplier (×1.5) — lodging's stay bonus is a separate,
additional config on its own key; the §53 rent caps; the
§52 share cap (49%) and ROI line (150%); §56's caps and
floors; the tier ladder; 120 blocks/hour. Everything in
§69 is a **new** table entry — one template, one bill, two
room counts (8, 2), two nightly rates (5, 4), one draw
weight (2) — not a move of an existing number. New config,
one `lodging:` section: enabled (true), hotel-rooms (8),
hotel-nightly-rate (5), hotel-food-per-day (4), bnb-rooms
(2), bnb-nightly-rate (4), bnb-food-per-day (1),
stay-bonus-days (1).

## 8. Build shape (for the §69 builder, when Tyler says go)

Pure `logic/LodgingMath` (capacity sum, charge clamp
`min(rate, planned)`, fill order, open predicates' arithmetic)
with unit tests pinning: charge never exceeds the planned
spend or the rate; unlodged trips byte-identical in spend;
capacity counts open houses only; fill order hotel-before-
B&B; village spare-bed cap. Runtime: `TourismManager`
arrival assignment + stay-day carve-out; `HealingManager`
stationsOf gains the HOTEL kind (rooms capacity) and
payOperator gains the CITIZEN case; `PropertyData` unit
gains the bnb flag; `Templates` / `BuildMaterials` /
`TownPlanner` gain HOTEL; `SiteSurvey` census gains
`lodging`; `TourismMath.Draw` gains HOTEL; NeedsMath gains
the Lodging record; config gains the `lodging:` section.
SPEC §69 text is written at build time, quoting Tyler's
17:06 order. §68 collision check: template HOTEL vs
APARTMENT_BLOCK / RULERS_SEAT — no overlap; planner slot
after HOSPITAL per §68's published queue order; draw HOTEL
(2) added beside SEAT (2), neither moved.

## Open questions for Tyler

Q1. **B&B creation route.** Recommended: the designated §52
    unit (L4) — no build, no plot, the owner flags their own
    unit and keeps the spare rooms; it is the only route
    where the operator is a household rather than a project.
    The live alternative is a small B&B template (plotted,
    billed, planner-queued) — more build-rail reuse, but it
    produces a small hotel and loses the household scale.
    Pick the unit route unless the template's tangibility
    is worth more than the scale distinction.
Q2. **How many hotels may a town hold?** Recommended: the
    planner queues at most one (the tavern/hospital
    pattern), but players may designate more and capacities
    stack — a city that wants a hotel district builds one,
    and the market, not the planner, decides. The
    alternative is the seat's hard one-per-town guard
    (S1) — cleaner, but hotels are businesses, not seats of
    rule, and businesses compete.
