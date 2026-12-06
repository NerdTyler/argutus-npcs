# §66 — Injury, healing, and the third strike (NPCs 1.5.24)

**Tyler's order, main chat, 2026-11-29 15:33 EST:** "let npcs get
injured and taken to a hospital/healing station to get healed" +
"let them die after a couple times getting injured."

**Status:** QUEUED — builds after §65 sustainability stages. Deploys
in the next batch, not piecemeal.

## 1. Injury comes from the world's existing dangers

Not a random death dice. Injury risk rides the work simulation (§37
away-work and the daily cycle): each working citizen's day carries an
injury chance weighted by **role danger** — miner, hunter, and
industry hands at the hot end; farmers, haulers, builders in the
middle; shopkeepers, priests, and civic roles at the cool end — and
by **exposure**: working outside the walls, war/raid states on the
town, and siege conditions multiply it. Combat events (wars, raids,
village defense) injure participants directly. The rates table ships
in SPEC §66; at city scale the §65 stress ledger's turnover
assumption (2–3 losses a month) must still hold for a normal trade
mix — dangerous towns run hotter and §65's math must say so.

## 2. The healing station

- **Hospital / healing station** is a real institution: a
  Director-buildable project on the usual rails AND a
  player-designatable building (the `/npc designate` pattern). It has
  capacity (beds) and needs a **healer** — a staffed citizen role.
- An injured citizen **stops working** (new citizen state on the
  existing state rails). Per the §5 recovery law, healing itself
  needs no transport — but reaching the station's accelerator does:
  a carrier (an unemployed or hauler citizen) and travel time on
  the §37 clock — nobody teleports. Treatment at the station then
  runs substantially faster than the unassisted rate (§5), scaled
  by injury severity and prior-injury count.
- **Food and wages while injured, stated plainly:** the injured still
  eat (food draw continues — a town feeds its hurt). Wages: follow
  the existing precedents (the §57 strike stipend is the nearest
  rail) and NAME the rule in SPEC §66 — no silent invention.
- A town's **healing capacity** (station beds, healer staffed or not)
  is a Director/Town Needs fact, planned like food and housing: a
  growing town queues a station the way it queues houses.

## 3. The Faith door

Where a town's life runs through a faith, the **temple is the other
door**: a registered temple with a priest citizen offers a healing
path on the existing Faith rails (NPCs-side, like the §64 village
church — no Faith-plugin surgery unless a hook honestly exists).
Name where each door applies: the hospital is throughput and
trauma; the temple serves faith towns and may differ in speed,
capacity, and who it will treat (adherents first is honest). A town
can have both; the Director routes to what exists.

## 4. The mark — injury count and death

- Recovery returns the citizen to work, but the injury is
  **remembered**: a persistent injury count on the citizen record.
- **Escalating frailty:** each prior injury makes the next one worse
  — longer treatment, worse survival odds. And there is a **hard
  number**: after a couple of injuries, the next one kills them
  (Tyler's words). The builder picks the number, states it in SPEC
  §66 and in the handoff in plain words (proposed shape: two injuries
  survived; the third is fatal unless treated at a staffed hospital,
  and even then the odds are poor — tune it, then NAME it).
- Treatment moves the timeline honestly (station fastest, temple
  path on its rails, unassisted slowest — §5), and the design names
  whether treatment also moves the fatal-odds for a marked citizen
  (§5's required decision). Death, when it comes, is the **existing
  death** — annals, memorial, succession, estate. No new death
  machinery.

## 5. Recovery law — settled by Tyler (main chat, 2026-11-29 15:34 EST)

Tyler's words: "they can heal slowly on their own, hospital/healing
station speeds it up." This replaces the open fallback question:

- **Baseline recovery is natural and slow, everywhere.** An injured
  citizen heals on their own over time with no building, no healer,
  and no transport required. Nobody is simply stuck injured forever
  for lack of a hospital.
- **The hospital/healing station is an accelerator.** Treatment
  there cuts recovery time substantially — the design names the
  rates (unassisted vs assisted recovery time, by severity/prior
  count). The design must also state honestly, either way, whether
  the station improves the **odds** on the injury that would
  otherwise kill a marked citizen — faster care saving the frail is
  the natural reading; name the decision in SPEC §66, don't leave
  it ambiguous.
- **The no-hospital town is viable but slower and more fragile** —
  its hurt are out of work longer and its marked citizens run the
  unassisted odds. That keeps the hospital worth building without
  making it a hard gate on survival.
- §58 inter-town transport survives as an *option*: a town with no
  station of its own may still send its hurt to a sister town's
  station for the accelerator (same faction, receiving capacity
  permitting) — a choice, never a requirement.

## 6. §65 interplay

Injury/death turnover is one of the shocks §65's sustainability
design must survive; the two designs agree or §66 doesn't ship.
§66's injury rates feed §65's turnover model (temporary loss of a
worker during treatment is a production dip in the stress ledger;
death is the vacancy it already models). If §65 staged assumptions
and §66's rates conflict, the handoff names the conflict and the
reconciled numbers.

## 7. Interface parity (the standing law)

Citizen panels show injury state and injury count; Town Needs and
Director surfaces show the town's healing capacity (station beds,
healer staffed, temple path available) — GUI and text saying the
same thing, as everywhere else.

## 8. Healing is also an industry (Tyler, main chat, 2026-11-29 15:35 EST)

Tyler's words: "add it into industry as well, so companies and
individuals can setup hospitals to make money."

Healing is not only a town institution — it is a **§56 industry**:

- **Operators:** companies can found and operate hospitals as
  industry positions (companies already hold industry positions
  under §56); individual players — and citizens, where the rails
  honestly allow — can set up a healing station as a business.
- **The service is real:** capacity comes from beds and employed
  healers (healer jobs on the existing job rails); treatment is the
  §2 accelerator delivered as a paid service.
- **Fees are actual transfers** — no parallel currency. The design
  names the payer honestly: the injured citizen's purse, their
  town/faction as employer, or a split — and prices the fee per
  injury treated, severity-scaled. Who pays is also a per-gov
  question (§9's table decides the default; the industry's fee rail
  is the same either way).
- **Private care competes and complements:** a town with no public
  hospital can still have a private clinic its citizens get taken
  to — at private prices. Public station, faith door (§3), and
  private clinic are three doors into the same recovery law (§5);
  the routing (nearest? cheapest? gov-directed?) is named in the
  design.
- **§65 agreement:** hospitals are an income rail for their
  operators and a cost rail for whoever pays. §65's sustainability
  ledgers and §66's fee model must use the same numbers — a company
  town's clinic profits and a faction's treatment bill are the same
  coins seen from two sides.

## 9. Healthcare runs per-government (Tyler, main chat, 2026-11-29 15:35 EST)

Tyler's words: "based on gov type." Healthcare ships as a
**per-government table**, same pattern as the rent (§53), market
guardrail (§56), requisition (§58), and union (§57) tables — for
each government: **who may operate** (state only / private free /
faith only / mixed), **who pays** (treasury / the patient / free at
point of care, tax-funded), and the **price posture**, each
consistent with that government's established character across the
other tables. A Collective's ward and an Oligarchy's clinic must
not feel like the same institution with different paint. Character
sketches from the existing tables (the builder ships the full
table, tuned to the same precedents): Collective — state wards,
free at point of care, tax-funded; Oligarchy — private clinics,
patient pays, market prices; Fascist — state hospitals, treasury
pays, private practice banned or licensed-thin; Theocracy — the
faith door is the system, temples heal, offerings/faction tithe
fund it; Republic — mixed public/private, split payer; Technocracy
— state-run, efficiency-priced, data-triaged; Monarchy — crown
chartered hospitals, mixed payer; Feudal — manor and church
provision, dues-funded; Junta — military triage, soldiers first,
treasury pays for its own; Warband — camp surgeon if anyone, pay
in coin or kind, no system to speak of; Anarchist — voluntary and
mutual, nobody's monopoly, patient or community pays.

## 10. Taverns are an industry too (Tyler, main chat, 2026-11-29 15:36 EST)

Tyler's words: "add taverns to industry as well." Same treatment as
hospitals (§8), folded into the §66 build wave:

- **§56 industry type:** companies and individuals set up taverns as
  industry positions/businesses. Revenue is real transfers —
  citizens spending their own purses, tourists spending on the §63
  rails. Costs are real: drink and food stock drawn from actual
  supply (farms, bakers — nothing conjured), staff on real jobs
  (barkeep/server roles, named in the design).
- **Tourism tie:** a tavern is a §63 draw and lodging — a town with
  one captures tourist money that otherwise walks past. A free
  village's tavern earns its purse the same way, and the §64 village
  census credits a standing tavern to the Director like the smithy
  (no duplicate queued).
- **§65 tie:** citizen tavern spending is honest recirculation —
  wages out, some back through tills and taxes. Counted in the §65
  ledgers as what it is; no conjured demand.
- **Government posture is a NAMED decision:** a per-government row
  (temperance, licensing, state taverns — the healthcare table's
  pattern) or uniform operation. Decided and named in SPEC §66,
  consistent either way — not an oversight.
- **Citizen life:** the tavern is where §63 trip-report barks and
  town talk naturally live — flavor on the existing bark rails, not
  a new system.
- **The tavern bonus (clarified by Tyler, main chat, 2026-11-29
  15:38 EST: "taverns get a bonus just like hospitals speed up
  healing"):** a tavern is an **accelerator building**, parallel to
  the hospital — the hospital speeds the body's recovery, the
  tavern speeds the town's social economy. Three channels, on
  existing rails, rates named in the design: (1) **Spending** —
  citizens in a tavern town spend their purses locally at the
  tavern; the §16 recirculation runs stronger/faster through it
  (operator revenue, tax flow) instead of leaking nowhere in
  particular. (2) **Tourism** — §63 tourists in a tavern town spend
  more and stay longer; the tavern is where visitor money changes
  hands. (3) **Arrivals** — migrants and recruits prefer a town
  with a tavern; recruitment fills faster where one stands. Every
  flow stays a real transfer (the channels move where and how fast
  existing money circulates, never how much exists). The handoff
  reports the tavern bonus **alongside the hospital's
  healing-speed numbers in one table** — the parallel visible at a
  glance.

## Deliverables in the handoff

- Injury sources + the rates table shape (by role danger and
  exposure).
- The healing station spec (project, designation, capacity, healer,
  transport, treatment time) and the temple path's terms.
- The injury-count-to-death rule **with its number, in plain words**.
- The no-hospital fallback as built.
- The wage/food-while-injured rule, named.
- §65 reconciliation statement.
- The **industry spec**: operators, capacity, fee model, the named
  payer (and the per-gov split), private/public/faith routing.
- The **full per-government healthcare table** (operate / pays /
  price posture for all 11 governments), consistent with the
  §53/§56/§57/§58 tables' characters.
- The **tavern industry spec** (operators, stock inputs, staff
  roles, revenue rails), its census credit and §65 recirculation
  treatment, and the **named government-posture decision** for
  taverns.
