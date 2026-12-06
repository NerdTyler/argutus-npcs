# ArgutusFaith — SPEC (Phase 10, spec-level)

A FOURTH stack addon: religion for the Argutus world. Same
architecture law as ArgutusNPCs — a **separate jar**, softdepend on
ArgutusFactions (plus NPCs / Companies / Core integrations when
present), graceful degradation when any of them is absent, GUI-first
management, every number a config key. Spec-level for now (post-1.0
roadmap, Phase 10); the pure-logic foundation (`FaithMath`) ships
with the ArgutusNPCs 1.0.0 tree and is unit-tested. Distribution:
its own repo (`argutus-faith`) at Tyler's word; until then this spec
lives in the argutus-npcs repo and is flagged spec-only in the
README roadmap.

## F1. Religions as objects

A religion has: a **name** (founder-chosen), a **founder** (a
player, an NPC citizen prophet, or seeded), **two tenets** chosen
from the tenet list — Undeath, Harvest, War, Wealth, Knowledge,
Sea, Sun, Darkness, Craft, Death — each carrying small capped
mechanical flavors in the house discipline (nothing uncapped,
nothing that prints money), a **stance** (proselytizing vs insular
— spread behavior), and a **holy text name** (flavor).

- **Seeded world religions**: at install, a config list of a
  handful of religions with distinct tenet pairs exists so the map
  is never faith-empty on day one.
- **Founding**: players may found a new religion at a tier-2+
  temple for a founding cost (config, burned or treasury-routed
  per config).
- **NPC prophets**: a rare citizen event (config, target ~1 per
  server per month) — a citizen becomes a PROPHET, founds a faith
  or a HERESY of an existing one, and their following starts among
  nearby citizens. A named server event: gazette + bridge theater.

## F2. Citizen faith (the ArgutusNPCs integration)

Every NPC citizen gains a **FAITH field** (religion id or none).
Faith drifts and converts through:

- **Temple presence** — citizens in a claim with a temple slowly
  convert toward the temple's faith.
- **PRIEST citizens** — a new service-desk role in ArgutusNPCs:
  staffs a temple, converts faster in a radius, performs funerals.
  A priest present reduces the funeral cost in the death-purse
  waterfall (SPEC §4.6.1) and the temple receives the Theocracy
  tithe properly where applicable.
- **Missionaries** — proselytizing faiths send missionary citizens
  along roads, caravans and transit: religion rides the transport
  network (§24.6) exactly like ideology (§26).
- **Household drift** — citizens drift toward the faith of their
  household/crew over time.
- **State pressure** — §F4 below.

Faith affects: **morale** (citizens of the ruler's faith strike
slower; persecuted faiths strike faster and migrate toward
co-religionist factions — a new input to migration destination
scoring, §22), **citizen requests** (build a shrine, hold a holy-day
observance — §24.3), and **barks** (§24.2).

## F3. Buildings — and the anti-duplication rule

Shrine → temple → cathedral tiers join the town-planner building
set (§9), with per-religion styling accents; a Theocracy's temple
IS its signature building.

**ANTI-DUPLICATION RULE (explicit):** the existing Factions ALTAR
mechanic is the foundation. ArgutusFaith EXTENDS the altar/temple
system — it does not duplicate it. Factions' altar buffs and the
Holy Homeland radius live where they live today; Faith adds faith
identity, membership and spread on top. Hook points: the altar's
claim/radius queries, the temple building records in the town
planner, and the Factions composition snapshot job (shared cadence,
§F4).

## F4. Government integration

**State religion**: any faction may adopt one (leader decision;
director decision in NPC factions). Effects scale by government:

- **Theocracy** — the state religion is LAW: its temple is the seat
  of government; non-adherents are second-class (the honorary-
  citizen pattern from ethnostates: no priest desks, higher
  effective tax). The **Cursed Theocracy** is a dark-tenet religion
  in this seat, using the existing inverted rules.
- **Monarchy** — crown faith: coronation flavor, moderate bonuses.
- **Fascist** — state church, OR state supremacy over churches: the
  state may SUBORDINATE a religion — its priests become state
  appointees and faith drift is steered by the state.
- **Collective** — a state-atheism option (temples convert to
  halls; faiths suppressed — drift down, grievance up among
  believers) OR free faith.
- **Republic** — religious freedom by default: no state-faith
  bonuses, no faith friction, all faiths may build.
- **Oligarchy** — faiths as chartered institutions: temples pay
  charter fees; Wealth-tenet faiths thrive.
- **Junta** — chaplaincy: War/Warlike tenets blessed by the regime,
  others tolerated.
- **Feudal** — the lord's faith per fief: different fiefs,
  different faiths — a patchwork realm with liege-faith pressure.
- **Warband** — trophy faith: conquered temples are rededicated —
  conversion by conquest events.
- **Anarchist** — wild faith: no state anything; prophets flourish,
  schisms are constant.

**Religious composition** mirrors the racial composition math
(weekly snapshots): **HOLY STATE** (90%+ one faith) — full
temple/altar synergy in own land + faith cohesion · **DOMINANT**
(75–89%) — half · **FREE FAITH** (no faith above 40%) — friction
low under Republic/tolerant governments, schism risk low, pilgrim
trade up.

**Government × faith synergies** (same style as Factions
synergies): **Holy Homeland** (already in Factions — cross-ref,
not re-implemented) · **Cursed Theocracy** (already in Factions —
cross-ref) · **Merchant Church** — Oligarchy + a Wealth-tenet state
faith: temple charter income ×2 · **Harvest Communion** —
Collective + a Harvest-tenet faith: communal food efficiency up ·
**Death Sanctified** — any government + an Undeath-tenet faith
adopted by an undead ethnostate: funeral costs waived, and the
estate temple share counts as the estate state share in the death
waterfall (§4.6.1) — Tyler's build, named plainly.

**Heresy + schism**: a faith above a size threshold with internal
tension (prophet events, an ideological government change, foreign
missionary success) may SCHISM — a heresy branch (name = parent +
epithet) that the parent calls heresy: co-existence friction,
temple contests, and in NPC factions a faith schism is a civil-war
fault line (plugged into the §25.9 split factors). Religions may
also MERGE / syncretize, rarely, by director/leader agreement (two
faiths with a shared tenet + allied host factions).

**Holy war**: a faith-based war justification in Factions
diplomacy — declaring on a faction holding your faith's holy site,
or persecuting your co-religionists (an atrocity against citizens
OF YOUR FAITH counts double grievance), is cheaper; crusade-style
calls let co-religionist factions (including NPC factions) join as
allies at a discount (ties to the §25.9 alliance system). This is
now a formal WAR TYPE with its own casus belli, goals and peace
terms — see **§F11**.

## F5. Faith × ideology

Two axes, interacting: ideology = government sympathy (§26), faith
= religion. A Theocracy pushes both as one package; secular
ideologies (Collective state atheism) push faith DOWN; a citizen
can be ideologically loyal but religiously heretic — friction the
director must manage. The math stays two separate distributions
sharing susceptibility inputs (misery radicalizes both).

## F6. Players

Affiliation is voluntary and self-declared: a **/faith panel**
(join/leave a faith, see tenets, temple directory). Player benefits
are the same capped homeland/temple effects Factions already
grants — **NO new player power**. Founding a religion is a player
prestige act with real upkeep: a faith with no temples and no
priests for X days (config) fades to a historical record in the
hall.

## F7. Death and funerals

Faith funeral rites flavor the estate waterfall (§4.6.1): a priest
present = funeral discount; the temple's faith receives the
Theocracy/temple share where applicable; faithless citizens get
the plain rite. Memorial records show the faith symbol / tenet
epithet.

## F8. Cadence, pacing, tests

Conversion is SLOW (temple drift at %/week scale), schisms are
season-scale events, prophets rare (~1/server/month target). Pure
logic (`FaithMath`, shipped + tested in the NPCs 1.0.0 tree):
religious composition bands, conversion drift composition (temple
+ priest + missionary + state pressure × susceptibility), schism
trigger scoring, synergy table integrity, funeral-cost interaction
with the waterfall. GUI: the /faith hub (religions directory, your
faith, temples, found-a-religion flow with informed confirm) plus
faith views in the /npc and /f panels (composition, state-religion
actions).

## F9. Choosing and switching the state religion (Tyler, 2026-11-27)

**Choice at founding.** Every faction, at creation, chooses its
religious settlement in the founding flow: adopt an existing
religion as state faith, declare NO state faith (a free/faithless
settlement per its government defaults), or — Theocracy only, see
below — found one. The choice is recorded as the faction's
**founding religious settlement** and displayed in /f info and the
/faith panel. Player factions choose freely at founding; NPC
faction seeds specify theirs.

**Theocracy founding privilege (Tyler's explicit rule).** A
faction founded as a THEOCRACY founds its religion as part of
faction creation: the founder designs the faith in the founding
flow (name, 2 tenets, proselytizing/insular) at **no separate
founding cost** — the normal temple-tier founding cost is waived
and the faction's first temple is its seat. Faith and faction are
born together: the founder is recorded as the faith's
founder/prophet-figure, the state faith is set automatically, and
the Cursed variant applies by tenet choice as specced (dark tenets
→ Cursed Theocracy). Non-Theocracy factions founding a religion
later use the normal temple + cost route. **Edge, specced
explicitly:** a faction that CONVERTS to Theocracy later
(government change) without a state faith gains a one-time
found-or-adopt prompt under the same privilege (cost waived).

**Switching — allowed, under conditions** (all config;
`FaithSwitchMath` coded + tested):

- **Authority by government** (mirror of its decision style):
  leader decree (Fascist/Monarchy) · decree with council (Junta) ·
  member vote (Republic/Collective) · conclave (Theocracy — a
  Theocracy switch is a REGIME event, see consequences) ·
  lord-by-lord assent (Feudal — fiefs may keep the old faith, so a
  switch can produce an instant patchwork) · tribunal review
  (Technocracy) · board charter amendment (Oligarchy) · consensus
  roll (Anarchist — mostly fails to bind anyone, flavorfully) ·
  the chief's word after a glory deed (Warband).
- **Presence condition:** the incoming faith needs a real
  foothold — ≥10% of citizens adherent OR an active temple/shrine
  of it in faction land. Waived when switching to NO state faith
  (secularization) and waived for the Theocracy founding privilege.
- **Cooldown:** minimum 30 days between state-faith changes
  (config), and **no wartime switches, period** — except
  government-change-forced ones (a flip/coup that changes the
  government drags the settlement with it).
- **Cost:** a treasury re-dedication cost scaled by temples held —
  each temple must be rededicated (real builder time to convert)
  or it stays with the old faith as a **contested temple**. Priests
  of the old faith leave their desks; they may migrate to
  co-religionist factions (wired into migration scoring as a
  priority cause).
- **Consequences** (the friction that makes switching a decision,
  not a toggle): adherents of the OLD faith take a loyalty shock —
  strike-speed up and migration-out pressure for a config period
  (the "abandoned faithful" window). If the old faith held ≥50% of
  citizens, a **LOYALIST REMNANT** movement forms (the §26 movement
  machinery defending the old faith — a schism seed and a civil-war
  fault line). Co-religionist foreign factions gain a grievance
  (you apostatized their faith); the NEW faith's factions gain a
  kindred bonus. The old faith may declare the faction's temples
  contested (a holy-war justification ingredient, §F4). A Theocracy
  switch additionally rolls the coup/legitimacy table once — the
  god changed; someone will object with a knife.
- **NPC factions:** the Director switches only when (a) the state
  faith's citizen share has fallen below a config floor (default
  <25%) AND another faith exceeds it for a sustained period
  (default 7 days), or (b) a PIOUS/REFORMER persona wins leadership
  and the presence condition is met, or (c) a civil-war settlement
  imposes it. NPC switches follow the same consequences — they are
  how faith maps actually change over a season.
- **History:** every faction's /faith view shows its religious
  settlement HISTORY (founded with X → adopted Y on date →
  secularized on date). Apostasy is remembered; memorial/hall
  records include it.

## F10. Hierarchy — who rules whom (Tyler's design lock, 2026-11-27)

The Fascist-state-religion vs Theocracy distinction is HIERARCHY,
and it is mechanical, not cosmetic (`FaithHierarchyMath` coded +
tested):

| | **Theocracy — the faith rules the state** | **Fascist — the state rules the faith** |
|---|---|---|
| Founding | **Free faith-founding at faction creation** (exclusive) | No free founding — normal cost/temple route, or adopt an existing faith |
| Priests | Sovereign priesthood; temple = seat of government | State appointees — the state replaces priest-desk citizens at will and steers drift strongly (ministry effect) |
| Tenet conflicts | The faith CONSTRAINS the ruler: tenet-compliance checks — state actions violating the tenets (a Harvest faith's state waging aggressive war in planting season; an Undeath faith's state banning undead citizens) trigger priesthood **censure**: strike pressure from the faithful + legitimacy/coup-table pressure. The god outranks the leader, mechanically | The faith CANNOT constrain the leader. Conflicting tenets are quietly "reinterpreted": a config chance per conflict for a **SCHISM** — the true believers split off as a heresy rather than bind the state |
| Switching | Conclave + legitimacy roll (§F9) | Easier: decree, shorter cooldown (config 14d vs standard 30d) — the church serves at the state's pleasure |
| Temple synergy | **Full** temple/altar synergies (Holy Homeland etc.) | **Half** the Theocracy's values — the building is a ministry office, not a seat of power |
| Holy war | Authority lives with the faith | The state faith CANNOT declare holy war on its own — only state wars with faith grievances as ingredients |
| Foreign faiths | — | Drift resistance bonus inside state-church territory (state media + church monopoly) |

**Cult of the State (Fascist unique path).** Instead of adopting a
god, a Fascist state may elevate ITSELF — the leader/nation — as
the state cult: it occupies the state-religion slot, its tenets are
fixed as **[Leader, Nation]** (a tenet pair unavailable to normal
founding), its priests flavor as commissars/celebrants, and it
carries the strongest foreign-faith resistance + strongest citizen
loyalty/strike suppression of any state faith. But: **every real
religion counts it as HERESY** — all faiths gain a standing
grievance ingredient against the cult-state, and Theocracies'
holy-war justification against it is cheaper. And **the cult dies
with the regime**: a government change away from Fascist (or a
successful coup) collapses it to a historical record instantly.

**ANTI-DILUTION RULE.** No other government gets the Theocracy's
three exclusives: (1) free faith-founding at creation, (2)
faith-over-ruler constraint, (3) full temple sovereignty synergies.
Fascist state religion is an INSTRUMENT row in the §F4 government
table — the hierarchy line ("who can overrule whom") is drawn in
the table itself.

## F11. Religious warfare — a formal WAR TYPE (Tyler, 2026-11-27)

Religious war is a distinct **war type** in the Factions war
system, declared and fought alongside (and sometimes stacked with)
the existing war types. It is NOT a flavor of territorial war: its
casus belli, its war goals, its scoring and its peace terms are
all faith-shaped. Design only — Faith runtime is Phase 10, and the
Factions-side implementation belongs to the Faith phase build.
**Hook points (Factions war system):** the war-declaration flow
(grounds picker + evidence), the war registry (a war carries a
TYPE set, §F11.6), war-score accrual, the peace-terms GUI, the
atrocity ledger (§13.1 of the NPC SPEC), the prisoner system
(v1.1 POW), and the alliance/join-war mechanics (§25.9).

### F11.1 Casus belli — faith-specific, evidenced

A religious CB exists only when the war registry can point at
evidence, shown in the declaration GUI like every other ground:

- **Persecution of co-religionists.** Atrocities against citizens
  OF YOUR FAITH by the target faction. The double-grievance rule
  (§F4) becomes a formal CB when the target's faith-ledger against
  your faith crosses a config threshold (atrocity points within a
  config window). Evidence: the atrocity ledger filtered by victim
  faith.
- **Seizure or desecration of temples / holy sites.** A target
  that holds, rededicated by force, damaged or destroyed a temple
  of your faith — or holds a HOLY SITE — grants a standing CB to
  every faction of that faith. **Holy sites (definition):** a
  religion's FOUNDING TEMPLE (the temple at which it was founded;
  for a Theocracy-founded faith, its seat temple) and its
  highest-tier CATHEDRAL(S) are registered as that faith's holy
  sites in the Faith registry at founding/raising; the registry is
  public (holy sites are famous places, not secrets).
- **Apostasy enforcement.** A faction that switched AWAY from a
  faith it previously shared with you, inside the §F9 switching
  cooldown window, may be declared on by factions of the abandoned
  faith to restore it. The CB lapses with the cooldown. Evidence:
  the target's settlement history (§F9).
- **Heresy suppression.** A parent faith holds a standing CB
  against its own SCHISM branch when the branch holds temples
  (contested-temple condition, §F4) — the parent may declare to
  suppress the heresy. The branch holds the mirror CB only while
  it is the one being persecuted (atrocity evidence), not for
  existing.
- **The cult-state CB.** Every real faith holds a standing,
  cheaper CB against a Fascist CULT OF THE STATE (§F10) — no
  further evidence needed; the cult's existence is the evidence.

### F11.2 Who may declare — the gate

The declaring faction's **state faith** must match the CB's faith,
OR the faction must be a **Theocracy** of that faith, OR the faith
must be the faction's **majority citizen faith** AND the faction
is a Theocracy or has that faith as state faith — there is no
fourth door: a faithless state may not borrow its citizens'
religion as a sword (its citizens' persecution still accrues
grievance and may be answered by co-religionist states). A faction
with NO state faith and no faith majority may never declare a
religious war.

- **Theocracy discount:** Theocracies declare religious wars at
  reduced cost (config multiplier on the Factions war-declaration
  cost) — defending the faith is their state's founding purpose.
- **Call to the Faithful:** a Theocracy (or any declarer, at full
  cost — config) may issue a CALL TO THE FAITHFUL at declaration:
  every faction whose state faith (or Theocracy faith) matches may
  JOIN as a belligerent at a discount (the §25.9 alliance join
  mechanics, discounted join cost), gaining the SAME war goals.
  Player and NPC factions both receive the call (NPC acceptance by
  director diplomacy scoring, §F11.5).
- **Non-co-religionists may NOT join** a religious war as
  belligerents. They may participate only as mercenaries or as
  ordinary allies under the normal Factions alliance rules — with
  no religious war goals and no claim on religious peace terms.

### F11.3 War goals and scoring — religious, not annexationist

The attacker's goals are limited to:

- **Control / rededication** of contested temples and holy sites
  of the faith (the site's religious administration transfers;
  the building is rededicated, never required to be demolished).
- **Liberation of co-religionist population centers:** claims
  whose citizen majority is the attacker's faith transfer
  RELIGIOUS ADMINISTRATION (temple rights, priest desks, faith
  drift direction). The LAND itself changes hands only if the
  peace settlement also satisfies the Factions territorial war
  rules (§F11.6) — a religious war alone does not annex soil.
- **A religious settlement on the loser** (§F11.4).

**War score** accrues from: holding/rededicating temples and holy
sites, defending co-religionist-majority claims, and the normal
Factions battle results. It does NOT accrue from civilian kills.
Killing the faithful of ANY faith during a religious war accrues
atrocity on the normal ledger (§13.1) — and killing YOUR OWN
faith's civilians in the enemy's land (your co-religionists, the
very people the war claims to defend) is the **worst ledger
class**: full atrocity, extra infamy multiplier (config), and it
feeds the ENEMY's persecution CB. A religious war fought by
massacring the faithful is self-defeating by construction.

**Morale of the faithful (no new buffs):** while their temple
claim is besieged in a religious war, faithful citizens strike at
ZERO (they will not strike against a state defending their
temple) and faith guards use the EXISTING defensive numbers
(claim-bound leash, war-only engagement, §4/§13.1) — flavor
through existing numbers only. The defender's faithful generate
NO Dread for defending temples (Dread is for purges, not piety).

### F11.4 Peace terms — the religious settlement

The peace GUI gains a religious-settlement block (available when
any belligerent war type is religious), chosen per the normal
peace rules and war-score entitlement:

- **Temple handover / rededication:** named temples or holy sites
  transfer religious administration to the winner's faith.
- **Holy-site custodianship:** a holy site's custodianship passes
  to the winner's faith (the site stays famous; its priests
  change). Custodianship of a founding temple is the deepest cut
  a faith can suffer short of extinction.
- **Forced religious freedom:** the loser adopts NO state faith
  and may not persecute any faith for a config term (a settlement
  lock in the §F9 switching machinery — the loser cannot re-adopt
  or switch state faith until the term lapses).
- **Forced conversion of the state faith (the nuclear option):**
  the loser adopts the winner's faith as state faith. Requires
  OVERWHELMING war score (config threshold, higher than any
  territorial term) — and the §F9 switching consequences apply IN
  FULL: temple rededications, abandoned-faithful backlash, the
  loyalist remnant (now with a foreign sponsor — the remnant may
  receive the OLD faith's factions' support, contracts and calls).
  A forced conversion plants the next war inside the peace.
- **Reparations to the faith:** money paid not to the winning
  faction but to the TEMPLES/treasuries of the faith's factions
  (split by the Faith registry), funding rebuilding of
  desecrated sites.
- **Prisoner release:** on any religious peace, co-religionist
  prisoners are freed FIRST (before any ransom accounting in the
  v1.1 POW system); a settlement may also mandate general release.

### F11.5 NPC factions and Directors

- NPC factions evaluate religious CBs through the same director
  diplomacy/war scoring as other wars, with the Phase 9 handicaps
  intact: an NPC faction may ANSWER a call to the faithful and
  fight beside a player declarer, but it may NOT declare an
  offensive religious war against a PLAYER faction on its own
  initiative (defensive and NPC-vs-NPC religious wars are
  unrestricted). An NPC Theocracy is the most likely NPC declarer
  against other NPC factions — the faith map churns without ever
  aiming itself at the players.
- **Player-faction Directors NEVER declare religious wars** —
  "declare a religious war" joins the §25.7 NEVER list explicitly.
  A Director may surface an available religious CB in its advisor
  briefing (evidence + projected cost), and may administer an
  ongoing religious war's standing orders like any war — the
  decision to declare is the leader's alone, always.

### F11.6 Interaction with other war types — stacked wars

A war carries a SET of types. A religious CB and a territorial CB
may be prosecuted in the SAME war (declare with both, pay both
costs, both evidence blocks shown): war goals then include the
territorial goals, and land annexation at peace is limited to
(the territorial goals) ∪ (holy sites + co-religionist-majority
claims tied to the religious goals). A purely religious war that
tries to annex beyond its goals at the peace table is refused by
the peace GUI — the terms must match the types declared. Wars of
other types gain NO religious terms unless a religious type is
added by a co-religionist belligerent joining with its own
declaration (and its own goals).

### F11.7 GUI

- The Factions war-declaration flow gains the **war-type
  picker**: each available type lists its grounds with LIVE
  evidence (faith-ledger totals, holy-site registry entries,
  settlement-history lines), costs (incl. the Theocracy discount
  and call-to-the-faithful cost), and the goals that type unlocks
  — the standing informed-confirm discipline: nobody declares a
  holy war by misclick.
- The **/faith panel** shows: active religious wars (belligerents,
  goals, score), open calls to the faithful with join buttons,
  your faith's holy sites and who currently holds them, and your
  available religious CBs with their evidence.

### F11.8 Tests (for the Faith phase build)

Pure-logic candidates, named now: CB evidence evaluation per
ground (threshold/window logic), declaration-gate matrix
(state faith / Theocracy / majority — and the faithless refusal),
join eligibility (co-religionist only), war-score source
filtering (civilian kills contribute nothing and flag atrocity),
peace-term entitlement (forced conversion's overwhelming-score
threshold; annexation limited to declared goal sets), and the
cult-state standing CB.
