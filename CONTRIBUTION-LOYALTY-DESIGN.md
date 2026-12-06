# §72 — Contribution log + loyalty bonuses: the city remembers, and thanks

**Tyler's order, main chat, 2026-11-29 18:36 EST:** "start having
the cities log it and give out bonus's for loyalty, even just
putting stuff in the chest for the city or faction to sell."
Asked minutes earlier whether anyone is recognized by how much
they contribute or how many quests they fulfill, the
code-verified answer was NO on both halves — the §41 Roll counts
citizen head-count value-blind, and fulfilled work is paid and
forgotten. This is the design that gives the city a memory of
value and a way to pay loyalty back out of it.

**Status:** DESIGN ONLY — commissioned 2026-11-29. This brief
reserves **§72**; SPEC.md gains the section when §72 builds, in
the post-train wave alongside §68/§69/§70, the vampire law, and
§71. Do NOT edit SPEC.md from this brief. Builds on the
post-train tree, both variants, staged per the batch convention.

**Relation to §71 (read first).** §71 gave COMPANIES a coin
ladder in the Director book (`companyDonors`). §72 is its
sibling, not its sequel: §72 gives the city a memory of ALL
contributions — citizen releases (§41, shipped), company coin
(§71), player coin, and player GOODS — and a bonus engine that
pays loyalty out of that memory. Where §71's decisions bind,
§72 obeys them: DonorMath is NOT bent (§71.5's law), the
Director book is the home, one honour vocabulary is the
recommendation (§71.11 Q1 — §72 inherits Tyler's pending answer,
see §72.11), the per-government table pattern is the house
shape (§53/§66/§71). Where §72 diverges, it says so and why —
the two divergences are the goods rail (§71.2 refused goods for
want of an attribution rail; Tyler's 18:36 order builds that
rail) and bonuses (§71 gifts "come back never"; §72 bonuses are
NOT a return on a gift — see §72.6's separation).

All mechanics below are grounded in the shipped code:
`logic/DonorMath` (§41), `store/NpcFactionStore.DirectorEntry`
(the book), `store/TownStore` (the designated stores),
`NpcManager.directorSurplusSales` (§50, NpcManager:4932),
`hook/MarketPriceHook` + `NpcManager.marketReference`/
`priceBill` (the §50 price layer), `NpcManager:3824/3854`
(reserve floor + runway), `townPoolDaily` (§52 pool protocol),
Companies' `listener/DeliveryChestListener` (the attributed
chest-deposit precedent), `VillageManager.giveMoney`/
`giveFood` (§64 gift rails), the §51 settlement sweep's offline
Vault deposit seam.

---

## 72.1 Pre-state — what the city remembers today (verified)

- **§41 remembers citizens, by heads.** `DirectorEntry.donors`
  (NpcFactionStore:258) is keyed by player UUID {name, count,
  first}; `DonorMath` increments it ONLY on a completed §38
  release. A released master builder and a released level-1
  resident each count 1. Worth is never weighed.
- **§71 remembers company coin** — `companyDonors`, keyed by
  company UUID {name, total, gifts, first}, coin ladder
  250/1,000/2,500/7,500. (Builds with the wave; §72's reading
  provider tolerates its absence exactly as a hook tolerates a
  missing plugin — an absent book reads empty.)
- **Goods remember nothing.** A deposit into a town store
  records no donor. The §50 exporter reads the MATERIAL store's
  aggregate totals (`BuildEngine.chestTotals`), reserves the
  §61-protected bills, and sells surplus slices at
  `export-price-mult` (0.5) × market reference into the faction
  treasury — mixed stock, no lots, no names. The same chest
  feeds BuildEngine projects; the FOOD store feeds citizens
  through the daily draw. A town cannot say who stocked it.
- **Player coin has no door.** §71.1 verified: no donate/gift
  verb exists in NPCs or Companies. §64's `giveMoney` is a
  faction LEADER spending the faction TREASURY into a free
  VILLAGE's purse — the one player-hand coin gift in the stack
  is a state act aimed outward, not a citizen's gift to his own
  city.
- **Fulfilled work is paid and forgotten** (the 18:34 answer):
  contracts, requests, bounties close on payment; no counter
  survives. §72 does not change that — quests are §72.11's
  noted neighbour, not this brief's scope; this brief is the
  CONTRIBUTION half of Tyler's question.

## 72.2 The book — a third ledger, one reading

**Decision: a THIRD sibling record in the Director book.**
`DirectorEntry` gains `contributors`, keyed by **player UUID**:
{name, value, acts, first, unbonused, net} — lifetime credited
VALUE given to this faction by this player (player coin gifts +
goods, §72.3/§72.4), the count of contribution acts, the
first-gift sequence (DonorMath's shape), the bonus engine's
unbonused accumulator (§72.6), and the anti-cycling netting
state (§72.5).

Why not bend what exists — argued from the shipped shapes:
`donors` entries are count-shaped ({name, count, first}) and
DonorMath's pins assert exactly that shape; §71 already refused
to bend it for coin and added `companyDonors` instead. §72's
entries are value-shaped with two fields neither sibling needs
(unbonused, net). A third record is the book's established
growth pattern — one ledger per species of act, each with its
own pure math (`DonorMath`, `CompanyDonorMath`, now
`ContributionMath`) — and one READING that composes them.

**Per-faction standing, per-town events — the reading of
"cites log it."** The book is per-faction by construction
(§41: "gifts to Argutus say nothing about any other faction,
and titles earned here are held here"), so a contributor's
STANDING is held in the faction whose towns they stocked —
deposits at any of its towns add to one standing. But every
individual act is logged in the faction's activity book NAMING
THE TOWN (`NpcFactionStore.logActivity`, the §50/§64 pattern),
so each city can read its own chronicle: who gave, what, when,
worth how much. The standing is the faction's; the memory of
the act is the town's. (Flagged as Open Question 3 — the
alternative, per-town standings, would fragment one giver's
honour across a faction's towns and multiply the book per
town; §72 specs per-faction and lets Tyler reverse it.)

**The Roll surfaces print three sections, one provider each,
no drift:** the Roll of Honour (§41 citizens, `donorRollLines`,
NpcManager:891 — untouched), then a **Contributions** section
from a new provider `contributionRollLines(factionId)` merging
§72's player contributors and §71's company donors into ONE
value ordering (total descending, first-gift seniority breaks
ties — DonorMath's rule), each line carrying its species in
its verb: "‹Title› ‹name› — ‹value› contributed" (player) /
"‹Title› ‹Company› — ‹total› given" (§71's line, unchanged).
The city's memory does not care about the giver's legal form;
the line's verb remembers it. Surfaces: TownHub town detail,
`/town info`, the Director briefing — the §41/§71 surfaces,
extended in the provider so both legs print identically
(§67 law).

## 72.3 The goods rail — putting stuff in the chest counts

**The mechanism: an NPCs listener on the town's designated
store chests**, crediting the placing player at the moment of
the act — the DeliveryChestListener precedent (Companies,
HIGHEST) moved to the other side of the counter: that listener
credits a hauler's contract from what lands in a stamped chest;
§72's credits a citizen's standing from what lands in his
town's own chest.

- **Which chests.** A town's designated stores resolve through
  `TownStore.storeFor(t)` — the same {material, food} refs the
  exporter, the build engine, and the food draw already read.
  A click is a contribution only when the top inventory's
  location matches a TOWN store record's material or food ref.
  Household stores (a player's own citizens' chests, same
  `stores` map, different owner key) are NOT town stores:
  stocking your own household is not a gift to a city.
- **Which stores count — the call: BOTH.** The MATERIAL store
  is the order's named case ("for the city or faction to
  sell" — the §50 rail runs on it). The FOOD store counts too,
  and the brief argues it rather than assuming it: food
  deposited is eaten by citizens through the daily draw — a
  real transfer of real value the town would otherwise buy
  (the §65 ledgers carry bought food as a cost the town
  avoids), and §64's `giveFood` already treats carried food as
  a gift with leaning value. A memory that honoured logs but
  denied bread would misread the city's own life. Both chests,
  one rule, valued on the same price layer (§72.4).
- **What counts as a placement** — a pure classifier,
  `ContributionChestMath`, mirroring `DeliveryChestMath`'s
  existence, fail-closed (any action it does not recognize
  credits NOTHING — unnamed flows don't count):
  - Cursor placements (PLACE_ALL / PLACE_ONE / PLACE_SOME)
    into the top inventory: credit the placed count of that
    material.
  - Shift-click (MOVE_TO_OTHER_INVENTORY) from the player's
    inventory: credit what actually lands — the placed amount
    computed from the pre-click chest exactly as
    DeliveryChestListener.credit computes it (space from
    existing stacks + empty slots; a full chest credits 0 and
    nothing is booked for items that never landed).
  - Drags (InventoryDragEvent): a town store is the town's
    everyday chest and CANNOT be made deposit-only like a
    contract chest, so drags are credited, not refused —
    per-slot deltas (new stack − old stack over the top
    inventory's raw slots) sum to the placed count per
    material. Exact by construction.
  - Swaps (SWAP_WITH_CURSOR, hotbar swaps): netted through
    §72.5's machinery — the incoming material credits as a
    deposit, the outgoing debits as a withdrawal, same event.
  - Withdrawals (pickup, COLLECT_TO_CURSOR, shift-click OUT):
    no credit; they feed §72.5's netting as withdrawals.
  - **Hoppers, droppers, other plugins, and the Director's own
    hauls have no player and credit nothing.**
    InventoryMoveItemEvent is never read. A citizen's hand is
    not a player's hand (§72.8).
- **Protection is untouched.** The listener observes at
  HIGHEST with ignoreCancelled=true and NEVER un-cancels:
  Factions' claim protection decides who may open the chest at
  all, exactly as today. §72 credits only deposits the world
  already allowed. (The inverse of DeliveryChestListener,
  which lifts one refusal for one contract; §72 lifts none.)

## 72.4 Valuation — the fork, decided

**VERDICT: a goods contribution books at DEPOSIT-TIME market
value**, priced through the shipped §50 layer — the same
resolution `priceBill` uses (live `MarketPriceHook.priceFor` →
the daily snapshot shadow → no price), via the manager's
`marketReference` — at the moment the items land.

Why not realized sale value — the honest price of the other
fork, stated in full:

1. **The exporter cannot attribute a sale.** `directorSurplus
   Sales` iterates the chest's AGGREGATE totals and sells
   slices; there are no lots. Realized booking needs lot
   accounting threaded through the exporter, BuildEngine's
   consumption, the §61 reserve, and the citizen food draw —
   a second inventory ledger living inside the chest,
   reconciling every consume path. That is the most invasive
   system in this brief's option space, bought to answer a
   question deposit-time pricing answers with a shipped hook.
2. **Realized books ZERO for the town's most useful gifts.**
   Goods the town consumes itself — logs hauled into a
   CITIZEN_HOUSE, bread eaten by citizens — never reach a
   sale. Their worth to the town is the purchase they
   displaced, which is real and immediate. A memory that
   valued only what was resold would deny exactly the
   contributions Tyler named ("putting stuff in the chest").
3. **The order's emotional core is the moment of the act.**
   "Even just putting stuff in the chest" should feel counted
   when it happens (§72.9's feedback), not in a sale report
   days later — if the surplus ever sells at all.

The costs of deposit-time, named and bounded: it can book
value for goods later wasted (bounded — the §61 reserve and
the build/food draws consume town stock for town purposes;
waste is the town's management, not the giver's fraud), and
it rides live prices (bounded — the price is the market's own,
read from the same table Divinity trades on; a player cannot
quote it, only time it, and §72.5's daily cap bounds what
timing can win).

**Which value: full market reference, NOT the 0.5 export
realization.** The contribution measures what the gift is
worth TO THE TOWN. A build material consumed by a project
displaces a purchase at contract/import prices at or above
reference; food displaces a purchase at reference; only the
surplus slice realizes 0.5×. Crediting everything at the
fire-sale rate would halve the honour for the exact goods
towns most need and never sell. One number, the reference —
the same number §50 prices bills and §52 appraises units with.

**Unpriced materials book at 0 — and are still logged.** When
the price layer returns no price (no live entry, no snapshot
entry), the deposit books in the activity log with item and
count and adds 0 credited value; the feedback line says the
market prices it at nothing (§72.9). Junk is worth what junk
is worth, and the market — not a fallback constant — is the
judge. This deliberately diverges from `priceBill`'s
FLAT_REFERENCE fallback: contract pricing needs SOME price to
function at all; honour needs none, and flat-crediting
unpriced bulk (a stack of anything at 2.0/unit) would let
unpriceable volume farm the ladder. No floor is invented.

## 72.5 Anti-cycling — the gift stands, the same goods can't be given twice

The order's rule: **a deposit counts once and becomes the
city's.** §72 enforces it with high-water netting, per
(faction, giver, material), stored in the contributor record's
`net` map as three counters — deposited, withdrawn, highwater:

- A deposit raises `deposited`; the giver's NET position for
  that material is `deposited − withdrawn`; credited value
  books ONLY on the amount by which the net position rises
  ABOVE its previous `highwater`, priced at that moment's
  reference. The highwater then rises to meet it.
- A withdrawal by the giver lowers the net position. It NEVER
  un-books value already credited (the Roll erases nothing —
  §41/§71 precedent; the gift stood, the town may already have
  built with it) — but re-depositing the same goods only
  refills the net position toward the highwater and books 0
  until genuinely new goods push past it. Withdraw-and-redeposit
  cycling earns exactly nothing, forever, per material.
- Town consumption is not a withdrawal: the exporter selling,
  BuildEngine consuming, citizens eating — none of it touches
  any giver's counters, because none of it is the giver's
  hand. A player whose gifted logs were built into a house
  keeps a net position the town's use cannot erode; only his
  own taking-back lowers it.
- **Backstop cap:** credited goods value per giver per faction
  is capped per day (`director.contribution.daily-value-cap`,
  default **500** — two house-bills of stock; a Patron's whole
  tier in a day is possible, a Founder's is not). Coin gifts
  (§72.7) are exempt — coin cannot cycle (it leaves the
  player's purse for the treasury in one audited motion).

**What taking your deposit back IS, in world terms.** The
chest stands on claimed land; Factions protection already
decides whose hand may open it, and §72 neither adds nor lifts
a refusal. For a town member with store access, withdrawing is
mechanically lawful — §72's answer is bookkeeping, not
criminalization: your standing keeps the honour of the gift,
your net position remembers the reclaim, and the same goods
can never earn twice. Withdrawing goods OTHERS gave is not
§72's subject at all — it is ordinary theft under Factions/
Justice law, exactly as before §72 existed. One chronicle
line: a withdrawal that drops a giver's net position below
their highwater logs a RECLAIMED activity entry — the book
remembers both directions.

**The residual hole, named:** two colluding insiders — A
deposits, B (with store access) withdraws, B deposits and
books. B's hands genuinely moved goods into the chest; the
netting is per-giver and cannot see that the goods were the
town's own. Mitigations, in order: store access is already
restricted by the claims layer to the town's own people (the
collusion requires an insider, not a stranger); the daily cap
bounds the take at 500/day per giver; and the RECLAIMED/
deposit activity lines make the pattern visible in the book
to any officer who reads it. §72 accepts this hole rather
than inventing cross-player stock provenance — the same
judgment §71.2 made about goods attribution, one level down.

## 72.6 The bonus engine — loyalty, paid weekly, in coin

**Form: a weekly percentage of unbonused contribution value,
paid in coin from the faction treasury to the player's real
balance.** On the weekly beat (§71's cadence — the 04:00 full
cycle when `dayIndex % 7 == 0`, beside the assessment beat and
`townPoolDaily`), for each contributor in the faction with
`unbonused ≥ 50` (the minimum — gratitude is not paid in
dust):

- bonus = `rate × unbonused`, rate from the government table
  (§72.7's bend; baseline **10%**);
- the payment rides the shipped offline-deposit seam (the §51
  settlement sweep's `economy().depositPlayer` — an offline
  loyalist is paid without joining, exactly once, the
  accumulator zeroing only on a successful deposit);
- on payment, `unbonused` resets to 0 — the town has thanked
  this tranche; the lifetime `value` and the ladder standing
  never decrease. If the treasury cannot pay under §72.8's
  caps, NOTHING is paid and NOTHING is zeroed: the whole
  amount defers to the next beat. The book remembers a debt
  of gratitude; it never dribbles partial thanks.

**Milestone payments at ladder crossings: REJECTED.** The
weekly percentage already pays on the same value; a crossing
bonus would pay twice for one act. A crossing is instead
marked where it happens: the title line on the Roll, a
CONTRIBUTION_MILESTONE activity entry, and a Director
briefing line ("the town marks ‹name›'s rise to Patron").
Honour at the crossing, coin on the cadence.

**Perks: REJECTED for v1, each on its rail.** §53 rent relief
for a contributor-tenant — the rent beat (NpcManager:5299,
`PropertyMath.rentDue`) charges citizens' purses, and §72's
contributors are PLAYERS; player tenancy pays through §52's
own surfaces and a credit balance consulted there is a second
bonus currency with its own accounting. §52 purchase priority
— no queue exists to prioritize in; units sell first-come,
and inventing a queue is a system, not a perk. Fee waivers —
no fee surface names contributors. Coin is the universal
solvent and its seam is shipped; v1 pays coin only, and says
so.

**Companies are NOT bonused — §71's wall.** A §71 gift "comes
back never, in any event"; paying a loyalty bonus on company
coin would convert the gift into a delayed-return instrument
— the exact blur §71.7 forbids. The bonus engine reads ONLY
§72's `contributors`. A company's reward is its standing on
the roll (§71); a person's reward is standing AND the weekly
thanks. The two species stay as separate as §71 made them.

## 72.7 The government bend — who is thanked, and how

Config family `director.loyalty-bonus.<gov-id>.{rate,
eligibility, destination, adherent-split}` with
`LoyaltyBonusMath.defaultPolicy` as key-by-key fallback — the
§53/§71 shape. The RATE is 10% on every row but one: the bend
lives in eligibility, destination, and framing — the axes
§71's credit column already bends — because the rate is a
§65 number and eleven rates would make the sustainability
math eleven-headed (§72.8 prices ONE rate). Structural
exceptions are named where a government's character breaks
the form itself.

| Gov | Eligibility | Form | Framing |
|---|---|---|---|
| **Republic** | Everyone | Coin, 10% | FULLY PUBLIC — bonus lines print on the public register beside the gifts (§71's row, kept) |
| **Fascist** | Faction MEMBERS only — loyalty is owed to the state; foreign gifts book (§72.9) but are never bonused | Coin, 10% | "The State's gratitude" — the payment is framed as favour from above, and the roll carries the state's banner (§71) |
| **Monarchy** | Everyone | Coin, 10% | ROYAL BOUNTY — paid in the crown's name; the honour is the notice |
| **Theocracy** | Everyone, SPLIT: state-faith adherents 10%, others 5% | Coin | The temple thanks its own first — the adherent bend mirrors §66.9's adherent pricing; booked as alms-return |
| **Collective** | Everyone — but NO individual payment exists | POOL-SHARED: the week's computed bonus pool is deposited into the §52 town pool instead of purses | The commons thanks the commons; the giver's reward is the pool line and the log — §53's socialized precedent, §71's landing |
| **Oligarchy** | Everyone | Coin, 10% | RANKED — the payment prints on the ranked ledger with amounts; prestige is the real bonus (§71's row, kept) |
| **Anarchist** | — | NONE: no contributor ledger standing is kept (activity chronicle only, §71's anarchist row), so there is nothing to bonus and no bonus beat runs | Mutual aid is its own reward; nobody keeps honour lists — or pays from a list — under anarchy |
| **Warband** | Everyone | Coin, 10% | GIFT-EXCHANGE — "the band returns gift for gift," announced (§71's row, kept) |
| **Junta** | Faction MEMBERS only — the council rewards its own | Coin, 10% | Council-framed; the book records the payment beside the member's name — the council remembers both ways (§71) |
| **Feudal** | Everyone | Coin, 10% | THE LIEGE'S GENEROSITY — paid from the host town's faction in the lord's name; the payment reports up to the faction book as §71's feudal credit does |
| **Technocracy** | Everyone | Coin, exactly 10%, auto-paid on the beat | DATA — the payment line prints the formula's inputs (unbonused × rate, pool cap applied); nobody's discretion, like §53 FORMULA rent |

Posture reads the RECEIVING faction's government (the town
being stocked is the town that thanks — §71.3's landing/
recognition precedent). A contributor's home government is
irrelevant to his bonus; the city's character governs the
city's gratitude.

## 72.8 §65 agreement — bonuses are outflows, capped three ways

Bonuses are treasury OUTFLOWS and §72 prices them against the
shipped §65 ledgers (reference city: IN 749.2/day, OUT
707.5/day, NET **+41.7/day**, treasury ≈ 2,500, reserve floor
defended by every shipped spending path — NpcManager:4570,
4614). Three caps, all hard:

1. **Proportionality.** A bonus is at most 10% of value the
   town actually received and still holds un-thanked. The
   outflow is structurally downstream of an inflow at least
   ten times its size — goods received either displaced
   purchases at reference value or sold at 0.5× reference, so
   even in the worst composition (every gifted item merely
   resold) the town realized 5× the bonus it pays.
2. **The weekly pool cap.** Total bonuses paid by one faction
   in one beat ≤ **10% of (treasury − reserve floor)**
   (`director.loyalty-bonus.pool-cap-pct`, default 10),
   computed on the beat's opening treasury with the floor
   from the shipped `GrowthLoopMath.reserveFloor` read. If
   the computed bonuses exceed the pool, ALL defer (no
   pro-rata dribble — §72.6). Reference city: headroom ≈
   2,000 → pool cap ≈ 200/week ≈ 28.6/day amortized — and
   reaching it requires 2,000 of FRESH contributions that
   week, value the town actually received; a normal week
   (a few hundred contributed) pays ≈ 20–50, ≈ 3–7/day
   amortized, inside the +41.7 margin without touching it.
3. **The runway suspension.** No bonus beat runs while the
   faction's runway is short — `SustainabilityMath.
   runwayDays(treasury, burn)` below
   `director.sustainability-runway-days` (30, the §65.5
   threshold) suspends bonuses entirely, and no payment may
   take the treasury to or below the reserve floor. Loyalty
   is paid from surplus, never from the seed: §65's own law
   is that a town draining to the floor pauses spending, and
   gratitude is spending.

**In the ledger:** the good-day line gains a memo, not a
number — bonuses are lumpy weekly outflows bounded by the
pool cap, not a daily line; the worst sustainable case
(pool cap hit weekly, forever) costs ≈ 28.6/day against a
week in which the town received ≥ 2,000 of gifted value, and
the suspension rule zeroes the line exactly when the city
cannot afford it. A badly-run city (−300/day, §65) receives
the same protection: bonuses defer, then suspend — they can
never be the line that kills a town. **No locked §65 number
moves** (output 28, the 25/day wage, the 0.80 loop, the caps,
the runway threshold — all untouched); §72 adds an OUT line
that is proportional, capped, and self-suspending.

## 72.9 Whose town, whose bonus — edges

- **Player coin gifts (the completeness rail).** Text
  `/town donate <town> <amount>` (TownCommand family, beside
  `/town info`) · GUI: a **Donate** action on the TownHub town
  detail beside the Roll it feeds, amount by the same
  prompt/ladder §71's Give door uses. One manager path,
  `donatePlayer`: Vault-withdraw the player (real money moves
  or nothing does — §64's law), `treasuryDeposit` the town's
  faction, book into `contributors` at full face value.
  Minimum 1 ("a gift must be worth something" — §64's voice).
  Deliberately NOT §71's `/donate`: that verb acts for the
  caller's COMPANY, and a CEO giving personally must never
  blur the species (§71.7). Two verbs, two books, no shared
  path but the treasury seam.
- **Foreign generosity.** BOOKED, always — the log is the
  town's memory of what it received, from any hand (§71's
  foreign-giving precedent: record under the receiver). The
  BONUS follows the receiving government's eligibility row:
  under Fascist/Junta rows a foreigner's gift stands on the
  roll and is never bonused; under open rows he is thanked
  like a neighbour. Posture abroad, gratitude at home.
- **Citizens cannot contribute.** No citizen has a deposit
  act; the Director never books contributions for itself, its
  citizens, or its state companies (§71's double-booking ban,
  extended): state coin and state goods moving inside a state
  town are logistics, not loyalty. The bonus engine therefore
  never pays state coin to state people on state "gifts" —
  every bonused contributor is a player who parted with his
  own property. Player members of NPC-led factions ARE
  bonused normally: their gift was really theirs.
- **Dissolution.** A dissolved faction's book is §49/Factions
  law; §72 adds no erasure (§41/§71 keep none). A contributor
  record in a surviving faction persists untouched by any
  single town's fate — the standing was always the faction's.
- **The Anarchist exception is total.** Under an Anarchist
  receiving government, deposits still land in the chest and
  still feed the town — but no contributor record is kept and
  no bonus ever pays (§72.7). The act is mutual aid; the
  chronicle (activity log) is the only memory, exactly §71's
  anarchist row for company coin.

## 72.10 Surfaces — parity from birth (§67 law)

- **The log read:** the Contributions section (§72.2) on
  TownHub town detail + `/town info` + Director briefing —
  one provider per section, both legs identical. The per-town
  chronicle rides the shipped activity surfaces (the Director
  briefing's activity lines + `/npc director` text), which
  already print CONTRIBUTION entries naming the town.
- **Deposit feedback (the act should FEEL counted).** On a
  credited deposit, one chat line to the giver: "‹Town›
  records your gift: 64× OAK_LOG — worth 47. Your standing:
  312 contributed." Spam guard: feedback aggregates per
  (player, town) over a 10-second window — a player
  shift-clicking nine stacks hears ONCE, with the summed
  items and value; withdrawals never trigger feedback;
  unpriced deposits report "the market prices it at nothing —
  the town logs it anyway" inside the same aggregated line.
  The activity entry (CONTRIBUTION, amount = credited value)
  books per deposit EVENT (not per window) — the book is
  exact even where the chat is kind. Notable days surface:
  a giver whose credited value in one town crosses 100 in a
  day earns a Director briefing line; smaller acts live in
  the log only.
- **The bonus read:** a payment fires a CONTRIBUTION_BONUS
  activity entry (giver, amount, the government framing) —
  readable on both Director surfaces — and tells the receiver:
  chat line if online; if offline, the deposit lands silently
  (§51 settlement precedent) and the entry waits in the book
  he can read. No new surface is invented for either leg.

## 72.11 Tests (pins for the build) + open questions

**ContributionMath:** valuation (live price books at
reference; snapshot shadow books when the market is down;
unpriced books 0 AND logs; canonical name mapping — WOOL →
WHITE_WOOL — inherited from the hook); netting (deposit →
withdraw → redeposit of the same material books 0 the second
time; genuinely new goods above the highwater book at the
new price; a withdrawal never reduces lifetime value; town
consumption paths never touch a giver's counters — asserted
against the exporter/build/food call sites); daily cap
(credited goods value stops at exactly 500 per giver per
faction per day; deposits past the cap still land — the goods
are the town's regardless — and book 0 further credited value
that day);
ladder boundaries shared with §71 (249/250, 999/1000,
2499/2500, 7499/7500); merged roll ordering (value desc,
first-gift tiebreak, species verbs intact).
**ContributionChestMath:** classifier table (cursor place,
space-limited shift-click — a full chest credits 0, drag
per-slot deltas sum exactly, swap nets both directions,
COLLECT_TO_CURSOR is a withdrawal, unrecognized actions
credit nothing); no-player flows (InventoryMoveItemEvent
never read — pinned by the listener's registration list).
**LoyaltyBonusMath + manager:** the government table verbatim
for all eleven rows; bonus = 10% of unbonused at the weekly
gate only (dayIndex % 7), minimum 50; pool cap defers ALL
payments whole when exceeded; runway < 30 suspends; no
payment breaches the reserve floor; accumulator zeroes only
on a successful deposit (a failed deposit retries next beat,
never double-pays); Collective pays the pool and no purse;
Theocracy splits 10/5 on adherence; Fascist/Junta refuse
foreigners and pay members; Anarchist keeps no record and
runs no beat; companies never appear in the bonus population
(§71 wall — asserted against a faction holding both books).
**Parity:** every §72.10 pair driven to the same provider/
manager call (the §67 test shape); `/town donate` and the
hub Donate action refuse identically (no town, amount ≤ 0,
insufficient balance books nothing).

**Open questions (Tyler's, with recommendations):**

1. **Titles** — inherits §71.11 Q1 undecided: the §41 words
   (Benefactor/Patron/Pillar/Founder) on BOTH value ladders,
   or species-specific titles? **Recommend the §41 words** —
   §72 shares §71's ladder numbers (250/1,000/2,500/7,500)
   for the same reason: one honour vocabulary, and a player's
   7,500 SHOULD be rarer than a company's — the ladder tells
   the truth about scale on facing pages of the same book.
2. **The bonus rate** — flat 10% with the bend in
   eligibility/destination/framing, or a per-government rate
   column? **Recommend flat** — the rate is a §65 number; the
   character lives in who is thanked and how (§72.7). The
   config family carries a rate key per government either
   way, so a later ruling can bend it without a rebuild of
   the math.
3. **Standing: per-faction (as specced) or per-town?**
   **Recommend per-faction** — the Director book is
   per-faction by construction, and a giver who stocks three
   of Argutus's towns has ONE loyalty to Argutus; per-town
   standings would triple the bookkeeping and strand honour
   in towns he no longer visits. The per-town chronicle
   (activity log) already gives each city its own memory of
   the acts themselves.

*Noted neighbour, out of scope:* Tyler's 18:34 question had a
second half — recognition for QUESTS/contracts fulfilled.
§72 is the contribution half. A service record (fulfilled
contracts/requests counted per player) is a separate design
on separate rails (Companies' completion paths, the request
board) and is NOT specced here; it wants its own order.
