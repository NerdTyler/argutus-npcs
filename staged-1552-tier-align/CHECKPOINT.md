# Checkpoint — NPCs 1.5.52: tier-count alignment + Zephyr re-charter verification

Order: Tyler — Zephyr Mining Partners restored (2026-12-10). 1.5.50/1.5.51
deployed both servers ~10:51 EST; Zephyr book still WOUND_DOWN+rivalSince.
Blocker: recalcTier (join/late-connect) counts housed CITIZEN-kind ACTIVE
only (Argutus: 2 -> NONE) so checkNpcCompanies returns before re-charter;
daily 04:00 beat counts housed faction-owned records of ANY kind that
settled (Argutus live: 14 housed ACTIVE, 12 WORKER + 2 CITIZEN, unpaid 0
-> TOWN). Align to ONE shared definition.

## Design
- logic/PopulationTiers.TierCandidate + qualifyingWeight(candidate,
  childWeight): pure, kind deliberately absent (any kind counts).
  Faction-owned + housed required; DEAD/QUIT/DISABLED/PRISONER and
  zombie excluded; child = childWeight; elder = 1; injured = 1 only if
  settled (fed+stipended); touring adult = 0; adult = 1 only if settled
  (paid+fed). Branch order mirrors daily beat (child/elder/injured
  before touring).
- Daily beat increments (4 sites) call qualifyingWeight with the day's
  actual settled fact. recalcTier calls it with settled proxy
  unpaidDays==0 (last beat settled; fed/paid not observable outside
  the daily run — documented approximation, same pool + weights).
- recalcTier also gains the daily beat's Tyrant freeze (tier NONE).
- Version 1.5.52 / 1.5.52-hybrid1, pom + plugin.yml, trees in sync.

## Units
- [x] Code + tests both trees (PopulationTiers.TierCandidate/
      qualifyingWeight; daily 4 sites + recalcTier call it; Tyrant
      freeze in recalcTier; 5 new tests; SPEC §16.3 note)
- [x] Full suites both trees: 1283 tests, 0 failures/errors/skipped
      per tree (1278 + 5 new)
- [x] Stage jars + SHA256SUMS here:
      vanilla b66c900eec0c29e53b4bc9d4f7a30c8d81cc16339a4763920c9b7668c447507e
      hybrid  02fd38208b9890cfc89d5f6ccd1f4f30ccb9238eaf0d8377f16deca3863aa31c
      (hash-verified again on ThinkPad /tmp before deploy)
- [x] Deploy both, empty-window law: vanilla 0 players same chain,
      restart 2026-12-10 10:55:17 EST, log first 10:55:33, Done
      10:56:02, Enabling ArgutusNpcs v1.5.52, SEVERE 0, healthy;
      hybrid 0 players same chain, restart 10:56:36 EST, log first
      15:56:43 UTC, Done 15:57:37 UTC, v1.5.52-hybrid1, SEVERE 0.
      Backups .bak-pre1552 both; chown 1000:1000 chmod 644.
- [x] Zephyr verified live — RE-CHARTERED on vanilla boot:
      10:56:07 EST COMPANY_EVENT founded + NPC_EVENT
      company_rechartered "Zephyr Mining Partners re-chartered in
      Argutus (miner, CEO Zephyr)"; book state ACTIVE, rivalSince
      cleared, new company-id 7736b216-58e9-4a97-9848-2d5e981067cc;
      CEO Zephyr ACTIVE, owner COMPANY (new id), unpaid-days 0;
      /company list: "Zephyr Mining Partners · CEO Zephyr ·
      0 claims · treasury 1000" (founding loan). Crew = CEO only at
      re-charter (no RESIDENT-role citizens available to hire;
      director HIRE path remains). No live data hand-edited.
- [x] Completion marker: local commit 0c5cd26, no pushes.

## Status
Phase: COMPLETE 2026-12-10 ~10:58 EST. Failures: none.
Live pre-check was: vanilla book WOUND_DOWN rivalSince 1796202034350;
CEO Zephyr QUIT unpaid 3; Argutus housed faction ACTIVE = 14.
