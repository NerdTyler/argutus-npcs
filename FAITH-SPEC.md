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
allies at a discount (ties to the §25.9 alliance system).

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
