# §63 Secular Tourism — builder brief (Tyler orders 2026-11-29 14:20–14:23 EST)

Tyler's words: tourism "for rp and also npcs to spend money"; returning tourists
should "sometimes mention where they visited and how it went"; final order
14:23 EST: "build it". Version: NPCs **1.5.21**, built on the 1.5.20 (§61+§62)
trees AFTER §62 stages. Deploy after 1.5.20 is live.

## What exists (build on it, do not rebuild)
- The **§16 visitor-spending loop** (NPCs): visitors in a town spend from their
  purse into that town's economy (lodging/food). Pilgrims (Faith §F13.5) and
  cure-seekers (Races) already feed it. §63 adds a new TRIP SOURCE, not a new
  money rail.
- Honest travel rails (transit/travel times, §F13.4-style): trips take real
  time; the citizen is away from home duties while traveling.
- Road tolls already skim travelers — tourists pay them like everyone else
  (transfers, never spawned).
- Gazette/annals exist for RP lines; citizens have contextual bark/dialogue
  lines (e.g. unpaid-wage complaints) — trip reports ride that system.
- Faith §F13.9 already names other-faith temple visitors "tourists" whose
  purses feed the §16 loop. §63 is the secular twin: no faith required.

## Build
1. **Trip generator** (daily cycle + Director decisions passes, config-gated
   `tourism.enabled` default true): a citizen becomes a tourist when ALL hold:
   purse ≥ `tourism.min-purse` (default 40); not on strike, not a prisoner,
   not a child; home town has no active crisis (siege/war at home); seeded
   chance `tourism.daily-chance` (default 0.05) — tourism is occasional.
   One active trip per citizen; cooldown after return
   (`tourism.cooldown-days`, default 14).
2. **Destinations** — towns with a DRAW, weighted: faction capitals; towns
   with a completed Great Project (§30); holy-site towns (any faith — the
   tourist rules of §F13.9: they spend, no rite); tournament host towns;
   towns with MARKET_HALL / MARKET_STALL; CITY-tier towns. Never the home
   town; never a town whose faction is at war with the tourist's faction;
   never a town under siege/blockade. If no destination qualifies, no trip.
3. **The trip**: honest travel time by distance on the existing rails; stay
   `tourism.stay-days` (default 1–2, seeded); while staying, the citizen
   spends through the §16 visitor loop (lodging + food + a shopping draw
   scaled by purse, capped per day `tourism.daily-spend-cap` default 15) —
   every coin a transfer into the destination town's economy (shopkeepers /
   town pool per §16's existing split). Then return travel; on return the
   citizen resumes duties. Wages: the home employer treats travel days per
   the existing away rules — do not invent a new wage rule; document what
   the existing code does.
4. **RP layer** (Tyler 14:22, explicit): on return, with seeded probability
   `tourism.bark-chance` (default 0.4), the tourist gains a temporary bark
   line mentioning the destination by name and a verdict keyed to the
   ACTUAL trip: spend total (bargain / pricey), stay length, the draw type
   (cathedral / market / capital / tournament), and road trouble if tolls
   or distance were high. Lines rotate out after a few days. Also: one
   gazette line per trip at faction scope ("<citizen> of <town> returned
   from <destination>…") at low frequency — no spam: cap gazette tourism
   lines per cycle.
5. **Visibility**: destinations accumulate a visitor count (mirror the Faith
   temple traffic count pattern) readable in the town needs/hub view —
   a town should be able to SEE that it draws tourists.
6. **Money integrity**: transfers only; a tourist can never spend below 0
   or into debt; if the purse runs out mid-stay the stay ends early and
   they travel home. No minting anywhere on the path (audit the §16 loop
   calls you make).

## Logic + tests
Pure `TourismMath` (eligibility, destination weighting/selection, spend
plan, bark verdict selection) with unit tests pinning: poor citizen never
travels; war destination excluded; home town excluded; spend never exceeds
purse or daily cap; verdict reflects spend band; cooldown respected.
Baseline at build start = the 1.5.20 test count; all must stay green.

## SPEC
Append §63 to SPEC.md quoting Tyler's orders with times (14:20 "for rp and
also npcs to spend money", 14:22 trip-report barks, 14:23 "build it"),
the §16/§F13.9 foundations, config keys, and any documented gap (e.g. if
§16's split can't pay individual shopkeepers, say where the money lands).
