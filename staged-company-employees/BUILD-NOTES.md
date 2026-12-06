# ArgutusNPCs 1.5.38 — company employees, zombie cure, productivity, company Director

Branch `gord/npc-company-employees` · built 2026-12-06 · NOT deployed, NOT pushed.
Jars: `ArgutusNpcs-1.5.38-vanilla.jar` (Paper 26.3 tree), `ArgutusNpcs-1.5.38-hybrid1.jar` (hybrid 1.21.1 tree). Hashes in `SHA256SUMS.txt`.

## Commits (in order)
1. `0730bc8` — §76 player companies employ NPCs (item 1)
2. `2b19075` — §77 zombie immunity & cure + §79 productivity raise (items 2+3)
3. `7bc580f` — §78 player-company Director (item 4)
4. item 5 commit — §51.7 backup market trades modded items (this state)
Baseline `2dfe91e` — see "Baseline note" below.

## Tests
- Baseline (as received): **1085** per variant, green.
- After §76: **1113** (+28 `CompanyEmploymentMathTest`).
- After §77: **1122** (+9 `ZombieGuardMathTest`).
- After §78: **1136** (+14 `PlayerCompanyDirectorMathTest`).
- Final (§51.7): **1150 per variant, 0 failures / 0 errors / 0 skipped in BOTH trees** (+14: `ItemKeysTest` 8, `PriceMathTest` +1, `BackupMarketMathTest` +1, `PriceBackupStoreTest` +4).
- Every commit state was suite-verified in the vanilla tree; the §78 and §51.7 states were suite-verified in both trees. Sources byte-identical across trees except `plugin.yml` version line (pom version stamp also differs: `1.5.38` vs `1.5.38-hybrid1`).

## Item 1 — §76 player companies employ NPCs
Files (both trees): `logic/CompanyEmploymentMath.java` (new, pure gate logic), `hook/CompaniesHook.java` (+`removeEmployee` seam), `NpcManager.java` (§76 section: `companyHireCheck`/`companyHire`/`companyFireCheck`/`companyFire`/`companyWorkerCount`/`playerCompanyCeoOf`/`findForCompany` + `hireIntoCompany`/`releaseFromCompany` flip helpers), `gui/NpcHub.java` (Employ/Release buttons, slot 21, two-step arm), `command/NpcCommand.java` (`/npc company hire|fire`, two-step confirm, help, tab completion), `pom.xml` + `plugin.yml` (1.5.38 stamps), `SPEC.md` §76.
- **Seam added:** `CompaniesHook.removeEmployee(companyId, npcId)` — the exact mirror of `addEmployee` (reflective employees-map remove + save). No `removeEmployee` existed; the NPC-company FIRE path never removes roster entries (pre-existing deviation, left as-is there; the new door removes, per the design).
- **NPC-company-book audit (design point 5):** every COMPANY-owned simulation path was read — wage pass and `ownerWithdraw` (COMPANY → `companies.companyTreasuryWithdraw(ownerId)`), `modifiersFor` (via `companies.byId(ownerId)`), storage `deposit` (keyed by ownerId into `town.companyStorage`), `ownerKeyOf`, `factionContext`. None assumes an NPC-company book exists. The only `town.npcCompanies` lookups keyed by company id are the director loop (iterates books), founding dedupe, and the rival countdown (`containsKey`, safe by absence). No fail-soft guards were needed.
- **State companies** are a subset of NPC companies (`foundStateCompany` → `foundNpcCompany` + a `phase9.stateCompanies` tag); the door excludes both by book checks, and their CEO is an NPC record, so the CEO==player check already excludes them in practice.
- **Design calls made (mirroring existing patterns, flagged per instructions):**
  - Cap counting counts ALL COMPANY-owned records of the company (the design's wording), where the NPC-company director's snapshot counts kind-WORKER only. Divergence is deliberate per the locked design.
  - Fire lands the employee in the CEO's CURRENT faction. If the CEO has no faction at fire time, the release refuses ("no-faction", fail-closed) rather than stranding the record — the employee simply stays employed.
  - DEAD/QUIT records refuse fire ("gone", ReleaseMath mirror). Hire/fire write no gazette event (the director's HIRE/FIRE are likewise silent).
  - Hire does NOT touch the record's stored `wage` field — the NPC-company FIRE doesn't either; the daily pass derives wages from kind via `modifiersFor`, so payroll is correct regardless.
  - The entity display name is re-applied on hire/fire (`refreshOwnerName`) because the name carries the owner suffix and no re-role happens to refresh it.
  - **Scope flag:** eligibility pool (b) is CITIZEN + RESIDENT only, exactly as designed. Faction records already holding trade roles are kind WORKER under FACTION ownership — outside this door (the faction Director's ASSIGN_JOBS pool is the same CITIZEN+RESIDENT predicate). A CEO who wants a specific citizen employed hires them as a resident; trade-holding faction workers are not hireable through this door as specified.

## Item 2 — §77 zombie immunity & cure
Files: `logic/ZombieGuardMath.java` (new), `NpcManager.java` (transform handler + cure), `command/NpcCommand.java` (`/npc cure`), `SPEC.md` §77.
- **Linkage model found:** entities carry the record UUID in their PDC (`npc-id` key) and in `entityToRecord`; `adopt()` re-maps on chunk load; `spawn(r)` respawns + relinks everything. Vanilla conversion copies entity data (PDC included) into the zombie villager, so turned bodies stay identifiable.
- **Immunity:** `onInfectionTransform` cancels any transform whose result is a ZOMBIE_VILLAGER when the source is record-linked (map or PDC). All plugin NPCs, any owner.
- **Record side:** infection never fires `EntityDeathEvent`, so no record was or is marked DEAD for a conversion; the only DEAD paths remain the deliberate ones (death event, natural death, execution). Honest edge: a turned body destroyed before cure dies by the ordinary death event if adoption has it mapped — a killing, not a conversion.
- **Cure form chosen: the command** `/npc cure <name>` (fits the codebase's repair-tool pattern; an on-enable scan would only see loaded chunks anyway). Standing: admin (`argutusnpcs.admin`), owner, faction LEADER, or company CEO. Cure = remove zombie body, clear stale links, record → ACTIVE (role/owner/level/XP/purse untouched), respawn via `spawn()`.
- **Stated limit (not faked):** a zombie in an UNLOADED chunk is unfindable until the chunk loads — the refusal message says to go to where they were last seen. Name fallback in the body scan compares the name head before " — " (veteran titles tolerated); two NPCs sharing a name could theoretically collide on the name road only — the PDC road is authoritative and is checked first.

## Item 3 — §79 productivity raise (config defaults, both trees' `config.yml`)
- `workers.away-work.efficiency`: **0.5 → 0.75** (line 45).
- `director.industry-output-per-worker`: **28 → 42** (line 552; the code reads `director.industry-output-per-worker`, default 8 — the config key lives under `director:`, confirmed against both the YAML structure and the read site).
- Calibration comments updated in place with honest figures (42 × ~0.55 ≈ 23.1/day vs the 25/day wage; §65 reasoning kept). No wages or other numbers changed. Live servers take the same two values at deploy.

## Item 4 — §78 player-company Director
Files: `logic/PlayerCompanyDirectorMath.java` (new, snapshot/decide in the `NpcCompanyDirector` shape), `store/TownStore.java` (`playerCompanyDirectors` book + load/save), `hook/CompaniesHook.java` (+`employeeHiredAt` seam), `NpcManager.java` (toggle + `runPlayerCompanyDirectors()` on the daily beat right after `runNpcCompanyDirectors()`), `command/NpcCommand.java` (`/npc company director on|off`, help, completion), `SPEC.md` §78.
- **Seam added:** `CompaniesHook.employeeHiredAt(companyId, npcId)` — reads the hire timestamp `addEmployee` stamps into the Companies roster (epoch millis; 0 = unstamped). Needed for the locked shed order (most-recently-hired first); no other surface exposes roster stamps. Unstamped employees shed last (longest-serving).
- **Logging:** every director act goes through `NpcEvents` (`hired`/`fired` helpers + `company_director` emits) — the same NPC_EVENT log + gazette sink the NPC-company director's consequential acts use.
- **FEED judgment:** verbatim mirror of the NPC-company director — total company storage < 20 → post the same 16 BREAD / 60 / 72h buy contract.
- **GUI button skipped, per the task's own escape hatch:** the hub has no company view; company surfaces live on the NPC detail page, whose employment slot belongs to §76, and a per-company toggle has no natural per-NPC home. The command is the surface; the toggle state is readable via `NpcManager.playerCompanyDirectorOn`.
- Shed with a factionless CEO is skipped and logged (the §76 no-faction refusal); the beat never runs with the Companies hook down; a vanished company stands its Director down (book disabled + logged).

## Baseline note (repo hygiene, discovered during this build)
The branch's original baseline commit captured a STALE staged index, not the worktree as received (~62 files / ~15k lines of pre-existing drift vs the tree that builds and tests at 1085). Before the feature commits, the baseline was rebuilt from the reconstructed as-received tree and verified green at exactly 1085 per variant; each feature commit was then re-applied and suite-verified at its own state. The old baseline hash is superseded by `2dfe91e`. Nothing outside this task's files was altered in content by the rebuild — the as-received state was reconstructed by stripping only this task's additions from the final files, and the 1085-green run is the proof.

## Pre-existing SPEC inconsistency (noted, not fixed)
§75's header already claims "NPCs 1.5.38 / 1.5.38-hybrid1", but that build lives in the separate `build-1538/` tree (seam-free base). The main trees were 1.5.37 until this bump; per the task instruction the main trees now also stamp 1.5.38, with §76–§79 documenting this build.

## Item 5 — §51.7 backup market trades modded items
Files (both trees): `logic/ItemKeys.java` (new), `logic/PriceMath.java` (selectReference third tier), `logic/BackupMarketMath.java` (per-class accessOpen), `store/PriceBackupStore.java` (reference book), `NpcManager.java` (reference-basis injection + marketReference wiring), `BackupMarketCommands.java`, `gui/BackupMarketHub.java`, `config.yml` (new `price-backup:` section), `SPEC.md` (§51.7 amendment + §50 pointer).
- **Identity:** backup-market items key by registry key (`ItemKeys.keyOf`): namespaced ids kept lower-cased; `minecraft:`/bare names bridge to the existing canonical form — vanilla keys, snapshot entries, shadow lines and trade-log lines are byte-identical to before. The codebase had NO prior modded-item handling to mirror (searched: no Material registry-key use anywhere); sell-by-hand takes the key from the held material's `getKey()`.
- **Namespace-agnostic (hard requirement):** no mod/namespace/item id is named in code or config defaults; the only namespace the code knows is `minecraft` (the bridge). Proven by `PriceBackupStoreTest.futureNamespaceResolvesAndPricesEndToEnd` — fictional `somefuturemod:widget` resolves, prices at the scrap default, moves with trades, and round-trips persistence.
- **Calibration (Tyler: "keep it realistic until the market keeps up"):** `price-backup.default-reference-price` = **1.0** — a deliberately ungenerous SCRAP value for unlisted modded items, so unpriced junk can't print money (bulk selling still hits the §51 daily sell cap of 400). Listed items (`price-backup.reference-prices`) use their table price. Realism after the start comes from the shadow machinery: each reference item carries its own shadow (seed 100, elasticity 0.5 — constants on PriceBackupStore) and quotes through the same anchored mimic curve as snapshot items; buys are bounded by the reference shadow on hand.
- **Fallback order:** live → snapshot shadow → reference quote → caller's flat basis (`PriceMath.selectReference` 3-arg; the 2-arg form delegates unchanged). §50's consumers pass canonical vanilla names and are behaviourally untouched (their reference tier is always null).
- **Access per item class (Tyler: "the modded sells to the backup all the time since divinity isnt using modded items"):** vanilla items keep the outage-only rule exactly; modded items trade at all times. Settlement: Divinity UP → real Vault money (withdraw/deposit; a failed sell deposit returns the items); Divinity DOWN → the §51 ledger. Caps/scales/log identical in both modes. The hub board and tab completion show modded items only while Divinity is live, everything during an outage. The door gate (`gateError`) now opens in both modes; while down it still requires a snapshot OR a reference basis to price against and starts the outage bookkeeping as before.
- **Config keys for deploy:** the live servers need the new `price-backup:` section (defaults in the repo config: empty table, default 1.0) — the code reads the keys with the same defaults if the section is absent, so a jar-only deploy still behaves (scrap 1.0, empty table).
- Not touched, per the brief: DivinityEconomy, the live-market path, snapshot items' pricing, the §51 access rule for vanilla items.

## Gord's verification pass + verification fix (2026-12-06, pre-deploy)

- Independent rebuild of both trees from the branch: suites **1156/1156 per tree, 0 failures/errors/skipped** after the fixes below (builder's pre-fix count: 1150).
- **Eligibility catch (the reason for the fix):** the builder implemented the brief's pool (b) literally (CITIZEN + RESIDENT + ACTIVE) and flagged it. Gord's check against the LIVE vanilla books showed the consequence: Tyler's Argutus crew is 19 records — kind WORKER/CITIZEN trade-holders, the 5 living all UNPAID_WARNING. As built, the door could hire essentially none of them. Fix (commit e44b5e9, Gord): pool (b) = FACTION-owned CITIZEN or WORKER, any role; living-state gate = ACTIVE or UNPAID_WARNING (the two working states, StrikeMath.willWork); fire no longer re-roles WORKER-kind employees to RESIDENT (release mirrors hire — kind/role kept); the §78 Director's inline pool widened in step. CompanyEmploymentMathTest 28 → 30. SPEC §76/§78 amended in place.
- Live roster correction (anchored parse of vanilla npcs.yml, 2026-12-06): 5 alive/working (Aerie BUILDER, Bolg BAKER, Willow FISHER, Rook FISHER, Elowen FARMER — all UNPAID_WARNING), 13 DEAD, 1 PRISONER (Willow, FARMER). An earlier same-day count of "3 dead" was a parsing error and is retracted.
- Final jars (rebuilt by Gord after the fixes, incl. the §77 sun-shield addendum commit 5d5843f): see SHA256SUMS.txt in this folder.
- §77 sun-shield addendum (Tyler, 2026-12-06, after the pass above): turned bodies no longer burn in sunlight (plain EntityCombustEvent cancelled for record-linked zombie villagers; ByBlock/ByEntity ignition untouched). Commit 5d5843f; ZombieGuardMathTest 9 → 13; final suites 1156/1156 both trees (Gord's rebuild).
- Live-config finding at deploy: the live config.yml files (146 lines) predate BOTH productivity keys — no workers.away-work block, no director: section — so the servers were running the CODE fallbacks (efficiency 0.5, industry-output 8), not the repo config's 28. The deploy writes efficiency: 0.75 under workers.away-work, director.industry-output-per-worker: 42, and the price-backup: section explicitly into both live configs.
