# Checkpoint — NPCs 1.5.53: Institutions Wave 1 (§13 press, §14 unions/guilds, §15 parties)

Order: Tyler 2026-12-10 "start it all" — build ALL remaining institutions
(COMPANY-INFLUENCE-DESIGN.md §§13-21) in sequenced waves. This wave = §13-15
only. Live baseline: NPCs 1.5.52 both servers, Companies 1.3.20, Zephyr
Mining Partners re-chartered ACTIVE (staged-1551/1552 checkpoints).
Version: 1.5.53 / 1.5.53-hybrid1. SPEC §90. Trees in sync (diff =
plugin.yml version only). Local commit only, NO pushes.

## Design (reuse existing rails, no hard deps)
- §13 Press: TownStore press-outlets book {id,name,kind company|state|
  church|underground,faction-id,owner-id,owner-name,editor-id,editor-name,
  editor-trait,reach,credibility,treasury,state,censored,buried,founded-day}.
  Auto-found: state gazette / workers' paper (Collective) / approved
  bulletin (Theocracy, church arm) per faction; company paper for rich
  companies; underground pamphlet under Fascist/Junta/Theocracy censorship
  pressure; church bulletin per church charity arm. Named editors are
  private officials: added to bribeOfficials (§9 rails, bribable); buyable
  via /npc press buy (company treasury -> outlet, editor retained).
  Amplification: pressAmplify(faction, kind, baseDelta, ownerId) scales
  scandal legitimacy cost, lobbying/support sympathy, relief legitimacy,
  gov-act legitimacy by reach x credibility of publishing outlets; own
  paper buries (reduced effect, buried counter -> credibility cost when
  espionage DOCUMENTS peek proves it), rival paper doubles (capped).
  Censorship by gov type: Republic cannot censor; Fascist/Junta/Theocracy
  censor act (legitimacy cost, underground credibility gain); Oligarchy
  buys editors (NPC act); Anarchist none possible. Advertising: company
  spend -> outlet treasury, honour/influence sympathy tick, named editor.
- §14 Unions/guilds: extend §57 locals (IndustryData map gains leader-id/
  leader-name/treasury-view= fund, wage-floor-pct, endorsement,
  apprentices, quality-mark, entry-fee, lockout-until, underground).
  Named leader chosen from members at formation/backfill; leader is a
  private official in bribeOfficials. Daily: wage bargaining (leader
  demands floor raise when arrears/contentment low; employer accepts via
  premium/floor or refuses -> arrears/strike theater), coordinated strike
  (same-industry locals in faction strike together), referendum
  endorsement (sympathy tick toward endorsed gov / ballot bloc note),
  guild craft monopoly (entry fee to fund, apprenticeship skill growth,
  quality mark -> contract-preference ledger flag read in panel),
  per-gov treatment from LaborUnionMath matrix + underground organizing
  under Fascist/Junta ban (dread), company counterplay (raise wages via
  settle, bribe leader §9, lockout act, relocate existing), government
  counterplay via §7-style leader acts (recognize/restrict/ban/absorb).
- §15 Parties: TownStore political-parties book {id,name,faction-id,
  platform-gov,leader-id,leader-name,treasury,membership,state
  ACTIVE|BANNED|ABSORBED|SPLIT,founded-day,candidate,donations,scandals}.
  Movement >= threshold share formalizes (named leader from citizens);
  player-founded via /npc party found <gov> <name...>. Donations
  (player Vault / company treasury, named, honour-or-scandal by gov),
  candidates named for elections, referendum campaign spend (treasury ->
  sympathy toward platform, spend-vs-spend capped), press publishing
  (party paper via §13 outlet kind party? -> company-kind outlet owned by
  party, or publish act amplifying through existing outlets), ban
  (Fascist/Junta/Theocracy), absorb (Collective), buy (Oligarchy),
  split on scandal (treasury/membership halved, splinter party).
  Lobbying may target a party: influence book target-party; daily lobby
  spend slice routes to party treasury (cheaper sympathy, party may
  pocket: leader corruption roll §9). Party power measure like §7.
- Fold-in limits: (a) espionage bribe-ledger peek — DOCUMENTS report in a
  faction with active bribes names payer/official/favour band + proves
  press burial (credibility cost); discovery chance gets espionage
  attention when foreign agent resident. (b) climate preference reads
  live Companies config overrides reflectively (ArgutusCompanies plugin
  config climate.* keys if present, else SPEC defaults) — report exact
  keys found/used. NOT this wave: six ledger-only bribe favours,
  non-profit staff/claims (remain named limitations).

## Units / gates
- [x] logic/PressMath + tests (reach/credibility/amplification caps,
      burial/rival, censorship by gov, advertising, credibility decay)
- [x] logic/UnionGuildMath + tests (dues/treasury, bargaining, coordinated
      strike, endorsement, guild monopoly/apprenticeship/quality mark,
      per-gov treatment, counterplay)
- [x] logic/PartyMath + tests (formation threshold, donations, campaign
      spend-vs-spend, ban/absorb/buy/split, power, lobby-to-party pocket)
- [x] TownStore books press-outlets + political-parties (additive);
      union local fields additive
- [x] Daily beat institutionsDaily wired after companyInfluenceDaily
      sub-beats; amplification hooks at scandal/lobby/support/relief/
      gov-tool sites; editors/leaders/party leaders in bribeOfficials
- [x] Espionage ledger peek + burial proof; reflective climate overrides
- [x] GUI + text parity: /npc press|union2? (extend /union + UnionHub),
      /npc party, BribeHub panels for press/parties/unions; politics
      panel lines (influenceLines extension)
- [x] Config keys (institutions: block) + SPEC §90 + version bump both
      trees, trees identical except plugin.yml version
- [x] Full suites both trees, exact surefire counts; stage jars +
      SHA256SUMS.txt here
- [x] Deploy empty-window law per server (fresh count same chain, abort
      if occupied), .bak-pre1553, chown 1000:1000 chmod 644, hash-verify
      before mv, Done( after restart, SEVERE 0, version readback
- [x] Completion marker + local commit, no pushes

## New config defaults (all under institutions:)
enabled true; press-max-boost 1.0; press-rival-factor 2.0;
press-burial-factor 1.0; press-found-cost 500; press-min-citizens 5;
press-underground-min-citizens 8; press-company-paper-threshold 10000;
press-advertising-threshold 5000; press-advertising-chance 0.3;
press-advertising-amount 100; press-advertising-cap 0.5;
press-censorship-chance 0.2; press-editor-buy-chance 0.1;
press-reach-drift 0.1; press-credibility-decay 0.02;
union-wage-floor-cap 40; union-wage-bill-per-member 10;
union-bargain-period-days 7; union-coordinated-strike-share 0.5;
union-endorsement-cap 1.0; union-lockout-days 3; guild-entry-fee 100;
guild-quality-min-members 3; party-formation-threshold 25;
party-min-citizens 8; party-found-cost 300; party-founding-treasury 300;
party-reserve 200; party-campaign-percent 0.10; party-campaign-cap 500;
party-campaign-points 0.08; party-campaign-points-cap 1.5;
party-paper-threshold 2000; party-split-scandals 3; party-split-chance 0.5;
party-ban-chance 0.15; party-absorb-chance 0.15;
party-lobby-pocket-cap 0.4; party-pocket-expose-chance 0.1.
New bribe favours: press-burial 450, union-stand-down 600,
party-endorsement 550.

## Evidence
- Suites: vanilla 1309 tests 0 failures/errors/skipped (1283 + 26 new:
  PressMath 10, UnionGuildMath 8, PartyMath 8); hybrid 1309/0/0/0.
  Trees identical except plugin.yml version (pom paper-api differs as
  before: vanilla 26.3, hybrid 1.21.1).
- Jars staged here + SHA256SUMS.txt:
  vanilla d9d39b937ae08e6bd1236fc13754400d5f8111538fee6c56025be45bddd22b47
  hybrid  c09fb366f0107a483703440cf4f9543b1c5582f3afcb8bb102a3b92938ed6fa6
  (hash-verified again on ThinkPad /tmp and in plugins dir before mv)
- Deploy BOTH 2026-12-10, empty-window law: vanilla 0 players same
  chain, restart 11:23:19 EST, log first 11:23:38, Enabling
  ArgutusNpcs v1.5.53 11:23:58, Done (40.630s) 11:24:17, SEVERE 0;
  hybrid 0 players same chain, restart 11:25:09 EST, log first
  16:25:16 UTC, Enabling v1.5.53-hybrid1 16:26:07, Done (48.010s)
  16:26:10 UTC, SEVERE 0. Backups .bak-pre1553 both; chown
  1000:1000 chmod 644.

## Limitations closed / remaining (honest)
- CLOSED: espionage bribe-ledger peek (DOCUMENTS reports name active
  bribes + prove press burials, credibility cost; discovery gets
  espionage attention with a resident foreign agent).
- CLOSED: climate preference reads live Companies config overrides
  reflectively (climate.<gov>.{charter-required,tax-rate,
  upkeep-subsidy,contract-rate,tribute-per-claim,claim-cost-factor,
  faith-premium,crew-amp,seizures-allowed}).
- REMAINING: six ledger-only bribe favours (charter, contract-
  preference, audit-pass, referendum-timing, rival-investigated,
  relocate); non-profit staff/claims; exit sympathy shock; church
  tithe draws host faction treasury. Guild quality mark is a
  contract-preference flag/panel state, not yet read by Companies
  contract pricing (no reflective seam used). Party candidates are
  named on the book; election ballot integration is the existing
  ballot machinery, not a party-candidate ballot line.
- Institutions §§16-21 (courts, insurance, universities, shareholders,
  tariffs, whistleblowers) = later waves, not in this build.

## Status
Phase: COMPLETE — deployed both servers 2026-12-10 ~11:26 EST.
Completion marker: local commit (below), no pushes.
