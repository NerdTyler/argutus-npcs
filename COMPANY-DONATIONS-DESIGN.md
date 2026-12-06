# §71 — Company donations: let companies donate, based on government type

**Tyler's order, main chat, 2026-11-29 18:31 EST:** "let companies
donate, based on government type." Asked at 18:30 whether companies
can donate today, the code-verified answer was NO — no rail, no
recognition (see §71.1). This is the design that closes it.

**Status:** DESIGN ONLY — commissioned 2026-11-29. This brief
reserves **§71**; SPEC.md gains the section when §71 builds, in
the post-train wave alongside §68/§69/§70 and the vampire law. Do
NOT edit SPEC.md from this brief. Builds on the post-train tree,
both variants, staged per the batch convention.

All mechanics below are grounded in the shipped code:
`logic/DonorMath` + `NpcManager`'s §38 release path (the §41
ledger), `NpcManager.investCompany` (§56.5), `hook/CompaniesHook`
(`companyTreasuryWithdraw`/`companyTreasuryDeposit`,
`CompanyInfo`), `store/NpcFactionStore.DirectorEntry` (the book
both ledgers live in), `VillageManager.giveMoney` (§64),
`townPoolDaily` (the §52 pool protocol), Companies' `model/Loan`
+ `BankManager` (faction-borrower loans, credit entries) and its
§6 contract board (faction-posted, escrow-paid delivery
contracts).

---

## 71.1 Pre-state — why companies cannot give today (verified)

- **The §41 ledger is player-shaped at the key.** `DirectorEntry.
  donors` is a map keyed by donor **player UUID** ({name, count,
  first}); `DonorMath`'s own header states the runtime "increments
  it ONLY on a completed §38 release" — a player releasing a
  personal citizen to a town. There is no company key form and no
  second increment site in the codebase.
- **Citizens are PLAYER- or FACTION-owned** (`OwnerType`); §38
  release is a player act on a player's own household. A company
  owns no citizens and can release none.
- **No donate/gift verb exists** in Companies or NPCs. Company
  money reaches towns only through priced doors: delivery
  contracts (paid), bank loans (interest), §56.5 investment
  (a position that retires at 150%).
- **Goods move unattributed.** A chest deposit records no donor
  for anyone; the only attributed goods gift in the stack is
  §64's FOOD vector, and it works because the actor is a faction
  LEADER's hand and the leaning it feeds is faction-keyed. A
  company has no hand.

## 71.2 What counts as a gift — UNIFORM definition (the verdict)

**The gift definition is uniform across all eleven governments;
the table governs posture, authority, landing and credit — never
what a gift is.** Verifiability is a property of the rails, not
of regimes: a form either leaves an exact paper trail in shipped
systems or it doesn't, and no government's character changes
that. Three forms count, all exactly valued, all recorded at
the moment of the act:

1. **COIN** — company treasury → the receiving town's faction,
   withdrawn via `CompaniesHook.companyTreasuryWithdraw` (the
   §56.5 seam), no return expected, no escrow, no position.
   Minimum 1 (the §64 rule: "a gift must be worth something").
2. **LOAN WRITE-OFF** — a creditor company's CEO closes a loan
   whose borrower is a FACTION (Companies `Loan.PartyType.
   FACTION` — the instrument already exists, §18.3) and forgives
   the outstanding balance. Gift value = `totalOwedLocked −
   paidTotal` at the moment of forgiveness, read off the loan
   record to the cent. The forgiveness is a Companies act
   (BankManager) with its own credit entry; the debt dies, the
   gift books.
3. **CONTRACT-PAYOUT WAIVER** — a company performing a
   faction-posted delivery contract declares the contract a
   GIFT at acceptance (CEO-only, irrevocable once set — declared
   before performance so there is no race with the completion
   payout). On completion the escrow refunds to the poster's
   treasury instead of paying the company. Gift value = the
   waived payout, the escrowed amount, exact by construction.

**Raw goods into a chest do NOT count in v1** — named, not
silent. No attribution rail exists: any hand can drop a stack,
and §50's price layer could value it but nothing can prove
whose it was. Inventing deposit attribution to make goods
count is a bigger system than §71 and a gameable one (drop,
claim, watch the Director haul it into a build). If Tyler
wants goods later, the honest rail is form 3's shape — a
recorded delivery under a gift-flagged contract — which v1
already gives him for contract work.

A gift NEVER creates an escrow contribution, a position, a
payout claim, or a refund right. That is the whole separation
from §56.5: investment comes back at 150% or refunds pro-rata
at dissolution; **a gift comes back never, in any event,
including the receiving town's dissolution** (the money is the
faction's from the moment it lands — a dissolved TOWN doesn't
unland it; a dissolved FACTION is §49/Factions law and §71
doesn't reach it).

## 71.3 Whose government, whose town — the reading rules

Three reads, each from an existing anchor:

- **POSTURE + AUTHORITY** (may/must the company give, who signs)
  read the government of the company's **HOME TOWN** — the town
  containing its HQ claim. This is Companies' own anchor:
  §17 nationalization already keys a company's regime exposure
  to its HQ territory ("companies in his fiefs"). A company
  with an HQ claim on land held by no town reads the land's
  faction government. A company with **no HQ claim at all is
  homeless for §71**: voluntary rows only — no assessment can
  reach a company with no seat (named: you cannot levy a firm
  that isn't anywhere).
- **LANDING + RECOGNITION** read the **RECEIVING town's**
  government — the §53 precedent (rent policy keys on the
  town's government, not the landlord's).
- **THE VERB TARGETS A TOWN**, like `investCompany` does: the
  town determines the receiving faction (towns carry the
  faction; treasuries are per-faction — there is no per-town
  coin purse to land in except the §52 pool, which is exactly
  why the landing column below is short). Loan write-offs are
  faction-level instruments: their gift records against the
  borrower faction's **capital town**.

Build seam, named: `CompaniesHook.CompanyInfo` today carries
{id, name, ceo, industry, treasury, memberCount} — no HQ.
§71's build adds the HQ claim key to the hook (Companies
exposes it; NPCs resolves claim → town through Factions, the
same mapping §49 uses). Unresolvable ⇒ homeless rule above.

## 71.4 The per-government table

Config family `director.donation-policy.<gov-id>.{posture,
assess-pct, floor, cap-pct, landing, credit}` with
`DonationPolicyMath.defaultPolicy` as the key-by-key fallback —
the §53 shape exactly (`director.rent-policy.*` is the model).
Assessment cadence for compelled/expected rows: **weekly**,
judged at the 04:00 daily beat when `dayIndex % 7 == 0` for the
faction. Assessment base: **% of company treasury above the
floor** — treasury is the stock Companies actually ledgers
(Company.treasury, TierMath, market close snapshots); Companies
keeps NO revenue ledger, and §71 does not invent one to tax a
flow it cannot measure. Floor (all compelled rows): treasuries
≤ **500** owe nothing — a broke shell is not levied (Companies
§17's own phrase for the same mercy). Cap (all compelled rows):
no single assessment exceeds **10% of treasury** — the state
directs giving; it does not liquidate firms by instalments.

| Gov | Posture | Who gives / who directs | Lands | Credit |
|---|---|---|---|---|
| **Fascist** | COMPELLED — the corporate contribution: **5%** of treasury above floor, assessed weekly | The STATE assesses (faction leader's book carries the obligation; Director books it for NPC-led factions); the CEO pays. The company chooses nothing but the day | Faction treasury | STATE-ABSORBED in form: the roll names the company under the state's banner — "by direction of the State" |
| **Collective** | COMPELLED by structure — the surplus sweep: treasury above a **250** operating floor is swept weekly | NOBODY signs — there is no private discretion to exercise; the beat moves it (state-levy seam, §71.6) | §52 town **pool** | THE COLLECTIVE — no company line; the commons is thanked, per §53's socialized precedent |
| **Junta** | EXPECTED — the council's contribution: **5%** assessed weekly | Officer council assesses (leader/officers); CEO pays or wears the arrears | Faction treasury | The company, recorded — the council keeps the book and remembers both ways |
| **Monarchy** | ENCOURAGED — voluntary, honour-priced | CEO only | Faction treasury (the crown's towns) | PERSONAL: the roll names company **and CEO** — "by royal notice"; the honour is the pressure |
| **Theocracy** | EXPECTED as tithe — **2%** weekly for companies whose CEO adheres to the state faith; voluntary alms for all others | CEO gives; the temple receives (leadership-as-court, §17's shape) | Faction treasury, booked as OFFERINGS (faith-ledger earmark — Faith holds no purse; §66.9's money is state-borne the same way) | THE TEMPLE thanks: the roll is read on the faith surfaces too; tithe-standing (faithful / lapsed) prints beside the name |
| **Republic** | VOLUNTARY — no assessment exists | CEO only | Faction treasury | FULLY PUBLIC: the roll is a public register — name, each gift, running total (a republic that pays full market cash for seizures, §17, does not levy gifts) |
| **Oligarchy** | VOLUNTARY — philanthropy as standing | CEO only | Faction treasury | RANKED LEDGER: the roll sorts by coin and prints amounts — prestige is the currency. Named plainly: a gift buys NO vote, office, or ruling; the moment it did it would be a bribe, and bribery is Schemes'/Justice's territory, not §71's |
| **Feudal** | EXPECTED as customary gift to the liege's town — no % assessment; custom, not arithmetic (a gift below **100** in a week the company was assessed nothing still reads as a slight — flavour line in the book, no teeth) | CEO gives to the HOST LORD's town | Town's faction treasury — whole; the liege takes notice, not a cut (the §53 liege tax skims rent, never gifts) | PERSONAL LOYALTY: recorded in the town roll AND reported up to the faction book — the liege sees who honours him |
| **Technocracy** | EXPECTED as computed contribution — **formula: 3%** of treasury above floor, assessed weekly, auto-debited after one beat's notice in the book | The FORMULA directs (like §53 FORMULA rent, nobody's discretion); CEO may pay early by the same verb | Faction treasury | DATA: public aggregates + the company's own exact record — and the record feeds its §17-tribunal performance file (contributions are data; arrears are data) |
| **Warband** | VOLUNTARY — gift-exchange, not tax (a warband takes by war, §17 spoils; it does not assess) | CEO only | Faction treasury (the war-chest) | ANNOUNCED: the gift and giver are proclaimed — the roll line names the gift; the giver is "counted a friend of the band" |
| **Anarchist** | VOLUNTARY — mutual aid | CEO only (there is no one else; no assessment is constructible) | §52 town **pool** (the commons box) | NONE kept: no roll, no titles — the transfer is logged in the activity book only. Nobody keeps honour lists under anarchy; that is the honest row |

**Enforcement, named honestly (compelled/expected rows).**
§71's teeth are the teeth that already exist, no new seizure
invented: (1) an **ARREARS** entry in the Director book per
missed assessment, printed in the briefing until cured;
(2) Companies' **seizure-risk index** +5 per missed assessment
(the §17 bond-default precedent, same number, same index) —
under governments that can nationalize, a company that won't
give is a company the state looks at; (3) under Fascist/Junta
rows the arrears flag is visible on the town roll beside the
company's name (shame is a real instrument in both regimes).
Auto-debit exists ONLY where the table says the state moves
money itself (Collective sweep, Technocracy assessment) and
rides a dedicated Companies state-levy seam gated on this
table — Fascist/Junta assessments are issued, never taken:
taking company funds by force is §17 nationalization's rail,
and §71 does not borrow it.

## 71.5 Recognition — the company roll and the coin ladder

**A roll of its own, in the same book.** `DirectorEntry` gains
a second ledger, `companyDonors`, keyed by **company UUID**:
{name, total, gifts, first} — lifetime coin given TO THIS
FACTION, gift count, first-gift sequence (DonorMath's shape,
money where §41 counts heads). Pure logic in a new
`CompanyDonorMath` beside `DonorMath` — DonorMath itself is
count-based and is NOT bent. One provider,
`NpcManager.companyDonorRollLines(factionId)`, beside
`donorRollLines` (NpcManager:891), feeding every surface.

**The ladder (cumulative coin to one faction):**

| Total given | Title |
|---|---|
| 250 | **Benefactor** |
| 1,000 | **Patron** |
| 2,500 | **Pillar** |
| 7,500 | **Founder** |

The §41 words, deliberately (see Open Questions): one honour
vocabulary for the server. The scale, argued against §65's
reference city (20 citizens, treasury ≈ 2,500, daily IN ≈ 749,
wages 547.5/day, a delivery contract ≈ 150): **250** is a real
gift — a house's material bill, ten days of a citizen's wage —
not a tip. **1,000** is 40% of a starting city treasury.
**2,500** is a whole reference treasury. **7,500** is three
treasuries, roughly ten days of the city's ENTIRE income — a
founding-scale act, priced to stay rare. Ordering on the roll:
total descending, ties by first-gift seniority (DonorMath's
rule). Lines print "‹Title› ‹Company› — ‹total› given" —
the word *given*, never *invested* (§71.7's separation).

**Where it is read:** the §41 surfaces gain the company
section — TownHub town detail (beside TownHub:165's roll),
`/town info` text (TownCommand:72's pattern), the Director
briefing (NpcManager:4498's pattern) — plus, where the table's
credit column says so, the faith surfaces (Theocracy) and the
faction book (Feudal's report-up). Credit column governs the
FRAMING (state banner, temple thanks, ranked amounts, nothing
at all), never the existence of the record: even an absorbed
or anarchist gift is a book entry; what varies is who is
thanked in public.

## 71.6 Plugin ownership

- **NPCs owns:** the policy table + `DonationPolicyMath`; the
  ledger + `CompanyDonorMath`; the coin-gift manager path
  `donateCompany` (mirrors `investCompany`'s shape — CEO check
  inside, "Only the leader of X can commit its treasury", the
  same refusal voice); the assessment beat (inside the daily
  cycle beside `townPoolDaily`); the roll provider + all NPCs
  surfaces; the record seam other plugins call.
- **Companies owns:** the loan write-off act (BankManager —
  creditor-CEO only, FACTION-borrower loans only, its own
  credit entry kind); the contract gift-flag at acceptance
  (CompanyManager's accept path — CEO of the performing
  company, irrevocable, escrow-refund branch at completion);
  the state-levy seam (honours ONLY §71's Collective/
  Technocracy rows, called by NPCs with the policy row as the
  warrant — Companies does not decide governments); the HQ
  claim key exposure the hook needs.
- **The seam:** Companies books a write-off/waiver gift into
  NPCs through one reflective entry point —
  `recordCompanyGift(factionId, companyId, amount, form)` —
  the mirror of how NPCs calls Companies through
  CompaniesHook. NPCs unavailable ⇒ the Companies act still
  completes (the debt still dies, the escrow still refunds)
  but no honour books, and the act's result line says so.
  Money never waits on recognition.

## 71.7 Edges

- **Gift vs position, never blurred.** A gift takes NO project
  target (project-bound money is investment by definition —
  `donateCompany` refuses a template argument's very shape by
  not having one); `investCompany` never writes the donor
  ledger; a company may hold a §52 position in a town AND
  stand on its roll — `/invest info` and the roll print the
  two records in separate sections with separate verbs
  (invested/given), and the position's payouts never touch
  the donor total. The one deliberate crossing: NONE.
- **The pool leak, named.** Where the table lands a gift in
  the §52 pool (Collective, Anarchist), pool money services
  the town's positions pro-rata under the §52 protocol (49%
  cap, 1.5× retirement) — so under those two governments a
  gift CAN partially reach investors. That is not a §71 bug:
  it is those regimes' own logic (§53 routes socialized rent
  to the pool "whatever the owner type"), and the table says
  so on its face. Everywhere else gifts land in the faction
  treasury, which pays no positions.
- **Foreign giving.** ALLOWED. A company may give to any town;
  posture/authority still read its HOME government (no
  assessment reaches abroad, no foreign state directs it),
  landing/recognition read the receiver's row. On public
  rows the gift is public — it is therefore useless as
  espionage cover, which is correct: covert money is
  Schemes' subject, and §71 keeps no secret ledger.
- **Free villages are refused as targets** — named refusal,
  not a gap. §64's MONEY vector accrues leaning by FACTION;
  a village gift is a faction act, and a CEO who leads his
  faction already has that door (§64 giveMoney). §71 does
  not mint a company-keyed leaning.
- **Dissolution.** A dissolved company's roll line PERSISTS —
  name at last gift, running total, a "(dissolved)" marker.
  The town does not un-thank; §41 has no erasure concept and
  §71 keeps none. Its arrears, if any, die with it (there is
  nothing left to levy).
- **NPC state companies do NOT donate in v1** — named. The
  whole rail is player-CEO-shaped (exactly like §56.5, whose
  `investCompany` takes a Player), and an NPC faction's
  Director giving its own companies' coin to its own towns is
  a treasury moving money to itself. The Director's real
  generosity rails already exist — §50 contracts and §64
  faction gifts — and §71 adds no Director company-giving, so
  no coin is ever double-booked as both state spend and
  company gift.
- **A broke or absent rail.** Companies unavailable ⇒ the
  coin verb refuses as `investCompany` does ("Companies are
  not live"); a failed treasury withdrawal books nothing
  (real money moves or nothing does — §64's law).

## 71.8 §65 agreement

Donations are transfers INTO faction treasuries with **no
wage-loop return**: the §16 loop returns 80% of WAGES because
citizens spend them; a gift is not a wage and returns nothing
— it simply lands. Against the reference ledgers: a Patron-
tier gift (1,000) ≈ 24 days of the good-day margin (+41.7) —
donations are **lumpy capital events, not a sustainability
line**. The Director never plans on them: §65.5's runway math
ignores unlanded gifts entirely, and a landed gift is just
treasury, indistinguishable from any other balance. Compelled
rows are stated plainly: **an assessed contribution is a tax
by another name** — Fascist 5%/week on a firm holding 2,500
above the floor ≈ 100/week ≈ 14/day, claim-upkeep scale —
and its cost lands on the same company coin that funds §56.5
escrows and contract work, so compelled giving competes with
investment inside the company's own treasury. That tension is
the regimes' character, recorded, not smoothed. **No locked
§65 number moves** (output 28, the 25/day wage, the 0.80 loop,
the caps — all untouched); §71 adds an IN line the ledgers
never count on.

## 71.9 Surfaces — parity from birth (§67 law)

One manager path per act; GUI and text are two doors into it,
same refusals, same lines:

- **Give (coin):** text `/donate <town> <amount>` in
  PropertyCommands beside `/invest` (the investCompany text
  door's home, PropertyCommands:186) · GUI: HousingBoard
  gains a **Give** action beside Invest (the panel that calls
  investCompany at HousingBoard:366), amount by the same
  prompt/ladder the invest door uses. The verb acts for the
  company the caller CEOs (the hook resolves it, as invest
  does); a caller who CEOs no company gets invest's refusal
  voice.
- **Pay an assessment:** the same verb — paying early or
  paying an assessed obligation is one path; the book clears
  the arrears entry on payment. Director/leader surface: the
  assessment + arrears list prints in the Director panel and
  `/npc director` text (one provider), beside the §49
  proposal queue's pattern.
- **Loan write-off:** Companies' bank surfaces — text
  `/company bank forgive <loan>` + the loan panel's Forgive
  action (creditor-CEO, FACTION borrower only; both doors
  call the one BankManager act).
- **Contract waiver:** Companies' contract accept flow —
  text accept gains a `gift` flag; the GUI accept dialog
  gains the same toggle; the contract record shows
  GIFT-DECLARED on both legs thereafter.
- **The roll:** `/town info` + TownHub (§71.5) — one provider,
  both legs, the credit column's framing applied in the
  provider so the legs cannot drift.

## 71.10 Tests (pins for the build)

DonationPolicyMath: Tyler's table verbatim for all eleven
governments; case-insensitive ids + unknown fallback
(voluntary/treasury/public default); assessment math (floor
exemption at exactly 500, cap at 10%, pct of above-floor
only); cadence (dayIndex % 7 gate). CompanyDonorMath: record
gift (first gift enters at sequence, totals accumulate,
name refreshes, dissolved marker is display-only); ladder
boundaries (249/250, 999/1000, 2499/2500, 7499/7500); roll
ordering (total desc, first-gift tiebreak); per-faction
isolation. Manager: CEO-only refusal byte-identical in voice
to §56.5's; failed withdrawal books nothing; a gift forms NO
position and NO escrow (asserted against PropertyData);
pool-landing rows credit the pool and treasury rows don't;
write-off value = totalOwedLocked − paidTotal exactly;
waiver refunds escrow to the poster and pays the company 0;
assessment beat books arrears once per missed week and
clears on payment; auto-debit rows debit only under
Collective/Technocracy policy; homeless companies are never
assessed; foreign gifts record under the receiver's faction
with the home row's posture. Parity: every §71.9 pair driven
to the same manager call (the §67 test shape).

## 71.11 Open questions (Tyler's, with recommendations)

1. **Titles:** the §41 words (Benefactor/Patron/Pillar/
   Founder) on the coin ladder, or company-specific titles?
   **Recommend the §41 words** — one honour vocabulary; the
   roll line's "given ‹coin›" already separates the species.
2. **Teeth:** arrears + seizure-risk + roll-shame only, or
   harder (exclusion from the contract board while in
   arrears)? **Recommend the soft teeth for v1** — §17 is the
   hard rail and it already exists; §71 shouldn't grow a
   second punishment system before its first arrears.
3. **Ladder scale:** 250 / 1,000 / 2,500 / 7,500 as argued in
   §71.5. The numbers are config-shaped if he wants them
   moved; the argument (top tier ≈ 10 days of a city's whole
   income) is the part to rule on.
