# ArgutusNPCs 1.5.44 (§51.9) — MarketPriceHook maintained-file fallback

**Commit:** on `gord/industry-sites` in ~/workspace/argutus-npcs-industry (as Gord <gord@berberian.us>), descending from live 1.5.43 @ f968942. SPEC §51.9 carries the descent note: the husk-workers line (1.5.41/1.5.42) is a sibling branch — this build contains no husk code. No push, no deploy, no live-server contact.

## Why this exists (the migration role)

The ArgutusMarket 0.3.0 standalone migration removes DivinityEconomy from Tyler's servers outright. Gord's pre-migration code read found the one thread that would snap for NPCs: `MarketPriceHook.marketLive()` required the DivinityEconomy **plugin** present+enabled, while the table itself is located **by path** (the sibling DivinityEconomy folder's materials.yml). With the jar gone, the hook would serve nothing and every NPC-internal price would freeze onto the last §50 snapshot book — players would feel nothing, NPCs would quietly stop repricing.

ArgutusMarket standalone maintains a Divinity-format export (materials.yml + enchants.yml, real prices) refreshed on its snapshot cadence — and on Tyler's servers the export path is configured to BE the DivinityEconomy folder. So after the migration, the file this hook already reads stays live-maintained by Argutus. 1.5.44 teaches the hook to trust it. Together (0.3.0's export + this fallback) the Divinity removal is zero-effect for NPCs by construction, not by hope.

## The change (one file, both trees, kept byte-identical)

`hook/MarketPriceHook.java` gains a three-state source machine, resolved on every read:

| Source | Condition | Behaviour |
|---|---|---|
| `divinity` | plugin present AND enabled | today's code path, bit for bit |
| `maintained-file` | plugin **ABSENT** and materials.yml mtime within the freshness window | the file's table is served exactly as the Divinity-live table |
| `none` | everything else | hook serves nothing; §50 frozen book + reference basis (pre-1.5.44 behaviour) |

- `marketLive()` is now `source != none`. No call site changed anywhere: `priceFor`/`entries()` serve the maintained table, the §50 daily snapshot pass keeps recording from it (NPC prices keep moving), the §51 access verdict sees a live market (the backup market stays stood down), and `settleBackupMarket` can settle recorded balances against the live economy.
- **ABSENT ≠ DISABLED.** A present-but-disabled plugin never qualifies — its frozen file must not come back to life; that is the standing §50 doctrine, preserved exactly. Only outright removal opens the fallback.
- **Freshness:** config `market-price.maintained-file-fresh-minutes`, default **10**, shipped in both trees' config.yml with an explanatory comment (verified inside the packaged jars). The window is read live from config on each evaluation. A future mtime (clock skew) reads as fresh; the boundary is inclusive.
- **Logging:** transitions log once per change at INFO — `ArgutusNpcs market table source: divinity / maintained-file / none` — never per read.
- Testability seam: the hook's live inputs (presence, freshness window, clock) are constructor-injected behind a package-private constructor; the production constructor wires the same Bukkit lookups as before (`divinityPlugin()` is unchanged apart from becoming static so the presence supplier can use it). `DivinityTradeHook` and every other hook are untouched.

## Tests

**1174/1174 green in BOTH trees** (house recipe; JDK 25 vanilla / JDK 21 hybrid) — 1.5.43's 1165 unchanged plus 9 new in `MarketPriceHookMaintainedFileTest` (fixture materials.yml, controlled mtimes, injected clock/presence):

- absent + fresh file serves entries (incl. ALLOWED=false staying excluded), `attemptConnect`/`isConnected` true;
- absent + stale file serves nothing; absent + missing file serves nothing;
- freshness boundary inclusive at exactly the window, stale 1 ms past;
- present-but-DISABLED + fresh file serves nothing (doctrine preserved);
- ENABLED ignores file age entirely; ENABLED with no file is live-but-unpriced with today's connect verdict;
- transition logging: a full fresh → stale → refreshed → divinity → disabled walk logs exactly one line per change (5 lines), never per read;
- the shipped config.yml carries `market-price.maintained-file-fresh-minutes: 10` (loaded from the test classpath).

Jar-internal `plugin.yml` (1.5.44 / 1.5.44-hybrid1) and the shipped config key verified post-build in both packaged jars.

## Staged

- `ArgutusNpcs-1.5.44.jar` — `94db1921…`
- `ArgutusNpcs-1.5.44-hybrid1.jar` — `09d8ea41…`
- `SHA256SUMS.txt`, this file. (The repo's house .gitignore excludes `*.jar`; the commit carries sources + SPEC + notes + SHA256SUMS, jars live here in the staged dir as with every prior staged build.)

## Deploy note (for Gord, when the migration train runs)

No live config edit is required: both live config.yml files predate the key, and a missing key reads the documented default (10 minutes) — the jar alone carries the behaviour. Deploy 1.5.44 alongside (or before) the ArgutusMarket 0.3.0 standalone migration; order between them is not load-bearing, since a stale/absent maintained file simply reads as `none` until Argutus's export starts refreshing it. The boot log's one-time "market table source:" line is the field proof of which world each server is in.
