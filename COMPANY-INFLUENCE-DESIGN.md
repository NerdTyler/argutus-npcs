# Company influence on government type — design brief

Tyler's order: 2026-12-10 10:35 EST, "i want that" — companies able to
influence different government types. Queued AFTER NPCs 1.5.50 (player
supremacy removal + Zephyr restore + named CEOs) verifies and deploys.
Target: NPCs 1.5.51, both trees. No mechanics in 1.5.50.

## Principle
The reverse arrow, through existing rails only. Companies do not flip
governments directly; they push the same sympathy/movement machinery
citizens already use (IdeologyPressure stages -> referendum / flip /
civil war), with money, named CEOs, and visible counterplay. Same rules
for player and NPC companies — no player privilege, no NPC handicap
(consistent with the 2026-12-10 open-competition ruling).

## 1. Climate preference (pure math, tested)
Each company computes a preferred government from the Companies climate
table economics for its industry: tax rate, upkeep subsidy, contract
rate, claim cost, seizure legality, crew amplification, charter burden.
`CompanyInfluenceMath.preferredGovernment(climateByGov, industry)` —
deterministic, config-weighted. A mining company under Fascism (10% tax,
seizures legal) prefers Oligarchy (1% tax) or Republic (unseizable);
a Junta supplier earning +25% contract rate prefers Junta. Preference
recomputes when climate config or host government changes. If the host
already IS the preference, the company is a regime supporter instead of
a lobbyist (see §3).

## 2. Lobbying (the spend)
Daily beat, per company with treasury above a reserve floor (same
reserve discipline as hire/expand — lobbying never starves payroll):
- Spend = capped slice of treasury (config: daily cap + % cap, whichever
  smaller), withdrawn from company treasury, gone (pamphlets, dinners,
  bribes, lawyers — flavour by host government).
- Effect: adds sympathy toward the preferred government in the host
  faction's IdeologyPressure book, scaled by spend with diminishing
  returns, hard-capped per company per day and as a share of total
  sympathy movement (companies bend, citizens decide).
- Visibility (named CEOs, per 2026-12-10 order): annals/politics panel
  line — "Zephyr Mining Partners (CEO Zephyr) lobbies for Oligarchy in
  Argutus" — with spend tier, not exact coin. Politics panel gains a
  company-influence section listing each lobbying company, CEO, target
  government, and pressure tier. GUI + text parity.
- Player companies: same math, opt-in toggle + target override in the
  existing company GUI/text commands (default: climate preference).
  NPC companies: automatic by preference; CEO name on every act.

## 3. Regime support (when host == preference)
Spend instead flows as donations (§71 rail, honour titles apply) and a
small stability input: supporter companies reduce coup pressure
marginally (treasury already an input; add explicit capped term) and
their sympathy spend reinforces the incumbent government against
challengers. Withholding is also a signal: a company whose preference
differs donates at the minimum or not at all, arrears/seizure-risk
consequences per §71 unchanged.

## 4. Counterplay by government type
- **Republic:** lobbying is legal and public; no risk, full visibility.
- **Oligarchy:** lobbying is the system — cheapest effective spend,
  company owners already candidacy-eligible.
- **Fascist / Junta:** lobbying against the regime accrues seizure-risk
  (reuse §71 donationRisk index); high risk + hostile preference =
  nationalization/seizure exposure per existing Companies law.
  Lobbying FOR the regime is rewarded (state contracts already do).
- **Collective:** co-op voice — spend effect halved, but every company
  gets a floor voice regardless of treasury (equalization flavour).
- **Monarchy / Feudal:** influence runs through patronage — donations
  to the crown/lord count double toward preference, open lobbying
  counts half.
- **Theocracy:** preference must pass faith alignment — a company whose
  preferred government is faith-hostile lobbies at reduced effect;
  temple donations count toward support.
- **Technocracy:** audited — spend is public, effect scales slightly
  with CEO level (certification flavour, capped like §17).
- **Warband:** tribute is influence — pay more tribute, gain sympathy
  for Warband; lobby for anything else and risk a raid/shakedown event.
- **Anarchist:** no state to influence; companies there exert no
  government pressure (and none is exerted on them).

## 5. Extremes (existing rails, gated)
- **Coup funding:** a wealthy company under a hostile regime may fund
  opposition through the existing supportFunding rail — expensive,
  named in annals if the coup fires ("the money trail points to
  <Company> (CEO <name>)"), grievance recorded against the company.
  Config-gated, default ON for NPC companies only above a treasury
  threshold; player companies opt-in explicitly.
- **Exit as pressure:** relocation (§21) already exists; a departing
  major employer posts a named annals line and a one-time sympathy
  shock toward the company's preferred government ("<Company> left
  <Faction> — citizens ask why").

## 6. Caps and anti-degeneracy
- Per-company daily sympathy cap; aggregate company share of daily
  sympathy movement capped below citizen-driven movement (config,
  default companies <= 40% of a day's sympathy delta).
- Diminishing returns on spend; treasury reserve floor before any spend.
- Sympathy decay unchanged — influence must be maintained, not bought once.
- Player factions (Tyler, 2026-12-10, refined same minute): NPC
  companies are pressure-only there, exactly like citizen movements.
  **Player companies CAN force a referendum in a player faction if the
  government type allows it** — election governments (Republic,
  Collective, Oligarchy per TownMath.SelectionMode.ELECTION) — and in
  NPC factions. Threshold: company-driven sympathy for its preferred
  government reaches PRESSURE stage with the company as a material
  contributor; then the existing REFERENDUM ballot opens (citizens +
  player members vote, standard tally, NO PLAYER PRIVILEGE). Winning
  flips the government type through the existing applyBallotResult path
  (extend its NPC-faction-only guard for this ballot origin). Non-election
  types (Fascist, Monarchy, Junta, Feudal, Theocracy, Warband,
  Technocracy, Anarchist) allow no referendum — pressure, coup funding,
  and exit are the only levers there. Cooldown per faction between
  company-forced referendums (config) so money cannot spam ballots.
- All numbers config-exposed, SPEC section added, pure-math tests for
  preference, spend scaling, caps, and per-government modifiers.

## 7. Government power over companies — limit or grow, by type
Tyler, 2026-12-10: "company power can be limited or grown by the
government based on type." The climate table is the passive layer; this
adds the ACTIVE layer — governments (NPC Director persona decisions for
NPC factions; leader GUI/text actions for player factions, same menu
where the type allows) wielding tools against or for companies in their
territory. Every act named in annals with company + CEO. Costs and
cooldowns so it is politics, not a delete button; companies respond
through §2–§5 (lobby harder, fund opposition, relocate, exit).

Per type (tools available; strength/cooldown config-exposed):
- **Fascist:** nationalize (existing Companies process), seize assets,
  cap workers/claims, ban lobbying, conscript output via state
  contracts — or grow a favoured state enterprise with subsidies and
  monopoly charter. Strongest limiter AND grower; favour is revocable.
- **Junta:** requisition contracts (+25% already), seize for the war
  effort, cap civilian industries — or grow military suppliers.
- **Monarchy:** grant/revoke monopoly charters, royal patronage
  (subsidy + claim grants), dissolve by decree at legitimacy cost.
- **Feudal:** lord grants land/claims at half cost or strips tenancy;
  company power tied to the fief — secession takes its companies.
- **Republic:** law-bound — regulate via caps and taxes within fixed
  bands, antitrust breakup of an over-cap company by ballot/court,
  NO seizure, NO dissolution by decree; grow via infrastructure grants
  and contract preference open to all bidders.
- **Collective:** collectivize (convert to co-op, wage equalization),
  cap treasury accumulation above a ceiling (excess to the pool) —
  or grow co-ops with crew amplification and pooled inputs.
- **Oligarchy:** the state barely limits; it can sell charters,
  monopolies, and tax exemptions — growth for a price, limitation
  only by outbidding rivals. Company power and state power merge:
  a company over a treasury threshold gains a council seat voice
  (named CEO in politics panel, sympathy weight).
- **Technocracy:** audit and certify — companies failing audit are
  capped/fined, passing companies gain efficiency and contract
  preference; power grows with CEO/workforce skill.
- **Theocracy:** tithe, bless (faith premium, approved-goods monopoly)
  or declare unapproved — trade ban in temple territory, seizure of
  heretical goods.
- **Warband:** tribute or raid — limit by shakedown, grow by loot-share
  protection contract.
- **Anarchist:** no state tools at all; company power limited only by
  rivals, citizens, and exit. The control group.

Mechanics reuse: ClimateTable (passive), §71 donationRisk/seizure index,
Companies nationalization/seizure law, Director persona decision cycle
for NPC governments, existing leader GUI for player governments
(GUI + text parity). Company "power" is measured for thresholds:
treasury + workers + claims + contract volume (pure math, tested) —
governments react when a company crosses power bands relative to
faction treasury, which is also what makes §2 lobbying credible.
Anti-degeneracy: act cooldowns, legitimacy/treasury costs to the
government, annals visibility, company counterplay always available
(lobby, coup-fund, relocate, exit, referendum where type allows).

## 8. Republic corporate-involvement policy (Tyler, 2026-12-10)
"Republics can allow companies to be involved in government or not."
A Republic faction carries a corporate-involvement policy toggle:
- **ALLOWED (default):** lobbying legal and public (§4), player
  companies may force referendums (§6), company influence shown in the
  politics panel, donations honoured (§71).
- **BARRED:** companies are shut out of government — no lobbying effect
  (spend refused at the rail, not confiscated), no company-forced
  referendum, no council voice; companies remain licensed firms under
  fixed law, protected from seizure exactly as before. Barring is
  exclusion from politics, not expropriation.
- **Who sets it:** the policy itself is law — changed by REFERENDUM
  ballot (citizens + player members) in player and NPC Republics alike;
  a leader may propose the ballot, not decree the outcome. Cooldown
  between policy ballots. NPC Republic Director persona may propose
  barring when company influence pressure is high, or allowing when
  companies are regime supporters — named in annals either way.
- **Consequences:** barring a previously-involved company sector is a
  named political act — affected companies gain sympathy grievance
  toward their preferred government and may relocate/exit (§5);
  allowing after a ban invites lobbying back at full effect. Other
  government types have their involvement fixed by type (§4/§7);
  only Republics choose, which is the point of a republic.

## 9. Corruption and bribes (Tyler, 2026-12-10)
"Allow corruption and bribes." The shadow rail beside legal lobbying:
a company pays a named official — faction leader, mayor, council member,
Director persona seat, or a rival CEO — for a specific favour. Money
moves treasury -> official's purse (never spawned, never vanishing);
the favour is real, the risk is real, and getting caught is a story.

**Favours buyable** (each priced by value + official's susceptibility):
charter/monopoly grant or renewal, cap exemption (workers/claims),
contract preference, audit passed, tax assessment softened, seizure
called off, donation arrears forgiven, policy ballot proposed (Republic
corporate-involvement toggle, §8), referendum timing, rival company
investigated/harassed, nationalization delayed. A bribe buys a decision,
not a government type — type change still runs through §2/§6 rails,
bribes only grease them.

**Susceptibility:** official persona/trait-driven — MISER officials are
cheap, principled personas refuse (and may report), dread/legitimacy
context matters. Player officials: offer arrives as a real choice
(accept/decline/report) in GUI + text; accepting is the player's act
with the player's consequences. NPC CEOs can be bribed too — to stop
lobbying, drop a contract, relocate, or sell cheap.

**Exposure:** every bribe rolls discovery daily while its favour is
active — espionage (existing Companies system) raises discovery,
journalists/citizen requests surface rumours, a refused official may
report immediately. Discovery = scandal: annals naming company, CEO,
official, and favour ("Zephyr Mining Partners (CEO Zephyr) bribed
<official> for a monopoly charter — exposed"); legitimacy/dread hit to
the government, seizure-risk and grievance to the company, Justice
system crime record for the official (and player CEO if applicable),
favour revoked where revocable. Repeat offenders escalate: fines,
charter revocation, exile/banishment rails where they exist.

**By government type:** Oligarchy — bribes are Tuesday, low scandal,
high prices. Republic — illegal, highest scandal, barred-involvement
Republics (§8) punish hardest. Fascist/Junta — bribing the regime is
tribute by another name until it embarrasses the state, then purge.
Monarchy/Feudal — patronage gifts shade into bribes; discovery is a
court scandal, legitimacy cost. Collective — bribe must buy the
collective, so it is either a donation (§71, legal) or embezzlement
when caught. Theocracy — simony: faith premium lost, temple scandal.
Technocracy — audit trail makes discovery likeliest; bribes buy
certification until the audit catches both. Warband — tribute is
already the bribe; extra buys protection. Anarchist — no officials,
no bribes; direct deals between companies only.

**Player companies:** opt-in per bribe, explicit confirmation naming
official, favour, price, and exposure risk — never automatic, never
from the daily director cycle without the player's standing order
(config-gated standing authorization with a spend cap). NPC companies:
Director decision when a favour is worth more than legal lobbying,
capped like §2 spend, CEO named on exposure.

**Anti-degeneracy:** bribe prices scale with favour value and company
power (§7 measure); discovery chance rises with size/frequency;
scandal memory decays slowly; no bribe directly flips government type,
wins a referendum, or deletes a rival — it buys decisions inside the
existing systems, and every system can bite back.

**Private officials bribe too** (Tyler, 2026-12-10): initiation is not
company-only. Private officials — company officers below CEO, faction
officers, guild/shop masters, temple priests, mercenary captains,
bankers, town notables — may attempt bribes from their own purse (or,
for company officers, company treasury within their authority) toward
their own ends: a captain bribes for a contract or to dodge a levy, a
priest for temple favour or to bury a scandal, an officer for
promotion, a banker for a charter, a rival officer to sabotage a
competitor's audit. Same susceptibility, discovery, and scandal rails;
offers to players arrive through `/bribe offers` with the private
official named, and a private official caught bribing takes the
personal consequences (Justice record, seat/standing loss) while their
company/faction takes the grievance. NPC private officials decide via
persona + purse + motive on the daily beat, capped frequency so the
world is corrupt, not farcical.

**The `/bribe` command** (Tyler, 2026-12-10; GUI + text parity,
both-controls rule — `/bribe` alone opens the chest GUI):
- `/bribe` — GUI: pick official -> pick favour -> price + exposure risk
  shown -> confirm. Controller-navigable like every house GUI.
- `/bribe officials` — named officials in your faction/territory with
  seat and a susceptibility hint (rumour-tier, not exact math:
  "known to take gifts" / "incorruptible, probably").
- `/bribe <official> <favour> [amount]` — offer; amount defaults to the
  asking price, underpaying risks refusal + report. Confirmation line
  names official, favour, price, risk before coin moves.
- `/bribe favours` — favour catalogue with base prices for your
  company/faction context.
- `/bribe offers` — incoming offers to you as an official/CEO;
  `/bribe accept|decline|report <id>` answers them.
- `/bribe ledger` — your company's active favours, bribes paid,
  scandals on record (your eyes only; espionage can steal a look).
Text and GUI drive the same underlying act; no GUI-only or text-only path.

## 10. Legitimacy interlock (Tyler, 2026-12-10)
"Tie it into legitimacy too." Crown legitimacy (existing score; <35
already raises coup pressure) becomes the master dial corruption and
company influence both read and move:
- **Exposure costs legitimacy:** a scandal (§9) drops the host
  government's legitimacy scaled by favour size and official rank;
  repeated scandals compound. A government that purges/prosecutes its
  own caught official recovers part of the loss; covering up (when the
  leader is the bribed official) risks a larger drop on later discovery.
- **Clean acts restore it:** an official reporting a bribe, a Republic
  barring corporate involvement by honest ballot (§8), a Technocracy
  audit passed clean, a company donating openly instead of bribing —
  small legitimacy gains, capped daily so virtue cannot be farmed.
- **Legitimacy prices corruption:** high legitimacy = officials are
  expensive and discovery is likelier (institutions work); low
  legitimacy = cheap officials, slow discovery, but every scandal
  pushes toward the coup/referendum thresholds that already read the
  score. Corruption is easiest exactly when the state can least
  afford it — the death spiral is the design.
- **Legitimacy gates government tools (§7):** limiting/growing company
  power costs legitimacy when it looks arbitrary (seizure, dissolution,
  monopoly grant to a donor); law-bound tools in a Republic cost none
  when procedure is followed, and a bribed procedure costs double on
  exposure.
- **Legitimacy vs company influence (§2):** lobbying against a
  high-legitimacy government moves sympathy slower (citizens trust the
  state); against a low-legitimacy one, company money finds an audience
  already convinced. Regime-support spend (§3) from companies props
  legitimacy slightly — bought stability, visible in the panel as such.
- **Visibility:** politics panel shows legitimacy with its recent
  movers named (scandals, purges, clean audits, company support) —
  players can read WHY a state is rotting or recovering, and who
  paid for it.

## 11. Non-profits (Tyler, 2026-12-10: "Yes — add non-profits to the build")
Charter type beside companies: a mission instead of an industry —
relief kitchen, orphanage, hospital fund, veterans' aid, temple
charity, mutual-aid society, scholarship fund. Takes donations (§71
rail), holds treasury, hires staff, owns claims; **cannot distribute
profit** — no dividends, no CEO extraction; spend must be mission
output (food distributed, citizens healed/housed, stipends) or wages.
- **Mission-spend ratio** enforced (mission vs overhead, config bands);
  surplus above ceiling must be spent on mission or the charter is
  reviewed. Extraction/faked mission spend = fraud (Justice record,
  scandal rails §9, charter revocation).
- **Legitimacy/sympathy engine (§10):** verified mission output raises
  host legitimacy and citizen satisfaction; sympathy bends toward the
  government/faith that charters and protects it. Donation honour only
  for verified output, not coin parked.
- **Corruption vector:** bribe laundering as "donations," salary
  extraction, fake output — discovery via audit/espionage, scandal
  naming org + director. Companies may fund non-profits for honour
  instead of lobbying; the honour is real only if the soup is.
- **By government type:** Collective/Theocracy grow them natively;
  Republic charters tax-free under law (barred-involvement Republics,
  §8, still allow non-profits — charity is not corporate involvement,
  unless it lobbies, then it is); Fascist absorbs into state welfare
  or bans independent ones; Junta tolerates veterans' aid, suspects
  the rest; Oligarchy uses them as reputation laundry (audit teeth
  matter); Monarchy/Feudal patronage charities; Technocracy audits
  output metrics; Warband loot-share widows' fund; Anarchist mutual
  aid is the only welfare there is.
- **Founding:** players found for honour/faith/cover; NPC citizens
  found when towns suffer (famine, war widows, plague) — named
  director, same visibility rules as CEOs. Caps like companies
  (per faction, server-wide, config). Non-profits do not lobby or
  force referendums as organizations; their directors as private
  officials (§9) still can — and getting caught costs the mission.

## 12. Church non-profits (Tyler, 2026-12-10)
"Make churches have an associated nonprofit?" Yes: every established
church/temple (ArgutusFaith religion with a held temple) charters an
associated non-profit — its charity arm — automatically, named from
the faith ("<Religion> Relief", "<Temple> Kitchen", flavour by
doctrine), directed by its priest or a named lay director.
- **Funding:** a tithe slice of temple income/donations flows to the
  charity arm (config %), plus direct donations (§71) and company
  sponsorship. The church treasury and charity treasury are separate
  books — moving coin between them outside the tithe slice is exactly
  the extraction/fraud the §11 ratio audit catches.
- **Mission output** is faith-flavoured relief: food, healing,
  shelter, burial of the dead, orphan care — verified output raises
  legitimacy (§10) and bends sympathy toward the faith and its host
  government; a church feeding a starving town is the strongest
  sympathy actor in the system, and everyone knows it.
- **Politics:** the charity arm does not lobby (§11), but its director
  as private official can (§9) — a priest bribing with alms money is
  simony with a named scandal. Governments court, absorb, tax, or ban
  church charities by type (§11 table); a Fascist state banning the
  temple kitchen while citizens starve is a legitimacy own-goal the
  annals will name. Rival faiths compete in relief — two kitchens,
  one town, sympathy to whoever's soup is real.
- **Vampire/dark faiths** get the same structure with their own
  flavour (blood tithe relief, night shelter) — mission output is
  mission output; the audit does not judge theology, only ratios.
  Founder-vampire gates (Faith §F14) unchanged.
- **Lifecycle:** founded with the temple's establishment (or backfilled
  for existing temples at 1.5.51 first run), dissolved if the temple
  falls — remaining treasury to mission output or the host faction's
  relief pool, never to the priest's purse. Caps: one per temple,
  exempt from the §11 per-faction non-profit cap (they are the
  baseline welfare layer, not competitors for charter slots).

## Open rulings for Tyler (defaults above if silent)
1. Player factions: **RULED 2026-12-10, refined same minute** — NPC
   companies pressure-only in player factions; **player companies can
   force a referendum in player factions if the government type allows
   it (election governments), or in NPC factions.** See §6.
2. Coup funding default ON for rich NPC companies, or opt-in only?
3. Aggregate company sympathy cap 40% — higher (money talks) or lower?

## 13. Press (Tyler, 2026-12-10: "Add all of them")
Named editors, outlets as organizations: company-owned papers, state
gazettes, church bulletins, underground pamphlets. An outlet has reach
(readers by faction), credibility, owner, editor (private official,
§9 — bribable, buyable). Scandals (§9), lobbying (§2), relief (§11/12)
and government acts (§7) publish through outlets: reach x credibility
scales sympathy/legitimacy effect; a scandal in a rival-owned paper
hits twice, in your own paper it is buried (credibility cost if
espionage proves the burial). Governments by type: Republic cannot
censor (barred-involvement Republics still cannot — press is not
corporate involvement unless company-owned, then §8 applies); Fascist/
Junta state gazette + censorship acts (legitimacy cost, underground
pamphlets gain credibility); Oligarchy buys editors; Collective
workers' paper; Theocracy approved bulletins, heretical pamphlets as
crime; Anarchist pamphlet wars, no censorship possible. Advertising:
companies pay outlets, another honour/influence spend with named
editor. Pure math: reach, credibility decay/recovery, scandal
amplification caps.

## 14. Unions and guilds
Citizen institutions with named leaders, dues, treasury.
**Unions:** organize a company's crew or an industry in a faction;
bargain wage floor/conditions, coordinate strikes (existing strike
theater gains an organizer), endorse in referendums/elections,
receive company/government bribes (§9 — union leader as private
official) or fight them. **Guilds:** craft monopoly, apprenticeship
(skill growth), quality mark (contract preference), entry fees.
By type: Collective absorbs unions into the state (voice without
independence); Fascist/Junta ban independent unions (underground
organizing, dread); Republic protects or restricts by ballot;
Oligarchy bribes leaders; Feudal guilds are chartered by the lord;
Anarchist syndicates are the closest thing to government. Company
counterplay: raise wages, bribe leader, lockout, relocate, automate
hire mix. Government counterplay §7 tools apply to unions as
organizations.

## 15. Political parties
An ideology movement over sympathy threshold formalizes: named
leader, treasury, platform government type, membership. Parties
receive company/private donations (named, honour or scandal by type),
run candidates in elections, campaign in referendums (spend vs spend,
§6), publish via press (§13), can be banned (Fascist/Junta/Theocracy
heresy), absorbed (Collective), bought (Oligarchy), or split on
scandal. Lobbying (§2) may target a party instead of raw sympathy —
cheaper, but the party may spend it on its own agenda or pocket it
(leader corruption §9). Player-founded parties allowed; NPC parties
emerge from movements. Party power measure like §7 company power.

## 16. Courts and judges
Named judges inside Justice: cases from crimes, fraud (§11), bribery
exposure (§9), contract disputes, antitrust (§7 Republic). Judge
persona susceptibility (§9 — bribe a judge, price by legitimacy §10),
precedent: rulings bind similar cases for a season (config), appeal
to a higher seat where type allows. Republic judicial independence:
government cannot remove judges, legitimacy cost to try; Fascist/
Junta courts are regime instruments (fast, predictable, low
credibility); Monarchy royal justice; Feudal lord's court; Theocracy
temple court for faith crimes; Collective people's tribunal;
Technocracy evidence-weighted; Oligarchy justice is a market;
Warband/Anarchist: arbitration by strength/reputation only.

## 17. Insurance mutuals
Non-profit variant (§11 charter): premiums from companies/citizens,
payouts on death, war damage, disaster, company collapse (wage
arrears covered). Mutual pool solvency math (pure, tested): premiums
vs risk by faction danger; insolvency scandal, fraud (fake claims,
director extraction §11 rails), government backstop by type
(Republic regulates reserves, Fascist state insurer, Collective
universal pool, Anarchist mutual aid only). Insured companies take
bigger risks — lobbying/coup funding exposure priced into premiums.

## 18. Universities
Named rector, faculty, students; skill growth for enrolled citizens/
workers, research outputs (efficiency, audit quality, press
credibility), ideology incubation (sympathy drift toward platform
types by faculty leaning). Funding: tuition, donations, state grant
by type — Technocracy's power base, Theocracy seminary variant,
Fascist state academy (loyalty curriculum), Republic independent
charter, Oligarchy endowed chairs (donor influence named), Collective
workers' education. Students as movement fuel: campus unrest events
feed §15 parties. Bribing admissions/grades = §9 private-official rail.

## 19. Shareholder power
Shares already exist; activate governance: shareholder votes on CEO
removal, merger, charter change; hostile takeover (buy controlling
stake, named acquirer, defence by poison-pill charter clause where
law allows); dividends vs reinvestment pressure from large holders;
NPC investors as private officials (§9). Player companies fully
exposed — a rival can buy your company out from under you; Republic
law governs disclosure, Oligarchy is a raiders' market, Collective
caps private stakes, Fascist state golden share in strategic firms.

## 20. Tariffs and embargoes
Faction trade policy as government tool (§7 extension): tariff rate
on foreign company contracts/goods by origin faction/industry,
embargo (full ban), preferential rates for allies. Revenue to faction
treasury; smuggling as crime (Justice, bribed inspectors §9);
companies relocate or lobby (§2) against tariffs, parties (§15)
campaign on them, press (§13) amplifies price pain. Warband tribute
and Feudal tolls are the primitive forms; Republic sets tariffs by
ballot/law band, Oligarchy sells exemptions.

## 21. Whistleblowers
A named citizen/official with evidence of corruption (§9), fraud
(§11/12), or abuse: choices — publish via press (§13), report to
court/government (§16), sell silence back to the culprit (extortion,
itself a crime), or be silenced (bribe, exile, worse — each with
discovery rolls). Protection by type: Republic whistleblower
protection law (legitimacy gain), Fascist/Junta whistleblower as
traitor, Collective hero, Theocracy confessor seal, Oligarchy price
on their head. Evidence quality scales scandal size; false
whistleblowers exist (credibility, defamation case §16).

## Sequencing (scope honesty)
1.5.50 supremacy removal + Zephyr + named CEOs. 1.5.51 core influence
(§1-§12). 1.5.52+ institutions (§13-§21) in waves — press, unions/
guilds, parties first (they amplify the core), then courts, insurance,
universities, shareholders, tariffs, whistleblowers. Builder
checkpoints each wave; nothing silently dropped, remainders named
with version targets.
