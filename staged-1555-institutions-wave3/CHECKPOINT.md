# Checkpoint — NPCs 1.5.55: Institutions Wave 3 FINAL (§19 shareholders, §20 tariffs, §21 whistleblowers) + Companies 1.3.21 seam

Order: Tyler 2026-12-10 "start it all". Wave 1 (1.5.53) + Wave 2 (1.5.54)
deployed both servers, 1336 tests/tree, SEVERE 0. This wave = design
§§19-21 only, closing §§13-21. Version: NPCs 1.5.55 / 1.5.55-hybrid1,
SPEC §92. Companies 1.3.21 / 1.3.21-hybrid1, SPEC §23 (own line: the
share registry, control exercise and pool issuance live there; NPCs-side
reflective reads cannot honestly buy as a company holder, dilute a
raider, or install a CEO through the shared book). Trees in sync (diff =
plugin.yml version only; pom paper-api differs as before). Local commits
only, NO pushes.

## Design (reuse existing rails, reflective hooks, no hard deps)
- §19 Shareholders: TownStore shareholder-votes book {id,company-id,
  company,kind ceo-removal|merger|charter|dividend,proposer-id,
  proposer-name,proposer-key,target,target-name,state,opened-day,
  closes-day,votes(csv holderKey|yes/no),result}. Holdings read
  reflectively from Companies market (freshListing holdings/outstanding/
  payoutRatio via MarketHook extension). Vote weight = free shares;
  quorum + majority pure math (ShareholderMath); NPC holders vote by
  trait/interest daily, player holders vote via /npc shares vote.
  Outcomes act: CEO removal -> Companies governanceInstallCeo seam
  (appointee = proposer-named citizen/player; old CEO to employees);
  merger -> acquirer becomes parent (setParentCompanySystem) + treasury
  share transfer + NPC crew/book state MERGED (subsidiary keeps claims;
  no claim teleport across the shared book — stated); charter ->
  poison-pill clause / dividend-charter clause on influence book;
  dividend -> setPayoutRatioSystem. Hostile takeover: rich NPC company
  (named CEO) accumulates via Companies companyBuy seam toward control
  (Oligarchy cheaper/faster = raiders' market; Republic disclosure:
  stake crossings announced + press; Collective private-stake cap
  enforced in Companies coreBuy; Fascist golden share: state factionBuy
  1+ shares in strategic industries, veto in exerciseControl +
  governanceInstallCeo). Poison pill triggers on raider crossing:
  Companies poisonPillDilute issues pool shares pro-rata ex-raider
  where law allows (not Collective/Fascist/Anarchist... table in math).
  Dividend vs reinvestment pressure: large holders (stake >= threshold)
  press daily; pressure moves payout ratio toward holder preference,
  named investor annals; NPC investors (citizen holders >= threshold)
  are private officials in bribeOfficials (new favour shareholder-vote).
  Player companies fully exposed (same rails, no privilege).
- §20 Tariffs/embargoes: TownStore tariff-policies map factionId ->
  {faction-id,rate,ally-rate,embargo-industries,embargo-factions,
  exemptions(csv companyIds),revenue-total,last-change-day,
  inspector-id,inspector-name,inspector-trait,smuggling-caught,
  smuggling-evaded,ballot-day}. Named customs inspector per faction
  (private official; bribe favour tariff-exemption). Applied at
  NPC-mediated contract completion (foreign company completing in host
  faction: tariff slice company -> faction treasury, conserved;
  embargo = completion refused/held + smuggling roll) and daily
  foreign-company levy on hosted foreign firms' contract income proxy
  (treasury slice capped). Ally preferential rate via Factions
  relationBetween. Republic: rate set only inside law band, change by
  ballot (leader proposes, citizens decide — POLICY-style ballot);
  Oligarchy sells exemptions (company pays faction, exemption listed);
  Warband tribute / Feudal tolls = primitive preset rates+names;
  Anarchist none. Smuggling: embargoed/high-tariff foreign firms roll
  smuggle vs inspector; caught = crimeLog SMUGGLE + Justice offense +
  court case + fine; bribed inspector (active tariff-exemption bribe)
  lets it pass. Companies lobby (§2 sympathy already; tariff grievance
  adds lobby pressure + relocation eligibility when rate high — exit
  adjacency), parties campaign (party platform sympathy tick when
  tariffs bite), press amplifies price pain (legitimacy/sympathy tick
  via pressFactor). Leader acts /npc tariff set|embargo|exempt|...
  GUI panel Tariffs.
- §21 Whistleblowers: TownStore whistleblowers book {id,faction-id,
  citizen-id,name,kind corruption|fraud|abuse,culprit-id,culprit-name,
  company-id,company,evidence,false-flag,state,created-day,price,
  source}. Spawn from real rails: active/exposed bribes, non-profit/
  insurance fraud scandals, gov-tool abuse (ban/cap/seizure-risk);
  named citizen/official witness. Daily resolution by protection table:
  publish via press (scandal scaled evidence x pressFactor, legitimacy
  cost, court case), report to court/government (case filed, Republic
  protection legitimacy gain, Collective hero honour, Theocracy
  confessor seal = anonymous, no name in annals), sell silence
  (culprit company pays whistleblower purse; extortion crime record +
  discovery roll -> scandal worse), silenced (bribe/exile/worse rolls
  by gov: Fascist/Junta traitor purge, Oligarchy price on head bounty,
  exile = citizen departs faction). False whistleblowers: evidence
  collapses on publish/report roll -> defamation court case against
  them, credibility/legitimacy restored. Player acts: /npc whistle
  list|publish|report|silence|protect <id> (leader/culprit CEO roles
  gated); GUI panel Whistleblowers. New bribe favour silence-whistleblower.
- Fold-in limits: (a) exit sympathy shock CLOSED: NPC-company
  relocation (existing rail) + tariff-driven exit post named annals +
  one-time sympathy shock toward company's preferred government in the
  abandoned faction (press-amplified, capped config). (b) church tithe
  source CHECKED: Faith exposes NO temple income book (offerings deposit
  straight to host faction treasury, FaithManager.depositOffering;
  temples() carries no income/treasury field) — tithe still draws host
  faction treasury; remains open, needs a Faith-side income ledger
  (out of this wave's plugins). (c) guild quality mark Companies board
  price: unchanged (no seam; NPCs-side bonus stands from §91).

## Units / gates
- [x] Companies logic/GovernanceMath + tests; MarketManager seam
      (companyBuy/factionBuy/governanceInstallCeo/poisonPillDilute/
      setPayoutRatioSystem/setParentCompanySystem, Collective cap in
      coreBuy, golden-share veto in exerciseControl); config + SPEC §23
      + version 1.3.21 both trees
- [x] NPCs logic/ShareholderMath + TariffMath + WhistleblowerMath + tests
- [x] TownStore books shareholder-votes/tariff-policies/whistleblowers
      (additive); MarketHook governance reads/acts (separate resolve)
- [x] Daily beats shareholdersDaily/tariffsDaily/whistleblowersDaily in
      institutionsDaily; tariff at contract completion; exit shock at
      relocation; investors/inspectors in bribeOfficials; new favours
      shareholder-vote, tariff-exemption, silence-whistleblower
- [x] GUI + text parity: /npc shares|tariff|whistle + BribeHub panels;
      politics panel lines
- [x] Config keys (institutions: wave-3 block; Companies governance
      block) + SPEC §92 + version bumps, trees identical except
      plugin.yml version
- [x] Full suites both trees both plugins, exact surefire counts;
      stage jars + SHA256SUMS.txt here
- [x] Deploy empty-window law per server (fresh count same chain,
      abort if occupied), .bak-pre1555 + .bak-pre1321, chown
      1000:1000 chmod 644, hash-verify before mv, Done( after restart,
      SEVERE 0, version readback (NPCs + Companies)
- [x] Completion marker + local commits, no pushes

## Status
Phase: COMPLETE 2026-12-10. All units built, tested, deployed both
servers. §§13-21 of the design brief are BUILT; remaining named
limitations only (below).

## Evidence
- Suites (full, surefire): NPCs vanilla 1352/1352 (1336 + 16 new:
  ShareholderMathTest 6, TariffMathTest 5, WhistleblowerMathTest 5),
  NPCs hybrid 1352/1352; Companies vanilla 311/311, hybrid 311/311
  (GovernanceMathTest 5 new). Failures/errors/skipped 0 everywhere.
- Jars + SHA256 (SHA256SUMS.txt in this dir):
  ArgutusNpcs-1.5.55.jar 5fd379f05aaa0d512062bbaa724df8abf1b4827dcac6992003b3cec1500c7fb4
  ArgutusNpcs-1.5.55-hybrid1.jar 21bfcdd02c55a43a4b034dd80cad5dc8f8ff68e2d908701cbad7eef6ae43c1c4
  ArgutusCompanies-1.3.21.jar 7095ad6152baef442ed449d8bfad727adc2393115c9ce30e8dfb5a6dac2a00a3
  ArgutusCompanies-1.3.21-hybrid1.jar 706850b5163b4eddc37cbffc5be1bf28c54125a3dde00481ffb64695f553b57d
  Uploaded hashes verified on ThinkPad and again as .new in each
  plugins dir before mv.
- Deploy vanilla (minecraft-vanilla): fresh count 0 in restart chain,
  backups ArgutusNpcs.jar.bak-pre1555 + ArgutusCompanies.jar.bak-pre1321,
  chown 1000:1000 chmod 644, restart 2026-12-10 11:46:28 EST; current
  log first line 11:46:48, Enabling ArgutusCompanies v1.3.21 +
  ArgutusNpcs v1.5.55 at 11:47:09, Done (40.228s) 11:47:27, SEVERE 0,
  rcon version readback 1.5.55 / 1.3.21, 0 players after. (One aborted
  pre-step: sha256sum without sudo on root-owned .new failed before any
  mv/restart; state verified, then completed.)
- Deploy hybrid (minecraft-hybrid): fresh count 0 in restart chain,
  same backups/chown/chmod, restart 2026-12-10 11:48:22 EST; log first
  line 16:48:29 UTC, Enabling v1.3.21-hybrid1 + v1.5.55-hybrid1
  16:49:18 UTC, Done (47.754s) 16:49:21 UTC, SEVERE 0, rcon readback
  1.5.55-hybrid1 / 1.3.21-hybrid1, 0 players after.

## New config defaults (every one)
NPCs institutions: shareholder-vote-days 3, shareholder-quorum-share
0.25, shareholder-large-holder-share 0.05, shareholder-dividend-max-move
0.05, shareholder-propose-chance 0.2, shareholder-raid-chance 0.3,
shareholder-raid-treasury-threshold 15000, shareholder-raid-reserve
2000, shareholder-raid-percent-cap 0.10, shareholder-raid-flat-cap
5000, shareholder-raid-cooldown-days 2, shareholder-pill-trigger-share
0.20 (documented; math default), shareholder-pill-dilution 0.5,
shareholder-pill-cooldown-days 30, shareholder-merger-treasury-share
0.5, tariff-ballot-cooldown-days 30, tariff-exemption-season-days 90,
tariff-daily-levy-share 0.01, tariff-daily-levy-cap 200,
tariff-smuggle-share 0.5, tariff-smuggle-fine-multiplier 3,
tariff-smuggle-fine-cap 5000, tariff-party-campaign-chance 0.2,
tariff-exit-threshold 0.25, tariff-exit-chance 0.1, whistle-spawn-chance
0.3, whistle-false-share 0.15, whistle-max-pending 3,
whistle-resolve-days 2, whistle-silence-cap 5000, whistle-publish-share
0.4, whistle-report-share 0.35, exit-shock-points 1.0, exit-shock-cap
2.0. Bribe favour base prices: shareholder-vote 650, tariff-exemption
600, silence-whistleblower 800. Companies stock-market.governance:
collective-private-cap-percent 25, golden-share-strategic-industries
"miner,banking,hunter", poison-pill-max-dilution-percent 50.
No locked numbers changed.

## Limitations / remainders (honest)
- Exit sympathy shock: CLOSED (relocation rail + tariff exit).
- Church tithe source: REMAINS — Faith has no temple income book
  (checked); tithe draws host faction treasury; needs Faith-side ledger.
- Guild quality in Companies board pricing: REMAINS (no seam);
  NPCs-side completion bonus stands.
- Merger: subsidiary keeps claims/crew; parent link + treasury share
  only, no claim teleport.
- Whistleblower spawn rails implemented: active bribes (corruption) +
  non-profit fraud scandals. Insurance-fraud / gov-tool-abuse spawn
  sources named in design were NOT wired as separate spawners (kinds
  and resolution rails cover abuse/fraud once spawned) — remainder.
- Tariff daily levy proxy targets foreign player firms hosted in the
  faction; foreign NPC firms pay at NPC-mediated contract completion.
- Golden-share strategic list: NPCs scan uses miner/banking/hunter
  (Companies default); if Companies config list changes, NPCs scan does
  not follow it (veto itself reads Companies config).
- Design brief §§13-21: nothing unbuilt. Above are the only remainders.

COMPLETION MARKER: Wave 3 complete — NPCs 1.5.55 + Companies 1.3.21
live both servers, SEVERE 0. Local commits only, no pushes.
