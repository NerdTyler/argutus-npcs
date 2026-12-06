# ArgutusNPCs 1.5.38 — company employees, zombie cure, productivity, company Director

Branch `gord/npc-company-employees` · built 2026-12-06 · NOT deployed, NOT pushed.
Jars: `ArgutusNpcs-1.5.38-vanilla.jar` (Paper 26.3 tree), `ArgutusNpcs-1.5.38-hybrid1.jar` (hybrid 1.21.1 tree). Hashes in `SHA256SUMS.txt`.

## Commits (in order)
1. `0730bc8` — §76 player companies employ NPCs (item 1)
2. `2b19075` — §77 zombie immunity & cure + §79 productivity raise (items 2+3)
3. item 4 commit — §78 player-company Director (this state)
Baseline `2dfe91e` — see "Baseline note" below.

## Tests
- Baseline (as received): **1085** per variant, green.
- After §76: **1113** (+28 `CompanyEmploymentMathTest`).
- After §77: **1122** (+9 `ZombieGuardMathTest`).
- Final (§78): **1136 per variant, 0 failures / 0 errors / 0 skipped in BOTH trees** (+14 `PlayerCompanyDirectorMathTest`).
- Every commit state was suite-verified in the vanilla tree (1085 / 1113 / 1122 / 1136); the final state was suite-verified in both trees. Sources byte-identical across trees except `plugin.yml` version line (pom version stamp also differs: `1.5.38` vs `1.5.38-hybrid1`).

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
