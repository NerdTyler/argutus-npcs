# §65 — Sustainability: the city loop must close (NPCs 1.5.23)

**Tyler's order, main chat, 2026-11-29 15:19 EST:** "just make it
sustainable actually." — overruling the projection's structural verdict
(at shipped rates a CITY runs ≈450/day net drain; a runway, not a
loop). He wants the loop.

**Status:** commissioned 2026-11-29. Build on the 1.5.22 tree
(baseline 830/830 per variant). Stage to `staged-sustainability/`.
Deploy in the NEXT batch, not piecemeal.

## The target

At CITY scale (20 citizens), a **competently run** town — industries
staffed, surplus selling, taxes and rent flowing — **breaks even or
better on OPERATING account over a rolling 7-day window.** Operating
account = wages + upkeep + bought food vs industry sales + taxes +
rent + citizen-spend recovery + tourism. One-time expansion spend
(claim purchases, build contracts/imports) is investment, reported
separately — it does not count against sustainability, and operating
surplus does not have to cover it.

Sustainability is **earned, not granted**: an idle or badly run town
(industries unstaffed, rents unset, no production mix) must still
drain and stall at the reserve floor. No bailout, no conjuring —
income stays real goods, real sales, real taxes throughout.

## The absurdity being fixed

A citizen costs 25/day and produces 8 units/day of sellable goods
worth ~0.55 each ≈ **4.4/day**. The current city-scale ledger
(20 citizens, from the 2026-11-29 projection, live prices):

- OUT ≈ 660/day — wages 500, upkeep ~140 (40 chunks), bought food ~20
- IN ≈ 150–200/day — industry ~66, taxes ~90 (18%), rent ~40
- **Net ≈ −450/day**

## Lever order (Tyler's world's character: production first)

Evaluate and tune in this order. Touch a later lever only for what
the earlier ones honestly cannot close.

1. **Industry output value.** Output per worker (8/day), the
   production mix (raw vs processed — value-added chains like the
   baker's 3 wheat → bread should out-earn raw gathering per worker),
   and staffing efficiency (at 20 citizens, producer share should be
   high; non-producer overhead — builder, shopkeeper, civic roles —
   is real but bounded).
2. **Sell-through.** §56 guardrails cap daily sales per asset (per-gov
   % of market quantity). Audit whether the caps actually bind at city
   scale for the goods a city produces; production that cannot sell
   is not income. If a cap binds, the fix is in the sell path, named
   explicitly — the guardrails' anti-crash purpose survives.
3. **Existing recovery rails.** Citizen purse spending (§16 loop —
   measure the actual fraction of wages that returns to town coffers
   via shops/pool and tune only what's measurably leaking), rent
   (§53 — at gov cap, actually collected), taxes as shipped.
4. **Tourism (§63, now live).** A capital/city draw town's visitor
   spend into the §52 pool is real income; count it honestly at
   observed rates, don't inflate it.
5. **The 25/day wage is the LAST lever.** It is woven through
   personal-citizen pay and the worker rails. If the gap provably
   cannot close without moving it, STOP and name it in the handoff
   (old value, proposed value, why) — do not move it inside this
   build without Tyler's separate ruling.

## Per-government character survives

Governments must not sustain identically. Each reaches break-even by
its own road and at its own ease, consistent with the per-gov tables
everywhere else in the system — e.g. Oligarchy via trade margins,
Collective via a lower burn (equalized wages, communal feeding),
Fascist via production discipline, Technocracy via staffing
efficiency, Theocracy via pilgrimage/tourism, Republic via rents and
visitors, Junta via requisition cutting its food/material bill,
Monarchy/Feudal via tenant dues, Warband via minimal overhead,
Anarchist by barely having a treasury to drain. The builder maps
these onto the existing per-gov machinery; the table ships in SPEC
§65 with the numbers.

## Emphasis — indefinite persistence (Tyler, main chat, 2026-11-29 15:20 EST)

Tyler's words: "make the cities sustainable so they can exist over
time." The bar is **indefinite persistence**, not a good week. The
ledger must balance across the bad stretches too: price swings under
the §56 market, citizen deaths and turnover, a failed harvest
stretch, a war's disruption.

- **No knife-edge tuning.** The well-run reference city carries a
  modest positive operating margin (name it — roughly +5–15%) so
  shocks eat the margin before they eat the town.
- **Resilience, honestly built:** (1) reserves behavior — when the
  treasury's runway (days of operating burn in hand) shortens past a
  named threshold, the Director prioritizes the income base before
  expansion (staffing and sales first; expansion claims and
  non-critical builds paused) until the buffer rebuilds — a priority
  rule, not new money; (2) runway-aware plan ordering under short
  runway; (3) turnover absorption — housing slack + the recruitment
  chain make a death a vacancy to refill, not a cascade; (4) price
  swings are absorbed by the buffer and, if cheaply supported, a
  diversified production mix — name which the design actually uses.
- The well-run deliverable is now **two ledgers**: the good-day
  operating ledger, and a **bad-month stress ledger** — 30 days with
  named shocks (output price drop for a stretch, 2–3 citizens lost
  mid-month, a failed food stretch forcing §50 imports, a disrupted
  week) ending with the city intact: closing treasury above the
  reserve floor, population and tier recovering or held.

## Deliverables in the handoff

- The **lever table**: each lever, what changed (config/code), old →
  new values.
- The **new city-scale daily ledger** (20 citizens, well-run, the
  reference government): OUT vs IN line by line, operating basis.
- The **badly-run ledger** for contrast: same town, industries
  unstaffed, rents unset — must still show a hard drain.
- **Locked numbers**: any locked/design number the build moves,
  named explicitly (old, new, why). Silence = none moved.
- Per-gov sustainability table (road + relative ease).
- Tests proving: well-run city ≥ break-even over the window on the
  reference ledger's math; badly-run town still drains; no income
  from nothing (every credit traces to goods/tax/rent/spend/tourism).
