# Checkpoint — NPCs 1.5.54: Institutions Wave 2 (§16 courts, §17 insurance, §18 universities)

Order: Tyler 2026-12-10 "start it all". Wave 1 (1.5.53) deployed both
servers, 1309 tests/tree. This wave = design §§16-18 only.
Version: 1.5.54 / 1.5.54-hybrid1. SPEC §91. Trees in sync (diff =
plugin.yml version only; pom paper-api differs as before).
Local commit only, NO pushes.

## Design (reuse existing rails, no hard deps)
- §16 Courts: TownStore court-judges {id,faction-id,judge-id,judge-name,
  judge-trait,court-kind,credibility,cases-heard,state} + court-cases
  {id,faction-id,kind,defendant-id,defendant-name,company-id,company,
  plaintiff,evidence,state FILED|APPEALED|CLOSED,verdict,fine,filed-day,
  heard-day,precedent-until,appeals}. Judge auto-seated per faction
  (named citizen), flavour by gov (Republic independent, Fascist/Junta
  regime, Monarchy royal, Feudal lord's, Theocracy temple, Collective
  tribunal, Technocracy evidence-weighted, Oligarchy market,
  Warband/Anarchist arbitration). Cases filed from bribery exposure,
  non-profit/insurance fraud, theft/smuggle crime log, contract
  disputes (arrears), antitrust (power band), player filing. Verdict
  math: evidence, gov bias, judge susceptibility+bribe (court-ruling
  favour), precedent binding similar kind for court-precedent-days,
  appeal where type allows (fee, flip chance). Fines defendant
  company/citizen -> faction treasury; legitimacy by credibility/gov;
  Justice offense record on guilty (reflective). Judge is private
  official in bribeOfficials (price by legitimacy via BribeMath).
  Leader remove-judge: Republic refused + legitimacy cost; regime
  types may replace.
- §17 Insurance mutuals: TownStore insurance-mutuals {id,name,kind,
  faction-id,director-id,director-name,director-trait,treasury,staff,
  staff-wages-total,claims-paid,claims-total,premiums-total,
  overhead-total,state,scandals,founded-day} + insurance-policies
  {id,mutual-id,faction-id,holder-id,holder-name,holder-kind
  company|citizen,premium,coverage,state,paid-total,claims}.
  Non-profit charter variant: no distribution, ratio audit/fraud,
  director extraction scandal + court case. Auto-found per faction
  (kind by gov: Fascist state insurer, Collective universal pool,
  Anarchist mutual-aid, else mutual), named director + staff.
  Premiums: companies (risk-priced: scandals, lobbying spend, coup
  exposure, seizure-risk) + citizens; player enroll/donate/claim.
  Payouts: death, war/civil-war damage, plague/disaster, company
  collapse, wage arrears (workers paid, unpaidDays cleared).
  Solvency pure math: reserve ratio, expected claims, partial payout
  + insolvency scandal, government backstop by type (Republic reserve
  regulation, Fascist/Collective full, Anarchist none). Fake-claim
  fraud rolls. Director private official (insurance-claim favour).
- §18 Universities: TownStore universities {id,name,kind,faction-id,
  rector-id,rector-name,rector-trait,faculty (csv names),students,
  treasury,leaning-gov,research,unrest,state,founded-day,donors}.
  Auto-found per faction (Technocracy power base, Theocracy seminary,
  Fascist state academy, Republic independent charter, Oligarchy
  endowed, Collective workers' education, else academy). Named
  rector+faculty; students = enrolled citizens, daily education gain
  (existing education rail, capped 100). Funding: tuition (student
  purse), state grant by gov, donations, endowed chairs (donor named,
  leaning shift). Research outputs: audit-quality factor read by
  non-profit/insurance fraud discovery, press credibility tick,
  efficiency via education rate rail. Ideology incubation: sympathy
  drift toward faculty leaning. Campus unrest -> party boost/founding
  fuel (§15). Admissions/grades bribe favours (rector private
  official): enrolment/education boost for payer's workers.
- Fold-in limits: (a) six ledger-only bribe favours act directly:
  charter (charter-until, cap exemption in influence spend),
  contract-preference (contract-pref-until, NPC contract completion
  bonus from host treasury + preferred selection), audit-pass
  (audit-pass-until read by gov audit tool), referendum-timing
  (referendum cooldown cleared), rival-investigated (rival
  seizure-risk + court case), relocate (relocate-requested read by
  NPC-company relocation rail). (b) non-profit staff/claims: staff
  wages overhead + named claimants paid from mission spend (generic
  non-profits + insurance mutuals). (c) guild quality mark read by
  contract pricing: NPC-mediated contract completion bonus (host
  treasury -> company, capped) when quality-mark local in faction;
  Companies board price itself has no reflective seam (checked
  argutus-companies: no quality/pricing API) — report honestly.
  (d) party-candidate ballot line: ELECTION ballot gains active
  party candidate option(s) with citizen blocs by sympathy; winner
  handling names candidate/party, boosts party, drifts sympathy.

## Units / gates
- [x] logic/CourtMath + tests
- [x] logic/InsuranceMath + tests
- [x] logic/UniversityMath + tests
- [x] TownStore books court-judges/court-cases/insurance-mutuals/
      insurance-policies/universities (additive)
- [x] Daily beat wave2 inside institutionsDaily; case filing hooks
      (bribe exposure, fraud); judges/directors/rectors in
      bribeOfficials; new bribe favours court-ruling, insurance-claim,
      admissions, grades
- [x] Six ledger favours direct; non-profit staff/claims; guild
      quality contract bonus; party candidate ballot line
- [x] GUI + text parity: /npc court|insurance|university + BribeHub
      panels; politics panel lines
- [x] Config keys (institutions: wave-2 block) + SPEC §91 + version
      bump both trees, trees identical except plugin.yml version
- [x] Full suites both trees, exact surefire counts; stage jars +
      SHA256SUMS.txt here
- [x] Deploy empty-window law per server (fresh count same chain,
      abort if occupied), .bak-pre1554, chown 1000:1000 chmod 644,
      hash-verify before mv, Done( after restart, SEVERE 0, version
- [x] Completion marker + local commit, no pushes

## New config defaults (all under institutions:)
court-min-citizens 5; court-precedent-days 90; court-fine-cap 3000;
court-appeal-fee 200; court-antitrust-power-band 3; court-case-chance
0.2; insurance-min-citizens 5; insurance-found-treasury 1000;
insurance-company-coverage 10000; insurance-citizen-coverage 2000;
insurance-premium-rate 0.002; insurance-claim-rate 0.01;
insurance-reserve-season-days 30; insurance-min-reserve-ratio 1.0;
insurance-staff-wage 10; insurance-enroll-threshold 2000;
insurance-claim-chance 0.15; university-min-citizens 8;
university-found-treasury 1000; university-found-cost 1000;
university-tuition 5; university-grant-per-student 5;
university-grant-cap 300; university-student-gain 1.0;
university-incubation-cap 0.3; university-max-students 20;
university-endowment-threshold 2000; nonprofit-staff-wage 10;
contract-quality-bonus 0.05; contract-preference-bonus 0.10.
New bribe favours: court-ruling 700, insurance-claim 500,
admissions 450, grades 350.

## Evidence
- Suites: vanilla 1336 tests 0 failures/errors/skipped (1309 + 27 new:
  CourtMath 10, InsuranceMath 9, UniversityMath 8); hybrid 1336/0/0/0.
  Trees identical except plugin.yml version (pom paper-api differs as
  before: vanilla 26.3, hybrid 1.21.1).
- Jars staged here + SHA256SUMS.txt:
  vanilla 2a9e6f048833ce9e0f6ad130473939a0b62411c79f1f44a798b1517fb56478ac
  hybrid  4d18f10be55b7b0012dbf442537ae07692861433966c79103905a38d1cbc55e0
  (hash-verified on ThinkPad /tmp and in plugins dir before mv)
- Deploy BOTH 2026-12-10, empty-window law: vanilla 0 players same
  chain, restart 11:32:41 EST, log first 11:33:01, Enabling
  ArgutusNpcs v1.5.54 11:33:22, Done (40.058s) 11:33:39, SEVERE 0,
  version readback 1.5.54; hybrid 0 players same chain, restart
  11:34:18 EST, log first 16:34:25 UTC, Enabling v1.5.54-hybrid1
  16:35:16 UTC, Done (49.158s) 16:35:19 UTC, SEVERE 0, version
  readback 1.5.54-hybrid1. Backups .bak-pre1554 both; chown
  1000:1000 chmod 644.

## Limitations closed / remaining (honest)
- CLOSED: six ledger-only bribe favours act directly (charter,
  contract-preference, audit-pass, referendum-timing,
  rival-investigated, relocate).
- CLOSED: non-profit staff/claims (named staff + wages overhead +
  named claimants paid; insurance mutuals same model).
- CLOSED (NPCs-side): guild quality mark read by contract pricing
  (completion bonus + preferred selection). Companies board price
  itself has no reflective quality/pricing seam (checked
  argutus-companies) — that half remains.
- CLOSED: party-candidate ballot line on ELECTION ballots.
- REMAINING: exit sympathy shock; church tithe draws host faction
  treasury. Institutions §§19-21 (shareholders, tariffs,
  whistleblowers) = later waves, not in this build.

## Status
Phase: COMPLETE — deployed both servers 2026-12-10 ~11:35 EST.
Completion marker: local commit (below), no pushes.
