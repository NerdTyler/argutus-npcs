# Checkpoint — NPCs 1.5.50: rip out player supremacy + restore Zephyr

Order: Tyler, 2026-12-10 10:29 EST — "Rip out all player supremacy and restore Zephyr"
Ruling behind it: NPCs and players compete openly, even if the players lose.
No protective shutdowns or handicapping NPC competition.

## Scope (agreed interpretation)
REMOVE (both trees: plugin-vanilla-build + plugin-hybrid-1.21.1, keep trees in sync):
1. Rival wind-down loop in NpcManager.runNpcCompanyDirectors (player company same
   industry+faction -> rivalSince stamp -> disband after rival-wind-down-days).
2. NpcCompanyDirector rival branch + rivalCountdownExpired snapshot field + its test.
3. Player-first contract window (12h) in BOTH director scans (NPC companies and
   player-company directors) — contracts contestable immediately.
4. Founding block: playerServes check in checkNpcCompanies.
5. Config keys: npc-companies.player-first-window-hours, bid-discount-percent,
   rival-wind-down-days (jar config + live server configs at deploy, with backups).
6. SPEC.md §18.3/§18.4 rewrite to open competition + sweep other player-first
   company-competition mentions (lines ~643, 1162, 1296, 1545, 1831, 13805).
   Citizen-request player-first mentions (~1362, 2352): audit, report, do not
   change unless it is company-competition protection.
KEEP: insolvency debt/wind-down flow, founding loan as debt, caps
(max-per-faction-per-industry 1, max-server 6 — structural, flagged to Tyler),
hire/expand reserves, debt thresholds. No other locked numbers touched.
Version: 1.5.49 -> 1.5.50 (hybrid 1.5.50-hybrid1), pom + plugin.yml both trees.

RESTORE ZEPHYR (vanilla): Zephyr Mining Partners, Argutus faction, miner.
Live state 2026-12-10: town.yml book state WOUND_DOWN, rivalSince 1796202034350
(2026-12-02 04:00 EST, expired 2026-12-09); Companies record disbanded/gone;
CEO NPC Zephyr state QUIT, unpaid-days 3, purse 2.65, owner COMPANY (dead id).
Mechanic: re-charter path in checkNpcCompanies — a WOUND_DOWN book WITH rivalSince
(killed by the rival rule, not insolvency) re-charters under same CEO (revive QUIT
CEO: ACTIVE, unpaid-days 0) + book "name" if present, founding loan from faction
treasury as debt, hire up to 3 residents, book back to ACTIVE, rivalSince cleared,
event emitted. Insolvency books (no rivalSince) never auto-recharter.
Data stamp during deploy stop: add `name: Zephyr Mining Partners` to the book
(back up town.yml first). Verify Argutus treasury >= founding loan, tier eligible,
capital AI on, gov auto-approve — report exact blocker if any gate fails.
Trigger: existing checkNpcCompanies paths only (daily cycle / citizen join /
late-connect). No new command surface. Report when it will fire if not immediate.

## Units
- [ ] Code removal both trees + tests updated/added (rival does NOT wind down;
      contract acceptable immediately; re-charter eligibility pure-logic test if factored)
- [ ] SPEC + config sweep
- [ ] Build + full suites both trees (Maven recipe: ~/workspace/tools/apache-maven-3.9.11,
      JDK25 vanilla / JDK21 hybrid, MAVEN_OPTS -Djava.net.preferIPv4Stack=true
      -Duser.home=/home/hatch; run Maven inside each tree)
- [ ] Stage jars + SHA256SUMS in this directory
- [ ] Deploy both servers: fresh player count in same chain as restart, ABORT if
      anyone online; old jars backed up .bak-pre1550; new jars chown 1000:1000
      chmod 644; live config key removal + town.yml name stamp with backups while
      stopped; boot verify Done( line timestamped AFTER restart in current log;
      SEVERE 0; plugin version read back
- [ ] Zephyr restoration verified live (book ACTIVE / company exists / CEO owner)
      or exact blocker + when trigger fires
- [ ] Completion marker below with counts, failures, verification

## Status
Phase: not started. Last update: 2026-12-10 10:35 EST (Gord, pre-delegation).
Next gate: builder code+tests, then Gord diff/suite verification before deploy claim.

## Scope addition (Tyler, 2026-12-10 10:32 EST): name the CEOs
"start naming the ceos and stuff so people can see names for rivals"
- [x] Books store name + ceo-name at founding/re-charter; additive backfill
      at founding check (backfillCompanyNames)
- [x] logic/CompanyNaming display "Company — CEO Name" + tests (5)
- [x] Contract poster name = display (NPC director + §78 player-company)
- [x] Events name CEO: founding (already), re-charter, relocation, debt
      (new company_debt event), wind-down
- [x] Town panel GUI (slots 14-21) + /npc town text: same npcCompanyLines
- [x] CEO nameplate reads CEO (was resident role) + company suffix (already)
- [x] Companies 1.3.20: playerName resolves NPC CEO record name via
      reflection — /company list/info + hub name rivals (was UUID stub)
Surfaces already named: founding event, CEO nameplate name+company,
/company list CEO field (stub for NPCs — fixed), board poster company
name (CEO added). No new GUI screen built; directory = /company list.

## Completion (2026-12-10 ~10:45 EST)
- [x] Code removal both trees + tests (rival does NOT wind down; contract
      acceptable immediately; re-charter eligibility; CompanyNaming)
- [x] SPEC §18.3/§18.4 rewrite + sweep (643/1162/1296/1545/1831/13805);
      citizen-request audit: §24.3 was company protection → open board;
      §28.7 Requests panel player-only by construction → unchanged
- [x] Build + suites: NPCs 1254/1254 both trees; Companies 306/306 both
- [x] Stage jars + SHA256SUMS in this directory (4 jars)
- [x] Vanilla deploy: 0 players in chain, restart 10:38:03 EST, Done
      10:39:02, SEVERE 0, versions 1.5.50/1.3.20 read back; backups
      .bak-pre1550/.bak-pre1320; live config keys removed; town stamped
- [ ] Hybrid deploy: ABORTED per deploy law — nerdtyler online at every
      check; hybrid jars staged ThinkPad /tmp hash-verified; deploy on
      next empty window (config key removal still owed there)
- [ ] Zephyr restoration: mechanic live vanilla, NOT yet fired. Blocker:
      tier cache at late-connect (recalcTier housed-CITIZEN count 2 → NONE;
      daily qualifying housed faction records 14). Fires at next daily
      04:00 beat if ≥10 housed+fed+paid. Other gates pass: fascist
      auto-approve, treasury 4102 ≥ 1000, capital AI on, CEO revivable.
Phase: complete except hybrid empty-window deploy + Zephyr daily-beat
re-charter verification. Failures: none in suites/boot.


## Update 2026-12-10 ~10:51 EST
Hybrid deploy COMPLETE in the 1.5.51 window: count 0 same chain,
NPCs 1.5.51-hybrid1 (supremacy gone) + Companies 1.3.20-hybrid1,
supremacy keys removed from live config, Done after restart,
SEVERE 0. Zephyr book still WOUND_DOWN+rivalSince on vanilla;
re-charter awaits the daily 04:00 beat (tier gate).
