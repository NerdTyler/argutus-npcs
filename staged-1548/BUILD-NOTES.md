# ArgutusNPCs 1.5.48 (§51.11) — the backup market's own mint fix: curve-integrated settlement

Branch `gord/npcs-mint-fix` from `a987601` (NPCs 1.5.47, `gord/industry-sites`). Not pushed, not
deployed, no live-server contact. House recipe: Maven 3.9.11 offline, JDK 25 (vanilla tree) /
JDK 21 (hybrid tree), Maven run inside each tree.
**Tests: 1236/1236 in BOTH trees** (1220 baseline + 5 new `PriceMathTest` integral tests + 11 new
`BackupMintFixConservationTest` acceptance tests; NO pre-existing assertions changed — see
"Suite changes" below). Final counts independently rerun by the coordinator (Gord) after the
boundary correction described below. The four touched logic/store/command files (plus the two test files) are
byte-identical across the two trees (verified by `diff` after the mirror); `diff -rq` over the
full src trees shows only plugin.yml's version line differing, as always.

## The bug (§51, CRITICAL — fixed by this build)

The NPCs plugin's OWN backup market settled every player trade's whole quantity at the PRE-TRADE
mimic quote (`BackupMarketCommands.buy/sell`: `cost = qty × playerBuyUnit(quote, buyScale)`,
`credit = qty × playerSellUnit(quote, sellScale)`) and moved the shadow only after payment
(`store.shadowImport/shadowExport`). Hook scales default 1.0/1.0, so nothing absorbed the
slippage: sell a large stack (paid full price, then the price drops) → buy it back at the dropped
quote (then the price rises) → the round trip ends with the same items plus minted money,
repeatable forever. This is the same hole Argutus Market's §M23 (0.4.3) closed in its own book;
that build explicitly did NOT cover this codebase. Tyler's order: "fix the npcs too."

### Pre-fix demonstration (reproduced BEFORE fixing, temporary probe since deleted)

A throwaway JUnit probe driving ONLY the pre-1.5.48 production path (store.mimicPrice +
BackupMarketMath.playerSellUnit/playerBuyUnit/sellQtyUnderCap/buyQtyBounded +
store.shadowImport/shadowExport, exactly as the command settled) printed:

```
PROBE uncapped640: sell credit=6400.00 buyback cost=2352.69 net=+4047.31
PROBE capped400:   sold qty=40 credit=400.00 buyback cost=338.06 net=+61.94
PROBE modded:      sold qty=400 credit=400.00 shadow=500 buyback cost=178.89 net=+221.11
```

All three match the audit exactly:
- Snapshot book (price 10, qty 100, e=0.5), uncapped round trip of 640: **+4,047.31** created from nothing.
- Same book under the §51 daily sell cap (400): sell slices to 40 units → +400 credit, buyback 338.06 → **+61.94/day** per player in ledger credit (which `settleBackupMarket` later deposits into REAL Vault balances).
- Modded/reference book (basis 1.0, seed qty 100, e=0.5), Divinity LIVE so the §51.7 leg settles in REAL Vault money, no outage needed: sell slices to 400 units → +400 real, shadow 500, buyback 178.89 → **+221.11/day** per player.

## The fix — settlement integrates the curve (§51.11)

A trade of n units now settles for the integral of the item's own anchored curve over the shadow
travel the trade causes: ∫ anchorPrice × (anchorQty/q)^elasticity dq from the current shadow to
the post-trade shadow. Each successive unit settles at the price the units before it pushed the
curve to; after the trade the shadow lands exactly where it always landed — the curve, its
anchors, its elasticity, the shadow's movement, and the §51 cap's value/scope/slicing are
UNCHANGED (no locked design number was retuned; only settlement math changed). Buys and sells
are symmetric. Settlement math ported faithfully from Argutus Market's §M23 `PriceMath`.

Seams:
- `logic/PriceMath.integratedTotal(anchorPrice, anchorQty, shadowFrom, shadowTo, elasticity)` —
  the pure integral (log form at e=1; flat at e=0 / degenerate anchors, mirroring `mimicPrice`;
  lower bound clamped to SHADOW_FLOOR for e≥1; for e<1 the integral down to a zero shadow is
  finite and exact).
- `store/PriceBackupStore.Curve` record + `curve(key)` — the identical anchors `mimicPrice`
  evaluates (snapshot entry + current shadow for vanilla keys; reference basis +
  REFERENCE_SEED_QTY + REFERENCE_ELASTICITY + reference shadow for modded keys), null exactly
  when `mimicPrice(key)` is null.
- `store/PriceBackupStore.buyTotal(key, qty, buyScale)` / `sellTotal(key, qty, sellScale)` —
  total = integratedTotal(...) × scale over the trade's shadow travel. For sells the travel is
  shadow → `shadowAfterExport` (never floored). For buys the settlement travel is UN-floored
  (shadow − qty, possibly ≤ 0): a book-draining buy prices its full quantity, the integral
  running below the shadow floor exactly as Market §M23 (the shadow STATE still floors when
  `shadowImport` moves it after payment). These helpers ARE the production settlement path and
  what the conservation tests exercise — no test-only re-implementation.
  *Boundary correction (coordinator's verification pass):* the first cut priced the buy's
  travel through the floored `shadowAfterImport`, which leaked at the floor boundary — at the
  reference seed the buy priced 99 of its 100 units of travel (1,800, not 2,000) while a
  complete sell-back from the floored shadow priced all 100 (1,809.98), minting +9.98 per full
  drain. The cap slices any single day's sell-back, but across days the sell-back completes and
  the +9.98 materializes. The un-floored travel closes it; see the drain acceptance below.
- `BackupMarketCommands.buy`: quantity bounding unchanged (`buyQtyBounded` vs shadow stock,
  maxQty config). Flat cost replaced with `store.buyTotal(...)`; affordability (Vault withdraw /
  ledgerDebit) and the trade log use the integrated cost; the log's unitPrice is now the settled
  average (cost / qty). Messages keep their shape.
- `BackupMarketCommands.sell`: cap slicing BYTE-IDENTICAL — qty still sliced by
  `BackupMarketMath.sellQtyUnderCap(qty, flatUnit, headroom)` using the flat `playerSellUnit`
  quote exactly as before. Then credit = `store.sellTotal(...)` (lands ≤ the flat estimate, so
  the cap still binds as a maximum); `addSoldToday` is fed the SETTLED credit; log unitPrice =
  settled average. Messages keep their shape.
- `info()` display quotes stay the flat marginal quotes (display, not settlement) — unchanged.
  `BackupMarketMath.playerBuyUnit/playerSellUnit` stay (still used by display + cap slicing).

## Settlement paths covered (grep evidence)

`BackupMarketCommands` is the ONLY §51 settlement surface: the text doors and the GUI hub
(`guiBuy`/`guiSell`/`guiSellHand`) all execute through its `buy`/`sell`. Grep over both trees'
main sources after the fix: no `qty * unit` settlement remains in `BackupMarketCommands`
(buy settles at line 207 via `store.buyTotal`, sell at line 283 via `store.sellTotal`); the
only remaining `qty * unit` in the codebase is `logic/TradeMath.java:148` — the Director §50
import quote, an adjudicated out-of-scope path (see below), not a §51 player settlement.
The §51.7 Vault leg (modded items while Divinity is live) rides these same two command methods —
it is covered by construction; there is no second settlement code path for it to hide in.

Not settlement paths (read, confirmed, untouched): `settleBackupMarket` (pays recorded ledger
balances once — not a trade), the §50 price book/snapshots (data maintenance), Director trades
(§50 layer, below).

## Out of scope (adjudicated by the coordinator before this build — not relitigated, not changed)

- Director §50 deadline imports: treasury BURN at a floor-ruled unit — money destroyed, no counterparty, cannot mint.
- §50 surplus export and §56 industry DOWN-leg: one-directional conversions of real produced/chest goods into faction treasuries at Tyler-ruled administered formulas with their own caps/guardrails; no buyback door, no round trip.
- `settleBackupMarket`: pays recorded balances once; not a trade — untouched.

## Conservation acceptance (BackupMintFixConservationTest, both trees)

Declared tolerance: 1e-6 absolute on totals in the thousands — double rounding only.

- The audited worked example is dead: sell 640 at the snapshot book settles for **3,440.588…**
  (the integral), the buyback costs exactly the same, net **0**.
- Sell→buy and buy→sell round trips net exactly 0 at scales 1.0 across quantities (incl.
  40/400/640) on BOTH the snapshot book and the reference/modded book, driven through the
  production helpers + the store's shadowImport/shadowExport; every shadow returns to its start.
- All three pre-fix mint scenarios re-run post-fix net **exactly 0** (≤ 0 as required), with cap
  slicing applied via `BackupMarketMath.sellQtyUnderCap` exactly as the command does; the
  slicing itself is unchanged (the capped snapshot sale still slices to 40 units, the modded
  sale to 400, shadow to 500).
- A sliced sale settles UNDER the cap (366.43… < 400 on the snapshot book) and the sold-today
  counter is fed the settled credit, not the flat estimate.
- Under sellScale 0.9 (buy scale 1.0) the round-trip loss equals the spread on the sell leg
  (loss = settled sell credit / 9) — the spread is the only sink in a non-draining cycle.
- Full-stock buy (100 of a 100-shadow book; the shadow STATE floors at 1, the settlement
  prices the [0,100] integral = 2,000) then the command-faithful sell-back nets ≤ 0: at the
  floored shadow the flat quote is 100/unit, so the §51 cap slices the sell-back to 4 units
  and its settled credit (≈247.21) never approaches the cost.
- Full DRAIN round trip (`fullDrainRoundTripLosesTheSubFloorTravel`): the same buy (2,000)
  followed by a COMPLETE sell-back through `sellTotal` — the cap is a pacing limit on the
  door, not part of settlement math, and across days a full sell-back completes — settles the
  [1,101] integral ≈ 1,809.98, so the round trip LOSES ≈190.02: the sub-floor travel the buy
  priced is never paid back. This is Market §M23's drain result on the same curve, and it is
  the assertion that closes the +9.98 boundary leak above.
- The integral itself is triple-checked in `PriceMathTest`: analytic form, a Simpson's-rule
  numeric probe (e=0.5 and the e=1 log form), and the audit interval [100,740] reproducing
  3,440.588204; plus e=0 flat, degenerate anchors, additivity, and the finite-to-zero case.

## Suite changes beyond the new tests

None. No pre-existing assertion encoded the old flat §51 settlement (the command layer has no
unit-test surface; `BackupMarketMathTest`'s playerBuyUnit/playerSellUnit and sellQtyUnderCap
assertions remain valid — those helpers are not settlement anymore but remain for display and
cap slicing, purposes intact). New tests: +5 in `PriceMathTest` (integral unit checks), +11 in
the new `BackupMintFixConservationTest` — 16 per tree.

## Version

1.5.47 → 1.5.48 (pom + plugin.yml, both trees; hybrid carries its `-hybrid1` suffix — verified
inside the staged jars). SPEC §51.11 added. Deploy only on Tyler's rollout word, under deploy
law (fresh player count in the same command chain as any restart, on BOTH servers).
