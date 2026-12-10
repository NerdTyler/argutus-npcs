# Checkpoint — NPCs 1.5.51: company influence (phase 2)
Order: Tyler 2026-12-10 10:40 EST "make it so" + §11 non-profits +
§12 church charity arms. Spec: ../COMPANY-INFLUENCE-DESIGN.md §§1-12,
SPEC.md §89.
Phase 1 gate: vanilla deployed+verified 1.5.50/1.3.20; hybrid staged,
blocked by nerdtyler online (deploy law).

## Units
- [x] logic/CompanyInfluenceMath + tests (11: preference, spend, caps
      40%, gov modifiers, power, referendum threshold, legitimacy)
- [x] logic/BribeMath + tests (7: favours/prices, susceptibility,
      discovery, scandal legitimacy, gov modifiers)
- [x] logic/NonprofitMath + tests (6: missions, ratio bands, surplus,
      output legitimacy, gov flavour, fraud discovery)
- [x] TownStore books: company-influence, bribes, republic-policy,
      gov-tool-state, nonprofits (additive, bribe ledger capped 200)
- [x] Daily beat companyInfluenceDaily: lobbying/support/coup-funding,
      bribe discovery + private-official attempts, NPC gov tools,
      non-profits + church-arm backfill/lifecycle
- [x] Referendum forcing (player co, election govs/NPC factions,
      PRESSURE+material share, subject company:<id>) + Republic POLICY
      ballot; ballot machinery extended (shadow entries, player-faction
      ballot lines, company-forced flip guard)
- [x] /bribe command + BribeHub GUI parity (official>favour>confirm,
      offers accept/decline/report, ledger, influence, nonprofits);
      /npc influence/govtool/policy/nonprofit text; politics panel
      company-influence + legitimacy movers + non-profits lines
- [x] Config keys (influence: block) + SPEC §89 + version
      1.5.51/1.5.51-hybrid1, trees identical except plugin.yml version
- [x] Build + suites both trees: 1278 tests, 0 failures/errors/skipped
      per tree (1254 + 24 new); jars staged + SHA256SUMS.txt
- [x] Deploy empty-window law per server — BOTH DEPLOYED 2026-12-10:
      vanilla count 0 same chain, restart 10:49:45 EST, log first
      10:50:06, Done (42.333s) 10:50:46, SEVERE 0, NPCs 1.5.51 +
      Companies 1.3.20 read back; hybrid count 0 same chain, restart
      10:49:52 EST, Done (64.159s) 15:51:13 UTC, SEVERE 0, NPCs
      1.5.51-hybrid1 + Companies 1.3.20-hybrid1, supremacy keys
      removed from live config (0 remaining). Backups .bak-pre1551 /
      .bak-pre1320. Zephyr still WOUND_DOWN post-deploy: re-charter
      awaits daily 04:00 beat (tier gate on join/late-connect paths).

## New config defaults (all under influence:)
enabled true; reserve-floor 1000; spend-percent-cap 0.05;
spend-flat-cap 500; points-per-sqrt-coin 0.08; per-company-daily-cap
1.5; aggregate-share-cap 0.40; aggregate-floor-points 0.6;
citizen-delta-baseline 6.0; collective-floor-voice 0.05;
seizure-aversion 0.5; coup-funding-treasury-threshold 20000;
coup-funding-daily-cap 1000; coup-funding-npc-default true;
referendum-cooldown-days 14; policy-ballot-cooldown-days 30;
gov-tool-cooldown-days 7; gov-subsidy-amount 500; gov-levy-percent
0.05; gov-levy-cap 1000; bribe-favour-days 14;
private-bribe-daily-chance 0.25; nonprofit-max-per-faction 3;
nonprofit-spend-percent 0.10; nonprofit-spend-cap 300;
nonprofit-surplus-ceiling 5000; nonprofit-legitimacy-per-sqrt 0.05;
nonprofit-legitimacy-cap 2.0; nonprofit-ratio-healthy 0.7;
nonprofit-ratio-review 0.5; nonprofit-suffering-share 0.3;
church-tithe-percent 0.01; church-tithe-cap 100.

## Known limitations (honest)
- Climate preference mirrors Companies climate SPEC defaults in NPCs;
  live Companies config climate overrides not read cross-plugin.
- Bribe favours charter/contract-preference/audit-pass/
  referendum-timing/rival-investigated/relocate are ledger favours
  (recorded; discovery/scandal rails apply); cap-exemption,
  seizure-called-off, nationalization-delayed, arrears-forgiven,
  tax-softened, policy-ballot, stop-lobbying act directly.
- Espionage ledger-peek not wired (ledger private to payer/official).
- Exit shock: existing relocation annals name the CEO; no extra
  sympathy shock added.
- Non-profit staff/claims not modeled; treasury+mission books only.
- Church tithe draws host faction treasury (temple income not exposed
  reflectively); separate charity book + ratio audit stand.

## Institutions remainder (Tyler "Add all of them", design §§13-21)
NOT in 1.5.51. Waves as 1.5.52+: (1) press, unions/guilds, parties;
(2) courts/judges, insurance mutuals, universities; (3) shareholder
power/hostile takeover, tariffs/embargoes, whistleblowers. Each wave
its own checkpoint + version target. 1.5.50/1.5.51 not delayed.

## Status
Phase: COMPLETE — deployed both servers 2026-12-10 ~10:51 EST.
Last update: 2026-12-10 ~10:55 EST.
