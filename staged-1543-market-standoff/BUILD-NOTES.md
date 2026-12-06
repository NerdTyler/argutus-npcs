# ArgutusNPCs 1.5.43 — BUILD NOTES (§51.8 backup-market stand-down)

Staged only. No push, no deploy, no live-server contact.

## Descent

1.5.43 descends from the LIVE line: branch `gord/industry-sites` @
9388c74 = live 1.5.40. It does NOT descend from the husk-workers
line (1.5.41/1.5.42, `gord/husk-workers`, separate worktree) —
that line is a sibling, and this build contains no husk code.
SPEC §51.8 carries the same note at the section head.

## Why

Argutus Market (the standalone) is live in mirror mode on both
servers. The switchover — Argutus Market trading ON, NPCs'
built-in market standing down — needed a clean off-switch §51
never had (its config carried caps only). Two live modded-item
markets with separate books is the one configuration never
wanted.

## The change

- New config `backup-market.enabled`, default **true** (shipped
  in both trees' config.yml under a §51.8 comment block). A
  fresh install behaves exactly as §51/§51.7 always have.
- The verdict is one pure function:
  `BackupMarketMath.accessOpen(featureEnabled, marketLive,
  moddedItem)` = enabled AND the §51.7 per-class verdict.
- When false, the player-facing trade surface stands down at
  the choke points, in `BackupMarketCommands`:
  - `gateError()` returns the closed text first — the hub
    panel never opens and the text door refuses before
    dispatch (and before any outage bookkeeping begins).
  - `itemGateError()` refuses quotes through the 3-arg verdict.
  - `buy()` / `sell()` refuse as their FIRST statement — the
    execution choke point. Every GUI path (`guiBuy` / `guiSell`
    / `guiSellHand`, hub buttons, chat-prompt quantities)
    executes through these two methods, so no door trades
    around the gate.
  - Tab completion stops offering tradeable keys.
  - The one refusal text everywhere:
    `BackupMarketCommands.CLOSED_MESSAGE` — "The backup market
    is closed — the market has moved to Argutus Market."
  - A refused path mutates nothing: no ledger credit/debit, no
    shadow movement, no sold-today, no trade-log entry, no
    Vault movement.
- NOT gated (by construction — the store is flag-blind; the
  switch lives only in the math verdict + the command layer):
  - `/backupmarket balance` still answers with the recorded
    §51 ledger balance, worded as recorded credit on the books.
  - `NpcManager.settleBackupMarket` still settles recorded
    balances into Vault exactly once when DivinityEconomy is
    available — paying out old trades is not a new trade.
  - The §50 price book and its daily snapshots keep
    maintaining (`priceBackupDaily`, `refreshReferenceBasis`).

## Consumer audit (every §50/§51/§51.7 consumer accounted for)

Verified by grep + read of the live tree, not assumed:

- `BackupMarketCommands` — the only caller of
  `BackupMarketMath.accessOpen` in main code, and the only
  player trade executor. Gated (above).
- `gui/BackupMarketHub` + `gui/NpcHub` (opens the hub) — the
  GUI door. It consults the same `gateError` and executes
  through the same `buy`/`sell`; no hub-side flag read exists
  on purpose (one seat for the verdict). Under the flag the
  panel never opens; clicks in an already-open panel refuse
  identically.
- `hook/MarketPriceHook` — the §50/§51 live-pricing seam. It
  reads DivinityEconomy's own data files read-only, contains
  ZERO references to the backup store, the ledger, or
  BackupMarketCommands, and executes no trades. It never
  routes through the gated paths; it works exactly as today
  with the flag off.
- `hook/DivinityTradeHook` — §56's live-trade seam against
  Divinity itself. Zero references to the gated surface.
  Untouched.
- `NpcManager` — references the store directly, NEVER through
  BackupMarketCommands (zero references to it or gateError).
  Its uses are all NPC-side/internal and ALL keep running
  under the flag — no gate split was needed, because no
  NPC-side flow shares the player choke point:
  - store lifecycle (construct / load / save / accessor);
  - `priceBackupDaily()` — the §50 daily snapshot +
    reference-basis refresh (book maintenance);
  - `marketReference()` / `pricedByBackup()` — read-only §50
    price resolution (live → shadow → reference);
  - §50 Director trade — deadline imports (`shadowImport`)
    and surplus exports (`shadowExport`) priced off the §50
    layer, treasury money, no player involved;
  - §56 industry market sales — when DivinityTrade reports
    DOWN, town goods sell at the shadow quote
    (`mimicPrice` + `shadowExport`): this IS the suspected
    outage disposal flow, it calls the store directly, and
    it continues under the flag;
  - `ensureMarketDay()` — §56.3 day anchor, read-only shadow
    reads;
  - `settleBackupMarket()` — settlement (above).
- No NPC-side flow was found that cannot continue without the
  player surface. Nothing was silently stopped.

## Parity table — where each behaviour lives after the flip

| Behaviour / consumer | Before the flip | After the flip (flag off) |
|---|---|---|
| `/backupmarket buy` / `sell` / `sell hand` (text) | NPCs §51/§51.7 | **Argutus Market** — same command words, its own book |
| `/backupmarket info` quotes | NPCs | **Argutus Market** (its info/value surfaces); NPCs side refuses with the closed text |
| `/backupmarket balance` (recorded ledger credit) | NPCs | **NPCs** — stays readable; settles as ever |
| Hub GUI market panel (BackupMarketHub via NpcHub) | NPCs GUI | **CLOSED — the known parity delta.** The standalone is text-only by design: GUI door closes; the same trades live behind the same /backupmarket words in Argutus Market |
| §51 outage ledger trades (vanilla items, Divinity down) | NPCs ledger | **Argutus Market** outage ledger |
| §51.7 modded-item trades (real money while Divinity up) | NPCs | **Argutus Market** |
| §51 settlement of already-recorded balances | NPCs | **NPCs-internal** — still runs, pays exactly once |
| §50 price book + daily snapshots | NPCs | **NPCs-internal** — keeps maintaining |
| §50 fallback pricing for internal consumers | NPCs | **NPCs-internal** — unchanged |
| MarketPriceHook live-pricing seam | NPCs | **NPCs-internal** — unchanged, never gated |
| §50 Director imports / surplus exports | NPCs | **NPCs-internal** — unchanged |
| §56 industry outage disposal at shadow prices | NPCs | **NPCs-internal** — unchanged |
| §56.3 market-day anchor (shadow reads) | NPCs | **NPCs-internal** — unchanged |

## §51 ledger balances — audit location (for the pre-flip audit)

- File: `price-backup.yml` in the ArgutusNpcs plugin data
  folder, PER SERVER (each server's store is its own):
  `<server data>/plugins/ArgutusNpcs/price-backup.yml`.
- Key shape: top-level `ledger:` map of player UUID string →
  double balance (the recorded, unsettled §51 credit). Related
  keys in the same file: `outage-period` (long), `outage-active`
  (bool), `settled:` (list of `"<period>:<uuid>"` strings),
  `sold-today:` (uuid → double), `trade-log:` (bounded, newest
  500). A player's outstanding balance = `ledger[<uuid>]` when
  > 0 and `"<outage-period>:<uuid>"` is not in `settled:` —
  exactly `PriceBackupStore.unsettledBalances()`.
- Balances are NOT zeroed by the flip: with the flag off they
  remain in the file, remain readable in game, and the
  settlement sweep still pays them out when DivinityEconomy
  is available.

## Tests

1165/1165 green in BOTH trees (house recipe: Maven 3.9.11
offline; JDK 25 vanilla, JDK 21 hybrid) — the 1163 of 1.5.40
unchanged, plus 2 new in BackupMarketMathTest:
`standDownClosesEveryClassInEveryMode` (flag off → the full
live × modded matrix refuses) and
`standDownEnabledIsExactlyTheOldVerdict` (flag on → bit-for-bit
the §51/§51.7 verdicts). The store/ledger/snapshot suites are
untouched and green, which is the structural point: the flag
cannot reach them.

## Deploy note for the flip

Both live config.yml files predate the key. A missing key reads
as ENABLED (the `getBoolean` default), so the jar alone changes
nothing on the live servers — the flip is jar + writing
`backup-market.enabled: false` into each server's live
ArgutusNpcs config in the same train, gated on empty servers
as usual.
