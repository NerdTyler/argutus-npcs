# Industry sites + Corporate HQ law — BUILD NOTES

**Built 2026-12-06** on Tyler's orders: "Build the industry-site set" and "allow a corporate office hq to must exist in faction territory depending on faction type and relation to company / who owns company etc."

- **ArgutusNPCs 1.5.39 / 1.5.39-hybrid1** — SPEC §80. Branch `gord/industry-sites`, built in the worktree `~/workspace/argutus-npcs-industry` branched from the 1.5.37 baseline (commit 2dfe91e) so the in-flight 1.5.38 branch (`gord/npc-company-employees`) was never touched. §76–§79 belong to that branch; this build is §80 and the two reunite at merge.
- **ArgutusCompanies 1.3.17 / 1.3.17-hybrid1** — SPEC §21. Branch `gord/industry-sites` in `~/workspace/argutus-companies`.
- **NOT pushed, NOT deployed, no live-server contact.** Both branches are local commits only.

## Jars (this directory)

| Jar | SHA-256 |
|---|---|
| ArgutusNpcs-1.5.39.jar | 61773c31a1b02f0d1a8d88defa786cfda0652eed8fb7d1f1054bd4ed07796dce |
| ArgutusNpcs-1.5.39-hybrid1.jar | 26aaedd6f2e38ce764b65273e37f77ef99e4fab933beafaeb79ba41b10932703 |
| ArgutusCompanies-1.3.17.jar | e896613218e81b455b84f1b88e2128570e12032c158453da4cef8462711959dc |
| ArgutusCompanies-1.3.17-hybrid1.jar | b8bf106d427f0bb0a3af19244fb7a0fe2497755bae7aa3cc41d7625dc5d7aff4 |

## Feature A — Industry sites (NPCs §80)

### Templates + bills

Seven new procedural templates in the existing Templates/BuildMaterials system (footprint + layout + government-material-aware bill; PRIMARY resolves per government style like every other template). One site per industry in `TownPlanner.SHOP_FOR_INDUSTRY`'s set, plus the corporate office:

| Template | Industry | Footprint | Bill (blocks, republic style) | Signature contents |
|---|---|---|---|---|
| FACTORY_FARM | farmer | 15×13 open-air | ~370 (DIRT 195, WHEAT 65, OAK_FENCE 64, GRAVEL 26, PRIMARY 25, OAK_LOG 20, …) | Wheat crop rows split by gravel irrigation channels every 3rd row; back-third animal pen (inner fence + gate, HAY_BLOCK stack, roofed shelter bay) |
| MINE_WORKS | miner | 7×7, wall h 5 | ~210 (PRIMARY 75, OAK_LOG 45, IRON_INGOT 6, RAIL 6, FURNACE 2, IRON_BLOCK 1, …) | Log headframe over the roof (legs + crossbeam + iron pulley block), rail row down the floor, furnace pair |
| CANNERY | fisher | 9×7 | ~150 (PRIMARY 70, OAK_LOG 35, OAK_FENCE 25, BARREL 8, GLASS 6) | Two fence drying racks, barrel packing row |
| SAWMILL | woodcutter | 9×7 | ~190 (PRIMARY 70, OAK_LOG 55, STONECUTTER 1, BARREL 2, …) | Two-high log piles, stonecutter saw bench |
| MATERIALS_YARD | digger | 11×9 open-air | ~200 (GRAVEL 99, OAK_FENCE 36, OAK_LOG 25, CHEST 7, BARREL 3, …) | Graded gravel yard, chest/barrel storage bays, open shelter shed |
| GAME_HALL | hunter | 9×7 | ~150 (PRIMARY 65, OAK_LOG 35, CAMPFIRE 2, OAK_FENCE 8, …) | Smoking campfires, rack row |
| CORPORATE_OFFICE | (HQ) | 9×7 | ~190 (PRIMARY 120, OAK_LOG 45, GLASS 16, BOOKSHELF 4, LECTERN 1, CHEST 2) | Lectern desk, charter shelves, office vault chest |

Layouts are **cell-unique by test** — the §70 construction bill derives from the layout verbatim, so no cell may be placed twice. Eight concrete materials the sites introduced (DIRT, OAK_FENCE_GATE, RAIL, FURNACE, IRON_BLOCK, STONECUTTER, CAMPFIRE, LECTERN) were registered in `MaterialVariants`' concrete table, which the pre-existing `MaterialVariantsTest` audits across every template × government (it caught DIRT on the first run — fixed by registering, not by weakening the test). The farm/yard avoid materials with no item form (no WATER/FARMLAND), so every bill entry is fillable from storage.

### Queue wiring

- A site is a normal BuildEngine project stamped `company-id` + `company-name`, started with the **company's own store key** (`COMPANY:<id>`) — materials draw from the company's material chest, never the host's. Site origin = one footprint east of the HQ (claim centre for player companies, faction home for NPC companies); §35 site prep grades it.
- **Builders note (honest limit):** the build engine steps a project when the *host faction's* builders are present (live) or via the away-work remote pass for factions with builders. Company-owned builders never step projects in the baseline engine, so company sites are raised by the host faction's builders — the host lends its builders to its companies. Changing the engine's faction scoping was out of this build's fence.
- **NPC companies** queue automatically on the Director cycle once they have an HQ (home-faction anchor), gated by `director.industry-sites-enabled` (default **true**); the queued project id is stamped into the company book (`site-project-id`) so a cancelled site is never silently re-queued.
- **Player companies:** the CEO orders it — `/npc company sitebuild` (industry site) and `/npc company sitebuild office` (CORPORATE_OFFICE), with help text + tab completion. The clean seam for the in-flight 1.5.38 player-company Director is `NpcManager.startCompanySite(...)` / `startCompanyOffice(...)` — public, error-string-returning, HQ-law gated; that branch's Director can call them unchanged. No code was built against the unfinished branch. (The §67 NpcHub GUI button is a follow-up; the command is this build's door.)

### The output gate (function, not decoration)

Gate point found by reading the production paths: the §56 `industryProduction()` engine is *town* industry (citizens producing for their faction town) — not company output. Company production is the §37 **away-work pass**: COMPANY-owned production workers' simulated yields merge into company storage, which the NPC company director trades from. The gate sits exactly there, at the deposit seam, and forks nothing:

- `AwayWorkMath.yieldAmount(...)` computes the yield as before; `IndustryMath.gatedYield(amount, factor)` scales the **result** (floor, never negative).
- Factor = `IndustryMath.siteFactor(siteStands, withPct, withoutPct)`: **100%** while a COMPLETE company-stamped project under the company's *current* industry's site template stands, **50%** while it does not. Judged once per company per day. A company baker's conversion cap rides the same gate.
- Config keys (NPCs `director:` section): `industry-sites-enabled: true`, **`industry-site-output-with-site-pct: 100`**, **`industry-site-output-without-site-pct: 50`**.
- Industries with no site template (bakery, banking, security) read factor 1.0 — never gated. Live-gathered deposits are never scaled (real blocks in hand deposit whole). §56 town production is untouched.

## Feature B — Corporate HQ law (Companies §21)

### The rule

A company must have an HQ to build (site builds refuse an unjudgeable/unlawful HQ). Founding a shell needs no land; **incorporation** (first claim = HQ designation) and **relocation** (`/company sethq`) are judged, and **site builds** consult the verdict over the company's current HQ. Relation is judged against the territory-owning faction: **STATE** = anchored in its home faction and led by no player account (state/NPC companies); **MEMBER** = the CEO belongs to that faction; **FOREIGN** = neither.

### The matrix as built (government × relation → requirement)

| Government | STATE | MEMBER | FOREIGN |
|---|---|---|---|
| Fascist | free | **charter** | **charter** |
| Monarchy | free | **charter** | **charter** |
| Theocracy | free | tenancy | tenancy |
| Feudal | free | tenancy | tenancy |
| Junta | free | tenancy | tenancy |
| Technocracy | free | free | tenancy |
| Republic | free | free | tenancy |
| Collective | free | free | tenancy |
| Oligarchy | free | free | tenancy |
| Warband | free | free | tenancy |
| Anarchist | free | free | free |

Wilderness / unknown government → free for all relations. Pure logic in `logic/HqLawMath` (verdict: lawful, or refused naming the missing instrument — "charter" / "tenancy" — and the grant command that cures it); config wrapper `logic/HqLawTable` reads `hq-law.<gov>.state|member|foreign` with these SPEC defaults, so every cell is tunable. Enforcement: `CompanyManager.hqDesignationRefusal` at first claim and at setHq (replacing the pre-1.3.17 charter-only checks at those two points — the Fascist/Monarchy outcomes are reproduced by the matrix), and the read-only seam `CompanyManager.hqLawVerdict(companyId)` that NPCs §80 calls through its reflective `CompaniesHook` (fail-soft: a pre-1.3.17 Companies jar reads as ungated).

### Grandfathering proof

The diff contains **no retroactive pass**: no load-time scan, no migration, no standing audit. The only enforcement call sites are the two designation actions (first claim, setHq) and the site-build verdict read. A company that never acts is never judged — MecCorp and the Argutus state miner (company 7c524147-…, industry miner, NPCs-side state book) keep their HQs untouched; §21 first speaks to them only if they relocate or order a site build, and the state miner reads STATE in its home faction (free under every government's STATE column).

## Test counts (full suites, `mvn -o package`, all green)

| Tree | JDK | Tests | Result |
|---|---|---|---|
| NPCs vanilla (1.5.39) | 25 | **1092** (baseline 1085 + 7 new `IndustrySitesTest`) | BUILD SUCCESS |
| NPCs hybrid (1.5.39-hybrid1) | 21 | **1092** | BUILD SUCCESS |
| Companies vanilla (1.3.17) | 25 | **285** (baseline 276 + 9 new `HqLawMathTest`) | BUILD SUCCESS |
| Companies hybrid (1.3.17-hybrid1) | 21 | **285** | BUILD SUCCESS |

New coverage: the full 11×3 HQ matrix verdicts (charter/tenancy/free per cell, STATE always free, verdict lawful/missing with held instruments, config-table defaults, garbage parsing); the site-output gate math (factor percentages incl. clamping, floored gated yield); the site-template mapping for all six industries + siteless nulls; layout substance/cell-uniqueness/signature materials for all seven templates; bills under every government. The pre-existing `MaterialVariantsTest` additionally audits every new template's bill + layout across all 11 governments.

## SPEC conflicts / tensions found (flagged, SPEC followed)

1. **§3 tenancy vs §21 (Companies):** §3 already requires the faction's tenancy grant for *any* claim in faction territory by a non-member company — and by its plain text, for member companies too ("a company whose CEO is not a member still needs the tenancy grant" implies members are treated through the same claim path). §21 therefore governs **HQ designation only**, layered on top of §3's claim law, which is unchanged. Consequence to know: in an open government (say Republic), a MEMBER company's HQ *designation* is free under §21, but the underlying claim still passed §3's tenancy check at claim time as the baseline always enforced. §21's "free" means no *additional* designation instrument, not a repeal of §3.
2. **§7 charters:** §7 made charters a Fascist/Monarchy first-claim + setHq instrument judged by climate alone. §21 keeps those rows verbatim and extends the same instrument across the relation axis (a Fascist member company now also needs its charter at designation — corporatism charters its own first). The two pre-1.3.17 charter-only checks were replaced by the matrix verdict, which reproduces §7's outcomes for the cases §7 covered.
3. **NPC companies hold no claims:** an NPC company's "HQ" for §21 purposes is its home-faction anchor, and NPC-led companies anchored at home read as STATE (the state chartered them into being at founding — §25.8/§56 practice). If Tyler wants NPC companies judged as FOREIGN anywhere, that's a one-line relation change in `CompanyManager.relationOf`, flagged here rather than decided silently.
4. **NPCs §65 naming:** §65's "industry output" is the *town* engine's number; the company analogue gated in §80 is the away-work company yield. The brief's "§65-style staffed industry output" was read as the company path (the only company production that exists); §56/§65 themselves are untouched, per "do not fork the production math."
5. **§80 numbering:** NPCs §76–§79 are taken by the in-flight 1.5.38 branch; this build's NPCs section is §80 to avoid a numbering collision at merge. Companies' last section was §20, so §21 is clean there.
