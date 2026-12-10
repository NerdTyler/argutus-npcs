# ArgutusNpcs — SPEC (deep plan, 2026-11-27)

Status: **IMPLEMENTED — v1.0.0 / 1.0.0-hybrid1 (2026-11-27).** Tyler's
order for the free evening: build the complete system and deploy it.
Citizens, workers, the money loop, NPC companies, town building +
roads, atrocity, Dread, the death-purse waterfall and migration are
all live code with tests (§23 is the implementation record, including
documented deviations). Both modules ship `enabled: true` in the
deployed config. The foundation-era sections below are kept as the
design record; where 1.0.0 behavior differs, the later sections win.

Two build variants, like every house plugin:
- `plugin-vanilla-build/` — Paper 26.3, JDK 25 runtime (compiled release 21)
- `plugin-hybrid-1.21.1/` — MC 1.21.1 / Youer, JDK 21 target

Why a house plugin at all: the Citizens plugin has **no build supporting
Paper 26.3** (checked 2026-11-27), and Citizens-style NMS add-ons are
exactly the class of plugin that breaks on the Youer hybrid. ArgutusNpcs
depends on **no** NPC library. Planned visuals:
- Vanilla: Paper's first-party **Mannequin API** (1.21.9+) for
  player-looking citizens; **Villager entities** for workers.
- Hybrid: Villager entities for workers; mannequin-style citizens only if
  a Youer-safe equivalent proves out in testing, otherwise villager-based
  citizens with race name-tags. **No Citizens dependency, no NMS.**

---

## 1. Vision

**NPCs do the chores, players do the game.**

A faction today is 3–5 real people and a grid of empty claims. A company
is a treasury number and a menu. ArgutusNpcs makes both feel *inhabited*:
towns with residents who sleep, eat, work the desks and gossip; work crews
who keep the farm harvested and the logs hauled while the players are off
doing the parts of Minecraft that are actually fun — exploring, building,
fighting, politicking, trading.

The design constraint that governs everything below: **an NPC must never
be a substitute for a player in any system a player can progress in.**
NPCs are the audience and the stagehands, not the cast.

### 1.1 Addon architecture (Tyler, 2026-11-27) — IMPLEMENTED in 1.0.0

ArgutusNpcs is an **optional addon for ArgutusFactions**: a separate
plugin/jar, never baked into Factions, and Factions is never modified
for it. A server running ArgutusFactions can add NPCs or not; Factions
behaves identically either way. Integration is through the other
plugins' public APIs via the house reflective-hook pattern
(softdepend), exactly like ArgutusCompanies hooks Factions/Core.
Since 1.4.2 (§34) every hook shares one resolution rule set —
transient outcomes (absent / not-yet-enabled target) are never
cached, genuine failures are cached terminally — and an active
retry driver guarantees the re-attempt the lazy resolution always
depended on, after the two-second enable race on hybrid left
factionsHook false indefinitely on the 1.4.0/1.4.1 boots.

Graceful absence (verified behavior of the 1.0.0 build):
- **No ArgutusFactions** → the addon loads, logs a clear warning, and
  disables every faction-dependent system (claims/governments/
  treasuries, population tiers, town building, NPC companies, war
  guards, migration destinations). Player-owned workers still run.
- **No ArgutusCompanies** → no NPC companies, no contract posting or
  flavor contracts; citizen/worker life continues under Factions alone.
- **No ArgutusCore** → only Core-facing integrations drop (desks open
  GUIs by player command dispatch, so they degrade to messages).
- **No Vault** → player-wallet wages/fees/reparations cannot move;
  faction/company treasury flows still work.

Feature × required-plugins matrix:

| Feature | Factions | Companies | Core | Vault |
|---|---|---|---|---|
| Player-owned workers | – | – | – | required |
| Citizens, housing, food, purses | required | – | – | – |
| Population tiers | required | – | – | – |
| Service desks (banker/broker/shopkeeper) | required | for broker | for shopkeeper | – |
| Flavor contracts | required | required | – | – |
| NPC companies (founding/director/relocation) | required | required | – | – |
| Town building + roads | required | contracts only | – | – |
| Guards vs war enemies / outlaws | required | – | – | – |
| Atrocity reparations to players | – | – | – | required |
| Migration between factions | required | – | – | – |

Named API gaps found while building against the public surface (NOT
patched in the other plugins — worked around inside the addon):
ArgutusCore's placed-block tracker exposes no public API (the build
engine therefore places only into air/vegetation, which makes player
blocks untouchable by construction); ArgutusCompanies exposes no
public company tier/climate getter (the trait stack approximates tier
from treasury standing); ArgutusFactions exposes no war-cost hook
(grievances are recorded as standing flags for Factions to consume).

## 2. The two kinds

### 2.1 Citizens (social layer)
Owned by a **faction or a company** (never free-roaming). A citizen:
- Has a name, a race tag, one personality trait (§5), a home claim, a bed.
- Wanders its home claim by day, visits the HQ/market area, sleeps in its
  bed at night. Pure ambience outside its other two functions:
- **Service desks:** a citizen assigned Banker opens the owning faction/
  company treasury GUI on right-click; Broker opens the Companies
  contracts board; Shopkeeper opens Core's `/market` GUI. Same GUIs,
  physical front door. This is the controller-player win: walk up, click
  a person, no typing.
- **Appetite:** citizens eat from the owner's storage (§4.3). A fed town
  is a permanent, treasury-paid *customer* for player farmers/fishers.
- **Flavor contracts:** citizens periodically post small delivery
  contracts ("64 bread", "16 torches") to the Companies contract board,
  funded from the owner treasury, reward-capped (config
  `citizens.flavor-contract-*`, implemented as pure logic in
  `ContractGen`). Transfers, never faucets.
- Citizens **do not vote, do not sit on boards, do not count toward race
  composition, government composition, member caps, or claim limits**
  in the foundation phases. Politics stays 100% player (Phase 4 may add
  *flavor* population numbers; composition is permanently excluded).

### 2.2 Workers (labor layer)
Owned by a **player, a company, or a faction**. A worker:
- Has exactly **one** role (§3), works in a **bounded zone**, deposits
  physical output into an **assigned storage chest**, and is paid a
  **daily wage** by its owner (§4).
- Works at **28% of a comparable player's rate** (config
  `workers.rate-fraction-of-player`, hard ceiling 50% in `RateMath` even
  if traits/levels/config stack).
- Earns its owner **no Jobs money and no Skill XP, ever** (config-locked
  `economy.worker-earns-jobs-money: false`, `worker-earns-skill-xp:
  false`). Output is never auto-sold (`worker-output-auto-sell: false`).
- Works only while: its chunk is loaded, an owner/member is within
  `workers.work-near-owner-blocks` (64), it is fed, paid (or in the
  warning window), and it has a bed. Owner logs off → work stops. There
  is no offline factory.

### 2.3 Appearance — how an NPC reads at a glance
Visual basis (from the header): **Mannequin** citizens on vanilla,
**Villager** workers on both servers, villager-based citizens on the
hybrid if no Youer-safe mannequin equivalent proves out. On top of
that basis, every NPC wears its job on its sleeve:
- **Nameplate:** `Name — Role · Owner` (e.g. "Bram — Farmhand ·
  Argutus"), colored by state (the §11 hub colors: green active,
  yellow unpaid, red on strike, grey quit/dead memorial).
- **Uniforms by role:** workers wear their trade — Farmer in
  straw-hat/farm dress, Woodcutter in lumberjack plaid-equivalent
  (villager profession clothing / mannequin outfit), Fisher at the
  dock with rod in hand, Miner with helmet, Hauler with a pack,
  Builder-assistant with a tool belt look. The uniform *is* the UI:
  you know what a worker does before you click it.
- **Service citizens dress the desk:** Banker formal, Broker with a
  ledger satchel, Shopkeeper with an apron — and when their §19 shop
  is built, they wear the shop's livery.
- **Guards wear real gear:** owner-supplied armor/weapons from
  storage, exactly as §3 Guard states — the plugin spawns no
  equipment, so a well-armored guard is a visible investment and a
  bare one is a visible warning.
- **Race is surface only:** skin/clothing palette + the race's name
  pool (§8.4). A Treant-tagged citizen looks leafy; it does not
  photosynthesize. No perks, no spells, no exceptions.

## 3. Worker roles — exact bounded mechanics (planned)

All roles share: a **station** (a designated block/chest pair placed by
the owner), a circular/boxed **work zone** of radius
`workers.work-radius-blocks` (24) around the station, the placed-block
anti-farm rule from ArgutusCore (worker harvesting a player-placed block
yields nothing extra and never counts anywhere), and deposit-to-chest on
a full inventory. If the chest is full, the worker idles — items are
never voided into money.

| Role | Phase | Zone mechanic |
|---|---|---|
| **Farmer** | 2 | Harvests *mature* crops inside the zone, replants the same crop consuming a seed from the storage chest if available (otherwise leaves the plot empty). Never breaks immature crops, never leaves the zone. |
| **Woodcutter** | 2 | Fells *natural* (non-player-placed) trees whose trunk base is inside the zone, using the same leaf/tree test philosophy as Core's Feller but one log at a time at worker rate; replants a sapling of the same type if the chest holds one. Player-placed logs are ignored entirely. |
| **Fisher** | 2 | Stands at its station facing water inside the zone, vanilla-style cast/reel cycle at worker rate. Loot table is the vanilla fishing table *minus* treasure-tier enchanted books at high level — final loot trim is an OPEN tuning question (§13). |
| **Guard** | 3 | Posted at a station inside a claim. Attacks hostile mobs and (during declared war only, if §13 Q3 resolves that way) enemy players **inside the claim**, never pursues beyond `guards.leash-radius-blocks` (32), never leaves the claim, never raids. Gear is owner-supplied from storage; the plugin spawns no equipment. |
| **Miner (quarry)** | 3 | Mines only inside a player-marked **quarry box** (two corners set in the GUI). Digs the box layer by layer, never outside it, never below the box floor, ignores ores outside the box even if visible. This is the only mining form — free-roam mining NPCs are permanently excluded (grief/strip-mine risk). |
| **Digger (quarry)** | 3 | Same box system as Miner, surface materials only (dirt/gravel/sand/clay list mirrors Core's Digger job table). |
| **Hauler** | 3 | Carries items between two assigned chests (source → destination) along the ground inside claims where possible. The builder's assistant: feeds materials to a build site chest, carries farm output to the market chest. No teleporting items; if the path fails, it idles at the source chest. |
| **Builder-assistant** | 3+ (stretch) | Places *repetitive* blocks (walls/floors) from a player-set template line/area using materials from its chest. The player designs; the assistant never chooses what or where beyond the marked template. May slip to a later phase — it is the highest-risk role for ugly accidents. |

## 4. Citizen/worker lifecycle

### 4.1 Recruitment
- **Citizens:** hired at a faction/company HQ via the `/npc` hub
  ("Recruit citizen", fee config `citizens.hire-fee`). The recruit arrives
  with a generated name, a race drawn from the server's 11-race roster
  (visual/tag only — see §8), and one random trait.
- **Workers:** hired the same way per role (fee `workers.hire-fee`), or
  converted from an existing citizen (role change in the hub, same fee
  difference, 24h role-change cooldown mirroring Core's job-change
  stickiness philosophy).
- Hiring is blocked by the population caps (§6) — the hub shows *why*
  (which cap) before any money moves. (`CapChecks` logic, tested.)

### 4.2 Housing
- Every NPC needs an **assigned bed inside its owner's claim/HQ area**.
  No bed → the NPC is IDLE, does not work, and (citizens) generates no
  contracts. Beds are assigned in the hub by clicking the bed.
- If the bed is destroyed, the NPC idles and the owner is messaged on
  next login; the NPC does not despawn and does not wander off.

### 4.3 Food
- Citizens eat `citizens.food-units-per-day` (2), workers eat
  `workers.food-units-per-day` (2, trait-scaled — `FoodMath`), drawn at
  the daily reset (04:00 America/Detroit, matching the other plugins)
  from the owner's designated food chest (faction/company storage, or
  the player's assigned chest for player-owned workers).
- One unit = one bread-equivalent; any food item counts by a config
  nutrition table in the implementation phase.
- No food → no work that day, citizen contracts stop, and hunger counts
  as a missed-wage day for strike purposes (§4.5). Three consecutive
  foodless days → the NPC leaves (QUIT) rather than starving in place.
  NPCs never die of hunger — death rules are §4.6.

### 4.4 Wages and upkeep — REVISED by the money loop (§16)
- Workers are paid `workers.base-wage-per-day` scaled by trait and by a
  capped level premium (+2%/effective level) — `WageMath`, tested.
- **Wages are no longer paid into the void.** Every NPC has a personal
  **purse** (`NpcRecord.purseBalance`, coded). The daily wage/stipend
  flows owner → purse (a *transfer*), citizens spend most of it back
  into the local economy the same day, and the purse is taxed weekly
  above a floor (§16). The only burned part is a small per-day admin
  fee (`citizens.admin-fee-per-day: 1`, worker hire/admin fees) — that
  is the loop's standing sink, plus any unspent purse lost on
  death/quit.
- Citizens cost a stipend of `citizens.daily-wage: 10` + the admin fee,
  replacing the foundation's flat `citizens.daily-upkeep` (kept in
  config as a legacy key, superseded).
- Every wage/stipend passes through the modifier stack (§17) before it
  is paid — government subsidy, Collective equalization, company
  climate and all.
- **Who pays is OPEN (Q2, §13).** The data model already supports all
  three owner types (PLAYER wallet via Vault, COMPANY treasury, FACTION
  treasury) so the answer costs no redesign.
- Payment happens at the daily reset. The hub shows "treasury covers N
  days at current payroll" (`WageMath.daysAffordable`) — no surprise
  bankruptcies.

### 4.5 Unpaid → warning → strike → quit
Implemented as pure logic in `StrikeMath`, tested:
- Day 1 unpaid: **UNPAID_WARNING** — still works, owner messaged, NPC
  shows a visible complaint line on interact.
- Day 2 unpaid: **ON_STRIKE** — does not work, stays at its bed/HQ.
  Company-owned workers on strike also surface in the Companies GUI
  strike panel (they join the *theater* of strikes; they do not vote in
  player strike ballots).
- Day 3 unpaid: **QUIT** — the NPC leaves permanently (record state
  QUIT; the entity, when implementation lands, walks to the claim edge
  and despawns). LOYAL trait grants +1 grace day at every step.
- Paying all arrears before QUIT resets unpaid days to 0 and returns the
  NPC to ACTIVE. A quit NPC cannot be re-hired by the same owner for 7
  days (config in implementation phase).

### 4.6 Death — Q3 RESOLVED (Tyler, 2026-11-27) + death-purse waterfall
- **"Enemy players can kill npcs."** NPCs are NOT claim-protected from
  players: no plugin shield, no safe-zone invulnerability in claims.
- Death is permanent for that record (state DEAD, name kept as a
  memorial entry with the full purse distribution, §4.6.1).
  Respawn/replacement = hire a new NPC. Hostile mobs can still kill
  unguarded workers outside claims (that's what Guards are for).
- **Guards in declared war:** during a DECLARED WAR, guards attack
  enemy-faction players inside their own claim — defensive only,
  32-block leash from post, never pursuing out of the claim, never
  raiding. Outside declared war, guards stay hostile-mobs-only (plus
  outlaw hunting, §13.1).
- **No loot:** an NPC drops nothing when killed. The killer gets
  NOTHING from the purse (anti-farming); the purse moves through the
  internal waterfall below. Civilian kills carry the atrocity system
  (§13.1); own-civilian kills carry Dread (§13.2).

#### 4.6.1 The death-purse waterfall (Tyler, 2026-11-27; `DeathPurse`, tested)
Replaces the old "unspent purse is lost on death" rule. A dead NPC's
purse distributes back into the system, in order:
1. **Funeral/memorial cost** — fixed (config `death.funeral-cost`,
   default 10), BURNED. The only burn in the waterfall. Doubles for
   Dread kills (config `death.dread-funeral-multiplier`, default 2.0).
2. **Estate share to the state** — a government-set percentage of the
   remainder to the faction treasury (faction citizens/workers only):
   Fascist 50% · Feudal 60% (lord's right; the two-level lord/crown
   split flattens to the treasury — Factions has no two-level treasury
   API) · Monarchy 40% · Junta 40% · Theocracy 30% (temple tithe) ·
   Technocracy 25% · Republic 20% · Oligarchy 10% (cheap probate —
   money stays in private hands) · Collective 100% to the communal
   pool, which IS the faction treasury that already funds stipends and
   dividends, so it recirculates by existing rules rather than
   vanishing · Warband 50% (chief's tribute) · Anarchist 0% (no state
   to inherit). Factionless/player-owned solo workers: no estate share.
3. **Household remainder** — split EQUALLY among: the dead NPC's
   company crew (other NPC employees of its company) first; if empty,
   the citizens of its faction; if neither, 100% to its owner (player
   wallet or faction treasury). NPC shares land in purses; the whole
   distribution lands the same reset it is computed. Edge case: if
   literally no recipient exists, the remainder burns (named here; it
   should be near-impossible — a company-owned NPC whose crew is gone
   and who has no faction).
- The memorial record stores the full distribution (funeral / estate /
  each recipient + amount) and the /npc Memorials panel shows it; the
  bridge death line carries the estate amount in the server log detail.
- **Quit is unchanged:** a quitter who does not migrate walks away
  WITH their purse (money leaves with the person). Migration (§21)
  also carries the purse. Only death runs the waterfall.
- Anti-farm: the waterfall is a pure transfer minus the funeral fee —
  killing for redistribution creates nothing, and the Dread/atrocity
  tracks still price the kill.

### 4.7 Traits (implemented in `Traits`, tested)
One per NPC, rolled at hire, shown in the hub:
STRONG (+15% rate, +10% wage, +10% food) · LAZY (−20% rate, −15% wage) ·
NIGHT_OWL (same numbers; works the night shift in implementation —
schedule flavor) · CLUMSY (−10% rate, −5% wage) · HEARTY (+5% rate,
−25% food) · BIG_EATER (+5% rate, +50% food) · LOYAL (−5% wage, +1 day
strike grace) · RESTLESS (+5% rate). Traits are *small*: the widest
spread (Strong vs Lazy) is a flavor difference, not a reroll market.

### 4.8 Leveling (implemented in `LevelCurve` + `RateMath`, tested)
- Workers gain NPC-XP from their own work actions (never transferable,
  never convertible to player Skill XP).
- Curve steepens like Core skills (`xpForLevel`: cumulative 100·level).
- **Perk power caps at level 10** (`workers.level-perk-cap`): rate bonus
  maxes at +25% (`workers.level-max-rate-bonus-percent`). Levels past
  the cap are prestige/standing only and still raise wages slightly
  *up to the same cap* — a veteran costs veteran money.
- Citizens do not level in the plan (service/flavor layer); if a citizen
  converts to a worker it starts at level 1.

## 5. Economy safeguards — every faucet checked

| Risk | Guard |
|---|---|
| Worker output sold for Jobs money | Output is items in a chest. Jobs pay on *player block-break events*; NPC breaks fire no player earnings path. Locked in config + SPEC. |
| Skill XP farming via NPCs | NPC work grants zero player XP. NPC-XP is a separate, non-transferable track. |
| Auto-sell price crashing (DivinityEconomy) | No auto-sell exists. A player must haul and sell manually; dynamic pricing then behaves exactly as it does for player-gathered goods. |
| Wage faucet (plugin paying NPCs from nothing) | Wages flow owner → NPC **purse** (transfer, §16); citizens spend ~80% of income back locally the same day (`PurseMath`); citizen contract rewards flow treasury → player (transfer of already-taxed money). No transaction in the design *creates* currency — the only money creation in the whole stack remains player Jobs/market, exactly as today. |
| Purse hoarding / purse as a bank | Weekly purse tax above the 250 floor (`PurseMath.weeklyTax`, government-scaled) bleeds hoards back to the faction treasury. On death the purse runs the §4.6.1 waterfall (estate + household recirculation); on quit-without-migration it leaves with the person. A purse is a wallet, not a vault. |
| Sinks (what leaves the economy) | Burned hire fees + the per-day admin fee (§16) + the funeral cost in the death waterfall (§4.6.1). Everything else in the loop is a transfer. |
| Citizen contracts as faucet | Funded from owner treasury, reward ≤ min(config max, 5% of treasury) per contract (`ContractGen`), treasury must actually hold the funds. |
| Citizen food as item faucet | Citizens *consume* items (sink), bought with purse money at owner storage (§16.2). They spawn holding nothing, produce nothing but contracts funded as above. |
| NPC companies as faucet | An NPC company's starting capital is a **loan** from the faction treasury recorded as debt (§18) — existing money, owed back. It trades only via the contract board and treasury-funded orders; it never sells to DivinityEconomy directly, so it cannot print or crash a price. |
| Building materials from nothing | Town building and roads (§19/§20) consume **real materials from storage**; shortfalls become buy contracts. No block is ever spawned by the planner. |
| Multiclass bypass (hire one of each worker, "do it all") | Caps (§6) + 28% rate + wages: a full NPC crew costs more per day than its output is worth at market vs. a player doing one job at 100%. Specialization stays king; NPCs are convenience taxed at ~70%. |
| Placed-block farming via workers | Core's placed-block tracker rule applies to worker harvesting identically: player-placed crops/logs yield nothing beyond the item itself, and replant consumes real seeds. |
| Guard armies in war | Guard caps are inside the worker caps; guards are claim-bound, leashed, owner-geared, and eat wages daily. No free standing army. |
| Quarry strip-mining the economy | Box-bounded, rate-capped, output is raw items, owner must be nearby (loaded chunk + proximity), so a quarry is "a player mining, slower, while they supervise building nearby" — not an offline mine. |

## 6. Population caps (implemented in `CapChecks`, tested; all config)

- `caps.workers-per-player: 3`
- `caps.workers-per-company: 10`
- `caps.workers-per-faction: 10`
- `caps.citizens-per-faction: 20`
- `caps.citizens-per-company: 10`
- `caps.npcs-per-server: 80` (hard entity budget, §9)
- `caps.npcs-per-chunk: 8`

## 7. Per-playstyle impact

| Playstyle | How NPCs help it | How it is protected |
|---|---|---|
| Gatherer (Miner/Woodcutter/Digger) | Haulers clear your inventory runs; a quarry worker holds a dig while you sort/build | You earn Jobs money + Skill XP + double-drop perks; NPCs earn none, at 28% rate, wages due. You are never competing with an NPC for pay. |
| Farmer | Citizens are permanent food customers; farmhands harvest/replant the boring rows | Your Farming skill double-yield and race bonuses (Halfling/Treant) have no NPC equivalent. NPC replants consume real seeds. |
| Fisher | A fisher worker keeps a dock producing while you explore | Treasure-tier loot is a player reward (loot trim, §13); your double-catch skill is yours. |
| Hunter / Fighter | Guards hold your claim at night; something living to defend makes fights mean something | Guards are defensive, leashed, gear-dependent. Combat skill PvP smoothing rules are untouched; NPCs add no PvP stats to any player. |
| Builder | Haulers feed your site chest; builder-assistant places repetitive runs; citizens make the finished town look inhabited | Design is un-automatable by design — assistants place only what/where you marked, from your materials. |
| Trader | Foot traffic: service desks route players through markets; citizen contracts create small real demand | NPCs never trade on the market, never undercut a price, never auto-sell. All market action stays player-initiated. |
| Faction leader | A population to house/feed/protect; town growth as a visible score; theater for the bridge | Citizens don't vote, don't coup, don't count for composition/member caps. Your politics are still entirely your players' problem. |
| Company CEO | A workforce that makes payday/strikes/contracts tangible; crew that can strike alongside the theater of §9 Companies strikes | NPC employees can't sit on the board, can't vote in pushouts, can't be CEO. Board politics stay player-only. |
| Company employee (player) | NPC coworkers make the company feel staffed; more contract throughput for the crew | NPC wages are set by the same payday system; an NPC can never be promoted over a player or take a board seat. |
| Solo hermit | Can hire up to 3 workers and run a one-person homestead with a hauler and a farmhand | Owes nobody anything: caps/fees are the same for all; factionless penalties from Factions are unchanged and NPCs don't soften them (no NPC land protection — workers live in *your* assigned area but grant no claim rights). |
| Explorer | Towns worth visiting; named NPCs and memorials make the world feel travelled-in; spawner/dungeon play unchanged | No exploration rewards are automated; NPCs never leave their home area, so the wild stays wild and empty by design. |
| Controller player | Service citizens are walk-up GUIs; the entire `/npc` system is GUI-first (§11) | Command parity: every hub action exists as a command underneath for keyboard/console, same as Companies/Factions. |

## 8. Integrations

### 8.1 ArgutusFactions — per government
Citizens/workers exist under every government (the plugin reads the
owning faction's government id via the Factions hook, softdepend), but
the *flavor and friction* differ. Draft rules (all numbers config in
implementation; none coded beyond owner typing):

- **Monarchy:** citizens are *subjects*; only the King/Queen (or officers
  they delegate) may hire/fire faction NPCs. Royal charter flavor:
  faction may name one citizen a "court" service NPC (extra service desk
  slot). No mechanical buff.
- **Republic:** hiring a faction citizen/worker above a config headcount
  requires a member vote (the Factions voting engine) — slow, public,
  very Republic. Individual player-owned workers are untouched.
- **Collective:** faction NPC wages are paid from the treasury and the
  *work itself* is communal — faction workers deposit into the shared
  faction chest, not a private one. Citizens get the amplified-crew
  flavor: citizen food upkeep −10% (config) because the commune feeds
  its own. (Cost-side only, mirrors Companies' Collective asymmetry:
  best place to *be* an NPC.)
- **Fascist:** citizens are registered — the faction gets a census panel
  (roster/roles/states) no other government gets. State may *reassign* a
  faction worker's role without the 24h cooldown (once per config
  period). Flavor: registration theater posts to the bridge.
- **Oligarchy:** NPCs are cheap and plentiful *for companies*: company
  worker cap +2 while HQ'd in Oligarchy territory (config), hire fees
  are the market — because in an Oligarchy, labor is a commodity. No
  faction-level perks.
- **Anarchist:** no faction-owned NPCs at all — there is no state to
  employ anyone. Player-owned workers only, and service citizens cannot
  be faction-assigned (nobody runs a public desk). Maximum freedom,
  zero infrastructure, exactly on brand.
- **Warband:** the only government whose citizens can be *thralls* —
  captured-flavor hires at half hire fee with LAZY-locked trait pool and
  double strike speed (they owe you nothing). Guards hired by a Warband
  may patrol between two posts inside the claim (still leashed, still
  defensive). Warband claim limits stay halved; NPCs don't change that.
- The remaining governments (Theocracy, Junta, Feudal, Technocracy)
  now have **first-draft rules in the full modifier table (§17.2)**,
  written to the same rule — decision-rights and cost flavor, small
  numbers only. Q7 is resolved as DRAFT: the drafts stand unless Tyler
  vetoes them; they are not Tyler-approved design.

### 8.2 ArgutusCompanies
- Company-owned workers are *employees* in the Companies data sense for
  payday: the CEO sets their wage in the same payday system; unpaid
  company workers feed the strike theater (§4.5) but never vote.
- Company industries apply narratively: a Mining company's miner workers
  get the *company* industry label in the hub; **no** industry XP bonus
  exists for NPCs (there is no XP to bonus).
- Contracts: citizens post flavor contracts to the board (§2.1); workers
  can *deliver* a delivery contract's items from company storage only
  when a board member confirms in the GUI — no unattended contract
  completion.
- Debt/takeover: a company in debt (§8 Companies) stops paying wages
  first — worker strikes are an early-warning signal of a dying company.
  On takeover, workers transfer with the HQ (they're part of the
  premises) unless the new owner dismisses them in the hub.

### 8.3 ArgutusCore
- Jobs/Skills: zero interaction by design (§5). NPC roles mirror job
  *names* so players can read the world ("that's a Fisher") without the
  systems touching.
- Market (`/market` GUI): Shopkeeper citizens open it; NPCs never use it.
- Placed-block tracker: worker harvest rules read the same tracker via
  the Core hook (softdepend), identically to player anti-farm rules.

### 8.4 ArgutusRaces
- Citizen/worker race is a **tag + visual**, never the Races plugin's
  perk engine: no NPC gets flight, lifesteal, spells, or any race
  passive. A "Dwarf" miner NPC is a dwarf who mines — at the standard
  worker rate math, full stop.
- Race affects only: name pools, villager profession clothing/mannequin
  profile selection, and trait weighting flavor (e.g. Treant-tagged
  citizens slightly more likely HEARTY — config, implementation phase).
- NPC races never count toward any Races/Factions composition math (§2.1).

## 9. Performance budget (ThinkPad)

The ThinkPad already runs both servers + BlueMap + the bridge. NPCs are
an entity cost, budgeted like one:
- **Hard server cap 80 NPCs** across all owners (`caps.npcs-per-server`),
  **8 per chunk**. Hiring refuses past the cap, in the GUI, before payment.
- **Brain throttle:** NPC AI ticks at most once per second, staggered by
  NPC id (`performance.ai-tick-interval-ticks: 20`) — no per-tick
  pathfinding for 80 entities.
- **Idle radius:** beyond 48 blocks from the nearest player
  (`performance.inactive-radius-blocks`), citizens do ambient idle only
  and workers pause. Workers additionally require the owner-proximity
  rule (§2.2), so most workers are paused most of the time.
- **Loaded-chunk rule:** no chunk loading/tickets are ever created for
  NPCs. Unloaded home chunk = NPC dormant, record persists.
- Citizens on the **vanilla** server use Mannequin entities (cheap,
  mostly stationary service/ambient roles); workers are villagers on
  both servers. No armor-stand swarms, no packet-fake players.
- Persistence is one YAML file per server (`npcs.yml`, §12), saved on
  change + on disable, same pattern as the other house plugins — no
  database, no per-tick I/O.

## 10. Theater (MC Bridge)

Bridge-posted milestones (implementation phase, COMPANY_EVENT-style new
event type, separate spec note when built): first citizen recruited by a
faction/company, a worker reaching the level cap, a strike, a quit, an
NPC death, a town reaching 10/20 citizens. Names make these stories:
"Bram the farmhand has gone on strike — Argutus Mining Co. hasn't paid
him in 2 days" is content no player had to type.

## 11. GUI design — `/npc` hub (foundation stub coded)

GUI mandate applies in full. `/npc` opens the hub (stub panel layout is
in the foundation build; panels below are the planned build-out):

- **Hub (27 slots):** [My Workers] [Citizens] [Hire] [Payroll] [Roster]
  [Help] — every panel controller-navigable, every action also a command
  (`/npc help`, admin `/npc admin reload` pattern mirroring Companies).
- **My Workers:** one head per worker — name, role icon, state color
  (green ACTIVE, yellow UNPAID_WARNING, red ON_STRIKE, grey QUIT/DEAD).
  Click → worker panel: [Assign bed] [Assign chest] [Set work zone]
  [Pay arrears] [Rename] [Dismiss] [View stats: level, lifetime output].
- **Citizens:** roster by owner (faction/company tabs), service-desk
  assignment [Set Banker/Broker/Shopkeeper], [Assign bed], [Dismiss].
- **Hire:** role grid with full informed detail *before* confirm (the
  Races/Factions informed-pick pattern): rate, wage, food, cap status.
  Confirm step shows the exact daily cost and days-affordable figure.
- **Payroll:** owner selector (me / my company / my faction), total
  daily cost, days affordable, per-NPC wage list, [Pay all arrears].
- **Roster (faction/company officers):** census view; Fascist factions
  get the extended census panel (§8.1).

## 12. Persistence design

- One record per NPC (`NpcRecord`, coded + codec-tested): id (UUID),
  kind, role, owner type + owner id, name, race tag, trait, level, xp,
  home claim ref, bed ref, wage, unpaid days, state.
- Serialised as YAML maps (`npcs.yml`) via `NpcRecord.toMap/fromMap`
  (round-trip unit-tested) and the Bukkit `NpcStore` wrapper (coded).
- Entity linkage (implementation phase): the record id is written to the
  entity's PersistentDataContainer; on chunk load, entities reconcile
  against records (orphan entity → removed; record without entity in a
  loaded chunk → respawned at bed). Design only in this phase.
- Cross-server: **not synced.** Wallet/races/skills sync across the two
  servers; NPCs are *place* — a worker belongs to the world it lives in.
  (Revisit only if Tyler asks; listed as Q8.)

## 13. Open questions for Tyler (OPEN — no answers assumed)

Already asked, still open:
- **Q1.** Citizens first, workers first, or citizens-only to start?
- **Q2.** Who pays — players, companies, factions, or all three?
  (Model supports all three; this decides hub/payroll defaults.)
- **Q3.** ~~Can NPCs be killed in war/raids, or are they claim-protected
  like blocks?~~ — **RESOLVED (Tyler, 2026-11-27): "enemy players can
  kill npcs"** — no claim protection, death permanent, guards fight
  enemy-faction players inside claims during DECLARED WAR only. Full
  rules in §4.6, punishment in §13.1, own-kills in §13.2.

Surfaced by this spec:
- **Q4.** Fisher loot: trim treasure-tier loot for NPC fishers (draft
  says yes) or vanilla table untouched?
- **Q5.** Replacement on death: should a DEAD NPC's slot stay locked as
  a memorial for some days, or can the owner re-hire immediately?
- **Q6.** Citizen names: generated from race name pools only, or may
  owners rename citizens freely (workers are renameable in the draft)?
- **Q7.** ~~Theocracy/Junta/Feudal/Technocracy NPC flavor rules~~ —
  **resolved as DRAFTS** (§17.2, marked DRAFT): Gord's drafts stand in
  the table; Tyler can veto or amend any row. Not Tyler-approved.
- **Q8.** Cross-server: confirm NPCs stay per-server (draft position).
- **Q9.** Builder-assistant role: in Phase 3, later, or cut entirely?
- **Q10.** Should citizen flavor contracts also be *acceptable by NPC
  workers* of another company (NPC-to-NPC economy theater), or
  player-completed only (draft position)?
- **Q11.** NPC company names (§18): generated from industry + government
  style name pools, or should faction leadership name them at founding?
- **Q12.** Can players *invest* in an NPC company (buy shares / lend to
  its treasury for a return), or is player interaction limited to
  contracts, buyout and espionage (draft position)?
- **Q13.** ~~Player speed on faction roads (§20): the draft is NPC-only
  efficiency, player effect config-gated **OFF**. Should a small player
  speed effect on your own faction's roads ever be turned on?~~ —
  **RESOLVED by §30.11 (Great Projects, 2026-11-27): YES, as a
  project benefit only** — the speed effect attaches to completed
  INTER-CLAIM ROAD projects for the owning faction's members
  (`great-projects.road-player-speed-percent`, DESIGN DEFAULT +10%;
  `roads.player-speed-enabled` becomes its master gate). §20 planner
  roads stay NPC-efficiency-only. Full rules in §30.11.

### 13.1 Atrocity — the civilian-kill punishment (Tyler, 2026-11-27; `AtrocityMath`, tested; IMPLEMENTED 1.0.0)

Q3's other half: *"but they get severe punishment for killing
civilians."* A **civilian** is any citizen or worker EXCEPT Guards
(combatants — killing a guard is legitimate). NPC company CEOs are
citizens, hence civilians. A civilian kill by a player of a DIFFERENT
owner/faction records an atrocity (war softens nothing by default;
config `atrocity.war-exemption: false`):

- **Reparation 250** (config) charged to the killer, paid to the
  victim's owner/faction treasury. Unpayable reparation becomes
  recorded **debt**, collected daily from the killer's balance — never
  forgiven. Repeat kills of the same owner's NPCs within 1 hour
  (config) halve subsequent reparations (anti-farm); infamy accrues
  in full regardless.
- **Infamy +1** per kill, decaying 1 per 7 days (config).
- **Theater:** a public bridge post names killer, victim and faction.
- **Grievance:** the victim faction gains a standing grievance flag
  against the killer's faction (stored by the addon for Factions to
  consume toward war costs — Factions exposes no war-cost hook, §1.1).
- **OUTLAW at 3 infamy** (config) for 3 days: service desks refuse
  them, they cannot hire NPCs, every faction's guards treat them as
  hostile inside claims (even outside war), a standing **bounty of
  500** funded ONLY from their seized reparation debt (money is never
  spawned; if no debt funds it, no bounty posts), and their OWN
  citizens/workers strike ×1.5 faster while it lasts.
- Killing an OUTLAW is never an atrocity; an outlaw's own NPCs lose
  atrocity protection with them. Killing your OWN NPCs is never an
  atrocity either — that is the Dread track (§13.2).
- Per-player infamy/outlaw/debt/kill-log persists in the NPC store;
  the /npc Standing panel shows it, and the state is exposed on the
  addon's manager surface for Factions/bridge consumers.

### 13.2 Dread — fear tactics for OWN kills (Tyler, 2026-11-27; `DreadMath`, tested; IMPLEMENTED 1.0.0)

Killing your own civilians is a tool with a price curve. Each
own-civilian kill by the owner/faction: **+1 Dread stack** (faction-
shared for faction NPCs, personal for player-owned), bridge-posted —
purges are public knowledge.

- **Low Dread motivates:** remaining NPCs of that owner work +2% rate
  per stack (cap +10%, inside the ModifierStack pipeline; the 50%
  absolute rate ceiling still holds) and strike ×0.9 per stack
  (floor ×0.6). No money, no XP — fear is not a faucet.
- **Decay:** −1 stack per day at the 04:00 reset. Holding the buff
  requires ~1 kill/day at the cap — which is the trap (below).
- **Past the threshold** (config `dread.threshold: 3`): morale
  inverts — strike-speed ×1.25 per EXCESS stack, daily quit chance
  per NPC rises per excess stack (config 5%/stack), hire fees ×1.25
  per excess stack (hazard pay), LOYAL-trait NPCs quit first
  (betrayed), and NPC company CEOs based in the faction may resign
  (company wind-down risk by existing rules).
- **TYRANT at ≥6 stacks** (config): general strike — ALL the owner's
  citizens/workers stop work until Dread decays below the line;
  guards refuse posting orders; population tiers freeze (no gains,
  benefits suspended); other factions gain grievance flags. Tyrant is
  the domestic mirror of Outlaw and shares the Standing panel.
- **Government tolerance:** Fascist/Junta/Warband threshold +2;
  Republic/Collective −1; others baseline (applies to both the
  inversion threshold and the Tyrant line).
- Killing your own GUARDS generates no Dread (combatants; use the
  fire/disband path).
- **Anti-farm math (by construction):** the buff caps at +10% rate;
  each stack costs a dead worker (28%-rate labor), a replacement hire
  fee, and the dead NPC's purse leaves their hands via the §4.6.1
  waterfall; decay forces ~1 kill/day to hold max buff. The sustained
  buff costs more labor than it returns — Dread is a short-burst tool
  (pre-war push, breaking a strike) that punishes habitual use.

## 14. Phases

1. **Citizens:** flavor + service desks, housing/food/upkeep, hub panels.
2. **Workers I:** Farmer, Woodcutter, Fisher in bounded zones; payroll,
   strike/quit, hauler-less deposit flow.
3. **Workers II:** Guard, quarry Miner/Digger, Hauler; (Builder-assistant
   per Q9.)
4. **Population flavor (optional):** town-size milestones, census
   theater, claim *flavor* titles — permanently excluding composition,
   voting, and any power stat.
5. **Money loop + modifier stack (§16/§17):** purses, spending, purse
   tax, population tiers, government/doctrine/company modifiers wired
   into payroll and rates. (Pure logic already coded in foundation
   0.2.0; this phase is the wiring.)
6. **NPC companies (§18):** self-functioning tenant companies under the
   director cycle, open-board contract competition (§18.4), debt/wind-down flow.
7. **Town building + roads (§19/§20):** template construction and the
   road network, government styles, real-material bills, maintenance
   and decay.
8. **v1.1 "Alive" (§24):** Gazette + Barks (shipped early in 1.0.0),
   citizen requests, festivals, caravans, the four-mode transport
   network with first-class tolls, expansions/upgrades, infra-
   structure requests, veterans & the memorial wall. Pure-logic
   foundation (`TransportMath`, `UpgradeMath`, `FestivalCalendar`)
   shipped and tested in 1.0.0; runtime lands in 1.1.

## 15. Foundation build — what IS coded (2026-11-27, v0.2.0)

Both variants compile; **120/120 unit tests pass in each** (see README):
main class + `/npc` stub hub, full config with every number above,
`NpcRecord` (now including the purse balance) + YAML store, and the
pure logic: `WageMath`, `RateMath`, `CapChecks`, `LevelCurve`,
`FoodMath`, `StrikeMath`, `Traits`, `ContractGen` — plus, from the
0.2.0 expansion: `Modifiers` / `GovNpcModifiers` /
`CompanyNpcModifiers` / `ModifierStack` (§17), `PurseMath` and
`PopulationTiers` (§16), `NpcCompanyDirector` (§18), and
`BuildMaterials` / `TownPlanner` / `RoadPlanner` (§19/§20), and
`DeliveryMath` (§21 — partial-batch escrow payments, urgency pricing).
**Not coded:** spawning, AI/pathfinding, entity reconciliation,
Factions/Companies/Core hooks, bridge events, daily reset processing,
all hub panels beyond the stub. Modules still default OFF.

---

## 16. The money loop — making citizens *wanted* (Tyler, 2026-11-27)

The foundation design paid wages into the void. A citizen who only
costs is a pet; a citizen who **earns, spends, and unlocks** is a
townsperson. This section closes the loop. It is a *closed* loop: no
transaction in it creates currency. The only money creation in the
stack remains what it is today — player Jobs payouts and players
selling to the market.

### 16.1 The purse
- Every NPC record carries a **purse** (coded: `NpcRecord.purseBalance`).
- Daily pay flows **owner → purse**: workers get their wage (§4.4,
  modifier-stacked per §17), citizens get a stipend
  (`citizens.daily-wage: 10`).
- The standing sink is small and explicit: hire fees are burned, and a
  per-citizen per-day **admin fee** (`citizens.admin-fee-per-day: 1`)
  is burned. Everything else in this section is a transfer.
- An unspent purse on DEATH runs the §4.6.1 waterfall (funeral burn,
  government estate share, household split) — it recirculates to the
  town that grieves them. On quit-without-migration the purse leaves
  with the person; on migration it travels (§21). The remaining sinks
  are hire fees, the admin fee, and the funeral cost.

### 16.2 Spending — the recirculation engine (`PurseMath`, coded)
- Each day a citizen spends a config share of that day's income
  (`purse.spend-fraction-of-income: 0.80`), never more than the purse
  holds. Target: **~80% of all NPC pay recirculates locally within
  the day it is paid.**
- Allocation (config percents, `PurseMath.allocate`): **food 40%**
  (bought from the owning faction/company storage, or from local
  player farmers' listed goods — this is how citizens *buy* their
  §4.3 food), **goods 35%** (player-listed goods at config prices:
  torches, tools, building stock), **services 25%** (desk fees at the
  owner's Banker/Broker/Shopkeeper, company services — this share
  returns straight to the owner treasury/company).
- **Destinations (audit A-4, implemented 1.3.2, `PurseMath.route`):**
  every share is *credited*, none is deleted — services → the owner;
  food → the owner's food-storage operator/treasury; goods → the
  citizen's faction treasury as market purchases (owner fallback when
  the citizen has no faction market). The loop's true sinks are the
  burned admin fee and hire fees (plus the funeral cost on death);
  the weekly purse tax is a transfer to the faction treasury. (Before
  1.3.2 the food and goods shares — 75% of spend — were silently
  burned while the docs called the loop closed; that was A-4.)
- Citizens buy at **config prices from storage/listed goods only**.
  They never sell anything, never list anything, and never touch
  DivinityEconomy directly — prices cannot be crashed or pumped by
  NPC demand; a player still makes every market decision.
- An unpaid citizen has no income, spends nothing, and (per §4.5)
  starts down the warning → strike → quit road. The loop visibly dies
  when a town stops paying its people — that is the feedback signal.

### 16.3 Population tiers — the reason to want citizens (`PopulationTiers`, coded)
A citizen counts toward population **only while housed (bed
assigned), fed, and paid** — all three, checked at the daily reset.
Headcounts are config (`population.hamlet-at: 5`, `town-at: 10`,
`city-at: 20`):

| Tier | Citizens | Unlocks |
|---|---|---|
| — | 0–4 | Nothing. A camp with pets. |
| **Hamlet** | 5 | +2 faction claim allowance · 1 service-desk slot (Banker) · 1 flavor contract/day |
| **Town** | 10 | +5 claim allowance · 3 desk slots (Banker/Broker/Shopkeeper) · 3 flavor contracts/day · **+5% player Skill XP for work in a populated claim** · **NPC companies become eligible (§18)** |
| **City** | 20 | +10 claim allowance · 4 desk slots · 5 flavor contracts/day · **+10% populated-claim Skill XP** |

- The XP bonus is Skill XP only (never Jobs money), additive with
  everything else, and small — it lives far under the Factions global
  **+50% XP** additive cap, and `PopulationTiers` returns at most 10.
- Claim allowance is capacity, not income: extra claims still cost
  their purchase price and daily upkeep. A tier you cannot feed is a
  tier you lose at the next reset.
- **One qualifying definition (1.5.52):** the daily reset and the
  off-cycle recalc (`recalcTier`, join/late-connect) call the same
  `PopulationTiers.qualifyingWeight` — housed faction-owned records
  of ANY kind (a housed worker counts like a housed citizen; kind is
  not an input), child weighted, elder full, injured only on a
  fed+stipended day, touring adults and unsettled adults nothing,
  dead/quit/disabled/prisoner/zombie excluded. Off-cycle, fed/paid
  is the `unpaidDays == 0` proxy. (Pre-1.5.52 recalc counted
  CITIZEN-kind only and read NONE for a town of housed workers,
  silently blocking company founding/re-charter off the daily path.)

### 16.4 Worked example — a Town of 10 citizens (the math, on the table)
Config defaults: stipend 10, admin fee 1, worker wage 25, labor fee 5.

Setup: 10 citizens, all housed/fed/paid. **6 of the 10 are employed**
as NPC workers by player companies in the faction (§16.5).

- **Faction pays:** stipends 10 × 10 = **100**, admin 10 × 1 = **10**
  → **110/day out**.
- **Purse income, town-wide:** stipends 100 + company wages 6 × 25 =
  **250/day**. Citizens spend 80% = **200/day** locally
  (food 80, goods 70, services 50).
- **Faction captures:** services 50 return directly; its storage sells
  the food share at a margin — capture fraction across all spending
  ≈ 40% of 200 = **80**; labor fees 6 × 5 = **30** (§16.5); weekly
  purse tax (§16.6) averages ≈ **5/day** at this size.
- **Net: 80 + 30 + 5 − 110 = +5/day** (`PopulationTiers.estimateDailyNet`,
  unit-tested with exactly these numbers). Roughly break-even, tilted
  slightly positive — *before* counting the non-cash tier value:
  +5 claims of capacity, +5% Skill XP in populated claims, 3 contracts
  a day of demand for player deliverers, and §18 eligibility.
- **The same town, idle** (nobody employed): income is stipends only,
  spending falls to 80/day, no labor fees, negligible tax →
  **net ≈ −78/day**. A drain. Exactly as intended: citizens pay for
  themselves when the town *works*; they are a cost when it doesn't.
- **Unpaid town:** stipends stop → spending stops → tier is lost at
  the reset (unpaid citizens don't count) → strikes and quits follow
  §4.5. There is no way to farm tier benefits off starving NPCs.

### 16.5 Citizens as a labor pool (ties Companies to populated factions)
- A player company may hire its first `labor-pool.company-free-workers: 3`
  NPC workers from nowhere in particular (the foundation rule).
- **Every NPC worker above 3 must be hired from the local faction
  population** — a citizen of the faction the company is HQ'd/tenant
  in converts to that company's worker (record owner changes, citizen
  slot frees for a new recruit).
- The company pays that worker's wage to their purse **and** a
  per-worker **tenancy/labor fee**
  (`labor-pool.tenancy-fee-per-worker-per-day: 5`) to the host faction
  treasury. Populated factions literally rent out their workforce;
  empty factions have nothing to rent. This is the mechanism that
  makes a CEO care about the town his company sits in.

### 16.6 Purse tax (mirrors Factions' player tax philosophy)
- Weekly (at the Factions tax moment), each purse is taxed
  `purse.tax-percent-weekly: 10`% of the balance **above**
  `purse.tax-floor: 250` — the same 250-floor philosophy Factions
  applies to player balances, so rich citizens contribute and poor
  ones are never taxed into quitting.
- The tax is paid purse → **faction treasury** (transfer), scaled by
  the government/doctrine tax multipliers in the stack (§17).
  Theocracy is the exception in flavor: its purse levy is a flat
  **tithe** instead of the progressive tax (DRAFT, §17.2).

## 17. The trait stack — government, doctrine and company apply to NPCs (Tyler, 2026-11-27)

### 17.1 One pipeline (`ModifierStack`, coded)
Every NPC number that matters — work rate, daily wage, food draw,
purse tax, strike speed, hire fee, leveling speed, worker cap — is
resolved through **one** pipeline, in this order:

**base → personal trait (§4.7) → race tag → faction government →
faction doctrine → company (industry match · tier · climate status)
→ hard caps.**

- **Race tag contributes nothing.** It is in the pipeline explicitly
  as a zero — a "Dwarf" NPC gets no Dwarf perks, ever (§8.4 rule
  unchanged). Its position in the order is documented so nobody
  "helpfully" wires it later.
- Layers combine **multiplicatively** (`Modifiers` records, coded as
  data tables in `GovNpcModifiers` / `CompanyNpcModifiers`).
- **Hard caps at the end, always:** worker rate fraction ≤ **50% of a
  player** (the `RateMath` ceiling, re-enforced in `ModifierStack`);
  strike-speed product clamped to [0.25, 2.0]; populated-claim XP
  lives under the Factions **+50% XP / +15% PvP** additive-cap
  philosophy (NPCs contribute no PvP modifier at all).
- **Wage equalization:** if any layer equalizes wages (Collective
  government, collectivized company), trait wage differences are
  wiped before multiplying — everyone is paid alike, by design.

### 17.2 The 11 governments × NPCs (DRAFT rows marked — Tyler can veto)
Implemented as data in `GovNpcModifiers.forGovernment`, unit-tested.
Multipliers are (wage · rate · food · purse-tax · strike-speed ·
hire-fee) plus notes:

| Government | Multipliers | NPC flavor |
|---|---|---|
| **Fascist** | 0.90 · 1.05 · 1.00 · 1.25 · 0.50 · 1.00 | State wage subsidy (owner pays 90%); registered citizens in the census panel; state may reassign worker roles without the 24h cooldown; strikes suppressed (half speed). |
| **Monarchy** | 1.00 · 1.00 · 1.00 · 1.00 · 1.00 · 1.10 | Citizens are *subjects*; only the crown/delegates hire and fire faction NPCs; royal licence makes hiring a touch pricier; one "court" service desk (§8.1). |
| **Republic** | 1.00 · 1.00 · 1.00 · 1.00 · 1.25 · 1.00 | Hiring above a headcount needs a member vote (§8.1); citizens' strikes are *protected* — they land 25% faster. |
| **Theocracy** (DRAFT) | 1.00 · 1.00 · 0.90 · tithe · 0.25 · 1.00 | Purse levy is a flat **tithe** (10% of income) instead of the progressive tax; blessed citizens eat −10% and are nearly strike-proof (0.25 speed — the faith holds); a citizen may staff the temple desk. *Cursed Theocracy variant (DRAFT note): inverted — tithe pays out in "offerings", strikes run at full speed, food is blood-priced; flavor only until Tyler rules.* |
| **Oligarchy** | 0.95 · 1.00 · 1.00 · 0.50 · 1.00 · 0.80, company cap +2 | Labor is a commodity: cheapest hires on the board, companies get +2 worker cap in its territory (live climate: Oligarchy company tax is 1% — the state barely touches money, purses included). |
| **Warband** | 0.85 · 1.00 · 1.10 · 0.00 · 2.00 · 0.50 | Citizens may be **thralls**: half hire fee, cheaper wages, hungrier, strike at double speed. Guards are the exception that thrives (patrol posts, §8.1). No purse tax — tribute is taken in kind, not coin. |
| **Collective** | 1.00 · 1.00 · 0.90 · 0.75 · 1.00 · 0.90, wages EQUALIZED | Communal feeding −10% food (mirrors the live Companies climate: Collective crews run 1.5× — for NPCs that crew effect is represented by the food/equalization package, not a rate break past the caps); trait wage gaps wiped. Best place to *be* an NPC. |
| **Junta** (DRAFT) | 0.90 · 1.00 · 1.00 · 1.00 · 0.75 · 0.90, guards +10% rate | Guard **conscripts**: cheaper to hire and pay, drilled (+10% guard rate via boosted-role). Requisition risk: in a declared emergency the regime may pull a faction worker onto state duty for a day (wage still paid, by the state) — theater + friction, never a seizure of company workers. |
| **Anarchist** | 1.00 · 1.00 · 1.00 · 0.00 · 1.00 · 1.00, **faction-owned NPCs banned** | No state, no state employees. Player-owned workers only, neutral numbers, no purse tax, no service desks (§8.1). |
| **Feudal** (DRAFT) | 1.00 · 1.00 · 0.95 · 0.90 · 1.00 · 1.00 | Citizens belong to a **lord's fief**, not the faction in the abstract: the fief's lord pays the stipend and receives the purse tax; wages split **lord 70 / king 30** when a fief citizen works for a company (the labor fee follows the same split). Fief citizens move if the fief is stripped — secession takes its people with it (§8.1 Feudal rules). Company claims in Feudal territory already run at half cost (live climate) — NPC housing plots inherit that discount flavor, no extra math. |
| **Technocracy** (DRAFT) | 1.00 · 1.00 · 1.00 · 1.00 · 1.00 · 1.00, XP ×1.10, rate from scoreboard | NPC efficiency **scales slightly with the ruling council's average total Skill level**: +0.1% rate per average level, **capped +5%** (`GovNpcModifiers.technocracyRateMult`, tested) — the same "certification boost stays small" discipline as Companies' live Technocracy climate. A dumb council runs a dumb town. |

### 17.3 Doctrines × NPCs (`GovNpcModifiers.forDoctrine`, coded)
One small +/− pair each, exactly the Factions doctrine philosophy:
- **Agrarian:** farmer NPCs +10% rate (boosted role), food −5%.
- **Industrial:** miner/digger/hauler NPCs +10% rate (boosted roles).
- **Mercantile:** purse-tax yield ×1.25 (citizens circulate more, the
  tax base is fatter), hire fees ×0.95.
- **Militarist:** guard NPCs +10% rate, strikes ×0.90 (discipline).
- **Scholarly:** NPC leveling XP ×1.25. No rate effect — knowledge,
  not muscle.
- **Ascetic:** wages ×0.90, food ×0.85, purse-tax ×0.75 — and (§19)
  towns build smaller and plainer, with fewer shops. Lean in, lean out.

### 17.4 Companies × NPCs (`CompanyNpcModifiers`, coded)
- **Industry match:** a worker whose role matches its company's
  declared industry gets **+10% rate** — the same scale as Companies'
  own industry bonus for players. No match, no bonus.
- **Company tier:** rate +2% per tier above 1 (max +8% at tier 5) and
  +1 worker cap per tier above 1 — a bigger company houses a bigger
  crew (mirrors live Companies tiers raising claim caps/bonuses).
- **Climate status** (of the HQ territory, per Companies §7):
  *Chartered* — wages ×0.95, strikes ×0.75 (state protection);
  *Monopoly* — rate ×1.05, wages ×1.05 (exclusivity pays and costs);
  *Blessed* — food ×0.90, strikes ×0.50; *Certified* — rate ×1.05
  (kept small, per the live balance note); *Vassal* — wages ×0.95,
  food ×0.95 (and live Feudal climate already halves that company's
  claim costs — housing plots benefit in kind); *Collectivized* —
  wages equalized, food ×0.95, echoing the live Collective crew
  asymmetry (best place to be a worker, riskiest to be a CEO).
- **Debt:** a company in Companies debt stops paying wages first
  (§8.2) — its NPC crew strikes on the §4.5 clock, and an NPC company
  (§18) enters the same flow through its director.

## 18. NPC companies — self-functioning tenants (Tyler, 2026-11-27)

### 18.1 What one is
An NPC company is a **normal ArgutusCompanies record** whose CEO is an
NPC citizen (the company's owner id is an `NpcRecord` id). It is
headquartered as a **tenant** inside one faction (Companies tenancy
rules, §3 of the Companies spec), declares an **industry** matching a
Core job, hires citizen workers from that faction's population pool
(§16.5), and runs on its own treasury. It produces **physical goods
to its storage** and trades **only** through the contract board and
treasury-funded orders. It never sells to DivinityEconomy directly.
It is a tenant business that happens to have no human in it — every
rule that binds a player company binds it harder.

### 18.2 Founding conditions (all must hold)
- Host faction population is **Town tier or better** (§16.3).
- **No player company and no other NPC company** already runs that
  industry in that faction (config `npc-companies.max-per-faction-per-industry: 1`,
  `max-server: 6`).
- **Faction leadership approval** in the GUI — or the government
  auto-rule: **Fascist** state enterprise is auto-approved (the state
  charters its own), **Republic** requires a member vote, **Monarchy**
  is the crown's personal grant, **Collective** founds a co-op by
  member vote, **Oligarchy** approves on payment of the charter fee
  (the market decides), **Anarchist** — none, ever (no faction to
  charter one, §17.2).
- Starting capital is a **loan from the faction treasury**
  (`npc-companies.founding-loan: 1000`), recorded as company **debt**
  under Companies' existing debt rules. It is existing, taxed money
  that is owed — not spawned currency (§5 safeguards).

### 18.3 The daily director cycle (`NpcCompanyDirector`, coded as a pure function)
At the 04:00 reset, the director reads a snapshot (treasury, daily
cost, worker count/caps, storage, contract states) and returns an
ordered action list. The coded order:
1. **PAY_WAGES** — wages, food, tenancy rent and purse tax for its
   crew, first, before anything else.
2. **FIRE** if over cap; **POST_BUY_CONTRACT** when inputs are low
   (it buys from *players* — NPC companies are customers);
   **DELIVER** completed contract goods from storage.
3. **ACCEPT_CONTRACT / DELIVER** — any unaccepted board contract the
   company can fulfil from storage, contestable immediately. There is
   no player-first window (§18.4): NPC and player companies compete
   for the same work on the same terms.
4. **HIRE** from the faction pool only with ≥ `hire-reserve-days: 7`
   of payroll in reserve; **EXPAND** claims only at company-tier
   thresholds, with tenancy permission, and ≥ `expand-reserve-days: 14`
   in reserve.
5. **ENTER_DEBT** when the treasury can't cover the day, or sits below
   its threshold for `debt-threshold-days: 3` consecutive days — the
   existing Companies debt flow, where players or the landlord faction
   can buy the debt and seize or dissolve it. At
   `wind-down-after-debt-days: 6`, **WIND_DOWN**: claims lapse,
   remaining assets transfer per the debt rules, and its citizens are
   released back to the faction pool (they keep their purses).

### 18.4 Open competition (1.5.50 — Tyler's order, 2026-12-10)
NPC and player companies compete openly, **even if the players lose**.
The former "player supremacy" rules are repealed in full: no rival
wind-down countdown when a player founds in the same industry +
territory, no player-first contract window, no bid handicap, and a
player company serving an industry does not block NPC founding there.
A rival player company is not an input to the director's verdict at
all; the only wind-down road is insolvency (§18.3).
- Caps stay structural, not protective: 1 NPC company per faction per
  industry, ~6 server-wide (config).
- **Re-charter:** a company the repealed rival rule killed (its book
  WOUND_DOWN carrying the `rivalSince` stamp) re-charters under its
  own CEO — revived if QUIT — with the founding loan from the faction
  treasury as debt, on the normal founding gates. An insolvency
  wind-down carries no stamp and never auto-recharters: a company the
  market killed stays dead.
- Players can interact with one through every existing Companies
  system: post contracts to it, buy it out, buy its debt (§18.3),
  spy on it (espionage), and its crew can be pushed into strike
  through the existing strike theater.

### 18.5 Government flavor (per the Companies climate table)
**Fascist:** a *state enterprise* — auto-chartered, fed state
contracts at the cheap state rates, subsidized upkeep (live climate:
Fascist upkeep is halved), first to be nationalized if it embarrasses
the state. **Monarchy:** a *chartered guild* living on royal
patronage and a possible monopoly grant. **Republic:** a *licensed
firm* under fixed law — escrow-enforced, unseizable, boring and safe.
**Collective:** a *workers' co-op* — wages equalized and distributed,
crew effects amplified (live climate: Collective crews 1.5×; for the
NPC co-op this is the equalization + food package of §17, capped as
always). **Oligarchy:** a *merchant house* — near-zero state tax
(live climate: 1%), cornering legal, the company *is* the politics.
**Junta:** a *military supplier* living on fat requisition contracts
(live climate: state contracts +25%). **Feudal:** a *vassal workshop*
on the lord's land at half claim cost (live climate). **Technocracy:**
a *certified firm*, audited on the timer, efficiency from passing.
**Theocracy:** a *temple workshop*, tithed, blessed, selling approved
goods at the faith premium. **Warband:** a *loot crew* paying tribute
and nothing else. **Anarchist:** none — there is no one to charter it
and nothing to charter it with.

### 18.6 State-enterprise conversion — the nationalization interlock (Tyler, 2026-11-27)

ArgutusCompanies is gaining a staged nationalization process
(grounds, notice/cure windows, per-government authorization +
compensation, partial/stake and receivership forms — specced in
ArgutusCompanies, its home plugin; no Companies code changes in the
NPC pass). The NPC-side interlock, named here as a hook point:

**A nationalized PLAYER company can CONTINUE as a state enterprise
instead of disbanding.** If no player appointee is named, operation
passes to the NPC director machinery unchanged — the same daily
cycle (§18.3), with the CEO seat held by a state-appointee NPC
citizen and the company's climate status set to *state-enterprise*.
Its NPC workers KEEP their jobs across the transfer: the ownership
change itself triggers no quit/migration cascade, and wages are
thereafter paid from the state enterprise's treasury under the state
climate row of the trait stack. In short: **state-enterprise
conversion (from ArgutusCompanies nationalization) reuses the NPC
director unchanged** — the director already runs companies whose
"owner" is an abstraction; a state enterprise is one more entry in
the NPC-company bookkeeping, distinguished by its bookkeeping flag,
not by new machinery.

## 19. NPC town building — the planner (Tyler, 2026-11-27)

### 19.1 The TownPlanner (coded as pure logic: `TownPlanner` + `BuildMaterials`)
As a population tier rises, the faction/company's NPCs **build their
own town** from templates, inside owned claims only:
- **Citizen houses** come first — a house's beds *are* housing
  capacity; the §4.2 bed rule and the tier headcount (§16.3) are the
  same number seen from two sides. No houses, no population.
- **Industry shops**, one per industry present among the town's
  workers/companies: Bakery (farming), Smithy (mining), Tackle Shop
  (fishing), Lumber Yard (woodcutting), Guard Post (hunter/security),
  Warehouse (excavation/storage).
- **Civic set:** Market Stall row, Warehouse, and at City tier a
  **Town Hall / HQ annex** — plus the government's **signature
  building** (§19.2).
- Queue order is coded: houses → industry shops → doctrine overlay →
  market stall → warehouse → signature → town hall. One project at a
  time per faction (`building.queue-per-faction: 1`), tier-gated,
  pausable/cancellable by leadership in the GUI.

### 19.2 Government styles — architecture is government, made visible
Layout + primary materials + signature building + road/shop style
(coded as data in `BuildMaterials.styleFor`; roads in §20):

| Government | Layout | Primary materials | Signature building | Shops/roads |
|---|---|---|---|---|
| **Fascist** | Rigid grid | Stone brick, polished stone | Monument + ministry annex | Wide straight 3-wide avenues, shops in uniform rows |
| **Monarchy** | Radial around the keep | Stone brick, banners | Keep / castle hall | Royal market square at the center, 2-wide stone roads |
| **Republic** | Planned civic blocks | Brick, mixed stone/wood | Library + courthouse | Mixed-material shops around a civic square |
| **Theocracy** | Temple-centered, concentric | Sandstone, gold accents | Temple | Pilgrim shops + hostel ring. *Cursed Theocracy: inverted — temple in black/red palette, rings reversed, "pilgrim" shops sell offerings* |
| **Collective** | Communal clusters | Oak wood, hay | Shared granary | Longhouses + communal workshops; **no private shops — one communal store** |
| **Oligarchy** | Dense commercial district | Brick, polished diorite | Market hall | Company HQs and shops dominate; the civic building is deliberately small |
| **Anarchist** | **No planner at all** | Whatever's at hand | None | Citizens self-build small huts near where they work. No grid, no signature, no town hall. The absence of planning *is* the style |
| **Warband** | Palisade camp | Leather, wood, bone | Arena + trophy hall | Loot stalls, dirt paths, everything inside the palisade |
| **Junta** | Fortified barracks grid | Stone, concrete-like smooth stone | Barracks + checkpoint gate | Utilitarian 3-wide roads, checkpoints at claim edges |
| **Feudal** | Manor + scattered fiefs | Cobblestone, oak | Manor house | Each lord's fief is its own village cluster with a mini-style; shops sit in the manor village |
| **Technocracy** | Efficient modular blocks | Smooth stone, standardized palette | Infrastructure hub | Buildings labeled/numbered; infrastructure (roads, storage) is built *first*, housing second |

### 19.3 Doctrine overlays (`TownPlanner`, coded)
Agrarian adds barns/fields/silos (BARN project) · Industrial adds
workshops/warehouses (WORKSHOP) · Mercantile adds shops and a market
hall · Militarist adds walls/watchtowers (WATCHTOWER) · Scholarly
adds a library/school (LIBRARY) · Ascetic *removes* the market stall
row and shrinks every bill's flavor — smaller, plainer, fewer shops.

### 19.4 Hard economy & safety rules (no exceptions)
- **Real materials only.** Every template has a bill of materials
  (`BuildMaterials.bill`, coded) drawn from faction/company storage.
  The planner spawns no blocks. A shortfall posts a **material buy
  contract** on the board (players and §18 companies can fill it) —
  building *creates demand* in the money loop instead of bypassing it.
- **Designated plots only.** Leadership marks a build plot in the
  `/npc` GUI; the planner refuses any plot overlapping **player-placed
  blocks** (the Core placed-block tracker is law: NPC construction
  never replaces, covers, or demolishes a player build) and routes
  around existing structures. **Amendment (§25.7, Tyler ruling
  2026-11-28, NPCs 1.4.0):** a VICEROY player-faction Director with
  the leader's autoplot opt-in may designate the plot itself, inside
  ALREADY-OWNED claims only and passing these same checks unchanged —
  it never claims new land and never touches player blocks.
- **Terrain limits:** flattening is capped
  (`building.max-terrain-delta-blocks: 3`), digging capped
  (`building.max-cut-depth-blocks: 2`), never under a player structure.
- **Slow hands:** builder/hauler workers place blocks at
  `building.blocks-per-hour: 120` per worker. A house is a day's
  project, not a pop-in.
- **Cancellation:** leadership picks at project start (GUI toggle):
  *stay* — the half-built structure remains as-is, unspent materials
  refunded to storage; or *dismantle* — workers take it down and
  refund the placed materials too. Default `stay`.
- **Functional shops:** a completed shop designates its service
  citizen's desk (the Shopkeeper/Broker/Banker physically moves
  there), adds storage capacity for its industry, and becomes the
  place citizens spend that good-type share of their purse (§16.2).
  A bakery is not a decoration — it's where the food money goes.

## 20. Roads — the network layer (Tyler, 2026-11-27)

### 20.1 What gets connected
The planner lays roads **HQ → shops → citizen houses → company HQs →
faction home → claim edge / border gate**, in that priority order, as
population and buildings appear. A road to a neighboring faction runs
only to a **border gate**; crossing into another faction's claim
requires a diplomacy agreement, and the joint segment is a joint
project — road-building as diplomacy content.

### 20.2 Styles (coded in `BuildMaterials.styleFor` / `RoadPlanner`)
Width, material and lighting come from the government style:
Fascist 3-wide polished avenues with lanterns · Monarchy 2-wide
cobblestone to the keep · Republic 2-wide stone brick · Theocracy
2-wide sandstone pilgrim ways · Collective 2-wide dirt paths to the
granary · Oligarchy 3-wide polished commercial streets · Junta
3-wide utilitarian stone with checkpoint gates · Feudal 2-wide
cobblestone between fiefs · Technocracy straight 2-wide smooth stone
on a lighting grid, infrastructure-first · Warband 1-wide dirt paths ·
**Anarchist: desire paths only** — no planner lays them; a path
*forms* where citizens actually walk (worn-path blocks appear on
high-traffic routes), which is the whole aesthetic.

### 20.3 Mechanics (`RoadPlanner`, coded)
- Roads are built like buildings: real materials from storage
  (segment cost = length × style width of road material + lighting,
  `RoadPlanner.segmentCost`), buy contracts on shortfall, workers
  placing slowly, plot-by-plot.
- **Terrain rules:** max step/slope (`roads.max-slope-step-blocks: 1`),
  bridges over water up to `roads.max-bridge-length-blocks: 12`,
  no tunneling through hills or player builds beyond the §19.4 cut
  depth.
- **Benefit — NPC-only:** citizens/workers path and work
  `roads.npc-efficiency-bonus-percent: 10`% more efficiently on
  completed roads. **Player speed is deliberately excluded** from the
  draft: a config gate exists (`roads.player-speed-enabled: false`)
  and stays OFF unless Tyler rules on Q13.
- **Maintenance & decay:** every road length charges daily upkeep
  (`RoadPlanner.maintenance`: money per block + a trickle of its own
  material). Unpaid/unmaintained roads **decay in stages**
  (`RoadPlanner.decayStage`: worn at 7 days, degraded to path at 14,
  gone at 21) — which is not a punishment mechanic, it's a *demand
  engine*: decayed roads are standing work for digger/hauler NPCs and
  standing stone contracts for player miners, forever.

## 21. Logistics — how materials, contracts and suppliers actually connect

Tyler's questions, answered end-to-end: *how do materials reach the
chest, how do job postings work, and why would anyone fulfill them?*
This section is the supply chain the rest of the spec quietly assumed.

### 21.1 The material chest (and its siblings — three stores, never merged)
- Leadership designates chests at the HQ in the `/npc` GUI:
  **[Set Material Chest]**, **[Set Food Chest]**. Three stores exist
  and stay distinct, because they answer to different owners and
  different rules:
  1. **Faction material chest** — building/road materials for §19/§20
     projects of that faction.
  2. **Faction/company food chest** — the §4.3 food draw and §16.2
     citizen food purchases.
  3. **Company storage** — the existing Companies storage (§12
     Companies perks); a company's own build materials and worker
     output live here, not in the faction chest, even for tenants.
- **Haulers move goods between the stores** (§3 Hauler): company
  storage → faction material chest for a joint project is a hauler
  route, with the transfer logged in the hub. Nothing teleports.
- **Deposits arrive three ways:** players put items in directly
  (a direct deposit toward an open project is credited as supply,
  §21.3); the owner's own NPC workers deposit their output (§2.2);
  and **contract deliveries** (§21.2) are delivered *into* the
  material chest and **auto-counted on deposit** by chest scan.
- **Stock view:** the hub's project panel shows the bill as
  *have / need* per material, live from the chest contents — the same
  numbers `TownPlanner` computed the shortfall from.
- **Consumption discipline:** materials leave the chest **only when a
  project phase starts**, in that phase's bill amounts. A cancelled
  project (§19.4) has consumed nothing that wasn't already placed.

### 21.2 Contract postings — the lifecycle (and what they are *not*)
First, a naming law: **ArgutusCore `/jobs` are professions** — a
player's standing occupation that pays on their own work. **Contract
postings are one-off paid tasks** on the Companies contract board.
NPCs interact only with the second. A "job posting" in this spec
always means a contract.

1. **Create (GUI):** a poster — player, faction leadership, company
   board, a citizen (flavor contracts, §2.1), the **TownPlanner**
   (material shortfalls, §19.4), or an NPC company director (§18.3) —
   creates the posting in the board GUI: item × quantity (delivery),
   or a marked area + task (build / guard / clear), reward, deadline,
   urgency tier (§21.3).
2. **Escrow locks:** the full reward is withdrawn from the poster's
   wallet/treasury into escrow *at posting time*. No escrow, no
   posting. This is the supplier's guarantee (§21.3).
3. **Eligibility windows:** the posting opens first to its
   **restricted window** — faction members for faction postings,
   chartered companies first for state contracts (Companies §7) —
   then to **everyone** when the window lapses. NPC companies contest
   on the same terms as player companies (§18.4) — no additional
   window stands in front of them.
4. **Accept:** one acceptor (or a company) claims it; the posting
   locks to them until deadline or release.
5. **Verify:** deliveries are verified by **material-chest scan**
   (the items are in the chest or they didn't happen); build/guard/
   clear contracts verify by area state (blocks placed/cleared in the
   marked area) or time-on-post, as the Companies board already
   specifies for those kinds.
6. **Partial payment:** delivery contracts pay **proportionally per
   batch as it lands** (`DeliveryMath`, coded + tested): delivering
   32 of 128 stone pays 25% of the escrow immediately. A supplier is
   never working 127 blocks deep on trust.
7. **Complete / expire:** completion releases the remainder (and
   posts the §21.3 credit); expiry refunds the *unpaid* escrow to the
   poster — partial work stays paid, because it physically happened.

### 21.3 Supplier incentives — why anyone fulfills a material request
A faction that posts "need 500 stone bricks" is competing for player
time against Jobs, the market, and everything else in the game. The
design pays for that time honestly, in five currencies:

- **Price:** the reward is priced off the **market reference price**
  for the goods plus an **urgency premium tier**
  (`DeliveryMath.urgencyMultiplier`, coded): Standard +0%, Priority
  +15%, Urgent +35%, Desperate +60%. A town hall that *must* finish
  before a war pays desperate prices, and everyone can see it chose to.
- **Certainty:** escrow is locked before work starts and partial
  batches pay as they land (§21.2). A contract is a *guaranteed*
  buyer at a *fixed* price — against DivinityEconomy's moving market
  prices, that certainty is itself worth money to a miner with 500
  cobble in a chest and no buyer today.
- **Visibility:** alerts are **opt-in and job-matched** — a player
  with the Miner job who opted in hears about stone requests, a
  Farmer hears about food/wheat requests, nobody hears about
  everything. Big projects (signature buildings, town halls) also get
  a **bridge/Armada post**, and every project shows live progress —
  **"Town Hall — 62% supplied"** — in the hub and on the project
  plot's sign. People finish things they can see filling up.
- **Credit:** the completed building carries a **plaque/sign naming
  its top suppliers**, and the completion theater post (§10) names
  them too. On a small server, "supplier of the Temple" is a
  reputation that outlives the payment.
- **Standing (access, never power):** repeat fulfillment builds
  supplier standing with a faction, which unlocks only cosmetic or
  access-based things — priority for a market-stall/shop plot,
  priority in tenancy/charter application queues, government-flavored
  commendation titles (Royal Supplier, Friend of the Commune,
  State-Certified Contractor…). **Never** a rate, damage, tax, or
  payout buff: standing opens doors, it does not move numbers (§17's
  cap philosophy applies to reputation too).
- **Standing orders:** recurring needs (food for the food chest,
  torches, road stone) can be posted as **standing orders** — an
  always-open contract at a fixed price that pays per batch on
  delivery, no accept step. This is the steady income a supplier
  builds a routine around, and the steady supply a town eats from.

### 21.4 The NPC fallback — towns never hard-stall, players always win
If a posting sits with **no taker past its fallback window**
(`contracts.npc-fallback-window-hours: 24`), an NPC company (§18) may
supply it — at the director's worse economics: higher effective cost
to the poster (the NPC company charges its margin), slower delivery
(worker rates, §2.2), and only from real stock or its own workers'
output. The fallback exists so a build never bricks because nobody
felt like mining that week — and it is deliberately the *worst* deal
on the board, so the day a player wants the work, the player gets it
(§18.4 supremacy, applied to supply).

## 22. Migration — people vote with their feet (Tyler, 2026-11-27; `MigrationMath`, tested; IMPLEMENTED 1.0.0)

Migration is what QUIT becomes when there's somewhere better to go.

- **Who rolls:** at the daily reset — citizens/workers on the quit
  path (unpaid/food/strike fallout, existing rules), employees of an
  insolvent/dissolving NPC company, citizens under TYRANT status, and
  citizens of a faction where civilians were recently killed
  (atrocity grievance within `migration.atrocity-window-days: 3`).
  On a successful roll they migrate instead of vanishing: **level,
  trait, role and PURSE travel with them** (brain + money drain for
  the origin). Quit-without-migration is unchanged (purse leaves too).
- **Destination scoring** (pure logic): pay reliability (recent
  unpaid days), food security (destination food chest), Dread (lower
  attracts), population tier (higher attracts), distance, wage pull.
  Oligarchy origins/destinations weigh the wage term double (they
  follow the money).
- **Acceptance:** destination auto-accepts under its caps if it has a
  home and room; **ethnostate destinations accept only state-race-
  tagged NPCs** (the race tag matters for doors, still zero perks —
  read from Factions' composition status/race); a faction at war with
  the origin may refuse (and does). Arrival after
  `migration.transit-days: 1` IN TRANSIT (record held inactive —
  implemented via the DISABLED state plus a migration entry; NpcState
  has no dedicated IN_TRANSIT value), spawning at destination HQ;
  destination leader gets an arrival notice and assigns a bed.
- **Exit propensity by government** (multiplier on the base roll):
  Anarchist 2.0 · Republic 1.5 · Oligarchy 1.25 · Collective 1.0 ·
  Technocracy 1.0 · Monarchy 0.75 · Theocracy 0.5 (Cursed variant
  0.25 — nobody leaves the cult easily) · Junta 0.5 · Feudal 0.35 ·
  Fascist 0.35 · Warband 0.15 (thralls don't migrate;
  `migration.thralls-can-flee: false` excludes them entirely unless
  opened).
- **Flow caps:** max `migration.max-per-faction-per-day: 2` per
  origin faction per day — deterioration bleeds a town over days, it
  doesn't teleport-empty overnight. Migrants have a 7-day settle
  cooldown. LOYAL halves migration chance; RESTLESS doubles it.
- **NPC companies migrate too:** a company whose host deteriorates
  (Tyrant host, bankrupt host treasury, repeated distress days,
  war-zone HQ, revoked climate) may RELOCATE tenancy to the
  best-scoring accepting faction (destination approval follows the
  §18 founding matrix; 1.0.0 auto-relocates only to auto-approve
  governments). Its workers follow; **its debt stays on its own
  books** — relocation is not debt evasion. Player companies never
  auto-migrate, but their NPC workers can individually migrate out
  from under a deteriorating player company.
- **Visibility:** the origin leader sees departure reasons in /npc
  (Departures panel: "Left for X: unpaid wages ×2, Dread"), a bridge
  theater line fires for company relocations and any migration wave
  (3+ in a day from one faction), and the Standing panel shows each
  faction's **pull score** so leaders can see why they gain/lose
  people.
- **Interlocks:** migrants leaving can drop the origin below a
  population tier at next recalculation; a citizen migrating out of an
  NPC company's workforce feeds its existing staffing/wind-down
  logic. Migration never moves beds, chests, buildings or claims.

## 23. Implementation record — 1.0.0 (2026-11-27)

Shipped: citizens + workers (Villager entities, PDC-keyed, chunk
reconciliation), service desks opening the existing plugins' GUIs,
daily 04:00 Detroit processing (wages→purses, food, spending, weekly
purse tax, strike/quit/migration), the full ModifierStack live,
autonomous NPC companies (founding when Town-tier + approval rule +
treasury loan all hold; daily director; open-board contract
competition (§18.4, 1.5.50); relocation),
town building from real material-chest stock with buy-contract
shortfalls, roads with maintenance/decay, atrocity (§13.1), Dread
(§13.2), death-purse waterfall (§4.6.1), migration (§22), NPC_EVENT
bridge theater, and the full /npc GUI hub. Both variants build green
with the same test suite.

Documented deviations from the draft text, with reasons:
- **Entities are Villagers on BOTH variants in 1.0.0.** The Paper
  Mannequin route for vanilla citizens (§2.3) is deferred: its 26.3
  API surface for persistent, plugin-managed NPCs could not be
  verified against the pinned build in this pass, and shipping an
  unverified entity type risks the live servers. Professions +
  nameplates carry role/race readability instead.
- **Desk GUIs open by dispatching the player's own command**
  (`/f`, `/company`, `/market`) — the existing GUIs are command-
  opened in all three plugins, so this IS opening the existing GUI.
- **NPC-company contracts are constructed directly** through the
  Companies data API (its GUI/command flows require a Player actor);
  escrow, verification and payout semantics are Companies' own.
- **NPC companies do not expand claims** (no safe NPC claim API in
  Factions' public surface); the director's EXPAND action is treated
  as reserve build-up.
- **Feudal estate split flattens to the treasury** (no two-level
  treasury API, §4.6.1).
- **Company tier/climate in the trait stack is approximated** from
  treasury standing (no public getter, §1.1).

## 24. Phase 8 — v1.1 "Alive" update (Tyler approved all six, with modifications, 2026-11-27)

Status per item: **Gazette and Barks are IMPLEMENTED in the 1.0.0
build** (they ride the existing event log / local chat). Citizen
requests, festivals, caravans and the transport network are SPEC +
pure-logic foundation in 1.0.0 (`TransportMath`, `UpgradeMath`,
`FestivalCalendar`, all tested) with runtime scheduled for v1.1.
Nothing in this section delayed the 1.0 deployment.

### 24.1 Gazette — on-demand only (IMPLEMENTED 1.0.0)
`/npc gazette` (alias `/gazette`) compiles the caller's faction
bulletin from the NPC event log ON REQUEST: hires, deaths + estate
settlements, migrations in/out with reasons, company foundings and
relocations, project starts/completions, strikes, atrocity/dread
events involving the faction. Paged GUI, controller-friendly.
**No daily auto-post. No bridge/Armada posting, ever** — the gazette
is a thing you go read, not a thing that spams you. Server-wide
edition for ops only (console `/npc gazette` or the admin GUI view).

### 24.2 Barks — in-game local only, never bridged (IMPLEMENTED 1.0.0)
Citizens/workers occasionally speak in local chat (radius config
`barks.radius-blocks: 24`) from templates keyed to REAL state:
unpaid muttering (actual unpaid days), migration gossip naming
actual recent migrants and their stated reasons, dread fear lines
(actual owner Dread), guard resolve lines after a real atrocity
against the faction, role flavor. Frequency capped per NPC per day
(`barks.max-per-npc-per-day: 3`), global on/off in config.
**Bridge exclusion is structural:** barks are delivered as direct
per-player messages — never broadcast chat, never written to the
server log, never in any NPC_EVENT format — so the MC Bridge has no
surface that could relay them.

### 24.3 Citizen requests (v1.1)
Citizens post small personal wants to the contract board funded from
their OWN purses (escrowed like every contract): a house plot
upgrade, a specific food/luxury item, a tool. Rewards are purse-scale
money plus standing (cosmetic/access only, per standing rules).
Player-completed; NPC companies may contest them on the open board
like any contract (§18.4). Cap: 1 active request per citizen, reward
capped by purse size — flavor-scale by construction.

### 24.4 Festivals (v1.1; `FestivalCalendar` coded)
Weekly rhythm per government. A shared **MARKET DAY** (config
weekday, default Saturday Detroit) when citizen purse spending
surges (`festivals.market-spend-multiplier: 1.5`) and flavor
contracts increase. Plus ONE signature observance per government,
each with a small config'd mechanical touch and a gathering at the
signature building: Fascist **Parade Day** (gather at monument;
strike-speed down that day) · Monarchy **Royal Feast** (food
consumption up, quit pressure down) · Republic **Civic Holiday**
(extra flavor contracts) · Theocracy **Holy Day** (tithe day;
Cursed variant = dark rite — Dread +0 that day, citizens gather at
the temple; numbers stay tiny) · Collective **Harvest Commune**
(shared food pool efficiency) · Oligarchy **Trade Fair** (market-day
surge ×2, no gathering) · Anarchist **Un-Festival** (random
individual days off that week, no gathering, because obviously) ·
Warband **Glory Day** (guards spar at the arena; loot-stall
spending) · Junta **Inspection Day** (guards at posts, builders
faster) · Feudal **Lord's Banquet** (citizens gather at the manor) ·
Technocracy **Expo** (NPC XP gain up that day). Festival state shows
in the /npc hub. All bonuses small and capped — festivals are
rhythm, not a faucet.

### 24.5 Caravans + competitive inter-roads (v1.1)
- **Caravans:** hauler NPCs physically travel routes between ALLIED
  factions carrying real goods from origin storage against a trade
  contract. Cargo is real and losable.
- **Mob protection:** caravans travel with GUARD ESCORTS (guard NPCs
  assigned per caravan; count scales with cargo value, config).
  Maintained/lit route segments lower hostile-mob engagement (mobs
  still spawn; escorts engage; haulers fall back toward the nearest
  guard post/waystation). Road projects may include **waystations /
  guard posts** at intervals on long routes (in the bill of
  materials). A caravan that loses its escorts flees or abandons
  cargo per config (partial loss) — it never silently teleports home.
- **Competitive inter-roads:** cross-faction segments (diplomacy
  corridor agreement still required) are awarded as BUILD +
  MAINTENANCE contracts that companies BID on — player companies in
  the first window, NPC companies after, same supremacy rules. The
  winner builds from real materials and earns the per-caravan toll
  share plus the recurring maintenance contract. Factions may also
  self-build. **Road quality grade** per segment (surface / lighting
  / maintenance state) feeds caravan speed + safety, MIGRATION
  destination scoring (well-connected towns attract people), and
  trade-contract availability. A public **best-roads board** in /npc
  ranks networks — income is part of the competition (§24.6).

### 24.6 The transport network — roads, bridges, tunnels, subways; TOLLS first-class
**Roads are physically built by NPC builder workers, segment by
segment, from real materials** — for faction-internal roads and for
company-won inter-road contracts alike (the winning company's NPC
crews build it). Player/company/faction self-build remains an
option; NPC construction is the default path. A ROUTE is a list of
segments; **each segment has a mode** and costs/safety/fares
aggregate per segment.

**Tolls are a first-class mechanic.** Every inter-road (and
optionally faction border roads) gets a **TOLL POST** in its bill of
materials — a small booth/gate structure at each end and at faction
border crossings, with the rate sign-posted at the booth.
- **Who pays:** (a) caravans — toll deducted from the trade
  contract's value at each crossing, automatic; (b) PLAYERS crossing
  a toll post on a route they don't own — small per-crossing fee from
  their Vault wallet. **Soft toll:** no hard movement block, no
  barriers, no micro-debt — a broke traveler passes with a chat
  notice (`tolls.charge-players: true`, `tolls.block-on-unpaid:
  false`).
- **Exemptions/discounts:** owner-faction members free · builder
  company's members/employees free · allies 50% (or per the corridor
  agreement) · neutral full rate · enemy factions: routes unusable
  in declared war; a crossing that somehow happens pays ×3.
- **Rates:** set by the route owner in the /npc transport panel,
  capped per segment grade and mode (§24.6 ladder) — better grade =
  higher allowed toll. **Revenue split** default 60% builder/
  maintainer company / 40% host faction when a company holds the
  contract; 100% to the faction for self-built routes (config).
  Toll income is a transfer from travelers/caravans — never spawned.
  Tolls, split and crossing counts show in the roads panel and the
  best-roads board.

**TUNNELS:** NPC builder/digger crews excavate real tunnels between
two points (town↔town, town↔mine, faction↔faction under the same
corridor rule). Excavation PRODUCES spoil (stone/dirt/gravel) hauled
to the origin material chest — digging feeds the building loop.
Lining/supports consume wood + stone by length × cross-section
(default 2×3 bore, config). Slower build rate than roads (config).
Depth band config (y −40 to surface−8). Hard rules inherited: never
through player-placed blocks, stop-and-report on lava/water breach
(project pauses, posts a support/flood contract), no surfacing
inside foreign claims. **Covert tunnels** under foreign-claimed land
without a corridor are siege/espionage projects: allowed only during
declared war (or via a Factions espionage layer if one ever exists —
hook point: `FactionsHook.atWarBetween` + grievance recording),
with a daily discovery roll scaled by the defender's guard posts;
discovery = grievance + the tunnel collapses at the border segment.

**SUBWAYS:** a tunnel + rail project — powered rail, STATIONS (a
town-planner building type: government-styled entrance at each
endpoint town), minecart travel for players, chest-minecart freight
for caravans-by-rail. Fastest + safest mode; highest cost
(iron/rails/redstone in the bill). Stations want a stationmaster
desk citizen at Town+ (existing desk system). Migration and
caravans may route via subway, paying fare like tolls.

**BRIDGES:** crossings over water/ravines/gorges, standalone or as a
segment inside a road route. Government-styled deck/railings/
lighting. Span tiers (config): wood ≤8 unsupported · stone ≤16 with
pylons · iron ≤32 with pylons; longer crossings put pylons into the
floor at intervals (pylon cost in the bill); a floor too deep or
lava = refused with a clear GUI message (stop-and-report, same as
tunnel flooding). A bridge is a **chokepoint**: optional GATEHOUSE
upgrade (gate the owner opens/closes to non-exempt travelers;
gatehouse guards use existing guard rules); in war a bridge is a
named strategic target that degrades down the grade ladder under
enemy action (hook point: Factions war actions — wiring depth is a
1.1 call), and closing your bridge is the legal way to seal a border
(transit agreements suspend while closed; no refund owed for war
closure). Bridge upgrades: widen, surface ladder, railings→
parapets, lighting, gatehouse, covered roof (sun shelter — flavor
for undead travelers, no perks), drawbridge segment (iron tier,
redstone bill, opens/closes the crossing entirely).

**The numbers ladder (Tyler, locked; `TransportMath`, tested):**

| mode | build cost | mob danger | fare cap | upkeep |
|---|---|---|---|---|
| ROAD | 1.0× | 1.0× | 1.0× (`fares.cap-road`) | 1.0× |
| BRIDGE | 2.0× | 0.7× | 1.5× | 1.25× |
| TUNNEL | 3.0× | 0.35× | 2.0× | 1.5× |
| SUBWAY | 6.0× | 0.1× | 3.0× | 2.5× |

Grade scales WITHIN the cap (cap × grade factor 0.25–1.0): a
decayed tunnel cannot charge paved-subway prices. The economic
logic, stated plainly: **capital cost and safety are what the
traveler pays for.** Routing preference at equal fares is encoded —
subway > tunnel > bridge > road — so the market prefers safer modes
when price is equal. Strategic identity: roads = cheap, open, risky,
tollable everywhere · tunnels = expensive, hidden, siege-relevant,
sunlight-free (Vampire/undead and Dwarf affinity is FLAVOR only —
no race perks, standing rule) · subways = premium infrastructure,
the Technocracy prestige project, strongest migrant/trade pull per
link · bridges = the defensible chokepoint.

### 24.7 Expansion & upgrades (`UpgradeMath`, tested)
Routes grow after they're built, by NPC crews from real materials,
initiated from the /npc transport panel with a full bill preview +
confirm:
1. **EXTENSION** — lengthen from an endpoint to a new destination,
   or a BRANCH/spur from a midpoint. Extensions attach to the parent
   route: same operator/concession holder, same fare structure, toll
   posts at new border crossings. Cross-faction extensions need the
   corridor agreement for the new segment only.
2. **UPGRADE IN PLACE** — roads: widen (1→2→3), surface ladder
   (dirt → gravel → stone → paved), lighting, waystations. Tunnels:
   widen bore (2×3 → 3×3 → 3×4 freight), lining, refuge alcoves +
   lighting. **MODE CONVERSION:** a tunnel upgrades INTO a subway —
   pay the rail bill + stations, keep the bore (dig now, rail
   later). Roads cannot convert to tunnels — you dig a new tunnel
   and the road stays as the free surface alternative, which creates
   real route competition between the old road operator and the new
   subway operator.
- Each upgrade step raises segment GRADE (→ fare cap, caravan
  speed/safety, routing weight). During works the grade is
  temporarily REDUCED but the route stays open unless the owner
  closes it (config default open).
- **Costs are DIFFERENCE bills** — widening pays the added width,
  conversion pays rails + stations, never the bore again.
- Rights: route owner or contract-holding company may upgrade;
  company-proposed inter-road upgrades above a config cost
  threshold need host-faction approval. Cumulative invested totals
  are stored per route and count into concession buyout/wind-down
  value. Upgrades decay from their new grade by existing
  maintenance; an unmaintained upgraded segment degrades stepwise
  (paved → worn → dirt-grade) rather than vanishing — surface/width
  are built attributes, grade is the maintained state on top.

### 24.8 Infrastructure requests (`UpgradeMath` request math, tested)
A faction that does NOT own a route can formally request one, from
the /npc transport panel, posted to the contracts board with
escrowed funds like every contract:
1. **COMMISSION** — "build us a tunnel/road/subway": endpoints, mode,
   escrowed max budget. Companies bid openly — player and NPC
   companies on the same terms (§18.4). Ownership terms stated up front: **requester-owned**
   (winner paid the bid as a build contract; requester owns + sets
   fares; winner may bid separately for maintenance) OR **concession**
   (winner builds partly on own capital, owns concession + fares for
   a config term, then it reverts).
2. **EXTENSION REQUEST** — aimed at an existing route's owner:
   "extend your tunnel to our border." Owner approves / denies /
   counters (cost-share % and fare-split %; defaults: requester pays
   the extension's build bill, new-segment fares split 50/50). On
   approval it becomes an extension project under §24.7 (inherits
   operator); the requester is locked to its escrowed cost-share.
   Corridor diplomacy still applies.
3. **TRANSIT REQUEST** — no building: "let our caravans/citizens use
   your tunnel." Per-use fare or flat periodic access fee. Granted
   transit is a recorded agreement: revocable on war declaration
   (enemy transit dies automatically), revocable otherwise with a
   config notice period and pro-rata refund of prepaid fees. War
   closure of a bridge (§24.6) suspends transit with NO refund owed.
Rules: requests expire (config days) with escrow refunded in full;
open requests per faction are config-capped; requests are PUBLIC by
default (`transport.requests-public: true`) — infrastructure
intentions are strategy information, and rivals can see who's
connecting to whom. Bridge theater fires when an extension/
commission is APPROVED and when a major link completes — never for
mere postings. Denials need no reason. NPC companies may answer
commissions as builders when the director has idle capacity (a
director extension in 1.1, same supremacy rules).

### 24.10 Route nationalization hooks (design note, Phase 8)

Route nationalization is specced into ArgutusCompanies alongside
company nationalization (§18.6). The transport side exposes three
things, by design:

1. **Control evidence.** Per route, the transport data model can
   report: segment **territory ownership %** (share of segments
   inside the claimant faction's claims), **security staffing %**
   (share of waystations/gatehouses staffed by that faction's
   guards), and the **concession holder**. ArgutusCompanies'
   nationalization case file consumes exactly these three numbers
   as its control precondition (territory / security / company) —
   route records therefore carry operator, segment claim ownership,
   and staffing fields from the start.
2. **Receivership continuity.** A route under state receivership or
   seizure KEEPS OPERATING: NPC maintenance crews and toll
   collection continue under the new operator identity with no
   route data loss. An operator change is an operator-field
   transfer, never a rebuild.
3. **Political-risk routing input.** Caravan/migration routing
   scoring accepts a political-risk penalty input per route owner
   (hook/config on `TransportMath.routeScore`): routes owned by
   high seizure-risk factions are less preferred. The seizure-risk
   index itself lives in ArgutusCompanies; the transport layer only
   consumes the number.

### 24.9 Veterans & memorial wall (v1.1; `FestivalCalendar.veteranTitle` coded)
Seniority by days alive + employed (config thresholds: Elder 14d,
Ancient 30d). Veterans give a small training aura — same-owner new
hires level slightly faster, capped (`veterans.training-aura-max-
percent: 10`), inside ModifierStack discipline. Long-lived citizens
carry a title suffix in nameplates ("the Elder" / "the Ancient").
Veteran + death + migration history surfaces in a Memorial/Hall view
in /npc (the 1.0 Memorials panel is its seed) and, when a town hall
exists, a physical plaque list — sign text with names — at the hall.

## 25. Phase 9 — NPC factions, and players who join them (Tyler, 2026-11-27)

Phase 9 scope (REVISED, Tyler 2026-11-27): **NPC factions are FULLY
SIMULATED factions, deliberately weaker than player ones** — no
fenced-off mechanics. An NPC faction uses the ENTIRE stack:
citizens, workers, companies (founding + director-run), towns /
roads / the transport network, contracts, migration in/out,
festivals, estates, Dread/atrocity exposure, and nationalization law
(both as actor where its government allows and as target). It is a
real faction in every system, run by the **Faction Director** on the
daily cycle. It is weaker BY NUMBERS, all in one config block
(`npc-faction.*`, `FactionDirectorMath.Handicap`, tested):

- Claim cap ≈ **1/3** of the player cap; citizen cap lower (default
  15 vs the player-faction caps).
- **Director competence handicap:** build/project cadence ×0.7;
  company bids worse (an additional −10% on top of the NPC-company
  bid penalty); expansion decisions only every N days (default 3)
  instead of daily opportunism.
- **No offensive war declarations against player factions** (defense
  always; wars vs other NPC factions allowed); no offensive
  espionage/coups against player factions (flavor events only).
- **Temperament, not subsidy:** treasury income rules are identical
  (stipends/taxes normal), but the Director keeps larger reserves
  (reserve-ratio config) — it grows slower because it plays
  cautious. **No spawned resources or money anywhere** — the
  handicap is behavioral and caps, never secret subsidies or taxes.
- **Founding/seed:** config-defined starting settlements (count,
  government, biome/distance rules from player HQs), plus the
  emergent path: a large enough factionless migrant pool + a wealthy
  NPC CEO may found one.

Player membership + the rank ladder + graduation/regency (§25.1–
25.6) stand as designed; **a graduated NPC faction sheds the
handicap block** as it becomes a player faction (caps/handicaps
lift at the config rate — `liftedClaimFraction`, tested). The same
Director class also serves PLAYER faction leaders as a mandate-
scoped aide (§25.7) including state companies (§25.8).
`ContributionMath` + `FactionDirectorMath` are coded and tested in
1.0.0 as pure logic; the runtime is Phase 9.

### 25.1 Joining
Players join NPC factions through the normal Factions join flow,
subject to the NPC faction's own acceptance rules — its government
and composition: an NPC **ethnostate** settlement accepts only
state-race players; melting-pot settlements accept anyone. Same
rules as player factions, no special door. One player holds
membership in an NPC faction OR a player faction, never both (the
existing Factions one-faction rule, unchanged).

### 25.2 Rank progression by contribution
Players climb the existing Factions ladder — **Recruit → Member →
Officer → Leader** — by CONTRIBUTION, scored from records that
already exist (`ContributionMath`, defaults below; all config):

| Source | Points |
|---|---|
| Tenure | 2 / day |
| Taxes paid to the faction | 0.01 / unit |
| Contracts completed for the faction | 25 each |
| Materials supplied to its projects (supplier-credit/plaque data) | 0.1 / unit |
| Caravan / route work | 15 / run |
| Defense (guard-duty contracts, war defense participation) | 20 / action |

Promotion thresholds per rank are config, and every rank has a
**minimum tenure** — points alone cannot rush it: a fresh join
cannot trigger graduation quickly, by construction. The Director
executes promotions at the daily reset when thresholds are met and
announces them (theater line + gazette entry). **Demotion only**
for atrocity/outlaw status or long inactivity (config days) —
never arbitrary, never by another player's say-so.

### 25.3 Power follows rank
Officers of an NPC faction gain real levers: approve/deny citizen
requests (§24.3) and transit requests (§24.8), set building-queue
priorities from the Director's proposed list, and PROPOSE (not
unilaterally start) wars and alliances. The Director remains the
executive for everything unassigned.

### 25.4 Graduation — the top of the ladder
A player who reaches the leader rank becomes the faction's actual
leader. The faction **GRADUATES**: thereafter treated as a player
faction — its claim cap rises from the NPC cap toward the normal
cap at a config rate, player-supremacy restrictions lift (it may
declare wars, run coups — a player now answers for it), and the
Director demotes itself to **ADVISOR**: it keeps running daily
operations (payroll, building, contracts) under the leader's
standing settings, and the leader can override any Director
decision in the /f and /npc panels. The NPC founder-leader retires
to a veteran citizen; the memorial/hall record notes them as
founder.

### 25.5 Regency
If the graduated player-leader is inactive beyond a config
threshold (default 14 days), the Director resumes executive control
as **REGENT**: caps freeze at current claims — no expansion, no
wars — and the faction idles safely until the leader returns
(control restores automatically) or formally abdicates (Director
resumes full NPC-faction control; NPC caps re-apply to NEW claims
only — existing land is never stripped). The control state machine
is `ContributionMath.controlFor`: DIRECTOR → (graduation)
PLAYER_LEADER → (inactivity) REGENCY → (return) PLAYER_LEADER /
(abdication) DIRECTOR.

### 25.6 Guards against abuse
- Joining cannot loot the treasury: treasury permissions follow the
  existing Factions rank permissions — recruits get nothing.
- Minimum tenure per rank (§25.2) blocks fast graduation.
- A member who commits atrocities against the faction's OWN citizens
  accrues Dread as an insider; at high insider Dread the citizens
  may trigger a Director-led **expulsion vote** — the settlement can
  throw out a tyrant member, the mirror of the general strike.
- Leaving/graduating follows normal faction-leaving rules.

### 25.7 The Faction Director for PLAYER leaders (same class, mandate-scoped)

Every PLAYER faction leader may appoint the Faction Director as an
aide. ONE Director implementation serves NPC factions (full-auto,
§25) and player factions (mandate-scoped) — inputs are faction
state + mandate + (handicap block | leader policy); outputs are the
same action vocabulary as the company director (hire, post contract,
queue project, found company, approve request), executed through
the same managers (`FactionDirectorMath`, tested).

**Mandate levels** (leader-set in the /f panel, revocable instantly,
default OFF):
- **OFF** — nothing.
- **ADVISOR** — proposals only: a daily briefing (gazette-style
  panel): payroll health, food days, migration in/out + reasons,
  project status, suggested actions the leader one-click approves.
- **STEWARD** — advisor + executes STANDING ORDERS within leader-set
  budget caps: keep the food chest above X days via buy contracts,
  wage-shortfall alerts, maintain roads to grade ≥ X, auto-approve
  citizen requests under a value cap, post material contracts for
  active projects.
- **VICEROY** — steward + proactive management: hires citizens
  toward a leader-set population target, queues buildings from the
  leader-approved plan list, manages state companies (§25.8).

**AMENDMENT — AUTO-PLOT + AUTO-PLAN (Tyler ruling, 2026-11-28 13:05
EST, explicit; shipped in NPCs 1.4.0 / 1.4.0-hybrid1):** Tyler
deliberately overruled his earlier locked rule that leadership must
designate every build plot and approve every plan for player
factions — but ONLY as a leader opt-in, scoped exactly as follows.
At **VICEROY** mandate, a player-faction Director may now:
- **AUTO-PLOT** (toggle `/npc director autoplot on|off`, hub parity;
  default OFF): when a queued/needed project has no designated plot
  that fits, select a plot inside the faction's **ALREADY-OWNED
  claims** (survey outward from HQ/home), passing the EXISTING
  planner checks unchanged (§19.3): no player-placed blocks (Core
  placed-block tracker is law; the runtime applies the build
  engine's conservative occupancy rule, §19.4 named gap), terrain
  delta within `building.max-terrain-delta-blocks`, cut depth within
  `building.max-cut-depth-blocks`, inside owned claims only, no
  overlap with existing structures/plots. Nearest valid plot to HQ
  wins. **This does NOT change the claims rule: the Director NEVER
  claims new land — claims stay queue-only at every mandate.**
- **AUTO-PLAN** (toggle `/npc director autoplan on|off`, hub parity;
  default OFF): auto-approve and queue projects from the **STANDARD
  government template set only** — the TownPlanner queue (houses →
  industry → doctrine overlay → market stall → warehouse →
  signature → town hall, in the faction's government style).
  **Custom/player-captured Core blueprints still require explicit
  leader/officer approval as before.**
Both toggles are meaningless below VICEROY (lower mandates ignore
them). Every auto-plot/auto-plan action is written to the Director
activity log and the faction ledger like all Director actions;
auto-plot is undoable (restores the prior plot designation), and
turning a toggle off stops future auto actions while in-progress
builds finish (existing revocation semantics). **Hard limits
unchanged:** never overspend the leader-set budget caps, never spawn
materials (shortfalls still post buy contracts), never declare war /
change government / claim land / dismiss NPCs. No locked economy
numbers changed.

**AMENDMENT EXTENSION — AUTO-CHEST (Tyler ruling, 2026-11-28 15:13
EST, explicit: "Build auto-chest into the Director"; shipped in
NPCs 1.4.1 / 1.4.1-hybrid1):** an extension of the 13:05
auto-plot/auto-plan ruling, in the same scoped shape. At **VICEROY**
mandate, a player-faction Director may now also:
- **AUTO-CHEST** (toggle `/npc director autochest on|off`, hub
  parity; default OFF): when the faction's food store and/or
  material store is **not designated**, survey **EXISTING** chests
  inside the faction's **ALREADY-OWNED claims** near HQ
  (`director.autochest-search-radius-blocks`, default 66) and
  designate the nearest eligible chest for the missing slot(s) —
  one chest may fill both slots (the NPC-faction seed precedent,
  §25/§32). **It NEVER overrides an existing designation, and it
  NEVER places a chest block** — designating existing chests only;
  placing blocks in a player base is outside the ruling. The toggle
  is meaningless below VICEROY. Every auto-chest action is written
  to the Director activity log like all Director actions and is
  undoable (undo kind `CHEST` restores both prior store
  designations); turning the toggle off stops future
  auto-designations while designations already made stay. All hard
  limits from the 13:05 amendment stand unchanged.

**Hard limits at every mandate (never config-relaxed):** the
Director NEVER declares war, never files nationalization, never
changes government/doctrine, never spends above its per-day budget
cap (config + leader-set), never dismisses or kills NPCs (no Dread
generation — a director cannot purge), and **never casts, alters or
pre-fills a player's ballot** — player suffrage (§25.10) defaults to
abstention and belongs to the player alone — and **never campaigns
against its own faction's player members** in any vote: the
Director serves the faction, outcomes included (§25.10). Every action is logged in the
faction ledger + a director activity view; the leader sees exactly
what it did and can undo reversible actions. When the leader is
online and active, steward/viceroy execution pauses for items above
a small auto threshold (config) — it works the night shift; it
doesn't compete with the boss.

### 25.8 State companies (Director-founded, for the state)

At STEWARD+ the Director can set up companies FOR THE STATE where
the government makes that relevant — founding itself requires
VICEROY or a one-click leader approval of an advisor proposal:
Fascist state enterprises · Collective co-ops · Junta military
suppliers · Theocracy temple workshops · Monarchy crown companies ·
Feudal lord's household companies · Technocracy certified firms.
Founded with treasury loans under Companies law (open competition
per §18.4; state-enterprise climate per §18.6),
under leader-set policy: industry whitelist, max simultaneous state
companies (default 2), budget cap per founding. **Asymmetry, by
design:** Republic/Oligarchy states do NOT found companies (their
directors manage charters/contract priorities instead); Anarchist
has no state and no state companies, and its director caps at
STEWARD mandate ("coordinator" flavor).

### 25.9 NPC-faction politics — voting, coups, civil wars, alliances (`PoliticsMath`, tested)

NPC factions have a full INTERNAL political life. The §25 handicaps
apply to caps/economics/war-with-players; **politics is not
handicapped away.**

**Voting + leadership change, per state form** (mechanism matches
the government; PLAYER members of the faction vote under the
franchise table in §25.10): Republic — scheduled elections (config interval,
default 14 days) among citizens+officers; incumbents can lose ·
Collective — assembly votes on leader + major policies, at
intervals and on demand (crisis) · Technocracy — council review:
the leader is the highest-"score" citizen and changes when
outscored (ties to the council-skill mechanic) · Monarchy —
hereditary/appointed succession on death (NPC death matters: a king
can die in a raid) or abdication; heir = highest-standing officer
citizen · Feudal — lord moot: vassal-lords (senior citizens) elect/
depose the high lord at low loyalty · Theocracy — conclave on the
high priest's death/disgrace (a leader-committed atrocity =
disgrace); Cursed variant: the "god" chooses — random among senior
cultists, theater-heavy · Fascist — NO elections: leadership changes
by purge/coup or the leader's death; a successor emerges from the
officer corps with a loyalty reshuffle · Junta — officer-council
votes, frequent and cheap (juntas churn) · Warband — challenge: the
strongest guard/officer may challenge the chief after a lost war or
high Dread; outcome by combat-power comparison (abstract roll
weighted by guard strength/loyalty); loser dies or is exiled
(migration out) · Anarchist — no leader to change: rotating
spokesperson (flavor), decisions by citizen consensus roll.

**Leader personas.** Every NPC leader carries a policy profile —
BUILDER / MERCHANT / MILITANT / MISER / PIOUS / POPULIST — a small
enum with director-setting effects (reserve ratio, build cadence,
company founding appetite, toll posture, migration openness;
`PoliticsMath.personaEffects`). Leadership change = persona change
= visibly different faction behavior, reported in nameplates and
the gazette ("Argutus Minor elects a MERCHANT council — tolls fall,
contracts rise").

**Coups.** Trigger pressure accumulates at the daily reset: high
leader Dread (purges make officers fear they're next), mass
unpaid/strikes, a lost defensive war, leader-atrocity backlash, a
MISER leader's swollen personal purse (purse data reused). The
daily chance composes base-by-government (Junta/Fascist/Warband
high; Monarchy/Republic low) × pressure × cohesion — Factions
composition applies, so an NPC ethnostate is harder to coup,
mirroring player rules (`PoliticsMath.coupChance`). Outcomes by
margin: **success** (leader replaced; persona changes; government
may shift within a config-allowed set — e.g. Republic→Junta after a
military coup) · **failed** (plotters executed/exiled — Dread +,
citizens die: a real population cost) · **escalation** to civil war.
Players may fund a coup through the espionage layer if Factions
espionage supports foreign factions; otherwise the hook is a
player-funded **"support opposition" contract** that adds to coup
chance — deniable, grievance if attributed.

**Civil war.** When a coup fails big, or a faction's internal split
meter (racial clusters in melting pots, lord-vs-crown in Feudal,
faith split in Theocracy) crosses threshold, the faction SPLITS:
the splinter takes a config share of citizens (by home-cluster
geography) and edge claims (`PoliticsMath.splitShares`), forms a
NEW NPC faction (government = the rebels' form — military rebels →
Junta, faith rebels → Theocracy), and the two go to WAR. NPC-vs-NPC
war is fully allowed: guard battles at claims, raids, and civilian
risk under the normal atrocity rules for NPC actors too (NPC
factions committing atrocities accrue infamy/grievances in the same
ledgers). Cap interaction: splinters draw from the same server
NPC-faction cap pool; a full pool makes the splinter a **rebel
camp** instead (temporary; win independence or dissolve in config
days). **Players can intervene:** recognize either side (recognition
= which one your diplomacy treats as legitimate), fund/contract
with either, offer mediation (a diplomacy action adding peace
chance), or exploit it — migration pull rises as refugees flee BOTH
sides toward peaceful factions, including player ones: civil wars
are a population windfall for stable neighbors. Peace: daily chance
rising with exhaustion (`PoliticsMath.peaceChance`); outcomes =
reunification (winner's government/persona), permanent split, or
one side destroyed (citizens migrate or die by the normal rules —
no mass-delete).

**Alliances with player factions.** NPC factions run real diplomacy
with players: they PROPOSE and ACCEPT alliances on a director
diplomacy score (trade volume, migration balance, shared enemies,
government compatibility — `PoliticsMath.diplomacyScore`), with
Factions' composition/kinship locks in full: **an NPC ethnostate
will not ally a different-race ethnostate, period.** Alliance
effects are the standard Factions bundle (transit auto-granted,
caravan priority, mutual DEFENSE — an attacked player ally receives
guard escorts/defensive forces per the NPC ally's means, and vice
versa). An NPC ally joins a player's OFFENSIVE war only under a
**full pact** — a distinct, rarer agreement requiring a high
diplomacy score + compatible governments (`fullPactEligible`); the
no-offensive-war handicap otherwise stands. Leadership change can
renegotiate or renounce alliances (persona-driven: a new MISER
breaks expensive pacts; theater + notice period per Factions
diplomacy rules). NPC-vs-NPC alliances also occur.

**Cadence targets (config probabilities tuned to these):** a
leadership change somewhere every week or two; a coup attempt
rarer; a civil war a server event — maybe once a season. NOT
constant churn. Elections, coups, civil-war outbreak/peace and
alliance signings are bridge-worthy theater + gazette material
(unlike barks, §24.2).

### 25.10 Player suffrage — members who join NPC factions VOTE (Tyler, 2026-11-27)

A player who joins an NPC faction (§25.1) is a citizen of it for
franchise purposes: they vote in **every vote that faction's
government holds**, on the same franchise rules as its citizens.
Joining an NPC faction and then watching its politics happen
around you would be a spectator sport — this makes membership
mean the ballot too.

**The ballot (GUI-first, like everything):** while a vote is open,
the ballot appears in the `/f` panel (highlighted entry, options
as buttons with the question and the deadline) and the player
gets a **login notice** ("Your faction is voting: <question> —
ballot open in /f"). One ballot per vote; a vote can be changed
until the window closes. **Voting window = config hours**
(`politics.player-vote-window-hours`, default 36) and the window
MUST span at least one daily reset — the 04:00 cycle never closes
a vote before every member has had a full day to see it, so
working players are not disenfranchised by the reset clock. NPC
citizen votes resolve at the same close (citizens don't need a
window; the window exists for players).

**Franchise by government** (mirrors the §25.9 succession table —
the same body that picks leaders hears the players):

| Government | Player-member franchise |
|---|---|
| Republic | **All members** vote in leader elections + referendums |
| Collective | **All members** vote in assembly measures + leader votes |
| Technocracy | The player's **real Skill totals** count into the council-score electorate (their /skills numbers are their vote weight input, exactly as a citizen's score is) |
| Feudal | **Officers and above** vote in the lord moot — the moot voters are the levy knights/officers of the Military System (Factions SPEC, Military addendum): claim-holders on the knight track + officer citizens |
| Theocracy | Conclave votes belong to the faithful: player members **of the state faith** vote (ArgutusFaith present); members not of the faith do not |
| Junta | **Officer-rank** members vote in council — Junta suffrage has its mechanism in the Military System (Factions SPEC, Military addendum): council votes belong to enlisted officers (Lieutenant+ on the rank ladder; the council IS the officer corps) |
| Anarchist | **All members** vote in consensus rolls — and for players the roll is a REAL ballot input, not the citizens' abstract consensus roll |
| Fascist / Monarchy / Warband | **No elections exist, so no votes.** Stated plainly: nobody in these factions gets a ballot, citizen or player. A player member's influence runs through rank and the graduation ladder (§25.2/§25.4) — climbing to officer/leader — never through a vote that never comes |

**Rank gates** follow the citizen equivalents consistently:
where a franchise is rank-gated (Feudal moot, Junta council), the
§25.2 ranks map one-to-one (Recruit < Member < Officer < Leader);
where citizens-recruits would be excluded, player recruits are
too. A Theocracy's faith gate needs the Faith addon; without
ArgutusFaith installed, the conclave franchise falls back to
officer+ members (no faith data exists to gate on — modularity
rule, FAITH-SPEC §F12).

**Weight: one member, one vote.** Citizen votes resolve as
**population-share blocs** per the §25.9 politics math (the
citizenry's preference distribution applied to its headcount);
player votes are **individual ballots added after the blocs are
computed**. In a small faction a handful of player members can
genuinely swing a close election. That is intended — it is the
mechanical reason to recruit players into an NPC faction, and
the reason an NPC faction's Director courts its player members.

**NO PLAYER PRIVILEGE IN THE COUNT (Tyler's ruling, 2026-11-27 —
hard principle).** A player member's vote is exactly one vote:
never weighted, never a tiebreaker-by-status, never vetoed into
effect by the Director. **If the citizen blocs outvote the player
members, the result stands — full stop.** No recount mechanics,
no "leader's prerogative" override in any government whose
franchise produced the result, no quiet Director thumb on the
scale. "If the NPCs outvote the player, then that's how it is —
just get more powerful and sway people to your side."

**Influence is the game — and it is earned through the existing
systems only.** A player member who wants different outcomes has
exactly the levers the simulation already runs on:
- **Rank and contribution standing** (§25.2) — the franchise's
  rank gates and the member's standing with the citizenry.
- **Prosperity the citizens can feel** — pay reliability, food
  security, low Dread: the same inputs as migration scoring
  (§22 pull score). A member whose contracts keep the town fed
  and paid is campaigning every day without calling it that.
- **Ideology/faith campaigning** where those systems exist — a
  player may fund and run persuasion through the §26 propaganda
  mechanics (and Faith missionary equivalents) at the **same
  costs and the same attribution risks** as NPC actors. No
  player discount, no player stealth bonus.
- **Delivery** — contracts completed and defense provided shift
  citizen satisfaction blocs (below).
- **Recruiting more PLAYER members** — each new member is a real
  vote. Organizing is a legitimate path to power; a faction with
  six organized player members wins votes a lone member loses.

**Citizen blocs are PERSUADABLE, not fixed.** `PoliticsMath`
bloc shares drift over time under sustained satisfaction (pay,
food, safety, Dread) and sustained propaganda pressure — slowly,
on the same pacing discipline as ideology (§26: season-scale,
never a same-week flip from one speech). "Sway people to your
side" is a real multi-week project with visible movement in the
gazette's reported shares, not a button and not a bribe menu.

**The loss is reported plainly.** When player members lose a
vote, the results/gazette line shows their side's share like any
other ("player members voted 1–4 against; the measure carried")
— their votes were real, and the loss is real too. No softening,
no asterisk.

**What's on the ballot** (whatever the government actually
decides by vote): leader elections (Republic/Collective/Junta
council/Feudal moot/Theocracy conclave), ideology and faith
**referendum** events (§26 movements reaching a vote; FAITH-SPEC
settlement pressure reaching one), **civil-war mediation /
recognition stances** (which splinter the faction recognizes,
whether to mediate), **alliance approvals** where the government
requires consent (Republic/Collective ratify; others per §25.9),
and **expulsion votes** — the tyrant-member case: a member (NPC
officer or PLAYER) whose conduct triggers an expulsion motion is
voted on by the franchise. Expulsion of a player member by vote
is real: they lose membership and rank (contribution record kept;
rejoining starts at Recruit). The same ballot that empowers
players can remove one — due process is the ballot itself.

**Turnout is shown, split.** Results are theater/gazette material
(§25.9 cadence rules) and the published result always reports
turnout in two parts — the citizen share AND the player votes,
listed separately (" carried 61% of citizens; player members
voted 3–1 for") — so a player SEES their vote in the count.
Abstentions are counted as abstentions, never silently assigned.

**Abstention is the default.** No auto-vote, no "the Director
votes your likely preference," no nagging beyond the one login
notice per vote. The Director NEVER list (§25.7) carries the
matching hard rule: a Director never casts, alters or pre-fills
a player's ballot — including under REGENCY (§25.5), where the
Director administers the vote (opens it, counts it, publishes
it) but touches no player's choice.

**Interactions.** GRADUATION (§25.4): once a player leads the
faction it is a player faction and §25.10 no longer applies —
the leader IS the government; remaining player members vote
under the player-faction government's own Factions rules, not
this section. A player member who is ALSO the subject of an
expulsion ballot does not vote on their own expulsion (their
ballot is excluded from that question only). Votes are pure
logic targets for the Phase 9 build: `PoliticsMath.franchiseFor
(government, rank, ofStateFaith)` (the gate) and
`PoliticsMath.tally(citizenBlocs, playerBallots)` (blocs first,
players added after, turnout split preserved) — both unit-tested
when Phase 9 is built; this section is spec-only until then,
like the rest of §25.

## 26. Ideology pressure — pushing ideas across borders (Tyler, 2026-11-27; Phase 9/10)

HOI4-style ideological warfare, interlocked with §25 politics
(`IdeologyPressure` coded + tested in 1.0.0; runtime phases with
the politics work).

**Core model.** A faction's IDEOLOGY = its government type; its
doctrine is a sub-flavor. Every faction's NPC population carries a
**sympathy distribution** — shares per ideology, stored per
faction, drifted daily. Players are never assigned sympathy: in
PLAYER factions sympathy lives only in their NPC citizens, and **a
player faction's government can NEVER be changed by pressure**
(hard player-supremacy rule). Pressure on player factions surfaces
as citizen agitation, ideological strikes/demands, and migration
toward the ideological homeland — the stages stop at S3 there.

**Pressure sources** (daily drift inputs, all config-scaled):
1. **Passive border drift** — adjacent or route-connected factions
   exert pull scaled by the source's stability/prosperity (a
   thriving Fascist state advertises better than a starving one —
   the model reads unpaid/strike/tier data), border length /
   distance, and the vector table below.
2. **Active propaganda campaigns** — a funded operation (treasury
   per day; cost scales with target population + distance) run from
   the /f or /npc panel, boosting one ideology (normally your own).
   A campaign needs a CHANNEL: shared border, an open trade/caravan
   link, a subway/tunnel connection (infrastructure is an ideology
   pipe — bandwidth bonus by mode), or an espionage network. No
   channel, no campaign.
3. **Espionage boost** — the HOI4 "boost party popularity" move:
   covert, stronger per coin, attribution risk on the Factions
   espionage pattern → grievance + campaign-exposure event if
   caught.
4. **People vectors** — migrants carry their ideology (a citizen
   who migrated from a Collective raises Collective sympathy at
   home); caravans/trade volume add pull (DOUBLED for Oligarchy —
   consumer goods ARE propaganda); allied cultural exchange (small,
   mutual, allies only).

**Government vector table** (push / resistance): Fascist — strong /
strong (propaganda ministry) · Theocracy — strong / strong
(missionaries; the Cursed variant pushes dread-faith, flavor) ·
Collective — strong / medium (agitators) · Anarchist — strong but
**UNSTEERABLE** / zero (drift happens; nobody can aim or stop it,
including the anarchists) · Republic — medium / LOW (cultural
prestige; open society cuts both ways) · Technocracy — medium /
medium (broadcasts/results) · Oligarchy — medium via trade only /
medium (money insulates) · Monarchy — weak-medium / medium (royal
prestige) · Junta — weak / strong (military prestige; censorship) ·
Feudal — weakest / medium (personal loyalty doesn't export) ·
Warband — near-zero ideological push, but a FEAR/submission
pressure that reads as compliance, not sympathy — a separate small
track, never conflated with sympathy.

**Susceptibility** is the target's unhappiness multiplier: unpaid,
hungry, high-Dread, war-losing populations radicalize fast; content
populations barely drift. An **ideological distance matrix**
(config) damps cross-pressure: Fascist→Monarchy is easier than
Fascist→Collective; Theocracy↔Cursed near; Anarchist↔Collective
near; opposites resist.

**Stages in the target** (NPC factions run the full path; player
factions stop at S3 effects on citizens):
- **S1 AWARENESS (~10%)** — barks + gazette flavor ("foreign
  pamphlets circulating in…").
- **S2 MOVEMENT (~25%)** — a named internal MOVEMENT forms
  (`movementName`: Fascist sympathy → "National Revival Front",
  Collective → "Workers' Committees", Theocracy → "The Faithful
  Awakening", …). It votes as a bloc in NPC elections, files citizen
  requests/demands, and appears in the faction's politics panel.
- **S3 PRESSURE (~40%)** — movement weight bends NPC director
  decisions; ideological strikes possible in player factions
  (citizens strike FOR the foreign ideology's demands — a new strike
  cause); referendum events in Republics; migration pull toward the
  ideology's home faction strengthens.
- **S4 FLIP (~60% + a political trigger** — election win, coup with
  ideological character, or leader conversion by a receptive
  persona): the NPC faction CHANGES GOVERNMENT to the pushed
  ideology — peacefully via vote/referendum, or by IDEOLOGICAL
  CIVIL WAR if the incumbent bloc resists (plugged into §25.9:
  rebels = the movement, their government = the pushed ideology).
  The pusher gains a diplomatic bonus with the new regime
  (kindred-state bonus; kinship-style alliance ease).

**Defenses** (all in the panels): counter-propaganda spending (a
drift war — both sides burn treasury) · border controls (restrict
transit/migration → cuts vectors, costs trade) · state media /
censorship policy toggle (cheap and strong for Fascist/Junta/
Theocracy; Republics pay a liberty cost — their own citizens'
strike risk rises while active; the tradeoff is named, not hidden)
· espionage defence (existing stats apply; the Fascist National
Unity synergy explicitly counts) · purges (a Dread action against
movement sympathizers: sympathy drops fast; grievance + migration-
out spike — the brutal tool works and costs) · and the boring one:
keep your people paid and fed, and susceptibility collapses.

**Visibility.** An IDEOLOGY view in /f and /npc: your citizens'
sympathy breakdown, incoming pressure sources ranked ("Collective
agitators via the north road: +0.4%/day"), movements present. An
NPC faction's internal distribution is espionage-visible only —
players see their own exactly; foreign internals need spies or the
gazette's reporting of public stages (S2+). Theater: movement
formation (S2), referendum/flip, ideological civil-war outbreak =
bridge + gazette events. Campaign existence is secret unless
exposed; passive drift is public knowledge.

**Pacing targets (numbers discipline):** drift is SLOW by default —
a determined campaign moves a content neighbor ~1%/day at real
cost; a miserable one several × faster; a flip is a season-long
project or a crisis exploitation, never a weekend.

## 27. ArgutusFaith cross-reference (Phase 10, separate addon)

Religion is a FOURTH stack addon with its own full spec:
**FAITH-SPEC.md** in this repo. The NPC-side hooks it consumes are:
the citizen FAITH field (religion id or none), the PRIEST
service-desk role (temple staffing, conversion radius, funeral
rites into the §4.6.1 waterfall — priest discount; Death Sanctified
waives), missionaries riding the §24.6 transport network, faith as
a migration-scoring input (co-religionist pull, §22) and a strike-
cause input, shrine/temple/cathedral tiers in the §9 building set,
and faith schism as a §25.9 civil-war fault line. Faith and
ideology (§26) are separate distributions sharing susceptibility
inputs. ArgutusFaith EXTENDS the Factions altar system — it never
duplicates it (anti-duplication rule, FAITH-SPEC §F3).

**Religious warfare (added 2026-11-27, Tyler: "religious warfare
will be a war type" — then escalated the same day: "integrate it"):**
FAITH-SPEC §F11 defines religious war as a formal Factions war
TYPE. It shipped in the v1.1 pass: ArgutusFaith 1.0.0 carries the
religion registry, settlements, temples/holy sites and the CB
evidence API; ArgutusFactions 1.3.0 carries the war-type machinery
(type sets on wars, the declaration picker with evidence, Call to
the Faithful, war score, the religious settlement terms, and the
annexation gate). The NPC-side interlocks are the POW system
(co-religionist prisoners released first — Faith marks them,
§28.4) and the atrocity ledger (killing your own faith's civilians
is the worst class, §28.4). See §28 for the v1.1 record.

## 28. v1.1 "Generations" — implementation record (2026-11-27)

Tyler approved all six systems in one order ("put it all in"),
GUI-first, fully integrated, shipped to BOTH servers. ArgutusFaith's
core runtime and Factions religious war were pulled into this same
release by his escalation (FAITH-SPEC §F11/§F12; Factions 1.3.0).
**Seasons ship DISABLED** (his correction): `seasons.enabled:
false` in the deployed config on both servers; while off, every
seasonal multiplier is exactly 1.0 (unit-tested invariant), no
seasonal state advances, and the hub shows a "not yet enabled"
line. One config flip enables the whole system later.

### 28.1 Generations & families
Citizens carry age (days), parents, partner, health, faith and
ideology fields (NpcRecord). Housed+fed+stable adult pairs form
households; births roll daily per pair (`generations.*` config);
children are dependents (eat at a fraction, no work, count toward
population tiers at `generations.child-tier-weight`, never toward
the labor pool/desks). Aging runs on the daily cycle: child →
adult at `child-days`, elder at `elder-days` (elders retire to
RESIDENT and draw a pension transfer), death by age at a
health-modified life expectancy. Inheritance blends (trait, faith,
ideology) are pure logic in GenerationMath. The death waterfall
gains CHILDREN/household as first heirs (DeathPurse childrenShare,
paid before crew). `/npc family` shows households; memorials keep
the full ledger.

### 28.2 Seasons (integrated, disabled by default)
SeasonMath: SPRING/SUMMER/AUTUMN/WINTER over `seasons.days-per-
season` (default 7), day index persisted in the town store. When
enabled it drives: farming output (winter near-zero), caravan
speed and danger (winter roads worse, ice makes bridges lose
their safety premium), tunnel/subway winter fare-demand inside
the ladder caps, migration rolls favoring spring, autumn
food-pressure warnings in the payroll panel, and festival
alignment. When disabled, SeasonMath returns exactly 1.0 from
every multiplier and the daily cycle never advances the index.

### 28.3 Health & plague
Every citizen has a HEALTH score (0-100). HealthMath carries the
GOVERNMENT HEALTH TABLE (Tyler's binding modification): baseline
propensity + care quality per government — Technocracy best
sanitation, Collective strong public health, Theocracy
faith-dependent (healing tenets raise care), Fascist strong
hygiene with Dread stress harming, Republic average-good,
Oligarchy purse-stratified (effectiveBaseline blends by purse),
Monarchy average, Junta guards get military medicine, Feudal and
Warband poor, Anarchist lowest-organized — plus doctrine
adjustments (Scholarly +, Ascetic mixed). Daily drift toward the
baseline is modified by crowding, work danger (quarry/guards) and
age; effects route through ModifierStack caps (work rate
-15%/+10%, lifespan modifier). PLAGUE (PlagueMath): outbreaks seed
from vectors (caravan/migrant arrivals, crowding) at
government-modified probability; spread by crowding/sanitation;
outcomes by care quality + HEALER desk coverage (PRIEST grants
partial coverage where Faith is absent); GUI responses are
quarantine (closes transit/migration, slows spread, costs trade)
and care priority (treasury per sick per day). Mortality is tuned
low (<=3%/day worst care, ~0.1% best). Plague deaths run the
normal death pipeline; bridge theater fires on outbreak start/end
only.

### 28.4 Prisoners & ransom
War-policy per faction (KILL/CAPTURE, `/f` settings mirror in the
NPC store): a lethal blow against an enemy guard/civilian in war
may CAPTURE instead (CaptureMath; EntityDamage interception, the
victim is taken at low health, never killed). Prisoners are held
by the capturing faction/player (town.prisoners), states via
NpcState.PRISONER: ransomed (config price = base + per-level,
a transfer; labor credit reduces it), exchanged (GUI swap
proposals), put to work (labor credit at a reduced fraction),
released (grievance reduction), escaped (joins the migration
pool), or executed — execution is the WORST atrocity class
(EXECUTION_INFAMY = 2, full reparation track). Warband holders may
hold prisoners as thralls (lower escape, no ransom). Domestic
jail (caught thieves, §28.5) reuses the same machinery. Faith
interlock: Faith's pending prisoner releases free co-religionist
prisoners first (religious-war peace term). Killing a civilian
whose faith matches the killer's faction state faith is forced
atrocity + a persecution record in Faith (FAITH-SPEC §F11).

**DESCOPE (Tyler, 2026-11-27, later the same day):** the full
prison system — facility tiers beyond basic holding, sentencing,
escape projects, commutation/bribery, negotiation — was moved OUT
of this plugin into a separate addon, **ArgutusJustice**
(`~/workspace/argutus-justice/SPEC.md`), because "add it in as a
separate module." What v1.1 keeps is exactly what this section
describes: the POW stockade holding (capture, ransom, exchange,
work, escape rolls, execution law) and domestic jail for caught
thieves. When ArgutusJustice is installed it supersedes that
holding through integration hooks (existing holds migrate into
Justice records); without it, this section is the whole story.

### 28.5 Crime & smuggling
CrimeMath: crime-prone traits (RESTLESS, SLY) in hardship
(unpaid/hungry/high-Dread) may steal small amounts from the
owner's stores (goods convert at a loss — never a faucet); guard
coverage catches a share: fines (transfers to the owner), domestic
jail (§28.4), or release. Smuggling: NPC caravans evade high
tolls with probability rising in the toll; route guards catch a
share (fine = toll x `crime.smuggler-fine-multiplier` to the
route owner). Black market: shadow-board contracts appear under
monopoly/toll pressure — anonymous, no escrow, a scam fraction is
modeled; guards reduce their frequency. Crime stats live in the
standing panel data + town.crimeLog.

### 28.6 Ports & ships (transport mode 5)
TransportMath.Mode already carried SHIP; v1.1 fixes its ladder
place explicitly (ShipMath + ladder tests): build 1.5x, danger
0.5x (between tunnel 0.35 and bridge 0.7), fare cap 1.25x,
maintenance 1.5x — cost order ROAD < SHIP < BRIDGE < TUNNEL <
SUBWAY, safety order SUBWAY < TUNNEL < SHIP < BRIDGE < ROAD.
PORT and LIGHTHOUSE and JAIL and STATION join the template set.
Ships are built assets: commissioned at a port (ShipMath.bill —
wood/iron/wool), built by NPC builders from the material chest as
a consume-only project, with capacity + condition; sea routes
(town.routes, mode SHIP) carry caravans-by-sea, migration and NPC
trade; port fees mirror toll posts; war blockades close enemy
sea routes grievance-free. PLAYER PASSAGE IS FREIGHT-ONLY in 1.1:
no physical player sailing (named in the release report, per the
brief's fallback — no teleport-with-delay fakery). Routes for all
modes live in the transport panel: marks, build bridge/tunnel/
subway/sea, toll setting within grade-scaled caps, tunnel->subway
conversion, and infrastructure requests (COMMISSION / EXTENSION /
TRANSIT) between factions with escrowed offers.

### 28.7 Phase 8 runtime wiring (completed in this pass)
Citizen requests (own-purse escrow, player-first by construction —
only players can claim, delivery from inventory in the Requests
panel), festivals (market-day spending surge + per-government
signature observance stipend transfer + gazette line), caravans
(daily inter-faction trade caravans: treasury-to-treasury
transfers, route-aware tolls and danger, missionaries drift one
citizen's faith when Faith is present), veterans (seniority titles
in nameplates, training aura in ModifierStack, memorial/hall
listing in the family panel), and the transport network of §28.6.
Phase 9/10 runtime (NPC factions, Director, politics, ideology
distributions) remains spec-only, as ordered.

### 28.8 Guide book
ArgutusCore guide grows 18 -> 28 pages (NPCs, workers & desks,
towns & companies, generations & seasons, health & plague, war &
law, prisoners, roads/ships/tolls, faith, religious war); Core
bumps to 1.5.2 and the live data-folder guide-pages.txt is
replaced on both servers so existing players' /guide updates.

### 25.11 Espionage (Phase 9, first item — Tyler 2026-11-27)

Espionage is the FIRST build item of the Phase 9 slot; its customers
are politics, ideology, faith campaigns, and coups. Agents are
recruited citizens or players planted in a foreign faction.
ACCESS LEVELS (by cover depth): Resident (public facts), Worker
(treasury band, stockpile levels), Desk/Officer (garrison strength,
plots, faith/ideology state) — reports carry the access level and an
accuracy band; stale reports decay. MISSIONS: observe, steal funds
(small, ledgered, attribution roll), steal documents (war plans,
ballot intentions), sabotage stockpiles (bounded loss, fire-risk
roll), boost ideology/faith campaigns (the REAL channel for §25.6/
Faith proselytizing pressure — campaigns without agents are
whispers). NO assassination — observation, theft, sabotage,
influence only. COUNTER-INTELLIGENCE: sweeps (treasury cost, catch
chance by guard/investigator staffing), double agents (a caught spy
may be turned — feeds false reports), exposed spies route to
ArgutusJustice (trial / exchange / quiet execution under existing
atrocity law — executing a spy is ledgered like any execution).
GOVERNMENT DEFENSES: Fascist National Unity (citizen loyalty checks
raise exposure), Technocracy surveillance (sweep efficiency up).
DIRECTOR NEVER (addition): no Director runs agents against PLAYER
factions offensively — NPC espionage against players is defensive
observation only (handicap law). DATA HOOKS PRE-PROVISIONED IN
v1.1: NpcRecord already carries faith/ideology fields; cover state
will ride the same map-based stores (no schema break planned).

### 25.12 Autonomous growth loop (Phase 9 — Tyler 2026-11-27)

Every NPC faction's Director runs this loop on the daily cycle,
inside the handicap block (claim cap ~1/3 of player allowance,
build cadence 0.7x, cautious reserves). NPC factions are SEEDED
SMALL at Phase 9 launch (config count, suitable unclaimed land,
respectful distance from player capitals) and GROW — never spawned
full-grown. STAGES: Seedling (hall + housing + food source) →
Hamlet → Town → City, on the same population-tier ladder players
climb. THE LOOP, in dependency order (steps may not be skipped):
(1) FOOD SECURITY — farms/fisheries + reserve target (days of food
per citizen, config) before any population push; (2) HOUSING —
beds ahead of citizens by a margin, stock or APPROVED blueprints,
real materials, buy contracts on shortfall; (3) POPULATION —
migrants won on honest merits (food, pay, safety, schools,
temples), natural increase via generations, modest unaligned-pool
hiring at handicapped cadence; (4) JOBS — desks/posts/company
foundings absorb citizens (unemployment brakes growth); (5)
TERRITORY — claims ONLY when population presses claim capacity
AND treasury holds claim cost + reserve floor; contiguous, toward
valued land per persona; (6) INSTITUTIONS — at thresholds the plan
queues school (child threshold), temple (faith threshold), jail
(crime threshold), market/dock/roads as trade warrants.
BRAKES: upkeep scales with size; unemployment or food deficit
PAUSES expansion and claim-buying; treasury below reserve floor =
consolidation mode (housing/food fixes only); shocks and wars
divert to recovery. GOVERNMENT FLAVOR: Warband absorbs/raids
within war rules (still no offensive war vs players); Collective
equalizes before expanding; Feudal splinters into fiefs; Theocracy
follows faith spread; Oligarchy grows only where profit shows.
PERSONAS steer targets (Builder fast tiers, Miser slow + over-saved,
Merchant trade-first, Militant garrisons within the law).
VISIBILITY: gazette tier-ups, visible claim growth, caravans — a
player watches a neighbor grow over weeks. MIRROR: a Viceroy-mandate
Director runs the SAME loop for a player leader (targets set in
/f); Advisor mode reports readiness ("food for 9 days, 3 beds
free — ready to recruit"). One engine, two masters.
TESTS (Phase 9): loop ordering (no claim purchase while food <
reserve; no recruitment push while beds < citizens), brake behavior
under deficit, seed-state shape.

MIRROR REQUIREMENT (Tyler 2026-11-27 15:56 — a requirement, not
an aside): the growth loop ALSO runs in PLAYER factions with NPCs
ENABLED (the §28 toggle). Organic population change (generations
births, migrants attracted by real conditions) happens regardless —
that is the world living, not Director action. The leader sets a
GROWTH POSTURE in /f: MAINTAIN (default — balance food/housing/jobs
for current population, flag shortfalls, no deliberate expansion),
GROW (recruit/hire toward a leader-set population target, build
housing/institutions ahead, queue claim purchases for leader
ONE-CLICK approval — claims are NEVER auto-bought in a player
faction at any mandate; land is the leader's signature),
CONSOLIDATE (hiring freeze, no new builds beyond food/housing
fixes, natural departures allowed). MANDATES: Advisor reports
readiness + proposes; Steward executes MAINTAIN and the
food/housing parts of GROW within budget caps; Viceroy executes
GROW fully except claim purchases (approval queue) and NEVER-list
items. Posture + target live in the /f Director panel with the
live dashboard (food days, free beds, unemployment, treasury-floor
status) — the leader sees what the Director sees. NPCs OFF = no
growth engine. All caps and the treasury floor bind: a player
faction in deficit gets consolidation behavior even in GROW
posture — the engine reports why it paused instead of spending
the faction into the grave.

### 28.9 The Warlord Path — zero-build guarantee (Tyler 2026-11-27)

A faction leader may place ZERO blocks toward faction progression
and lose nothing. With a Director mandate (Steward/Viceroy) and a
growth posture (§25.12), ALL construction (catalog or approved
blueprints), staffing, feeding, contracting and upkeep runs
autonomously; the leader's hands are for what they enjoy — combat,
exploring, one signature build. NO system may require the LEADER
personally to build, craft a specific item, or stand at a specific
block: requirements bind the FACTION (materials, money, citizens),
never the leader's hands. Management acts (designating chests,
queueing a project, setting points) may be done by any officer and
are not construction.
ZERO-BUILD AUDIT of v1.1 (performed 2026-11-27): generations,
seasons, health/plague, prisoners, crime, ports/ships, requests,
festivals, caravans, education, shocks, the NPC toggle — none
requires the leader to place a block or craft an item; materials
arrive via workers and buy contracts; buildings rise from citizen
builders; designated player buildings (§28.10) are an OPTION for
players who love building, never a requirement. Audit result:
NO VIOLATIONS FOUND.

### 28.10 Late additions shipped in v1.1 (Tyler 2026-11-27, afternoon)

- PER-FACTION NPC TOGGLE (§28.10a): npcsEnabled per faction
  (default on, config npcs.default-enabled), leader-only in hub +
  /npc toggle, 3-day anti-flap cooldown, graceful wind-down over
  npcs.winddown-days (citizens emigrate with purses/households/
  faith intact; wages paid out first, shortfall recorded as ledger
  debt — ToggleMath payout invariant tested), tiers frozen and
  grandfathered, migration destinations filter NPCs-off factions,
  births/hiring pause. NPC factions (Phase 9) cannot toggle off.
- EDUCATION (§28.10b): SCHOOL building in the catalog; TEACHER
  role; children accrue education (school + teacher = full rate,
  temple school = half), kept for life; rate bonus per tier inside
  the 50% cap via EducationMath; literacy gate for Banker/Broker;
  officer/priest eligibility requires schooling (Phase 9/Faith
  consumers). Families weight schooled factions in migration —
  scorer input noted for the Phase 9 politics pass.
- SHOCKS (§28.10c): seasons-independent event engine (ShockMath):
  mine collapse, warehouse fire, harvest blight, flood, caravan
  wreck, well contamination at shocks.daily-chance (default 0.02/
  town/day, 0 disables); hard caps (food loss 25%, citizen deaths
  <= shocks.max-citizen-deaths default 1); state-level effects
  only — no world griefing, no player damage, no claim deletion;
  gazette/bridge posts for every shock.
- PLAYER-DESIGNATED BUILDINGS (§28.10d): no player is ever
  required to build (catalog + citizen builders cover everything);
  a player MAY designate their own structure via /npc point
  <cells|guard|classroom|altar|dock> + /npc designate <TYPE>.
  BuildingValidator: functional checklist only (points, footprint
  band, own claim), capacity derived from the build (cells from
  iron bars, beds, lecterns), prison security from construction
  capped at the catalog maximum 0.85, plaque credits the builder.
  Designation is leader-gated (FactionsHook exposes leader only —
  officer designation is a named hook API gap). BLUEPRINT CAPTURE
  of designated buildings lives in ArgutusCore's blueprint service
  (registry/capture/export/approval) — see Core 1.6.0.
- BUILD CATALOG (§28.10e): SCHOOL, SHRINE, TEMPLE, CATHEDRAL,
  PRISON, JAIL templates all in Templates (footprints + government
  styles). Churches register with ArgutusFaith (holy-site tiers);
  PRISON/JAIL blueprints carry ArgutusJustice's facility data —
  builders raise them now, Justice wires operation in its slot.
  Registration hook: building types are data (template name +
  footprint + required points in BuildingValidator), so modules
  add types without forking the catalog.


## INTERFACE LAW (Tyler 2026-11-27 — standing rule, all plugins in the stack)

Every player-facing function ships TWICE: (1) a GUI path in the
relevant hub/panel — the primary surface: buttons, lists, confirms,
progress displays — and (2) a TEXT COMMAND with FULL functional
parity: anything doable in the GUI is doable by command and vice
versa, never a stub, never read-only. Commands follow the house
pattern (hub command + subcommands, tab completion, help output).
Admin/RCON surfaces keep the house pattern (console status/override
commands) IN ADDITION, not instead. Controller parity rides on the
GUI side. Every release report carries an interface-parity line per
plugin; an exception is named explicitly as parity debt with the
release that closes it — silence is not a waiver.

### 28.11 Player-citizen marriage & heirs (Tyler 2026-11-27 — SHIPPED in v1.1.0)

A player may MARRY an adult citizen: /npc marry <name> or the
/npc Family panel's "Marry a citizen" proposals (Interface Law:
both doors). The marriage links the citizen's household record
(partnerId = "player:<uuid>"); the spouse keeps their citizen
life — job, desk, wages — unless other systems move them
(default, Q2). CHILDREN of the marriage are born through the
existing generations machinery: the citizen parent contributes
trait/faith/ideology inheritance; the player parent contributes
RACE (MarriageMath.childRace — same race -> that race, mixed ->
coin flip; v1 player-race source is the faction composition
race, a RacesHook is the follow-on) and a LINEAGE record:
parentB = "player:<uuid>" + playerLineage=true on the child —
the flag Crown/succession layers read.
INHERITANCE: the death-purse waterfall already puts children
FIRST; player-marriage children are found by the same
parentA/parentB lookup, so a citizen spouse's death pays their
children before any state cut — verified identical routing, no
special case. HEIRS: /npc heir <name> designates a lineage child
as the player's heir (town store `heirs`, read API
designatedHeirOf). FACTION SUCCESSION (Factions 1.4.0) reads a
designated PLAYER heir through its own /f heir; a CITIZEN heir
is the regency-with-a-face case for Phase 9/Crown (data shipped
here; consumption there). PERSONAL ESTATE on succession/
retirement events (personal purse share, personal plot,
personal company shares, BLUEPRINT AUTHORSHIP — Core royalties
follow the heir; plaque credit never changes) is specced for
the Crown/Phase 9 consumers; the lineage + heir records they
need exist from this release. FAITH: marriage is recognized
per the faction's faith settlement (temple wedding = faith
blessing input where Faith is present; civil record otherwise)
— numbers only where systems already read them.
ALL QUESTIONS SETTLED (Tyler 2026-11-27 16:43–16:52) — zero open
flags in this chapter:
Q1 SETTLED: marriageable = ANY adult NPC — any role (citizen,
worker, desk staff, soldier), any faction including foreign.
No standing gate, NO RANK GATE anywhere (16:51 ruling): a
recruit can marry on day one; officers/leaders get no enhanced
version of anything. The bloodline a private founds is
identical in kind and value to a leader's.
Q2 SETTLED + CORRECTED: the spouse keeps their job AND gains
the Ambassador role (stacked, §28.12). A FOREIGN spouse
SWITCHES factions — gated by FACTION PERMISSION (the receiving
leader approves; a leader's own proposal is the permission;
refusal leaves the marriage recorded as "married abroad", the
spouse remains foreign, channel at envoy strength). On switch,
their accreditation points BACK at their birth faction.
Q3 SETTLED: children enter the line of succession PER
GOVERNMENT TYPE (§28.13) with association by the player's name.
Heirs (children in the active line) get the STRONGER heir tier;
family loyalty is a mechanic (§28.13). Personal estate routes:
household/spouse rules for household assets, the LINE for
titles/standing/shares.
Q4 SETTLED: plural marriage by the government×faith matrix
(MarriageMath.spouseCap): faith doctrine (MONOGAMOUS default /
PLURAL tenet choice, cap 4) filtered by civil ceiling —
Theocracy: faith governs entirely; Republic/Collective:
registered cap 1 (beyond it, faith-only unregistered marriages;
their children hold DORMANT claims, §28.13); Fascist/Monarchy/
Feudal: plural where faith allows; Warband/Junta/Oligarchy/
Technocracy/Anarchist: civil silent, faith decides. The GUI
shows the computation — never a surprise refusal.

GOVERNING PRINCIPLE (Tyler 16:49, the capstone): MARRIAGE IS A
PROGRESSION PATH, not diplomacy flavor. NPCs gained or born
through marriage are mechanically BOOSTED over baseline
citizens. Hiring gives you NUMBERS; marriage gives you QUALITY
and a dynasty. SIZING TABLE (every marriage-derived bonus, one
page, auditable):
| Bonus | Value | Consumer |
|---|---|---|
| Ambassador role + accreditation | capability, no hire has it | diplomacy (§28.12) |
| Kin bonus (Channel 1) | dynasty.kin-bonus 0.15, FLAT | succession, elections, appointments, pretenders |
| Heir tier (Channel 1) | dynasty.heir-bonus 0.25, FLAT | same consumers, within-line position |
| Upbringing weighting | education start 10, health 80 at birth | growth/trait rolls — children of a player's household land top-half by construction |
| Family loyalty | hard exclusions + stay-bonus 0.35 | plots, espionage, migration (§28.13) |
| Office benefits (Channel 2) | title steps × per-step, capped, LIVE only | household standing, marriage acceptance, appointments (§28.13) |
BOUNDARY (house law): the boost is POLITICAL/PERSONAL, never
industrial — worker rate caps (28% / 50% ceilings) stand for
spouses and heirs alike. A boosted heir is a better officer,
priest, ambassador, successor — not a faster pickaxe.
TWO AXES, kept separate everywhere: BLOODLINE (fixed, equal,
hereditary, everyone's) vs SUCCESSION STANDING (per government
— a commoner's child stands exactly where that government's
rules put a citizen of their station; the bloodline bonus
applies in every association consumer but manufactures no
throne claim the constitution doesn't give).

### 28.12 Ambassadors & embassies (Tyler 2026-11-27 — SHIPPED in v1.1.0)

AMBASSADOR is a roster role that STACKS on a citizen's existing
job (they keep their post; the role is additional). Gained by
marriage (§28.11) or by appointment (/npc ambassador appoint
<citizen> <faction>, or the /npc Family panel; expulsion:
/npc ambassador expel — GUI + text parity). ACCREDITATION: one
ambassador per faction-pair per side (config per-pair-cap);
postings beyond ambassadors.free-postings require a home
ministry (an EMBASSY building in your own town, Town tier+).
EMBASSY — a building type in the town catalog AND the
player-designation spec sheets (footprint 9×7, required points:
desk, banner, archive). Two forms, one type: FOREIGN EMBASSY
(host-granted diplomatic tenancy; host consent is the gate —
no consent, no embassy; the sender builds and staffs it) and
HOME MINISTRY (your own diplomatic service's house). THE
PAIRING RULE: full channel strength ONLY when an ambassador is
resident at an accredited embassy; without the building the
ambassador is an ENVOY-AT-LARGE (half strength, no early
warning); an embassy without an ambassador is an empty office
(zero effects). Building + person = the instrument.
FUNCTIONS: relations drift, negotiation channel (terms bonus,
faster Director cadence — Phase 9 lights the Director side),
early warning (full pairing only), ceremony. IMMUNITY:
accredited ambassadors cannot be jailed, sentenced, or held
as POWs by the host (enforced in the capture + jail paths);
the host's remedy is EXPULSION (persona non grata, protected
transit home). Harming/killing an ambassador is a grievance of
the highest diplomatic class (ledgered where the atrocity
ledger reads it). Espionage by an ambassador voids immunity
(Phase 9 hook). At WAR declaration, embassies evacuate
automatically and mothball (never lootable). Companies get no
embassies (statecraft); "consulate" is a flagged open question
for a later Tyler call — not built.

### 28.13 Dynasty, the LINE, succession & personal unions (Tyler 2026-11-27 — SHIPPED in v1.1.0)

THE LINE: marriage (or a first child) FOUNDS a genetic line —
a persistent record (founder, house name from the player name,
generation count, seats/claims, grievances held, memorial of
its dead, arms §28.15). Membership by BIRTH (automatic,
permanent — divorce/death never remove the born) and by
MARRIAGE-IN (spouses join for loyalty/grievance purposes while
married). Systems read THE LINE, not scattered flags.
BLOODLINE BONUS — SETTLED FIXED (Tyler 16:51): every member
carries the same enhancement equally, founder and
great-grandchild identical. NO compounding, NO dilution, NO
descent scaling. Config carries two flat values (kin 0.15,
heir 0.25) and nothing generation-shaped. Line prestige is a
RECORD the gazette/dynasty view displays — it NEVER scales the
member bonus numerically. Upbringing weighting is likewise
FLAT across generations.
CHANNEL 2 — OFFICE/TITLE BENEFITS (Tyler 16:52 correction):
a parent's CURRENT title benefits their household while held —
income into the household purse (generations economy),
education priority for their children, appointment patronage
weighting, social standing (marriage-market, ceremony,
fostering desirability). Computed LIVE from titles held now;
dismissal/retirement/death switches it off automatically;
what already converted (education accrued, marriages made)
stays converted. The family/dynasty view shows the channels
as separate lines.
FAMILY LOYALTY (mechanic): kin never join coups/plots against
kin (hard exclusion); heirs never coup their own holder;
family members vote as a loose bloc for kin candidates;
espionage recruitment against one's own house takes the
loyalty penalty (exposure = scandal class); migration keeps
families together (large stay-bonus; splitting needs
overwhelming pressure); harming a member charges grievance to
the WHOLE HOUSE — heirs inherit grievances (feuds are data).
LINE OF SUCCESSION, per government (DynastyMath.lineOrder —
ONE candidate list, recomputed live; change the government,
the same family re-orders): MONARCHY primogeniture (kin by
birth order head the line); FEUDAL charter-web (high seat
follows the leader's kin); FASCIST designation first, else
kin are the default line; JUNTA council (ranked kin get the
seniority bonus; unranked kin stand behind serving officers);
WARBAND challenge (kin challenges RIGHTFUL, non-kin are
upstarts; standing bonus, not a free win); THEOCRACY conclave
(faithful kin get the sanctity bonus; non-adherent kin none —
the faith outranks the blood); REPUBLIC/COLLECTIVE no
hereditary office (name recognition in vote shares — fame, not
a throne; they can lose elections like anyone); TECHNOCRACY
candidacy score (bounded recognition; skills dominate);
OLIGARCHY share weight (inherited shares usually decisive);
ANARCHIST reputation only. Hereditary governments
(Monarchy/Feudal/Oligarchy) take NO numeric kin bonus on top
of position — never double-counted. Children of UNREGISTERED
(faith-only) spouses carry the dynasty flag + kin bonus but
stand OUTSIDE the registered line — they hold dormant claims.
MULTI-FACTION STANDING (Refinement 6 law): standing is a LIST
of per-faction records {factionId, basis, kin source, active}
— a cross-faction child holds standing in BOTH parents'
factions from birth: ACTIVE in the household faction, DORMANT
in the other (activates on joining/migrating there, or when a
crisis presses the claim). Single-faction modeling anywhere in
succession code is a defect against this ruling.
NPC HEIR SUCCESSION: when the line reaches a citizen child,
they become leader as a CITIZEN LEADER under the Director
with dynastic legitimacy (Crown smooth-succession input); a
player returning after a COMPLETED dynastic succession faces
politics, not a restore button.
PERSONAL UNIONS (data now, Crown-line runtime — Gord's
placement call, Tyler said "in the future"): one person FIRST
in two factions' active lines at once forms a PERSONAL UNION
— the junior becomes a Crown SUBJECT keeping its own
government/constitution/Director/citizens (two kingdoms, one
crown; no tribute between partners; mutual defense automatic;
unions are per-generation and re-test at every succession).
A union held a full generation at high legitimacy in both
partners unlocks the UNITED KINGDOM decision — the only
peaceful full-merge path in the game, and marriage is its
road. Union trigger math ships here (UnionMath); union LIFE
and integration live in Crown SPEC §C11, runtime in Crown's
build or its first follow-on.

### 28.14 Hostages & fostering (Tyler 2026-11-27 — player-side flows SHIPPED in v1.1.0; Director evaluation Phase 9)

FOSTERAGE: by agreement (sender-side consent: the child's
parent/line head; host leader accepts — /npc foster <child>
<faction>, /npc foster approve <child>, Family panel shows
pending), a minor child of a line lives at the host's court —
honored guest, host pays upkeep, educated in the host's
schools. While fostered the child is a LIVING PEACE GUARANTEE:
the host holds leverage, the sender holds collateralized
honor; the child gains cross-ties (faith/ideology drift inputs
from the host environment, a standing bonus with the host for
life, dormant claims there warm). AT ADULTHOOD: returns home
by default, or stays by mutual agreement (joining the host —
upbringing defection is legal and recorded; the LINE keeps the
flag, the person changes flags). IF WAR COMES — THE PRIVILEGED HOSTAGE MODEL (Tyler
2026-11-27: "They become privliedged hostages." The detailed
reading below is Gord's DERIVATION from those words, flagged
DERIVED so Tyler can correct it): on war declaration between
home and host, status flips FOSTERED -> PRIVILEGED HOSTAGE
automatically (gazette/Annals recorded). NOTHING about their
life visibly changes: they remain at the host court/embassy
household — standing, lifestyle, education, honors intact —
and the host is OBLIGATED to maintain their upkeep at the
fostered standard for the war's duration (neglect/starvation
of a privileged hostage is a ledger dishonor against the host
RULER personally, separate from any harm). What changes is
FREEDOM: they cannot leave the host's territory, cannot be
recalled unilaterally, and do not attempt escape (their honor
is the lock; family loyalty treats flight as house disgrace —
a behavior rule, not a roll). Communication continues through
embassy channels (a privileged hostage may plead with either
court — a diplomacy input). RELEASE only by: peace terms
(their return is a STANDARD clause — peace without a hostage
clause returns them automatically at signing; terms may extend
the fostering by fresh agreement), formal exchange
(hostage-for-hostage or for prisoners/concessions), or rescue
raid under war rules (lawful; the hostage's status is never
worsened by others' attempts). HARM routes through the
atrocity system at its HIGHEST weight — above anonymous
civilians, in the named-ruler's-kin class (FosterMath
.harmWeight: PRIVILEGED_HOSTAGE 100 > NAMED_KIN 80 > CIVILIAN
50 > SOLDIER 30): full infamy/outlaw consequences, house
grievance at maximum, and the victim house's faction gains
coalition sympathy + a permanent grievance casus until
answered. EXECUTING one is the single worst ledger entry the
system has. EDGE CASES: host conquered by a third party
mid-war -> the hostage passes to protected transit (returned
home or to a kin/neutral court by the conqueror's choice;
harming them in the chaos counts against whoever's hand did
it); majority during the war does NOT dissolve the pledge;
annihilation of one side -> hostages return home at the
settlement (or to their line's nearest kin faction if home is
gone). The family view shows the status plainly ("Fostered at
<court> — PRIVILEGED HOSTAGE since <war>") and the peace-terms
GUI lists privileged hostages by name as first-class clauses.
Peacetime hostage-taking outside fosterage does not exist.

### 28.15 Bloodline heraldry (Tyler 2026-11-27 — SHIPPED in v1.1.0)

Every LINE has ARMS: a banner design stored on the line
record (one source). A generated default derives from the
house-name hash (HeraldryMath.defaultArms); founder-designed
arms via the banner GUI are a follow-on (the record accepts
any pattern stack). DISPLAY: /npc heraldry describes the arms;
`/npc heraldry shield` paints them on a shield (vanilla
banner-shield mechanics); arms fly at embassy postings and
household plots where buildings carry the banner point.
QUARTERING: when two lines unite, the heir's arms quarter
both houses (HeraldryMath.quarter — originals never
overwritten; the Annals record the quartering). Pure identity:
NO mechanics read the arms — heraldry is how you RECOGNIZE a
line at a glance.

## 29. Mercenaries — rented swords (Tyler 2026-11-27: "Can you add mercenaries in" / "Player and npcs")

SLOT (read this first): this spec lands NOW; the RUNTIME ships
inside the Phase 9 military build as a first-class component of
that build — NOT a later addon. Mercenaries are consumers of the
muster/war machinery Phase 9 builds (Factions military addendum:
muster, ROE, command responsibility, dispatched operations), so
they are built with that machinery or they are built on
scaffolding twice. THE SYMMETRY IS THE POINT (Tyler's ruling:
hireable by "Player and npcs"): player leaders, faction
Directors, and companies all hire from the SAME board, under the
SAME contract law, at the SAME posted prices. A band neither
knows nor cares whether the signature on its contract is a
player's hand or a Director's.

### 29.1 Bands — persistent, unaffiliated, remembered

A BAND is a persistent entity in the Crusader Kings mold: not a
spawn, not a summon — a company of soldiers that exists between
contracts, remembers its history, and can die. Record (map-based
store, same discipline as citizens): NAME (generated + renamable
by its captain's record, never by a hirer); CAPTAIN — a veteran
citizen NPC whose rank, education, and battle record set the
band's competence (the PresenceMath lesson applies: who leads is
a number, not a flavor line); ROSTER — soldier citizens on the
military rank ladder (Factions military addendum — same ladder,
same flavor names by the captain's culture of origin), each a
full citizen record (purse, family, death pipeline) whose
employer of record is the BAND, not a faction; SIZE BAND (posted
as a band — Skirmish / Company / Legion-scale, config breakpoints
— with the exact roster count visible on the board to anyone who
opens it; no hidden dice, per the war-GUI rule); QUALITY — a
derived rating from roster experience, veteran share, and captain
record, in the same accuracy-band language the board uses for
price; HOME MUSTER POINT — a camp location the band returns to
between contracts (a place, not a claim: bands own NO territory,
hold NO claims, and are citizens of nowhere); and a public
REPUTATION LEDGER: contracts taken / contracts honored to term /
battles fought / casualties taken / employer defaults suffered /
epithets earned. The ledger is public because reputation is the
band's only real asset — and the hirer's (see §29.2, employer
record).

SEEDING & LIFECYCLE: bands exist from Phase 9 launch (config
seed count of starting bands, generated captains + rosters, muster
points placed at respectful distance from capitals, §25.12
placement discipline). NEW BANDS FORM over time from the two
natural sources: DISCHARGED VETERANS — mustered-out reserves
(Factions reserves interlock) who never settled may rally to a
veteran captain and incorporate; and DESERTERS — soldiers who ran
(Justice-recorded) wash into band rosters; the desertion record
stays on the individual forever (a captain's quality math reads
it; a band of oath-breakers prices like one). Bands GROW between
contracts by recruiting from the factionless veteran/migrant pool
and SHRINK by casualties during them — deaths are real citizen
deaths (standard pipeline; the band is the "crew" for the
death-purse waterfall, the captain's purse funds the funeral
share when no kin exist). A band whose roster falls below the
viability floor (config) or whose captain dies with no veteran
successor DISSOLVES: remaining soldiers scatter to the migrant
pool, the name retires, and the Annals take an entry — a destroyed
band is GONE, not respawned. FAMOUS BANDS: crossing reputation
thresholds (contracts honored, battles survived, great contracts —
`MercenaryMath.epithetFor`) earns an EPITHET appended to the name
on the board and in the gazette ("the Unbroken", "the Twice-Paid",
earned from the record, never assigned by a hirer). Epithets are
the server's military folklore, written by arithmetic.

### 29.2 Contracts — the law of the rented sword

TYPES: GARRISON DEFENSE (posted to named claims, feeds the
expected-defenders math like any posting); FIELD SERVICE (a war
party in a DECLARED war, under the muster/dispatched-operations
machinery — formation orders, travel, after-action reports, all
of it); CARAVAN / ROUTE ESCORT (the transport network's escort
slot, §24.5/§24.6; companies are the natural hirers, §29.5);
PERSONAL BODYGUARD (a small detachment — config cap, a handful of
soldiers — hired from a PERSONAL purse by any player, faction or
factionless; peacetime honor-guard rules apply, it is not a
private army); FLEET SERVICE (the naval contract group, §29.11 —
bands with the naval capability attribute hired for sea duty:
blockade service, convoy escort at sea, port guard afloat;
only NAVAL or DUAL-SERVICE bands may sign, §29.11). TERMS, all of them shown before signature: a
SIGNING PAYMENT (config fraction of the term's wages, paid up
front — skin in the game from the hirer, proof of seriousness to
the band) + DAILY WAGES (per-soldier rate × rank/quality from the
posted quote — the board's price is the price, no haggling
surface in v1) for a FIXED TERM in days, with a renewal window
before expiry (renewal re-quotes at the band's CURRENT size and
reputation — a famous band costs more next season, and should).
Wages ride the existing rails: the daily cycle (04:00
America/Detroit) moves treasury → band purse, exactly the §16
transfer discipline — wages are a TRANSFER of existing money,
never a faucet; the captain distributes to the roster as their
paymaster (band members are paid by the band; the hirer pays the
band).

UNPAID = THEY LEAVE (the invariant the whole section hangs on):
mercenaries never fight unpaid. The daily cycle checks payroll
like any wage (§4.5 discipline): a MISSED payday puts the
contract in WARNING — the hirer is told (GUI + login notice +
board flag on the employer record), the band holds position but
takes no new orders; a SECOND consecutive miss VOIDS the
contract at that cycle: the band stands down, departs for its
home muster point under safe conduct (attacking a departing band
over a voided contract is attacking soldiers, ledgered as such),
and the OWED wages become a LEDGER DEBT owed to the band —
collectible, inheritable by no one, and written on the hirer's
public EMPLOYER RECORD alongside the default. Employer reputation
is mechanical, not social: bands quote worse signing fractions to
defaulters, and below a config employer-reputation floor bands
REFUSE the signature outright — a faction that stiffs its swords
discovers what its word is worth, in arithmetic. One warning day,
then gone: a Director that lets payroll lapse loses its rented
garrison exactly as a player does (symmetry, again).

CONTRACT-LOYAL (the second invariant): a band under contract
CANNOT be hired away, bribed to switch, or poached mid-term — the
offer is refused by construction, and a bribe attempt is recorded
(Justice reads bribery records where its law applies).
Mercenaries are the most purely contract-loyal people in the
world: their loyalty is narrow, total, and expires exactly at
term. What they DO owe the hirer inside the term is the full
soldier's duty: they fight under the ROE THE HIRER SETS (muster
GUI, as any war party), they observe the same morale/rout
discipline, and COMMAND RESPONSIBILITY applies without a seam —
atrocities committed by mercenaries under a player's (or a
Director's) orders charge the HIRER as commander, exactly as if
the swords were his own citizens. Renting the sword rents the
ledger line too; there is no laundering Dread through a contract.
The mirror holds: a hirer who orders capture-preferred and pays
on time gets a clean war and a band that will sign again.

### 29.3 Caps — rented strength supplements, never replaces

`MercenaryMath.capFor` enforces all of these at signature and
again at muster (a contract legal at signing can become illegal
if the hirer's own strength collapses mid-war; the excess
mercenaries stand down to garrison, they do not desert over it):
- HIRER FRACTION: a hirer's total mercenary EFFECTIVE STRENGTH
  (rank/quality-weighted roster strength, the same weighting the
  war GUI uses for expected defenders) may not exceed a config
  fraction of the hirer's OWN muster strength (standing soldiers
  + reserves callable) — proposed default 0.5 — nor a config
  fraction of the hirer's population. You can rent half an army;
  you cannot rent the army.
- WAR-HOST MAJORITY RULE: in any declared war, mercenaries may
  never be the majority of a war host — mercenary effective
  strength must remain strictly below 50% of the host's total
  strength at muster/dispatch. A war fought mostly by rented
  swords is not your war, and the system will not field it.
- SERVER CAP: total band strength under contract server-wide is
  capped (config), and total band population (contracted or not)
  is capped against the citizen economy — bands recruit from the
  same human material as factions (§29.1), and a mercenary boom
  that starves every town of veterans is a failure state, not a
  feature.
- BODYGUARD EXEMPTION: the personal bodyguard contract (§29.2)
  sits outside the war-host math entirely and inside its own tiny
  cap — it guards a person, it does not hold a claim.

### 29.4 The board — hiring surfaces

THE MERCENARY BOARD is where every contract in the world starts.
GUI: a page in the /f war panel AND a page in the /npc hub (two
doors, same board — a factionless player hiring a bodyguard
should not need a faction panel). TEXT PARITY (Interface Law):
`/merc board`, `/merc hire <band> <type> <term-days>` (with the
type's target arguments), `/merc renew <contract>`,
`/merc release <contract>` (early release is a negotiation, not
a button — releasing a band mid-term costs the release fee in
the contract, and the band's ledger records who ended it and
how), `/merc contracts` (yours, both directions), admin/RCON
status in the house pattern. The board shows, for every band:
name + epithet, captain (name, rank, record summary), size band
+ exact roster count, quality rating, the computed PRICE (signing
payment + daily wage at current size/quality — quoted, not
estimated), reputation ledger summary, and AVAILABILITY
(available / on contract until day N / refitting after losses).
It also shows EMPLOYER records to captains evaluating an offer:
a band weighing a signature sees the hirer's default history —
the information flows both ways or the market is a lie. Contract
offers to NPC bands are evaluated by captain math (price vs
reputation of employer vs band's current state) — a band may
REFUSE a legal offer from a defaulter or for a suicidal posting,
and the refusal is shown with its reason. No silent noes.

### 29.5 NPC & company hiring — the symmetry, kept honest

FACTION DIRECTORS hire from the same board at the same prices,
inside the mandate and handicap law that already binds them:
- NPC FACTIONS: defensive and garrison hiring is FREE within
  budget (a Director may always rent spears to hold its own
  walls), subject to its reserve discipline (§25 — cautious
  reserves; a Director that rents instead of saving is spending
  the seed corn, and its contract choices show in its ledger).
  OFFENSIVE use is bound by the hirer's own legal war set, in
  the strongest form this spec can state it: A BAND MAY ONLY
  FIGHT WARS THE HIRER COULD LEGALLY FIGHT. The handicap block's
  no-offensive-war-against-player-factions rule binds an NPC
  faction's CONTRACTS exactly as it binds its declarations —
  mercenaries never launder a barred war. If the hirer could not
  declare it, the band cannot be hired to fight it.
- PLAYER-FACTION DIRECTORS (§25.7 mandates): hiring is spending,
  and spending is mandate law — ADVISOR proposes contracts,
  STEWARD may sign defensive/garrison/escort contracts within
  the mandate budget cap, VICEROY may sign field-service
  contracts within cap; war declarations remain on the NEVER
  list, and no mandate lets a Director hire a band into a war
  the leader has not declared. Every Director signature is
  ledgered and reversible-by-expiry like every Director act.
- COMPANIES hire ESCORT contracts (caravan/route, §29.2) from
  the company treasury through the /company surface (parity:
  `/company escort ...` rides the same contract machinery) —
  the Companies §17.9 route-security choice is now three-way:
  posted enlisted, mercenary escort, or run the road bare and
  price the risk yourself. NPC companies do the same math with
  their bid handicap; a company that cannot afford an escort
  posts slower caravans, it does not get a free one.

### 29.6 Player membership — sell your sword (Tyler 2026-11-27: "Allow players to join npc mercenary companies")

The system is TWO-WAY: bands hire out, and PLAYERS HIRE ON. A
player may join an NPC mercenary band as a member — a sellsword
with a name on the roster — modeled on the Phase 9 NPC-faction
membership pattern (§25.1–§25.4: join freely, rise by
contribution, graduate at the top). This section CITES that
pattern and states only where the band differs from a faction;
where it does not differ, §25 governs and is not duplicated.

JOINING: any band in a recruiting state (between contracts, or
refilling after losses — the board shows it) accepts player
members through the board: GUI page + `/merc join <band>`, with
the band's terms shown before commitment (current contract
status, wage share table, call expectations). Requirements are
MINIMAL AND NAMED — the complete list:
- CONFLICT OF INTEREST (the one hard bar): you cannot join a
  band whose CURRENT employer is at declared war with a faction
  you belong to, nor a band currently contracted AGAINST your
  faction. Conflicts are data, checked at join and re-checked at
  every new signature: if your faction declares war on the
  band's employer mid-contract, you are not trapped — you are
  RELEASED without breach (the contract's world changed, not
  your word), with standing intact.
- One band at a time. Faction membership is NOT suspended, not
  paused, not second-class: band membership is EMPLOYMENT, not
  allegiance — you remain your faction's person in everything
  except the fights the contract flag covers (below). A faction
  may set its own internal policy about members selling swords;
  that is politics between a player and his faction, not a
  system rule, and the system takes no side in it.
- A Justice desertion/breach record does NOT bar joining —
  captains see it on your record at the board, and it prices
  (starting standing, wage share) like any reputation. Bands
  have always taken desperate men; they just don't pay them
  like honest ones.

THE MEMBER LOOP: the band's daily cycle pays player members
from the band purse on the SAME rails as citizen soldiers (§29.2
payroll): your WAGE SHARE scales with your standing and band
rank — members carry the military rank ladder inside the band
(entry at the ladder's foot; promotion by the contribution
inputs of the Factions military addendum: calls answered,
battles present, contracts completed), and the pay table is the
band's, posted on the board before you join. No contract, no
wages: between engagements a band pays a retainer fraction
(config, small) or nothing — the board says which, in advance;
a sellsword's lean season is honest data, not a surprise.
CALLS: when the band signs a contract, members are CALLED —
GUI notice + login notice, the muster-alert pattern (Factions
addendum) with the contract's type, employer, ROE, and term.
Showing up is the job, and PARTICIPATION IS A FLAG, defined
mechanically: while you operate with the band under its
contract (in its war party, on its escort, at its garrison
post), you carry BAND SERVICE — your kills, captures, and
ledger events in that operation read as the BAND's, under the
EMPLOYER's command responsibility and the contract's ROE, not
your own faction's. Your faction neither gains your glory nor
owns your atrocities while the flag flies; the hirer owns both,
exactly as for citizen soldiers. Step away from the operation
and the flag drops — band service is a place and a duty, not a
state of your soul. SKIPPING CALLS costs standing per missed
call (config), and a pattern of skips is a discharge: the
captain strikes your name, which is a record, not a punishment
— you may sell your sword elsewhere, at the price your record
fetches. A PLAYER IS NEVER FORCED INTO PVP: calls are
invitations with standing consequences, never teleports, never
session obligations, never a lock on the person. The contract
binds the character's standing; the player's evening is their
own. This sentence is an invariant, and any future mechanic
that pressures it is a bug against this spec.
DESERTION (a person's breach, kept distinct from a band's
default, §29.2): resigning BETWEEN contracts is clean — hand
back the name at the muster point, standing preserved, no
record. Leaving MID-CONTRACT without the captain's release is
desertion: a Justice-readable breach record on the PERSON
(standing with that band zeroed, the fact visible to every
captain on the board thereafter), and wages owed to you are
forfeit to the band. The captain may grant release mid-contract
(hard postings shed men; a good captain knows the price of
holding one) — a released member leaves clean.

RISING — CAPTAINCY (a ruling, not an open question): YES, a
player can come to LEAD a band — captaincy by standing, the
mirror of faction GRADUATION (§25.4). When a captaincy falls
VACANT (captain dead, retired, or the band voting with its feet
at dissolution's edge), the band offers the sword to its
highest-standing member — player or citizen, by the contribution
record, no thumb on the scale for either kind. A player who
accepts is CAPTAIN: contracts are now negotiated and signed
PERSONALLY (the board becomes the captain's tool — offers
arrive as proposals with the captain-math shown as ADVICE; the
auto-evaluation that runs an NPC band steps back, it does not
decide), the captain sets roster, discharges, and default ROE
within each contract's terms, and the band's purse is the
captain's to manage under the same payroll law (the roster is
paid before the captain draws — a captain who starves the
payroll discovers §29.2's invariant from the other side: the
band leaves HIM, by the same warning-and-void math, mutiny
being just a default with the names swapped). A player-captain
band remains a MERCENARY COMPANY in full: it holds no land,
flies no faction's flag, lives by contracts, and is hireable by
players and NPCs alike — including, at posted prices and in
public ledger view, the captain's own faction (self-dealing is
not banned; it is VISIBLE, which is the honest cure). The one
bar that survives captaincy is the conflict rule: the band may
not take a contract against the captain's own faction while he
holds both. If a player-captain goes inactive, §25.5's regency
logic mirrors: after the config absence the senior veteran
holds the band as acting captain, and the band endures —
rosters outlive captains; that is what a band IS.
SURFACES (Interface Law): join/leave/standing/calls all ship
twice — the /merc panel (membership page: your band, rank,
standing, wage share, current contract, calls outstanding) and
`/merc join|leave|standing|calls`, with calls ALSO surfacing as
muster-style alerts. A member's standing view shows the math
(calls answered/missed, battles, contracts completed) — no
hidden standing, ever.

### 29.7 Interlocks

- CROWN WAR EXHAUSTION (§C3): mercenary casualties accrue
  exhaustion to the hirer at a LOWER weight than own citizens —
  rented blood costs money, not exhaustion. The weight is one
  config value (`mercenaries.exhaustion-casualty-weight`,
  proposed default 0.25 against the soldier weight in §C3's
  class table), read by Crown from `MercenaryMath`, not
  re-implemented there. The asymmetry is the industry's whole
  sales pitch and it is priced honestly elsewhere: mercenaries
  cost treasury every single day, dead or alive, and a captain
  who dies famous still makes the gazette — money and glory
  bleed even when exhaustion doesn't.
- JUSTICE reads the records this system writes: contract
  breaches, personal desertions (§29.6), band defaults and
  employer defaults (as ledger debts), and bribe attempts
  against contracted bands (§29.2). Justice adjudicates; this
  system only writes clean records for it.
- THE ANNALS take: band foundings that matter (a band earning
  its first epithet), great contracts (value above the config
  chronicle threshold), captaincies changing hands (including a
  player's), and every band destruction. The gazette draws its
  military folklore from the same entries.
- VETERANS & MEMORIALS (§24.9): band service is service — a
  citizen soldier's band years count toward veteran standing,
  and dead mercenaries are named on the memorials of the
  muster point they fell from, though no faction claims them.
- NON-GOALS (named, so nobody builds them by drift): HOLY
  ORDERS are Faith's — temple guards and faith warbands live in
  the Faith design; mercenary bands are secular companies and
  no band takes a faith charter in this system. ESPIONAGE COVER:
  bands are not a cover-identity channel (§25.11) — a
  contract-loyal band is the worst imaginable spy vehicle, and
  no agent rides one in this design.

### 29.8 Math-as-spec — `MercenaryMath` (pure logic, tested with the Phase 9 build)

- `effectiveStrength(roster)` — rank/quality-weighted strength,
  the same weighting the war GUI's expected-defenders math uses.
- `capFor(hirer)` — the §29.3 caps composed: hirer fraction of
  own muster, population fraction, server cap headroom, war-host
  majority check at muster time.
- `quote(band, type, termDays)` — signing payment + daily wage
  from size, quality, captain premium, employer-reputation
  adjustment; the board's number, reproducible by anyone.
- `payrollStep(contract, paid)` — the default timeline as a
  state machine: PAID → WARNING (one missed cycle) → VOID
  (second consecutive miss), with debt accrual and employer-
  record writes as pure outputs.
- `exhaustionWeight(casualtyClass)` — mercenary classes at the
  §29.7 config weight, citizens at §C3's table; one function,
  Crown cites it.
- `reputationStep(ledger, event)` — contract honored / default
  suffered / battle / epithet threshold crossings
  (`epithetFor`), employer-reputation steps and refusal floor.
- `standingStep(member, event)` — §29.6 member standing: calls
  answered/missed, battles, contract completions, discharge and
  desertion outputs; `captainSuccessor(band)` — the vacancy
  offer order by contribution record, player and citizen in one
  list.
- `bandViability(band)` — dissolution check (roster floor,
  captain vacancy with no successor), scattering outputs.

### 29.9 Config (`mercenaries.*`)

seed-band-count · roster size bands + viability floor ·
base-wage-per-soldier-day + quality/captain multipliers ·
signing-fraction (default 0.25 of term wages) · hirer-strength
fraction (default 0.5) · population fraction · server strength
cap · bodyguard detachment cap · retainer fraction between
contracts · exhaustion-casualty-weight (default 0.25) ·
employer-reputation refusal floor · chronicle contract-value
threshold · member call-skip standing cost · captain-absence
days before acting-captain. Every number in this section is a
config value; the defaults above are design defaults for the
balance audit to judge, not locked calls.

### 29.10 Player-founded bands — the third side of the triangle (Tyler 2026-11-27: "Let players make meecenary companies too")

THE TRIANGLE, COMPLETE: §29.1 put NPC bands in the world;
§29.6 let players JOIN them; this chapter lets players FOUND
their own. Three kinds of band, ONE board, ONE contract law:
NPC bands, player-crewed NPC bands (§29.6 captaincy), and
player-founded bands sit on the mercenary board (§29.4) as
peers, quoted by the same `MercenaryMath.quote`, judged by
the same reputation ledger, and bound by the same §29.2
invariants. A hirer reading the board cannot tell from the
contract which kind of band he is signing — only from the
name, the captain, and the record, which is exactly the
information the board exists to show.

COMPANY-FORM (the shape, settled by this chapter): a
player-founded band is a COMPANY-FORM organization built on
the ArgutusCompanies chassis, cited not re-invented —
FOUNDING flow, roles, and treasury per Companies §1 (a
player founds, names the band, and becomes its head; the
treasury is a Vault-railed band bank; founding cost is
config); GOVERNANCE per Companies §4 (see DEPOSITION below);
CONTRACT discipline per Companies §6's board-and-escrow
pattern as specialized by §29.2 (the mercenary contract is
the band's contract type; the Companies board and the
mercenary board are cousins, not twins, and a band's
contracts live only on §29.4's board). MINUS THE LAND HALF:
Companies §2/§3 do not apply — no claims, no HQ territory,
no tenancy, no industries. A band's assets are its ROSTER,
its TREASURY, and its NAME (the §29.1 reputation ledger) —
nothing else can be seized, taxed as land, or overclaimed.
PLUS THE WAR HALF, which is §29 itself: fighting obligations
and ROE under contracts (§29.2), command responsibility
(the hirer owns the band's ledger lines under his orders),
and the rented-strength caps — read carefully: a
player-founded band HIRED OUT counts against the EMPLOYER's
§29.3 caps (`capFor(hirer)`), never against its own. Founding
a band is not a way to field strength outside the cap math;
the band's swords are rented strength in the hirer's host,
whoever forged them. (Corollary, stated so nobody builds the
loophole: bands do not hire bands. A band under contract
cannot sub-contract another band to fill its roster — rented
strength cannot rent strength, or the caps are a fiction.)

CAPTAINCY & DEPOSITION: the founder is the band's first
CAPTAIN, and everything §29.6 wrote about a player-captain
is simply this band's native state — contracts arrive as
proposals with the captain-math shown as advice, the captain
signs personally, sets roster and default ROE, and manages
the purse under payroll law (the roster is paid before the
captain draws). The Companies §4 board pushout has its band
analog, renamed for the form: DEPOSITION — any OFFICER of
the band (roster members at or above a config rank on the
military ladder; officers are the band's board) may call a
deposition vote naming a successor FROM the officers.
Majority of the officers passes it → the captain is deposed
to ordinary member (not kicked — Companies §4's rule), the
successor takes the sword, and a config cooldown locks
re-votes. A band is a voluntary company of armed people; a
captain who has lost his officers has lost the band, and the
system writes that down instead of pretending otherwise.
Vacancy without a vote (death, retirement, inactivity) runs
§29.6's law unchanged: the sword is offered by contribution
record, and §25.5's regency mirror holds the band meanwhile.

TREASURY & PAYROLL: contract income (signing payment + daily
wages, §29.2) lands in the band treasury; the NPC daily
cycle (04:00 America/Detroit) runs the band's roster payroll
out of it exactly as it runs any company's — the band is an
employer on the same rails, and §29.2's payroll state machine
(`payrollStep`) is the band's internal law too: a player
band that cannot make payroll WARNS, then its soldiers
exercise §4.5's discipline from the inside — citizen soldiers
strike and quit to the migrant pool, player members are
released without breach (the band defaulted, not them), and
the captain learns what §29.6 promised: unpaid swords leave,
and it does not matter whose name is on the charter.

SAME LAW, BLANK NAME: a player-founded band's reputation
ledger (§29.1) starts EMPTY — no founding bonus, no borrowed
glory from the founder's faction record; contracts honored,
defaults, battles, and epithets accrue by
`reputationStep` identically to an NPC band's. Contract
loyalty and the unpaid-wages default timeline are §29.2's,
word for word. NPC DIRECTORS evaluate player bands on the
board by the same reputation data they use for NPC bands and
CAN hire them (defensive/garrison/escort within their own
mandate and handicap law, §29.5) — a player band's best early
customers may be NPC factions, and a famous player band will
be bid for by Directors who have never met its captain. The
employer's side is symmetric: a player band that takes a
Director's coin is bound by the same contract-loyalty, and a
Director who stiffs a player band takes the same employer-
record default a player hirer would (§29.2) — the board does
not grade on a curve for anyone.

RECRUITING CITIZENS — the band as employer: a player band
recruits soldier citizens under the SAME rules as every NPC
employer in this spec. The recruit is a full citizen record
(§29.1: purse, family, death pipeline) whose employer of
record is the BAND; he is hired through the recruiting
surface (§29.4 board + /npc hub pattern, §4.1) for the §4.1
hire fee paid from the band treasury, arrives with generated
name, race tag, and trait, and enters at the foot of the
military rank ladder. The §4 lifecycle binds with "owner"
read as the band throughout: an assigned bed at the band's
HOME MUSTER POINT (the camp is the band's HQ-area analog for
§4.2 — a place, not a claim, per §29.1), food drawn from the
band's designated camp chest (§4.3), wages from the band
treasury (§4.4 as run by the payroll above), strike/quit
discipline (§4.5), and the standard death pipeline with the
band as crew (§4.6). Bands also recruit from the factionless
veteran/migrant pool (§29.1's growth source) through the
board — a discharged veteran walks onto a player band's
roster by the same door he walks onto an NPC band's.
FLAGGED DIVERGENCE (a choice, stated, not a silent one):
§6's `caps.citizens-per-company` (10) does NOT bind a band,
even though a band is company-form. Reason: §29.1's size
bands (Skirmish / Company / Legion-scale) are the band's own
roster law and run past 10 by design; applying the trade-
company citizen cap would strangle Legion-scale bands at
birth. What binds instead: a per-band roster cap (config,
by size band), §29.3's server-wide band-population cap, and
the hard server NPC budget (`caps.npcs-per-server`, §6/§9)
— a player band's recruiting stops at those numbers, and the
surface shows WHICH cap stopped it, per §4.1's discipline.
Player members (§29.6 pattern) are not citizens and never
count against any NPC cap.

LEAVING A BAND TO FOUND ONE (the §29.6 interlock): a player
may resign from an NPC band and found their own — the exit
runs §29.6's law (clean between contracts; mid-contract
without the captain's release is a desertion record, and
founding a band does not launder it — the record follows the
person onto the new band's board page for every hirer to
read). The founder takes NO ROSTER with them: members are
people, not assets, and no roster entry moves by the
founder's act. Anyone who follows does so by their OWN act —
player members resign and re-enlist under §29.6; citizen
soldiers must first leave the old band by its own doors
(discharge by their captain, or quit under §4.5) and then be
recruited fresh, at the new band's hire fee. DISCHARGED
VETERANS are the natural first roster: a mustered-out or
discharged citizen — INCLUDING A DISCHARGED NPC CAPTAIN —
is a recruitable individual like any other, and a veteran
captain's record walks in with him (the band's quality math
reads it, §29.1; he serves as an officer under the player
captain, and if the sword ever falls vacant §29.6's one
list, no thumb on the scale, may offer it to him).
FLAGGED (registry note): a band is company-FORM but is
registered in the MERCENARY registry, not the Companies
registry — band membership (as founder-captain or member)
does NOT consume the player's one-company membership under
Companies §1. A trade CEO may also captain a band. The
chassis is borrowed; the registries are separate, and no
surface in either plugin may treat the two memberships as
the same fact.

DISBANDING: a captain may disband the band — owed wages are
paid first out of the treasury (a captain cannot disband
out of a wage debt; any shortfall becomes a ledger debt on
the founder's record under §29.2's employer-default pattern),
citizen soldiers scatter to the migrant pool, player members
are released clean, the treasury's remainder goes to the
founder, the name retires, and the Annals take the entry
(§29.1/§29.7: a band's end is chronicle, like its founding
epithet was). Involuntary dissolution is `bandViability`
(§29.8) unchanged — a player band below the floor or
captainless past its succession dissolves exactly as an NPC
band does.

SURFACES (Interface Law): founding and management ship
twice, like every company surface. GUI: a FOUND A BAND page
on the mercenary board (both doors, §29.4) and a captain's
management page in the /merc panel — roster + ranks, officer
list and deposition calls, treasury and payroll state,
contract offers and actives, recruiting, disband — mirroring
the /company hub's layout discipline. TEXT PARITY:
`/merc found <name>`, `/merc band` (the management view),
`/merc band recruit`, `/merc band officer <member>`,
`/merc band depose` (call/confirm the vote),
`/merc band disband`, with the board's existing hire-side
commands (§29.4) reading player bands without distinction.
Admin/RCON status in the house pattern.

CONFIG (`mercenaries.*`, extending §29.9): founding fee
(Companies §1 pattern) · minimum founding roster (founder +
citizen soldiers recruited at founding; proposed default 2 —
a charter below the floor never activates) · per-band
roster caps by size band · officer rank threshold for
deposition eligibility · deposition vote cooldown ·
muster-point placement discipline (§29.1's, unchanged).
Design defaults for the balance audit, not locked calls.

### 29.11 Fleet service — the naval contract group (R70, Tyler 2026-11-27)

Tyler's addition to the triangle's world: the sea has
mercenaries too. FLEET SERVICE is a fifth contract group on
this section's rails (§29.2's terms, payroll and invariants
unchanged) for bands that work afloat.

NAVAL CAPABILITY — a band attribute, recorded on the band
record (§29.1) and shown on the board beside size and quality:
- **LAND** — the default; the band signs no fleet contracts.
- **NAVAL** — the band's roster is a ship's company: it signs
  fleet contracts only (its soldiers are crews, its captain a
  sea-captain; quality reads seamanship-weighted experience).
- **DUAL-SERVICE** — the band works both halves: it may hold
  land contracts (§29.2's four) AND fleet contracts, never
  both at once — a band under contract is where its contract
  is, and the contract-loyal invariant (§29.2) binds the whole
  roster, not the half that happens to be ashore.
The attribute is EARNED, not picked from a menu at seeding:
a band gains NAVAL (or DUAL-SERVICE, if it also holds a land
record) by crewing real sailings — citizens with sea time
(§28.6 ship crews, cited) rallying under a captain with a
sea record, or a land band whose roster accumulates the
config sea-service threshold (`mercenaries.fleet.
sea-service-days`, DESIGN DEFAULT) across escort and trade
sailings. The board shows the attribute and the sea record
behind it; a band cannot advertise water it has never sailed.

THE CONTRACTS (fleet group, quoted like every contract —
signing payment + daily wages, fixed term, renewal window):
- **BLOCKADE SERVICE** — the band's armed hulls and crews join
  a hirer's blockade commitment under the Blockades SPEC
  (§B-series, cited): the band's ships count in the hirer's
  commitment exactly as the hirer's own hulls do, under the
  HIRER's command responsibility — rented hulls rent the
  ledger line too (§29.2's rule, at sea unchanged).
- **CONVOY ESCORT (SEA)** — the escort slot on sea routes
  (§24.5/§24.6 read Mode.SHIP): the band's hulls sail with the
  convoy; interception and piracy read its posted strength as
  they read any escort's.
- **PORT GUARD AFLOAT** — the band's strength posts to a named
  port's defense from the water side: it counts in that port's
  `portGuards` for blockade purposes (Blockades §B4 — posted
  strength is posted strength, §29.11's mirror of the garrison
  rule) and in the port's expected-defenders as a garrison
  does.
SEA TERMS: the band sails the HIRER's hulls or its OWN where
the band holds hulls (band-held ships are band assets on the
§28.6 ship record pattern — a naval band between contracts
keeps its hulls berthed at its home muster point's coast, or
lies at anchor off it; a band with no coast keeps no hulls and
signs crew-only contracts onto hirer hulls). Wages price
crew + hull where the band provides both (the board quote
shows the split — no hidden dice, §29.1's rule). UNPAID = THEY
SAIL HOME: the §29.2 invariant in salt water — first miss,
WARNING, the band holds station and takes no new orders;
second consecutive miss, the contract VOIDS and the band
departs under safe conduct for its home muster point, owed
wages becoming the same LEDGER DEBT on the same public
EMPLOYER RECORD. A blockader whose rented fleet sails home
mid-siege learns what his word is worth in two elements.
CAPS: fleet-service strength counts against the hirer's
§29.3 caps exactly as land strength does (the war-host
majority rule reads a pooled blockade commitment's rented
share the same way — mercenaries never the majority of a war
host, on water either), and BLOCKADE SERVICE additionally
requires a DECLARED war the hirer could lawfully commit its
own fleet to (§B2's gates, cited — a band cannot rent a
faction a war it may not fight itself).
SURFACES: the board (§29.4) gains the fleet group — naval
attribute filter, fleet contract pages, the same quote/hire
flow; text parity in the §29.4 command set (`/merc` board
filters + hire verbs read the group without new grammar).
CONFIG (`mercenaries.fleet.*`): sea-service threshold for the
attribute · crew-only vs crew+hull quote split display ·
naval seed share at Phase-9-style seeding (DESIGN DEFAULT:
a minority of seeded bands start NAVAL where the coast
allows). All DESIGN DEFAULTS for the balance audit.

### 28.16 Phase 9 wave 1 — NPC factions + the Faction Director + the autonomous growth loop (SHIPPED in v1.2.0 / 1.2.0-hybrid1, 2026-11-27)

Foundation wave for §25; later Phase 9 waves (politics §25.9/§25.10,
espionage, mercenaries §29) build on these stores and APIs in the same
tree. NOT deployed by this wave — jars staged at staged-phase9/ for the
coordinator's central deploy.

SHIPPED:
- `store/NpcFactionStore` (npc-factions.yml): per-NPC-faction entry
  (control state DIRECTOR/PLAYER_LEADER/REGENCY per
  `ContributionMath.controlFor` — storage here, TRANSITIONS owned by
  the politics wave; default DIRECTOR; empty Director persona slot
  reserved for that wave; founded day, origin, growth stage, beds,
  expansion watermark, capped faction log) + per-player-faction
  DirectorEntry (mandate, posture, population target, budget caps,
  request auto-approve cap, state-company caps, industry whitelist,
  leader-approved plan list, daily briefing, capped activity log with
  undo references, claim-approval queue). Public getters/setters are
  the later waves' surface. Codec round-trip tested.
- Seeding (§25.12): on first enable (and retried on the daily cycle
  until it lands), `npc-faction.seed-count` (default 2) factions are
  created via Factions `createSystemFaction` (hook extended
  reflectively: createSystemFaction, claimLimit, setHome, and a
  programmatic claim that mirrors claimChunk's bookkeeping minus the
  Player actor — caller pays the cost). Governments from
  `npc-faction.seed-governments`; capital searched on unclaimed land
  at `capital-min-distance-blocks` (750) from every player faction
  home and other capitals; founding claim + home set; capital point
  designated in TownStore (plot) with one empty town chest as the
  food/material store; founding population = founder + seed-population
  (default 5) real NpcRecords homed/bedded at the capital, Seedling
  stage. SEEDED SMALL (seed-shape test). Land-search failure seeds
  fewer and logs — never crashes, never force-claims player land.
- Director daily cycle for NPC factions inside `runDaily`, inside the
  HANDICAP BLOCK (all `npc-faction.*`: claim cap ≈1/3 via
  `FactionDirectorMath.npcClaimCap`, citizen cap 15, build cadence
  ×0.7 applied as a daily gate on build/institution steps, expansion
  decisions only every 3 days, reserve ratio 0.35, bid-penalty extra
  0.10 carried in config for company bids). The §25.12 loop runs IN
  ORDER via the new pure `logic/GrowthLoopMath.decide`: (1) food
  security (reserve-days target; BREAD buy contracts on shortfall,
  treasury-funded through CompaniesHook), (2) housing (TownPlanner
  via BuildEngine.checkAutoStart, houses first; material buy
  contracts on shortfall), (3) population (unaligned-pool hires at
  handicapped cadence, hire fee BURNED from the treasury exactly like
  a player hire; migration/generations already run globally), (4)
  jobs (residents posted to missing industries; state companies),
  (5) territory (ONE contiguous claim, only when population presses
  capacity AND treasury ≥ claim cost + reserve floor AND cap AND
  expansion day), (6) institutions (planner queue at thresholds).
  BRAKES in GrowthLoopMath + tests: food < reserve or beds < citizens
  blocks recruitment and claims; unemployment > half pauses expansion
  (jobs step still runs to lift it); treasury below the reserve floor
  or a food deficit = consolidation mode (food/housing fixes only).
  NO spawned money or resources anywhere: every spend is a treasury
  withdrawal, every contract escrowed, refunds on failure.
  Government flavor (LIGHT TOUCHES, honestly scoped): Collective runs
  under the same loop with jobs absorbing before foundings (ordering),
  Warband posts hunters to guard-post industries first (raids stay
  within war law — the Director has NO war action at all, and no
  offensive war vs player factions exists in its vocabulary), Feudal
  logs outlying claims as fiefs (full fief splintering = politics
  wave), Theocracy logs faith-following from citizen faith records
  (faith-spread mechanics = Faith/politics waves), Oligarchy profit
  gating not separately modeled (treasury/reserve brakes bind it).
- Player-faction Director (§25.7, the MIRROR): mandate per faction,
  leader-set, default OFF. ADVISOR stores a daily briefing (payroll
  health, food days + beds, migration tracked arrivals + pull score,
  project status, suggested actions incl. state-company proposal).
  STEWARD executes standing orders within leader-set budget caps
  (`FactionDirectorMath.withinBudget`, per-action + per-day): food
  top-up buy contracts, wage-shortfall alerts, road-grade maintenance
  notes (execution rides the daily roads pass), infrastructure-request
  auto-approve under the value cap, material contracts for active
  projects. VICEROY adds hiring toward the leader-set population
  target, buildings from the leader-approved plan list, and state
  companies. Online-pause: with the leader online, recruitment above
  `director.online-pause-threshold` waits. THE NEVER LIST is enforced
  by ABSENCE: `GrowthLoopMath.Step` contains no war/nationalization/
  government-change/dismiss/kill/ballot/campaign step, and tests
  assert no NEVER action is mandate- or NPC-allowed at any level and
  that player-faction claims are QUEUE-only at every mandate/posture.
  Every executed action lands in the per-faction activity log;
  reversible actions undo: open contracts cancel via a new
  CompaniesHook.cancelOpenContract + escrow refund, queued claims
  dequeue, queued projects cancel via BuildEngine.cancelProject.
- State companies (§25.8): founded through the existing NPC-company
  path under Companies law, tagged as state companies in the store,
  flavor table in `GrowthLoopMath.stateCompanyForm` (Fascist state
  enterprise, Collective co-op, Junta military supplier, Theocracy
  temple workshop, Monarchy crown company, Feudal household company,
  Technocracy certified firm); leader industry whitelist, max
  simultaneous (default 2), per-founding budget cap. VICEROY founds
  directly; ADVISOR/STEWARD propose and the leader one-click approves
  (`/npc director statecompany`, panel button). Republic/Oligarchy
  found NOTHING — briefing carries the charter-management line
  instead; Anarchist mandates clamp at STEWARD.
- Growth posture (§25.12 mirror): MAINTAIN (default) / GROW /
  CONSOLIDATE on the DirectorEntry; the dashboard (food days, free
  beds, unemployment, treasury-floor status) is computed by the same
  `dashboardFor` the Director acts on, and pause reasons are stored
  and shown ("the engine reports why"). NPCs-off (§28 toggle) = no
  growth engine for that faction. Zero-build guarantee (§28.9)
  honored: the Director needs no leader-placed block; the one
  management act it can wait on is a designated build plot (any
  officer may mark one), and it says so in the log instead of failing.
- Surfaces (INTERFACE LAW parity): Director panel page in the /npc
  hub (mandate/posture cycle buttons, briefing + dashboard + activity
  log as panel lines, claim-approval button, undo button, state-
  company approval button; read-only for NPC factions) AND
  `/npc director [mandate|posture|target|budget|briefing|log|
  approveclaim|undo|statecompany|plan|status]` with tab completion;
  NPC-faction overview in the hub AND `/npc factions [seed]`; admin/
  RCON status via `/npc director status` (console-safe) and the
  overview in `/npc factions`. PARITY LINE: Director panel (hub) ≡
  /npc director — every panel datum and every leader action exists in
  both; NPC Factions panel ≡ /npc factions; /npc director status is
  the RCON surface for both.

TESTS: 280/variant green (258 baseline + 22 new): GrowthLoopMathTest
(15 — loop ordering: no claim while food < reserve, no recruitment
while beds < citizens or food < reserve; brakes under treasury/food
deficit; unemployment brake; player claims queued-never-bought at
every mandate × posture; expansion interval + cap; seed-state shape
+ locked handicap numbers; NEVER-list absence; state-company flavor
+ asymmetry; reserve/food math) and NpcFactionStoreTest (3 — codec
round-trips, OFF/MAINTAIN defaults, control-state machine).

NAMED REMAINDERS (wave 1, honest):
- Persona effects (§25.9 PoliticsMath personas steering Director
  targets): the persona SLOT ships in the store; persona-driven
  behavior lands with the politics wave that fills it.
- Feudal fief splintering and Theocracy faith-spread growth are log-
  level flavor this wave (above); full mechanics belong to the
  politics/Faith waves. Warband raiding is deliberately NOT
  implemented: the Director has no war vocabulary this wave.
- Republic/Oligarchy charter/contract-priority management is a
  briefing line this wave; no charter registry exists yet to manage.
- NPC-faction company bids: the extra −10% handicap is config-carried
  (`npc-faction.bid-penalty-extra`) and the math is tested in
  FactionDirectorMath; Companies' bid path exposes no addon hook to
  apply it — named API gap, same class as the §19.4 climate gap.
- Seeded capitals designate an empty town chest placed by the plugin
  (founding infrastructure, no contents); food security fills it only
  through real contracts/work, per the no-spawned-resources law.
- Migration pull for NPC factions reuses the global migration pass
  and MigrationMath scoring (destinations include NPC factions via
  allFactions); no NPC-specific migrant quota beyond the citizen cap.

## 30. Great Projects — the monumental layer (Tyler approved the system 2026-11-27; DESIGN chapter — implementation wave to be scheduled; all numbers DESIGN DEFAULTS awaiting Tyler / the balance audit)

(Appended at file end per this file's convention — §28.16's record
physically precedes this chapter; nothing above is renumbered.)

### 30.1 What a Great Project is — and is not

The catalog (§19, §28.10e) builds a town: houses, a temple, a jail —
sized to a settlement, queued by the planner, raised in hours of
builder-time. A **Great Project** is the class above that:
faction-scale, multi-day, staged construction that a faction points
at its map and its history. The catalog builds a TEMPLE; a project
raises the CATHEDRAL. The planner (§20) lays town streets; a project
drives the HIGHWAY between two claims. A project is a BuildEngine
job with four things no catalog build has: **stages** (each stage a
visible change in the world), **a staged bill** (materials drawn
stage by stage, §30.5), **a workforce allocation** (builders are a
contested resource, §30.6), and **a name in the Annals** (§30.10).

The heart of the chapter is §28.9, unchanged and absolute: **the
leader places ZERO blocks.** NPC labor builds everything; officers
perform management acts only (designate the plot, set the priority)
— and §28.9 already rules those are not construction. No stage, no
bill, no benefit of any project in this chapter may require the
leader — or any player — to place a block, craft an item, or stand
anywhere. Requirements bind the FACTION (materials, money,
citizens), never anyone's hands. Progress accrues on the **daily
cycle only**: there is no project chore, no daily check-in, nothing
to click to make it go faster. A player who loves building may
still hand-build anything they like and designate it (§28.10d) —
that path stays an option, never a requirement, and it is not a
project.

### 30.2 The project list

Seven project types. Siting for all of them is §30.3; bills and
workforce are §§30.5–30.6; every benefit below is an input consumed
by the cited system — this chapter defines the project's side of
each contract and redefines nothing on the other side.

1. **INTER-CLAIM ROAD (highway class).** Connects two of the
   faction's claims, or a claim to a border gate (§20.1). Stages:
   survey & grade → surface → lighting & wayposts. This is NOT a
   §20 planner road: planner roads are intra-town and automatic;
   the highway is deliberate, named, and built between claims.
   Benefits: the segment joins the §24.6 transport network (tolls
   per §24.6 where the faction sets them); NPC efficiency per
   §20.3; caravan routing (§24.5) prefers completed highways; and
   the **player-speed benefit of §30.11** — this project is where
   Q13 lands.
2. **WALLS (perimeter works).** Fortification segments along a
   claim's edge, with checkpoint gates in the §20 government style.
   Built per claim, in segments, so a border can be walled over
   several projects. Benefit: a defense input to the war systems —
   a walled claim is harder to occupy (Crown's occupation math
   consumes the wall state as a cited modifier; the number lives in
   Crown's config, not here) and a wall segment must be **damaged
   down a stage** (§30.9) before occupation of that edge proceeds.
   Peacetime: gates are toll/checkpoint points per §24.6.
3. **CATHEDRAL.** Faith's top holy-site tier (§27: shrine / temple
   / cathedral) built as a PROJECT, not a designation and not a
   planner build. The §28.10e CATHEDRAL template supplies the
   geometry and government styling; the project system supplies the
   scale and staging (foundation → nave → towers & consecration).
   The planner NEVER auto-queues a cathedral — it is project-only,
   so no town wakes up to find its treasury committed to one. The
   cathedral registers with ArgutusFaith as a holy site exactly as
   catalog churches do (§28.10e), on the Factions altar system
   Faith extends (FAITH-SPEC §F3 anti-duplication — cited, never
   duplicated here). Benefits are Faith's cathedral-tier effects
   (conversion radius, priest staffing, pilgrimage on the §24.6
   network) plus the completion effects of §30.10. **Approval
   gate (Tyler's ruling R24, 2026-11-27):** a cathedral project
   may only be APPROVED once the faction's Faith settlement is
   resolved — no longer settlement-pending; a cathedral IS a
   state answer, and the state must have one first. (Argutus's
   own settlement is still pending; its cathedral waits.)
4. **GRAND HARBOR.** The monumental form of the §24 ports: docks,
   cranes, a warehouse row. Stages: quay → cranes & rigging →
   warehouse & lighthouse. Benefit: raises the port's **capacity**
   number that §24 ports & ships and §24.5 caravans consume (ships
   berthed, cargo throughput); the warehouse row is company-storage
   adjacency per §21.1 store 3 — tenant companies at a Grand Harbor
   get the logistics adjacency the transport network already prices.
5. **AQUEDUCT & GRANARY (food-logistics pair).** Two builds, one
   project class — a faction may raise either or both. The
   AQUEDUCT is a water work from a source to the home claim; the
   GRANARY is monumental food storage beside the HQ. Neither
   rebuilds any food system: both feed the existing ones. The
   granary raises the **storage ceiling** behind the §21.1 food
   chest chain (the growth loop's food-security step, §25.12 step
   1, targets reserve-days — a granary is what lets a large faction
   actually HOLD its reserve target). The aqueduct raises the
   effective reserve the same step computes and blunts the food
   side of §28.10c shocks (harvest blight, flood, well
   contamination hit a faction with an aqueduct at reduced food
   loss, inside the shock caps — the reduction is a ShockMath
   input, cited not redefined).
6. **FACTION HALL / PALACE.** The seat-of-government monument:
   council chamber, treasury vault dressing, and the project's one
   unique mechanic — **artifact display slots**
   (`great-projects.hall-display-slots`, DESIGN DEFAULT 8). This
   chapter defines DISPLAY CAPACITY ONLY: a slot is a pedestal
   point in the hall (a BuildingValidator point, §28.10d pattern).
   What an artifact is, how it is made, stolen, inherited or
   empowered is the Artifacts spec's chapter (companion spec, this
   wave) — the hall is where a faction PUTS them, and a displayed
   artifact's audience effects, if any, are defined there, not
   here. Secondary: the hall is the natural neighbor of the
   EMBASSY building type (§28 marriage chapter) and the prestige
   surface for §30.10's completion record.
7. **THE GREAT WORK (masterwork forge-monument).** Added by
   Tyler's ruling R7 (2026-11-27). A forge-monument: part
   smithy-cathedral, part treasury sink, raised for one purpose —
   on completion it PRODUCES exactly one artifact, minted through
   the Artifacts spec's creation rules (Artifacts §A3.6: class and
   name fixed at this project's dedication, commissioner = the
   building faction, makers = the project's master crew). The
   price is Tyler's own words — "extremely extremely expensive":
   the bill and stage count run an ORDER beyond the cathedral
   (`great-projects.great-work.bill-multiplier`, DESIGN DEFAULT
   10× the cathedral's staged bills; stage table likewise
   extended). The artifact IS the benefit — beyond §30.10's
   completion record the Great Work grants nothing, and a faction
   that cannot say why it needs a legend in physical form should
   not start one.

Government styling for every project comes from the §19 style
table (layout/materials per government) exactly as catalog builds
— a Fascist cathedral and a Collective cathedral are different
buildings. Anarchist note: Anarchists get desire-path highways
(§20.2's aesthetic at project scale — the road project completes
as a worn, waymarked route, no plaza dressing) and raise no
Cathedral or Palace (no throne, no altar-throne: the types are
absent from their propose list, by the same logic that gives them
no planner); their Hall slot is a Commons with the same display
capacity. Warband walls are palisade-class (material bill swaps to
timber-heavy). Flavor only — the math below is government-blind
except where a cited system already prices government.

### 30.3 Siting — projects live in claims

A project sits **in the faction's own claims** (Factions claims —
cited; this chapter owns no land system). The proposing officer
designates the plot/anchor points with the existing point tools
(§28.10d pattern: `/npc point` + designate), inside a claim the
faction holds; BuildingValidator checks footprint, claim
ownership, and overlap with existing buildings/projects. The
inter-claim road is the one project that LEAVES claim land: its
segments cross the faction's own claims and the unclaimed land
between them; a segment entering ANOTHER faction's claim follows
§20.1 exactly — border gate, diplomacy agreement, joint segment
as a joint project (both factions' bills and workforces, split
per the agreement). Walls sit on the claim edge they defend. A
cathedral/harbor/hall/aqueduct/granary anchors in one claim and
never spans.

### 30.4 Proposal & approval — who may start one

- **Leader:** proposes and approves freely; the propose action IS
  the approval for a leader. Any officer may PREPARE a proposal
  (plot designated, bill computed, shown in the surfaces) — it sits
  as a draft until the leader approves or a mandate covers it.
- **Director (player factions, §25.7 mandates):** ADVISOR lists
  proposed projects in the daily briefing with bill and readiness,
  starts nothing. STEWARD may run an already-APPROVED project
  (posting its material contracts is already Steward work, §28.16)
  but may not approve a new one. VICEROY may approve and start
  projects from the **leader-approved plan list** (the same list
  mechanism as Viceroy buildings, §28.16) within the mandate's
  budget caps. The NEVER list binds unchanged: no mandate level
  lets the Director propose a project whose purpose is a NEVER
  item, and projects are never a back door to claim purchases —
  land is still the leader's signature (§25.12).
- **NPC factions (Phase 9):** the Director proposes and builds
  under the HANDICAP BLOCK (§25): project stage progress is a
  build step, so the ×0.7 build cadence gates it, and the growth
  loop (§25.12) treats institutions/projects as its step 6 —
  a project starts only when food, housing and jobs are green,
  under the same brakes. NPC factions favor the aqueduct/granary
  and walls in their government flavor order; cathedrals only for
  Theocracies and faith-majority factions (their §28.16 log-level
  faith flavor, made structural here).
- **Joint projects (Tyler's ruling R22, 2026-11-27):** ANY
  project type may be raised JOINTLY by two or more factions —
  not roads only. A joint project needs every partner leader's
  approval (a joint proposal, recorded); its staged bills split
  per the recorded agreement (default even split, DESIGN
  DEFAULT), each partner drawing its share from its own chest
  and treasury under §30.5; workforce draws from every partner
  under §30.6 in each; completion credit is SHARED — every
  partner takes the §30.10 Annals entry, and the Crown triumph
  delta splits per the bill split. Siting still follows §30.3:
  the project anchors in one partner's (the host's) claim; roads
  keep their §20.1 segment rule.

### 30.5 The bill — staged draws, real materials, escrowed money

Every project type has a **bill per stage** (materials by stage,
computed by `ProjectMath` from footprint/length like
`RoadPlanner.segmentCost` and the §19 template bills — the bill is
data on the project type, government style swaps materials per
§19/§20.2). The draw discipline is §21's, unchanged:

- A stage draws its materials from the **faction material chest**
  (§21.1 store 1) **only when the stage starts** — nothing is
  reserved or consumed for later stages, so an abandoned project
  (§30.8) never strands a treasury's worth of stone in a field.
- Shortfall at stage start → **buy contracts** post automatically
  (§21.2), exactly as §20.3 roads do; a faction may instead sign a
  **company supply contract** (Companies contract machinery —
  cited) naming a company as the stage's supplier, delivered into
  the material chest and auto-counted on deposit (§21.1). Players
  may deposit directly toward the open stage — credited as supply
  per §21.3.
- **General contractors (Tyler's ruling R21, 2026-11-27):** a
  faction may hire a COMPANY as general contractor for a stage
  or for the whole project — the company's own citizen workforce
  does the building, paid company labor rates out of the stage
  escrow (Companies wage machinery — cited), under the same
  staged bills and the same BuildEngine placement. Supply
  contracts (above) and general contracting coexist: a faction
  may supply its own stone and hire the crew, hire both, or use
  its own citizens throughout. The zero-build guarantee (§30.1)
  binds the hiring faction's LEADER — he places zero blocks
  whoever swings the hammers.
- Money: stage costs (contract escrows, hauler fees, any bought
  materials) are **faction treasury withdrawals, escrowed per
  stage**, under the GrowthLoop discipline — every spend a
  withdrawal, every contract escrowed, refunds on failure, **no
  spawned money or materials anywhere** (§5 safeguards apply in
  full).
- If the chest plus contracts cannot cover the next stage, the
  project **pauses** — it does not fail, does not decay, and says
  why in the surfaces ("stage 3 waiting: stone brick 40/120").
  Pausing is a state, not a punishment.

### 30.6 Workforce — allocation and the priority rule

Projects draw builders from the same citizen workforce as §19
town building and ordinary jobs (§3 roles; builder work at the
standard worker rate law — the 28%-of-player rate and the 50%
absolute ceiling of §2/§3 apply to project labor unchanged, which
is WHY great projects take days: the rate law is the pacing).
Allocation is set **at the daily cycle** — no worker is pulled off
a service desk or a job mid-day for a project. THE PRIORITY RULE,
in order, evaluated each cycle before any project draws a builder:

1. **Survival first.** Food and housing work (growth-loop steps
   1–2: food security, housing/beds) takes the builders it needs.
   A project NEVER starves the faction that builds it.
2. **Ordinary jobs keep their floor.** Staffed jobs and service
   desks keep a config minimum share of the workforce
   (`great-projects.workforce-job-floor-percent`, DESIGN DEFAULT
   60% of citizens remain on jobs/desks) — a project cannot idle
   the economy to raise itself.
3. **Projects take the remainder**, split across active projects
   in the leader-set priority order (surfaces, §30.13): the first
   project draws up to its stage's builder demand, then the next.
   (A hired general contractor's crew, §30.5, is additional —
   paid labor, outside this allocation.) Concurrent active
   projects per faction are capped BY FACTION TIER (Tyler's
   ruling R20, 2026-11-27; §16.3 tiers; DESIGN DEFAULTS:
   `great-projects.max-concurrent-hamlet: 1`,
   `great-projects.max-concurrent-town: 2`,
   `great-projects.max-concurrent-city: 3`) — a cap on SPRAWL,
   not on ambition: finished and paused projects don't count
   against it.

Site safety is a workforce fact, not an afterthought: a project
site outside a claim's guarded interior may be **garrisoned** —
faction Guards posted per §3, or a **§29 garrison contract**
(mercenary bands guarding the site for the project's duration is a
named §29.2 contract use; the band's ROE and command
responsibility follow §29 unchanged). Unguarded sites in wartime
are simply exposed (§30.9) — the spec does not protect them by
rule.

### 30.7 Stages on the daily cycle

Each stage has a size in **builder-days** (`ProjectMath.stageSize`
from footprint/length and the project type's stage table). At the
04:00 cycle, allocated builders × the rate law accrue progress
against the current stage; when a stage completes, BuildEngine
places that stage's blocks (the §19/TownPlanner construction
machinery — cited; projects add staging and scale, not a second
builder) and the next stage's draw is attempted (§30.5). Stage
completions are the visible rhythm of the system: the nave rises,
the wall run closes, the highway's lamps appear — one stage per
cycle at most per project (a stage is a day-scale unit by
construction; surplus builder-days do NOT bank into the next
stage — pacing is a design value here, and banking would let a
huge faction one-cycle a cathedral).

### 30.8 Abandonment & partial ruins

The leader (or the Director, within the mandate that approved the
project) may **abandon** at any stage boundary or mid-stage.
What stands, stands: completed stages remain in the world as a
**partial ruin** — a roofless nave, a wall run that stops
mid-border, a graded road to nowhere. Ruins are physical and
persistent; they do not decay on their own (they are stone, and
decay-as-pressure is a chores mechanic this chapter refuses).
A ruin holds its plot: nothing else builds on the footprint until
the ruin is dealt with. Two exits, both management acts:

- **Resume:** a new project of the same type on the same plot
  adopts the ruin — standing stages are credited, the bill and
  stage count resume from what exists (ProjectMath credit check:
  stage geometry must match the current template; a restyled
  government rebuilds the difference, it does not inherit a
  foreign nave for free).
- **Demolish:** haulers and builders clear the plot over days
  (workforce allocation like any project, lowest priority);
  salvage returns a config fraction
  (`great-projects.salvage-fraction`, DESIGN DEFAULT 0.5) of the
  standing stages' materials to the faction material chest.
  Demolition of a COMPLETED project works the same way — a faction
  may unbuild its own cathedral, and the Annals (§30.10) record
  that too.
- **Conquest (Tyler's ruling R23, 2026-11-27):** a ruin or
  in-progress project on land the faction LOSES passes to the
  conqueror as an adoptable ruin under the Resume rule above —
  WITH BUILDER CREDIT: the adoption record and the Annals name
  the ORIGINAL builder faction permanently; the stone changes
  hands, the credit does not. But the conqueror may choose
  otherwise — raze it (Demolish, salvage to the conqueror) or
  reset the plot — and that choice is likewise Annals-recorded.

### 30.9 War — damage, sabotage, repair

Projects are **war targets**, complete and in-progress alike,
through the systems that already own war (Factions wars, Crown
occupation — cited; this chapter adds project state to their
target set and redefines no war rule):

- **Damage:** a stage can be knocked back — besieging/occupying
  forces damage project structures as war actions under Factions
  war law; a fully damaged stage reverts the project to the
  previous stage (its blocks are rubble: salvage per §30.8 rates
  to whoever holds the claim when the war ends — no, simpler and
  final: rubble is cleared as demolition work by the OWNER's
  workforce; there is no loot-the-rubble economy). Walls are the
  sharp case: occupation across a walled edge requires the wall
  segment damaged down (§30.2 item 2), which is the wall's whole
  purpose.
- **Repair:** damage creates a **repair project** automatically —
  same machinery, same surfaces, bill = a fraction of the damaged
  stages' bills (`great-projects.repair-bill-fraction`, DESIGN
  DEFAULT 0.5), workforce per §30.6. Repair of a completed project
  restores it fully; a project damaged mid-build repairs back to
  its pre-damage stage and resumes.
- **Sabotage outside war** — an individual wrecking a project site
  in peacetime — is a property crime: evidence and cases run
  through ArgutusJustice's offense/court machinery (cited; the
  v1.1 crime basics of §28 are the intake), and a caught saboteur
  is Justice's problem, never a new mechanic here. Theft from a
  project site's staging follows §21's chest discipline: project
  materials live in the faction material chest, not in field
  chests, precisely so there is no soft target at the site.

### 30.10 Completion — Annals, legitimacy, the map

Completion is a faction milestone and lands in three places:

- **The Annals** (ArgutusCore's append-only chronicle — cited,
  §29 passim): an entry naming the project, the faction, the
  approving leader, start and completion dates, and the builder
  credit (the §28.10d plaque principle at faction scale: the
  entry and an in-world plaque at the site credit the faction and
  its citizens, never a plugin). Abandonments, demolitions of
  completed projects, and war destructions take Annals entries
  too — the chronicle is not a highlight reel. **Dedications
  (Tyler's ruling R25, 2026-11-27):** a project may be DEDICATED
  — named for a leader, a saint, a battle — the leader names it
  at approval, and the dedication rides the Annals entry and the
  plaque. Renaming is a REDEDICATION entry, never an edit: the
  Annals are append-only.
- **Crown legitimacy:** completion files a triumph-class event to
  Crown's legitimacy ledger (Crown SPEC §C4 — legitimacy is
  derived from the event ledger and triumphs are a named input;
  the delta is proposed as
  `great-projects.completion-legitimacy-delta`, DESIGN DEFAULT
  +4, consumed through Crown's ledger API — cited, never written
  to Crown's store from here). A cathedral additionally files
  through Faith's sanction inputs (Crown §C4's faith-sanction
  line) when the faction's state faith consecrates it — Faith
  marks it, Crown prices it, this chapter only builds it.
- **BlueMap:** a completed project earns a marker on the map in
  a **"Great Projects" marker set**, implemented on the Crown
  political layer's marker pattern (Crown SPEC §C5 map modes —
  cited; same serving path, its own set and icons per project
  type). COMPLETED projects only: in-progress sites are not
  shown, because a half-built wall on a public map is targeting
  data for the enemy (the fog discipline Crown's map already
  observes for exhaustion applies here by analogy).

Theater: completion posts through the faction-milestone bridge
path (the §10 theater rules and the founding-announcement
precedent), and the Gazette carries the full entry on demand.

### 30.11 Q13 — RESOLVED by this chapter

**Q13 asked:** should a small player speed effect on your own
faction's roads ever be turned on? **Answer, as designed here:
yes — as a Great Project benefit, and only there.** The §20
planner roads stay NPC-efficiency-only (§20.3 unchanged — town
streets are plumbing, not prizes). The benefit attaches to a
**completed INTER-CLAIM ROAD project** (§30.2 item 1): a member
of the road's faction, traveling on that faction's completed
project roads, gains a small speed effect
(`great-projects.road-player-speed-percent`, DESIGN DEFAULT +10%,
with the existing §20.3 gate `roads.player-speed-enabled`
becoming this benefit's master switch — default ON at the
project tier, and a server that wants the old world back sets
one config line). The effect covers the member's RIDDEN HORSE
as well as the member on foot (Tyler's ruling R26, 2026-11-27:
"just do whatever is fun" — Gord's fun ruling under
delegation, Tyler-confirmed 2026-11-27 20:53 EST: a highway
you cannot gallop is a path, not a highway).
Non-members gain nothing: the road is faction
infrastructure, and outsiders' passage is priced by §24.6 tolls,
not gifted as speed. The effect is a road-surface effect (on the
road's blocks/segments, member of the owning faction) — it does
not follow the player off the road, does not stack with the §20.3
NPC efficiency (different subjects entirely), and suspends on
segments damaged in war until repaired (§30.9) — a broken highway
is just dirt. This closes Q13; §13 carries the resolution pointer.

### 30.12 Config (`great-projects.*` — ALL DESIGN DEFAULTS, awaiting Tyler / balance audit)

- `great-projects.enabled: true` (per-server master; per-faction
  availability follows the §28.10a NPC toggle — NPCs off, no
  workforce, no projects)
- `great-projects.max-concurrent-hamlet: 1` /
  `great-projects.max-concurrent-town: 2` /
  `great-projects.max-concurrent-city: 3` (tier-scaled cap, R20)
- `great-projects.great-work.bill-multiplier: 10` (× the
  cathedral's staged bills, R7)
- `great-projects.workforce-job-floor-percent: 60`
- `great-projects.salvage-fraction: 0.5`
- `great-projects.repair-bill-fraction: 0.5`
- `great-projects.completion-legitimacy-delta: 4`
- `great-projects.hall-display-slots: 8`
- `great-projects.road-player-speed-percent: 10` (with
  `roads.player-speed-enabled` as its master gate, §30.11)
- Per-type stage tables and bills: data on the project types
  (stage count, builder-days per stage, materials per stage by
  government style), tuned in the build wave's config pass.

### 30.13 Surfaces (INTERFACE LAW)

- **GUI:** a **Projects page in the /f hub** (the ownership view:
  propose from the type list with bill preview, drafts awaiting
  approval, active projects with stage x/y and bill have/need,
  priority order controls, pause/resume/abandon/demolish with
  confirms, completed list with Annals links) AND a **Projects
  panel in the /npc hub** (the labor view: workforce allocation
  across projects and jobs, builder assignment, site status,
  stage-waiting reasons). Both hubs expose every project action
  their holder is entitled to — entitlement is by role (leader /
  officer / Director mandate), never by surface.
- **Text parity:** `/f project <list|propose|approve|plan|
  priority|pause|resume|abandon|demolish|status>` and
  `/npc project <list|status|allocate>` with full tab completion;
  every datum and action in either GUI exists in text and vice
  versa. Admin/RCON: `/f project status` is console-safe and is
  the RCON surface; project admin (force-pause, inspect) rides
  the existing admin command patterns of both hubs.
- **PARITY LINE:** /f Projects page ≡ /npc Projects panel ≡
  `/f project` + `/npc project` text — proposal, approval,
  allocation, priority, pause/resume, abandon, demolish, repair
  and status all reachable from GUI and text alike; no
  GUI-only or text-only project function exists.

### 30.14 Math-as-spec — `ProjectMath` (pure logic, tested with the implementing build)

Stage sizing from footprint/length and type tables; per-stage
bill computation with government-style material swaps; draw
order and shortfall detection against a chest snapshot (the
§21.1 have/need view is ProjectMath output); workforce
allocation under the §30.6 priority rule (survival → job floor →
priority-ordered projects, caps applied); stage credit checks
for ruin adoption; salvage and repair-bill fractions; road-speed
eligibility (member × completed segment × undamaged). No Bukkit
types; the BuildEngine/TownPlanner adapters consume it exactly
as RoadPlanner consumes its math today.

### 30.15 OPEN QUESTIONS — RULING PASS 1 (Tyler, 2026-11-27)

All seven questions were ruled in Ruling Pass 1 (2026-11-27
20:46 EST) and the chapter amended to match. Nothing here
remains open.

- **Q-GP1. RESOLVED (R20):** the concurrency cap SCALES BY
  FACTION TIER — Hamlet 1 / Town 2 / City 3 (DESIGN DEFAULTS;
  §30.6, §30.12 amended).
- **Q-GP2. RESOLVED (R21):** BOTH — companies may serve as
  supply contractors AND as general contractors whose own
  workforce builds the project (§30.5 amended).
- **Q-GP3. RESOLVED (R22):** ANY project type may be a joint
  project between factions — joint approval, bills split per
  the recorded agreement, completion credit shared (§30.4
  amended).
- **Q-GP4. RESOLVED (R23):** a ruin on lost land passes to the
  conqueror WITH BUILDER CREDIT to the original faction
  recorded permanently — but the conqueror may choose
  otherwise (raze/reset) (§30.8 amended).
- **Q-GP5. RESOLVED (R24):** CONFIRMED — the faction's Faith
  settlement must be resolved before a cathedral project can
  be approved (§30.2 amended; Argutus's settlement is still
  pending).
- **Q-GP6. RESOLVED (R25):** YES — dedications stand as
  drafted: named at approval, append-only, renaming is a
  rededication entry (§30.10 amended).
- **Q-GP7. RESOLVED (R26, Tyler-confirmed 2026-11-27
  20:53 EST):** +10% stands, and the benefit
  extends to the member's RIDDEN HORSE (Tyler: "just do
  whatever is fun" — Gord's fun ruling under delegation;
  §30.11 amended).

### 28.17 Phase 9 wave 2 — politics, suffrage, ideology, membership/graduation/regency (SHIPPED in v1.2.0 / 1.2.0-hybrid1, 2026-11-27)

Second Phase 9 wave, on the Wave-1 stores/APIs (§28.16). NOT deployed
by this wave — jars staged at staged-phase9/ (same names, overwriting
Wave-1) for the coordinator's central deploy. 289/289 tests per
variant (280 baseline + 9 new: PoliticsWave2Test 6, PoliticsStoreTest 3).

SHIPPED:
- Membership (§25.1–25.3, §25.6): NpcFactionStore.MemberEntry per
  player member (rank, joined day, source counters, insider Dread,
  expelled flag), synced daily from Factions' member map. Readable
  sources accrue for real: tenure (2/day from join day) and
  taxes/contributions (positive deltas of Factions
  MemberData.lifetimeContribution × 0.01). Promotions at the daily
  reset need points AND minimum tenure (config membership.*), are
  executed onto the Factions ladder via the extended FactionsHook
  (members/rank/joinedAt/lifetimeContribution/setMemberRank/
  removeMember/setGovernment/claimKeys/transferClaim/setRelation/
  relationBetween + MilitaryHook playerRank/playerArrears/
  activeSoldiers/espionageAccessLevel, all reflective) and are
  theater + gazette announced. Demotion ONLY on atrocity/outlaw or
  config inactivity. Officer powers: decide citizen/transit requests
  (deny refunds escrow; transit approve/deny moves the infRequest
  state), set build priority is the Director's proposed list via the
  existing plan surface, PROPOSE wars/alliances (proposal records
  feed the diplomacy pass; officers cannot declare — there is no
  declare path). Insider Dread accrues at the kill site for a member
  killing their own faction's citizens; at the config threshold the
  Director opens an EXPULSION ballot. Standing is fully public:
  /npc standing + the hub Politics page print every source, weight,
  and the next rank's points+tenure gate.
- Graduation (§25.4): reaching LEADER flips control to PLAYER_LEADER
  (store), the Director demotes to ADVISOR (mandate entry), the claim
  cap lifts at membership.graduation-claim-lift-per-day via
  FactionDirectorMath.liftedClaimFraction in dashboardFor, the NPC
  founder retires to a veteran RESIDENT citizen and a founder
  memorial record lands in the memorials + the faction entry; the
  graduated leader rules through the existing Director mandate/panel
  surfaces (the Director obeys the leader's mandate, not NPC
  auto-policy). REGENCY (§25.5): leader inactive >= membership.
  regency-days (14) -> REGENCY — dashboardFor freezes the claim cap
  at current claims and expansion is disabled in the Wave-1 loop,
  no wars (officer war proposals refused); leader return (login or
  online at the cycle) restores PLAYER_LEADER automatically; formal
  abdication (hub button + /npc politics abdicate) -> DIRECTOR, the
  ex-leader drops to OFFICER, existing land never stripped, NPC caps
  bind new claims only.
- Politics (§25.9), daily on politicsDaily() inside directorDaily:
  personas now FILL the store slot and STEER the Director every
  cycle (reserve ratio via personaEffects in dashboardFor, build/
  population cadence and state-company appetite gates in the growth
  loop, migration openness in pullScore). Leadership change per
  government: Republic 14d elections / Collective 14d assemblies /
  Junta 7d officer-council / Feudal lord moot at high Dread /
  Technocracy council review / Monarchy+Theocracy succession on
  leader death (Theocracy also on disgrace = Tyrant-line Dread) —
  voting governments run the succession as a real ELECTION ballot
  with player franchise and the winning option sets the persona;
  Fascist changes only via coup/death (purge path = coup machinery);
  Warband challenge after lost war/high Dread (combat-power roll,
  loser dies via dieNaturally or exiles via tryMigrate); Anarchist
  rotating spokesperson = scheduled persona rotation, flavor only.
  Coups: PoliticsMath.coupChance with leader Dread, strikes/unpaid,
  lost war (civil-war state), atrocity backlash (Dread threshold),
  MISER purse hoarding, composition cohesion, player "support
  opposition" funding (contract record + modifier + 25% attribution
  -> grievance), MilitaryHook arrears pressure, Crown legitimacy <
  35 and active pretenders (new reflective CrownHook:
  legitimacyOf/exhaustionOf/prestigeOf/activePretenderOf) as
  multipliers. Outcomes: SUCCESS (leader replaced, persona changes,
  government may shift Republic->Junta etc. via
  PoliticsMath.governmentAfterCoup), FAILED (plotters executed via
  the standard death pipeline or exiled, Dread +1), CIVIL_WAR.
  Civil wars: split meter (PoliticsMath.splitMeter from live race
  clusters, Feudal lord-crown Dread proxy, faith split) crossing
  politics.split-meter-threshold or a big failed coup -> SPLIT:
  PoliticsMath.splitShares citizens move to a NEW system faction via
  createSystemFaction (rebel form: movement ideology >= S2, Feudal
  -> Monarchy, Theocracy -> Theocracy, else Junta), edge claims
  transfer via the new claim seam, war set via Factions setRelation
  ENEMY best-effort + NPCs record; server cap full -> REBEL CAMP
  with a config countdown to independence-or-dissolve; recognition
  and mediation ballots open for members; peace by
  PoliticsMath.peaceChance over exhaustion (Crown exhaustion read
  where present) -> reunification / permanent split / collapse, with
  citizens migrating or dying by normal rules (no mass-delete).
  Alliances: PoliticsMath.diplomacyScore over caravan trade volume,
  officer proposals, government compatibility; the ethnostate
  KINSHIP LOCK is checked first and is absolute (unit-tested in
  Wave 1); standard bundle via Factions setRelation ALLY (transit/
  caravan priority ride the existing relation consumers), OFFENSIVE
  participation only under FULL PACT (fullPactEligible: score >=
  politics.full-pact-score-threshold + compatible governments);
  Republic/Collective ratify by ALLIANCE ballot; a new MISER leader
  may renounce (theater notice). Player actions: support opposition,
  recognize, mediate (hub + /npc politics).
- Suffrage (§25.10): PoliticsMath.franchiseFor (3-arg spec form +
  5-arg full form: Theocracy falls back to officer+ when Faith is
  absent; Junta gates on MilitaryHook rank Lieutenant+, §25.2 rank
  fallback) and PoliticsMath.tally — BOTH were missing and are now
  implemented + unit-tested (blocs first, player ballots added
  after, turnout split preserved, abstentions counted). Ballot
  lifecycle in NpcFactionStore.BallotEntry: window =
  politics.player-vote-window-hours (36) AND always spans a daily
  reset; one login notice per member per ballot (PlayerJoinEvent);
  one ballot per player, changeable until close; the expulsion
  subject cannot vote on their own case; results publish citizen
  share AND player split separately, and when the citizens outvote
  the players the line says so and the result stands — NO PLAYER
  PRIVILEGE, enforced structurally: playerBallots has exactly one
  writer (castBallot) and the Director never casts/alters/pre-fills,
  including under REGENCY (it only opens/counts/publishes). Ballot
  kinds: ELECTION, EXPULSION (real: membership + rank lost,
  contribution record kept, rejoin at Recruit), ALLIANCE,
  RECOGNITION, MEDIATION, REFERENDUM (ideology), DEMAND (movement
  petitions are logged; see remainders). Surfaces: hub Ballots page
  (one button per option) + /npc vote [cast], login notice.
- Ideology (§26): per-faction citizen sympathy distributions
  persisted on the faction entry (player factions use a shadow entry
  in the same store — citizens only, players never assigned
  sympathy). Daily drift in ideologyDaily via IdeologyPressure:
  passive border/route drift (source prosperity from treasury,
  susceptibility from live unpaid/hungry/Dread/war records), funded
  CAMPAIGNS (treasury/day charged to the source; cost =
  IdeologyPressure.campaignDailyCost over target population +
  home distance; REQUIRE a channel — channelBetween detects shared
  border (claim adjacency), caravan/trade link (caravan log),
  tunnel/subway routes (town routes, bandwidth 1.25/1.5), espionage
  network (espionageAccessLevel) — no channel, no campaign;
  Anarchist campaigns cannot be aimed), people vectors (migrant
  carry, trade pull doubled for Oligarchy, allied cultural
  exchange), all cut by the target's defenses
  (IdeologyPressure.defenseFactor: counter-propaganda spend charged
  daily, border controls, censorship). Stages S1-S4 with theater;
  S2 movements named (movementName) and file demands; S3 bends via
  referendum events in Republics + movement pressure logged;
  S4 flip for NPC factions only (vote/referendum result, or
  ideological civil war through the §25.9 machinery with rebels =
  the movement). HARD RULES unit-tested: flipEligible returns false
  for player factions at any share and effectiveStage caps them at
  PRESSURE — a player faction's government can NEVER be changed by
  pressure. Defenses: counter-propaganda, border controls (vectors
  cut, trade cost named), censorship toggle (Republic liberty cost =
  censorshipStrikeRisk, named in hub + command output), purges
  (Dread action: purgeDrop, Dread +1, theater). Visibility: /npc
  ideology + hub Ideology page — own citizens exact; foreign
  internals espionage-gated via espionageAccessLevel (until the
  espionage wave lands its own surfaces, foreign = S2+ public
  stages only); campaign existence secret unless exposed (the
  target's own book shows incoming campaigns to its officers).
- Config: membership.*, politics.*, ideology.* blocks added; all
  locked numbers are the defaults. Seasons untouched. Zero-build /
  no-maintenance hold: politics runs on the existing daily cycle,
  ballots are the only player act and abstention is free.
- PARITY LINE: Membership Standing (hub Politics page) ≡ /npc
  standing; Ballots page ≡ /npc vote; Politics page + its buttons ≡
  /npc politics (propose/decide/abdicate/support/recognize/mediate);
  Ideology page ≡ /npc ideology (view/campaign/stop/defense);
  /npc politics status is the console/RCON surface for all of it;
  admin record feed = /npc politics record (admin permission).

NAMED REMAINDERS (wave 2, honest — missing seams, never faked):
- Contribution sources contracts/materials/caravans/defense:
  Companies exposes no per-player contract-completion record,
  supplier-credit/plaque data lives in no readable store, caravan
  logs are faction-level, and MilitaryHook exposes no per-player
  muster-answer count. Those four counters exist on MemberEntry,
  are shown in the standing math as recorded values, and are fed
  ONLY by the admin record command (/npc politics record) until a
  sibling plugin exposes the records. Tenure + taxes accrue live.
- Theocracy player franchise: FaithHook exposes no per-PLAYER faith
  read (faithOfNpc is citizen-side), so a player member's
  state-faith status cannot be verified; with a state faith set,
  player ballots in Theocracies stay closed and the refusal message
  names this gap. The officer+ fallback applies when no state faith
  is set / Faith is absent.
- Technocracy council-score electorate: franchiseFor returns
  COUNCIL_SCORE and citizens resolve by score, but a player's real
  Skill totals have no readable Core hook in this tree (Factions'
  SkillsHook is internal to Factions), so player ballots in
  Technocracies count as single ballots like every other franchise
  — the score-weighting of PLAYER ballots is the remainder, named
  here rather than approximated.
- Factions constitutional-crisis state: FactionManager runs
  evaluateCrises() internally with no public read on the manager or
  MilitaryHook, so crisis pressure does NOT feed Collective demand
  assemblies or coup chance in this wave. Collective crisis-demand
  assemblies ride the scheduled assembly + the split/coup inputs
  that ARE readable. Seam needed: a crisis read on MilitaryHook.
- Civil-war war state: setRelation(ENEMY) is invoked best-effort;
  Factions' war bookkeeping (WarData creation) sits behind its
  declare-war command path, which has no programmatic system
  caller — if the relation write does not create a WarData, the war
  stands in NPCs' records + theater only. Splinter factions are
  founded without a set home (no location seam from the parent's
  entry alone); their Director expansion claims from held edge
  claims. Splinter citizens keep their beds/anchors at the parent
  capital until the growth loop re-homes them.
- The /f panel ballot door (§25.10 names it) is Factions' tree —
  the /npc hub Ballots page + /npc vote ship here; the /f door is a
  remainder for a Factions patch.
- S3 ideological strikes in player factions: stage is computed and
  reported, and ideological strike CAUSE tagging on the existing
  strike pipeline is not wired (citizen strikes remain wage/food
  driven) — the movement's S3 effects on player factions are
  reporting + migration pull only this wave.
- Officer building-queue priority: officers act on the Director's
  proposed list through the existing approved-plan surface (Wave 1);
  a dedicated drag-to-reorder queue UI is not in this wave.

### 28.18 Phase 9 wave 3 — espionage runtime (§25.11) (SHIPPED in v1.2.0 / 1.2.0-hybrid1, 2026-11-27)

Third Phase 9 wave: the espionage layer politics, ideology, faith and
Crown consume. NOT deployed by this wave — jars staged at
staged-phase9/ (same names, overwriting Wave-2) for the coordinator's
central deploy. 304/304 tests per variant (289 baseline + 15 new:
EspionageMathTest 12, EspionageStoreTest 3).

SHIPPED:
- Agents (§25.11): the CITIZEN agent network. A handler faction's
  citizen is PLANTED in a foreign faction — the record physically
  moves (migration machinery's re-home: owner becomes the target,
  anchor at the target home, bed cleared) and lives there as part of
  the target's population, with cover state on the citizen record
  itself (cover-handler / cover-target / cover-mission /
  cover-planted-day / cover-days / cover-turned in NpcRecord's
  map-based store, codec-tested incl. pre-wave saves loading clean).
  PLAYER agents are not duplicated: they ride Factions' infiltrator
  system; effective access everywhere in this plugin is the DEEPER of
  Factions' espionageAccessLevel and the citizen-agent access
  (manager.effectiveAccessLevel). Access levels align with Factions'
  EspionageAccess (NONE/RESIDENT/WORKER/OFFICER) and deepen with days
  planted (config espionage.worker-after-days 7 / officer-after-days
  21; OBSERVE deepens faster). Chosen model, honestly: planting moves
  a handler citizen INTO the target — there is no separate
  recruited-defector path this wave.
- Reports: filed on the daily cycle (one topic per agent per day,
  rotating through its access level's topics) and on demand
  (/npc spy report, config cooldown). Topics by access: RESIDENT
  public facts (exact), WORKER + treasury band + stockpile levels,
  OFFICER + garrison strength + ideology/faith state; STEAL_DOCUMENTS
  files war plans (live war relations) + open ballot questions.
  Facts above RESIDENT are BANDED, never exact (EspionageMath.band /
  bandWidth, unit-tested); stale reports DECAY — the displayed band
  widens with age and reports past report-stale-days are marked
  STALE; retention pruning bounds the store (new EspionageStore,
  espionage.yml). Reports are HANDLER-ONLY secrets: the only reader
  is reportsFor(handler) behind the leader/officer gate; the console
  status surface shows counts, never contents.
- Missions (per agent, resolved daily, all espionage.* config):
  OBSERVE (deepens cover, lowest risk), STEAL FUNDS (bounded percent
  of target treasury, hard cap — a ledgered TRANSFER target→handler
  through the Factions treasuries, never a faucet; attribution roll
  → grievance + theater), STEAL DOCUMENTS (above), SABOTAGE
  STOCKPILES (bounded percent of food+material stores, hard item
  cap, items destroyed in place; fire-risk roll burns a further
  capped share and posts theater), BOOST (the agent is the §26
  channel + amplifier: daily ideology drift into the target scaled
  by cover depth, funded campaigns from the handler are amplified by
  campaignBoostMult, and Faith proselytizing pressure — the agent's
  own faith takes root in a neighbor at config chance). NO
  assassination mission exists: the Mission enum is closed at five
  values and a test asserts no ASSASSIN/KILL entry can parse.
- Exposure & counter-intelligence: every mission resolution rolls
  exposure (per-mission base risk × target guard-staffing defense
  multiplier). SWEEPS: a faction funds treasury/day in the surfaces;
  the daily cycle charges it and rolls per foreign agent resident,
  catch chance scaled by guard + educated-investigator staffing,
  Technocracy surveillance multiplier (1.5) and Fascist National
  Unity citizen-loyalty bonus (+0.10), hard-capped (EspionageMath.
  sweepCatchChance, tested). A caught spy is TURNED at config chance
  (double agent: stays in place, files FALSE reports — falseBand
  excludes the true value; the false flag is internal-only and never
  shown to the handler) or EXPOSED: a Justice offense record via the
  new reflective JusticeHook (ArgutusJustice#recordOffense, the
  Justice 1.0.0 public API), a grievance, theater, and the agent is
  expelled home. Trial/exchange/execution remain Justice's machinery.
- Director NEVER (structural): EspionageMath.directorAllowed refuses
  every offensive mission (steal/sabotage/boost/documents) for a
  Director-controlled handler against a PLAYER faction — checked at
  assignment AND re-checked on the daily cycle (a control change
  cannot smuggle an offensive mission in); unit-tested for every
  mission × handler/target combination. Player-led factions (incl.
  graduated) run agents freely.
- Consumers wired: (a) Crown contract — public
  espionageFogWidth(UUID, UUID) on NpcManager, exactly the signature
  Crown 1.1.0 reads reflectively; width per effective access from
  espionage.fog-width-resident/worker/officer (25/15/7), negative
  when no access. (b) Ideology: channelBetween now detects the
  espionage channel from effective access (citizen agents included),
  BOOST agents amplify funded campaigns and push drift directly.
  (c) Foreign-internal visibility: ideologyLines' gate and the new
  public agentAccessLevel(UUID, UUID) read the deeper-of-two access,
  so citizen agents open foreign ideology/faith internals. (d) Coup
  seam: "support opposition" attribution chance is halved
  (config multiplier) when the funder holds a WORKER+ agent inside
  the target — agents launder the money trail.
- Surfaces (INTERFACE LAW parity): hub Espionage page (agents list +
  selection, target picker, plant selected citizen / recall / cycle
  mission / pull report / fund + stop sweeps, reports as page lines)
  AND /npc spy [plant|recall|mission|reports|report|sweep|status]
  with full tab completion; leader/officer-gated by Factions rank
  (graduated NPC-faction leaders count); /npc spy status is the
  console/RCON surface (counts only). Config: the whole espionage.*
  block; seasons untouched; version stays 1.2.0 / 1.2.0-hybrid1.
- PARITY LINE: Espionage page (hub) ≡ /npc spy — every panel datum
  and every leader/officer action (plant, recall, mission assignment,
  report pull, reports view, sweep funding) exists in both;
  /npc spy status is the RCON surface for the network.

NAMED REMAINDERS (wave 3, honest — missing seams, never faked):
- Justice has no "espionage" article: Justice 1.0.0's offense
  catalogue (LawMath.OFFENSES) and default law codes carry no
  espionage entry, so an exposure record lands ONLY where a target
  faction's code carries the configured article (espionage.
  justice-offense, default "espionage"); everywhere else Justice
  returns "" (no crime without a law) and the exposure line in-game
  says exactly that, with the record kept in NPCs' own ledger
  (grievance + theater + expulsion). Seam needed: an "espionage"
  entry in Justice's catalogue/default codes (a Justice-side patch).
  Bribe-attempt records ride the same hook the day a bribery surface
  exists in NPCs — none does yet, so no bribe records are written.
- Justice outcomes are not readable back: JusticeHook exposes only
  the write; there is no custody/outcome read for a specific NPC
  offender key, so an exposed agent is always expelled home after
  the record is written (trial/exchange/quiet execution proceed
  inside Justice on its own records, not on the agent's body).
- Investigator staffing for sweeps is proxied by educated adult
  citizens (education > 0) plus posted guards — no dedicated
  investigator role/posting exists in the NPC role set to read.
- Turned agents are known only to the turning faction's faction log
  (NPC factions) and the server log; a player faction that turns an
  agent gets no private notification surface yet (its officers learn
  from the catch itself — the agent simply stays in place).

### 28.19 Phase 9 wave 4 — the MERCENARY runtime (§29 + §29.10) (SHIPPED in v1.2.0 / 1.2.0-hybrid1, 2026-11-27)

Fourth and final Phase 9 wave on the NPCs side: the triangle goes
live — NPC bands exist, players join them, players found their own.
Built on the Wave-1–3 stores/hooks and Factions 1.5.0's military
surface. NOT deployed by this wave — jars staged at staged-phase9/
for the coordinator's central deploy. This record closes Phase 9's
NPCs side.

SHIPPED:
- `logic/MercenaryMath` (pure, 17 tests): effectiveStrength (rank
  weight 1.0 + 0.2/step on the shared RECRUIT..GENERAL ladder,
  battle seasoning, veteran premium, deserter discount), qualityOf
  (veteran share / seasoning / captain record − deserter share),
  sizeBand + rosterCapFor, capFor composed (hirer fraction /
  population fraction / server headroom, binding cap NAMED),
  warHostLegal (strict < 50%), quote (per-soldier base × rank ×
  quality × captain premium; signing = reputation-adjusted fraction
  of term wages; bodyguard bills only the capped detachment),
  payrollStep (ACTIVE → WARNING → VOID state machine, debt =
  missed days × daily wage), releaseFee, exhaustionWeight
  (citizen table SOLDIER 1.0 / CIVILIAN 1.5 / LEADER 3.0;
  MERCENARY classes at the config weight), reputationScore /
  epithetFor (the Unbroken / the Twice-Paid / the Proven /
  the Bloodied / the Twice-Stiffed, earned from the record),
  employerReputationStep + refusal floor, captainEvaluate (refusal
  reasons as data: ALREADY_CONTRACTED / EMPLOYER_DEFAULTS /
  ILLEGAL_WAR / SUICIDAL_POSTING — never a silent no),
  standingStep / dischargeDue / memberWageShare / startingStanding
  (a breach record PRICES the start, never bars), captainSuccessor
  (ONE list, player and citizen together), bandViability,
  charterActivates, depositionPasses (majority of ALL officers),
  travelDays, chronicleWorthy, bandNameFor.
- `store/MercenaryStore` (mercenaries.yml, map-based, 4 codec/file
  tests): BandRec (name, epithet, kind NPC|PLAYER_FOUNDED, captain
  key NPC:/PLAYER:, citizen roster + band-local rank/battle maps
  flagged as such — ladder MATH is read through the new
  `hook/MilitaryHook` whenever Factions is present, deserter list,
  muster point, purse, public reputation ledger counters, internal
  payroll misses, acting captain / captain-offer / deposition
  state, capped log), ContractRec (type, hirer kind/id, target,
  ROE, term, signing, daily wage, payroll state + missed days,
  ended-by/how, war-party state + travel days + location, AAR
  flag), MemberRec (standing, band rank, calls answered/missed,
  battles, contracts completed, outstanding call, BAND SERVICE
  contract flag, breach-record count, login-notice flag — plus
  band-less TOMBSTONE rows so a breach record outlives membership),
  EmployerRec (mechanical reputation, defaults, collectible ledger
  debts "bandId|amount|day|reason", log), OfferRec (pending
  signatures for player captains, captain-math stored as ADVICE),
  and the Crown casualty ledger list (see remainders).
- Owner rails extended: `OwnerType.BAND` — band citizens are full
  NpcRecords (CITIZEN/GUARD) whose employer of record is the band;
  ownerWithdraw/Deposit/Balance route to the band purse; the death
  waterfall's crew for a band soldier IS the band (§29.1), the
  captain's purse funds the funeral share when no kin exist; the
  main citizen daily loop skips BAND-owned records and the
  mercenary cycle runs their aging (incl. the old-age reaper
  through dieNaturally), food (camp chest via the town store's
  BAND key), wages and §4.5 strike/quit discipline.
- Bands (§29.1): seeding at enable + daily retry
  (`mercenaries.seed-band-count`, default 3) — generated veteran
  captains (CAPTAIN, level 6, battles 6–11) + 5–9 sword rosters,
  muster points searched at `muster-min-distance-blocks` (500)
  from capitals on unclaimed land (a place, never a claim). Growth
  between contracts recruits from the veteran/migrant pool; NEW
  bands form from QUIT-state guards rallying (the discharged
  veteran pool; a recruit who quit unpaid washes in flagged
  DESERTER — the record stays and prices into quality). Deaths
  reconcile daily into the band ledger at full weight; captain
  death runs captainSuccessor; dissolution via bandViability
  scatters citizens to the migrant pool, releases members clean,
  retires the name, Annals entry (MERC_DESTRUCTION). Epithets via
  epithetFor at contract completion; first epithet = Annals +
  gazette (MERC_EPITHET).
- Contracts (§29.2): GARRISON / FIELD_SERVICE / ESCORT /
  BODYGUARD at the posted quote — signing payment (default 0.25
  of term wages) moves hirer → band purse up front; daily payroll
  on the 04:00 cycle moves hirer → band purse (TRANSFER rails:
  faction treasury / company treasury / Vault — never a faucet)
  and the captain distributes as paymaster (citizen wages first,
  then member wage shares; a player captain draws only what the
  purse leaves). UNPAID = THEY LEAVE runs payrollStep exactly:
  WARNING (hirer leader messaged + employer log + band holds, no
  new orders) → VOID (band departs under safe conduct, owed wages
  become a collectible debt on the hirer's PUBLIC employer record,
  reputation −25, worse signing fractions to defaulters, refusal
  below `employer-reputation-floor`). CONTRACT-LOYAL: hiring a
  contracted band is refused by construction AND recorded —
  employer reputation step + JusticeHook.recordOffense under the
  current hirer's faction law with `mercenaries.bribe-offense`
  (default "bribery") — this WRITES the bribe hook the espionage
  wave (§28.18) left unwritten on purpose. Hirer ROE is set at
  signature (default SOLDIERS_ONLY) and rides the party record;
  command responsibility is stated on the party's arrival log and
  the AAR (band atrocities under orders ledger to the hirer — the
  atrocity ledger itself is killer-keyed in TownStore, so band
  conduct under orders is attributed in the party/AAR record, see
  remainders). Early release = releaseFee (fraction of remaining
  wages) with ended-by/how on the contract; renewal inside the
  window re-quotes at current size/reputation.
- Caps (§29.3): capFor enforced at signature AND re-checked at
  every signature against live contracted strength; war-host
  majority checked for field service; server contracted-strength
  cap + total band-population cap + caps.npcs-per-server bind
  recruiting, with the stopping cap NAMED on the surface.
  Reading (flagged): the hirer/population fractions are faction
  quantities — a COMPANY hirer (escorts) is bound by the server
  cap + treasury discipline instead; a personal bodyguard sits in
  its own cap outside war-host math, per spec. The three balance
  defaults (hirer fraction 0.5, signing 0.25, exhaustion 0.25)
  are marked DESIGN DEFAULT awaiting the balance audit in
  config.yml comments — not locked calls.
- The board (§29.4): `gui/MercenaryHub` (Board / Band detail /
  Membership / Captain / Found pages) reachable from /merc, the
  /npc hub (new Mercenary Board button), and Factions' /f
  mercenary door — ArgutusNpcs now exposes the exact reflective
  target Factions 1.5.0's NpcsHook probes:
  `public void openMercenaryBoard(Player)`. Band detail shows
  name+epithet, captain, size band + exact roster, quality,
  computed price per type, reputation summary, availability, the
  roster with desertion flags, and the VIEWER's own employer
  record (information flows both ways). NPC captains evaluate via
  captainEvaluate and refuse with the reason shown.
- Hiring symmetry (§29.5): NPC-faction Directors hire garrison
  contracts on the daily cycle inside budget + reserve discipline
  (FactionDirectorMath handicap reserve), ledgered in the faction
  log; the no-offensive-war-vs-player-factions handicap binds
  contracts exactly as declarations (hirerCanLegallyFight: field
  service requires a DECLARED war the hirer could legally fight).
  Player-faction Directors: ADVISOR adds a costed proposal to the
  briefing; STEWARD/VICEROY sign garrison contracts within the
  mandate action/daily caps, every signature in the Director
  activity log (MERC_HIRE); no Director hires into an undeclared
  war (structural — field service is never Director-signed).
  Companies sign ESCORT from the company treasury via
  CompaniesHook treasuries; players sign BODYGUARD from their
  personal purse.
- Player membership (§29.6): join via board GUI + /merc join with
  terms on the board first; the ONE hard bar is conflict of
  interest (employer's declared war / contract against the
  member's faction), checked at join AND re-checked at every
  signature — a mid-contract conflict releases the member WITHOUT
  breach, standing intact. One band at a time; faction membership
  untouched (no Factions membership write exists in the mercenary
  code); a breach record prices starting standing via
  startingStanding. Calls at signature (GUI + login notice +
  immediate message, muster-alert pattern with type/employer/
  ROE/term); answering raises the BAND SERVICE flag
  (bandServiceActive) — kills/captures under it ledger to the
  band/employer by the flag's data. Skips resolve on the
  contract's first full day: standing −cost, pattern = discharge
  (record kept). INVARIANT, structural: no mercenary code path
  teleports, locks or session-binds a player — calls move
  standing numbers only. Desertion (mid-contract, no captain
  release) writes the Justice record (`mercenaries.
  desertion-offense`, default "desertion"), zeroes band standing,
  forfeits wages, and leaves a tombstone breach record. Captaincy
  vacancy offers the sword by captainSuccessor — player or
  citizen, one list; a player captain signs PERSONALLY (offers
  arrive as OfferRecs with captain-math as advice; /merc offers,
  accept, decline + Captain GUI page), sets roster/officers/ROE
  defaults, and manages the purse under the same payroll law —
  internal payroll misses warn, then release player members
  WITHOUT breach and run §4.5 on citizens (the band leaves HIM).
  Player-captain inactivity runs the regency mirror: senior
  veteran as acting captain after `captain-absence-days`.
- Player-founded bands (§29.10): /merc found <name> + the board's
  FOUND A BAND page (name is given by text — the one GUI step
  that names its text twin on the page itself). Founder = first
  captain; founding fee (config, burned) + min-founding-roster
  (default 2) fresh citizen recruits at the §4.1 hire fee;
  charterActivates gates activation. Registered ONLY in
  MercenaryStore — founding/joining/captaining writes NO
  Companies membership (asserted in code review: MercenaryManager
  and MercCommand contain no Companies membership call; the only
  Companies surface used is treasury withdraw/deposit + CEO reads
  for escort hirers). Treasury = band purse on the house rails;
  contract income lands there; internal payroll binds the founder
  exactly as an NPC captain. DEPOSITION: officers (rank ≥
  `officer-rank`, default CAPTAIN — citizens + players) vote,
  successor named from the officers by the successor list,
  majority of ALL officers deposes the captain to ordinary member
  (not kicked), config cooldown; citizen officers vote
  arithmetically against a captain who starves payroll or
  vanishes. Recruiting citizens: §4.1 fee from the band treasury,
  full records, bed at the muster camp, food from the camp chest,
  §4 lifecycle with owner = band; veterans incl. discharged NPC
  captains recruitable through the pool paths. FLAGGED
  DIVERGENCE implemented as specced: caps.citizens-per-company
  does NOT bind bands — per-band size-band roster caps +
  server band-population cap + caps.npcs-per-server bind, and
  recruit refusals name the cap. Leaving-to-found: founder takes
  NO roster; a desertion record shows on the new band's board log
  (founding does not launder it). Disband: wages first, shortfall
  = founder's employer-record ledger debt + reputation step,
  citizens scatter, members released clean, remainder to founder,
  name retires, Annals entry.
- War parties (§29.2 machinery): field-service contracts create
  the party record on the contract (state TRAVELING → DEPLOYED →
  RETURNING, location + travel days by route distance on the
  transport abstraction — never entity teleportation); arrival
  counts the battle into roster/member records under the hirer's
  ROE with command responsibility stated; contract end files the
  AAR — against a matching Factions war-party record via
  MilitaryHook.fileAfterActionReport when one exists (same
  hirer + target), always into the band ledger + a gazette line
  that says which. Garrison postings publish through
  `ArgutusNpcs#citizenDefendersAt(UUID, String)` +
  `citizenPopulationOf(UUID)` — the exact shapes Factions'
  MilitaryRuntime citizen stubs (citizenPopulation /
  expectedDefenders citizen argument) consume; MercenaryManager
  also composes expectedDefendersAt = Factions player postings +
  NPCs citizen postings. Casualties in war service are real
  citizen deaths feeding the band ledger, the Annals, and the
  Crown ledger (below).
- Config: full `mercenaries.*` block (§29.9 + §29.10 extensions)
  in config.yml; seasons untouched; no-maintenance (payroll,
  calls, succession, Director hiring all resolve on the daily
  cycle); version stays 1.2.0 / 1.2.0-hybrid1; trees differ only
  in plugin.yml version.
- PARITY LINE (mercenaries): Board page (both doors + /f
  mercenary) ≡ /merc board; band detail hire buttons (garrison /
  escort / bodyguard at the standard 7-day term, claim stood in)
  ≡ /merc hire (any term/target/ROE — field service names its
  enemy by text in both, the GUI button routes to the text form
  and says so); Membership page ≡ /merc standing|calls|answer|
  leave|accept-captain; Captain page (roster, officer raise,
  recruit, offer signing, two-click disband) ≡ /merc band
  [recruit|officer|release|depose|vote|disband] + /merc
  offers|accept|decline; Found page (full terms + costed charter)
  ≡ /merc found <name> (the name itself is text in both — the
  page states this); /merc status + /npc merc status are the
  admin/RCON surface. No silent exceptions.

NAMED REMAINDERS (wave 4, honest — missing seams, never faked):
- CROWN EXHAUSTION INGESTION: Crown 1.1.0 exposes reads only
  (ArgutusCrown#exhaustionOf / legitimacyOf / prestigeOf and
  CrownManager#recordPrestige for prestige) — there is NO public
  exhaustion/casualty ingestion API. So §29.7 ships as: the
  weight computed by MercenaryMath.exhaustionWeight (the one
  function, ready for Crown to cite) and every mercenary casualty
  under a faction contract APPENDED to the shipped casualty
  ledger in mercenaries.yml (crown-ledger: "factionId|amount|
  day|note", readable via MercenaryStore.crownOwed). Exact seam
  needed on the Crown side: a public
  `addExhaustion(UUID factionId, double amount, String why)` on
  ArgutusCrown/CrownManager — one call per ledger line drains it.
- FACTIONS expected-defenders WIRING: the counts are published
  (citizenDefendersAt above), but Factions 1.5.0's
  MilitaryRuntime still hardcodes its citizen arguments to 0
  (citizenPopulation(f) and expectedDefenders(f, claim) pass 0).
  Consuming the published API reflectively is a Factions-side
  one-method patch; from this tree the remainder is closed on the
  publishing side only, exactly as the seam allows.
- COMPANIES ESCORT DOOR: contracts are fully signable from the
  NPCs side (company treasury via CompaniesHook — /merc hire
  escort resolves the signer's company), and the contract API
  (MercenaryManager.hireBand with a COMPANY Hirer) is exposed
  for it; the `/company escort ...` command + Companies-hub
  button themselves live in the Companies tree and were not
  built here.
- COMMAND RESPONSIBILITY LEDGER KEY: band conduct under a
  hirer's orders is attributed in the war-party record, the
  arrival log line and the AAR (hirer named as commander); the
  TownStore atrocity ledger itself is keyed by the individual
  killer, so a band citizen's atrocity cannot be re-keyed to the
  hirer inside that store without a schema change there. The
  seam: an atrocity-record "commander" field (TownStore) or a
  Factions-side commander charge at AAR filing.
- BAND SERVICE COMBAT CREDIT: the flag is data (answered call +
  live contract) and surfaces read it; per-kill/capture credit
  for player members mid-operation awaits a combat-event seam —
  battles present are credited at party arrival + contract
  completion, not per PvP kill.
- JUSTICE ARTICLES: as with espionage (§28.18), "bribery" and
  "desertion" land only where a faction's law code carries the
  article (config: mercenaries.bribe-offense / desertion-offense);
  everywhere else the record lives in the employer/band ledgers
  and the surface says so. A Justice-side catalogue entry closes
  it fleet-wide.

**DEPLOY FIX (2026-11-27, coordinator, same 1.2.0 release):** first
hybrid deploy seeded only 1 of 2 NPC factions and 0 of 3 mercenary
bands — placement searches called `World.getHighestBlockYAt` on
UNLOADED wilderness candidates, which throws on the hybrid (Youer)
`CraftRegionAccessor` (Paper loads the chunk instead). The faction
search caught per-attempt (13 logged errors, one success); the band
seed pass died on its first candidate. Fix: placement candidates in
`NpcManager.findCapitalLocation` and `MercenaryManager` (seed +
pool-formation muster points) now skip unloaded chunks and guard
the Y lookup per candidate. Rebuilt both variants (325/325 tests
green), re-staged, re-pushed, redeployed.
Second deploy pass (same night): the guard alone left band seeding
at zero on hybrid — every legal muster ring around spawn was in
unloaded chunks. `MercenaryManager.seedBandsIfNeeded` now chains
candidates through `getChunkAtAsync` (no generation): loaded chunks
evaluate immediately, unloaded ones resolve in the chunk callback,
and the main thread never waits on a region load. NPC-faction
capital search keeps the loaded-chunk guard (it lands
opportunistically and retries on the daily cycle, as designed).

### 28.20 Phase 10 — Great Projects §30 + fleet service §29.11 + the wave's seam exposures (SHIPPED in v1.3.0 / 1.3.0-hybrid1, 2026-11-27)

Built on the live 1.2.0 base; NOT deployed by this pass — jars staged
at staged-phase10/ for the coordinator's deploy train. 355/355 tests
per variant (325 baseline + 30 new: ProjectMathTest 11, FleetMathTest
8, ProjectStoreTest 2, SeamSurfaceTest 9).

SHIPPED:
- Great Projects (§30): `logic/ProjectMath` (pure) + `store/ProjectStore`
  (projects.yml) + the NpcManager project runtime. All seven types incl.
  THE GREAT WORK (bill = cathedral x `great-projects.great-work.
  bill-multiplier`, default 10, R7); tier-scaled concurrency R20
  (Hamlet 1 / Town 2 / City 3 via PopulationTiers); staged draws at
  stage start only from the faction material chest, shortfall PAUSES
  with the have/need reason (§30.5); workforce per the §30.6 priority
  rule (survival -> 60% job floor -> priority-ordered projects), one
  stage per cycle, surplus never banks (§30.7); companies as BOTH
  suppliers and general contractors (R21 — contractor crew is paid
  labor additional to the allocation); ANY type joint (R22 — every
  partner leader's approval recorded before activation, bills split
  per agreement via ProjectMath.splitBill); conquest pass (R23 — a
  project on lost land becomes the conqueror's adoptable RUIN with
  the ORIGINAL builder faction's credit permanent in the record and
  the Annals; raze = demolish); cathedral approval gate (R24 — the
  faction's Faith settlement must be resolved, read from Faith's own
  settlement record, state-faith fallback); dedications (R25 —
  named at approval, rededication appends, never edits); abandon ->
  ruin, demolish with Annals entries (§30.8/§30.10); completion files
  the Annals entry + theater and attempts Crown's triumph through
  Crown's own append surface when one exists — Crown 1.1 exposes no
  legitimacy append, so until the Crown pass ships it the triumph is
  LEDGERED in the project Annals (TRIUMPH-LEDGERED), never written
  into Crown's store from here. Great Work completion calls
  Artifacts' published hook reflectively (`hook/ArtifactsHook` ->
  ArgutusArtifacts#mintGreatWorkArtifact(String x6) -> artifact id);
  when Artifacts is absent/refuses, the mint intent is LEDGERED in
  projects.yml (mint-ledger) and the record's mintResult reads
  LEDGERED — a mint is never faked. Road speed (§30.11/R26):
  `roads.player-speed-enabled` is now the master gate (default ON at
  the project tier per the ruling); ProjectMath.roadSpeedApplies
  (member x completed x undamaged x on-surface) + NpcManager.
  projectRoadSpeedFor cover the ridden-horse case by surface rule —
  NAMED REMAINDER: the per-tick potion-effect application to rider
  and mount is not wired this pass (no movement listener exists in
  the tree); the eligibility surface is public and tested.
  Anarchists propose no Cathedral/Palace (§30.2); Warband walls swap
  timber-heavy (ProjectMath).
- Fleet service (§29.11): BandRec gains seaServiceDays / hasLandRecord
  / hulls (codec-tested, old saves load clean); ContractRec gains
  group (LAND|FLEET) + hullWage. `logic/FleetMath` (pure): capability
  EARNED at `mercenaries.fleet.sea-service-days` (default 10) —
  NAVAL, or DUAL-SERVICE with a land record; one contract binds the
  whole roster; BLOCKADE legality = declared war the hirer could
  lawfully fight (hirerCanLegallyFight); war-host majority read on
  water; quote split crew + hull on the record. MercenaryManager.
  hireFleet signs on the §29.2 rails (mapped base types), so unpaid
  runs the shipped payrollStep WARNING -> VOID ladder — at sea that
  IS "they sail home", with the same public employer-record debt.
  Live FLEET contracts accrue sea-service days on the daily cycle;
  seeded bands start NAVAL at `mercenaries.fleet.naval-seed-share`
  (DESIGN DEFAULT 0.25) with an earned-record log line. Board shows
  capability + sea record + hulls (MercenaryHub). PORT GUARD AFLOAT
  posts as a garrison-type contract at the named port (its strength
  enters the port's posted-defenders through the existing garrison
  publication, citizenDefendersAt).
- Faith pilgrimage REQUEST KIND (§F13.11): citizenRequests entries
  now carry kind=PILGRIMAGE (filePilgrimageRequest + daily generation
  at `pilgrimage.citizen-request-chance-per-day`); the Requests panel
  renders them distinctly; officerDecideRequest GRANT executes
  Faith 1.2.0's real grant act reflectively (FaithManager#
  sendCitizenPilgrimage with the destination resolved from Faith's
  own temple registry) — when Faith cannot send, the grant is
  recorded GRANTED-LEDGERED on the request with Faith's reply kept,
  never faked. Faith's named exception is closed: the request kind
  is native to /npc requests now.
- Schemes seam exposures (exact probe shapes, contract-tested in
  SeamSurfaceTest against Schemes 1.0.0's EspionageHook/NpcsHook):
  `public boolean agentTurned(UUID,UUID)` (a turned cover agent of
  the schemer inside the target), `public double
  counterIntelligence(UUID)` (0..1 posture from funded sweeps x
  guard/investigator staffing through EspionageMath), `public
  double sweepFunding(UUID)` (funded amount/day), `public boolean
  killCitizen(UUID)` + `killCitizen(String)` (full death pipeline:
  waterfall + memorial), `public Map<String,Object>
  politicsCast(UUID)` + `(String)` (§25.9 cast: kin/ambassador/
  hostage/heir/spouse/faith/ideology flags snapshot).
- Tournaments seam exposures: `public boolean
  depositCitizenPurse(UUID,double)` + `(String,double)` and
  `public double citizenPurse(UUID)` (R29 champion personal shares
  can now be DEPOSITED, not only ledgered); ARENA registration per
  §28.10d: `public boolean registerBuildingType(String,String)`,
  `isBuildingTypeRegistered(String)`, `registeredBuildingTypes()`
  (persisted in projects.yml) + `/npc building register <TYPE>`
  (admin).
- Tradition deed-progress producers: `hook/TraditionHook` calls
  Factions 1.6.0's published ArgutusFactions#recordTraditionProgress
  (UUID,String,double,boolean) tolerantly; traditionProducersDaily
  feeds the three NPCs-owned ledgers — ports (commissioned ship on
  a SHIP route -> "port_days"), caravans (ROAD-mode caravan log
  journeys -> "road_journeys"), schools (completed SCHOOL + a
  TEACHER citizen -> "school_days") — NPC factions at the R41 pace
  flag. Each (faction, deed) feeds once per enable (the underlying
  ledgers are cumulative logs; the daily delta discipline is the
  named remainder if Factions wants finer grain).
- Config: great-projects.* block (§30.12 defaults), pilgrimage.*,
  mercenaries.fleet.*; versions 1.3.0 / 1.3.0-hybrid1 (trees differ
  only in plugin.yml version + pom version, as before).
- PARITY LINE: Great Projects panel (hub, slot 42) ≡ /npc project
  <list|propose|approve|pause|resume|abandon|demolish|rededicate|
  supplier|contractor|allocate|status> with full tab completion —
  proposal, approval, allocation view, priority (list order),
  pause/resume, abandon, demolish, rededication and company
  assignment reachable from GUI and text alike; /npc project status
  is the console/RCON surface. The §30.13 /f-hub Projects page lives
  in the Factions tree (not built here — the /npc surfaces carry
  every action meanwhile; named cross-tree remainder, same class as
  the /f ballot door). Fleet: board capability lines + band detail
  ≡ /merc fleet <band> <blockade|convoy|portguard> <days> [enemy]
  with tab completion; hiring flow is the §29.4 flow with the group
  read in, per §29.11's "no new grammar" rule. Pilgrimage requests
  ride the EXISTING Requests panel ≡ /npc requests pilgrimage
  <citizen> [site] + officer decide (§25.3 surface). Building
  registration is an admin/RCON surface in addition (/npc building
  register), per the seam's sibling-plugin nature.

## 31. Citizen investors — the NPCs side of Companies §19.15 (Tyler, 2026-11-27: "npcs can be investors")

Citizens hold shares in ArgutusCompanies' registry under a CITIZEN
holder key. This plugin owns the citizen and the money; Companies
owns the registry and the trade. The full design lives in the
Companies SPEC §19.15; the NPCs-side record:

- **The purse is the only citizen money store.** Companies reaches
  it through this manager's purse seam family (`citizenPurse`,
  `depositCitizenPurse`, and — added by this pass —
  `withdrawCitizenPurse`, `citizenReceivable`, `citizenName`),
  the same family Tournaments' champion shares use. No shadow
  balance exists anywhere.
- **The investing pass** (`CitizenInvestor`, called from runDaily
  after wages/spending/tax settle the purses): an adult citizen in
  good standing (not a child, not band-owned, state ACTIVE) whose
  purse exceeds `citizen-investing.min-purse` may spend
  `citizen-investing.invest-fraction-of-excess` of the EXCESS —
  never the threshold itself — on shares at the published close
  price, one purchase per day, into the listing they hold least
  of (`CitizenInvestMath`, unit-tested). Buy-and-hold: no citizen
  selling in v1; dividends land in the purse at the Companies
  close. Config under `citizen-investing:` — all DESIGN DEFAULTS.
- **Named remainder:** a citizen's shares persist under their
  registry key after death or departure; estate/exit handling for
  shareholdings (the purse waterfall covers cash) is future work
  on this side, flagged in the forks-pass report.

## 32. Director auto-plot + auto-plan — implementation record (NPCs 1.4.0 / 1.4.0-hybrid1, 2026-11-28, STAGED not deployed)

Implements the §25.7 amendment (Tyler ruling 2026-11-28 13:05 EST).
- **Pure logic:** `AutoPlotMath` — candidate rejection (outside owned
  claims / player blocks or structure / overlap / terrain delta over
  `building.max-terrain-delta-blocks` / cut depth over
  `building.max-cut-depth-blocks`), nearest-valid-to-HQ selection
  with deterministic tie-break, and `nextStockTemplate` (TownPlanner
  queue consumed in order as a multiset against completed counts,
  skipping active templates). Gates live in `FactionDirectorMath`:
  `autoPlotAllowed` / `autoPlanAllowed` = VICEROY ∧ opt-in ∧ budget
  (`withinBudget`, per-action + daily caps). New `Action.AUTO_PLOT` /
  `Action.AUTO_PLAN` entries; the NEVER list is unchanged.
- **Store:** `DirectorEntry.autoPlot` / `autoPlan` (persisted
  `auto-plot` / `auto-plan`, default OFF).
- **Runtime:** `NpcManager.ensureDirectorPlot` surveys an 11-block
  grid outward from HQ (`director.autoplot-search-radius-blocks`,
  default 66) over ALREADY-OWNED claims only, applying the checks
  above (occupancy = the build engine's conservative worked-block
  rule, §19.4 gap), stores the winner as the faction plot, and logs
  `AUTO_PLOT` with the previous designation as undo ref
  (`undoDirectorAction` kind `PLOT` restores it). `directorInstitutions`
  runs the approved-plan path first; with no approved plan and
  auto-plan allowed, it starts the next stock template at the plot
  and logs `AUTO_PLAN` (undo kind `PROJECT`). Custom Core blueprints
  are never auto-approved.
- **Surfaces:** `/npc director autoplot on|off`, `/npc director
  autoplan on|off` (leader-only, tab-completed, in the usage/help
  strings), hub Director panel toggle buttons (slots 51/52) + a
  status line in `directorPanelLines`.
- **Tests:** 388/388 per variant (was 377): `AutoPlotMathTest` (10)
  covers every rejection reason, nearest-valid selection, tie-break,
  empty selection, queue order against the real TownPlanner, and
  active-template skipping; `FactionDirectorMathTest` gained the
  gate matrix (toggles off, below-Viceroy, budget caps, NEVER list).

## 33. Director auto-chest — implementation record (NPCs 1.4.1 / 1.4.1-hybrid1, 2026-11-28, STAGED not deployed)

Implements the §25.7 amendment extension (Tyler ruling 2026-11-28
15:13 EST, extending the 13:05 auto-plot/auto-plan ruling).
- **Pure logic:** `AutoChestMath` — candidate eligibility (not a
  chest / outside owned claims), nearest-eligible-to-HQ selection
  with deterministic tie-break, `missingSlots` (only undesignated
  slots are ever filled — an existing designation is never
  overridden), and `planFills` (one chest may fill BOTH slots, the
  NPC-faction seed precedent; no eligible chest = empty plan =
  no state change). Gate in `FactionDirectorMath`:
  `autoChestAllowed` = VICEROY ∧ opt-in ∧ budget, same shape as
  auto-plot/auto-plan. New `Action.AUTO_CHEST`; the NEVER list is
  unchanged.
- **Store:** `DirectorEntry.autoChest` (persisted `auto-chest`,
  default OFF).
- **Runtime:** `NpcManager.ensureDirectorChests`, invoked from
  `directorInstitutions` on the player-faction Director daily pass
  (the same place `ensureDirectorPlot` is invoked, before project
  work needs the stores). It surveys tile-entity chests in LOADED
  chunks within `director.autochest-search-radius-blocks`
  (default 66) of HQ, keeps only chests inside ALREADY-OWNED
  claims, designates the nearest for the missing slot(s), and logs
  `AUTO_CHEST` with both previous designations as the undo ref
  (`undoDirectorAction` kind `CHEST` restores them). It NEVER
  places a chest block and NEVER overrides a designation; with no
  eligible chest it logs a PAUSED note and changes nothing.
- **Surfaces:** `/npc director autochest on|off` (leader-only, tab-
  completed, in the usage/help strings), hub Director panel toggle
  button (slot 53), and an Auto-chest status entry in
  `directorPanelLines`.
- **Tests:** 397/397 per variant (was 388): `AutoChestMathTest` (8)
  covers every rejection reason, nearest-eligible selection
  skipping closer invalid candidates, tie-break determinism,
  missing-slot detection, one chest filling both slots,
  no-override of existing designations, and no-chest = no-op;
  `FactionDirectorMathTest` gained the auto-chest gate matrix
  (toggle off, below-Viceroy incl. the mandate matrix, budget
  caps, NEVER list).
- **Staging:** jars in `staged-autochest/` (ThinkPad server roots
  untouched). The Bukkit-side chest survey is new runtime code
  covered by the pure-logic tests; it has no live-server
  verification yet, by design of this stage-only task.

## 34. Hook retry driver — implementation record (NPCs 1.4.2 / 1.4.2-hybrid1, 2026-11-28, STAGED not deployed)

Implements Tyler's order 2026-11-28 16:15 EST ("Build the 1.4.2
retry driver").

- **Root cause (verified live, not re-litigated):** the 1.3.3 hook
  fix made `FactionsHook.resolve()` LAZY — a transient outcome
  (target loaded but not yet enabled) is never cached, so the next
  `available()` call retries. But nothing guaranteed a next call.
  On the 1.4.1 hybrid boot, ArgutusFactions finished enabling at
  20:33:03 UTC, TWO SECONDS after NPCs' enable-time attempt failed
  at 20:33:01 — and factionsHook then stayed false indefinitely:
  the +10s Phase 9 seed check short-circuits when
  `phase9.seeded` is already true, the Director pass runs only on
  the 04:00 daily cycle, and hub calls need a player. Vanilla
  connected in ~20s because Paper's faster enable let the seed
  check's call land the retry. Two consecutive hybrid boots
  (1.4.0, 1.4.1) shipped degraded NPCs (workers only; claims /
  treasury / town building / NPC companies off).
- **Audit finding (worse than lazy):** FactionsHook and
  CompaniesHook were the only hooks with uncached transients. The
  other seven — Faith, Artifacts, Crown, Justice, Military,
  Tradition, Market — set `resolved = true` BEFORE resolving, so
  they cached their first outcome permanently, including the
  not-yet-enabled race (Military and Market invoke a getter on the
  target plugin that returns null pre-enable: a permanently dead
  seam from one unlucky first call).
- **Unified hook semantics (all 9 hooks, both variants):** every
  hook now implements `RetryableHook` with one rule set — a
  TRANSIENT outcome (target plugin absent, or present but
  `!isEnabled()`, or a null manager/market seam from the race) is
  NEVER cached and logs once; a GENUINE failure (reflective
  signature problem against an ENABLED target, or an enabled
  target whose seam returns null) IS cached with its warning and
  is terminal; success is cached and terminal. FactionsHook /
  CompaniesHook resolve() logic is unchanged (they already had
  exactly these semantics); the other seven were restructured to
  match, including log-once guards against retry spam.
- **The driver:** `HookRetryDriver` (runtime) + `HookRetryMath`
  (pure logic, tested). Started from `NpcManager.enable()` with a
  ~5s initial delay, it attempts each PENDING hook every
  `hooks.retry-interval-ticks` (default 300 = ~15s) up to
  `hooks.retry-max-attempts` (default 40 = ~10 min). Per-hook
  terminal states: CONNECTED, FAILED (cached genuine failure —
  never retried, the driver cannot spin on it), EXHAUSTED (budget
  spent — target absent/never enabled, hook stays off). Hooks
  already settled at enable are pre-classified and never
  re-attempted. When every hook is terminal the task logs the
  settle map and cancels itself. A late CONNECTED transition logs
  the attempt count and elapsed seconds since enable.
  CitizenInvestor is now constructed eagerly in the NpcManager
  constructor so its MarketHook is driver-visible (it was lazy at
  the first daily pass).
- **Late-connect restoration, per subsystem:** the enable-line
  flags (`npcCompanies` / `townBuilding`) are a log line only —
  no field caches them. Director daily pass, BuildEngine,
  hub/GUI, mercenary seams, citizen investing, espionage /
  politics consumers: all read `available()` at call time, so a
  late connect restores them with no re-initialization — their
  next call simply succeeds. Faction tiers are likewise
  recomputed from live hook reads (daily pass + on-touch
  `recalcTier`), never cached at enable. The one enable-time
  action that WAS lost — the Phase 9 seed check deferred at
  +10s — is re-run by the driver's late-connect callback
  (`NpcManager.onHookLateConnected`, Factions hook only), which
  additionally performs the per-faction refresh a fresh citizen
  hire triggers (recalcTier + NPC-company founding check + town
  build auto-start for every faction), so town building and NPC
  companies activate immediately on late connect rather than at
  the next daily pass.
- **Tests:** 406/406 per variant (was 397): `HookRetryMathTest`
  (9) covers connected-wins, hard-failure stop with budget left,
  transient PENDING until the budget is spent, the
  budget-at-least-one floor, first-attempt-due-immediately,
  interval gating, terminal states never due, all-done
  aggregation, and the literal two-second-race scenario
  (attempt 1 transient, attempt 2 connects).
- **Staging:** jars in `staged-retrydriver/` (ThinkPad server
  roots untouched; stage-only per Tyler's order). The driver is
  new runtime scheduling code covered by the pure-logic tests;
  it has no live-server verification yet, by design of this
  stage-only task.

## 35. Director site prep (terraform) — implementation record (NPCs 1.4.3 / 1.4.3-hybrid1, 2026-11-28, STAGED not deployed)

Implements Tyler's order 2026-11-28 16:40 EST ("allow npcs to tear
down trees and flatten terrain SLIGHTLY but leave player builds
alone, maybe even checking the seed vs the current blocks placed").

- **What prep does:** when the BuildEngine starts a BUILDING
  project (`startProject`, any caller — planner queue, VICEROY
  plan, hub starts) or a ROAD project (`startRoad`), site prep
  (`build/SitePrep`) may (a) fell trees whose trunk base stands in
  the plot footprint / road corridor, and (b) level terrain toward
  the plot grade — the building origin column's natural ground
  top, resp. a clamped ±1-per-column grade walk for roads — capped
  at `director.terraform.max-height-delta` (default ±3) of cut or
  fill per column. A column needing more is left EXACTLY as it is;
  prep never forces terrain, and placement behaviour afterwards is
  unchanged (still only into air/vegetation). When prep runs for a
  building, the project origin is re-anchored to the natural grade
  (the passed origin's Y can be a tree-trunk heightmap). When prep
  is inactive, building and road starts behave byte-for-byte as
  before §35 — roads keep their exact original walk (including
  never emitting the destination column).
- **Scope:** earthworks only inside the building faction's OWN
  claims (per-chunk claim check through FactionsHook), only in the
  plot/corridor, only at project start. Fill is dirt/stone only
  (config, validated), placed from the ground up into air or
  vegetation — never floating, never replacing a solid block.
  Felled logs and cut earth route to the faction material chest
  when designated (tunnel-spoil precedent); log overflow drops at
  the stump, earth overflow vanishes, leaves vanish (config
  `clear-leaves`, default on = removed without drops). A per-prep
  safety bound (`max-blocks-per-prep`, default 2048) stops prep
  mid-plot rather than run away; road corridors survey at most
  `road-max-columns` (default 512) columns.
- **Player-build protection — three layers, ALL consulted, any
  doubt protects** (pure predicate in `logic/TerraformMath`,
  20 tests):
  (a) PLACED-BLOCK REGISTRY — new `hook/CoreHook` reads
      ArgutusCore's jobs anti-farm tracker reflectively
      (`ArgutusCore#modules()` → `JobsModule#tracker()` →
      `contains("world;x;y;z")`; verified against Core 1.7.x
      source). Core's per-server `placed-blocks.yml` is the
      fallback when the reflective route fails against an enabled
      Core, and a union top-up while connected (the file only ever
      ADDS protection). This closes the §19.4 named gap ("tracker
      exposes no public API") — the API existed; it is now hooked,
      with §34 RetryableHook semantics (transient never cached;
      the retry driver drives it like every other hook).
  (b) SEED-DIFF (Tyler's suggestion) — `build/SeedDiffOracle`
      implements `build/NaturalTerrainOracle` by REGENERATION: a
      private scratch world per source world (same seed,
      environment, world type, and generator when the live world
      has one), chunks generated once and snapshot-cached (LRU,
      `seed-cache-chunks` default 64), block TYPES compared
      position by position. DIFFERS → player-modified → protect.
      UNKNOWN → protect (never guess-clear). Failure mode is
      protect by construction: non-overworld worlds unsupported;
      scratch-world creation refused/throwing (the hybrid compat
      layer is the expected case) marks the world failed once and
      the seed layer simply goes inactive there; a chunk that
      fails to generate stays UNKNOWN; a world generated by an
      older version or a custom setup DIFFERS everywhere and prep
      no-ops. The scratch world never saves (autoSave off, chunks
      unloaded unsaved after snapshot).
  (c) TREE RULE — a tree is felled only when its trunk-base block
      passes (a)+(b) as natural AND stands on natural ground; one
      protected trunk block protects the whole tree (a
      player-planted tree is a build). The flood fill then checks
      EVERY log individually (a rejected log is neither removed
      nor traversed), so touching canopies don't leak into a
      protected neighbour.
  On top of the layers: only whitelisted NATURAL materials may be
  removed at all (`director.terraform.whitelist`, default in
  TerraformMath: earth/stone/sand family, terracotta variants,
  snow/ice, natural logs and leaves — stripped logs deliberately
  excluded, an axe made them). Containers and all block entities,
  crafted blocks (planks, bricks, glass…), ores, bedrock, water
  and lava are never touched regardless of config. A column whose
  ground block itself fails the natural test (crafted floor,
  player-placed dirt, seed-differing ground) is wholly hands-off:
  no cut, no fill, no felling from it. Liquid-topped columns are
  hands-off. A protected block mid-column stops that column's dig
  — prep never undermines.
- **Controls (GUI + text parity, mirroring §33 auto-chest):**
  per-faction Director switch `/npc director terraform on|off`
  plus a hub Director-panel button (slot 44, IRON_SHOVEL) and a
  Terraform line in the Director panel text. Leader-gated like
  the other Director switches. Default is ON — Tyler's ruling is
  "allow" (unlike the §32/§33 opt-ins, which default OFF). NPC
  factions have no Director entry and are ON. The switch is NOT
  mandate-gated: site prep executes an already-approved project,
  it is not a new Director action. Global config master switch +
  numbers under `director.terraform.*` (enabled, max-height-delta,
  registry-check, seed-check, seed-cache-chunks, clear-leaves,
  fill-material, max-blocks-per-prep, road-max-columns, whitelist).
  The seed check may be switched off for performance (the
  registry then carries protection alone); the registry check is
  mandatory-when-present in effect — if Core is absent the
  seed-diff carries protection alone; if BOTH layers are inactive
  (off or unavailable) prep disables itself and logs why.
  Protection is not optional.
- **Known conservative cases (fail-safe by design):** mangrove
  trees (trunk roots are not natural ground — never felled);
  trees on any crafted surface; plots in chunks the oracle cannot
  regenerate; terrain placed by an older world generation.
- **Tests:** 426/variant (406 baseline + 20 new TerraformMath
  tests: registry hit, seed differs, oracle unknown, layer
  abstention, whitelist/never-remove/block-entity/claims, tree
  rule incl. planted-trunk and build-floor cases, cut/fill spans,
  beyond-cap, protected-block stops the dig, liquid/foreign
  columns, road grade clamp, prep gate matrix). BUILD SUCCESS
  both variants; jars class-major 65 like 1.4.2.
- **Staging:** jars in `staged-terraform/` + ThinkPad server
  roots as `.new` files; stage-only, nothing deployed, no server
  restarted.

## 36. Multiple towns per faction — mayors by government, NPC towns, guarded exploration (NPCs 1.5.0 / 1.5.0-hybrid1, 2026-11-28, STAGED not deployed)

Implements Tyler's orders 2026-11-28 17:47–17:49 EST ("add multiple
towns per faction, for example multiple players might want to be
governor or mayor or whatever and be part of a different town with
elections based on gov style and appointment based on gov style" +
"the npcs can also participate in the multiple cities but need
guards to explore land").

### 36.1 Towns

- A faction has **1..N towns**. The pre-1.5.0 per-faction town
  state (tier, designated stores, build plot, the faction
  DirectorEntry) IS the **capital town** — migration on first load
  synthesises a capital `Town` record whose id IS the faction id
  (stable, so a blank `NpcRecord.town` reads as "capital"), reuses
  the existing faction store key (`FACTION:<id>`) and the existing
  faction DirectorEntry untouched. **Zero data loss; the capital
  cannot be dissolved.** Non-capital towns get their own store key
  (`FACTION:<id>@<townId>`), their own DirectorEntry (in the new
  `town-directors` book of npc-factions.yml), their own build plot
  and designated material/food chests.
- **Founding** (leader action; NPC-faction Directors for their own
  factions, §36.4): the founder stands on the intended town-center
  claim. Gates, all in pure logic (`TownMath.foundingBlock`), in
  order: `towns.enabled` master switch → center claim owned by the
  faction → per-faction town cap (by CAPITAL tier: HAMLET 1,
  TOWN 2, CITY 3+, config `towns.max-towns-*`; below HAMLET the
  capital is the only town) → minimum distance from every existing
  town center (default **100 blocks**, `towns.min-distance-blocks`)
  → charter cost from the faction treasury (default **500**,
  `towns.charter-cost`, withdrawn through FactionsHook; no treasury
  hook = no founding). Names are founder-chosen.
- **Each town has its own tier** from ITS OWN assigned citizens
  (same Hamlet 5 / Town 10 / City 20 thresholds, `population.*`),
  its own citizens, chests, plot and Director. Faction-level stays
  faction-level: treasury, wars, diplomacy, ideology, state faith,
  claim limits, the faction tier (which still uses the existing
  qualifying-citizen rule across ALL its towns).
- **Citizens belong to towns.** `NpcRecord.town` (blank = capital).
  Hire assigns the town whose center is nearest the hiring player
  (capital when ambiguous/no centers parse). Per-town citizen cap
  (default **20**, `towns.citizens-per-town`) ON TOP OF the
  existing faction and server caps. A mayor or the leader can
  reassign a citizen between towns of the faction; reassignment
  re-anchors the record to the destination center and the entity
  relocates on the next tick/cycle (existing anchor machinery —
  no walking simulation). Players hold a town assignment too
  (`MemberEntry.town`, default capital) via `/town join` — it
  decides their electorate and mayoral candidacy.
- **Dissolution** (leader only, non-capital only): citizens fall
  back to the capital, the mayor seat is cleared, in-flight parties
  to/from the town are cancelled (members stay home), the town's
  store/plot records are kept as history but inert.

### 36.2 Mayors — selection by government

Every non-capital town has a **Mayor**; the capital's mayor seat
IS the faction leader (no separate seat, surfaces say so). A mayor
is a **player** (faction member assigned to that town) or an **NPC
citizen** of that town. The selection mode is read from the
faction's government id — all eleven ArgutusFactions governments
are mapped (`TownMath.selectionModeFor`):

| Government | Mode | How the seat is filled |
|---|---|---|
| fascist | APPOINTMENT | Leader names/dismisses at will |
| monarchy | APPOINTMENT | Leader names/dismisses at will |
| junta | APPOINTMENT | Leader names/dismisses at will |
| feudal | APPOINTMENT | Leader names/dismisses at will |
| theocracy | APPOINTMENT | Leader appoints; an NPC candidate must be of the state faith when ArgutusFaith answers (player candidates and no-Faith installs degrade gracefully — the check is skipped, never faked) |
| warband | APPOINTMENT | Leader appoints. NO trial-by-combat machinery exists in this codebase for town seats, so v1 is plain appointment (noted per the ruling's fallback) |
| republic | ELECTION | Term cycle (default 7 days) |
| collective | ELECTION | Term cycle |
| oligarchy | ELECTION | Term cycle + wealth gate: a candidate needs purse ≥ `towns.oligarchy-candidacy-purse` (default 250) or ownership of a company |
| technocracy | SCOREBOARD | Ruled by the scoreboard: the seat auto-fills with the top of the merit table (level → age → tenure, `TownMath.pickSenior`) each cycle; no leader pick, no vote, no mid-term dismissal |
| anarchist | NONE | **The seat does not exist.** No rulers: the town runs Director-only and every surface says so |

An unmapped/unknown government id defaults to APPOINTMENT
(leader-run) until it is mapped — documented, never silent in the
code. A government switch re-reads the mode live; an elected mayor
of a faction that turns appointment-ist can be dismissed from the
switch on (the seat follows the CURRENT government's law).

**Elections** (pure logic in `ElectionMath`): when a term expires
(or the seat falls vacant in an election government), the daily
cycle opens an election for that town (window default 1 day,
`towns.election-window-days`). Candidates: town-assigned players
plus up to 3 senior NPC citizens of the town (seniority table).
Voters: the town's NPC citizens (1 vote each) and town-assigned
players (1 vote each, cast with `/town vote` or the Towns panel
during the window). Citizens vote by **simple scoring**: a
candidate's citizen score is the town satisfaction under the
incumbent (paid ratio from unpaid-days, housed ratio from bed
assignment, fed ratio from health — the satisfaction inputs that
already exist) for the incumbent, a flat challenger baseline
(0.5) for challengers, plus a small incumbency bonus (0.05); the
citizen bloc goes to the top scorer, split evenly (deterministic
remainder) when scores tie at the top. Player votes add 1 each.
**Tie-break, deterministic:** higher total → higher citizen score
→ incumbent → name A→Z → candidate id A→Z. Winner serves a full
term; **the leader cannot dismiss an elected mayor mid-term** —
only dissolution removes one. Appointment governments: dismissal
is instant; a vacant seat auto-fills with the town's senior
citizen after `towns.vacancy-fill-days` (default 1) if the leader
leaves it empty. Scoreboard towns re-run the merit table every
term cycle and whenever the seat is vacant.

**Mayor powers** (town scope only, gated in `TownMath` +
runtime): manage the town's chest designations and build plot,
run the town Director under a mayoral mandate — the mayor sets
the town Director's mandate up to a **cap set by the faction
leader** (default cap STEWARD, `towns.mayor-mandate-cap-default`;
the leader may raise/lower it per town), approve town projects
from the town plan (the town Director pass runs the existing
TownPlanner/BuildEngine machinery against the TOWN store: town
projects are stamped with the town store key and draw materials
from the TOWN material chest; the build tick steps them like any
project), assign/reassign the town's citizens, and dispatch
exploration parties (§36.3). Mayors **cannot**: exceed the town
budget cap (the town Director's own budget caps, clamped by the
mayor gate in `TownMath.mayorActionAllowed`), declare wars,
change faith/ideology/government, claim land, found or dissolve
towns, or touch another town (cross-town actions refuse). Every
mayor action still respects the Director NEVER list
(DECLARE_WAR / NATIONALIZE / CHANGE_GOVERNMENT / DISMISS_NPC).

### 36.3 Exploration — founding far land needs guards (Tyler's explicit rule)

Founding at a site **contiguous** with the faction's claimed
territory (another own claim within `towns.exploration.
contiguous-blocks`, default 32 blocks of the center, the center
claim itself excluded) is immediate: a settler party of citizens
from the origin town simply relocates at the daily cycle (or at
once when the founder is present). Founding anywhere farther
**requires an exploration party** dispatched from an existing
town:

- Composition: a party leader (the origin town's NPC mayor, else
  its senior citizen), up to `towns.exploration.settlers`
  (default 5) citizen settlers from the origin town, and a
  **REQUIRED escort of Guard-role NPCs** — minimum
  `towns.exploration.min-guards` (default **2**). The dispatch
  surface REFUSES when the origin town has fewer guards assigned:
  "an exploration party needs at least N guards" — no guards, no
  expedition, no exceptions for NPC factions either.
- The party eats: `towns.exploration.food-per-member` (default 3)
  food units per member, drawn from the origin town's food chest
  at dispatch; insufficient food refuses the dispatch.
- The charter is withdrawn at dispatch (expeditions are
  committed; a turned-back party does not refund it).
- Resolution is simulated at the daily cycle (caravan/transport
  precedent): travel time = distance / `towns.exploration.
  blocks-per-day` (default 100, min 1 day). On arrival a danger
  roll resolves (`ExplorationMath`): risk = base 0.10 + 0.05 per
  1000 blocks − 0.03 per escort guard (clamped 0.02..0.60);
  roll < 40% of risk → **TURNED BACK** (half the non-guard party
  lost, survivors return home, no town); roll < risk →
  **BLOODIED** (a third of the non-guard party lost, founding
  proceeds); otherwise **INTACT**. On founding, party members
  become the new town's first citizens and the guards stay as its
  garrison. Every dispatch, arrival and outcome is written to the
  Director log, the town log lines and the Annals/gazette event
  feed (`TOWN_*` events).

### 36.4 NPC participation

- NPC citizens live in towns fully: work, food, wages, strikes
  and beds all follow the record's town assignment (their stores
  resolve through their town's chests where the existing code is
  owner-scoped — v1 note: wage/food rails remain faction rails;
  town assignment governs tier, planner scope, elections and
  migration). **Migration scores towns:** a migrating citizen
  joins the destination faction's town with space and the best
  gravity score (`TownMath.pickMigrationTown`: prefer the fuller
  town that still has room; capital wins ties) — inter-faction
  and intra-faction moves both land in a town, never in limbo.
- **NPC factions found towns themselves:** in the daily town
  pass, an NPC faction whose capital is CITY tier with a citizen
  surplus above `towns.npc-founding.surplus-citizens` (default 5
  over the City threshold) and a treasury that covers the charter
  plus a reserve (`towns.npc-founding.reserve-after-charter`,
  default 200) founds a town at the farthest valid own claim that
  satisfies the founding gates — through the SAME exploration
  rules: a settler party moves from the capital, and a
  non-contiguous site needs its guard escort or the founding
  waits. NPC-faction mayors are senior citizens (their
  governments' modes apply for seat-filling flavour; no player
  votes exist there — election governments in NPC factions seat
  their senior citizen and the log says the citizens acclaimed
  them, keeping one code path).

### 36.5 Surfaces

- **`/town`** command family (text parity for everything):
  `list`, `info <town>`, `found <name> [confirm]`, `dissolve
  <town> [confirm]`, `join <town>`, `assign <town> <citizen>`,
  `mayor <town>`, `appoint <town> <player|citizen>`, `dismiss
  <town>`, `candidates <town>`, `vote <town> <candidate>`,
  `mandate <town> <level>`, `mandatecap <town> <level>`,
  `dispatch <fromTown> <newName>` (site = where you stand),
  `help`. NPC-faction towns are listed read-only from `list`
  when naming their faction's towns in the detail view of the
  NPC-factions panel data (town counts ride the existing
  surfaces).
- **NPC-hub Towns panel** (`gui/TownHub`, title "Argutus
  Towns"): town list (name, capital star, tier, citizens, mayor,
  mode) → town detail (chests + plot designation by look-target,
  exactly the Stores pattern but writing the TOWN store; mayor
  management: appoint from eligible players/citizens, dismiss,
  election status + candidate vote buttons during a window;
  mandate stepping within the leader's cap; found-here and
  dispatch-here buttons with the charter/guard facts in the lore
  BEFORE the click commits — informed confirm by lore, the house
  pattern).
- The hub gains a **Towns** button (slot 43).

### 36.6 Config, migration, safety

- Master switch `towns.enabled` (default true). Off = the whole
  system idles: no founding, no elections, no parties; every
  faction behaves exactly as pre-1.5.0 (single capital town,
  records' town fields ignored). All numbers live under `towns.*`
  in config.yml.
- Migration is load-path only and additive: capital synthesis
  from existing faction keys (directors book, NPC-faction book,
  faction-owned records), blank citizen towns read as capital,
  MemberEntry gains `town` (absent = capital). A round-trip test
  pins the Town/TownStore/MemberEntry serialization, and a
  load-path test pins that a pre-1.5.0-shaped town.yml (no
  `towns` key) loads with zero towns and synthesises capitals
  without touching stores/projects/roads.
- Pure logic: `logic/TownMath` (selection mapping for all 11
  governments, founding gates, town caps, mayor gates, seniority,
  migration-town choice), `logic/ElectionMath` (candidacy gates,
  citizen scoring, tally + deterministic tie-break),
  `logic/ExplorationMath` (contiguity, guard gate, travel, risk,
  outcome bands, losses) — 30 new tests; the 426-test 1.4.3 suite
  stays green (456/variant total).
- **Staging:** jars in `staged-towns/` + ThinkPad server roots as
  `.new` files; stage-only, nothing deployed, no server
  restarted.

### 36.7 Spawn safety — the in-wall suffocation fix (NPCs 1.5.1 / 1.5.1-hybrid1, 2026-11-28, STAGED not deployed)

- **Incident (2026-11-28 18:33–18:34 EST, vanilla):** Tyler ran
  `/npc hire builder`; the NPC (Rowan, TREANT builder) spawned at
  exactly Tyler's position (-21, 75, -68) and suffocated in a
  wall 15 seconds later. Tyler's order: "fix the bug."
- **Root cause:** every NPC spawn path in the plugin funnels
  through `NpcManager.spawn()` — the sole `spawnEntity` call —
  which materialised the Villager at the record's raw anchor with
  no safety check. A fresh hire's anchor is the hiring player's
  exact location (`hire()` copies `player.getLocation()`), so a
  player standing against or inside a wall face handed the NPC a
  spawn cell inside solid blocks. The same raw-anchor exposure
  covered chunk-load respawns, migration and exploration-party
  arrivals, births, Phase 9 seeding spawns, Director faction
  hires, hub recall, war capture/release respawns, mercenary band
  musters, town relocations, and the tick loop's return-home
  teleports.
- **Fix shape, three layers:**
  1. **Safe-spawn resolver** — pure logic `logic/SpawnSafety`
     (survey abstraction, unit-tested without Bukkit) + thin
     adapter `build/SpawnLocator`. A cell is safe only with solid
     ground below, passable body and head cells, and no liquid in
     the body. Candidates are tried in a deterministic order:
     expanding horizontal rings (Chebyshev 0..`spawn.safety-radius`,
     default 5); within a ring, levels 0, +1, -1, +2, -2; within a
     ring+level, dx then dz ascending. First safe cell wins; if
     none is safe the fallback is the world surface at the target
     column — open sky, never a wall. `NpcManager.spawn()` resolves
     before materialising, which covers every spawn entry point at
     the single funnel; the tick loop's three return-home teleports
     (leash, night-bed, work-origin) resolve through the same path.
  2. **Post-spawn grace backstop** — terrain can shift after a
     clean resolve, so each spawn opens an in-memory grace window
     (`spawn.grace-seconds`, default 10; record id + spawn time,
     never persisted). The existing 1-second tick task sweeps the
     window (no new scheduler): an NPC whose body or head cell is
     inside solid blocks is teleported to the resolver's nearest
     safe cell.
  3. **Suffocation immunity during grace** — an `EntityDamageEvent`
     listener cancels SUFFOCATION-cause damage for managed NPCs
     inside their grace window, so even a missed nudge cannot
     reproduce Rowan's death.
- **Tests:** `SpawnSafetyTest`, 9 new (open ground returns the
  target; in-wall target returns the nearest open candidate;
  buried target pops up a level before searching sideways; liquid
  and groundless cells rejected; fully solid volume returns the
  null fallback signal; candidate order deterministic and pinned;
  grace-window boundaries; embedded = body or head in solid,
  liquid excluded). Suite: 456 → **465 per variant**, both green.
- **Staging:** jars in `staged-spawnsafety/` + ThinkPad server
  roots as `.new` files beside the staged 1.5.0 jars; stage-only,
  nothing deployed, no server restarted.

## 37. Self-running NPCs — simulated labor while no player is around (NPCs 1.5.2 / 1.5.2-hybrid1, 2026-11-28, STAGED not deployed)

Implements Tyler's order 2026-11-28 18:39 EST ("make him do it
even when i am away, self running"), given after hiring a farmer
and a builder on vanilla and finding both idle whenever he
stepped away.

### 37.1 The constraint, and why simulation is the honest implementation

Minecraft entities do not tick in unloaded chunks. An NPC nobody
is near cannot harvest, chop, or place blocks in real time — the
only way to fake that is force-loading chunks around every NPC,
a standing performance tax on the whole server that this design
refuses to sneak in. So away-work follows the pattern the
codebase already trusts for caravans and exploration parties:
**off-screen progress is simulated at the daily cycle** (04:00
America/Detroit, inside `runDaily`, after the wage pass and
after `towns.dailyTowns()`). Before §37 the asymmetry was stark:
wages are charged daily regardless, so an unwatched NPC was pure
cost. Now an unwatched NPC is a reduced-rate producer.

Live behaviour is unchanged: the tick still gates live work on a
player within 48 blocks (workers idle beyond it), and nothing in
this section force-loads a chunk for an entity.

### 37.2 The no-double-dipping rule

`NpcRecord.live-worked` (persisted) is set by the live work path:
`doWork` (any live work action) and the builder build step (a
block actually placed). The tick's project loop likewise records
live-stepped project ids (in-memory). The daily pass simulates
ONLY records whose flag is clear and projects that were never
live-stepped, then clears every flag. **Live work always wins;
simulation is the floor, never a second harvest.** A server
restart mid-day keeps the record half of the rule (persisted);
the project half resets, so a restarted day may grant one remote
pass to a project that also stepped live — accepted, bounded by
the daily budget.

### 37.3 Eligibility (pure logic: `logic/AwayWorkMath.exclusion`)

Checked in order: master switch on → the record kind's module on
→ the owning faction's Director away-work switch on (absent
Director book = ON, the §35 terraform precedent; a factionless
household has no Director to say no) → not DEAD/QUIT/DISABLED →
not PRISONER → not band-owned (mercenaries) → not in transit
(exploration-party members and guards, by party roster;
migration transit rides state DISABLED and is caught above) →
not a child → not a planted agent on cover (their production is
their cover story) → state is a will-work state (ACTIVE or
UNPAID_WARNING — strikers produce nothing, watched or not; the
wage pass runs first, so today's strikers are already marked) →
not live-worked → role is a production role or BUILDER.
Service/social roles (resident, banker, broker, shopkeeper,
healer, priest, teacher, ambassador) produce no simulated goods;
their stipend economy is untouched. Guards do no simulated
combat. Haulers move goods between chests that simulation never
fills differently, and are excluded in v1. (No thrall state
exists in this plugin — ArgutusRaces thralls hold no NPCs
records — so the thrall exclusion is structural, not a check.)

### 37.4 Production roles — simulated daily yield

Roles: FARMER, WOODCUTTER, FISHER, MINER, DIGGER. Each yields a
daily item table — the live drop tables distilled to one honest
day. Defaults (config `workers.away-work.yield-<role>`, format
`"ITEM:QTY,..."`; a blank or unparseable config value falls back
to the built-in table; malformed entries are skipped, never
fatal):

| Role | Base daily table |
|---|---|
| FARMER | WHEAT 8, CARROT 4, POTATO 4 |
| WOODCUTTER | OAK_LOG 10 |
| FISHER | COD 3, SALMON 2 |
| MINER | COBBLESTONE 12, COAL 3, RAW_IRON 1 |
| DIGGER | DIRT 12, GRAVEL 3, SAND 3 |

Each line scales as `round-half-up(base × efficiency × level
mult × trait rate mult)`: efficiency is config
`workers.away-work.efficiency` (default **0.5**, clamped [0,1]);
the level multiplier mirrors the live work path exactly
(+`workers.level-max-rate-bonus-percent`, default 25%, at the
`workers.level-perk-cap`, prestige adds nothing); the trait
multiplier is the trait's live rateMult — the one trait effect
the live path applies to work rate, applied here at no extra
cost. Rounding is pinned by tests (a base-1 line at 0.5
efficiency yields 1: the miner's daily iron is real).

Yield lands through the EXISTING output-chest routing
(personal chest → owner store material → owner store food) via
`simulateDeposit`, a deliberate mirror of `deposit()`: same
routing, same company-storage merge for company-owned workers,
same +1 XP per deposit (the sim path never calls `deposit()`,
so there is no double grant). Two honest differences: overflow
past a full chest is **lost** (a simulated NPC has no feet to
drop at — it may not even be spawned), and when **no chest
resolves the yield is lost** and the Director log says so
("LOST (no output chest)") — simulation never conjures a chest.

### 37.5 Builder remote build pass

For each ACTIVE project (any kind — buildings, roads, tunnels,
shipbuilds) whose faction has at least one eligible builder
(faction-owned, will-work state, not a child) and **all** of
that faction's builders were unattended (none live-worked, and
the project itself was never live-stepped today), the daily
pass runs `BuildEngine.remoteStepProject`: the SAME placement
core as the live step (`placeOne`, extracted unchanged) —
materials drawn from the project's own store (town material
chest for town projects, via `storeForProject`), stock-out
pauses exactly as live, obstructed entries skipped permanently,
NO conjuring beyond the already-ruled §35 terraform fill
exception, SitePrep untouched (prep runs at project start,
never per step). The only gates removed are presence and the
per-hour rate gate; in their place is a strict per-project
per-day block budget, config
`workers.away-work.builder-blocks-per-day` (default **200**),
scaled by the NPC-faction build cadence handicap (×0.7) for
NPC factions (`AwayWorkMath.builderBudget`). Player-owned
builders never build faction projects live (`stepBuildFor` is
faction-only) and do not remotely either — §37 simulates what
live work would have done, nothing more. If the project site
cannot be accessed (origin unparseable, world gone, any
exception), the pass skips it silently until the next cycle.
Player-faction Directors still control project STARTS through
the existing mandate machinery; §37 only advances projects
that are already ACTIVE.

### 37.6 Surfaces and switches

- Config master switch `workers.away-work.enabled` (default
  true) plus `workers.away-work.efficiency` and
  `workers.away-work.builder-blocks-per-day` and the five
  `yield-*` tables, all under `workers.away-work`.
- Per-faction Director switch `DirectorEntry.awayWork`
  (persisted as `away-work`, default ON like terraform):
  `/npc director awaywork on|off` (leader-gated, text parity),
  a Director-panel line next to Terraform, and a hub toggle
  button (slot 43, beside Terraform's 44).
- The daily Director log gains ONE line per (faction, town)
  that simulated anything, action `AWAY_WORK`, e.g.
  "Away-work: 3 simulated (farmer +6 WHEAT → food chest;
  builder placed 148/200 blocks on CITIZEN_HOUSE)". NPC
  factions get the same line in their faction log; factionless
  households log to the server log. Towns are §36 towns: a
  record's line files under its own town; household workers
  under their anchor claim's faction capital.

### 37.7 Tests

`AwayWorkMathTest`, 13 new: the eligibility matrix (eligible
baseline incl. UNPAID_WARNING; live-worked excluded for both
production and builder — the no-double-dipping rule; the three
switches gating in order; DEAD/QUIT/DISABLED; PRISONER,
MERCENARY, IN_TRANSIT, CHILD, AGENT; strikers and IDLE as
NOT_WORKING; every service/social role ROLE_EXCLUDED), role
classification, the level multiplier mirrored against the live
formula (level 1 = 1.025 at the defaults, cap = 1.25, prestige
flat), yield rounding pinned (half-up at .5, efficiency clamps,
zero/negative bases), the table parser's forgiveness, the
built-in tables, and the builder budget (full cap for player
factions, ×0.7 → 140 for NPC factions, never scales a positive
budget to zero, non-positive disables). Suite: 465 → **478 per
variant**, both green.

### 37.8 Staging

Jars in `staged-awaywork/` + ThinkPad server roots as `.new`
files beside the staged 1.5.1 jars; stage-only, nothing
deployed, no server restarted.

## 38. Release to the town — household workers become citizens (NPCs 1.5.3 / 1.5.3-hybrid1, 2026-11-28, STAGED not deployed)

Tyler's order (2026-11-28 18:55 EST): "yes, a release to the town" —
approving the conversion Gord proposed after Tyler found his three
personal workers (Aerie, Rowan, Onira) could never count toward
his city: hiring a WORKER assigns the player as owner (a personal
employee, population-invisible), hiring a CITIZEN assigns the
faction. Until §38 there was NO road between the two states.

### 38.1 The conversion

A player releases THEIR OWN household worker (kind WORKER,
ownerType PLAYER, owner id = their UUID) into THEIR OWN faction.
On release: ownerType PLAYER → FACTION, owner id → the faction
id, kind WORKER → CITIZEN, and the record KEEPS name, race,
subrace, trait, level, XP, purse, anchor, zone, personal chest,
bed and ROLE — the role becomes its town job. Town assignment
follows the §36 hire rule: the town nearest the NPC's anchor,
capital fallback (the capital reads as a blank town id, exactly
as a faction hire into the capital does). The citizen-hire
wake-up trio runs (tier recalc, NPC-company check, build
auto-start): a released citizen can tip a tier or complete an
industry the moment they land.

THE ONE-WAY RULE: v1 release is PERMANENT. There is no recall,
no buy-back, no road back to the household — both surfaces say
so in plain words before the confirming click (§38.4).

LEADERSHIP: none required. Any faction MEMBER may release their
own worker into their faction — it is a gift of population, and
the worker was theirs to give. Membership itself is enforced
through the FactionsHook; a factionless releaser is refused.

### 38.2 Gates (ReleaseMath, tested)

Refused with a clear message, in pinned precedence order:
citizens module disabled · not household staff (COMPANY, FACTION
or BAND owned — company staff, faction citizens and band
soldiers are not the releaser's to give) · not the releaser's
worker · not a worker (already a citizen) · gone (DEAD, QUIT,
DISABLED) · PRISONER · thrall (the warband prisoner-entry flag;
a thrall belongs to the warband until freed or escaped) · child
(generations age gate) · cover agent (recall them through the
espionage panel first) · releaser not in a faction · faction at
its citizen cap · destination town at its citizen cap (towns
on). Strikers and the unpaid MAY be released — they are still
household staff, and the town inherits their state (faction
wages may cure what the household could not pay).

THE CAPS COUNT AS HIRE COUNTS: faction citizens = ownerType
FACTION + faction id + kind CITIZEN over all records, no state
filter — the identical loop hire() runs, so a release is refused
at exactly the numbers a hire is refused at (count == cap
refuses; cap − 1 passes; both boundaries pinned by tests). No
new config keys: caps.citizens-per-faction,
towns.citizens-per-town, citizens.daily-wage and
modules.citizens.enabled are reused as-is.

### 38.3 Wage rails + the builder question (verified in code)

No parallel pay rule was written, because none is needed: the
daily pass derives the wage base (citizens.daily-wage), the food
draw and the citizen admin fee from KIND, and draws the money
through ownerWithdraw by OWNER — flipping kind + owner lands a
released record on the faction's rails indistinguishably from a
born citizen. The stored wage field is reset to
citizens.daily-wage on release so its remaining readers
(prisoner labour, mercenary retainers) stay truthful. The §37
away-work pass keys eligibility off state/role/owner — a
released production NPC simulates exactly like a born citizen,
and its output-chest routing follows the new owner key.

A RELEASED BUILDER BUILDS: the live build step
(NpcManager.stepBuildFor) and the §37 remote build pass both
key off ownerType FACTION + role BUILDER and never consult
kind — and in the tick loop the builder step runs BEFORE the
worker-kind check — so a released builder works faction projects
the moment the conversion lands, no bridge code required. (The
converse also holds, as before: a player-owned builder still
does no project work.) The Director's job-assignment pass only
re-roles RESIDENT citizens, so a released farmer/miner/builder
keeps the role they were released with — it IS their town job.

### 38.4 Surfaces (GUI + text parity, house rule)

Hub: the NPC detail panel carries a "Release to the town"
button (slot 20) ONLY on the owner's own household workers. The
button names the destination faction and states the terms —
counts toward its population, paid on the faction's rails,
keeps name/role/level/XP/purse, PERMANENT. Two-click confirm in
the execute-arm discipline: the first click runs the gates and
arms; the second converts. Command: /npc release <name> — the
TownCommand two-step shape (run, read the terms, run again to
confirm); the first run gate-checks before arming, the
conversion re-checks before it lands. Name resolution prefers
the releaser's own household; tab completion offers exactly
their releasable workers. Events: an NPC_EVENT line
(type=released) and a RELEASED entry in the receiving faction's
Director log ("<name> released to the town by <player> — now a
citizen of <town>"). Annals: skipped by design — the chronicle
hook would need new plumbing, and the event line + Director log
already carry the record.

### 38.5 Tests

ReleaseMathTest, 12 new: the eligible baseline (incl. strikers,
the unpaid and IDLE releasing cleanly), every gate tripping
individually, the cap boundaries counted the hire way (faction
and town, at-cap refuses / one-below passes, town cap inert
when towns are off), and the precedence order pinned (module →
household → gone → membership → caps). Suite: 478 → **490 per
variant**, both green.

### 38.6 Staging

Jars in `staged-release/` + ThinkPad server roots as `.new`
files beside the staged 1.5.2 jars; stage-only, nothing
deployed, no server restarted.

## 39. Audit fix sweep — hook sub-seams, Vault seam, daily stamp, atomic saves (NPCs 1.5.4 / 1.5.4-hybrid1, 2026-11-28, STAGED not deployed)

Tyler's full-codebase audit (2026-11-28) verified the 1.4.2
RetryableHook/HookRetryDriver base seams but found coverage gaps
in NPCs' sub-seams and one unconverted seam. 1.5.4 closes them;
no locked design number or mechanic changed.

- **MED-1 (MarketHook):** `resolve()` latched `resolved=true`
  before invoking `market()`; a null return (Companies enabled,
  market not yet built) became FAILED-terminal, contradicting the
  §34 header. A null `market()` is now TRANSIENT (never cached,
  logged once); only genuine signature failures hard-cache.
- **MED-2 (MilitaryHook):** same shape — a null `militaryHook()`
  return at first attempt was cached like a signature failure.
  Now transient and retried; only genuine post-enable signature
  failures hard-cache.
- **MED-3 (FactionsHook wave-2):** `wave2Resolved` latched before
  the probe and the retry driver only re-ran base `resolve()`, so
  a failed wave-2 pass (incl. a null military sub-hook) was
  permanent. Wave-2 now commits only on genuine success,
  hard-caches only genuine signature failures, resolves the
  military sub-hook as its own transient seam, and is driven by
  the new `FactionsSubSeams` retry-driver slot (also covers the
  tradition seam, MED-4).
- **MED-4 (FactionsHook tradition seam):** `traditionSeamResolved`
  latched before the null check; a first call with Factions
  unresolvable left `traditionIdsOf` returning `List.of()`
  forever, silently. Now transient (logged once) with driver +
  use-site retry; only genuine signature failures hard-cache.
- **MED-5 (Vault economy):** the last unconverted one-shot seam —
  `NpcManager.enable()` resolved `economy` exactly once and Vault
  was not in `retryableHooks()`. New `VaultEconomyHook`
  (RetryableHook): re-resolves on every use until a provider
  registers and is registered with the HookRetryDriver, so
  player-owner wage withdrawals, death bounties and
  MercenaryManager Vault paths recover mid-session.
- **MED-15 (CompaniesHook.npcCompleteDelivery):** the NPC
  settlement performed no state/acceptor check of its own and
  paid a caller-supplied reward. It now re-reads the LIVE
  contract record, requires state == ACCEPTED &&
  acceptorCompany == the settling company (`DeliveryGuard`,
  tested), pays the reward read from the live record, and refuses
  (no state change, no deposit) otherwise. Noted residual,
  deliberately unchanged: the NPC path still pays the live
  record's full reward without Companies' contract tax / Junta
  premium / discount-refund adjustments — Companies'
  `completeContract` is private and every public completion entry
  point requires a Player actor the NPC path does not have
  (§18 deviation), so routing through it is not cleanly possible
  via the existing reflective seam; amounts paid are unchanged.
- **MED-7 (daily stamp):** `minuteTick` stamped `lastDailyDate`
  BEFORE `runDaily` with no guard. The body is now wrapped: an
  exception is logged (SEVERE) and the day is NOT marked done, so
  the next minute tick re-runs the cycle (stamp-after-success).
- **MED-8 (atomic saves):** all 6 stores (Npc, Town, NpcFaction,
  Espionage, Mercenary, Project) save via the new
  `store/AtomicFiles` temp-file + atomic rename instead of
  writing directly onto the live file.
- **LOW-1 (CrownHook pretender sub-seam):** a null
  `manager()`/`data()` at resolve left the hook CONNECTED with
  `hasActivePretender()` false forever. Null manager/data is now
  transient; the sub-seam resolves when Crown's data is actually
  available and is driven by the new `CrownSubSeams` slot.
- **LOW-3 (faithSettlementResolved):** the permissive null
  fallback returned true ("settlement resolved") when Faith's
  plugin/manager was null mid-call, opening the cathedral Project
  gate. It now fails CLOSED (false) on unknown settlement state;
  the normal path (Faith present and answering, or no Faith layer
  at all) is unchanged.

Tests: 490 → **504 per variant** (+14: DeliveryGuardTest 7,
AtomicFilesTest 3, SubSeamStateTest 4), both variants green.
Staging: `staged-auditsweep/` + ThinkPad `.new` files beside the
staged 1.5.3 jars; stage-only, nothing deployed, no server
restarted.

## 40. The baker — conversion labor, self-sustaining towns (NPCs 1.5.5 / 1.5.5-hybrid1, 2026-11-28, STAGED not deployed)

Tyler's orders (2026-11-28 19:07-19:09 EST): "add a baker so a
town can be completely self sustaining — and faction" + "have him
have the option of finding the wheat automatically". Before §40
the food chain had a hole in the middle: the farmer harvests
WHEAT, but `foodUnitsOf` counts only EDIBLE items in the food
chest — raw wheat reads as zero food, and no NPC converted it.
A town could starve beside a full granary. The baker is the
conversion step that closes the loop.

### 40.1 The role

BAKER is a worker role (standard rails: `modules.workers` gate,
hire fee 100, wage 25/day before multipliers). It appears on
every worker surface: `/npc hire baker`, the hub hire menu
(BREAD icon), tab completion, help text, the citizen-request
WANTS map (a baker asks for WHEAT), and a bark line. Villager
profession: FARMER — no vanilla baker profession exists, and the
farmer villager is the honest read (straw hat; his own trades
already sell bread). His held tool is none (conversion is a
crafting-table act, not a tool act).

### 40.2 The honesty rule — conversion, never creation

The baker's only act: **3 WHEAT -> 1 BREAD**, the true vanilla
crafting ratio (`BakerMath.WHEAT_PER_BREAD`), drawn from real
chest stock and deposited as real bread. Bread out never exceeds
wheat in / 3, live or simulated (pinned by an exhaustive test
over wheat 0..99). No smelting/cooking in v1: smelted foods
would need a fuel rule, and this design conjures nothing.

### 40.3 Live work

One conversion per work action (`doWork` case BAKER), at the
standard worker cadence — the §37 live-worked flag is set by
`doWork` itself, so a baker watched baking is never also
simulated. The destination is the town **food chest**
specifically (the owner's food store, then his §36 town's): bread
in the material chest feeds nobody, since `drawFood` and
`foodUnitsOf` both read the food store. When no food chest
resolves, the standard `outputChest` routing is the fallback.
The destination is checked BEFORE any wheat moves: when it
cannot take a loaf, the baker holds off entirely — no wheat
withdrawn, no bread dropped at his feet. A full food chest is a
logistics problem, not litter. +1 XP per conversion, the
`deposit()` precedent.

### 40.4 Auto-find wheat (Tyler's option)

A per-baker toggle, persisted on the record (`baker-auto-find`;
absent key loads ON), default ON, settable in the baker's hub
detail panel (slot 24) and by `/npc baker <name> [on|off]`
(gated: his owner, or a member of his owning faction —
`bakerDirectCheck`). The search plan is `BakerMath.searchOrder`:

- ON: PERSONAL (his assigned chest) -> MATERIAL -> FOOD -> the
  §36 town's own MATERIAL -> the town's FOOD, skipping stores
  that don't resolve or duplicate an earlier one.
- OFF: PERSONAL only, with MATERIAL_FALLBACK — the material
  store is consulted only when no personal chest resolves (an
  unassigned baker still has a town bin).

Wheat is withdrawn strictly in plan order, in both the live and
simulated paths.

### 40.5 Away-work (§37 simulation)

The baker joins the simulated roster as SimKind.CONVERSION
(`AwayWorkMath.kindForRole`), judged by the SAME eligibility
matrix as the production roles (master/module/Director switches,
state, prisoner/band/transit/child/agent gates, the
no-double-dipping live-worked rule). His simulated day:
`bread = min(floor(wheatAvailable / 3), dailyCap, fittableBread)`
where wheatAvailable is counted across the §40.4 search (or the
restricted OFF source), `dailyCap = round(base x efficiency x
levelMult)` with base = `workers.away-work.baker-bread-per-day`
(default 16 loaves) and the §37 efficiency (default 0.5) and
live level multiplier (no trait term — the brief's formula).
Real wheat is withdrawn in plan order; bread lands in the food
chest; +1 XP per simulated bake (the `simulateDeposit`
precedent). No food chest -> NO conversion, and the away-work
Director log says so ("baker baked nothing — no food chest
designated"). A food chest too full for a loaf likewise bakes
nothing. An eligible baker who found < 3 wheat while his
faction's food stock is ZERO gets a `BAKER_IDLE` Director log
note naming his auto-find state — a starving town's idle baker
is never silent.

### 40.6 Industry wiring

`roleOfIndustry("bakery")` returns BAKER (pre-1.5.5 it fell
through to the FARMER default, so a bakery company or town
silently got a second farmer) and `industryOfRole(BAKER)` is
"bakery", so `industriesOfFaction` reports a bakery wherever a
baker works. `directorAssignJobs` gains one want under its
existing discipline (RESIDENT citizens re-roled, in want order):
when the faction HAS a farmer and NO baker, "bakery" is wanted —
a farm without a baker grows wheat nobody eats. The TownPlanner
already builds the BAKERY shop for the farmer industry
(`SHOP_FOR_INDUSTRY`); no planner change was needed.

### 40.7 The self-sustaining loop, verified end to end

farmer -> baker -> food chest -> citizens eat:
(1) the farmer deposits through personal -> material -> food
(`outputChest`), and every one of those stores is inside the
baker's auto-find search — wheat cannot strand anywhere the
baker cannot reach; (2) the baker deposits BREAD into the food
chest (§40.3); (3) `foodUnitsOf` counts edible items — BREAD is
edible, so baked stock reads as food the same day; (4) citizens
and workers draw from that same food store at the daily cycle
(`drawFood`). With a farmer and a baker staffed, a town (and,
identically, a faction) feeds itself with no player ever
standing at a crafting table.

### 40.8 Tests and staging

504 -> **512 per variant** (+8 `BakerMathTest`: the 3:1 floor +
the exhaustive no-conjuring sweep, conversions binding on wheat
/ cap / chest room, the daily-cap rounding pinned (16 x 0.5 x
1.0 = 8; level-1 mult 1.025 -> 8; 0.5 rounds half-up to 1), both
search plans, the CONVERSION kind + full eligibility matrix for
the role, and the record toggle's default-ON round-trip incl.
the pre-1.5.5 absent-key load). Both variants green (vanilla on
Temurin JDK 25, hybrid on JDK 21; class-major 65 in both jars).
Staging: `staged-baker/` + ThinkPad `.new` files beside the
staged 1.5.4 jars; stage-only, nothing deployed, no server
restarted.

## 41. Donor recognition — the honour layer on release (NPCs 1.5.6 / 1.5.6-hybrid1, 2026-11-28, STAGED not deployed)

Tyler's orders (2026-11-28 19:12-19:14 EST): "give recognition
to people who donate their personal staff to the town" + "add
it" + "push it when ready". §38 made the gift possible; §41
makes it REMEMBERED — in four pieces, all reading from one
source of truth (`DonorMath`, pure logic, tested).

### 41.1 The donor ledger

A persistent per-faction, per-player count of citizens gifted
via §38 release. It lives in the receiving faction's Director
book (`NpcFactionStore.DirectorEntry.donors`, in
npc-factions.yml): donor player UUID -> {name, count, first} —
the name borne at the latest gift, the lifetime gift count IN
THIS FACTION, and the first-gift sequence (order of first
appearance in this ledger). It persists through the house
atomic save (temp file + rename, the §39 MED-8 discipline)
inside `NpcManager.save()`, which the release path already
calls. The increment hooks the §38 conversion's SUCCESS path
and nowhere else: attempts, arm-clicks and refusals never
count — `releaseCheck` has already returned before the ledger
moves. PER-FACTION by construction (one ledger per faction's
book): gifts to Argutus title nobody anywhere else. NO
BACKFILL: §38 shipped minutes before this layer and no release
had ever completed, so every ledger starts clean at zero;
pre-1.5.6 Director books load with an absent key = an empty
ledger, never an error.

### 41.2 The Roll of Honour

The faction's benefactors, formatted by `DonorMath` as
"<Title> <name> — <n> gifted", ordered by gift count
descending with ties broken by first-gift seniority (the
earlier first gift stands higher). Rendered wherever the town
state is presented, from the one formatting source
(`NpcManager.donorRollLines`): the Director briefing gains a
"Benefactors: …" line at the daily cycle (top five, "+n more"
beyond); the TownHub town detail carries a "Roll of Honour:"
lore block (top five); `/town info` prints the roll as text
(top ten). Text + GUI parity, house rule.

### 41.3 The title ladder

Lifetime gifts in a faction earn a standing title, shown
beside the player's name on the Roll of Honour: **1 Benefactor
· 3 Patron · 5 Pillar · 10 Founder**. Below one gift there is
no title. Titles are per-faction — the ladder is climbed in
the faction you gave to, and held there.

### 41.4 Citizen provenance

The gift is attributed on the citizen FOREVER: the §38
conversion stamps the record with the releaser's UUID and the
name they bore at gift time (`gifted-by` / `gifted-by-name`
on NpcRecord). Shown on the NPC's info surfaces — the hub
detail ("Gifted to the town by <player>") and the `/npc list`
line ("· gifted by <player>") — only where provenance exists:
born citizens show nothing. Pre-1.5.6 records load with the
keys absent = never gifted, never an error.

### 41.5 Annals — verdict: CHEAP, done

§38 skipped the chronicle because it "would need new
plumbing". Re-checked in 1.5.6: the plumbing was one set entry
and one seam away. The Annals filing half of `postEvent` is
extracted as `fileAnnals(type, detail)`; "RELEASED" joins
`ANNALS_TYPES`; the release path — which emits its own
structured NPC_EVENT via `NpcEvents.released` with the real
npc/actor fields — calls `fileAnnals` directly, so a gift of
population enters Core's append-only chronicle WITHOUT a
duplicate gazette line. (The NPC_EVENT + Director log still
carry the event exactly as §38 left them.)

### 41.6 Tests and staging

512 -> **524 per variant** (+12 `DonorMathTest`: the title
ladder with every boundary pinned (0/negative, 1, 2, 3, 4, 5,
9, 10, above), ledger increment/count semantics (first gift at
sequence 0, repeat gifts keep the sequence and refresh the
name, input ledger never mutated, absent/null reads), the
roll's ordering (count desc, first-gift tiebreak) and line
format, per-faction isolation between two books, the
provenance codec round-trip incl. the pre-1.5.6 absent-key
load, and the ledger's round-trip through the Director book
incl. the pre-1.5.6 absent-key load). Both variants green
(vanilla on Temurin JDK 25, hybrid on JDK 21; class-major 65
in both jars). Staging: `staged-donor/` + ThinkPad `.new`
files beside the staged 1.5.5 jars; stage-only, nothing
deployed, no server restarted.

## 42. Easier NPC-faction formation — the site survey, and the end of distance law (NPCs 1.5.7 / 1.5.7-hybrid1, 2026-11-28, STAGED not deployed)

Tyler's orders (2026-11-28 19:15 EST): "make it easier for npc
factions to form too, start generating chunks to explore for
them" — and, mid-build (20:32 EST): "Allow cities to be whatever
distance apart." Diagnosis on record: the Phase 9 seeding ran on
vanilla on 2026-11-28 and failed with "no suitable unclaimed
capital land found" — the formation gates were ready; the site
survey was the bottleneck.

### 42.1 The old survey (audit record, from the code as found)

`NpcManager.findCapitalLocation()` was the entire survey:

- CENTER: world spawn. SAMPLING: RANDOM — 40 tries
  (`npc-faction.capital-search-tries`), uniform angle, distance
  uniform in [750, 1500] (`capital-min-distance-blocks` = 750).
- LOADED CHUNKS ONLY: a candidate whose chunk was not already
  loaded was SKIPPED (`world.isChunkLoaded` continue) — the code
  never loaded or generated a chunk to look at it. At daily-cycle
  time on a quiet server, almost no chunk 750+ blocks from spawn
  is loaded, so the 40 rolls routinely all skipped. This is the
  proximate cause of the 2026-11-28 failure.
- PREDICATES: `claimOwnerAt(center) == null`; ≥750 blocks from
  every faction home and every already-seeded NPC capital. NO
  TERRAIN JUDGEMENT AT ALL — no water check, no slope check, no
  surface check; a mid-ocean candidate would have been accepted
  had its chunk been loaded.
- Non-deterministic and non-resumable: every pass re-rolled from
  scratch; nothing persisted between cycles.

The §36 NPC town-founding site pick (`TownManager.npcFoundingPass`)
was the same shape: the farthest own claim passing `foundingError`,
its heightmap read raw (unguarded — on hybrid an unloaded region
accessor can throw), no terrain judgement.

### 42.2 The survey (one implementation, two callers)

New code: `logic/SiteSurveyMath` (pure) + `build/SiteSurvey`
(Bukkit runtime). Callers: `findCapitalLocation` (Phase 9
seeding) and `TownManager.npcFoundingPass` (§36 NPC founding,
via `SiteSurvey.judgeSite`) — one search implementation; the
logic is not forked. Player-picked founding sites are untouched
(`foundingError` only loses its distance gate, §42.5).

- ENUMERATION: candidates are plot centers on a deterministic
  square spiral around the search center (world spawn for
  capitals), step `director.seeding.site-search-step-blocks`
  (48), out to `director.seeding.site-search-max-radius` (2000 →
  6,889 candidates). `SiteSurveyMath.spiralOffset` enumerates
  every cell of the square exactly once (test-pinned).
- CURSOR: the walk is resumable across daily cycles through
  `NpcFactionStore.seedSurveyCursor` (persisted as
  `seed-survey-cursor` in npc-factions.yml; absent pre-1.5.7 =
  0). Each cycle evaluates at most
  `director.seeding.candidates-per-cycle` (120) candidates; on
  success the cursor lands past the found site; a budget-starved
  (deferred) candidate holds the cursor at its own index so the
  ground is revisited with a fresh budget; exhausting the radius
  wraps the cursor to 0 for the next cycle (the world may have
  changed). The fruitless-pass branch of
  `seedNpcFactionsIfNeeded` now saves, so the cursor survives a
  pass that lands nothing.
- SAMPLING: each candidate's plot (17×17, 5×5 columns at step 4)
  is scanned with SitePrep's (§35) ground discipline — down
  through air, logs, leaves and vegetation — so a forest reads
  as its ground, not its canopy.

### 42.3 Relaxed suitability (SiteSurveyMath.judge)

A founding party can terraform (§35: fell trees, level
±`director.terraform.max-height-delta` per column), so the
predicate asks only what terraform cannot fix:

- ACCEPT: forest, and any slope inside the levelling envelope.
  The envelope is PROVED from the samples, not guessed: a plot
  is levelable iff maxY − minY ≤ 2 × cap (a grade at the
  midpoint is within cap of every column — exactly what
  SitePrep can execute). The cap is read from the real §35
  config, never a private copy.
- HARD REJECTS (unchanged in kind): water at the plot (terraform
  can never remove liquids — §35 NEVER_REMOVE), lava at the
  plot, another faction's claim under any sampled column
  (ownership is title), world spawn protection, and slopes
  beyond the envelope.
- DROPPED from the old predicate: bare-grass / pre-flat /
  treeless requirements never existed as code but the loaded-
  chunk rule made them moot; the annulus's implicit "far from
  everything" is gone with the distance law (§42.5).

### 42.4 Chunk exploration budget (the "generating chunks" order)

- The survey may GENERATE ungenerated chunks to evaluate a
  candidate — candidate plots only (the ≤4 chunks under a 17×17
  plot), never a blanket area fill.
- Hard cap per daily cycle: `director.seeding.chunk-generation-
  budget` (25). Accounting is `SiteSurveyMath.Budget.trySpend`:
  ATOMIC — a candidate whose missing chunks exceed the remaining
  budget is deferred whole, nothing spent. Within a cycle's
  window, already-generated candidates are judged FIRST
  (`evaluationOrder`), so generation is spent only when the free
  candidates run out.
- ONE budget per day, shared by both callers
  (`NpcManager.surveyBudget()`, keyed to the town day index —
  the enable-time seeding call and the same day's daily pass
  share it). The survey runs ONLY from daily-cycle entry points
  (seeding retry, NPC founding pass) — never from the tick loop.
- PER-CYCLE LOG (seeding): candidates evaluated, deferred,
  chunks generated this cycle, budget spent/cap, cursor position
  and approximate radius, and the outcome (site found /
  exhausted-wrap / resumes next cycle). Town-founding deferrals
  log to the faction's Director book with judged/unsuitable
  counts.

PERF REASONING: worst case per day is bounded three ways —
120 candidates × 25 heightmap columns of sampling, ≤25 chunk
generations, all on the daily cycle. Chunk generation is the
only expensive operation and it is the capped one; a default
cycle that finds its site among generated chunks generates
nothing at all.

### 42.5 The distance-law removal (Tyler ruling 2026-11-28 20:32 EST)

"Allow cities to be whatever distance apart" — every
minimum-separation / buffer rule on the founding surface was
searched and dispositioned, rule by rule:

REMOVED:
1. Capital claim BUFFER — `director.seeding.claim-buffer-blocks`
   (default 48, drafted for this build and never shipped): the
   survey's too-close-to-a-foreign-claim reject. A capital may
   now be founded immediately beside another faction's claims.
   The claims THEMSELVES still reject (sampled-column ownership)
   — that is title, not distance.
2. Phase 9 respectful distance — `npc-faction.capital-min-distance-blocks`
   (750): the old annulus floor plus the ≥750 checks against
   every faction home and every seeded capital. Gone entirely;
   the config key is removed from config.yml (inert in live
   configs that still carry it). Capitals may be founded at any
   distance from homes, spawn (beyond vanilla spawn protection)
   and each other.
3. §36 town minimum separation — `towns.min-distance-blocks`
   (default 100): `TownMath.FoundingBlock.TOO_CLOSE` and the
   `nearestTownDistance`/`minDistance` facts are deleted;
   `TownManager.foundingError` no longer computes a nearest
   town; the config key is removed (inert if kept live). This
   covered town-to-town AND town-to-capital (the capital is in
   the same towns list). Towns of the same or different
   factions may sit adjacent. The two exploration-party code
   paths that borrowed `minDistance()` as a null-origin TRAVEL
   distance fallback now fall back to 0 — travel distance was
   never a gate.
4. `npc-faction.capital-search-tries` (40): not a distance rule
   but the old survey's other half — removed with it (the
   window is `candidates-per-cycle` now); key removed, inert
   if kept live.

EXAMINED AND KEPT (not settlement-separation rules):
5. Exploration-party routing — `towns.contiguous-blocks` +
   `ExplorationMath.requiresParty`: founding beyond contiguous
   claims requires a guard-escorted party (§36.3, Tyler's own
   guard law). Distance ROUTES this founding, it never BLOCKS
   it — a party-founded town may sit at any distance. Kept.
6. Exploration risk scaling — `towns.exploration.risk-per-1000-blocks`:
   a risk curve over travel distance, not a gate. Kept.
7. Mercenary muster scatter — `muster-min-distance-blocks`
   (500, MercenaryManager): where wandering mercenary bands
   stage, not a settlement and not founding. Out of the
   ruling's scope. Kept, listed here so the search is auditable.

FOLLOW-ON (outside this tree):
8. Expansion claiming picks its targets inside ArgutusFactions
   (`FactionsHook.nextExpansionLocation`) — no NPCs-side
   distance gate wraps it, and none was added. If a spacing
   rule lives there, it is the Factions plugin's to remove;
   named here rather than left silent.

### 42.6 Formation untouched

With a site found, Phase 9 seeding proceeds exactly as before —
treasury, citizens, government, claim of the capital chunk —
and §36 founding keeps its charter, caps and guard law. This
build changes WHERE factions and towns can be born, and deletes
the distance law; it moves no formation economics and no
government math. The seeded flag / F-42 retry discipline is
unchanged.

### 42.7 Tests and staging

524 -> **534 per variant** (+10 `SiteSurveyMathTest`: the
spiral's first 25 cells pinned exactly, total enumeration with
no repeats, ring/radius arithmetic, cursor-resume coverage of
the full 6,889-cell walk, forest/flat/exact-envelope accepts,
water/lava/claimed/spawn-protection/no-samples rejects, the
envelope boundary at range 6 vs 7 under cap 3 and its movement
with the configured cap, refusal precedence, atomic budget
spend at the cap, generated-first stable ordering).
`TownMathTest.foundingGatesInOrder` was revised in the same
pass: the TOO_CLOSE assertion is deleted with the rule and the
facts record no longer carries a distance. Both variants green
(vanilla on Temurin JDK 25, hybrid on JDK 21; class-major 65 in
both jars). Staging: `staged-survey/` + ThinkPad `.new` files
beside the staged 1.5.6 jars; stage-only, nothing deployed, no
server restarted.

## 43. Enclaves on the NPCs side — the hook's contiguity mirror removed (NPCs 1.5.8 / 1.5.8-hybrid1, 2026-11-28, STAGED not deployed)

The ruling chain: Tyler's distance law (2026-11-28 20:32 EST,
"Allow cities to be whatever distance apart") removed every
spacing rule the NPCs survey and founding paths carried (§42.5).
His enclaves ruling (20:45 EST, "Enclaves allowed") then took
the contiguity gate out of ArgutusFactions 1.6.3
(`land.contiguity-required` — a claim no longer has to touch the
faction's own claims). The Factions build named one follow-on
with evidence: this plugin's `FactionsHook.claimForFaction`
enforced its OWN inline adjacency copy — a hand-rolled neighbour
loop returning `ClaimResult.NOT_CONTIGUOUS`. It read neither
Factions' config nor its helper, so Director-bought claims
stayed contiguity-gated after hand claims were freed, and
`nextExpansionLocation` only ever offered adjacent targets.
This build removes the mirror.

### 43.1 The enforcement point removed

`FactionsHook.claimForFaction` (both trees): the neighbour loop
and the `NOT_CONTIGUOUS` refusal are deleted, and the
`NOT_CONTIGUOUS` constant leaves the `ClaimResult` enum (no
caller ever branched on it — NpcManager's three claim sites
compare only CLAIMED / ALREADY_OWNED, and the leader-approval
path prints the result into its refund message, where the value
can simply no longer occur). The gate that remains is extracted
verbatim into the pure `FactionsHook.claimGate`: ownership
first (ALREADY_OWNED for the faction's own chunk,
CLAIMED_BY_OTHER for a foreign one), then the claim cap
(AT_CAP; a negative cap means no cap, as before). Treasury
withdraw/refund handling at the call sites is untouched: a
refused Director claim still refunds in full. The Director's
EXPAND_TERRITORY activity line and the `directorBuyClaim`
javadoc no longer describe the bought chunk as "contiguous" —
the word survives only where it still means something (§36
exploration routing, §42.5's kept list).

### 43.2 The expansion offer widened

`nextExpansionLocation` no longer scans only the four cardinal
neighbours of each claim. The pure core,
`FactionsHook.nearestUnclaimedChunk`, runs a multi-source BFS
over the chunk grid from the faction's own claims in the world
(seeds sorted, neighbours in a fixed order — the offer is
deterministic across set iteration orders). Adjacent chunks sit
at distance 1 and are still offered first, so QUEUE_CLAIM and
`directorBuyClaim` keep their existing preference order and
contracts (a Location, or null); the walk then crosses claimed
and foreign land alike and offers the first UNCLAIMED chunk it
reaches, up to `EXPANSION_SEARCH_STEPS` (32) grid steps out.
Beyond that reach — or with no land in the world, or every
chunk within reach claimed — the offer is null, exactly the
signal the callers already treat as "no expansion today".
Foreign chunks are traversed but never offered; ownership was
never the walk's business, only the target's.

### 43.3 Resulting behaviour

A Director may now buy, and a leader may now approve, a claim
that touches none of the faction's land: an enclave inside a
rival's sea of claims, a colony across the map, an exclave
behind foreign borders — all legal Director purchases under the
same treasury cost, reserve floor, claim cap and refund rails
as an adjacent buy. Combined with Factions 1.6.3, no claim path
left in either plugin asks how far a chunk is from home.

### 43.4 Tests and staging

534 -> **546 per variant** (+12 `FactionsClaimGateTest`: the
gate passes an unclaimed chunk under cap with no distance
input at all, refuses foreign-owned with CLAIMED_BY_OTHER,
reads the faction's own chunk as ALREADY_OWNED, refuses at
cap, treats a negative cap as no cap, and pins ownership
outranking the cap; the search offers the adjacent chunk
first, crosses a fully foreign ring to offer the nearest
unclaimed chunk beyond it, never offers a foreign chunk,
offers nothing with no land in the world or a fully claimed
reach, and is deterministic across set orders). Both variants
green (vanilla on Temurin JDK 25, hybrid on JDK 21;
class-major 65 in both jars). Staging: `staged-enclaves/` +
ThinkPad `.new` files beside the staged 1.5.7 jars;
stage-only, nothing deployed, no server restarted.

## 44. Faction AI on/off — per town (NPCs 1.5.9 / 1.5.9-hybrid1, 2026-11-28, STAGED not deployed)

Tyler's order (2026-11-28 21:03 EST): "Make faction ai also have a
simple on off." Amended minutes later (21:06 EST): "Turn that
switch on for argutus by a city by city basis." The switch is
therefore PER-TOWN, not per-faction: it lives on the city, in
Tyler's words. (An initial faction-level implementation on the
Director book was built and fully reverted the same evening —
there is NO faction-level flag in 1.5.9.)

### 44.1 The flag

`ai-enabled` on the §36 Town record (`model/Town`), default ON.
Towns saved before 1.5.9 carry no key and load as ON — every
existing town behaves exactly as before. The flag sits BESIDE
the town's Director mandate, never instead of it: the mandate
says how much the Director may do; this switch says whether it
may do anything at all in this town. Flipping it never touches
the mandate, so ON resumes the town under its preserved mandate.
The pure gate is `FactionDirectorMath.aiDecides(townAiEnabled,
mandate)` = flag && mandate != OFF — OFF blocks at every mandate
level including VICEROY; ON preserves today's mandate behaviour
exactly. NPC factions evaluate it at VICEROY, their standing
executive level, so the town flag alone decides there.

### 44.2 Gating by town context

Every Director DECISION is town-scoped and checks THAT town's
flag:

- **The town's own build pass** (`TownManager.townBuildPass`):
  a non-capital town with AI OFF starts no projects. The
  capital's projects run through `checkAutoStart` on the capital
  store — gated on the capital's flag at every call site
  (hook-late-connect, hire wake-up, release wake-up, the daily
  cycle) and inside the Director loops' housing step.
- **Job assignment** (`directorAssignJobs`): decided per citizen
  BY THEIR TOWN — a citizen of an AI-OFF town is never re-roled
  by the Director and consumes no want; a sibling town's citizens
  are assigned normally.
- **Exploration / founding** (`TownManager.npcFoundingPass`):
  gated on the ORIGIN town's flag — founding dispatches from the
  capital, so the capital's switch rules it. Player-dispatched
  parties (`/town found`, the hub confirm) are player-initiated
  and stay open.
- **Capital-seated steps** (the fallback rule): several Director
  steps anchor on no town of their own — the food/housing stores
  ARE the capital's store, growth hires land in the capital
  (blank town assignment = capital), institutions start at the
  capital plot, state companies and NPC-company formation are
  faction-level decisions seated at the capital, and claim
  buying/queueing anchors on `nextExpansionLocation`, whose
  nearest-unclaimed search (§43) is not attributable to any one
  town. ALL of these fall back to the CAPITAL town's flag: in
  both Director daily loops (`runPlayerDirector`,
  `runNpcFactionDirector`) the steps SECURE_FOOD, SECURE_HOUSING,
  GROW_POPULATION, FOUND_STATE_COMPANY, QUEUE_CLAIM /
  EXPAND_TERRITORY and QUEUE_INSTITUTION, plus the STEWARD
  standing orders (request auto-approve, wage alert, road notes),
  run only while the capital's flag is ON; `checkNpcCompanies`
  carries the same capital gate at its single entry, covering
  every caller. Citizens belonging to no town (blank assignment)
  fall under the capital's flag by the §36 rule itself. A
  faction with no town records at all reads ON everywhere (the
  read is null-safe) — towns-off operation is byte-for-byte the
  pre-1.5.9 behaviour, so no extra rule is needed.

### 44.3 Not gated (the boundary)

The citizens' LIFE cycle is simulation, not Director decisions:
wages, food consumption, strikes, births, deaths and the §36
daily town machinery (migration, satisfaction, housing pressure)
run regardless of any town's switch. Mayor seats and elections
(`mayorDaily`) are the town's GOVERNMENT, not the Director, and
are untouched. In-flight exploration parties still resolve
(`resolveParty`); projects already started still build. §37
away-work keeps its OWN per-faction toggle (`director awaywork`)
— the two switches are deliberately not merged: away-work is
simulation of the citizens, this one is the Director's decision
authority. Player-initiated actions stay open everywhere: a
leader can still hire by hand, approve a queued claim, start a
town's next project, found a state company by approval, release
workers to a town, dispatch a founding party. NPC-faction
SEEDING (new factions entering the world) is world generation,
not a faction's Director, and is not gated. Company OPERATIONS
(`runNpcCompanyDirectors`) are the companies' own directors,
not the Faction Director, and continue.

### 44.4 Surfaces

- **TownHub**: the town detail header shows "Faction AI: ON/OFF
  (§44 — this town's switch)"; under the manage controls (leader
  or the town's mayor — the same gate as the town mandate
  button) a LEVER button "Faction AI: ON/OFF" flips THIS town in
  one click via `TownManager.setTownAi`.
- **Command**: `/npc director ai` lists the sender's faction's
  towns with their states; `/npc director ai <town> on|off`
  flips one (town names may contain spaces — everything between
  `ai` and the trailing on|off is the name). Own-faction flips
  are leader-gated, like mandate changes. A name that matches no
  town of the sender's faction falls to the admin path:
  `argutusnpcs.admin` may flip ANY faction's town, NPC factions
  included.
- **Briefing + panel**: the Director briefing gains "Faction AI
  by town: <name> ON · <name> OFF" listing every town, and the
  Director panel lines (hub text parity) carry the same summary
  for player and NPC factions — a silenced town is always named,
  never a mystery.
- **Logging**: every flip writes an `AI_TOGGLE` line to the
  faction's Director log (and the NPC-faction log where one
  exists) naming the town: "Faction AI turned OFF for <town> by
  <player>."

### 44.5 Tests and staging

546 -> **552 per variant** (+6 `DirectorAiTest`: OFF blocks at
every mandate level; ON preserves the mandate exactly incl.
ON+OFF = false; the explicit TWO-TOWN case — capital OFF blocks
the capital-seated decision at VICEROY while a sibling town ON
proceeds under the same mandate; fresh Town defaults ON; the
flag round-trips through Town.toMap/fromMap both ways; a
pre-1.5.9 map with the `ai-enabled` key removed loads ON). Both
variants green (vanilla on Temurin JDK 25, hybrid on JDK 21).
Stage-only like the rest of tonight's train: jars staged as
`.new` beside the live jars, nothing deployed, no server
restarted. GitHub push prepared (unique manifest
`/tmp/npcs159-push-paths.nul`) but NOT executed — the NPCs
pushes must land in order 1.5.7 -> 1.5.8 -> 1.5.9.

## 45. Town Needs — the consolidated per-town rollup (NPCs 1.5.10 / 1.5.10-hybrid1, 2026-11-28, STAGED not deployed)

Tyler's order (main chat, 2026-11-28 21:24 EST — he approved this
exact surface as described to him): one consolidated "TOWN NEEDS"
panel per town. Until now the facts lived scattered — a project's
shortfall in the Director's head, the food reserve in the
briefing, the claim queue in the Director book, the wage bill
nowhere at all until it failed. §45 puts them on one screen.

### 45.1 The boundary: it REPORTS, never acts

The rollup is READ-ONLY by construction. It creates no economy
state, posts no contract, buys no claim, moves no item, and
writes no record — the assembly (`NpcManager.townNeedsReport`)
reads the Director's claim queue through the store's
non-creating lookup (`directorIfPresent`, never `directorFor`),
so merely LOOKING at a town cannot mint a Director book for it.
Every number is computed from the same live stores the Director
itself uses, so the panel can disagree with the Director only by
being read at a different moment.

### 45.2 The three sections and their data sources

**MATERIALS** — per project, per item: item, have, need, missing.
- ACTIVE projects of the town (TownStore.projects, town-stamped;
  the capital also owns the pre-§36 unstamped ones): the
  requirement is the project's REMAINING bill — the materials its
  unplaced block entries will still draw, counted exactly the
  way BuildEngine.placeOne consumes them (a placed-block entry
  draws 1 of its material; a shipbuild "C:" entry draws 1; an
  excavation "R:" entry draws nothing). "Have" is the contents
  of the project's own store's material chest (storeForProject —
  for a town project, the town's material chest). An entry the
  engine later finds obstructed is skipped without consuming, so
  the remaining bill is the engine's own upper-bound view.
- QUEUED projects: the town's planner queue
  (TownPlanner.buildQueue at the town's tier/government/
  doctrine/industries against the town's material chest), with
  completed templates subtracted as a multiset exactly as
  checkAutoStartScoped does (the capital's count includes its
  pre-§36 unstamped completions), and the template already
  underway removed — it is reported as ACTIVE, never twice. Each
  queued project's need is its full BuildMaterials bill vs the
  town chest, via the existing BuildMaterials.shortfall shape.
- No projects queued or underway: the section says so plainly.

**FOOD** — the town's own food chest (the capital's store IS the
faction store, so the capital reads exactly what foodUnitsOf
reads; the edible rule is the existing one — raw wheat is not
edible and counts as zero). Daily consumption is the Director's
flat accounting (the foodDaysOf/foodReserveUnits view, not the
per-trait draw): the town's citizens × citizens.food-units-per-
day + the town's faction workers × workers.food-units-per-day.
Days of reserve = FoodMath.daysOfFood(stock, consumption) — no
mouths = no drain = unbounded; an empty chest with mouths = 0.
Outstanding Director food-reserve buy contracts: the faction's
OPEN/ACCEPTED DELIVERY contracts (CompaniesHook.openContracts)
whose item is edible — the Director's food contracts are for
BREAD; its material contracts are for non-edible build stock,
so edibility is the dividing line. Each line shows the item,
the amount still to deliver (amount − delivered), and the
reward the contract record carries.

**MONEY** — towns share the faction purse, so the balance is the
faction treasury as the Director reads it (FactionInfo.
treasuryBalance via the Factions hook; if the hook is down the
section says unavailable and fabricates no need). Obligations —
only what the Director can already see:
- the town's next daily wage bill: its roster priced exactly as
  the daily pay loop prices it (per-record modified daily wage,
  rounded to cents; elders at the pension fraction; children,
  prisoners and disabled records draw no wage and are excluded,
  as the pay loop excludes them);
- queued claim buys: the faction Director book's claimQueue ×
  the claim cost approval charges (npc-faction.claim-cost);
- queued project spends: each queued project with a shortfall,
  priced with the Director's own material-contract formula
  (directorSecureHousing: shortfall units × 2.0, capped at
  director.material-contract-cap).
Balance, each obligation, the total, and the resulting
headroom (≥ 0) or shortfall (< 0) are all shown.

The verdict line: ALL NEEDS MET when every listed project is
fully stocked, the food reserve holds at least one full day
(or there is no drain), and the treasury covers every
obligation. A town with no needs shows that state explicitly —
never an empty panel.

### 45.3 Surfaces (GUI + text parity, per the INTERFACE LAW)

- GUI: a "Town needs" button (slot 24) on the TownHub TOWN
  DETAIL screen — chosen over the Director panel because needs
  are per-town and the detail screen is where a town's stores,
  mandate and AI switch already live. Visible to own-faction
  members and to argutusnpcs.admin viewers of any town (NPC
  factions included, read-only as everywhere). The panel shows
  a header verdict, one row per project with the per-item
  have/need/missing lines in lore (underway rows first), one
  Food row and one Money row carrying their sections in lore;
  projects past the row budget defer to the text surface. All
  clicks in the panel are no-ops except Back.
- TEXT: `/town needs [town]` — placed in the /town tree (not
  /npc) because the rollup is per-town and /town already owns
  per-town resolution (info/mandate/mayor); it defaults to the
  sender's own town, resolves names within the sender's
  faction, and admins may name any faction's town (the
  /npc director ai admin path's pattern). Console senders name
  a town and read the same report — the RCON status surface.
  Tab completion gains "needs" in the /town subcommand list,
  consistent with the tree's existing completion depth.

### 45.4 Tests

NeedsMathTest (16 tests, pure math): item needs (stocked →
missing 0, partial stock, empty/null chest, unstocked item,
zero-need skipped, name-sorted), remaining bill (unplaced-only
counting, C: consume entries counted, R: excavation skipped,
malformed entries ignored), reserve days (exact division,
flooring, zero stock, zero consumption), obligation rollup
(sum, headroom sign, empty), the Director's shortfall price
(under cap, at cap, empty), claim-queue cost, the all-met
verdict (each section able to break it; an unreadable treasury
never fabricating a need), shortfall-map → contract price, and
contract remaining clamping. Baseline 552 → 568 per variant,
both trees green.

### 45.5 Staging / push state

Stage-only like the rest of tonight's train: jars staged as
`.new` beside the live jars (staged-needs/ locally), nothing
deployed, no server restarted — the 1.5.9 deploy train lands
first and this build's deploy dispatches after it. GitHub push
prepared (unique manifest `/tmp/npcs1510-push-paths.nul`) but
NOT executed — the NPCs pushes must land in order
1.5.7 -> 1.5.8 -> 1.5.9 -> 1.5.10.

## 46. Director decision cadence — the second daily pass + chain compression (NPCs 1.5.11 / 1.5.11-hybrid1, 2026-11-28, STAGED not deployed)

Tyler's ruling (main chat, 2026-11-28 22:27 EST): "Can you speed
up the decision making process slightly." His word is SLIGHTLY —
a measured change, not a real-time Director. §46 delivers exactly
two things: player-faction Directors get a SECOND decision pass
per day, and within any decision pass the growth chain stops
stalling a full day between its links. No economy number moves;
nothing about amounts changes — only WHEN decisions may happen.

### 46.1 The second pass: 16:00 Detroit, decisions only

The full cycle stays at 04:00 America/Detroit, untouched. At
16:00 Detroit, `NpcManager.directorDecisionsPass()` runs for
PLAYER factions only. Its due rule (DecisionCadenceMath.
secondPassDue, fired from minuteTick): the hour has arrived,
today's FULL cycle has completed (decisions never precede the
day's economy), the pass has not already run today (new TownStore
watermark `lastDecisionsDate`, persisted as `last-decisions-date`,
absent in pre-1.5.11 saves = never run), and the full cycle did
not run in the same tick — a catch-up cycle at 16:0x earns its
second look on the next minute tick, not instantly. The watermark
is stamped AFTER the body succeeds, the §39 (MED-7) discipline:
on failure the day stays unstamped and the next tick retries.

DECISIONS ONLY, enforced structurally, not by commentary: the
pass body reaches exactly one piece of machinery —
runPlayerDirector, the same entry the 04:00 Director pass uses,
behind the same gates in the same order (mandate not OFF, §28
faction toggle, then the §44 per-town AI switches inside). It is
a separate entry point into the Director machinery, NOT a copy
of runDaily with pieces skipped: nothing in runDaily's economy
or life-cycle is reachable from it — no wages, no stipends or
pensions, no food consumption, no admin fees, no weekly tax, no
aging/birth/death, no away-work simulation, no politics wave, no
seeding. What it runs is the Director's own decision vocabulary:
proposals/approvals under mandate, QUEUE_CLAIM advancement,
directorAssignJobs, growth-loop recruiting, and project
auto-start checks — the last riding inside directorSecureHousing
(BuildEngine.checkAutoStart), exactly as at 04:00. Project
EXECUTION progress (projectsDaily stepping) is not a decision
and stays daily; build progress is not accelerated (§46.3).

The contract is a pure routing table, logic/DecisionCadenceMath:
every beat of the daily cycle is classified (economy / life-cycle
/ decision / daily-simulation) and beatRuns(beat, passKind) says
where it may fire. The full cycle runs every beat (today's
behaviour); a DECISIONS_ONLY pass runs the two decision beats
(DIRECTOR_DECISIONS, PROJECT_AUTOSTART) and nothing else.

### 46.2 Shared daily budgets — caps stay DAILY, not per-pass

The Director's spent ledger is keyed to the day counter:
DirectorEntry.spentDay vs TownStore.dayIndex, reset only when
the counter moves. The counter advances once, on the 04:00
cycle; between 04:00 and 16:00 it does not move. The decisions
pass runs the same reset line (via DecisionCadenceMath.
shouldResetSpent) and at 16:00 it is a NO-OP — pass 1's
spentToday stands, and FactionDirectorMath.withinBudget (the
gate directorCanSpend calls, unchanged) binds pass 2 with the
same daily cap AND the same per-action cap. The citizen target,
claim caps, and every other daily limit likewise stay daily.
The 16:00 pass can therefore never spend a second daily budget;
it can only spend what the day had left.

### 46.3 Honest chain compression

The stall: decide() plans from a pre-pass snapshot. When
GROW_POPULATION recruited, the new citizen landed unemployed —
but ASSIGN_JOBS was never in that plan (unemployed was 0 when
the plan was drawn), so assignment waited for the next pass: a
full day between chain links. §46 adds advanceGrowthChain,
called from runPlayerDirector after the plan's steps execute:
bounded RE-EVALUATION of the chain on fresh dashboards through
the same pure decide() and the same gates (mandate, §44 capital
switch, online-pause, the shared budget ledger), executing only
the chain steps (GROW_POPULATION, ASSIGN_JOBS) — recruit first,
then assign, so a citizen recruited in a round is assignable in
that same round.

The bound: DecisionCadenceMath.MAX_CHAIN_ROUNDS = 3 TOTAL chain
evaluations per pass, counting the pass's own decide() as
round 1 (at most two re-evaluations) — the chain has three
links; three evaluations let every link land in one pass and
no more. The exit is the growth loop's own discipline: a round
that lands no hire and assigns no job ends the chain
(chainMayContinue: progress AND rounds unspent).

NO FABRICATION: compression re-decides from real state only.
decide() offers GROW_POPULATION solely when free beds exceed
citizens, and the bed count (bedCapacityOf) is bedded citizens
+ COMPLETED houses — a house under construction contributes
zero beds and its state is never an input to the readiness
predicate (DecisionCadenceMath.housingReady takes freeBeds
only, deliberately no projectActive parameter). An unbuilt plot
counts for nothing; build progress itself is never advanced by
the compression loop.

### 46.4 NPC factions untouched

The 16:00 pass iterates factions through DecisionCadenceMath.
secondPassEligible(isNpcFaction) — NPC factions are skipped
outright and receive no second decisions. runNpcFactionDirector
and the Phase 9 handicap block (incl. the 0.7× build-cadence
factor in FactionDirectorMath.Handicap) are byte-for-byte
untouched by this section; the diff contains no NPC-path change.

### 46.5 Tests

DecisionCadenceMathTest (12 tests, pure, against the PRODUCTION
cores — the beat table, FactionDirectorMath.withinBudget, and
GrowthLoopMath.decide):

- Beat routing: every economy beat (WAGES, PENSIONS,
  FOOD_CONSUMPTION, ADMIN_FEES, WEEKLY_TAX) and life-cycle beat
  (AGING, BIRTHS_AND_FAMILY) runs on FULL_DAILY and never on
  DECISIONS_ONLY; the two decision beats run on both; every beat
  is classified and the full cycle runs all of them.
- NO-DOUBLE-PAY proof: a simulated day containing both passes,
  counted over the routing table — every economy and life-cycle
  beat fires EXACTLY ONCE, decision beats fire twice (a claim
  queueing or assignment CAN happen at 16:00; wages/stipends/
  food are never charged twice).
- Budget sharing: same day counter = carry-over, no reset; with
  400 of the 500 daily cap spent at 04:00, a 150 action at 16:00
  is refused through the production withinBudget gate, 100 is
  allowed, and the 250 per-action cap binds pass 2 as pass 1;
  a moved counter (next day) resets the ledger.
- Due rule + NPC exclusion: due only at hour ≥ 16, full cycle
  done, not already run, not same-tick; secondPassEligible is
  false for NPC factions, true for player factions.
- Compression: with housing pre-existing (6 beds, 4 citizens),
  round 1 recruits (no ASSIGN_JOBS in the plan — the old stall),
  the re-evaluation assigns the just-recruited citizen in the
  SAME pass, inside the bound. With beds == citizens and a house
  UNDER CONSTRUCTION (projectActive), decide() withholds
  GROW_POPULATION and names the beds brake — no fabrication —
  while assigning existing citizens still runs. The bound (3)
  and the no-progress exit are pinned directly.

Baseline 568 → 580 per variant, both trees green.

### 46.6 Staging / push state

Stage-only: jars staged as `.new` beside the live jars
(staged-cadence/ locally), nothing deployed, no server
restarted — deploys dispatch separately. The known vanilla
shutdown-save defect (NoClassDefFoundError in the store's
AtomicFiles on disable) is deliberately NOT touched by this
build; it is a separate fix Tyler has not ordered. GitHub push
prepared (unique manifest `/tmp/npcs1511-push-paths.nul`) but
NOT executed — the NPCs pushes must land in order
1.5.7 -> 1.5.8 -> 1.5.9 -> 1.5.10 -> 1.5.11.

## 47. Auto-plot relaxation + claim-for-plot (NPCs 1.5.12 / 1.5.12-hybrid1, 2026-11-29, STAGED not deployed)

Tyler's orders (2026-11-29 08:06 EST, about his Argutus capital
on vanilla, whose growth had stalled on the auto-plot brake):
"Have it find one even if it has trees, outside my wall" — and
"Have the director claim if need be." Plus the amendment
(08:10 EST): "Run the decision now" (§47.6).

### 47.1 The rejected-checks inventory (the code as found)

The pre-§47 auto-plot (NpcManager.ensureDirectorPlot +
logic/AutoPlotMath, §25.7 amendment) surveyed candidate origins
on an 11-block grid inside a square of
`director.autoplot-search-radius-blocks` (default 66) around HQ
— NEVER the full claim set — and judged each 11×11 footprint
with AutoPlotMath.rejectionReason over facts sampled from
`world.getHighestBlockYAt` (the CANOPY-INCLUSIVE top block):

1. OUTSIDE_OWNED_CLAIMS — any of the footprint's 9 sample points
   not owned by the faction. (Kept — a plot sits inside claims.)
2. PLAYER_BLOCKS_OR_STRUCTURE — any sampled top block outside
   the natural-top whitelist (leaves/logs/wood tops exempted).
   Conflated worked surfaces (farmland, paths, torches, wall
   blocks) with structures proper.
3. OVERLAPS_EXISTING_PLOT — overlap with an active project.
4. TERRAIN_TOO_STEEP — terrainDelta = maxY − minY over the
   sample points, Y = highest block INCLUDING TREE CANOPIES,
   over building.max-terrain-delta-blocks (default 3).
5. CUT_TOO_DEEP — cutDepth = maxY − originY, likewise
   canopy-inclusive, over building.max-cut-depth-blocks (2).
6. THE SCOPE BOUND itself: claims outside the 66-block square
   around HQ were never surveyed at all.

Why his capital failed: the clear flat ground inside his wall
is built up (checks 2/3), and the open ground is forested
and/or outside the wall — a tree's canopy inflated checks 4/5
past their caps (a 7-block canopy over flat ground reads as
delta 7 > 3), so EVERY forested candidate rejected on slope,
and claims beyond the 66-block square were invisible (check 6).
The log said only "no plot inside owned claims passed the
planner checks (claims/terrain/occupancy)".

### 47.2 The relaxed judge (AutoPlotMath, rewritten)

Candidates now carry GROUND facts sampled with SitePrep's
(§35) column discipline (build/SiteSurvey.samplePlot: scan down
through air, logs, leaves and vegetation to the natural
ground), and the judge is:

- vegetated (trees/vegetation present): NOT a rejection — the
  fact is carried for the log line only. SitePrep fells trees
  and levels at project start; that machinery is exactly what
  the order relies on.
- SLOPE: the §42 levelling envelope on GROUND heights —
  groundDelta ≤ 2 × terraform cap (SiteSurveyMath.levelable,
  director.terraform.max-height-delta, default 3 → range ≤ 6).
  This REPLACES checks 4/5 (the canopy-height delta/cut pair);
  the two building.* config keys no longer feed the plot judge.
- GENUINE REJECTS, unchanged in kind: WATER_OR_LAVA_AT_PLOT
  (a sampled column's scan reaches water/lava — terraform can
  never remove liquids), FOREIGN_CLAIM (another faction's claim
  at the footprint — title, both judges), PLAYER_BLOCKS_OR_
  STRUCTURE (the scan's GROUND is a worked/built material —
  planks, farmland, paths, wall blocks, torches; or a log the
  scan stops at when NO sampled column in the footprint
  carries a canopy — a log cabin has no leaves, a forest does,
  so a trunk at a forest's edge still reads as a tree),
  OVERLAPS_EXISTING_PLOT, and (in-claim judge only)
  OUTSIDE_OWNED_CLAIMS. Vanilla spawn protection is enforced
  by the fallback survey (§47.4) via SiteSurvey.
- Two ownership modes share every other check:
  rejectionReason (in-claim) and fallbackRejectionReason
  (unclaimed land). Vegetation and occupancy are SEPARATE
  facts in the Candidate record — the pre-§47 conflation is
  gone.

### 47.3 Search scope: the full claim set

Phase A derives candidate origins from EVERY claim chunk the
faction owns in the HQ world (FactionsHook.claimKeys): origins
at chunk offsets 0 and 5 (a footprint may straddle into a
neighbouring owned chunk; the 9-point ownership sample
decides), sorted nearest-to-HQ first with AutoPlotMath's exact
ordering (dist², then x, then z — so the first passing
candidate IS selectNearest's answer), bounded by
director.autoplot-max-candidates (default 600). His wall is a
structure, not a boundary: ground outside the wall but inside
his claims is in scope. Only plots whose chunks are already
GENERATED are sampled (the §42 discipline — the survey never
loads the map); ungenerated ones are counted as deferred in
the log line and defer to a later pass.
director.autoplot-search-radius-blocks is superseded and
inert (kept in config.yml, marked as such).

### 47.4 Claim-for-plot fallback ("claim if need be")

When Phase A finds nothing, Phase B surveys UNCLAIMED land
around HQ with the §42 machinery, reused not forked:
SiteSurveyMath's spiral over plot centers (the seeding
step/radius configs), SiteSurveyMath.evaluationOrder
(generated-first), the shared per-day chunk-generation budget
(NpcManager.surveyBudget), SiteSurvey.ensurePlotChunks,
insideSpawnProtection, and the foreign-claim chunk set. The
first site whose 11×11 footprint (centered on the surveyed
site) passes fallbackRejectionReason AND whose every footprint
chunk is authoritatively unowned-or-own (claimOwnerAt per
chunk) wins. The purchase is then decided by
logic/PlotClaimMath.plan — PRE-FLIGHT and ATOMIC on the caps:

- Footprint chunks = PlotClaimMath.footprintChunks (1–4
  chunks). Cost = chunks × npc-faction.claim-cost — the
  existing per-chunk claim rail, the same price directorBuy-
  Claim and leader claim approval charge.
- VICEROY buys outright; STEWARD buys within the same caps;
  ADVISOR NEVER spends — the plan is QUEUE: one QUEUE_CLAIM
  proposal per unowned chunk (the approveclaim format), and
  the plot designates on a later pass once the land is owned.
  OFF is BLOCKED.
- Caps bind the WHOLE footprint or nothing: each chunk buy is
  one action (claim cost ≤ per-action cap), pass spending +
  full footprint cost ≤ the DAILY cap (the §46 shared ledger —
  entry.spentToday, charged per chunk bought), and claim
  count + footprint ≤ the faction claim cap
  (FactionsHook.claimLimitOf; < 0 = no cap). If the daily cap
  would run out mid-footprint the plan is BLOCKED in
  pre-flight and NOTHING is claimed — no partial-footprint
  claims, no partial designations.
- Treasury is the runtime rail (the directorBuyClaim pattern):
  withdraw per chunk, refund that chunk on a claim refusal.
  If a mid-sequence buy fails (treasury short, a race for the
  chunk), the sequence stops: chunks already bought STAY the
  faction's (ordinary claims — stated plainly: this build does
  not roll back land), the failed chunk is refunded, the plot
  is NOT designated, and the fallback retries next pass (the
  in-claim survey may then complete the footprint itself).
- If the treasury/cap can't cover it, or no suitable unclaimed
  plot exists within the survey's reach, the specific brake is
  logged and nothing is claimed or forced.
- REACHABILITY, stated plainly: the fallback lives inside
  ensureDirectorPlot, which remains gated by §25.7's
  autoPlotAllowed (VICEROY + leader opt-in) — so in live play
  the BUY branch is the one that fires. The STEWARD/ADVISOR
  rows of PlotClaimMath's table are the standing discipline
  for the claim buy itself, pinned by unit tests, and take
  effect the moment any caller runs the fallback at those
  mandates. This build does NOT widen auto-plot's mandate
  gate. The fallback as a whole is a scoped exception to
  §25.7's "auto-plot never claims land" law, carved by
  Tyler's 2026-11-29 order for build plots only; the global
  kill switch is director.autoplot-claim-fallback: false.

### 47.5 Logging

The AUTO_PLOT line now says which case happened:
- in-claims: "Auto-selected build plot at x,z inside owned
  claims (relaxed ground survey[; trees on the plot will be
  felled by site prep]; no new land claimed)".
- via claim: "Claimed N chunk(s) (cost T) to found a build
  plot at x,z — no plot inside owned claims passed; plot
  designated on the new land[; trees…]" (kind AUTO_PLOT, cost
  field = total spent, undo ref = the previous designation,
  as before — undo restores the designation; bought claims
  are faction land and stay).
- QUEUE: a QUEUE_CLAIM activity line (one per run, ref = the
  first queued entry) plus the outcome note.
- failure: ONE PAUSED line naming both phases: "Auto-plot: no
  plot inside owned claims passed the relaxed checks
  (evaluated N, skipped M in ungenerated chunks, top brake
  REASON ×k); <fallback note>" — the fallback note states the
  specific brake (pre-flight cap + numbers, the mid-claim
  stop + what stayed claimed, the queue outcome, or
  no-suitable-plot with evaluated/deferred counts).

### 47.6 Amendment: run the decision now (/npc director runpass)

Tyler's order (2026-11-29 08:10 EST): "Run the decision now."
An admin/console trigger for the §46 decisions-only pass:
`/npc director runpass [faction]` — permission
argutusnpcs.admin, console sender allowed (it sits beside
`status`, before the director handler's players-only gate,
following the /npc daily precedent). Unnamed: every faction;
named: that one faction (names may contain spaces). It runs
the SAME decisions-only entry as the scheduled pass — the
eligibility decision (DecisionCadenceMath.passEligibility:
NPC faction / no Director book / mandate OFF / §28 module
toggle, in the historical order) and the per-faction runner
are shared by directorDecisionsPass and the manual path, so
no economy beat is reachable and every gate (mandate, §44
town switches inside runPlayerDirector, the shared daily
budget ledger) binds identically.

WATERMARK CHOICE: a manual run stamps NOTHING
(DecisionCadenceMath.manualRunStampsWatermark() == false).
lastDecisionsDate belongs to the scheduled 16:00 pass alone;
after a manual run the due rule still sees the day's
scheduled pass as not-yet-run and it fires at 16:00 as usual.
Manual runs are extra looks, never a substitute.

Logging: the trigger and each faction's outcome go to the
server log; each faction with a Director book also gets a
MANUAL_PASS line in its Director log ("Manual decisions pass
by <actor>: <outcome> (decisions only — no economy beats; the
scheduled 16:00 pass still runs)"). The command replies with
the per-faction outcome lines. Tab completion offers faction
names to admins.

### 47.7 Tests and staging

580 -> **601 per variant** (+21 net), both trees green:
- AutoPlotMathTest REWRITTEN for the §47 judge (15 tests):
  forested plot within the envelope passes (the order's core
  case); water/lava, foreign-claim (both judges), structure,
  overlap rejects; the envelope is the §42 standard (delta 6
  passes at cap 3, 7 rejects); the fallback judge ignores
  ownership only; selection determinism kept; the auto-plan
  tests unchanged. (The pre-§47 tests that pinned the
  canopy-height TERRAIN_TOO_STEEP/CUT_TOO_DEEP law were
  replaced — that law is what Tyler's order repealed.)
- PlotClaimMathTest (13, new): footprint chunks (1/2/4-chunk
  footprints, negative coordinates); VICEROY buys at the
  claim cost; STEWARD buys within caps and respects the same
  daily cap; ADVISOR queues without spending; mandate OFF
  blocked; DAILY-CAP ATOMICITY (a footprint the daily cap can
  only partly cover is BLOCKED whole — nothing partial);
  per-action cap and claim cap bind; negative cap = no cap;
  a fully-owned footprint buys nothing.
- DecisionCadenceMathTest (+3 = 15): the manual trigger
  reaches decisions only (every economy/life-cycle beat
  unreachable under DECISIONS_ONLY); the shared eligibility
  decision binds all gates incl. mandate OFF; the watermark
  choice is pinned through the due rule (manual run leaves
  the scheduled pass due).

Stage-only like the rest of the train: jars staged as `.new`
beside the live jars, nothing deployed, no server restarted.
The known intermittent shutdown-save defect
(NoClassDefFoundError: AtomicFiles on disable) is
deliberately NOT touched. GitHub push prepared (unique
manifest `/tmp/npcs1512-push-paths.nul`) but NOT executed —
it lands after 1.5.11 (remote main af6584e9).

## 48. Town naming — distinct capitals, required names, themed NPC names (NPCs 1.5.13 / 1.5.13-hybrid1, 2026-11-29, STAGED not deployed)

Tyler's order (2026-11-29): "Is Argutus capital and other cities
need a naming system" — answered yes from the code, design
approved by Tyler the same morning ("Build the naming system"):
capitals get names distinct from their faction, founding names
are required and validated, town names are unique server-wide,
leaders can rename (the capital included), and NPC-founded towns
draw themed names instead of numbers.

### 48.1 The pre-§48 state, as found

Towns always HAD a name (Town.name, persisted since §36) but
there was no naming SYSTEM:
- Capital synthesis (TownManager.ensureCapital) copies the
  FACTION name into the capital town, fallback literally
  "Capital" — so "Argutus" was simultaneously faction and
  capital city, and the hybrid server carried a mystery town
  called "Capital" belonging to a seeded NPC faction.
- Player founding (/town found [name]) treated the name as
  OPTIONAL; a blank name defaulted to "<Faction> Town"
  (createTown, and again in the party record).
- NPC founding (npcFoundingPass) auto-named "<Faction> 2",
  "<Faction> 3" — a position number, not a name.
- No rename command existed, no validation, and no uniqueness
  check anywhere — while /town needs resolves town names
  GLOBALLY (townAnywhere: exact, then partial, across every
  faction), so a duplicate name in another faction was already
  an ambiguity waiting to happen.
- Capital synthesis/migration is UNCHANGED by §48 (capital id
  IS the faction id; existing capitals keep their current names
  until the leader renames — no forced migration).

### 48.2 The name law (logic/TownNameMath, pure)

A proposed name is NORMALISED first (trim; internal whitespace
runs collapse to single spaces — "Ash  Ford" and "Ash Ford" are
the same name), then judged in order, one verdict per failure
so commands refuse with the exact reason:
- TOO_SHORT: under 3 characters after normalisation (a missing
  name lands here — blank is TOO_SHORT, which is what makes the
  name REQUIRED without a special case).
- TOO_LONG: over 32 characters.
- BAD_CHARS: anything outside letters/digits (any script),
  space, hyphen, apostrophe, period.
- NO_LETTER: no letter at all ("123", "...").
- OK otherwise.
Uniqueness comparison (sameName/collides) is case-insensitive
over normalised names.

### 48.3 Uniqueness (server-wide)

A proposed name must not collide with ANY non-dissolved town
on the server, every faction — because §45's global resolution
makes names a server-wide namespace. TownManager.townNameError
is the single judge (validity, then uniqueness, excluding the
town being renamed); TownManager.allTownNames supplies the
field from the full town store. Dissolved towns free their
names for reuse (judgment call: a dissolved town is not
resolvable anywhere, so holding its name forever would only
shrink the namespace).

### 48.4 Player founding — name required, judged before money

/town found <name>: the command normalises and judges the name
BEFORE the two-step confirm is even offered (invalid/duplicate
= immediate refusal, no pending state). TownManager
.dispatchFounding judges it again as its FIRST step — ahead of
foundingError and ahead of BOTH charter charges (immediate
founding withdraws inside foundTownNow; the exploration-party
path withdraws at dispatch). No player path can reach a charge
nameless: createTown keeps its "<Faction> Town" fallback as a
defensive default for internal callers only (judgment call:
removing it would make every non-command caller a crash risk
for zero player-visible gain, and §48.4's gate makes it
unreachable from /town found).

### 48.5 Rename (/town rename <town> <new name>)

Leader-only (the same isLeader gate as found), two-step confirm
on the existing pending map ("rename:<townId>:<newName>").
Works for the CAPITAL — that is the point of the section.
Parsing judgment call: both the town's current name and the new
name may contain spaces, so the command splits at the longest
leading run of arguments that names one of the faction's towns
(exact match first, then the usual partial townByName
resolution); the remainder is the new name. Renaming to the
town's own current name (any case/spacing) is a no-op refusal.
On confirm (TownManager.renameTown): set name, TOWN_RENAMED to
the faction's Director book via logDirector, a TOWN_RENAMED
postEvent in the founding style, save. No cost (judgment call:
Tyler locked no rename fee and §48 invents none — the charter
remains the only founding money; a fee would be a locked-number
change needing its own ruling). Added to /town help, tab
completion, and the plugin.yml usage line.

### 48.6 Capital display

Chat surfaces mark the capital with ★: the /town list line
(townLine) and the /town info header (which also gains an
explicit "capital" tag). The TownHub GUI was NOT churned: it
already marks the capital distinctly (BEACON icon vs OAK_DOOR,
plus "(capital)" lore) — the §48 brief's condition for touching
it (lacking a mark entirely) does not hold.

### 48.7 NPC founding names (logic/NpcTownNameMath, pure)

Themed pools, 10 names each, keyed by the eleven
ArgutusFactions government ids exactly as the code carries
them (lowercase: monarchy, republic, warband, theocracy,
oligarchy, collective, fascist, junta, anarchist, feudal,
technocracy — lookup is case-insensitive): Fascist stern and
monumental (Iron Column, Monument Vale, Eternal Watch),
Monarchy royal (Kingsmere, Crownwatch), Theocracy
temple/saint (Saint Veral, Martyr's Rest), Collective communal
(Common Hearth, Grain Commons), Junta martial (Fort Dusk,
Coupwatch), Anarchist free/irreverent (No Kings, Flagless
Vale), and so on; unknown ids draw from a generic dark-fantasy
pool (Duskmere, Thornvale, Ashford…). Every pool name itself
passes the §48.2 name law (pinned by test).

Selection is DETERMINISTIC — a stable hash of (government,
faction id, town count, founded day) picks the start index; no
Random at call time, so a founding is reproducible and the
choice is unit-testable. Collision handling, in order: walk
the government pool from the start index for the first free
name; walk the generic pool; faction-prefixed pool entries
("<Faction> <pool name>", skipped when they would break the
32-char law); last resort a Roman-numeral suffix on the
original pick (II, III, … — roman() covers 2..39, arabic beyond
that). An NPC town therefore never ends up "<Faction> 2" again:
the only numerals a name can carry are the last-resort Roman
suffix on a real pool name. npcFoundingPass feeds the pick
through dispatchFounding, so the §48.4 gate re-judges it like
any other founding.

### 48.8 Tests and staging

601 -> **617 per variant** (+16), both trees green:
- TownNameMathTest (7): normalisation (trim/collapse/null);
  valid shapes (apostrophe/hyphen/period/digits-with-letter);
  length boundaries (2 short / 3 ok / 32 ok / 33 long; length
  binds before characters); BAD_CHARS set; NO_LETTER set;
  sameName case/whitespace insensitivity; collides.
- NpcTownNameMathTest (9): all eleven governments have a
  distinct pool of >= 8 law-abiding names; unknown/null/blank
  -> generic; case-insensitive lookup; pick determinism; pick
  membership per government + generic; collision walk stays in
  pool (incl. differently-cased collisions); exhausted pool ->
  generic, both pools exhausted -> faction-prefixed (never the
  numbered placeholder); Roman suffix as last resort and its
  walk (II taken -> III); roman() values.

Stage-only: jars in ~/workspace/argutus-npcs/staged-names/
with SHA256SUMS.txt. Nothing deployed, no server restarted,
no GitHub push. plugin.yml versions are hardcoded (they do
NOT flow from the pom), so pom and plugin.yml were both
bumped: 1.5.13 / 1.5.13-hybrid1, verified inside the built jars.

## 49. Annexation — conquer the ground, take the city (NPCs 1.5.14 / 1.5.14-hybrid1, 2026-11-29, STAGED not deployed)

Tyler's orders (2026-11-29): "Build annexation after naming"
(10:41 EST, on the question "So you can rename a city you
conquered?"), amended the same morning (10:44 EST): "Faction
director can annex — only with human permission if one is
present." Design locked in ANNEXATION-DESIGN.md: /town annex
gated on owning the town's CENTER claim, counts toward the
town cap, no fee; a living faction's capital is never
annexable, a dead faction's capital is a free city; citizens,
jobs and stores transfer, the mayor seat falls vacant; and the
Director may annex under the human-permission split.

### 49.1 The pre-§49 state, as found

§48 made rename follow ownership, but no code path ever
changed a town's ownership: Town.factionId was written only
at creation (capital synthesis, createTown). War and
overclaim in Factions move land CLAIMS; the town — citizens,
chests, Director book, mayor — stayed with its founding
faction forever. A conqueror owned the dirt under an enemy
city and nothing else. §49 is the missing transfer.

### 49.2 The law (logic/AnnexMath — pure, unit-tested)

AnnexMath.judge(Facts) decides eligibility from six live
facts, in deliberate precedence order:

1. OWN_TOWN — the town is already the annexer's.
2. LIVING_CAPITAL — the target is a capital AND its faction
   still exists in Factions. Refuses outright: the center
   question never arises (§49.5).
3. CENTER_NOT_OWNED — the annexer's faction does not own the
   claim under the town's center, read LIVE through the
   Factions hook (claimOwnerAt at the parsed center) at every
   check. The ground is the title deed; how it was taken
   (war, overclaim) is Factions' law, not this plugin's.
4. AT_CAP — the annexed town counts toward the annexer's
   town cap, computed exactly as founding computes it
   (TownMath.townCapFor over the capital tier + towns.*
   config). NO fee is charged — the war was the price.
5. PARTY_OUT — the town has an exploration party in flight
   (§49.7 call 1).

Every surface re-judges fresh — propose, confirm, Director
evaluation, approval, and annexTown itself — so no stale
deed, cap change or departing party ever carries a transfer.
Refusals are exact strings in the founding message family,
mapped per verdict at the TownManager layer.

### 49.3 The command (/town annex)

Leader-only, two-step confirm (the §48 pending pattern),
resolving the town GLOBALLY by name (the townAnywhere
resolution /town needs uses — the target is by definition
another faction's, or a dead faction's). First run judges
and quotes the terms ("Its citizens, stores and name come
with it; its mayor seat falls vacant. No fee — the war was
the price."); the confirm run re-judges and executes through
TownManager.annexTown, which re-judges a third time. Player
leaders never need a Director proposal to annex — the
command is always theirs.

### 49.4 The transfer set (TownManager.annexTown)

On a passing verdict the whole set moves, then ONE save
flushes it (a refusal at any gate changes nothing):

- TOWN RECORD: factionId → annexer; capital → false; the
  NAME is kept (renaming it is the annexer's §48 right);
  tier, center, chest refs, build plot, mandate cap and the
  §44 Faction-AI flag travel unchanged (they are Town fields
  and store values, never recomputed).
- CITIZENS: every record of the town (citizens + workers,
  live states) is reassigned to the annexer (ownerId) with
  jobs, purses and anchors untouched — nobody moves house,
  the town simply has a new sovereign. townId is rewritten
  ONLY in the capital case (§49.5).
- STORE: the town's store map (material/food/plot refs)
  moves from the old store key to the recomputed one (the
  key embeds the owning faction), its inner "owner" field
  updated to match.
- DIRECTOR BOOK: a non-capital town's own Director book
  (phase9 townDirectors) travels re-keyed, mandate intact
  (§49.7 call 8 for the capital case).
- PROJECTS: build projects pointing at the town get the
  new town id (capital case) and the new store key.
- MAYOR: the seat falls VACANT (mayorKind NONE, vacancy
  clock starts) — a foreign mayor does not keep office
  under new rule; the annexer's government refills the seat
  through the normal §36 paths. Any open election is closed
  and its votes/candidates cleared (the dissolveTown
  precedent).
- PLAYERS: the victim faction's members assigned to the
  town fall back to their own capital (MemberEntry townId
  cleared). They do NOT change faction — membership is
  Factions' law; only the town moved.
- LOGGING: TOWN_ANNEXED in the annexer's Director book,
  TOWN_LOST in the victim's book when the victim faction
  still exists, and a TOWN_ANNEXED event post — the same
  family as TOWN_FOUNDED / TOWN_RENAMED.

### 49.5 The capital rule

A LIVING faction's capital is never annexable — its town
record id IS its faction id (§36 invariant), and §49 does
not crack it. Destroy the faction first: once its faction
no longer exists in Factions, the capital is a free city,
annexable like any other town — and the transfer then mints
a NEW town id (AnnexMath.TransferPlan), demotes the record
to a regular town, and remaps every citizen whose effective
town was the old capital (blank assignment included — blank
reads as the owner's capital, and under the annexer that
would wrongly mean the ANNEXER's capital) to the new id.
AnnexMath.transferredTownId is the pure form of that remap;
the annexer's own capital is never touched, so the
invariant (a faction's capital town id = its faction id)
holds for every living faction at all times.

### 49.6 The Director annexes (Tyler's 10:44 amendment)

AnnexMath.permission(directorInitiated, hasHumanMember) is
the pure split: not Director-initiated → NONE (the leader's
command needs no permission); Director-initiated with NO
human member → AUTONOMOUS; with ANY human member →
PROPOSAL. "Human member" is the codebase's established test
— the Factions member map is non-empty (the same check the
§25.10 ratification ballot uses); NPC citizens are
NPCs-plugin records, never Factions members, and never
count. "Present" means the faction HAS humans — a proposal
NEVER auto-executes because every human is offline.

Evaluation lives ONLY in decision passes (§46 machinery —
no economy beat is reachable from annexation; the transfer
moves records only):

- PLAYER factions: TownManager.directorAnnexPass runs at
  the end of runDecisionsFor — the 16:00 pass and the
  manual runpass. Human-member factions get proposals
  filed; a player faction with no human members left is
  judged by the same pure rule and its Director acts alone.
- NPC factions: an annex-only sweep in
  directorDecisionsPass itself (runDecisionsFor stays
  player-only by its §46 contract), under the §28 module
  toggle. Pure NPC factions annex autonomously; NPC
  factions WITH human members get the proposal treatment
  of §49.7 call 7.
- The §44 capital AI switch gates the whole evaluation —
  a silenced capital silences its Director's conquests.
- At most ONE autonomous annexation per faction per pass.

PROPOSALS (human-member player factions) mirror the claim
queue (§47): DirectorEntry.annexQueue holds "townId,day"
entries (deduped by town, capped at AnnexMath.MAX_QUEUE =
5), filed with an ANNEX_PROPOSAL activity-log entry, named
in the Director briefing and the panel's annex queue
section, with hub buttons (Approve annexation / Deny
annexation) and text parity (/npc director approveannex |
denyannex, leader-only). Approval executes the HEAD entry
through annexTown after re-judging EVERY gate; denial
drops the head entry with an ANNEX_DENIED log line.

### 49.7 Judgment calls

1. PARTY_OUT binds on ORIGIN parties. The party record
   names a town only as "from-town" — a party in flight
   founds a NEW town at a site; no destination-town
   reference exists in the data model, so the design's
   "origin or destination" reduces to origin. (A party
   whose members belong to the target town IS an origin
   party of it by construction — members are picked from
   the origin town only.)
2. Human-member test = the Factions member map (§49.6) —
   chosen over isNpcFaction deliberately: the amendment's
   split is about HUMANS, and an NPC faction with human
   members (Phase 9 joiners) must not be annexed around.
3. NPC autonomous annexation rides the scheduled 16:00
   decisions pass only. The manual runpass keeps its
   existing player-factions-only contract (its outcome
   strings say so), so it never triggers an NPC annex.
4. One autonomous annexation per faction per pass — a
   pass is a second look, not a conquest spree; the cap
   re-judges after each transfer anyway.
5. Proposals do not time-expire, because the pattern they
   mirror doesn't: claimQueue entries live until approval,
   denial or undo. Annex proposals follow the same law,
   with staleness enforced at APPROVAL instead — gates
   re-judged, and a proposal whose gates no longer hold
   LAPSES (dropped, refusal reported) rather than executing
   stale or clogging the queue head forever.
6. Approval/denial act on the queue HEAD (approveclaim
   parity), not on a named town.
7. An NPC faction with human members has no DirectorEntry
   (that book serves player factions), so its Director's
   proposals ride the FactionEntry log + proposals list
   ("day|director|ANNEX|…", deduped by town) — visible, and
   executable only by a human leader's /town annex.
8. An annexed CAPITAL starts a fresh town Director book
   under its new key. The dead faction's faction-level
   Director book is NOT moved: it holds faction state
   (claim queue, donor ledger, spent ledger) that must not
   leak into the annexer's books. Non-capital town books
   travel whole (§49.4).
9. The victim's assigned players fall back to their own
   capital (§49.4) rather than being stranded pointing at
   a town their faction no longer owns (playerTownId would
   otherwise keep resolving there).
10. A pending election in the annexed town is closed at
    transfer (not left for mayorDaily to find): the seat
    must be vacant from the moment of transfer, and a
    foreign ballot must not conclude under new rule.
11. Briefing timing: proposals filed by a decisions pass
    are named in the briefing from the NEXT pass (briefings
    are built inside runPlayerDirector; filing happens
    after it, in runDecisionsFor). The Director panel's
    annex queue and the activity log show them immediately.
12. No config keys were added and no locked number moved:
    the cap is founding's cap, the fee is zero by the
    design's own word, the queue cap mirrors the claim
    queue's 5.

### 49.8 Tests and staging

617 -> **630 per variant** (+13), both trees green:
AnnexMathTest (13) — the full verdict matrix with
precedence (own-town first; living capital before the deed;
the deed before the cap; the cap before the party), the
dead-capital free city (OK on owned ground,
CENTER_NOT_OWNED without it), the Director permission
split (autonomous / proposal / none), both transfer plans
(capital remap + mayor vacating pinned for EVERY
annexation; non-capital id kept), the citizen townId remap
(blank and explicit capital assignments → new id; foreign
towns untouched; non-capital transfers never rewrite), and
the proposal queue entry round-trip.

Stage-only: jars in ~/workspace/argutus-npcs/staged-annex/
with SHA256SUMS.txt. Nothing deployed, no server restarted,
no GitHub push. pom + plugin.yml both bumped (plugin.yml
is hardcoded): 1.5.14 / 1.5.14-hybrid1, verified inside the
built jars, AnnexMath classes present in both. Build note:
the offline Maven route needs
-Dmaven.repo.local=/home/hatch/.m2/repository (this VM's
root user.home is /root, whose .m2 is sparse) plus the §48
manual target/classes clear in place of `clean`.

## 50. Director trade — deadline imports and surplus sales (NPCs 1.5.15 / 1.5.15-hybrid1, 2026-11-29, STAGED not deployed)

Tyler's order, 2026-11-29 11:40 EST: "Build both: deadline
imports + surplus sales" — followed the same morning by two
pricing amendments: 11:45 EST "Reprice §50 from real market
values", and 11:47 EST "Keep a daily backup of prices just in
case divinity market goes down ever and make sure the backup
mimics divinity craft market." (The 11:47 amendment's player
half is §51; the investment order that followed is §52 — all
three sections ship in this one 1.5.15 build.)

THE AMENDMENT THIS MAKES: §50 deliberately amends the locked
2026-11-28 rule "no material spawning (shortfalls = buy
contracts)" with a priced, deadline-gated, logged exception.
Materials may now be spawned in exactly one way: a Director
buy contract that the real market failed to fill by its
deadline is imported at a price that can never undercut the
contract it replaces, the money is burned, and the trade is
written to the Director book. Everything else about the rule
stands — shortfalls still become buy contracts first, food is
never imported, and nothing spawns for free.

### 50.1 Pre-state as found

1. Contract posting (§21 machinery, untouched): the Director
   posts ONE material buy contract per housing pass for the
   next queued project's first shortfall item —
   `directorSecureHousing`, description "Director materials
   for <template> in <faction>", reward =
   min(director.material-contract-cap 200, qty × 2.0). The
   BuildEngine's stall path posts its own: qty 64, description
   "Town project supply: <template>", reward via
   DeliveryMath.contractPrice(qty × 2.0, 1), tracked on the
   project as contractPostedFor. Food contracts post BREAD
   with description "Director food reserve for <faction>" —
   out of §50's scope by the description filter alone.
2. Contract completion moves MONEY ONLY: the deliverer's items
   are consumed, the poster receives no physical goods from
   Companies. Physical stock reaches builds through citizens
   stocking the material chests the BuildEngine consumes from.
   An import therefore lands in a chest (below), never in a
   Companies-side delivery.
3. Contract age IS exposed: Companies stamps createdAt /
   expiresAt (epoch millis) and expires contracts at 72
   wall-clock hours. §50 reads ContractInfo.createdAt through
   the hook (which also gained the contract description in
   this build) — no Director-side ledger was needed. Age is
   measured on the contract's own wall clock; the Director
   passes merely evaluate the verdict when they run.
4. Mandate gating of contract posting: player factions post
   under SECURE_HOUSING's gate (capital AI on, mandate above
   ADVISOR) with directorCanSpend's daily + action caps; NPC
   factions post under the capital-AI gate with the reserve
   floor as their whole budget law. §50's trade pass is called
   under the SAME gates at the SAME call sites, after the
   growth chain, so a contract posted this pass is age 0 and a
   project started this pass already counts in the reserve.
5. Sell rail (a) DOES NOT EXIST: a Companies contract's
   acceptor is a company or a player (acceptorCompany /
   acceptorPlayer); there is no faction-shaped accept/deliver
   path in the public rails the NPCs hook layer can reach, and
   Companies was not modified in this build. Surplus therefore
   sells ONLY to the system export (rule 3b). Reported here
   precisely, per the brief's conflict rule.

### 50.2 Deadline imports (buy side)

Evaluated in both Director passes (04:00 full cycle, 16:00
decisions pass, and the manual runpass — all funnel through
runPlayerDirector / runNpcFactionDirector) for every OPEN,
unaccepted, undelivered DELIVERY contract the faction itself
posted with one of the two Director-family descriptions,
oldest first:

1. Deadline: TradeMath.deadlineHit — remainder > 0 AND whole
   wall-clock days since createdAt ≥ director.procure-after-days
   (default 2, inclusive boundary).
2. Price: §50.4's floor rule over the §50.4 price layer.
3. Slice: TradeMath.importQuote — the largest whole-unit qty
   whose cost fits BOTH the spendable treasury and the
   per-action cap. Player Directors: spendable = min(daily
   budget remaining, treasury − reserve floor), action cap =
   the mandate actionCap, re-verified through directorCanSpend.
   NPC Directors: spendable = treasury − reserve floor, no
   action cap (their posting law). A slice of 0 leaves the
   contract standing for a later pass.
4. Landing seam: an engine contract's goods go to its own
   project's store chest (BuildEngine.storeForProject); a
   Director contract's goods go to the faction material store
   chest — the exact chests contract deliveries feed and the
   BuildEngine consumes from. Placement is capacity-limited;
   any unplaceable share is refunded per-unit.
5. Settlement order: treasury withdraw (the burn — no
   counterparty) → cancelOpenContract (so the contract can
   never also be filled; no double-buy) → escrow refund of the
   full contract reward back to the treasury (cancelOpenContract
   leaves refunds to the caller) → goods placed. A failed
   cancel refunds the burn and leaves everything untouched.
6. Partial imports cancel the contract too: the unfilled
   remainder re-enters the normal flow next pass (the housing
   step re-posts it; an engine project's contractPostedFor flag
   is cleared so its stall path can re-post). Nothing strands.
7. Bookkeeping: player Directors get an IMPORT activity entry
   (cost = the treasury part) + a briefing line — "Imported
   40× OAK_LOG at 2 ea (contract unfilled 2 days) — 80 from
   treasury"; NPC Directors get the same line in the faction
   log. spentToday rises by the import cost (player path).

### 50.3 Surplus sales (sell side)

Same passes, per town of the faction whose §44 town AI switch
is on, per item in the town's MATERIAL chest only — the food
chest is never read by this code:

1. Reserve: the §45 Town Needs report for the town —
   ItemNeed.need() is the FULL remaining bill of each queued +
   active project (not netted against stock), summed per item.
   The reserved part NEVER sells.
2. Surplus = stock − reserved − buffer, buffer =
   ceil(reserved × director.surplus-buffer-pct / 100)
   (default 25). Zero-reserved stock is all surplus; stock at
   or below reserve + buffer sells nothing.
3. Export: goods are consumed from the chest
   (BuildEngine.consume, all-or-nothing per item) and the
   treasury is deposited the sale value at §50.4's export
   price. Daily sell value per faction is capped at the daily
   budget cap on a SEPARATE sell ledger (soldToday/soldDay on
   both Director books, reset on the day index like the spent
   ledger; NPC factions use the 500 analogue — the
   DirectorEntry dailyBudgetCap default — since they carry no
   mandate cap).
4. Bookkeeping: SURPLUS_SALE activity entry + briefing line
   per town — "Sold surplus 120× COBBLESTONE from <town> —
   +28 treasury"; NPC factions log the same line.

### 50.4 Pricing — real market values (Tyler's 11:45 ruling)

"Reprice §50 from real market values." The per-item market
reference is DivinityEconomy's current price for the material.
§21 contract posting/pricing, food contracts and NeedsMath
displays are NOT repriced — §50's imports/exports only.

ACCESS ROUTE (as built): DivinityEconomy's jar is not in the
build environment and the NPCs tree takes no compile
dependency on third-party plugins, so no reflective manager
API could be verified; the seam (hook/MarketPriceHook, a
RetryableHook) reads DivinityEconomy's OWN data files
read-only: <plugins>/DivinityEconomy/materials.yml — the live
V2 (Elasticity) market table it trades from (1531 items at
the 2026-11-29 boot) — parsed tolerantly (materials under a
materials/market/items/prices section or root; PRICE /
QUANTITY / ELASTICITY / ALLOWED matched case-insensitively;
ALLOWED=false excluded), cached and re-read on mtime change.
LIVENESS is the plugin's state (present AND enabled), never
the file's: a disabled DivinityEconomy leaves frozen prices
in its data folder, and the fallback must engage exactly
then. Item names canonicalize onto Divinity's table — plain
WOOL has no entry while WHITE_WOOL does (verified
2026-11-29), so WOOL → WHITE_WOOL; everything else is the
upper-cased material name. Sample live prices verified on the
box 2026-11-29: OAK_LOG 0.74, IRON_INGOT 0.61, GLASS 0.48,
STONE_BRICKS 0.53, COBBLESTONE 0.47, WHITE_WOOL 0.53.

IMPORT unit price = max(director.import-price-mult × market,
the contract's own unit price). THE FLOOR IS DELIBERATE
(Tyler's ruling): an import must NEVER be cheaper than the
contract it replaces, or the Director would rationally
abandon the real contract market — at the verified prices,
1.5 × 0.74 = 1.11 for oak against the 2.0–2.30 contract
price, so the floor binds at the contract price for oak
today. With no market reference at all: import-price-mult ×
contract unit price (the original design).

EXPORT unit price = director.export-price-mult (0.5) ×
market; unpriced items fall back to 0.5 × the flat reference
basis (2.0/unit, the Director's §21 contract rate).

FALLBACK ORDER, per item independently: live price → latest
snapshot's shadow price (§50.5) → flat basis. One item can be
live-priced while its neighbour falls back — TradeMath takes
the reference as a nullable input and stays pure.

### 50.5 The price backup + market-mimic fallback (Tyler's 11:47 order)

"Keep a daily backup of prices just in case divinity market
goes down ever and make sure the backup mimics divinity
craft market."

1. DAILY SNAPSHOT: in the 04:00 full cycle beside
   directorDaily (day-guarded), the whole ALLOWED market
   table — PRICE, QUANTITY, ELASTICITY per material — is
   copied into NPCs' own persisted store
   (store/PriceBackupStore, price-backup.yml), day-stamped,
   rolling retention director.price-backup-days (default 7).
   Snapshot only when DivinityEconomy is reachable that cycle;
   a missed day keeps the previous snapshot and logs the miss
   to the server log — the cycle never fails over prices.
2. MIMICRY: the fallback does not serve a frozen photo. It
   keeps a SHADOW QUANTITY per item, seeded from the newest
   snapshot's QUANTITY, and quotes
   fallbackPrice = snapshotPrice × (snapshotQty / shadowQty)
   ^ elasticity (PriceMath) — Divinity's pricing model is
   "V2 (Elasticity)" per its boot log, and this anchored curve
   is that family: at shadowQty == snapshotQty the price IS
   the snapshot price, exactly. (Divinity's jar exposes no
   price formula to this layer — the access route is its data
   file — so per the amendment's own fallback clause the
   anchored curve is the spec.)
3. SHADOW MOVEMENT: while the fallback serves an item, §50's
   trades move its shadow — an import draws Q out (floor 1;
   scarcity, later prices rise), an export adds Q (glut,
   prices fall). §51's player trades move the SAME shadow
   (§51.3). The shadow persists with the store.
4. RESYNC: when DivinityEconomy returns, live prices win
   immediately (the fallback order checks live first); the
   next daily snapshot reseeds the shadow from the new
   QUANTITY wholesale, and snapshots resume.
5. The snapshot store is available to future price consumers;
   in this build §50 and §51 are its only readers. No other
   plugin or NPCs consumer was rewired to it.

### 50.6 Judgment calls

1. Deadline clock: wall-clock days on the contract's own
   createdAt (Companies' own 72h expiry is wall-clock too), not
   Director cycle counts — a contract posted at 15:00 is 2 days
   old at 15:00 two days later regardless of pass timing.
2. ACCEPTED contracts are never imported: Companies'
   cancelOpenContract is OPEN-only, and Republic law (locked)
   forbids a poster cancelling an accepted contract. An
   accepted-but-undelivered Director contract runs to delivery
   or expiry untouched.
3. The Director contract family is identified by the two
   description prefixes the two posting paths actually use
   ("Director materials for ", "Town project supply: ") plus
   poster FACTION == the faction itself. Food and citizen
   flavor contracts cannot match; player/company contracts
   are never the faction's own.
4. Items Bukkit cannot materialize (Material.matchMaterial
   null — e.g. a literal generic WOOL line) cannot be imported
   or sold; they are skipped, never substituted.
5. No new toggle: Tyler ordered the feature live. Config keys
   (director.*): procure-after-days 2, import-price-mult 1.5,
   export-price-mult 0.5, surplus-buffer-pct 25,
   price-backup-days 7.
6. Town Needs (§45) was NOT rebuilt for an import-pending
   state — an open contract reads as an open contract there,
   exactly as before.

### 50.7 Tests

630 → 683 per variant (shared with §§51–52, §52.9): TradeMath
(16 — deadline day-by-day boundary, remainder, the floor
binding at today's oak prices and not binding on a hot
market, market-absent fallback, export off market vs flat,
per-item independence, slicing under the action cap and under
spendable, surplus/buffer edges incl. zero-reserved and
all-reserved) and PriceMath (8 — anchor identity,
hand-computed import/export price movement, zero elasticity,
the shadow floor, degenerate snapshots, the live → snapshot →
null selection order, resync reseeding).

**§50 ruling record — the import markup, considered and reversed
(2026-11-29).** At 15:10 EST Tyler ordered the §50 import markup
removed for player factions ("there is a markup? why? remove it for
player factions") — player-faction Directors would have imported the
unfilled remainder at 1.0× market. At 15:11 EST he reversed himself
("well, put it back then nvm"). The amendment was never built. **§50
stands exactly as designed for everyone, player factions included:
imports at max(1.5× market, contract unit price), 2-day contract
priority, treasury-paid, money burned.** The fence's purpose, recorded
so it stays documented: the 1.5× markup is what makes a filled
contract strictly better for the treasury than an import, which is
the producers' price edge for filling Director contracts inside the
2-day window; at 1.0× the treasury would be price-indifferent and
the contract rail would compete on the head start alone.

### 50.8 HOTFIX 1.5.35 — Director materials post concrete variants, never family keys

LIVE DEFECT (found 2026-11-30): the §50 procurement poster in
`NpcManager.directorSecureHousing` posted the template bill's raw
key. Bills speak in variant-FAMILY keys where the build plan is
variant-split — CITIZEN_HOUSE bills `WOOL ×6` — but `WOOL` is not a
Material in either target API (verified against the Paper 1.21.1
and 26.3 `Material` enums: no bare `WOOL`, `BED` or `CARPET`
constants exist), so the contract was undeliverable. The
BuildEngine shortfall rail never had the defect: it posts the exact
Material of the layout entry being placed ("Town project supply: …").

THE FIX — ONE shared resolver, `logic/MaterialVariants`, used by
the Director poster before any money moves (escrow draw / treasury
withdraw happen only for a resolved plan):

- A bill key that is itself concrete (per the resolver's own
  concrete table, grounded in the two Material enums) posts as-is;
  `PRIMARY` posts as the government style's primary material.
- A FAMILY key resolves to the template's ACTUAL variant items:
  the variants counted from that template's own `Templates.layout`
  (the build plan), the bill/shortfall quantity distributed across
  them in layout proportion (largest remainder, layout order). A
  template whose own layout uses none of the family (MARKET_STALL's
  bill-only canopy wool) falls back to the family's variants pooled
  from every known template's layout — layout data still, never a
  per-template special case. One contract is posted per variant;
  the total reward splits across the lines by quantity and a failed
  line refunds exactly its own treasury/escrow shares.
- TOTALITY: a key that resolves to no concrete item posts NOTHING
  for that entry and logs SEVERE naming the template + key
  (`MaterialVariants.PostPlan.severes`, emitted via
  `plugin.getLogger().severe(...)` in the poster).

FULL TEMPLATE AUDIT (every `BuildMaterials` bill × every
government, plus every `Templates.layout` material and the
`ProjectMath` great-project stage bills; quantities are the
per-template bill counts, identical under every government —
PRIMARY resolution never produces a family key):

| Template | Bill key | Class | Concrete posting |
|---|---|---|---|
| CITIZEN_HOUSE | WOOL ×6 | FAMILY — DEFECT | WHITE_WOOL + RED_WOOL (layout 1+1, bill split 3+3) |
| HOSPITAL | WOOL ×8 | FAMILY — DEFECT | WHITE_WOOL + RED_WOOL (layout 4+4, split 4+4) |
| APARTMENT_BLOCK | WOOL ×12 | FAMILY — DEFECT | WHITE_WOOL + RED_WOOL (layout 4+4, split 6+6) |
| RULERS_SEAT | WOOL ×8 | FAMILY — DEFECT | WHITE_WOOL + RED_WOOL (layout 2+2, split 4+4) |
| HOTEL | WOOL ×16 | FAMILY — DEFECT | WHITE_WOOL + RED_WOOL (layout 6+6, split 8+8) |
| MARKET_STALL | WOOL ×4 | FAMILY — DEFECT | WHITE_WOOL + RED_WOOL (own layout: none — pooled-layout fallback, split 2+2) |
| All other billed templates (BAKERY, TACKLE_SHOP, LUMBER_YARD, SMITHY, GUARD_POST, WAREHOUSE, TAVERN, MARKET_HALL, TOWN_HALL, BARN, WORKSHOP, WATCHTOWER, LIBRARY, MONUMENT, KEEP, COURTHOUSE, TEMPLE, GRANARY, ARENA, BARRACKS, MANOR, INFRASTRUCTURE_HUB + default-bill HUT, PORT, SCHOOL, SHRINE, CATHEDRAL, PRISON, EMBASSY, JAIL, STATION, LIGHTHOUSE) | PRIMARY, OAK_LOG, GLASS, IRON_INGOT, CHEST, HAY_BLOCK, BARREL, BREWING_STAND, BOOKSHELF | concrete | post as-is (PRIMARY → the style's primary material) |
| All Templates.layout materials | primary, OAK_LOG, GLASS, OAK_PLANKS, WHITE_WOOL, RED_WOOL, TORCH, BARREL, BREWING_STAND | concrete | n/a (BuildEngine exact posting, unchanged) |
| ProjectMath stage bills (all types/stages) | COBBLESTONE, GRAVEL, TORCH, OAK_FENCE, STONE_BRICKS, IRON_BARS, GLASS, OAK_PLANKS, GOLD_INGOT, CANDLE, OAK_LOG, STONE, IRON_INGOT, LANTERN, WHEAT, QUARTZ_BLOCK, NETHERITE_INGOT | concrete | post as-is |

Family classes checked and found ABSENT from every bill/layout:
beds (`BED`), carpets (`CARPET`), panes as a family (`GLASS_PANE`
itself is concrete and unused as a bill key), terracotta
(`TERRACOTTA` is concrete; no bill uses it), concrete /
concrete-powder family keys, stained-glass family keys, and
planks/slabs/stairs family keys (`OAK_PLANKS` is concrete). Any
future bill key of those shapes resolves through the same
resolver — by layout variants where the plan uses them, pooled
layout variants otherwise, SEVERE + no post where neither exists.

Known scope note (unchanged by this hotfix): `BuildMaterials`
shortfall still keys family entries under the family key, so
variant stock already in the material chest does not net against
a family shortfall — the poster may over-order, but everything it
posts is now deliverable.

Pins (`MaterialVariantsTest`, both variants): (a) CITIZEN_HOUSE
wool posts WHITE_WOOL 3 + RED_WOOL 3, no WOOL; hospital split
matches its layout 4+4; stall pooled fallback 2+2; (b) an audit
test iterates ALL templates × ALL governments' bills and asserts
every posted item is in the resolver's concrete table with
quantities preserved, plus every layout material is concrete;
(c) an unresolvable key (`BED`, nonsense key) yields no posts and
one SEVERE line naming template + key, asserted through the
poster's PostPlan result.


**§51.7 pointer (1.5.38):** the fallback order this section prices by gains a reference tier for items Divinity never carries — see §51.7. §50's own consumers pass canonical vanilla names and are behaviourally untouched.

## 51. Backup market — player access (NPCs 1.5.15 / 1.5.15-hybrid1, 2026-11-29, STAGED not deployed)

Tyler's order, 2026-11-29 11:49 EST: "Let players tap into to
backup — if divinity is ever down."

### 51.1 The fact that forces the design

DivinityEconomy v4.0.0 IS the Vault economy provider (live
boot log: "Economy is enabled. Provider:
org.divinitycraft.divinityeconomy.economy.DivinityEconomy").
If Divinity is down, Vault has NO economy — real player
balances are unreachable. Backup trades therefore cannot
touch real money at all; they settle in a ledger (§51.4),
and the only money created at settlement is backed by items
actually sold into the shadow market.

### 51.2 Activation

Player access is OPEN only while DivinityEconomy is
unavailable — the same availability signal §50's fallback
uses (MarketPriceHook.marketLive: plugin present AND
enabled; BackupMarketMath.accessOpen). While Divinity is up,
every subcommand answers that the real market is live and
points the player at Divinity's own /market. No parallel
market competing with the real one — ever.

### 51.3 Commands and pricing

/backupmarket (alias /bmarket), player-only:
  balance — the caller's ledger balance.
  info <item> — shadow stock, buy and sell quotes.
  buy <item> <qty> — real items delivered (overflow drops at
    the player's feet); bounded by the shadow stock on hand
    and the per-trade cap (director.backup-market-max-qty,
    default 640).
  sell <item> <qty> | sell hand — real items consumed from
    the inventory; hand = the held stack type.
Only items with a snapshot entry trade. Prices are the §50
shadow quotes (PriceMath over the shared shadow book) with
Divinity's buy/sell scales applied when its config.yml
carries them (the hook searches the config depth-first for
buy-scale/sell-scale style keys); when it doesn't, both
scales are 1.0 — documented gap: the scales live in
Divinity's config comments/layout, which the file route can
only find when the keys exist under a recognizable name.
Player trades move the shadow exactly like Director trades
(buy = draw down, sell = add) — one shared shadow book for
§50 + §51.

### 51.4 The ledger and settlement

The ledger lives in the price-backup store: per-player
balances for the current OUTAGE PERIOD (the period counter
increments when a new outage's first trade opens it; a period
with unsettled balances still counts as running, so a second
dip mid-settlement merges rather than orphaning credit).
Selling credits it, buying debits it, and it can NEVER go
negative (BackupMarketMath.canDebit) — a refused buy reports
the exact shortfall. Players start each period at 0: they can
only spend what they earned selling into the backup during
that outage.

SETTLEMENT: when DivinityEconomy becomes available again,
each positive ledger balance is deposited into that player's
real Vault balance EXACTLY ONCE — the sweep
(NpcManager.settleBackupMarket, on the minute tick and on
every join) pays through the existing Vault seam's OFFLINE
deposit (Economy.depositPlayer(OfflinePlayer)), so offline
players settle without joining; a player is marked settled
only after a successful deposit, the ledger line zeroes, and
a failed deposit stays unsettled for the next sweep — never
double-paid (settled flags are per player per period; the
idempotency is unit-tested). Every settlement is logged to
the server log and the persisted trade log (a SETTLEMENT
entry). Real balances are never touched while Divinity is
down.

### 51.5 Anti-abuse

Per-player daily sell-credit cap:
director.backup-market-daily-sell-cap, default 400 — chosen
at the Director's own daily scale (its daily budget cap
default); sales slice at the cap rather than failing whole.
Per-trade quantity cap (above). No trading items with no
snapshot entry. Every trade is written to the persisted
trade log in the price-backup store (day, player, item, qty,
unit price, ledger delta, balance after; newest 500 kept).

### 51.6 Tests

BackupMarketMath (6 — activation gating, the never-negative
ledger with shortfall reporting, settlement due-once,
daily-cap slicing, buy bounded by shadow stock, scale
application) and PriceBackupStore (8 — snapshot round-trip
through the persistence encoding, empty-book load, rolling
retention, resync reseeding, shadow price movement both
directions, the full ledger lifecycle settle-exactly-once,
daily sell-credit day rollover, the bounded trade log).

### 51.7 Amendment (1.5.38, 2026-12-06, Tyler's orders) — modded items trade on the backup

Tyler's orders, 2026-12-06: "allow the market to work with modded items, just make it roll it into argutus market backup" / "keep it realistic until the market keeps up" / "the modded sells to the backup all the time since divinity isnt using modded items" / future-proofing as a hard requirement. Until this amendment the backup market could not see a modded item at all: prices came only from the §50 snapshot of DivinityEconomy's book (whose table is vanilla materials), and item resolution assumed a vanilla Material enum name — a modded item failed twice over, no price and no resolution.

**Identity (registry keys).** The backup-market path (commands, hub, store reads) now keys items by REGISTRY KEY via `logic/ItemKeys`: a reference carrying a namespace is a registry key, lower-cased; a reference in the minecraft namespace — or with none — bridges to the existing canonical name form, so on a vanilla server every key, snapshot entry, shadow line and trade-log line is byte-identical to before. Material resolution rides `Material.matchMaterial(key)` (namespaced ids resolve on the hybrid platform; the hub keeps its PAPER icon fallback), and sell-by-hand takes the key from the held material's own registry key. The codebase had no prior modded-item handling to mirror — this is its first, and it is deliberately small.

**NAMESPACE-AGNOSTIC GUARANTEE (hard requirement).** No mod, namespace, or item id is named anywhere in this implementation; the only namespace the code knows is "minecraft", and only to bridge it onto the vanilla form. ANY item whose registry key is not minecraft:* resolves and prices through the same fallback chain automatically — a mod added next month works the day it is installed, with zero code or config changes: its items start at the scrap default until traded or hand-priced. `PriceBackupStoreTest.futureNamespaceResolvesAndPricesEndToEnd` proves it with a fictional namespace (`somefuturemod:widget`) that exists nowhere in code or config.

**Price basis (the reference book).** The price backup gains a fourth book beside snapshots, shadow and ledger: a REFERENCE BOOK for non-Divinity items. The §50 fallback order becomes live price → snapshot shadow → reference quote → the caller's flat basis (`PriceMath.selectReference` gains the third tier; vanilla items never carry a reference quote, so their order is unchanged, and §50's own consumers — which pass canonical vanilla names — are untouched). The basis is config: `price-backup.reference-prices` (registry key → price) with `price-backup.default-reference-price` for anything unlisted; the manager injects it into the store at load and on the daily snapshot pass, and the store persists it with the rest of the book. CALIBRATION (Tyler: "keep it realistic until the market keeps up"): the default is a conservative SCRAP value — **1.0 per item, deliberately ungenerous** — so unpriced modded junk cannot print money into the backup ledger (and bulk selling still runs into the §51 daily sell cap). Listed items use their table price. From either start, the existing shadow/mimic machinery does the realism work: each reference item carries its own shadow quantity (seeded at 100, elasticity 0.5) and quotes through the same anchored curve as snapshot items, so as an item actually trades its effective price moves with the book — the scrap default is a floor to start from, not a permanent price. Buys are bounded by the reference shadow on hand, exactly like snapshot stock.

**Access (per item class).** The §51 outage-only gate now binds per item class (`BackupMarketMath.accessOpen(marketLive, moddedItem)`): VANILLA items keep the existing rule exactly — backup only while Divinity is down, no parallel market, ever. MODDED items are tradeable through the backup path AT ALL TIMES, in Tyler's words because "divinity isnt using modded items" — the backup is their only market, so no parallel-market conflict exists. Settlement follows the mode: while Divinity is UP, modded trades settle in real Vault money through the normal economy rails (buy = withdraw, sell = deposit, either failing moves nothing — a failed sell deposit hands the items straight back); while Divinity is DOWN, they ride the §51 outage ledger under its existing never-negative / settle-once rules. Ledger rules, daily caps, and Divinity's buy/sell scales apply identically in both modes, and every trade lands in the same persisted trade log. The distinction is invisible to the player beyond availability: during normal operation the backup market (hub board and tab completion alike) shows modded items only; during an outage it shows everything. DivinityEconomy itself, the live-market path, and snapshot items' pricing are not touched.

### 51.8 Stand-down switch (1.5.43, 2026-12-06) — the market moves to Argutus Market

**DESCENT (read before merging anything):** 1.5.43 descends from the LIVE line — 1.5.40 (`gord/industry-sites` @ 9388c74) — and from nothing else. The husk-workers line (1.5.41/1.5.42, `gord/husk-workers`, its own worktree) is a SIBLING branch, not an ancestor: this build contains no husk code, and the husk line contains no stand-down. The two lines merge, if ever, as branches — neither is built on the other.

**Why.** Argutus Market (the standalone plugin) is live in mirror mode on both servers. The switchover — Argutus Market's trading ON, this built-in market standing down — needs a clean off-switch that §51 never had (its config carried caps only). Two live modded-item markets with separate books is the one configuration never wanted; this switch is what makes the flip a config change instead of surgery.

**The switch.** Config `backup-market.enabled`, default **true** — a fresh install behaves exactly as §51/§51.7 always have. The verdict is pure arithmetic: `BackupMarketMath.accessOpen(featureEnabled, marketLive, moddedItem)` = enabled AND the §51.7 per-class verdict, pinned by tests both ways (disabled closes every class in every mode; enabled reproduces the old verdict bit for bit).

**What stands down (enabled = false).** The whole player-facing trade surface, gated at the choke points rather than at any one door: `BackupMarketCommands.gateError` refuses (so the hub panel never opens and the text door refuses before dispatch), `itemGateError` refuses quotes, and `buy`/`sell` themselves refuse as their first act — the GUI doors (`guiBuy`/`guiSell`/`guiSellHand`, hub buttons, chat-prompt quantities) all execute through those two methods, so no path trades around the gate. Every refusal is the one text, `BackupMarketCommands.CLOSED_MESSAGE`: "The backup market is closed — the market has moved to Argutus Market." No refused path mutates anything: no ledger credit/debit, no shadow movement, no sold-today, no trade-log entry, no Vault movement. Tab completion stops offering tradeable keys.

**What does NOT stand down.** (1) Recorded §51 ledger balances: they stay in the price-backup store, stay readable — `/backupmarket balance` answers with the ledger balance, worded as recorded credit on the books — and `NpcManager.settleBackupMarket` still settles them into Vault exactly once when DivinityEconomy is available; settlement is the paying-out of old trades, not a new one. (2) The §50 price book and its daily snapshots keep maintaining — internal data with no player surface. (3) Everything else in the plugin (wages, companies, the Director, §50's own consumers) is untouched: the Director's trade pass prices from the §50 layer and is not a §51 player trade, and never consults this switch. The store itself is flag-blind by design — the switch lives only in the math verdict and the command layer — so the book and the ledger are structurally beyond its reach.

### 51.9 Maintained-file fallback (1.5.44, 2026-12-06) — NPC prices survive Divinity's removal

**DESCENT:** 1.5.44 descends from the LIVE line — 1.5.43 (`gord/industry-sites` @ f968942) — and from nothing else. The husk-workers line remains a sibling branch; this build contains no husk code.

**The problem.** §50's liveness doctrine (MarketPriceHook) is the PLUGIN's state: `marketLive()` = DivinityEconomy present AND enabled, deliberately — a disabled Divinity leaves frozen files behind, and the fallback must engage exactly then. But the ArgutusMarket 0.3.0 standalone migration removes the plugin outright. On that day the hook would serve nothing and every NPC-internal price would freeze onto the last §50 snapshot book — the Divinity removal would NOT be zero-effect for NPCs, however clean it was for players. Meanwhile ArgutusMarket standalone maintains a Divinity-format export (materials.yml + enchants.yml, real prices) on its snapshot cadence — and on Tyler's servers the export path IS the DivinityEconomy folder, so the very file this hook already reads stays live-maintained after Divinity's jar leaves.

**The change — a three-state source machine in MarketPriceHook, nothing else.** The hook now resolves a table source on every read: **divinity** (plugin present AND enabled — today's path, bit for bit), **maintained-file** (plugin ABSENT and materials.yml's mtime within `market-price.maintained-file-fresh-minutes`, default **10**), or **none** (everything else). `marketLive()` = source ≠ none, so every existing consumer follows without a single call-site change: `priceFor`/`entries()` serve the maintained table exactly as the Divinity-live table, the §50 daily snapshot pass keeps recording from it (NPC prices keep MOVING), the §51 access verdict sees a live market (the backup market stays stood down where it should), and recorded-ledger settlement can proceed against the live economy. Transitions log once per change at INFO: "market table source: divinity / maintained-file / none".

**The distinction that carries the design: ABSENT ≠ DISABLED.** A present-but-disabled plugin NEVER qualifies for the fallback — its frozen file must not come back to life; that is the §50 doctrine and it is preserved exactly. Only outright removal opens the fallback, and only while a maintainer keeps the file fresh: if Argutus (or anything else) stops writing, the file goes stale within the window and the hook reverts to serving nothing — §50's frozen book and reference basis, the pre-1.5.44 behaviour in every particular. Freshness is judged on mtime against an injected clock; an mtime in the future (clock skew) reads as fresh rather than killing the table.

**Migration role.** This is the NPCs half of the zero-effect Divinity removal: ArgutusMarket 0.3.0's export keeps the file fresh, 1.5.44 teaches the hook to trust it, and the migration train (import → takeover → jar out) never leaves NPC pricing on a frozen book for longer than one freshness window. No config is required beyond the shipped default; no other hook (DivinityTradeHook included) is touched.

### 51.10 Identity reconciliation — one record, one body (1.5.45, 2026-12-06)

**DESCENT:** 1.5.45 descends from the LIVE line — 1.5.44 (`gord/industry-sites` @ 156209e) — and from nothing else. The husk-workers line remains a sibling branch; this build contains no husk code.

**The bug (two town brawls, 2026-12-06 13:37 and 20:26 EST).** One record could hold two bodies at once, and the duplicates fought the town. Three cooperating defects, all in NpcManager's entity model: (1) `entityToRecord` is a LOADED-entity index — it only ever contains bodies that are loaded right now and linked — but `spawn()`'s guard and `onChunkLoad`'s respawn pass treated "no map entry" as "no body exists": a record whose body stood in an unloaded chunk away from its anchor got a second body minted when the anchor chunk loaded, after which the map happily held both and each died/turned independently (the double memorials 1.5.39 stopped from double-SETTLING, without stopping the double body). (2) A villager→zombie transform replaces the entity under a NEW UUID, so a body turned before §77's immunity (1.5.38) could be left with no working linkage: §77's transform/sun checks keyed only to the entity map and the PDC stamp, and a zombie whose only surviving identity was its custom NAME was invisible to both — not sun-shielded, not curable by linkage, free to attack the town on every chunk load while the record lived in another body. (3) The §77 cure itself, run on a record with a living body plus a turned duplicate, unlinked ALL bodies and respawned — minting yet another body and orphaning the living one.

**Identity is three roads.** A body carries a record's identity by the entity map, by the PDC stamp, by the record's stored entity ref (the UUID roads), or by its display name (the name road: colour-stripped, the head before the " — " separator of the plugin's own display format must be the record's name or name + title — the separator is required, so a plain name-tagged vanilla mob is never claimed). The verdicts are pure (`logic/BodyReconcileMath`): given a record's loaded bodies in preference order (UUID-linked first, villagers before zombies, then UUID order), exactly one body survives — the healthy villager. Every other body is removed with `Entity.remove()`: NO death semantics — no memorial, no estate waterfall, no drops, no NPC_EVENT died line; one INFO log line per removal (record, entity type/UUID, reason `duplicate` | `orphan-zombie`).

**The sweep.** Reconciliation runs at enable, on chunk load (for every record the chunk touches — a body in it, or their anchor in it — before the respawn pass judges anyone missing), and on the minute beat (guarded so a sweep failure never takes the daily cycle down). A record whose ONLY body is a zombie villager is AUTO-CURED: the zombie is removed and the villager respawned at the record's anchor with profession/role from the record, state ACTIVE — §77's cure applied retroactively to pre-§77 orphans. Auto-cure respawns only for ACTIVE / UNPAID_WARNING records; for any other living state the turned body is still removed, and the ordinary missing-body roads re-body the record under its own state's rules. A DEAD record's bodies are duplicate residue: all removed silently, the death and memorial stand — the sweep never resurrects; §77's cure remains the deliberate road back. QUIT / DISABLED records are untouched.

**The locks around it.** `spawn()` itself is hardened: before minting, it identity-scans the anchor's loaded world on every road, and any matching body — villager or zombie, linked or name-only — blocks the spawn and hands the record to reconciliation instead (the auto-cure's own respawn re-enters with no body standing and proceeds). §77's transform-cancel and sun-shield checks now judge linkage on all three roads, and a name-road match re-links the entity into the map on the spot (self-healing linkage). `/npc cure <name>` gathers the record's whole body set first: living body + turned body = orphan removal only (the living body is never unlinked, nobody respawns); otherwise the ordinary §77 road, now removing every turned body, not just the first found. The sweep is idempotent — a second run over a reconciled world removes nothing. Stated limit, unchanged from §77: a body in an UNLOADED chunk is invisible to every road until the chunk loads; the sweep judges loaded bodies only, which is exactly where duplicates do their damage.

### 51.11 Curve-integrated settlement — the backup market's own mint fix (1.5.48, 2026-12-08)

Tyler's order, 2026-12-08: "fix the npcs too" — Argutus Market's §M23 fix (0.4.3) applied to this plugin's OWN §51 backup market, which the Market build explicitly did not cover.

**The bug.** §51 buy/sell settled the whole quantity at the PRE-TRADE mimic quote (`qty × playerBuyUnit/playerSellUnit` at the quote taken before the trade) and moved the shadow only after payment. Sell a large stack (paid full price, then the price drops) → buy it back at the dropped quote (then the price rises) → the round trip ends with the same items plus minted money, repeatable. Hook scales ship 1.0/1.0, so nothing absorbed it. The audited numbers, re-demonstrated against the pre-fix code before the fix: on the snapshot book (price 10, qty 100, e=0.5) an uncapped 640-unit round trip minted **+4,047.31** from nothing; under the §51 daily sell cap (400) the same book minted **+61.94/day** per player in ledger credit (which `settleBackupMarket` later deposits into REAL Vault balances); on the reference book (basis 1.0, seed qty 100, e=0.5) with Divinity LIVE — the §51.7 leg, settling in real Vault money, no outage needed — the capped round trip minted **+221.11/day** per player.

**The fix — settlement math only.** A trade of n units now settles for the integral of the item's own anchored curve over the shadow travel the trade causes: ∫ anchorPrice × (anchorQty/q)^elasticity dq from the current shadow to the post-trade shadow (`PriceMath.integratedTotal` — log form at e=1; flat at e=0 or degenerate anchors, mirroring `mimicPrice`; SHADOW_FLOOR clamping mirroring Market's §M23 implementation). Each successive unit settles at the price the units before it pushed the curve to; after the trade the shadow lands exactly where it always landed. The curve, its anchors, its elasticity, the shadow's movement, the §51 cap's value/scope/slicing — ALL unchanged; only settlement math changed. Buys and sells are symmetric.

**The seams.** `PriceBackupStore.curve(key)` returns the identical anchors `mimicPrice` evaluates — snapshot entry + current shadow for vanilla keys; reference basis + `REFERENCE_SEED_QTY` + `REFERENCE_ELASTICITY` + reference shadow for modded keys — null exactly when `mimicPrice(key)` is null. `PriceBackupStore.buyTotal(key, qty, buyScale)` / `sellTotal(key, qty, sellScale)` are the production settlement path: shadowTo via `PriceMath.shadowAfterImport/shadowAfterExport` from the curve's current shadow, total = the integral × the hook's scale. `BackupMarketCommands.buy` replaces the flat cost with `buyTotal` (quantity bounding unchanged — `buyQtyBounded` vs shadow stock, maxQty config); affordability (Vault withdraw / ledgerDebit) and the trade log use the integrated cost, and the log's unitPrice becomes the settled average (cost / qty). `BackupMarketCommands.sell` keeps its cap slicing BYTE-IDENTICAL — qty is still sliced by `BackupMarketMath.sellQtyUnderCap(qty, flatUnit, headroom)` on the flat `playerSellUnit` quote exactly as before — then credit = `sellTotal(...)`, which lands ≤ the flat estimate, so the cap still binds as a maximum; `addSoldToday` is fed the SETTLED credit and the log's unitPrice is the settled average. Messages keep their shape. The §51.7 Vault leg (modded items while Divinity is live) rides these same two methods — it is covered by construction, not by a second fix. `info()` display quotes stay the flat marginal quotes (display, not settlement), and `playerBuyUnit/playerSellUnit` stay — still used by display + cap slicing.

**Conservation (BackupMintFixConservationTest, both trees; tolerance 1e-6 declared in the test).** The audited worked example is dead: sell 640 at the snapshot book settles for **3,440.588…** (the integral), the buyback costs exactly the same, net **0**. Sell→buy and buy→sell round trips net exactly 0 at scales 1.0 across quantities (incl. 40/400/640) on BOTH the snapshot book and the reference/modded book, driven through the production helpers + the store's shadowImport/shadowExport. All three pre-fix mint scenarios re-run post-fix net ≤ 0 (exactly 0 — cap slicing applied via `sellQtyUnderCap` exactly as the command does). A sliced sale settles UNDER the cap and the sold-today counter is fed the settled credit. Under sellScale 0.9 the round-trip loss equals the spread on the sell leg. A full-stock buy then capped sell-back nets ≤ 0 (the shadow-floor interaction: at the floored shadow the flat quote is 100/unit, so the cap slices the sell-back to 4 units). The integral itself is checked analytically, against a Simpson's-rule numeric probe, and on the audit interval [100,740] reproducing 3,440.588204.

**Out of scope, adjudicated before this build and not relitigated.** The Director §50 deadline imports (treasury BURN at a floor-ruled unit — money destroyed, no counterparty, cannot mint); §50 surplus export and §56 industry DOWN-leg (one-directional conversions of real produced/chest goods into faction treasuries at Tyler-ruled administered formulas with their own caps/guardrails; no buyback door, no round trip). `settleBackupMarket` (pays recorded balances once) is not a trade — untouched.

## 52. Player property & development investment (NPCs 1.5.15 / 1.5.15-hybrid1, 2026-11-29, STAGED not deployed)

Tyler's orders, 2026-11-29: 11:55 EST "Allow players to buy
homes and invest in the development of them and other
industry"; 11:56 EST "Buy them from npcs too if they want to
sell"; and his tap folding §52 into the current build. The
numbers below are the approved build defaults, all config.

### 52.1 Home units

A completed CITIZEN_HOUSE or HUT project = home UNITS, one
per bed the project adds per bedCapacityOf (CITIZEN_HOUSE +2,
HUT +2). The registry lives in the town/project data family
(TownStore lists, PropertyData shapes, absent-safe):
unit = {projectId, unitIndex, townId, ownerType:
TOWN|CITIZEN|PLAYER, ownerId, tenantCitizenId, listedPrice?}.
Units are created at the completion seam
(BuildEngine.completeProject) and backfilled on first load
for pre-existing completed houses: TOWN-owned, tenants
matched from citizens' bedRefs where possible. OWNERSHIP
GRANT: a unit whose tenant citizen was assigned by the
Director (the bed-assignment seam in hireCitizenForFaction)
becomes CITIZEN-owned by that tenant on assignment;
unassigned units stay TOWN-owned. Backfilled tenants do NOT
auto-grant — they are town-owned until assigned. Tenancy
NEVER changes on sale (no eviction in v1); bed capacity math
is untouched by everything in this section.

### 52.2 Sales and appraisal

APPRAISAL = the project's material bill priced through the
§50 price layer (live → snapshot shadow → flat, per item),
divided by the project's units (PropertyMath.appraisal) —
the same for town and citizen units before the citizen
premium. The housing board is a chest GUI (gui/HousingBoard,
BOTH-CONTROLS RULE: GUI primary) with full text parity:
/property list|board|buy|sell|buyback|info|mine.

1. TOWN units list at appraisal (refreshed at the daily
   property pass).
2. CITIZEN units list when the citizen is a WILLING SELLER,
   evaluated at the daily cycle: purse <
   director.citizen-sell-purse-threshold (default 20) OR
   (town has spare bed capacity AND the seeded daily roll <
   director.citizen-sell-chance, default 0.05) → listed at
   appraisal × director.citizen-sell-premium (default 1.25).
   Listings clear when the condition lapses.
3. PLAYER units list only at the owner's self-set price
   (/property sell <unit> <price>; the board's plain click
   lists at appraisal, shift-click takes the buyback).
4. Buy flow (Vault): town unit → faction treasury deposit;
   citizen unit → citizen purse; player unit → the seller's
   Vault balance (offline deposit). Atomic: the payee is
   resolved first, payment failure = no transfer, settlement
   failure = full refund. Purchase sets the buyer's bed spawn
   at the unit location (Player.setBedSpawnLocation); selling
   a unit that is your spawn point clears it (when the seller
   is online to clear it).
5. Town buyback: any player unit at appraisal × 0.8, treasury
   pays — refused cleanly when the treasury cannot cover it;
   no negative treasury, ever.

### 52.3 Rent — the deliberate change to free town housing

Tyler's order changes the free-town-housing status quo, and
it is documented as deliberate: an occupied unit's tenant
citizen pays director.rent-per-day (default 2) from their
purse at the daily cycle, capped at what the purse holds —
partial payment, no debt, no eviction engine in v1. Flow by
owner: PLAYER-owned → the owning player (Vault offline
deposit; while no economy is live the rent is NOT collected
at all — never into limbo, the day is rent-free for those
units). TOWN-owned → the project's ASSET POOL (§52.4).
CITIZEN-owned with tenant == owner → no rent. CITIZEN-owned
with tenant ≠ owner → the citizen owner's purse.

### 52.4 Investment

1. TARGETS: every QUEUED project (houses + industry
   templates; INSTITUTIONS EXCLUDED in v1 — SCHOOL, PRISON,
   JAIL, TEMPLE, SHRINE, CATHEDRAL, PORT, WAREHOUSE, MARKET,
   DOCK carry no revenue line) carries a funding target = its
   remaining material bill priced via §50's layer. /invest
   <town> <project> <amount> also accepts a project already
   ACTIVE in that town (its contracts still draw escrow).
2. ESCROW: contributions leave the player (Vault) into a
   persisted per-project escrow (town + template keyed;
   balance vs gross-total tracked separately — draws touch
   only the balance). Escrow spends FIRST: both contract
   seams (the Director's housing contract and the BuildEngine
   stall contract) draw the escrow before any treasury
   withdrawal, gates judge only the treasury remainder, and a
   failed post refunds the draw exactly like the treasury
   refund path. No faucet, no double-spend (unit-tested).
3. QUEUE PRIORITY: at both project-start seams
   (checkAutoStart + checkAutoStartScoped), projects are
   ordered by escrow coverage of their bill before selection —
   an ordering wrapper (stable sort) over TownPlanner's queue;
   the planner's own logic is untouched.
4. POSITIONS: on project completion (formed at the next
   property pass, targets §50-priced), each contributor holds
   {playerId, projectId, townId, principal, totalReturned,
   retired}: fundedFraction = totalEscrow / target;
   incomeShareTotal = min(fundedFraction,
   director.invest-max-share, default 0.49); a contributor's
   share = incomeShareTotal × (their contribution /
   totalEscrow).
5. ASSET INCOME — HOUSES: the rent pool from the project's
   TOWN-owned units splits incomeShareTotal to positions
   pro-rata (each payout capped at the ROI line), remainder
   to the treasury. INDUSTRY DIVIDENDS ARE BLOCKED in v1:
   there is NO attributable industry revenue seam in the
   daily cycle — companies and citizens move money, but no
   code path attributes income to a town's industry BUILDING
   (searched: NpcManager / BuildEngine / TownManager daily
   machinery carries no revenue, dividend or profit line for
   an industry asset). Industry escrow, queue priority and
   position formation all work; industry positions simply
   have no income line to draw from until such a seam exists.
   Nothing was invented to fill the gap.
6. RETIREMENT: a position retires when totalReturned reaches
   director.invest-roi-cap-mult (default 1.5) × principal;
   the final payment is capped at the line; retired positions
   are removed from the active set and logged. Positions are
   visible via /invest info and the board's text parity.

### 52.5 Town events

ANNEXATION (§49): the annex seam remaps units, escrows and
positions to the town's new id/faction with everything else
(PropertyData.remapTown — an annexed capital's new id and a
plain annexation's faction change both covered, unit-tested).
DISSOLUTION (the dissolveTown seam + a daily sweep that
retries whatever the seam could not pay): escrows refund
pro-rata from the unspent balance; positions in completed
assets are voided with a refund of unreturned principal as
far as the dissolving treasury covers, pro-rata, then
removed; the town's units leave the registry. TOWN RISK is
disclosed where players commit money: the /invest
confirmation states it in one line — investments carry town
risk; escrow refunds are pro-rata and position principal is
only as safe as the town treasury.

### 52.6 Judgment calls

1. Ownership grant fires only at the live bed-assignment seam
   (new Director assignments after §52), not retroactively
   over backfilled tenants — the brief's backfill sentence
   ("town-owned until assigned") reads exactly that way, and
   it keeps a durable town-owned rental stock (the §52.4
   asset pool's income) in play.
2. Position formation is priced at the daily property pass,
   not inside BuildEngine.completeProject — so the target
   snapshot uses the §50 price layer (which lives in
   NpcManager) rather than a second flat-priced basis inside
   the engine. Units still mint at the completion seam itself.
   The queue-priority wrapper, which must run inside the
   engine, compares coverage on the flat-priced bill — one
   consistent basis within each sort; displayed targets use
   the §50 layer.
3. The Director's housing-contract escrow draw keys on the
   capital escrow (townId ""), matching where that contract's
   project will start; the engine's stall contract keys on
   the project's own town stamp.
4. Rent to player owners while Vault has no live economy is
   skipped, not accrued — consistent with §51's rule that
   real balances are untouchable while Divinity is down, and
   with v1's no-debt rule.
5. New config keys (director.*): citizen-sell-purse-threshold
   20, citizen-sell-premium 1.25, citizen-sell-chance 0.05
   (the brief's "small daily chance", made explicit),
   rent-per-day 2, invest-max-share 0.49, invest-roi-cap-mult
   1.5. No locked number elsewhere moved.

### 52.7 Tests

PropertyMath (10 — unit counts per bedCapacityOf, appraisal
from a priced bill, the willing-seller threshold boundary
(strict) and chance arm, the deterministic seeded roll,
escrow draw bounds, share math under the 49% cap, rent
payouts capped at the ROI line, the retirement boundary,
rent capped at the purse, pro-rata splits) and PropertyData
(5 — idempotent unit creation, escrow draw/refund/no-double-
spend accounting, position formation, the annexation remap
of all three books, dissolution refunds pro-rata with a
second dissolve paying nothing).

### 52.8 Build totals (§§50–52 together)

630 → **683 per variant** (+53), both trees green. Stage-only:
jars in ~/workspace/argutus-npcs/staged-trade/ with
SHA256SUMS.txt. Nothing deployed, no server restarted, no
GitHub push. pom + plugin.yml both bumped (plugin.yml is
hardcoded): 1.5.15 / 1.5.15-hybrid1, verified inside the
built jars. Files changed per tree are listed in the staging
report. Build note: the offline Maven route of §§48–49
(-Dmaven.repo.local=/home/hatch/.m2/repository, manual
target/classes clear instead of `clean`).

## 53. Government rent policy (NPCs 1.5.16 / 1.5.16-hybrid1, 2026-11-29, STAGED not deployed)

Tyler's order, 2026-11-29 12:12 EST: "so will players be able
to charge rent? yes please — based on gov design". §52 shipped
rent as a flat director.rent-per-day (2) automatically paid by
tenants; §53 amends ONLY the rent: it becomes OWNER-SET under a
per-government landlord policy keyed on the TOWN's government
(the unit's faction's government id, lowercase as the code
carries it). Everything else in §52 stands.

### 53.1 The policy table (the design record)

New config family director.rent-policy.<gov-id>.mode|cap|
tax-percent, plus director.rent-eviction-cycles (3) and
director.rent-formula-rate (0.02). Defaults are EXACTLY
Tyler's table; every value is config-driven (RentPolicyMath.
defaultPolicy is the fallback the config overrides key-by-key,
never a second law):

  republic:    FREE, sanity cap 10, tax 0
  fascist:     CAPPED 4, tax 0
  monarchy:    CAPPED 4, tax 25 (crown tax → town treasury)
  theocracy:   CAPPED 2, tax 0
  collective:  SOCIALIZED — owner cannot set; effective rent
               fixed 1, 100% to the town asset pool route
               (the owner receives 0)
  oligarchy:   FREE cap 10, tax 10 (→ treasury)
  anarchist:   UNENFORCEABLE — effective rent 0, nothing is
               ever collected (ownership still trades; the
               rent command and the board say so honestly)
  warband:     CAPPED 6, tax 0
  junta:       CAPPED 3, tax 0
  feudal:      CAPPED 4, tax 25 (liege tax → faction treasury)
  technocracy: FORMULA — owner cannot set; effective rent =
               max(1, round(appraisal × 0.02)) recomputed
               from the unit's current appraisal each cycle

Unknown government ids fall back to §52 behaviour (owner-set
or the flat default, uncapped, untaxed).

### 53.2 Setting rent

The unit record gains rentPerDay (nullable = unset; unset →
the §52 flat default, itself clamped by the cap). Owners set
it via /property rent <unit> <amount|default> and the
HousingBoard GUI (BOTH-CONTROLS parity: a right-click on your
own unit cycles the policy ladder unset → cap → half cap → 1
→ 0 → unset, RentPolicyMath.nextRentStep; the text door names
any amount). Only PLAYER owners set rent through these doors:
citizen landlords ride the policy default (no actor speaks
for them in v1), and town units rent to the pool at the
resolved policy rent. Setting above the cap clamps and tells
the owner the cap and why, naming the government; in
SOCIALIZED / FORMULA / UNENFORCEABLE towns the command
explains the regime instead of accepting a number. /property
info and /property mine show the effective rent and whether
it is owner-set or the default.

### 53.3 Collection

At the §52 daily rent beat, each occupied unit resolves its
effective rent through RentPolicyMath.effectiveRent (owner-set
?? default, clamped; regime overrides per 53.1) under its own
town's policy, and the tenant pays min(effective, purse) as
before — partial payment, no debt. The policy TAX is skimmed
from PLAYER-landlord receipts to the town treasury
(RentPolicyMath.split: tax rounded to cents, owner keeps the
rest, money conserved exactly). CITIZEN landlords are exempt
in v1 (judgment call: citizens' purses are the wage economy's
small change, and no tax machinery reads them anywhere else).
The §52 asset-pool route for TOWN-owned units is unchanged
and never taxed — its remainder already lands in the
treasury. SOCIALIZED rent routes to the pool whatever the
owner type is (a player landlord in a collective town
receives 0, per the table). A failed owner deposit refunds
the tenant in full (no tax skimmed); a failed tax deposit
returns the skim to the tenant's purse — nothing is invented
or burned on a rail failure. While no Vault economy is live,
player-landlord rent is not collected at all (§52's rule) and
misses do not accrue — the rail is down, not the tenant.

### 53.4 Non-payment teeth

Consecutive zero-payment cycles are counted per tenancy
(persisted on the unit as rentMissCycles; any payment resets
the count; cycles where nothing is owed — anarchist regime,
owner-set 0 — never count). At director.rent-eviction-cycles
(3) consecutive zeros, the Director REHOMES the tenant into a
free TOWN-owned unit in the same town when one exists: the
tenancy moves, the vacated unit's tenant clears, both
counters restart, and the move is logged to the Director book
(player factions) / faction book (NPC factions) as REHOMED.
If no town unit is free, nothing happens — no homelessness
cascade. Judgment call: rehoming is TENANCY ONLY and never
passes through the §52 ownership-grant seam — the town does
not gift a house for non-payment, and the rehomed tenant
keeps paying rent (to the pool) in public housing. The
citizen's bedRef is a town-level anchor and does not change
inside their own town, so bed-capacity math is untouched.

### 53.5 Tests

RentPolicyMath (15): Tyler's table verbatim for all eleven
governments; case-insensitive ids + the unknown fallback;
owner-settability by regime; FREE under the sanity cap;
CAPPED clamping (incl. a default above the cap); the
unset-default path; SOCIALIZED fixed at 1 whatever the owner
says; UNENFORCEABLE 0; FORMULA at several appraisals (floor
at 1, rounding, rate from config, owner-set ignored);
clampForSetting; tax splits (player-only, citizen-exempt,
partial payments) with cent-exact conservation; the miss
counter (consecutive zeros only, payment resets); the
eviction boundary (2 < 3 ≤ 3, threshold ≤ 0 disables); the
GUI ladder incl. duplicate-step collapse at small caps.

## 54. VICEROY outright claim purchases (NPCs 1.5.16 / 1.5.16-hybrid1, 2026-11-29, STAGED not deployed)

Tyler's ruling, 2026-11-29 12:12 EST, his tap on the
long-open claims question: "Make VICEROY buy claims outright".

PRE-STATE: the Director's GrowthLoop playbook step QUEUE_CLAIM
is player-factions-only and NEVER purchases — GrowthLoopMath
stated the law in its own comments ("land is the leader's
signature", "never bought (tested invariant)"): expansion
targets queue for one-click leader approval
(/npc director approveclaim), and only the leader's click (or
an NPC faction's EXPAND_TERRITORY) ever buys land for a
Director. THIS SECTION REVERSES THAT LAW FOR THE VICEROY
MANDATE ONLY — the "NEVER a purchase" rule stands for every
other mandate, and GrowthLoopMath's comments now say so. The
plan shape is unchanged: decide() still emits QUEUE_CLAIM
under the same brakes (pressing, fed, no unemployment brake,
posture GROW); §54 changes what EXECUTION does with the step.

### 54.1 The purchase

When a VICEROY-mandate player faction's Director reaches the
claim step (ClaimPurchaseMath.verdict: VICEROY → BUY, every
other mandate → QUEUE), it purchases the target outright:

1. TARGET — the same target the queue would have proposed:
   FactionsHook.nextExpansionLocation, the existing selection
   logic. No second expansion strategy exists.
2. GATES, in the hand-claim order — ClaimVeto → ownership →
   claim cap. The veto is read FIRST through Factions' public
   activeClaimVeto (the claimer player is the faction's
   leader: the Director acts for the faction, and a charter
   the leader personally holds reads as the holder claiming
   its own find, exactly as the leader's hand claim would).
   Ownership and cap bind inside claimForFaction's claimGate,
   the cap being Factions' own claimLimit — the same rails a
   hand claim and a leader-approved claim ride.
3. PRICE — Factions' TIERED claim cost (25/40/50 by current
   claim count at the defaults), read LIVE from Factions' own
   config through the hook (land.claim-cost-tier1/2/3, with
   land.claim-cost as the tier-3 fallback default — the exact
   reads FactionManager.claimChunk makes), plus Factions'
   founding exemption (holding 0 chunks → free).
   ClaimPurchaseMath mirrors ClaimCost's tier boundaries
   (10/20) and exemption — structure, not prices: there is no
   second price table, and a Factions price retune flows
   through untouched. If the cost cannot be read, the Director
   does NOT guess: the purchase is skipped with a PAUSED book
   line naming the reason.
4. SPEND LAW — §50's mandate gating exactly: the Director
   budget caps (action cap + daily cap, directorCanSpend /
   FactionDirectorMath.withinBudget) AND the reserve floor
   binding the slice (treasury − cost ≥ floor), composed in
   ClaimPurchaseMath.canAfford. Payment is a treasury
   withdrawal before the claim, refunded in full on any
   claim-gate refusal — the directorBuyClaim pattern.
5. BOOK — each purchase logs CLAIM_PURCHASED with the tiered
   cost and the resulting claim count, and charges
   entry.spentToday. Each refusal logs PAUSED with the reason
   (veto / budget caps / reserve floor / claim gate result /
   treasury refusal), like every other Director refusal.

### 54.2 Fallbacks and non-changes

A purchase refused on BUDGET or RESERVE-FLOOR grounds falls
back to the approval queue (the pre-§54 path, extracted
unchanged as queueClaimForApproval) so the expansion is not
lost — the leader's signature can still buy it. Veto and
claim-gate refusals do NOT queue: a later pass re-offers the
same target once the veto window lapses. Non-VICEROY player
factions are unchanged (queue for approval; decide() never
emitted the step for them in the first place — the verdict is
the law stated where execution happens). NPC factions are
unchanged (EXPAND_TERRITORY already buys, under the handicap
law and the flat npc-faction.claim-cost — §54 does not touch
it). The §47 auto-plot claim fallback is unchanged (its own
mandate table and carve-out). approveQueuedClaim is unchanged
— a leader approving a queued claim still pays the flat
npc-faction.claim-cost it always paid; repricing the approval
path is a separate question §54 does not reach. Claim gates
themselves (ClaimVeto, ownership, cap) are Factions law and
were not modified — §54 only reads them from the NPCs side.

### 54.3 Tests

ClaimPurchaseMath (9): the mandate verdict (VICEROY buys,
STEWARD/ADVISOR/OFF queue); tier boundaries mirroring
Factions' ClaimCost at the default prices (0–9 → 25, 10–19 →
40, 20+ → 50); the founding exemption; tier prices as inputs
(a retuned table flows through; negative reads as free); the
spend gate's three arms (action cap, daily cap with the
day's spent, reserve floor with the exact-boundary hold) and
the free-claim pass; refusal reasons naming the binding gate
in §50's order (budget before floor). Target selection is
integration (nextExpansionLocation is reused, not
re-implemented) and is covered by the existing §43 hook
tests, not re-tested here.

### 54.4 Build totals (§§53–54 together)

683 → **707 per variant** (+24: RentPolicyMath 15,
ClaimPurchaseMath 9), both trees green. Stage-only: jars in
~/workspace/argutus-npcs/staged-govrent/ with SHA256SUMS.txt.
Nothing deployed, no server restarted, no GitHub push, no
other plugin touched (ArgutusFactions was READ for its claim
law and prices — never modified). pom + plugin.yml bumped in
both trees (plugin.yml is hardcoded): 1.5.16 /
1.5.16-hybrid1, verified inside the built jars. Files changed
per tree: NEW logic/RentPolicyMath.java,
logic/ClaimPurchaseMath.java, and their tests; MODIFIED
NpcManager.java (§53 rent beat + rehoming + set-rent
transactions, §54 VICEROY purchase + queue extraction),
PropertyCommands.java (/property rent + rent display),
gui/HousingBoard.java (rent lore + right-click ladder),
hook/FactionsHook.java (ClaimVeto read + live tier-cost
read), store/PropertyData.java (rentPerDay / rentMissCycles
accessors), logic/GrowthLoopMath.java (comments recording
the §54 reversal), config.yml (+director.rent-policy.*,
rent-eviction-cycles, rent-formula-rate), pom.xml,
plugin.yml (version + /property usage).

## 55. Director decision cadence — decisions every 6 hours (NPCs 1.5.17 / 1.5.17-hybrid1, 2026-11-29, STAGED not deployed)

Tyler's ruling, 2026-11-29 12:34 EST, his tap on the
cadence question: "Decisions every 6 hours." The framing he
ratified: decisions-only passes at 10:00 / 16:00 / 22:00
Detroit, the 04:00 pass remaining the full daily cycle and
carrying the day's fourth decisions family itself — decision
latency drops from up to 12 hours to up to 6, while the
daily budget caps still bind the day as a whole (more passes
never meant more money: §55.4).

PRE-STATE (verified in code): §46 (1.5.11) ran ONE extra
decisions slot — 16:00 Detroit, watermarked by the single
date string TownStore.lastDecisionsDate, due rule
DecisionCadenceMath.secondPassDue. The 04:00 full cycle
(runDaily) and the manual trigger (/npc director runpass,
§47 amendment) framed it. The full cycle's beat list is
unchanged by this section and is not restated here; the
16:00 pass's beat list — the thing §55 generalizes — is
enumerated in §55.2.

### 55.1 The new cadence and the slot guard

Decisions-only passes now fire at the configured Detroit
hours `director.decision-pass-hours` (default [10, 16, 22]),
read through DecisionCadenceMath.decisionPassHours:
entries outside 0–23 and the full-cycle hour (4 — a slot
there would double the cycle's own decisions family) are
dropped, duplicates collapse, the list sorts ascending, and
a null/empty/all-invalid list falls back to the default —
an absent key (every pre-§55 config) means "unset", never
"no decisions passes". Each slot fires ONCE per Detroit
day under a persisted per-slot guard in TownStore
(decisionSlotsDate + decisionSlotsFired, saved in town.yml
as decision-slots-date / decision-slots-fired, absent-safe
on old saves): the scheduler tick rolls the date and clears
the fired set when the Detroit date changes, stamps a slot
only AFTER its pass body succeeds (the §39
stamp-after-success discipline — a failed pass retries on
the next tick), and still stamps the §46 lastDecisionsDate
watermark whenever any scheduled slot fires. The 04:00
full cycle is untouched: same hour rule, same beat list,
same order.

### 55.2 The beat list, as found — generalized, not reassembled

The scheduler calls the SAME directorDecisionsPass body the
16:00 slot called (now parameterised by the slot hour for
its log line). Its complete reach, as found:

1. Per PLAYER faction passing the one eligibility decision
   (player faction, Director book present, mandate not OFF,
   §28 module on — DecisionCadenceMath.passEligibility):
   a. the shared spent-ledger day check (a no-op mid-day —
      §55.4);
   b. runPlayerDirector — the Director machinery: the
      growth chain (SECURE_FOOD → SECURE_HOUSING, incl.
      BuildEngine.checkAutoStart / the §47 auto-plot →
      GROW_POPULATION → ASSIGN_JOBS → FOUND_STATE_COMPANY →
      QUEUE_CLAIM, §54's VICEROY outright purchase included
      → QUEUE_INSTITUTION) with §46 chain compression
      (≤ MAX_CHAIN_ROUNDS evaluations, no-progress exit),
      and, inside it under the capital-AI + mandate gates,
      the §50 Director trade (deadline imports + surplus
      sales);
   c. the §49 annex evaluation for the faction
      (TownManager.directorAnnexPass — proposals only where
      the faction has any human member).
2. Per NPC faction (§28 toggle only): the §49 annex sweep —
      the §49 exception, the ONLY beat NPC factions receive
      in a decisions pass. NPC Directors do not run here;
      their cadence and handicap block are untouched.
3. save().

Nothing was added to or removed from that list. What the
pass does NOT reach is the §46 contract, unchanged: wages,
pensions, food consumption, admin fees, weekly tax, aging,
births/family, away-work, the politics wave, flavor
contracts, NPC company directors, roads/routes, health &
plague, prisoners, crime, requests, festivals, caravans,
the §50 price snapshot, directorDaily (NPC Directors +
seeding), propertyDaily (§52/§53 listings, rent, rehoming,
position payouts, dissolution), dailyTowns, espionage,
projects, traditions, the mercenary cycle, citizen
investing. §51 backup-market settlement rides the minute
tick itself, not any pass, and is likewise unchanged.

### 55.3 Missed-slot semantics

Identical to the 16:00 slot's rule, per slot
(DecisionCadenceMath.nextDueSlot — and with a single [16]
slot list the rule reduces exactly to secondPassDue, swept
over all input combinations in the tests): a slot whose
hour has arrived fires ONCE on the next scheduler tick — a
missed slot (server down at 10:00, up at 10:20) catches up
rather than being skipped, and the stamp prevents any
double-fire. Decisions never precede the day's full cycle
(lastDailyDate must be today), and a tick that itself ran
a catch-up full cycle defers slots to the next tick: one
pass per tick. If several slots are due at once (down
across two of them), the EARLIEST fires and the rest drain
one per following tick — delayed by minutes, never lost,
never stacked into a single tick.

### 55.4 Double-fire audit + budget integrity (verified)

Every beat the generalized pass reaches was audited for
4×/day safety; the findings:

- ECONOMY / LIFE-CYCLE beats: unreachable from the pass
  body (the §46 beat table routes DECISIONS_ONLY to
  DIRECTOR_DECISIONS + PROJECT_AUTOSTART only). The §46
  no-double-pay proof is extended in the tests to the
  four-pass day: every economy and life-cycle beat fires
  EXACTLY ONCE, decision beats four times.
- §52/§53 RENT (and listings, position payouts, rehoming,
  dissolution): propertyDaily is called from runDaily
  only — never from the decisions body. Rent still charges
  once a day.
- §50 PRICE SNAPSHOT: priceBackupDaily is called from
  runDaily only, AND is secretly day-guarded a second way
  (it returns at once when the latest snapshot's day is
  already town.dayIndex). It stays 04:00-only — Tyler's
  "daily backup" stays daily.
- §50 TRADE (already inside the pass since 1.5.15, so
  already firing at 16:00 under §46): both ledgers are
  keyed to town.dayIndex, which moves exactly once, at
  04:00. Imports draw on dailyBudgetCap − spentToday and
  the reserve floor through directorCanSpend; surplus
  sales accumulate soldToday against the same per-day cap
  (NPC factions: the flat 500 analogue). Neither ledger
  resets per pass, so the caps bind across all four passes
  combined — verified in directorTrade / directorSurplus-
  Sales source and pinned by the §46 shared-cap test.
- CONTRACT POSTING inside runPlayerDirector (food and
  material buy contracts): state-gated (shortfall /
  reserve targets), not day-gated, escrowed under the
  same caps — it already ran at two passes a day under
  §46; four changes frequency of evaluation, never the
  amounts.
- Nothing else in the pass body was found to be secretly
  day-guarded in a way 4×/day breaks: the remaining beats
  are decision evaluations whose own state (beds, stock,
  queues, caps) gates repetition.

### 55.5 §50 / §49 interactions (verified)

- IMPORT DEADLINES: TradeMath.deadlineHit compares whole
  WALL-CLOCK days from the contract's createdAt against
  director.procure-after-days — more passes only EVALUATE
  sooner after the deadline instant passes; the 2-day
  rule itself is not accelerated, and an imported
  contract is cancelled, so no contract can import twice.
- SURPLUS SALES: the per-day sell cap binds across all
  passes (§55.4) — four passes sell at most one day-cap
  of surplus per day, exactly as two passes did.
- ANNEXATION (§49): the evaluation lives in the decisions
  body itself (player proposals in runDecisionsFor, the
  NPC sweep at the pass tail), so it inherits the new
  slots automatically — no §49 code changed.
- PRICE SNAPSHOT: stays 04:00-only (§55.4).

### 55.6 Manual trigger

Unchanged contract (DecisionCadenceMath.manualRunStamps-
Watermark): /npc director runpass reaches the same body
through the same eligibility, and stamps NOTHING — no
daily watermark and, now, no slot stamp either — so every
scheduled slot still fires after a manual run. Player-
facing help text now says "the scheduled passes still run"
(the old text named the 16:00 pass).

### 55.7 Tests + build totals

707 → **715 per variant** (+8, all in DecisionCadence-
MathTest's §55 section): the config sanitizer (defaults,
sorting/dedup, junk tolerance, hour-4 exclusion,
all-invalid fallback); slot-due across the day (before /
at / between / after, same-day refire refusal); missed-
slot catch-up earliest-first, one per tick; the full-cycle
precondition + same-tick deferral; the fresh-guard new
day; the §46-equivalence sweep (single [16] slot ≡
secondPassDue over all 24×2×2×2 inputs); the manual-run
leaves-every-slot-due pin; and the four-pass no-double-pay
proof. One test-side slip was caught and fixed during the
build (an expectation of 16 where catch-up correctly
yields the earliest due slot, 10); no production code
failed a test. Both trees green. Stage-only: jars in
~/workspace/argutus-npcs/staged-cadence/ with
SHA256SUMS.txt. Nothing deployed, no server restarted, no
GitHub push, no other plugin touched. pom + plugin.yml
bumped in both trees (plugin.yml is hardcoded): 1.5.17 /
1.5.17-hybrid1, verified inside the built jars. Files
changed per tree: MODIFIED logic/DecisionCadenceMath.java
(§55 slot API + addenda), store/TownStore.java (slot guard
fields + persistence), NpcManager.java (slot scheduler,
directorDecisionsPass(slotHour), manual-trigger wording),
command/NpcCommand.java (runpass help/comment wording),
config.yml (+director.decision-pass-hours), pom.xml,
plugin.yml (version); TESTS DecisionCadenceMathTest.java
(+8). The trees' src/ differ only by the plugin.yml
version line, as before.

## 56. Industry engine — staffed industries produce, sell into Divinity, pay dividends (NPCs 1.5.18 / 1.5.18-hybrid1, 2026-11-29, STAGED not deployed)

Tyler's orders (2026-11-29 EST): 12:38 — "Develop an
industry thing / Tie it in with companies too / Allow
unions to form if gov type allows" · 12:40 — "The industry
makes money by selling to divinity? And adjusting" ·
12:41 — "Dont let them zero out / Let them contribute in a
healthy manner" · 12:43 — per-government guardrails
adopted ("So its less responsible but more realistic").
Amendment (12:54, "fun to the max") loosened the
guardrails — see §56.3; it supersedes the 12:43 table.

### 56.0 Pre-state as found (verified in-tree)

- INDUSTRIES: NpcManager.INDUSTRIES = miner, woodcutter,
  digger, farmer, fisher, hunter, plus "bakery" via the
  BAKER role; industryOfRole maps MINER/WOODCUTTER/DIGGER/
  FARMER/BAKER/FISHER/GUARD roles onto them. Output items
  had NO general mapping (only the §40 baker chain exists),
  so §56 defines one in config (56.1).
- BUILD TOTALS ARE STRICTLY PHYSICAL: BuildEngine reads
  real chest inventories (chestInventoryAt/chestTotals);
  there is no abstract totals seam. §56 therefore feeds
  production into the chests physically and keeps only the
  overflow in the ledger (56.1).
- CONTRACT FULFILMENT RAIL (the §50 wall, re-verified):
  CompaniesHook.npcCompleteDelivery pays the live reward
  into the ACCEPTOR COMPANY's treasury and the acceptor is
  always a company; there is no faction-shaped accept/
  deliver rail. A faction's industry stock therefore
  CANNOT deliver into open contracts in v1 — the Divinity
  market (live or §51 shadow) is the only cash rail, and
  the revenue ledger's contractIncome stays 0 until a
  faction rail exists. Nothing was faked: the seam simply
  is not there, exactly as §50 found for surplus.
- COMPANY-INDUSTRY MODEL: NPC companies ARE chartered with
  an industry identity (town.npcCompanies {company-id,
  faction-id, industry, ceo, state}) and already run their
  own abstract-storage production + contract fulfilment
  through runNpcCompanyDirectors. They are the company
  industry model that exists — but they run their own
  director, not the town engine, and carry no per-town id.
  §56 scopes the new engine to TOWN industries; state
  companies keep their existing loop (gap reported, not
  papered over). Citizens are never company-employed, so
  §57 unions have no company employers either.
- DIVINITY TRANSACTION SIDE (verified by javap on the
  v4.0.0 reference jar): DEPlugin.getMarkMan() →
  MarketManager.getItem(name) → MarketableMaterial;
  MarketManager.getSellValue(ItemStack[]) →
  MaterialValueResponse (getValue()/isSuccess()) is
  Divinity's own sell valuation, sell scale included;
  TokenManager.editQuantityOnTransaction(token, +qty)
  registers the quantity (V2's PricingModel.
  updatesQuantityOnTransaction() default is true, and
  Divinity's own Sell command performs exactly this
  sequence: getItem → getAllowed → getSellValue →
  addCash → editQuantityOnTransaction).

### 56.1 Production + the stock ledger + exactly-once

At the daily cycle (industryDaily, right after
propertyDaily), every AI town's staffed industry produces
director.industry-output-per-worker (default 8) units per
staffed worker of its configured output item (config
director.industry-output.<industry>: farmer WHEAT,
bakery BREAD, fisher COD, hunter BEEF, miner COBBLESTONE,
woodcutter OAK_LOG, digger GRAVEL), scaled by the §57
production multiplier (0 while striking, 1.1 while
contented). Production lands in a persisted per-town+
industry STOCK ledger (store/IndustryData, town.yml
industry-stock: produced / fed / sold / qty counters).

Feeding (the town's own consumption): at the same beat,
stock feeds the town's EXISTING chest flows — food
industries (farmer, bakery, fisher, hunter) deposit into
the food chest in full up to physical capacity; material
industries deposit into the material chest only up to the
town's reserved project bills (townNeedsReport) plus the
§50 surplus buffer band — beyond that the units are
EXPORT stock, not chest goods, so §50's chest-surplus
export can never double-sell them. Deposits are real
ItemStack moves with leftover accounting; units that do
not fit stay in the ledger.

INVARIANT (written here, tested in IndustryDataTest):
every produced unit is accounted exactly once — in stock
(qty), fed into a chest (fed), or sold (sold):
qty + fed + sold == produced, always. §50 never touches
the ledger; the ledger never sells chest goods.

### 56.2 Sales (each decisions pass, tranches)

industrySalesPass runs beside directorTrade under the
same capital-AI gates (NPC factions at the daily cycle;
player factions at the daily cycle AND every §59
decisions slot). Order per the brief: (a) CONTRACTS —
absent for factions (56.0); documented, skipped, not
faked. (b) DIVINITY LIVE via hook/DivinityTradeHook
(fully reflective, no compile-time Divinity dependency):
plugin manager → DEPlugin instance → getMarkMan →
getItem → getAllowed → build ItemStacks of the token's
own material (split at max stack size) →
MarketManager.getSellValue → on success,
editQuantityOnTransaction(token, +qty) registers the
sale so the REAL market quantity and price adjust
(Tyler 12:40: "selling to divinity? And adjusting" —
the adjustment is Divinity's own, not a mirror). The
faction treasury is credited getValue() (factions have
no Vault account; this mirrors Divinity's player sell
payout). (c) DIVINITY DOWN → §51 shadow export: proceeds
= §50 shadow mimic price × director.export-price-mult
(0.5, the §50 export price), shadowExport moves the
shadow supply so the mimic price falls. No market at all
→ stock holds.

Sales credit the §56.4 revenue ledger's divinity line
(shadow sales included) and the market-day sold counters
(56.3) in the same step.

### 56.3 Market-health guardrails (logic/MarketPolicyMath)

Per item, persisted SERVER-WIDE daily state (town.yml
market-day): day-start price + quantity + elasticity
captured at the first sale attempt of the day (live
token quote, else the §51 shadow anchor), units sold
today by ALL NPC industry, per-faction and per-town
sold. A tranche is allowed only while: post-sale
modelled price (V2 anchor: startPrice × (startQty /
(startQty + soldTotal))^elasticity) ≥ the seller's
government floor; the seller's daily sold ≤ its cap;
global sold ≤ the global ceiling (director.
market-global-cap-pct, default 15% of day-start
quantity). Tranche size ≤ 25% of the seller's REMAINING
daily cap per pass (geometric pacing: more §59 passes,
finer tranches, same daily totals).

REVISED POLICY TABLE (Amendment 1, Tyler 2026-11-29
12:54 EST — "fun to the max"): the anti-flatline
principle survives but the floors dropped and the
spread widened — a loose government can drive an item
to 25% of its day-start price in a single day (a 75%
crash), and because the floor re-anchors to each new
day-start price, sustained glut compounds downward day
after day: a siege, not an execution. Recovery is the
market's own (buying the dip pulls quantity down and
price back up). This table SUPERSEDES the 12:43 table
(fascist 70/2 · collective 70/2 · technocracy 65/DYNAMIC
· junta 60/3 · monarchy 60/3 · theocracy 60/3 · feudal
60/4 · republic 50/5 · warband 50/6 · oligarchy 50/8 ·
anarchist 50/5):

    fascist 70/2 · collective 70/2 (unchanged)
    technocracy 60/DYNAMIC (cap = round(2 + 6×elasticity), clamp 3–8)
    junta 50/4 · monarchy 50/4 · theocracy 50/4
    feudal 40/5 · republic 30/8
    warband 25/8 (+ burst pacing: sells ONLY at 04:00 and 16:00)
    oligarchy 25/12 · anarchist 25/8 (cap applied PER TOWN)

UNIVERSAL FLOOR CLAMP: 25 — config floor values below
25 are read as 25. Tyler's 12:41 "dont let them zero
out" survives as: never below a quarter of day-start,
and the anchor resets daily. It is not configurable
away. Unsold stock simply holds.

### 56.4 Revenue ledger + dividends (unblocks §52.4(5))

Persisted per town+industry asset, per day (town.yml
industry-revenue): contractIncome (0 in v1 — 56.0),
divinityIncome (live + shadow), wagesPaid (the wages
ACTUALLY paid in that cycle to the citizens staffing
that industry in that town, accumulated in the wage
beat), net = incomes − wages, plus carried dividend
arrears and a settled flag. Profitable-days history
feeds the §57 technocracy COUNCIL premium.

At the daily cycle (past days only — a day's wages land
in the same cycle its sales may still be running), an
unsettled day with poolDue = arrears + max(0, net) > 0
pays the §52 positions on that industry asset: the
asset's COMPLETE projects in that town (template via
NpcManager.SHOP_FOR_INDUSTRY + bakery), pool split
pro-rata by project target, then the §52 machinery
verbatim — PropertyMath.incomeShareTotal (49%
collective cap), positionShare, rentPayouts (1.5× ROI
retirement). Payment is ONE treasury withdrawal of
min(priced total, spendable above the reserve floor);
each position is paid via payPosition (PLAYER → Vault
offline deposit; COMPANY → CompaniesHook treasury
deposit — 56.5a); unspent remainder returns to the
treasury; the unpaid remainder carries as arrears into
the next positive day. Director book entries: INDUSTRY
(revenue day) and DIVIDEND (payouts). House-asset rent
behaviour is unchanged.

### 56.5 Companies tie-ins

(a) §52 positions gain investorType COMPANY (PropertyData
investorType/investorId; legacy entries default PLAYER):
a company funds a town project through the same §52
escrow flow from its treasury (CompaniesHook
companyTreasuryWithdraw/Deposit — the surface existed;
NO Companies change was needed or made). Escrow
contributions key "COMPANY:<companyId>"; positions form
with investorType COMPANY and pay back to the company
treasury through every §52 payout path (rent pools,
industry dividends, dissolution settlements, escrow
refunds — all branched through payPosition /
the company key). Player surface: /invest company
<company> <town> <project> <amount> for players who
lead companies (CEO = owner of record), /invest info
shows company escrows + positions, and the housing
board gained an Investments page (slot 53) that SHOWS
personal + company escrows and positions — the GUI
shows what text can do. (b) Contract fulfilment prefers
company-posted contracts naturally — moot in v1 (56.0).
(c) State companies: see 56.0 — scoped to town
industries; NPC companies keep their own director.

### 56.6 Judgment calls

- Feeding band for materials uses the town's §50
  surplus-buffer pct (director.surplus-buffer-pct) over
  reserved bills; food deposits in full (food stock in a
  chest is exactly how chest food already counts — no
  reserve double-count is possible because ledger units
  leave the ledger when deposited).
- The §58 town asset pools (§52's compensation account)
  drain through the §52 pool protocol inside
  industryDaily (townPoolDaily): positions on the town's
  completed projects share pro-rata, remainder to the
  faction treasury — propertyDaily itself is untouched.
- Dividend settlement runs for PAST days only, so a
  day's wages (paid in the same cycle) are complete
  before its net is judged.
- Market-day anchor: the first capture of the day wins;
  Divinity returning mid-day does not re-anchor.
- §52's propertyRent gate widened from eco != null to
  (eco != null || companies.available()) so COMPANY
  positions pay even with Vault absent; player payouts
  still require Vault via payPosition's own check.

Config keys (all under director.): industry-output-per-
worker (8), industry-output.<industry>, market-global-
cap-pct (15), market-policy.<gov>.{floor-pct,cap-pct}
(table above). Pure logic: logic/IndustryMath,
logic/MarketPolicyMath; store: store/IndustryData;
hook: hook/DivinityTradeHook.

## 57. Labour unions (NPCs 1.5.18 / 1.5.18-hybrid1, 2026-11-29, STAGED not deployed)

Tyler's order (2026-11-29 12:38 EST): "Allow unions to
form if gov type allows." Naming note: logic/UnionMath
already exists and is §28.13 PERSONAL (dynastic) unions
— the labour math is logic/LaborUnionMath, deliberately
distinct (as is logic/StrikeMath, the unpaid-wage
citizen strike track; §57 strikes are industry-level).

### 57.1 Model + formation

A local = {townId, industry, memberCitizenIds, fund,
formedDay, state ACTIVE|STRIKING|SETTLED-cooldown,
arrearsDays, arrearsAmount, contentDays} persisted in
town.yml union-locals (absent-safe). Formation is
evaluated at the daily cycle per town+industry with ≥
director.union-min-workers (3) staffed citizens, the
government matrix permitting (57.2), and a
dissatisfaction trigger: wage arrears in the last cycle
OR average member purse < director.union-purse-
threshold (15) OR the deterministic seeded chance
director.union-form-chance (0.1). One local per
town+industry; membership refreshes to the currently
staffed set each cycle.

### 57.2 Government matrix (config director.union-policy.<gov>.{mode,premium-pct})

    republic    FULL      25 — independent local, strike allowed
    anarchist   FULL      35 — voluntary flavour: the premium is
                              still booked as arrears when unpaid
                              and arrears still strike-trigger
    collective  STATE     15 — premium split half to wages, half
                              retained by the treasury as the town
                              pool's share; NO strike (grievances
                              are the Director's wage orders by
                              construction of the wage beat)
    technocracy COUNCIL   dynamic — premium = 10 + 20 × (the
                              industry's profitable days in the
                              last 7 / 7), integer-rounded,
                              recomputed each cycle; strike allowed
    theocracy   GUILD     15 — NO strike: arrears flag the local
                              (UNION_ARREARS book line) for
                              Director-priority settlement, and
                              the local gains a faith tithe of
                              1/day from the treasury while the
                              treasury stays above its reserve
                              floor (the seam was clean — kept)
    monarchy    CHARTERED 20 — strike allowed
    feudal      CHARTERED 20 — charter: formation needs ≥
                              director.union-charter-min-workers
                              (5) AND a one-time director.union-
                              charter-fee (50) paid from the
                              founding members' purses pro-rata to
                              the treasury; can't cover → waits
    oligarchy   WEAK      10 — strike allowed
    fascist     SYNDICATE — no local ever forms; instead a
                              standing wage floor: staffed-industry
                              citizens in fascist towns are paid
                              base × 1.10 in the wage beat. No
                              org, no fund, no strike.
    junta       BANNED    — formation refused; a SUPPRESSED
                              marker is logged in the faction book
                              at most once per 7 days per
                              town+industry. No org.
    warband     NONE      — nothing forms, nothing logged.

### 57.3 Mechanics

DUES: director.union-dues-pct (5) of each member's
daily wage routes to the local's fund instead of the
purse — a split of the wage actually paid, never a
raise, never more than the purse holds after payment.
PREMIUM: the faction treasury pays each member
premium-pct on top of base wage daily (STATE mode: only
the wages half is paid out — see 57.2); a miss books
the member-facing amount into the local's arrears.
STRIKE: arrears reaching director.union-strike-days
(2) consecutive days (where the law allows striking) →
STRIKING: the industry's §56 production multiplier is
0, members draw a 50%-of-base-wage stipend from the
fund per strike day while it lasts. UNION_FORMED /
UNION_STRIKE / UNION_SETTLED Director book entries +
FACTION_EVENTs (union_formed / union_strike) for player
factions. SETTLEMENT: arrears paid in full ends the
strike (state SETTLED → ACTIVE next cycle): Director
employers auto-settle at the next decisions pass when
the treasury covers above the reserve floor; faction
leaders settle manually with /union settle (same law).
There is NO company settle path — citizens are never
company-employed (56.0), so no local has a company
employer; /union settle tells company owners exactly
that instead of faking a rail. CONTENTMENT: 7
consecutive non-strike days with the premium fully paid
→ +10% production multiplier (the §56 beat reads it);
a missed premium resets the counter. Base wage amounts
are NOT retuned anywhere — premium and dues are splits
and additions, per the brief.

Player surface: /union [info|list|settle] (text; info =
your faction's locals, list = server-wide). No fitting
existing GUI panel hosts union state, so v1 is
text-first and says so — the §56 Investments page covers
the /invest GUI-parity requirement, which was the one
the brief named.

Config keys (director.): union-min-workers (3),
union-purse-threshold (15), union-form-chance (0.1),
union-dues-pct (5), union-strike-days (2), union-
charter-fee (50), union-charter-min-workers (5),
union-policy.<gov>.{mode,premium-pct}.

## 58. Inter-town requisition — sister towns pull, the treasury compensates (NPCs 1.5.18 / 1.5.18-hybrid1, 2026-11-29, STAGED not deployed)

Tyler's ruling (2026-11-29 13:06 EST): "they can pull
from the other cities if needed and the cities get
compensated." Amendment 3 (13:08 EST): "depending on
the faction type" — the terms vary by government (58.2).

Pre-state (verified, not re-derived): the ONLY
cross-store draw was the §40 baker wheat search (own
town + faction/owner stores, same faction, NO
compensation, no per-town accounting); builds drew only
from their project's storeKey; §52's per-town asset
pool is the compensation account.

### 58.1 Trigger, source, movement

townRequisitionPass runs beside §56 sales under the
same Director gates (daily cycle + every §59 decisions
slot), config director.requisition-enabled (default
true). A town with an unmet need after its own stores
AND the faction store, in order: (a) BUILD MATERIALS —
an active/queued project's bill shortfall (town
needs report minus town chest and faction store
holdings); (b) FOOD — food-days on hand below
director.requisition-food-days (default 3). Source: a
sister town of the SAME faction (never cross-faction)
whose stock exceeds its protected buffer (58.2);
deterministic pick, largest surplus first (ties by
town key). Both chests must be designated and
resolvable — real items move chest-to-chest; an
unresolvable end skips silently. No spawning, no
ledger-only goods.

Compensation: the faction treasury pays the SUPPLYING
town's §52 asset pool (town.yml town-pools, drained
through the §52 pool protocol — §56.6) the §50
price-layer value (live Divinity → snapshot shadow →
flat 2.0) × the government's comp-pct per unit moved.
Budget caps (the player-faction Director's spentToday
across all passes, §55/§59) and the reserve floor bind;
when comp-pct > 0 and the treasury cannot pay in full,
only what it can pay for moves (whole units). Director
book entries on BOTH towns (REQUISITION_OUT /
REQUISITION_IN) + a FACTION_EVENT (requisition) for
player factions.

The §40 baker search is UNCHANGED: it is a search
order, not a requisition — no goods change town
ownership there. This implementation does NOT unify
them.

### 58.2 Per-government terms (config director.requisition-policy.<gov>.{mode,comp-pct,buffer-pct})

    collective  FREE_FLOW  comp 0    buffer 10 — socialized:
                              goods are the collective's; both
                              books still log; no payment
    fascist     COMMANDED  comp 0    buffer 10 — duty to the state
    junta       COMMANDED  comp 0    buffer 10
    warband     COMMANDED  comp 0    buffer 0  — the strong camp
                              strips the weak bare
    feudal      COMMANDED  comp 25   buffer 25 — a token render
    monarchy    COMMANDED  comp 50   buffer 25 — the crown pays half
    theocracy   COMMANDED  comp 0    buffer 25 — tithe: the temple
                              does not pay itself
    republic    MARKET     comp 100  buffer 40 — property rights:
                              full price, strongest protection
    oligarchy   MARKET     comp 100  buffer 30
    technocracy MARKET     comp 100  buffer DYNAMIC 15 — forecast
                              allocation (mirrors its §56 dynamic
                              style): buffer-pct 15 over the
                              supplier's own bills
    anarchist   NONE       —           requisition does not exist:
                              towns are sovereign (consistent with
                              §53 unenforceable rent and §56
                              per-town anarchy). No transfers, no
                              log spam — the Director simply never
                              requisitions in an anarchist faction.
                              Voluntary mutual aid is a documented
                              NON-FEATURE in this version.

Mechanics: comp-pct scales the §50 price-layer unit
value (0% = no payment, transfer still executes under
COMMANDED/FREE_FLOW; the pay-what-you-can rule applies
only when comp-pct > 0). Buffer-pct replaces the flat
25 in the surplus computation per the SUPPLIER's
government. Clamps: comp 0–100, buffer 0–90. The
Amendment-2 defaults (buffer 25, comp 100%) survive as
the unknown-government MARKET fallback. Food suppliers
protect their own citizens × requisition-food-days of
food (the food analogue of the bills+buffer rule).
Pure logic: logic/RequisitionMath (surplus-after-buffer
— asserted equal to §50's TradeMath.surplusQty —
payable quantity, deterministic supplier order, the
policy table + clamps + the ANARCHIST short-circuit).

## 59. Director cadence II — decisions hourly (NPCs 1.5.18 / 1.5.18-hybrid1, 2026-11-29, STAGED not deployed)

Tyler's ruling (2026-11-29 13:10 EST): "let the npc
director make more decisions more often." §55's
every-6-hours decisions cadence (live as 1.5.17 for
less than an hour) is SUPERSEDED: the default of
director.decision-pass-hours is now every hour except
4 — [0,1,2,3,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,
20,21,22,23] (the existing sanitizer already excludes
hour 4, where the full daily cycle runs; a config can
still dial any server back to a sparser list).

Everything else about §55 stands: the persisted slot
guard, missed slots catching up once earliest-first
one per tick, the manual runpass consuming no slot,
and the double-fire audit conclusions — daily beats
(wages, food, taxes, aging, rent/property, price
snapshot) remain 04:00-only; spentToday/soldToday
reset only when dayIndex increments, so the daily
budget caps now bind across all 24 passes combined.
That is the intended brake: the Director may act
hourly but may not SPEND more per day than already
allowed. §56 tranche pacing (≤25% of remaining daily
cap per pass) composes naturally — more passes, finer
tranches, same daily totals. The §55-era tests that
asserted the [10,16,22] default now assert the hourly
default (23 slots, 4 excluded); the sparse-list
behaviour tests run on an explicit [10,16,22] list.

### 56–59 build totals + files

715 → **758 per variant** (+43: MarketPolicyMathTest 9,
IndustryMathTest 5, LaborUnionMathTest 12,
RequisitionMathTest 9, IndustryDataTest 7 — incl. the
stock exactly-once invariant and the §51 shadow-export
fallback — DecisionCadenceMathTest +1 hourly-default).
Both trees green. ArgutusCompanies NOT touched (every
rail §56 named already existed in CompaniesHook).
Stage-only: jars in ~/workspace/argutus-npcs/
staged-industry/ with SHA256SUMS.txt. Nothing deployed,
no server restarted, no GitHub push. pom + plugin.yml
bumped in both trees: 1.5.18 / 1.5.18-hybrid1.

Files changed per tree (src/ identical except the
plugin.yml version line): NEW logic/MarketPolicyMath.
java, logic/IndustryMath.java, logic/LaborUnionMath.
java, logic/RequisitionMath.java, store/IndustryData.
java, hook/DivinityTradeHook.java, UnionCommands.java;
MODIFIED logic/DecisionCadenceMath.java (§59 default),
store/TownStore.java (industry-stock / industry-
revenue / union-locals / market-day / town-pools
persistence), store/PropertyData.java (COMPANY
investor keys + formPositions investor fields),
NpcManager.java (the §56/§57/§58 engine: wage-beat
union hooks, industryDaily, industrySalesPass,
townRequisitionPass, dividend settlement, pool drain,
payPosition, investCompany, unionSettleFor; requisition
+ sales call sites at both Director surfaces; annex/
dissolve remaps), PropertyCommands.java (/invest
company path + info), ArgutusNpcs.java (/union
registration), gui/HousingBoard.java (Investments
page), config.yml (§56/§57/§58 keys + §59 cadence),
pom.xml, plugin.yml (version + union command); TESTS
MarketPolicyMathTest, IndustryMathTest,
LaborUnionMathTest, RequisitionMathTest,
IndustryDataTest (new), DecisionCadenceMathTest (§59).

## 60. Citizen maintenance — building repair (NPCs 1.5.19 / 1.5.19-hybrid1, 2026-11-29, STAGED not deployed)

Tyler's orders (2026-11-29 EST): 13:14 "will the npcs
maintain the claimed chunks" → clarified: citizens do
the work, for citizen towns and player-led faction
towns alike → 13:16 "go" + "wait to do a big deploy"
(the combined 1.5.18 + 1.5.19 deploy is the one big
deploy; this build is stage-only).

PRE-STATE (verified in code before building): claimed
land was already maintained FINANCIALLY — Factions'
progressive daily claim upkeep, oldest claims dropping
when a treasury stays unpaid — and ROADS already had
§20.3 daily maintenance + decay. What did not exist
anywhere: repair of damaged BUILDINGS. §60 is exactly
that gap, nothing more.

SCOPE. Completed BUILDING projects in TownStore —
the kinds whose placed blocks the build system
persists as a recorded layout on the project record
(planner-built citizen houses and huts, institutions,
industry buildings; capitals and §36 towns alike) —
belonging to a town of a faction that has citizens.
Player-led factions are included on the same terms
(Tyler's capital qualifies: his BUILDER citizen is
exactly the crew). EXCLUDED, by construction, and
named here per the build order: §30 Great Projects
(ProjectStore persists an anchor + stage progress,
NO placed-block map — their builds are abstract);
player-designated buildings (state COMPLETE but no
blocks record — and player builds are untouchable
anyway); roads/bridges/tunnels/ships (not buildings;
roads already carry §20.3 maintenance + decay).
A faction with zero citizens gets no maintenance —
there is no crew — and a town with citizens but no
working crew member keeps its repair bill and waits.

DAMAGE MODEL. The project's recorded block map is the
design truth. Detection (BuildEngine.scanProjectDamage
+ logic/MaintenanceMath, pure) compares recorded
positions against the live world: a recorded position
whose current block differs is damage — MISSING when
what stands there is replaceable (air/vegetation, the
build engine's own placement set: restorable, billed
at the recorded material) or ALTERED when a different
solid block stands there (counted as damage, NEVER
billed, NEVER restored — replacing it could tear out
a player's own block). A recorded air entry is a
design gap, never damage. THE INVARIANT, pinned by
test: a position absent from the record is invisible
to maintenance — never billed, never restored, never
touched, whatever the world shows there.

THE LOADED-CHUNK HONESTY RULE. Detection and repair
run on the existing Director surfaces — the daily
cycle and every §59 decisions pass, beside §58, under
the same gates (capital AI switch, mandate above
ADVISOR for player factions, §44 per-town AI switches)
— but ONLY for buildings whose chunks are loaded.
The scan checks isChunkLoaded before reading any
block and never loads a chunk; an unobserved position
is unknown, not damage. Repair re-verifies chunk +
current block at the moment of each placement. The
§37 away-work simulation is deliberately NOT extended
to repairs: no fictional repairs of unverifiable
world. Scan volume is bounded by
director.maintenance-scan-cap (default 2048 recorded
blocks per building per pass) with a round-robin
cursor, so large buildings are swept over successive
passes. Config master switch:
director.maintenance-enabled (default true).

REPAIR. Outstanding damage persists on the project
record itself ("repair-blocks"), folded forward each
pass: newly missing entries join, entries observed
intact or altered leave. The town's crew — a working
BUILDER citizen of the town first, else any employed
(worker-role) citizen of it — restores blocks
progressively at build pace (building.blocks-per-hour
per pass), one block at a time under the build
engine's placement discipline, consuming materials
from the project's own store chest (storeForProject:
the TOWN's material chest under §36/§58 store rules).
If the chest lacks a material, the step restores what
stock covers, stops, and posts the shortfall on the
EXISTING §21/§50 machinery — it fit project-shaped
demand with no new rails: the same delivery contract
(qty 64, §52 escrow-first, treasury remainder),
deduped per material under its own
"repairContractPostedFor" key so a completed project's
build-phase key never mutes its repair contracts.
The stall is logged (MAINTENANCE_STALLED, with the
shortfall) once per stall episode. No money cost
beyond materials — citizens are already waged.

ACCOUNTING. Book entries ride industryLog (Director
book / NPC faction book) under MAINTENANCE: a bill
raised (building, count, bill), each pass's work
(building, blocks restored, materials consumed, crew
name), completion noted on the final entry; a
FACTION_EVENT (NpcEvents "maintenance") fires for
player factions when a repair completes.

### 60 build totals + files

758 → **768 per variant** (+10: MaintenanceMathTest —
intact/missing/altered diffs, the unrecorded-position
invariant, unobserved-is-not-damage, recorded-air,
bill aggregation, entry parsing, round-robin window).
Both trees green. Stage-only: jars in
~/workspace/argutus-npcs/staged-maintenance/ with
SHA256SUMS.txt. Nothing deployed, no server
restarted, no GitHub push. pom + plugin.yml bumped
in both trees: 1.5.19 / 1.5.19-hybrid1.

Files changed per tree (src/ identical except the
plugin.yml version line): NEW logic/MaintenanceMath.
java; MODIFIED build/BuildEngine.java (§60 scan +
repair step; the shortfall-contract rail generalised
to a per-phase dedupe key, build-phase behaviour
unchanged), NpcManager.java (townMaintenancePass +
crew pick + book/event lines; call sites beside §58
at both Director surfaces), config.yml
(director.maintenance-enabled / maintenance-scan-cap),
pom.xml, plugin.yml; TEST MaintenanceMathTest (new).

## 61. Planned-build reserve — surplus never eats the next build (NPCs 1.5.20 / 1.5.20-hybrid1, 2026-11-29, STAGED not deployed)

Tyler's order, 2026-11-29 14:13 EST (tap on the fix
option, after the diagnosis was put to him verbatim):
"Build the fix — reserve planned-build materials
from surplus sales."

THE LIVE INCIDENT (2026-11-29 ~14:06 EST, vanilla,
proven from the faction's own Director book). Tyler
stocked his capital's material chest with a full
citizen-house bill — 40× STONE_BRICKS, 20× OAK_LOG,
4× GLASS, 6× WHITE_WOOL — on Gord's instruction to
"keep the material chest stocked" so the Director
would queue the house. Within a pass, the §50
surplus exporter sold ALL of it: book lines read
"Sold surplus 40× STONE_BRICKS from Capital — +11
treasury", "20× OAK_LOG — +8", "6× WHITE_WOOL — +2",
"4× GLASS — +1" (+22 treasury total, at the 0.5×
export rate). The §59 post-restart catch-up was
firing decisions passes every minute that hour, so
the stock sold almost immediately after it landed.

THE MECHANISM. directorSurplusSales computed
per-town surplus as chest stock − reserved bills of
QUEUED + ACTIVE projects (townNeedsReport(t).
allProjects()) − the buffer over the reserve
(TradeMath.surplusQty: stock − reserved −
ceil(reserved × bufferPct)). No project was queued,
so reserved = 0, the buffer over zero is zero, and
the ENTIRE chest counted as surplus. The growth
step runs before trade in the same pass, but a
not-yet-started build reserves nothing: the planner
knew the house was next, the exporter never asked
the planner. Stock gathered FOR a build was
indistinguishable from surplus.

THE FIX. The reserve in directorSurplusSales now
ALSO includes the FULL bill (per item, full
quantities — never the shortfall) of the town's
NEXT planned project, via the new pure helper
TownPlanner.plannedReserve(queue, completedCount):
the completed-template multiset subtraction mirrors
checkAutoStart/checkAutoStartScoped line for line,
and the first project that survives it contributes
its bill. The queue is built with the same inputs
the town-scoped §36 auto-start uses — towns.
townTier(t), the faction's governmentId/doctrineId,
towns.industriesOfTown(t), and this chest's totals —
and completed counts come from the same source,
build.completedCountForTown(t.id, template). The
planned reserve MERGES into the existing reserved
map (adds to queued/active reservations for the
same item); the buffer then applies over the
combined reserve, as before. Empty queue, NONE
tier, or anarchist ⇒ no planned reserve — exactly
the pre-§61 behaviour. NOTHING else moved: export
pricing, the daily sell cap, buffer math, the
queued/active reservation, and §52's
escrow-funded-first start ordering are all
untouched.

DELIBERATE SCOPE. Only the NEXT project's bill is
reserved — not the whole queue. Deeper planned
builds stay sellable above the combined reserve
until their own turn comes to the head; reserving
the entire queue would freeze a town's whole chest
against a plan that may take days to reach, and
surplus export is a real income rail (§50). One
build of headroom is the promise: whatever a
player stocks for the town's next build is safe.

### 61 build totals + files

768 → **776 per variant** (+8: TownPlannerTest §61
cases — first-project full bill, helper against the
real planner head, stock-exactly-the-bill sells
nothing (the incident bill, at the live 25%
buffer), only the excess above the bill is surplus,
items outside the bill unaffected, planned reserve
adds to queued reservations, completed head falls
to the next project, empty queue reserves nothing).
Both trees green. Stage-only: jars in
~/workspace/argutus-npcs/staged-planned-reserve/
with SHA256SUMS.txt. Nothing deployed, no server
restarted, no GitHub push. pom + plugin.yml bumped
in both trees: 1.5.20 / 1.5.20-hybrid1.

Files changed per tree (src/ identical except the
plugin.yml version line): MODIFIED logic/TownPlanner
.java (plannedReserve), NpcManager.java (§61 merge
in directorSurplusSales + §50 doc line), pom.xml,
plugin.yml; TEST TownPlannerTest (§61 cases
appended).

## 62. Founding autonomy — nothing to a city with no player (NPCs 1.5.20 / 1.5.20-hybrid1, 2026-11-29, STAGED not deployed)

Tyler's orders, 2026-11-29: 14:17 EST (tap + text)
"code fix, make it be able to raise the starting
houses on its own"; refined 14:19 EST: "should go
from nothing to a city without any player
involvement"; scope addition 14:20 EST: "so as long
as it gets startup money its fine, but it will have
to start mining and stuff to get money coming in
consistently." Target state: a Director town in
Tyler's vanilla capital's exact condition —
citizens exist (3), beds 0, tier NONE, no projects
ever, treasury funded, plot + stores designated,
VICEROY mandate, capital AI on — must progress
NONE → HAMLET → TOWN → CITY with ZERO player
actions. The player may accelerate (stocking a
chest); the player is never a required step. §62
rides the same 1.5.20 jar as §61 (not yet deployed
when §62 was built).

THE PROVEN LOCK. TownPlanner.buildQueue returned
an empty list at tier NONE, and
BuildEngine.checkAutoStart / checkAutoStartScoped
returned early at NONE. The faction tier is
recomputed only in the daily cycle
(NpcManager.recalcTier) from QUALIFYING citizens —
housed (bedRef set) + fed + paid — against the
locked thresholds (hamlet-at 5, town-at 10,
city-at 20). Tyler's capital: 3 citizens, 0 beds ⇒
qualifying 0 ⇒ tier NONE ⇒ empty queue ⇒ no house
ever starts ⇒ nobody is ever housed. A perfect
bootstrap deadlock, while §47's auto-plot and the
growth plan (SECURE_HOUSING first) ignored the
tier and made everything look armed. The audit
then walked the whole chain — bootstrap,
assignment, recruitment, materials, execution,
income — and closed every player-dependency it
found. Per-link verdicts:

LINK 1 — BOOTSTRAP HOUSES: FIXED. buildQueue
gained a 7-arg form threaded with the citizen
count and the HOUSED count (citizens holding a
bed assignment); the 5-arg form delegates with
0/0 and every HAMLET+ queue is byte-identical
with or without the counts (pinned by test). At
NONE — and only at NONE — the queue is
bootstrapHouses(citizens, housed) CITIZEN_HOUSE
projects: the unhoused deficit at 2 covered
citizens per house, rounded up (3 citizens /
0 housed ⇒ 2 houses; 5/4 ⇒ 1; housed ≥ citizens
or 0 citizens ⇒ none). Houses ONLY at NONE — no
shops, no doctrine overlays, no signature
building; anarchist still plans nothing at any
tier. checkAutoStart / checkAutoStartScoped no
longer early-return at NONE — the queue decides
(null tier still returns). The counts are
threaded at EVERY queue consumer so the
semantics are identical everywhere the planner
is read: both auto-start paths, §61's planned
reserve, directorSecureHousing's shortfall
contracts, the town needs report, queuedBill,
the AUTO-PLAN auto-approval, the town build
pass, the mayor's start-next-project, and the
hub's post-designation wake. NETTING LAW (the
one subtle call): the threaded count is the
HOUSED count, not bedCapacityOf. A completed
house is already removed from this queue by the
callers' completed-template multiset subtraction
(checkAutoStart, plannedReserve); bedCapacityOf
adds a further +2 per completed house, so
threading it would subtract every finished house
TWICE and stall the second bootstrap house
forever. §61 AMENDMENT: §61's "NONE tier ⇒ no
planned reserve" now reads — at NONE, a town
with unhoused citizens reserves its bootstrap
head's full bill; NONE with nobody unhoused
still reserves nothing.

LINK 2 — HOUSING ASSIGNMENT: FIXED. A completed
house mints untenanted TOWN-owned units
(PropertyData.createUnits, 2 per house), but the
only hands that ever set a citizen's bedRef were
a player's (the /npc hub "Assign bed" button),
the Phase-9 seeder's, and the hire path's
(NpcManager ~7092, fires only at hire time). A
Director town's FOUNDING citizens would have
stayed unhoused forever even with houses standing
— qualifying stuck at 0, ladder locked. New
NpcManager.directorAssignBeds runs inside
directorSecureHousing (both Director loops,
every decisions pass) immediately after the
auto-start, BEFORE the Companies-availability
gate — housing assignment never depends on the
contract rail being up. It matches untenanted
TOWN units of the faction to unhoused citizens
of the same town (a unit's blank town-id is the
capital; scope compared via
TownManager.effectiveTownId), skips §44 AI-OFF
towns' citizens, sets the bedRef to the unit's
project origin (fallback: the citizen's anchor),
and calls propertyOnBedAssigned — §52's own
grant — so tenancy/ownership land exactly as
they do for a fresh hire. §52's grant matches on
the raw town-id: in the capital case (blank =
blank) and the stamped-town case (town = town)
it fires in full; the ladder itself needs only
the bedRef, which is set unconditionally.
Director book line: HOUSE_CITIZENS.

LINK 3 — RECRUITMENT: ALREADY WORKED, verified,
not rebuilt. GrowthLoopMath.decide offers
GROW_POPULATION only when foodOk (foodDays ≥
reserve target, no deficit) AND freeBeds > 0 AND
the population target is unreached; execution is
hireCitizenForFaction in BOTH Director loops
(fee 50, directorCanSpend budget gate; the
leader-online pause triggers only above
director.online-pause-threshold 100, so the 50
fee never pauses on an offline leader).
processMigrationArrivals lands PENDING_ARRIVAL
migrants automatically — the leader message is a
notification, not an approval. The §62 fixes
feed it: once bootstrap houses complete and
Link 2 houses the founders, freeBeds > citizens
opens the gate and hiring runs hourly (§59)
with no player anywhere in the loop.

LINK 4 — MATERIALS AT NONE: FIXED TRANSITIVELY.
With the bootstrap queue visible (Link 1), the
existing rails reach it unchanged:
directorSecureHousing posts a shortfall buy
contract for the queue head (§21 pricing, §52
escrow-first, directorCanSpend caps); BuildEngine
stepping posts its own per-item shortfall
contracts as a project consumes stock; §50's
directorDeadlineImports fills unfilled Director
material contracts after director.
procure-after-days (2) at max(1.5× market,
contract price), treasury-paid, money burned,
goods into the material chest; §58 requisition
can pull from sibling towns of the faction.
No player chest-stocking is required at any
point — stocking only accelerates, which is
Tyler's stated model.

LINK 5 — ZERO-CITIZEN SPARK: PARTIAL, with a
NAMED GAP. Houses-standing + citizens-gone
re-sparks on its own: beds > citizens makes
GrowthLoopMath.decide's bedsOk true, GROW_
POPULATION fires, hiring resumes — no hook was
needed. The HARD-ZERO state (0 citizens AND 0
houses) has no spark: decide() pauses
recruitment at beds ≤ citizens, the bootstrap
queues nothing for 0 citizens (by design — the
bootstrap never builds ahead of people who
exist), and the only citizen-seeding in the
codebase is the Phase-9 NPC-faction seeder at
enable time. No natural hook exists in the
arrival system, so NO migration system was
invented: a Director town that loses its last
citizen while owning no completed house stays
dormant until a player hires or releases a
citizen into it. Named gap, accepted scope —
Tyler's target state starts from citizens who
exist.

LINK 6 — BUILD EXECUTION: FIXED. Projects
advance via live stepping (a spawned BUILDER
entity, or a nearby player) and §37's
awayWorkDaily (daily cycle, builder budget
workers.away-work.builder-blocks-per-day 200) —
but BOTH run exclusively through citizens
holding NpcRole.BUILDER, and directorAssignJobs
NEVER assigned it: INDUSTRIES is miner /
woodcutter / digger / farmer / fisher / hunter
and roleOfIndustry has no builder case. A
founding faction whose citizens were born
RESIDENTs could start a house and never place a
block — fixable only by a player hiring or
releasing a builder, or standing at the site.
(Tyler's capital is NOT in this state — Aerie
is a born BUILDER — but the autonomy promise
could not depend on the birth lottery.) The
Director now keeps a builder on the roster:
inside directorAssignJobs, when no ACTIVE
non-child BUILDER citizen exists AND (a project
stands active OR freeBeds ≤ 0), a "builder" want
is queued behind food security and ahead of the
general industries, and the assignment loop maps
it to NpcRole.BUILDER via the existing
setRoleInternal path (§44 per-town AI filter
applies as for every other role).

LINK 7 — INCOME (Tyler's 14:20 scope addition):
ALREADY WORKED, verified link by link; the seed
→ production hand-off is mechanical. (a) JOBS:
directorAssignJobs (ASSIGN_JOBS growth step,
both Director loops) re-roles RESIDENT citizens
into every missing industry — farmer/fisher
first when food is under the reserve, bakery
once farming exists — with no player in the
path; Link 6 completes the roster with BUILDER.
(b) PRODUCTION: §56's industryProduction is
purely role-based — staffedCitizens counts
ACTIVE non-child citizens of the town holding
the industry role; NO industry building is
required. Output (config director.
industry-output.<industry>): farmer → WHEAT,
bakery → BREAD, fisher → COD, hunter → BEEF,
miner → COBBLESTONE, woodcutter → OAK_LOG,
digger → GRAVEL, at director.
industry-output-per-worker (default 8) per
worker per day; food output deposits to the
food chest in full, materials to the material
chest within the reserved band, overflow waits
in the persisted stock ledger. §37 away-work
also yields real items into output chests daily.
(c) SALES: §56's industrySalesPass runs on
Director surfaces and sells ledger stock into
DivinityEconomy live (real market quantity
adjusts, treasury credited, §56 guardrails —
government floor/cap, 25%-of-day-start floor
clamp, 15% global ceiling) with the §51 shadow
market as the Divinity-down fallback; §50's
surplus exports cover physical chest surplus.
(d) STATE COMPANIES: FOUND_STATE_COMPANY
auto-founds for founding governments
(FactionDirectorMath.governmentFoundsState
Companies: fascist / collective / junta /
theocracy / monarchy / feudal / technocracy)
under VICEROY + budget caps. (e) THE HAND-OFF:
wages draw from the treasury on the daily beat
while sales land on the hourly decisions passes
— the town lives off its startup fund only
until its first staffed industry produces, and
from then on income is recurring. The reserve
floor remains the designed stall: a town that
cannot sell above its costs drains to the floor
and pauses spending. That is the economy
working, not a gap — Tyler's model is explicit
that startup money is the seed, not the income.

LADDER INTEGRITY. Tier thresholds (5 / 10 / 20)
are Tyler's locked numbers — untouched.
HAMLET / TOWN / CITY queues are byte-identical
to pre-§62 (pinned). The daily cycle still owns
tier recomputation; §62 changes what the queue
offers at NONE and who gets housed, nothing
about how tiers are earned: housed + fed + paid,
counted daily, exactly as before.

### 62 build totals + files

776 → **784 per variant** (+8: TownPlannerTest
§62 cases — NONE + 3 citizens / 0 housed ⇒ 2
CITIZEN_HOUSE and only houses, head bill = the
government's real bill; NONE housed ⇒ empty;
NONE + 0 citizens ⇒ empty; deficit rounding
(5/0 ⇒ 3, 5/4 ⇒ 1); anarchist NONE ⇒ empty;
HAMLET + CITY queues byte-identical threaded vs
unthreaded; §61 reserve covers the bootstrap
bills in order (first house, then second, then
nothing); the incident bill fully protected
under the threaded NONE queue). Both trees
green. Stage-only: jars RE-staged over
~/workspace/argutus-npcs/staged-planned-reserve/
(replacing the §61-only jars) with a fresh
SHA256SUMS.txt. Nothing deployed, no server
restarted, no GitHub push. Version NOT bumped:
1.5.20 / 1.5.20-hybrid1 — §61 + §62 ride one jar.

Files changed per tree (src/ identical except
the plugin.yml version line): MODIFIED logic/
TownPlanner.java (7-arg buildQueue +
bootstrapHouses + §62 javadoc), build/
BuildEngine.java (checkAutoStart /
checkAutoStartScoped threaded forms; NONE
early-returns removed), NpcManager.java
(housedOf / townHoused / autoStartFor helpers,
directorAssignBeds, directorSecureHousing
threading + assignment call, §61 reserve /
needs report / queuedBill / AUTO-PLAN queue
threading, directorAssignJobs builder want),
TownManager.java (townBuildPass + startNext
Project threading), gui/NpcHub.java (post-
designation wake threaded); TEST
TownPlannerTest (§62 cases appended).

## 63. Secular tourism — citizens travel to spend (NPCs 1.5.21 / 1.5.21-hybrid1, 2026-11-29, STAGED not deployed)

Tyler's orders, verbatim with times: 2026-11-29 14:20 EST — tourism
"for rp and also npcs to spend money"; 14:22 EST — returning tourists
should "sometimes mention where they visited and how it went";
14:21 EST tap + 14:23 EST — "Build secular tourism (§63) after
1.5.20 lands" / "build it". Built on the 1.5.20 (§61+§62) trees as
1.5.21; deploys only after 1.5.20 is live.

### 63.1 Foundations — what already existed (verified in code, not rebuilt)
- **The §16 money loop is the rail.** §16's spend was always
  HOME-town spending (PurseMath.route: services → owner, food →
  food store, goods → faction treasury). Faith §F13.5's "§16
  visitor tag" names the pattern: a visitor in a town spends from
  their purse into THAT town's economy. Pilgrims (Faith §F13) and
  cure-seekers (Races) already travel and spend on it; §63 adds the
  missing secular TRIP SOURCE, not a new money rail.
- **Honest travel**: exploration parties already price distance as
  time (ExplorationMath.travelDays over towns.exploration.
  blocks-per-day); caravans and parties already SIMULATE off-screen
  progress at the daily cycle (§37's stated pattern — no
  force-loaded chunks). §63 trips ride both.
- **Barks** (§24.2) are state-keyed local speech; the gazette
  (§24.1) is the faction event log. §63's RP layer is one new bark
  branch + one new event type on those systems.
- **The §52 town pool** (IndustryData pools, §58) is where a
  destination town's visitor income lands — the same account
  requisition compensation uses.
- Faith §F13.9 already calls other-faith temple visitors
  "tourists" whose purses feed the visitor loop. §63 is the
  secular twin: no faith required, no rite offered or faked.

### 63.2 The trip (logic/TourismMath + TourismManager, tested)
- **Generation** (daily pass; `tourism.enabled` default true):
  a FACTION-owned CITIZEN departs when ALL hold — purse ≥
  `tourism.min-purse` (40); state ACTIVE or IDLE (never ON_STRIKE,
  never PRISONER); adult; no active trip; cooldown served
  (`tourism.cooldown-days` 14, through its last day); home faction
  NOT in crisis (at war with anyone, or an active plague — a
  faction in crisis keeps its people home); seeded
  `tourism.daily-chance` (0.05). Standing exclusions from the
  codebase's own precedents: planted agents don't vacation,
  ambassadors hold their post, and a town's NPC mayor stays and
  governs (the exploration-party rule). Player-owned and
  company/band records never tour — a trip needs a home town.
- **Destinations** — towns with a DRAW, weighted (TourismMath.Draw):
  GREAT_PROJECT 4 (§30 GREAT_WORK/CATHEDRAL completed, attributed
  to the host-faction town nearest the project anchor — §30
  records are faction-level, so nearest-center is the honest
  attribution), CAPITAL 3, HOLY_SITE 3 (a completed TEMPLE town
  build, or a completed §30 CATHEDRAL anchored in the town),
  TOURNAMENT 3 (weight defined; see the gap below), MARKET 2
  (completed MARKET_HALL or MARKET_STALL), CITY 2 (CITY tier).
  Weights SUM across a town's draws; the headline draw (strongest
  single) is what the tourist talks about. Never the home town,
  never a town whose faction is at war with the tourist's, never
  a town of a faction in crisis, never a dissolved town or one
  with no known center. No eligible destination → no trip.
- **Phases** (persisted on the record; day-grained): OUT —
  travelDays by LocRef distance on the ExplorationMath rails
  (different world / unknown ground = no honest road, trip never
  starts); the citizen DESPAWNS at departure and the chunk-load
  respawn guard skips touring records, so they are actually gone.
  STAY — `tourism.stay-days-min/max` (1–2, seeded); each stay day
  spends TourismMath.dailySpend = min(purse, daily cap
  `tourism.daily-spend-cap` 15, purse ×
  `tourism.spend-fraction-of-purse` 0.25) out of the purse INTO
  the destination town's §52 pool — lodging, food and shopping in
  one §16-pattern transfer. A purse that can no longer cover a
  token spend (plan < 1) ends the stay early. If the destination
  dissolved mid-stay, the spend falls back to its faction
  treasury (the §16 goods-channel fallback) rather than
  vanishing. RETURN — the same travel days home; on arrival the
  citizen respawns at home, the cooldown starts, and the story
  layer fires (63.3).
- **The away beat (documented, not invented)**: the wage is
  UNCHANGED — same amount, same payer, union floor and dues as
  any day. The existing beat has no absence rule for ACTIVE
  citizens; only PRISONER and migration-transit (DISABLED)
  records leave the payroll, and a tourist is neither. What
  pauses while away is everything HOME-shaped: no food drawn
  from the home stores, no home §16 spending (the destination
  spend replaces both — the stay-day spend IS their food and
  lodging budget), no population-tier credit (they are not home
  to count), no strike progression (a failed wage waits for
  their return), and no away-work simulation (tourists join the
  IN_TRANSIT set, the §37 exclusion). The citizen admin fee
  still applies — they remain a citizen of the town.
- **Cadence**: the pass is invoked from runDaily AND from every
  Director decisions pass (§59), guarded by a dayIndex watermark
  in TownStore — it acts exactly once per day whichever surface
  calls first. Trips are day-grained like migration transit and
  parties; hourly passes never double-move a tourist.

### 63.3 The story (Tyler 14:22, explicit)
- **Trip-report barks**: on return, with `tourism.bark-chance`
  (0.4) the tourist gains a report line, fresh for
  `tourism.report-days` (3), which outranks role flavor in
  barkLine (grievance lines — unpaid wages — still outrank it).
  The verdict is keyed to the ACTUAL trip (TourismMath.
  verdictLine): the destination by name, the headline draw,
  nights stayed, the spend band (BARGAIN ≤ 40% of cap per day /
  FAIR / PRICEY ≥ 80%), and the road when it was hard (≥ 3
  travel days each way). Three phrasings rotate by seeded
  variant. A tourist mid-trip has no entity, so no bark can fire
  from the road.
- **Gazette**: one line per RETURNED trip at faction scope
  (NpcEvents type "tourism"; the detail carries citizen, home
  town, faction and destination names, so it lands in the home
  faction's gazette), capped at `tourism.gazette-max-per-day`
  (3) per day against spam. Departures and returns are also
  written to the home town's Director activity book (TOURISM).
- **Visibility**: arrivals increment a persisted per-town
  lifetime visitor count (TownStore.townVisitors), shown in the
  Town Needs GUI header and the /town needs text ("Visitors
  drawn so far: N") — a town can SEE that it draws tourists,
  mirroring Faith's per-temple traffic count.

### 63.4 Money integrity
Transfers only, end to end: purse → destination §52 pool (or the
dissolution fallback to its faction treasury). Spend is planned
against the live purse and clamped by cap and balance; the purse
can never go negative and no debt exists anywhere on the path.
The §16 audit was re-walked for the new call: TourismManager
credits exactly what it debits, to the cent, on every branch.

### 63.5 Documented gaps (named, nothing faked)
- **Tournament draw has no data source in this plugin.** The
  Tournaments sibling exposes purse-deposit seams to NPCs, not a
  host-town registry, so the TOURNAMENT weight (3) currently
  contributes 0 everywhere. The moment a hook exposes tournament
  hosts, the weight lights up with no further design work.
- **Holy-site facts are NPCs-side proxies.** The Faith registry
  (which temples are holy sites) is not exposed through
  FaithHook; §63 reads NPCs' own building records instead —
  completed TEMPLE builds and §30 CATHEDRALs. A player-designated
  temple that Faith registered but NPCs never built will not
  draw tourists until it also exists as a building record.
- **Individual road tolls are not charged.** In this stack,
  §24.6 tolls are levied on CARAVANS and routes, not on lone
  travelers; tourists travel the roads like any citizen. The
  "road trouble" verdict input is therefore distance (travel
  days), not tolls paid — if per-traveler tolls ever land, the
  verdict takes them as a second input.
- **The stay is simulated, not staged.** Consistent with
  caravans and exploration parties, the tourist is not spawned
  into the destination town (its chunks may be unloaded; §37
  refuses force-loading on principle). They are gone from home,
  their money arrives, the town's visitor count rises — the
  visit itself happens off-screen.

### 63.6 Files (per tree; src identical except the plugin.yml version line)
NEW logic/TourismMath.java (draws, eligibility, weighted pick,
spend plan, spend band, verdict + gazette wording), NEW
TourismManager.java (watermark pass, generation, phase
progression, pool crediting, story firing), NEW TEST
logic/TourismMathTest.java (15 cases). MODIFIED model/
NpcRecord.java (tour-* fields, pre-1.5.21 records read as home),
store/TownStore.java (townVisitors, tourism watermark + gazette
cap counters), NpcManager.java (manager field/accessor, the
away beat branch, daily + decisions-pass calls, away-work
IN_TRANSIT, chunk-load guard, bark report branch), gui/
TownHub.java + command/TownCommand.java (visitor count in the
needs views), resources/config.yml (tourism: section),
pom.xml + plugin.yml (1.5.21 / 1.5.21-hybrid1). Tests: 799/799
per variant (784 baseline + 15 new), both trees. Staged to
staged-tourism/ with SHA256SUMS.txt. Nothing deployed, no
server restarted, no GitHub push.

## 64. Village founding + village polities (NPCs 1.5.22 / 1.5.22-hybrid1, 2026-11-29, STAGED not deployed)

Tyler's orders, verbatim with times: 2026-11-29 14:36 EST —
"Allow npc factions to start from villager villages." Amendment,
14:38 EST — "Start all villager villages as a town tier type of
some kind that can be annexed, but not every village is part of a
faction but they can be annexed through money, force, religion,
food, etc other things i cant think of." Amendment 2, 14:41 EST —
"the city-state village builds their buildings around a culture
type which is determined by past or nearby faction types."
Correction to Amendment 2, 14:41 EST — "they copy and spread
culture, they arent a centre of culture." Church addition,
approved 14:45 EST — "make it so". Blank-building refinement,
approved 14:45 EST (a culturally blank village builds in vanilla
vernacular). Census fold-in, 14:45 EST — "fold in the rest of the
building types to fit into the npc director." Built on the 1.5.21
(§63) trees. Full design: VILLAGE-FOUNDING-DESIGN.md.

### 64.1 The villagers decision (a decision, not a gap)

Vanilla villagers are NEVER converted into plugin citizens,
deleted, conscripted, or paid. They are the village's people in
the fiction and its scenery in the mechanics. Everything §64
builds works around them: plugin citizens may live in the
village, hold its church, and be counted — villagers never are.

### 64.2 Formation: villages are preferred founding sites

The §42 formation survey (SiteSurvey.surveyCapital — deterministic
spiral, persisted cursor, daily generation budget, unchanged)
now also scans each candidate for a village (SiteSurvey.
scanVillage: bell + beds from chunk tile entities over a 3×3-chunk
footprint). The survey remembers the first suitable RAW site and
walks its window to the end; a suitable VILLAGE candidate wins
immediately (VillageMath.preferredSite, test-pinned). No second
search system, no second budget. A village whose footprint
intersects another faction's claims is blocked by the survey's
existing foreign-claim respect. FOUNDING-CLAIM PRICING, named as
the brief required: the capital's home chunk is the founding
claim — free under Factions' founding-claim law, exactly as a raw
founding; the remaining footprint chunks are claimed through
FactionsHook.claimForFaction on the normal rails (live tier
prices 25/40/50, claim caps bind), foreign-owned chunks are never
taken by a founding, and chunks past the claim cap simply stay
unclaimed wilderness around the town.

The founding union: when seeding lands on a village, the
village's stock record (beds, houses, bed refs), census and
church ride onto the capital's town record (villageOrigin =
true), the seeded purse folds into the treasury at face value and
the seeded food at the live BREAD price, and the event is written
to the Director book + gazette ("founded at the village of …").
No leaning is required — being born there is the union. The only
gift is geography: treasury, wages, Director and upkeep are
standard from day one; village loot chests are untouched and are
NOT faction stores unless the existing designation rails pick one.

### 64.3 The village polity substrate (Amendment, 14:38)

EVERY village registers as an independent VILLAGE-tier town on
discovery — by the formation survey or by a player walking in
(VillageManager discovery, §64.10: event-driven on arrival,
throttled to one scan per player per chunk per day).
The town record carries factionId "" (no allegiance), a
deterministic seeded name (§48 pool machinery), the bell as its
center, and a village-stock record: beds, houses, bed refs, the
building census, a modest purse (seeded 40–100) and food store
(seeded 20–50, capped by beds). The VILLAGE tier sits OUTSIDE the
population ladder (NONE/HAMLET/TOWN/CITY counts plugin citizens;
a free village's people are vanilla villagers). The purse refills
slowly from the village's own farm-surplus exports priced on the
§50 rail and capped daily (villages.export-cap-value) — abstracted
goods on the normal price rail, not a mint (VillageMath.
dailyRefill, computed from the actual census per §64.7). An
unannexed village stays free indefinitely: nothing decays it into
anyone's hands, and a daily rescan (loaded chunks only; unloaded
keeps the last count) only ever corrects its stock — destroyed
beds drop capacity on the next rescan.

Head start: village beds count as standing housing stock from
day one (NpcManager.bedCapacityOf adds the FREE village beds —
beds a citizen already holds as bedRef are never double-counted),
and §62's directorAssignBeds hands standing village beds to
unhoused citizens of the town directly. Village houses are NOT
§52 property units (no block map, no appraisal — the same named
exclusion as player-designated buildings): not sellable, not
§60-maintained.

### 64.4 Annexation vectors — per-vector verdicts

All leaning lives in one persisted ledger per village (per
faction, per vector), fed ONLY by real flows (VillageMath +
VillageManager; caps per vector in config):

- MONEY — BUILT. /town give <village> <amount> (leader-only)
  moves real treasury into the village purse; points scale with
  the gift against the village's stock appraisal (§52-style:
  beds × 25 + houses × 60, × villages.buyout-multiple): gifts
  totalling the full buyout price earn the full threshold.
- FOOD — BUILT. /town givefood <village> [count] delivers the
  edible stack in the giver's main hand into the village food
  store. Gratitude DECAYS daily (× villages.food-decay-per-day,
  default 0.90) — a single dump fades; sustained giving holds.
- RELIGION — BUILT on the NPCs side (see §64.6): while a
  faction's STATE FAITH holds the village church, that faction
  accrues daily. NAMED GAP: the church's inscription in the
  Faith registry as that faith's temple — and with it the §F11.1
  holy-site consequence and §F13 pilgrimage-destination status —
  does not exist, because neither FaithHook nor the ArgutusFaith
  plugin's public API exposes temple registration or a
  temple-by-location query. The church is tracked, judged and
  displayed entirely on the NPCs side until that hook exists.
- PROTECTION — NAMED GAP. The math exists (a capped vector in
  the ledger), but no shipped rail reports "a defense was
  resolved at this village" to the village layer: raid/siege
  resolutions surface in the war machinery per-faction, not
  per-village-place. No accrual is wired rather than a fake one.
- TRADE — NAMED GAP. The math exists; no caravan/market rail
  transacts with a village purse (the free-village export refill
  is the village trading with the world abstractly, and crediting
  it to a courting faction would be fiction). No accrual wired.
- BUILDING — BUILT. Completed BUILDING projects inside the
  village footprint are credited once each (persisted), valued at
  the §21 flat reference, points scaled by the needs modifier.
- KINSHIP — BUILT. Recomputed daily from residents: faction
  citizens whose bedRef is a village bed; children count double.
  The slowest, smallest vector by design.
- PROXIMITY — BUILT. Recomputed daily from the nearest town of
  each faction within villages.proximity-range-blocks (measured
  from the bell), linear falloff, CAPPED at villages.
  proximity-cap (default 30) — strictly below the annexation
  threshold (100): geography alone can never annex (test-pinned).
- FORCE — BUILT. Daily tracking of claim ownership over the
  footprint: a faction holding the CENTER claim plus a strict
  majority of footprint chunks for villages.force-days
  consecutive days earns the seizure right, re-judged live at
  execution.

Acceptance: peaceful union needs total leaning ≥ villages.
annex-threshold AND a lead of ≥ villages.annex-margin over every
rival (VillageMath.peacefulLeader, test-pinned) → §49 machinery
with the consent flag: no unrest, stock intact, annals record a
union. Forced annexation (force conditions met, any leaning) →
unrest for villages.unrest-days, an annals SEIZURE record, and
the seizer's peaceful leaning is ZEROED and peace-barred
permanently (VillageMath.zeroPeaceful + the peaceBarred list —
a barred faction is skipped by the peaceful judge entirely).
Execution runs through the existing §49 machinery: TownManager.
annexError/annexTown branch to the village path BEFORE any §49
judge reads the blank factionId (several §49 sites parse the
victim's factionId as a UUID — a free village would throw; the
branch is the fix, and TownStore's loader was patched to keep
factionless village towns at all). NPC factions act through
Director rails under §49's permission law exactly: pure-NPC
factions autonomous (max one village annexation per pass),
factions with ANY human member get a persisted PROPOSAL (the
§49 queue, cap 5, /npc approveannex / denyannex) and never
auto-execute. /town annex on a village shows the leaning state
FIRST (printVillage: stock, census, culture, church holder,
per-faction leaning with per-vector breakdown, force holder,
unrest) and the confirm step names union vs seizure honestly.
An annexed village becomes a town of the annexing faction via
the §49/§52 remapping: stock intact, purse + food fold into the
treasury at the live BREAD price, mayor seat vacated, tier
recomputed on the normal ladder — §62's bootstrap sees the
standing beds. Unrest enforcement surface, stated plainly: the
unrest flag is consulted by §63 tourism (an unrest village is a
crisis destination, never picked) and displayed on every village
surface; no Director relocation/recruitment gate was wired to it
in v1.

### 64.5 Culture — copied and relayed, never originated (Amendment 2 + correction)

Tyler's correction governs: "they copy and spread culture, they
arent a centre of culture." A village NEVER originates culture:
there is no seeded/native birth culture (the Amendment-2 draft's
deterministic seeded pick is REMOVED); a newly registered village
with no holder history and no nearby faction starts culturally
BLANK. Culture lives on the town record as per-government scores
fed by exactly two sources (VillageMath, VillageManager.
cultureBeat, daily):
- Heritage (past): while a faction holds the village, its
  government accrues villages.culture-heritage-per-day. After
  the holding ends, heritage decays very slowly toward a
  permanent remnant floor stamped by any holding of ≥ villages.
  culture-floor-days (floor = fraction of the holding's peak).
- Pressure (nearby): faction towns within range contribute daily
  proximity pressure (the proximity scan, feeding culture scores
  instead of leaning). A held village church adds pressure
  denominated in the HOLDING faction's government type (never
  the faith's, never the village's). The leaning leader bleeds a
  small contribution of its government.
- Relay (the spread half of the correction): a village carrying
  culture X contributes X-pressure to NEIGHBORING FREE VILLAGES
  at × villages.culture-relay-factor — weaker than a faction
  town, carrier not centre — and exerts NO pressure on faction
  towns. Influence originates at factions; villages relay.
Determination = argmax(heritage + pressure) at the daily cycle;
ties go to heritage (the past outranks the present). The flip
rule: pressure displaces an incumbent culture only when the
challenger's pressure ALONE exceeds the incumbent's
heritage-inclusive score × villages.culture-flip-margin
(default 1.5) sustained villages.culture-flip-days (default 7)
consecutive days; a flip never zeroes the old culture's scores —
it becomes heritage (archaeology). Annexation does NOT wipe
culture: allegiance changes only, the new holder's government
starts accruing heritage from day one, and a founding/annexing
faction inherits the copied culture as the town's local culture,
still denominated as the original faction's government type.
Style resolution is PER-TOWN (BuildEngine.styleResolutionFor):
a village-scope project builds in the town's culture government;
ordinary faction towns carry culture = founder's government
(blank culture field → commissioner resolution), so their
behavior is unchanged. All rates are config (villages.
culture-*).

### 64.6 The village church (approved 14:45 EST, "make it so")

The vanilla church (detected by its brewing stand) is the
village's standing religious site, UNCLAIMED at registration
(holder = none on the town record). Presence population =
plugin citizens RESIDENT in the village (bedRef there); vanilla
villagers never convert and never count — with no resident
citizens, the pulpit waits for a congregation and no faith can
hold the church. A faith earns the church at adherent share ≥
Faith's presence threshold (villages.church-presence-percent,
default 10 — the §F9 yardstick), adherents arriving only via
shipped rails (resident citizens' faith, read from NpcRecord /
FaithHook). Displacement: a challenger must meet the threshold
AND strictly exceed the incumbent's share → a CONTESTED
rededication interval (villages.church-contested-days, default
2) with presence accrual paused for both sides → the challenger
holds. A seizing faction rededicates by force toward its own
state faith (the §F4 trophy practice, carried inside the
seizure's contested interval). The church drives the RELIGION
annexation vector ONLY for faction(s) whose state faith is the
holding faith; if none, it drives no vector (it is still a
tourism draw, §64.8). Culture ruling: the church is never a
culture source — its architecture stays the village's, and any
pressure from it is denominated in the holding faction's
government type; an unclaimed church exerts and accrues nothing
(test-pinned). Parity: /town village, /town needs and the /town
annex display all show the church holder (faith name + the
state-faith faction if any, contested state included) via
VillageManager.churchHolderFactionLine. The Faith-registry
inscription gap is named at §64.4 RELIGION.

### 64.7 The building census (fold-in, 14:45 EST)

"No building stays scenery": at registration (and each loaded
rescan) the village's buildings are inventoried into the census
on the stock record. Detection basis, stated honestly: tile
entities carry the bell (civic anchor = the town center
reference — planning, leaning and culture ranges measure from
it), beds, the church (brewing stand) and the library (lectern);
a bounded block scan over the footprint's ground band counts the
workstations (smithing table / blast furnace / grindstone →
smithy, loom → shepherd, barrel → fisherman, smoker → butcher,
cauldron → tannery, fletching table → fletcher, stonecutter →
mason, cartography table → cartographer, composter → farms) and
farmland (farm plots = max(composters, ceil(farmland / 40)));
houses are bed clusters; animal pens are approximated from
livestock counts (≥ 4 animals → pens). Each type has its role on
existing rails: farm plots → food production + farmer workplace
+ Director food security; pens → livestock trickle + workplace;
shepherd → wool; fisherman → fish; butcher → food supply at
better yield; tannery → leather; fletcher → arrows; mason →
building material + vernacular repairs; library → §63 minor
draw + institution credit; cartographer → exploration credit +
minor draw; the bell → civic anchor. Two earn registry-level
status beyond a role, and only two besides the church: the
SMITHY registers as the town's smithing industry site (its
mechanical teeth are planning credit + the export refill — §56
industries are role-based, so a staffed smith citizen produces
whether or not a project built the smithy), and the BELL is the
town center reference. DIRECTOR PLANNING RULE: in an annexed or
founded-upon village the Director counts what already stands
BEFORE queueing — BuildEngine.completedCountForTown adds census
credit (smithy ≥ 1 counts as a standing SMITHY, library ≥ 1 as
a standing LIBRARY), so a village with a smithy never gets a
duplicate smithy project queued ahead of real needs. Village
buildings remain functional roles, NOT §52 property units. The
free-village refill is computed from the actual census (farms +
smithy refill faster than three houses and a well), and the
census shapes COURTSHIP: the needs modifier (villages.
needs-modifier, default 1.5) multiplies accrual of vectors
supplying what the village lacks — FOOD into a farmless village,
BUILDING/TRADE into a smithless one (VillageMath.needsModifier,
test-pinned).

### 64.8 Blank villages build in vanilla vernacular (refinement, 14:45 EST)

A culturally blank village resolves to VERNACULAR: builds use
the village center's biome palette (desert/badlands → sandstone,
snow/frozen → spruce + snow, taiga → spruce + cobble, savanna →
acacia, jungle → jungle + mossy cobble, default plains oak +
cobble — VillageMath.vernacularPalette). No §19 layout is
imposed and NO signature landmark is ever started in a blank
village (landmarks are cultural statements; BuildEngine refuses
the signature template outright, and the queue's bills are
vernacularized so contracts ask for the palette primary the
build actually consumes; a started project carries a vernacular
stamp so §52 appraisals price the palette too). This is
deliberately NOT a §19 table row: blank is the absence of
influence, not a designed culture. The moment a culture is
copied, the NEXT project builds in that culture's §19 row;
existing vanilla buildings are never restyled retroactively.
NAMED LIMIT: placement reuses the template geometry with the
palette substituted over it (walls/floors in palette materials,
structural stones in the palette secondary) — free-form organic
vernacular extension is not implemented. A held church adds the
scaled-down VILLAGE_SIGHT draw (weight 1) to §63 tourism for the
village, as do a standing library or cartographer's; tourist
spend at a free village lands in the village purse.

### 64.9 Files (per tree; src identical except the plugin.yml version line)

NEW logic/VillageMath.java (names/stock/leaning/acceptance/
seizure/church/culture/style — all pure), NEW VillageManager.java
(registration, discovery, daily beat, church + culture beats,
founding union, village annexation, Director village pass, gift
rails, leaning display), NEW TEST logic/VillageMathTest.java
(30 cases). MODIFIED model/Town.java (§64 fields, round-trip,
pre-1.5.22 maps load clean), store/TownStore.java (village day
watermark; loader keeps factionless village towns), build/
SiteSurvey.java (VillageScan + survey village preference),
build/BuildEngine.java (per-town style resolution, queue gov +
vernacularized bills, census planning credit, billForProject),
NpcManager.java (manager field/accessor, survey village capture,
founding-union call, bed capacity + village bed assignment,
§61 reserve + housing queues priced in the town's build gov,
daily + decisions-pass village calls), TownManager.java (§49
village branches + skip, holder-change hook), TourismManager.java
+ logic/TourismMath.java (VILLAGE_SIGHT draw, free-village
destinations, purse credit), command/TownCommand.java (village
briefing, give/givefood, annex village flow, list/needs guards),
resources/config.yml (villages: section), pom.xml + plugin.yml
(1.5.22 / 1.5.22-hybrid1). Tests: 830/830 per variant (799
baseline + 31 new), both trees. Staged to staged-villages/ with
SHA256SUMS.txt. Nothing deployed, no server restarted, no
GitHub push.

### 64.10 The discovery trigger (NPCs 1.5.37 / 1.5.37-hybrid1, 2026-11-30 — Tyler: "Fix the trigger.")

THE DEFECT (investigated 2026-11-30): as shipped in 1.5.22,
discovery ran only inside dailyVillages() — day-watermarked,
watermark stamped before the body — so it fired exactly once a
day at ~04:00, snapshotting whoever was online and standing in
a village at that second. §64.3 promised registration "by a
player walking in"; no arrival surface existed. A real village
(bell at -308, 67, 556, vanilla — 12 beds, ~11 villagers) went
unregistered through the only sweep ever run because nobody
was online at 04:00.

THE SETTLEMENT (named call): discovery is EVENT-DRIVEN with a
minute backstop — combination (d), with the backstop on the
per-minute tick rather than the Director decisions pass. The
decisions pass is contractually decisions-only
(DecisionCadenceMath's beat table bounds what its body may
reach); a world scan is not a Director decision and does not
belong inside that contract. The minute tick already exists as
the plugin's minute cadence and gives a finer backstop
(≤ 60 s) than the hourly pass would.

- TRIGGERS (NpcManager, all funnelling into the one throttled
  VillageManager path): PlayerJoinEvent (a player in a village
  at login registers it — the join is the arrival),
  PlayerMoveEvent on a chunk-boundary crossing only, judged at
  the DESTINATION (during the event the player still stands at
  the from-position), PlayerTeleportEvent (portals/teleports
  arrive without a move event), PlayerRespawnEvent judged at
  the respawn point. Backstop: minuteTick calls
  VillageManager.discoverAllPlayers() every minute — covers
  players already online when the plugin enables and any
  arrival shape not listed.
- THROTTLE (NEW logic/VillageDiscoveryMath, pure): one scan
  per player per chunk per day. shouldScan re-arms on a new
  chunk (the walk-in) or a new day; a repeat of the same chunk
  the same day does not even run the tile-entity sweep. A scan
  that throws leaves the player unmarked — a failed look never
  spends the day. Marks are in-memory; a restart re-arms.
- THE SPLIT: dailyVillages() no longer calls discovery. The
  watermark guards only the daily duties (stock rescan, census
  refill, leaning recomputes, church + culture, force
  tracking), byte-for-byte as shipped. Discovery never
  consults lastVillageDay — VillageDiscoveryMath's signature
  takes no watermark input, and that absence is the pin.
- UNCHANGED: registerVillage and its dedupe law (no new
  village within two footprints of an existing town center),
  the gazette shape ("found by <name>"), the formation-survey
  path, and every other §64 behaviour (leaning vectors,
  annexation, culture, church).

FILES: NEW logic/VillageDiscoveryMath.java; MODIFIED
VillageManager.java (discoverForPlayer/discoverAt/
discoverAllPlayers + throttle marks; discovery removed from
the daily beat), NpcManager.java (four @EventHandler arrival
handlers + the minuteTick backstop call), pom.xml + plugin.yml
(1.5.37 / 1.5.37-hybrid1). NEW TESTS logic/
VillageDiscoveryMathTest.java (7 cases) + VillageDiscovery
SeamTest.java (2 cases: manager surfaces + one @EventHandler
per arrival shape). Tests: 1085/1085 per variant (1076
baseline + 9 new), both trees. Staged to staged-villagefix/
with SHA256SUMS.txt. Nothing deployed, no server restarted,
no GitHub push.

## 65. Sustainability (NPCs 1.5.23 / 1.5.23-hybrid1, 2026-11-29, STAGED not deployed)

Tyler's orders (main chat): 2026-11-29 15:19 EST — "just make
it sustainable actually"; emphasis 2026-11-29 15:20 EST — "make
the cities sustainable so they can exist over time." Design
brief: SUSTAINABILITY-DESIGN.md. The target: at CITY scale (20
citizens) a competently run town breaks even or better on
OPERATING account — and not just in a good week: the emphasis
raises the bar to INDEFINITE persistence. The well-run reference
city carries a modest positive operating margin (+5–15%), and a
30-day bad-month stress ledger (named shocks) must end with the
city intact. Sustainability is EARNED: a badly run town still
drains and stalls at the reserve floor. No conjuring — every
income credit traces to real goods, real sales, real taxes,
rent, citizen spend, or tourism.

### 65.1 The audit (why the gap was smaller than the projection)

The capital growth projection priced the wage at its face:
20 citizens × 25/day = 500 out, against industry sales of ~26 —
a ≈ −450/day operating gap. The code audit found the projection
missed the §16 loop: a paid, fed faction citizen spends 80% of
income daily (`purse.spend-fraction-of-income: 0.80`; food 40 /
goods 35 / services 25), and PurseMath.route lands ALL of it in
the faction treasury the same day. The wage is therefore not a
25/day leak: the true per-citizen loop cost is the retained 20%
(citizen savings — by design; partially recovered later via rent,
the weekly purse tax, and death estates) plus the burned admin
fee (1/day). The honest pre-§65 city gap was ≈ −195/day, driven
by claim upkeep (~140/day, ArgutusFactions — EXTERNAL to this
plugin, carried as an external ledger line), the admin sink, the
retention drag, and thin industry income: at output 8/worker a
staffed worker grossed ≈ 4.4/day. §65 closes the gap from the
production side, per the brief's lever order. The 25/day wage is
NOT moved (§65.4).

Sell-through audit: the §56.3 caps are per item per faction per
day. At the fascist/collective 2% cap, a mid-size market
(day-start quantity ≈ 3,000) passes 60 units/item/day — LESS
than one day of tuned production — so the two most disciplined
governments could not sell what they honestly produced; backlog
accumulates in the stock ledger permanently. That is the one
locked table §65 moves (§65.4).

### 65.2 The reference ledgers (logic/SustainabilityMath, proven by SustainabilityMathTest)

Reference town: a FASCIST capital at CITY scale — 20 citizens,
19 staffing industries (material: 4 miners, 6 woodcutters,
3 diggers; food: 3 farmers, 1 baker, 1 fisher, 1 hunter),
1 civic hand (builder). Prices are the 2026-11-29 live Divinity
reads (cobblestone 0.47, oak log 0.74) with gravel at a
conservative assumed 0.35. Food industries feed the food chest
in full (resilience, not income — food surplus sales ≈ 0 in
practice). Claim upkeep 140/day is the external ArgutusFactions
line. Rent: town units priced at the §53 fascist cap (4) via
§65.3 lever 4. Tourism at shipped §63 rates (≈ +5/day for a
capital city — counted, not inflated).

GOOD DAY, healthy market (day-start quantity ≈ 6,000; the §65
4% cap passes 240 units/item):

  OUT  wages 547.5 (19 staff × 27.5 — the §57 fascist floor ×1.10
       — + 1 × 25) · admin sink 20 · claim upkeep 140 (external)
       · bought food 0                                    = 707.5
  IN   §16 spend-back 438.0 (0.80 × wages) · industry sales
       226.2 (cobble 123 × 0.47 = 57.8 · oak logs 184 × 0.74 =
       136.2 · gravel 92 × 0.35 = 32.2 — every line under its
       guardrail cap) · rent 80 (20 × 4) · tourism 5       = 749.2
  NET  +41.7/day — margin +5.9% of spend, inside the +5–15% band.

THIN-MARKET SENSITIVITY (quantity ≈ 3,000; cap 120/item): sales
177.4, NET −7.1/day (−1.0% of spend). Thin markets compress the
margin to ≈ break-even; the treasury buffer and the §65.5
runway rule carry those stretches. Named honestly: the margin
is market-dependent, by design.

BADLY RUN (same 20 citizens, Director AI off — industries
unstaffed, food bought on contract at 80/day, rents drifting at
the §52 default 2, no visitors): OUT 740 (wages 500 flat, admin
20, upkeep 140, bought food 80) · IN 440 (spend-back 400, rent
40, industry 0, tourism 0) · NET −300/day. From a 2,500 treasury
it hits the reserve floor in ~6 days and stalls in consolidation
/ strike-quit pressure exactly as before. Sustainability is
earned, not granted.

BAD MONTH (30 days on the good-day base, start treasury 2,500;
SustainabilityMath.stressMonth): named shocks — days 4–10 the
main output's (oak logs) price drops 40% (−381); days 9–15 the
food industries fail (the town's food reserve covers days 9–11;
§21/§50 contract food bought days 12–15 at 80/day, −320); day 12
a citizen dies and day 20 one quits (each a 3-day vacancy at
−9/day net — lost sales net of the saved wage-loop cost — plus
one 50 hire fee; replacements land days 15 and 23; population
and the qualifying count dip to 19 during vacancies, so CITY
flickers to TOWN mid-month and recovers — "recovering or held"
per the brief); days 22–28 a disrupted week halves industry
income (−792). Total shocks ≈ −1,647 against +1,251 of base
margin: month net ≈ −397, closing treasury ≈ 2,103 — above the
reserve floor (≈ 526 at the closing balance), minimum treasury
≈ 2,020, population and qualifying back at 20. The city ends
the bad month intact. The same month on the badly-run base ends
below the flat floor (pinned by test).

### 65.3 The levers (in the brief's order)

1. PRODUCTION VALUE — `director.industry-output-per-worker`
   8 → 28 (config default; §65.4). A staffed worker now produces
   a full NPC workday of goods (≈ 15/day gross at staple prices,
   before the §16 recovery) — still far below a player's
   gathering rate.
2. GOVERNMENT PRODUCTION CHARACTER — SustainabilityMath.
   govOutputMult, applied in industryProduction on the same
   multiplier seam as the §57 union state: fascist 1.10
   (production discipline), technocracy 1.10 (efficiency),
   junta 1.05 (drilled labor), collective 0.95 (equalized pace —
   its road is the low burn, §65.6), warband 0.90 (raider
   economy), all others 1.00.
3. SELL-THROUGH — fascist/collective market cap-pct 2 → 4
   (§65.4). 4% keeps them the tightest sellers in the §56.3
   table (oligarchy 12); the 70% floors, the universal 25%
   floor, and the 15% global ceiling are UNTOUCHED — the
   anti-crash law stands.
4. RENT AT CAP, ACTUALLY COLLECTED — RentPolicyMath.townRent:
   a TOWN-owned unit with NO owner-set rent, in a town whose
   Director AI is enabled, under a CAPPED §53 regime, is priced
   at the government's cap (the town acting as landlord under
   its own law — a Director behavior, gated on the town AI).
   Owner-set rents, FREE, SOCIALIZED, FORMULA and
   UNENFORCEABLE regimes resolve exactly as before.
5. RECOVERY RAILS — MEASURED, DELIBERATELY NOT TUNED. The §16
   spend fraction and splits are audit-locked (A-4); they
   already recover 80% of wages same-day. Named in this section
   as measured-and-untouched.
6. TOURISM — counted at shipped §63 rates (≈ +5/day for a
   capital city). Not inflated, not tuned.
7. THE WAGE — NOT MOVED. The gap closes without it (healthy
   +5.9%, thin ≈ break-even behind the runway guard).

### 65.4 Locked numbers moved (named, per the brief — silence would mean none)

- `director.industry-output-per-worker`: 8 → 28 (config
  default). Why: 8 was tuned when industry was a 1.5.18
  side-loop; at ~0.55/unit a worker grossed ≈ 4.4/day against a
  25/day wage, making the production road arithmetically
  impossible. 28 is the production-side fix the brief ordered
  first.
- §56.3 market cap-pct, fascist and collective: 2 → 4
  (MarketPolicyMath.defaultPolicy + config.yml market-policy).
  Tyler's 12:54 "fun to the max" table is the locked source.
  Why: at 2% a disciplined government cannot sell one day's
  honest production of its staple in a mid-size market —
  discipline read as poverty, not prudence (§65.1). Floors,
  the universal floor clamp and the global ceiling from the
  same table are unchanged.
NOT moved: the 25/day base wage; the §16 spend fraction/splits;
the §53 rent caps; the §56 floors and global ceiling; every
other government's cap.

### 65.5 Resilience — the runway rule (a Director priority rule, not new money)

SustainabilityMath.dailyNetBurn = citizens × (wage × (1 −
spendFraction) + adminFee) − yesterday's MEASURED industry
income (the §56 revenue books, day = dayIndex − 1, Divinity +
contract fields). runwayDays = treasury ÷ burn (burn ≤ 0 →
unbounded). GrowthLoopMath.decide gains the runway gate (config
`director.sustainability-runway-days`, default 30; 0 disables):
when the Dashboard's runway is below the threshold — and the
town is not already in consolidation/advisor mode — the plan
keeps SECURE_FOOD, SECURE_HOUSING, ASSIGN_JOBS and (VICEROY)
FOUND_STATE_COMPANY, and pauses GROW_POPULATION,
EXPAND_TERRITORY/QUEUE_CLAIM and QUEUE_INSTITUTION with a pause
reason naming the runway days, until the buffer rebuilds. Plan
gains a runwayMode flag; Dashboard gains the runwayDays input
(computed in NpcManager.dashboardFor). Turnover absorption is
the shipped housing slack + recruitment chain, modeled in the
stress ledger as a 3-day replacement lag. Price-swing
absorption is BOTH named mechanisms: the treasury buffer (this
rule) AND a diversified production mix at city scale (the
reference town sells three staples under three separate caps —
a one-good price shock costs it a third of sales, not all).

### 65.6 Per-government roads (SustainabilityMath.roadOf — asserted complete for all 11)

  fascist     production discipline — output ×1.10, a 70% price
              floor, volume sold carefully under a tight cap
  collective  the low burn — equalized wages, food ×0.90,
              socialized rent to the town pool, output ×0.95
  technocracy efficiency — output ×1.10, dynamic market caps,
              formula rents it cannot fudge
  oligarchy   trade margins — the widest cap (12%), free rents
              to 10, the landlord skim (easiest road)
  republic    rents + visitors — free rent to the 10 cap, an 8%
              cap, open visitor trade
  monarchy    tenant dues — capped rent plus the 25%
              player-landlord skim to the crown
  feudal      the monarchy's dues at a manor's pace — food
              ×0.95, liege skim
  theocracy   pilgrims — temple tourism, food ×0.90, guild
              stability (no strikes)
  junta       command economy — §58 requisition at 0%
              compensation cuts its food/material bills; unions
              banned; output ×1.05
  warband     minimal overhead — cheap hires (0.85), no purse
              tax, burst selling two passes a day, output ×0.90,
              food ×1.10 (hardest of the treasury governments)
  anarchist   no treasury to drain — faction-owned citizens do
              not exist; sustainability is personal, purse by
              purse (named honestly: no town loop to sustain)

### 65.7 Files (per tree; src identical except the plugin.yml version line)

NEW logic/SustainabilityMath.java (gov output multipliers +
roads, burn/runway, the operating Ledger + GoodLine, the
stress-month simulator), NEW TEST logic/SustainabilityMathTest.
java (8 cases: both ledgers, the thin-market sensitivity,
no-income-from-nothing, the bad month intact, the badly-run
month dead, runway math, government character). MODIFIED logic/
GrowthLoopMath.java (Dashboard + runwayDays, Plan + runwayMode,
the runway gate in decide), logic/MarketPolicyMath.java (the
§65.4 cap move), logic/RentPolicyMath.java (townRent), NpcManager.
java (dashboardFor runway from yesterday's measured industry
income, both decide call sites pass the threshold,
industryProduction gov multiplier, propertyRent town-as-landlord
pricing), resources/config.yml (output 28, runway key, cap
defaults), pom.xml + plugin.yml (1.5.23 / 1.5.23-hybrid1).
Tests updated for the named moves: MarketPolicyMathTest (table
+ worked caps), GrowthLoopMathTest (+3 runway cases),
DecisionCadenceMathTest + GrowthLoopMathTest (Dashboard
constructors), RentPolicyMathTest (+1 townRent case). Tests:
842/842 per variant (830 baseline + 12 new), both trees. Staged
to staged-sustainability/ with SHA256SUMS.txt. Nothing deployed,
no server restarted, no GitHub push — the batch waits for
Tyler's word, and the two §65.4 moves ride in it named.
## 66. Injury, healing & taverns (NPCs 1.5.24 / 1.5.24-hybrid1, 2026-11-29, STAGED not deployed)

Tyler's orders (main chat): 2026-11-29 15:33 EST — "let npcs get
injured and taken to a hospital/healing station to get healed";
2026-11-29 15:33 EST — "let them die after a couple times getting
injured." Recovery law settled 2026-11-29 15:34 EST — "they can
heal slowly on their own, hospital/healing station speeds it up."
Industry addition 2026-11-29 15:35 EST — "add it into industry as
well, so companies and individuals can setup hospitals to make
money" and "based on gov type." Tavern addition 2026-11-29 15:36
EST — "add taverns to industry as well"; clarification 2026-11-29
15:38 EST — "i meant, taverns get a bonus just like hospitals
speed up healing." Design brief: INJURY-DESIGN.md.

### 66.1 Injury — real dangers, no death dice

Each working citizen's day carries an injury chance set by the
danger of the work itself (logic/InjuryMath.dangerFor), times an
exposure multiplier from town facts (a force-held town ×1.5; a
faction at war ×1.5 for guards, ×1.15 for everyone else):

  HOT  0.018/day  MINER, DIGGER (underground industry)
       0.016/day  GUARD (arms; the hunter industry)
  WARM 0.010/day  WOODCUTTER, FISHER, BUILDER, HAULER
  MID  0.006/day  FARMER, BAKER
  COOL 0.002/day  SHOPKEEPER, BANKER, BROKER, TEACHER, HEALER,
                  PRIEST, AMBASSADOR
  —    0          RESIDENT (not working — never rolls)

Children, prisoners, the already-injured and citizens away on
§63 trips do not roll. Severity off one roll: MINOR 60% /
SERIOUS 30% / GRIEVOUS 10%. At §65's reference-city trade mix
(≈8 hot, 8 warm, 4 mid/cool of 20 citizens) the town sees ≈0.25
injuries/day — about 7 a month, nearly all temporary. There are
no random death dice anywhere in §66: death comes only through
§66.4's rule, judged on facts.

### 66.2 The injured state

Injury rides the citizen record (§63's field pattern, not the
NpcState enum — a citizen can be both ON_STRIKE-track and hurt,
and the record keeps the two apart): injCount (the permanent
mark), injDays (days of recovery left), severity, the care path
actually received, the care town and the serving station. While
injured a citizen does no work: excluded from §56 staffing, from
§37 away-work, from §63 departures. Their role is kept — they
return to it. The wage/food rule, NAMED (the brief demanded it be
named, not silently invented): the SICK-PAY RULE — the injured
EAT as usual (food draw unchanged); the wage pauses and a
half-wage sick stipend (`injury.stipend-fraction` 0.5, §57's
strike-stipend precedent) is paid by the usual payer; injury
days are EXCUSED — they never accrue unpaid days, never progress
a strike, never risk a quit. A stipended, fed, bedded injured
citizen still counts toward the tier ladder (housed + fed +
paid, §62's rule, with the stipend as the pay).

### 66.3 The healing station

A healing station is a completed HOSPITAL project — Director-
buildable (the planner queues one per town at TOWN/CITY tier,
§66 files) or player-designatable (`/npc` hub → Designate:
HOSPITAL; capacity = the build's counted beds). A built hospital
carries `injury.hospital-beds` (4) beds. A station is STAFFED
when the town has an ACTIVE, uninjured HEALER citizen; unstaffed
it still shelters (better than home, worse than treatment).
Transport is the §37 pattern: nobody teleports — a sister town's
staffed hospital is an OPTION on the same-faction road (§58's
kinship), priced at +1 road day in the recovery total, never a
requirement. Routing order: the government's preferred door
(§66.9), staffed home station, temple, unstaffed home station,
sister-town staffed station, home. The temple door: a completed
temple-family building (or a §64 village church) plus a PRIEST
in residence, NPCs-side exactly like §64's church (no Faith-
plugin surgery; the registry is untouched). The temple serves
the faithful — a citizen with a faith, and in a theocracy every
citizen of the state. Where each door is better: the hospital is
throughput and trauma (the fastest mend, the third-strike
gamble); the temple is the faith town's system (slower than a
staffed ward, faster than an unstaffed one, and the only door
some governments route first). A town may hold both; the §66.9
table decides which is tried first.

### 66.4 The mark — the third strike

The injury count is persistent and never decreases. Frailty:
each prior injury multiplies the next recovery by ×(1 + 0.5 ×
prior). THE DEATH RULE, in plain words: a citizen walks away
from two injuries. The THIRD injury kills them — unless a
staffed hospital or a temple takes them in, and even then
survival is a gamble: 0.25 + 0.5 × the government's care quality
(HealthMath's table, reused — §66 does not fork it) + the
government's triage bonus (Technocracy +0.10; fascist ≈0.60,
technocracy ≈0.80, warband ≈0.43). A hospital building WITHOUT
a healer does not carry the gamble — shelter is not treatment.
A FOURTH injury always kills; no building and no roll saves
them. The station's effect on the fatal odds is therefore
explicit: staffed care (hospital or temple) is the ONLY thing
that turns a third strike from certain death into a gamble, and
the gamble's odds are the care-quality formula above. Death
itself is the existing machinery — dieNaturally: the death
waterfall, the memorial ledger, succession and the annals. No
new death code was written.

### 66.5 Recovery — the settled law

Tyler's 15:34 law is the section's spine: baseline recovery is
natural and slow EVERYWHERE — no building, healer or transport
is required, and nobody stays injured forever. Care is an
accelerator, never a gate. Recovery days = severity base
(MINOR 2 / SERIOUS 5 / GRIEVOUS 10) × frailty × care multiplier
× government quality factor (1.2 − 0.4 × quality), +1 road day
when care is in another town:

  care path          day multiplier   SERIOUS, no prior, fascist (q .70)
  home               ×1.00            5 days
  station, unstaffed ×0.70            4 days
  temple             ×0.55            3 days
  station, staffed   ×0.35            2 days

A no-hospital town is therefore VIABLE — its people mend at
home, at the temple, or down the road — but slower and more
fragile: longer absences, and a third strike at home is death
where a hospital town rolls the gamble. Town healing capacity
is a Director/Town Needs fact (§66.7), planned like food and
housing, never a hidden gate.

### 66.6 Transport — nobody teleports

Care away from home rides the §37 clock, the same simulation
that carries tourists and exploration parties: the injured
citizen is simply elsewhere until they return, and the road
costs +1 day in the recovery total (§66.5). There is no carrier
entity and no chunk is ever force-loaded to move one — the
§37/§60 rule holds. Inter-town transport exists ONLY as the
§66.3 routing option (same faction, receiving station staffed,
a bed free); it is never a requirement, because §66.5's law
guarantees the home road always exists. A citizen injured while
their town has no care at all heals at home at the home rate —
slower, and (on a third strike) deadlier, but never stuck.

### 66.7 Surfaces — parity

Citizen panels (NpcHub roster + detail) and `/npc list` print
the SAME injury line (HealingManager.injuryLine): current
injury, severity, days left, care path, and the persistent
count; a healed citizen with a mark shows "Injuries survived:
N". Town Needs (TownHub panel + `/town needs`) gains a Care
section from the same NeedsMath.CareNeed record: hospital beds
standing/free, healer staffed or not, temple door open or
closed, citizens abed now, and the tavern's presence/state/
operator. Care is REPORTED, never gated: NeedsMath's allMet
verdict ignores it (pinned by test) — under §66.5 a hospital-
less town is not an unmet need, it is a slower town.

### 66.8 Healing as an industry

A station's operator is read off the §52 books: the largest
live investment position on the HOSPITAL project operates it
(companies and players invest through the existing /invest
rails — HOSPITAL and TAVERN join the planner queue, so they are
investable like any queued build); a designated station is its
designator's business; an unfunded public build is the TOWN's,
operated publicly. Citizens operate through the NPC companies
they run (§56.5) — §52 honestly has no personal citizen
position rail, so none is invented here. Fees are REAL transfers
on one rail, charged once per treatment: severity base (MINOR
10 / SERIOUS 25 / GRIEVOUS 50 — §65's prices, a serious injury
is a day's wage) × the government's fee posture. The payer is
the §66.9 split: patient purse and/or faction treasury, and
under anarchist mutual aid the town pool covers a broke
patient's remainder. A payer who cannot pay goes into NO debt —
the provider absorbs the shortfall; no debt machinery is
invented for a hospital bill. Home care charges nothing (there
is no provider). Fee destinations: the operator's own rail
(company treasury / player wallet), or the §52 town pool for a
public station and for the temple (the faith's upkeep fund),
where the §52 protocol pays the project's investors their
shares and the remainder reaches the treasury — operator income
and payer cost are the same coins from two sides, as §65
requires. Three doors, one recovery law: public station, private
clinic and temple all feed the same §66.5 recovery math; they
differ in speed (§66.5 table), in who is paid, and in which the
government routes first (§66.9) — never in the law itself.

### 66.9 The per-government healthcare table

Consistent with §53 rent, §56 guardrails, §57 unions and §58
requisition — the same governments, the same characters.
(Operate / patient share of fee / fee posture / temple routed):

  fascist      STATE ONLY / 0% / ×1.0 / no — state hospitals,
               treasury pays, private practice banned (private
               stations stand but are never routed a patient)
  collective   STATE ONLY / 0% / ×1.0 / yes, after the ward —
               state wards, free at the point of care, tax-funded
  technocracy  STATE ONLY / 25% / ×0.8 / no — state-run,
               efficiency-priced, data-triaged (+0.10 survival)
  junta        STATE ONLY / soldiers 0%, civilians 100% / ×1.0 /
               no — military triage: guards take beds first
  theocracy    FAITH FIRST / adherents 0%, non-adherents 100%
               at a secular station / ×1.0 / yes, first — the
               temple IS the system; offerings/tithe carry the
               faithful (state-borne on NPCs' rails)
  monarchy     MIXED / 50% / ×1.0 / yes — crown-chartered
               provision, the crown's charity covers half
  republic     MIXED / 50% / ×1.0 / yes — mixed provision,
               split payer, regulated fees
  feudal       MIXED / 50% / ×1.0 / yes — manor and church
               provision; dues already paid cover half the coin
  oligarchy    PRIVATE FREE / 100% / ×1.25 / yes — private
               clinics, patient pays, market prices
  warband      ANY / 100% / ×1.0 / yes — a camp surgeon if
               anyone bothers; coin or kind, no system
  anarchist    ANY / 100% / ×1.0 / yes — voluntary and mutual;
               the town pool covers a broke neighbour's share

### 66.10 Taverns — the parallel accelerator

Tyler 15:36: "add taverns to industry as well." Tyler 15:38:
"i meant, taverns get a bonus just like hospitals speed up
healing." A tavern is an ACCELERATOR building, parallel to the
hospital: the hospital speeds the body's recovery; the tavern
speeds the town's social economy. A TAVERN is a §56 industry
type on the hospital's rails: Director-built (planner, HAMLET
up, one per town — the ascetic doctrine removes it with the
market row, temperance being that doctrine's point) or player-
designated (capacity = counted seats); operated per the §52
books exactly like a hospital (§66.8's derivation). Staff: the
barkeep is a SHOPKEEPER citizen — the honest equivalent in the
existing role set; no new role is invented. Stock: a built
tavern draws `tavern.stock-food-per-day` (2) food units from the
town's real food chest daily — farm and baker supply, nothing
conjured; a dry chest or no barkeep means a CLOSED tavern and
no bonus that day. A §64 census tavern (brewing stand read per
§66.12's heuristic) keeps its own hours on the village's own
stock. THE BONUS, with its rates named:

  channel   no tavern                tavern open
  spending  §16 fraction 0.80        0.90 (bonus +0.10, cap 0.95),
            of income                  and the services share lands
                                         in the tavern till, not the
                                         generic services channel
  tourism   stay 1–2 days,           stay +1 day, stay-day cap
            cap 15/day                 ×1.5 (22.5); TAVERN is a §63
                                         draw (weight 2, level with
                                         MARKET); the spend lands in
                                         the till / village purse
  arrivals  growth chain ≤ 3         +1 chain round per pass, and
            rounds/pass                one bonus hire in the main
                                         pass — same fee, same gates

Trip-report barks: the tavern is a §63 headline draw ("the
tavern"), so returning tourists talk about it on the EXISTING
bark rails — flavor, not a new system.

### 66.11 §65 reconciliation

§66 was priced against §65's shipped economy and does not move
any of its numbers. (1) Injury volume at the reference mix
(§66.1) is ≈7 injuries/month in a 20-citizen city, of which
third-strike deaths are ≈0–1/month in the first year (counts
accumulate at ≈0.35/citizen/month; the gamble then saves most
of the rest in a hospital town) — inside §65's bad-month
envelope of 2–3 total losses/month, which already prices
deaths and quits from all causes. (2) Absence cost: ≈28
worker-days/month unassisted (≈1 worker out on a given day,
≈5% of production) against §65's +5.9% good-day margin — the
margin absorbs it in a no-hospital town and a staffed hospital
halves it (care table, §66.5); the runway rule (§65) already
pauses expansion when the buffer thins, whatever thinned it.
(3) Fees move money, they do not mint it: a treated injury
redistributes 10–62.5 (purse/treasury → operator/pool) inside
the same economy §65 audited; public-station fees land in the
§52 pool and return to the treasury net of investor shares.
(4) The tavern's spending channel raises the §16 return from
0.80 to 0.90 of wages in a tavern town, but the services share
(25% of spend) then lands with the tavern OPERATOR: a private
tavern is an honest leak from the treasury's loop (the
operator's business income — §65's no-tavern ledger stands as
the baseline), a public tavern keeps the coin in the pool. No
§65 figure is restated; tavern towns trade treasury margin for
arrivals and tourism exactly as §66.10's table prices it.

### 66.12 Government posture for taverns — the named decision

DECISION: taverns run UNIFORM — no per-government tavern table.
Named, not an oversight: (a) the healthcare table exists
because governments genuinely differ on who may heal and who
pays for care; no order Tyler gave differentiates governments
on drink, and inventing eleven temperance postures would be
§66 writing law Tyler never made. (b) The one doctrine that
speaks to it — ascetic — already acts (the planner removes the
tavern with the market row, §66.10). (c) Every government keeps
its character through the rails that already exist: who may
OPERATE follows §66.8's §52 derivation everywhere, and a
government that wants no private taverns has the §53/§56 tools
it already has. If Tyler later wants temperance law, it slots
in as a GovCare-shaped table beside §66.9 without touching the
accelerator math. Census note (Tyler 15:36): a free village's
tavern earns its purse on the §63 rail (tourist spend, with the
tavern bonus, lands in the village purse), and the §64 census
credits a standing tavern to the Director like the smithy —
completedCountForTown grants the TAVERN credit to village-
origin towns, so no duplicate is ever queued. The census reads
a tavern as: a second brewing stand in the village, or a
brewing stand among ≥3 barrels (the first brewing stand is the
cleric's — the church). Named heuristic, stated here: the
census never credits a building it cannot point at.

### 66.13 Files (per tree; src identical except the plugin.yml version line)

NEW logic/InjuryMath.java (danger table, exposure, severity,
recovery math, the third-strike rule, fees, the 11-government
GovCare table), logic/TavernMath.java (the three accelerator
channels), HealingManager.java (stations from completed
projects + §52 operator derivation, the daily pass — recovery,
tavern stock, injury routing, fees — and the parity summaries),
TEST logic/Section66Test.java (20 cases) + NeedsMathTest care
case. MODIFIED model/NpcRecord.java (injury fields, absent-safe),
store/TownStore.java (lastHealingDay watermark), logic/
Templates.java (HOSPITAL 9×7×4 + ward beds, TAVERN 7×5×3 +
barrels/brewing stand), logic/BuildMaterials.java (both bills),
logic/TownPlanner.java (TAVERN HAMLET+, HOSPITAL TOWN/CITY),
logic/BuildingValidator.java (designated capacity: beds/seats),
logic/TourismMath.java (TAVERN draw + DestFacts.tavern),
TourismManager.java (injured don't travel; tavern stay/spend;
till routing), logic/NeedsMath.java (CareNeed + Report.care),
NpcManager.java (healing manager + daily/decision calls, the
sick-pay wage branch, §66.10 spend channel in the wage loop,
staffed/away-work exclusions, growth-chain tavern round + bonus
hire, designate builder-id, needs report care), build/
SiteSurvey.java (tavern census heuristic), build/BuildEngine.
java (TAVERN census credit), gui/NpcHub.java (citizen injury
lines; HOSPITAL/TAVERN designatable), gui/TownHub.java (Care &
Tavern needs row), command/TownCommand.java (Care section),
command/NpcCommand.java (/npc list injury line), resources/
config.yml (injury + tavern sections), pom.xml + plugin.yml
(1.5.24 / 1.5.24-hybrid1). Tests: 863/863 per variant (842
baseline + 21 new), both trees. Staged to staged-injury/ with
SHA256SUMS.txt. Nothing deployed, no server restarted, no
GitHub push — staging only, per batch discipline; §66 rides
the next cumulative train with §65 (1.5.23) on Tyler's word.

## 67. Interface parity — one law, both doors (NPCs 1.5.25 / 1.5.25-hybrid1, 2026-11-29, STAGED not deployed)

Tyler's order (main chat, 2026-11-29 16:06 EST): "Fix them all."
The full interface-parity audit of 2026-11-29 (parity-audit-
20261129.md; per-plugin evidence parity-audit-parts/npcs.md)
found 54 violations in NPCs (V-01…V-54) plus three twin-tree
divergences (D-1…D-3). §67 closes all 54: every surface now
exists on both legs — GUI panel and text command — running the
SAME manager calls, the same data, and the same gates. No rule
changed anywhere; where the legs disagreed on strictness, the
stricter or audit-canonical rule won and is named below. New
GUI surfaces that need a typed name ride a chat prompt
(gui/ChatPrompt.java: the next chat message is the answer,
"cancel" abandons, the callback runs on the main thread).
Where a GUI cannot take a free number, it steps a fixed ladder
printed on the button (logic/GuiSteps.java — the house
constrained-parameter pattern; the constraint is disclosed,
never hidden).

/npc core. V-01: the hire row iterates NpcRole.values()
filtered !isWorkerRole() — HEALER and PRIEST citizens are
hireable in the GUI, as they always were by text. V-02: /npc
list prints the GUI roster (NpcHub.visibleTo — yours, alive),
not every record on the server. V-03: /npc standing prints
the Standing panel's data (NpcManager.standingPanelLines —
infamy, outlaw, debt, bounties, faction Dread/tier/pull); the
contribution math's one home is now /npc politics on BOTH
legs (the GUI Politics panel already led with standingLines
for NPC-faction members; bare /npc politics prints the same
stack), and the politics record message points there. V-04:
the citizen detail actions exist as text — /npc bed|zone|
chest|recall|fire <name>, resolving among the same visibleTo
set the GUI shows. V-05: /npc payroll prints the Payroll
panel's lines (NpcHub.payrollLines). V-06: /npc town prints
the Town & Roads summary; cancelproject / approvecompany
<industry> / memorials / departures run the panel's calls.
V-13: the Marry panel's eligibility widened to the MANAGER
rule — Tyler's settled Q1 law (2026-11-27: ANY adult NPC, any
role, any faction) — CITIZEN or WORKER, partner blank, not
child/elder, not DEAD/QUIT; the narrower GUI filter was the
bug, so here the audit-canonical rule beat the stricter leg.
V-14: the Family panel gains an Heir picker (player-lineage
records → designateHeir). V-15: Ambassadors and Support/
Stance panels (appoint/expel by faction picker; support
amounts step the GuiSteps ladder; civil-war stance buttons).
V-16: pending marriage transfers are listed and approved in
the Family panel. V-17: Courtship panel — propose (online
players), accept, divorce. V-18: foster out (child → host
faction picker) and foster approve, in-panel. V-19: the
Family panel shows the line's arms and a Claim shield button;
the painting code moved to NpcManager.paintArmsShield, which
/npc heraldry shield also calls. V-20: the Dynasty button is
reachable (kept at slot 49; Back moved to 53; transfers,
heir, courtship took 50–52) and prints the dynasty line.
V-21: /npc requests list shows citizen + shadow postings and
the infrastructure queue WITH ids; deliver <id> runs
claimRequest on whichever board holds the id. V-22: the
Requests panel gains a Pilgrimage button (citizen picker →
site prompt → filePilgrimageRequest). V-23: /npc health
quarantine|care flip the same plague-state fields the Health
panel flips, only during an active outbreak. V-24: the
Director panel gains target/budget-cap/action-cap cycle
buttons and a Plan viewer over the 16 PLAN_TEMPLATES.
V-25: Politics panel decide items run officerDecideRequest.
V-26: see V-15. V-27: the Ideology panel gains a campaign-
government cycle and a purge-target cycle; the counter-
propaganda defense is set ABSOLUTELY on the GuiSteps ladder
(disclosed on the button) where text takes a free amount —
the manager call and its gates are unchanged. V-28: the
Espionage panel gains a "+100/day" sweep step alongside the
existing step (text still takes any amount). V-29: project
rows gain supplier/contractor pickers and rededicate; shift-
clicking Propose asks partners then dedication in chat and
files createGreatProject with real values instead of "", "".
V-30: the hub menu carries the server counts /npc info
prints.

The LARGE text families (built new, on the GUI's own manager
calls). V-07: /npc store material|food (the chest you look
at) / plot / prison / cancelmode on the owner-key store, and
/town store <town> material|food|plot for the per-town store
— same store maps, same locRef values. V-08: /npc designate
<type> and /npc point <name> now EXIST (the GUI lore cited
/npc point; it was vapor) — designateBuilding and setPoint,
the ten §66-inclusive types. V-09: /npc transport mark a|b,
build road|bridge|tunnel|subway|sea|port, on the same
BuildEngine calls and cost gates as the Transport panel
(the sea leg asks for the route's name in chat, as the panel
asks in its prompt). V-10: /npc route list|toll|convert|
ship <id8> <tier>|blockade — cycleToll, convertRoute,
startShipBuild, blockadeRoute by 8-char id prefix. V-11:
/npc transport request commission|extension|transit creates
infrastructure requests (createInfraRequest, escrow as the
panel escrows), and /npc requests approve|deny <id> runs
resolveInfraRequest. V-12: /npc prisoners list|policy|jail|
work|release|execute (two-step, armed per player)|thrall|
swap (split-point name resolution)|acceptswap|ransom — the
Prisoners panel's manager calls, including the §38 two-step
release it shares with the panel's own arm.

/town. V-31 (§48 — Tyler's locked law): GUI founding no
longer dispatches an empty name. The Found button asks for
the name in chat, judges it with TownNameMath.normalize +
TownManager.townNameError — the text door's exact rule —
shows it on the confirm panel, and re-judges it at execution
before dispatchFounding spends the charter. V-32: town
detail gains Rename (chat prompt judges the name, the armed
button executes renameTown). V-33: an Annex panel lists
every foreign town/village with annexError fresh in the lore
and village consent wording; two-click confirm runs
annexTown. V-34/V-35: a Villages panel carries the briefing
the text prints (beds/houses/purse/food, census, culture,
church holder, unrest, force holder, leaning lines) and the
give doors (100/500/1000 treasury gifts; food = the main-hand
stack, as givefood). V-36: dissolve arms IN the GUI (two
clicks, same dissolveTown) instead of dead-ending to text.
V-37: citizen reassignment aligns to the TEXT rule — the
audit-canonical leg: destination is any own-faction town
(picker panel), gate is leader OR mayor of the source OR
the destination town (exactly /town assign's gate); the
GUI's old leader-or-source-mayor-to-my-town-only rule is
retired. V-38: the mandate cap cycles ADVISOR → STEWARD →
VICEROY in the town detail (setMandateCap).

/merc. V-39: hire term and ROE are GUI state (GuiSteps
ladders 7/14/30/60 and the three ROE tokens); quotes follow
the selection; FIELD_SERVICE opens an enemy-faction picker
and signs hireBand with the named enemy — and the GUI now
applies the text door's war-signature gate (leader/officer)
to garrison, field and fleet faction signatures, as /merc
hire always did. V-40: Fleet buttons (Blockade → enemy
picker; Convoy → company-or-faction hirer; Port guard →
faction hirer, "home port") run hireFleet with /merc fleet's
exact resolution. V-41/V-42: contract rows open a detail
panel — Renew +7/+30, Release behind a two-click arm —
through renewContract/releaseContract with the contract's
own hirer resolution (MercCommand's hirerForContract logic).
V-43: right-clicking an offer DECLINES it (answerOffer
false). V-44: the Found panel's button asks the name in chat
and calls foundBand. V-45: citizen roster heads in the
Captain panel raise officers by name (setOfficer), as /merc
band officer does. V-46: right-clicking a sellsword head
releases them (captainReleaseMember — player members, as
text). V-47: the Deposition item calls the vote
(callDeposition) and, while a vote is open, carries YES/NO
buttons (castDepositionVote).

Property, backup market, unions. V-48: own-unit lore now
discloses the shift-click town buyback (0.8× appraisal) that
the handler always had. V-49/V-50: the Investments page runs
the flow — Invest (personal) and Invest (company, leaders
only; a company picker when you lead 2+) → town → the town's
queued project templates (townNeedsReport) → amount ladder
50/100/250/500/1000 → NpcManager.invest / investCompany, the
/invest calls themselves. V-51: the backup market gets its
hub (gui/BackupMarketHub.java) — balance, snapshot age, the
price board, quantity stepping, buy/sell/sell-hand through
BackupMarketCommands' trade methods behind the shared
gateError (the outage/begin-outage gate extracted from the
text door, so both legs judge it identically); bare
/backupmarket opens the GUI and the NPC hub links to it.
V-52/V-53: the unions get their hub (gui/UnionHub.java) —
locals list with mine/all toggle (the /union list data:
state, members, fund, arrears, content days) and a Settle
button running unionSettleFor, the /union settle call; bare
/union opens it (/union info stays text).

V-54: completions and help. /town completes town names
(own-faction for its verbs, all towns for annex, village-
scope for village/give/givefood), citizen names for assign,
candidate names for appoint/vote, mandate levels, and the
new store verb. /merc help names fleet. /npc completes the
new families (payroll/town/store/designate/point/bed/zone/
chest/recall/fire/route/prisoners/health), eligible names
for marry, lineage names for heir, ambassador appoint/expel
names, transfer approvals, foster children/hosts, online
players for propose, project id prefixes, and request ids
for deliver/approve/deny; /npc help describes the standing
panel truthfully and lists the new families.

D-1/D-2/D-3 (twin-tree §66 port): already resolved by §66
itself — both trees carry HealingManager/InjuryMath/
TavernMath at 863/863 before this section; §67 changes
nothing there and the trees leave this section in sync
(src diff = plugin.yml version only, as always).

Companies 1.3.4 delivery rail (NPCs half). Companies added
Contract.stampDelivery(String originTown, String
deliveryPoint); NPCs stamps Director-posted delivery
contracts so the listings can show Origin/Deliver-to and the
deposit-only chest guard can engage. CompaniesHook resolves
the method in its OWN try/catch (findStampDelivery) — a
pre-1.3.4 jar yields null and the stamp silently does not
happen; the hook's main resolve() is untouched, so the hook
can never cache-fail over the stamp. Stamp sites (origin =
the capital Town's name; point = that town's store entry,
passed through as-is): directorSecureFood → "food";
directorSecureHousing → "material"; postFlavorContracts →
food or material by the item's flavor; BuildEngine's
shortfall poster → "material" of the project's town.
Deliberately NOT stamped: the NPC-company POST_BUY_CONTRACT
in NpcManager — a company poster has no TownStore delivery
chest; if Companies wants a company-home point later, that
is a new ruling, not this rail.

Files: gui/ChatPrompt.java (new), gui/BackupMarketHub.java
(new), gui/UnionHub.java (new), logic/GuiSteps.java (new),
gui/NpcHub.java, gui/TownHub.java, gui/MercenaryHub.java,
gui/HousingBoard.java, command/NpcCommand.java, command/
TownCommand.java, command/MercCommand.java, BackupMarket
Commands.java (gate extraction + GUI delegates), Union
Commands.java (hub door), NpcManager.java (standingPanel
Lines, paintArmsShield, stamp helpers), build/BuildEngine.
java (shortfall stamp), hook/CompaniesHook.java (stamp
seam), ArgutusNpcs.java (wiring), pom.xml + plugin.yml
(1.5.25 / 1.5.25-hybrid1). Tests: 872/872 per variant (863
baseline + 9 new: Section67ParityTest pins the GuiSteps
ladders and the V-01 citizen-role set; CompaniesHookStamp
Test pins the stamp seam against 1.3.4-shaped and pre-1.3.4-
shaped stubs). Staged to staged-parity/ with SHA256SUMS.txt.
Nothing deployed, no server restarted, no GitHub push —
staging only; §67 supersedes 1.5.24 in the cumulative train
Tyler ordered released "all at once" (2026-11-29 15:39 EST).

### §67 addendum — re-audit mop-up (NPCs 1.5.26 / 1.5.26-hybrid1, 2026-11-29, STAGED not deployed)

The interface-parity RE-AUDIT of the 1.5.25 build (fresh auditors,
fixed code) closed 52 of §67's 54 and found 3 new divergences on the
surfaces §67 itself added. This addendum fixes exactly those five,
plus one cross-plugin hook addition. Nothing else moves.

- **V-22 (residual) — pilgrimage filing.** The GUI picker iterated
  `visibleTo(p)` CITIZENs and always filed with an empty site; the
  text leg resolves ANY record by name and takes an optional [site].
  The picker now iterates `manager.records()` — the text leg's set,
  any kind, any owner — and the click asks for the site in chat
  (house ChatPrompt pattern; 'none' files with no named site). One
  manager call (`filePilgrimageRequest`) underneath, unchanged.
- **V-28 (residual) — espionage sweep amounts.** The GUI offered
  +25/+100 steps only; text takes any amount. The Espionage page
  gains "Set sweep amount…" (chat capture, parsed exactly as text,
  0 stops) calling the same `fundSweep`. The steps stay as
  convenience; the free amount is no longer text-only.
- **NEW-1 — Approve next project.** The town detail's button had no
  text twin. `/town startproject <town>` now calls the same
  `TownManager.startNextProject`, and the gate moved INTO that
  method: `canManage` (faction leader or this town's mayor) is
  judged at the one start path, so the panel and the text leg can
  never disagree about who may start a town project.
- **NEW-2 — /town store gate.** The text leg required only faction
  membership while the panel rendered under `canManage`, and
  `storeFor(t)` writes were ungated. All designation writes (panel
  chest/plot buttons and `/town store`) now route through
  `TownManager.designateStore(t, f, actor, kind, locRef)`, which
  judges `canManage` before writing. Stricter leg won; the locRef
  resolution (chest at gaze / own position) stays a surface concern.
- **NEW-3 — commission ship.** Text checked ownership but not route
  state; the GUI handler checked state (at render) but not
  ownership; `BuildEngine.startShipBuild` was ungated. Both legs
  now call `NpcManager.commissionShip(p, route, tier)` — beside
  cycleToll/convertRoute/blockadeRoute — which enforces BOTH:
  the clicker's faction owns the route AND its state is NEEDS_SHIP.
- **Hook addition (for Tournaments) — `NpcManager.citizenNames(UUID)`.**
  Display names of a faction's living citizens (kind CITIZEN,
  FACTION-owned, not DEAD/QUIT), in record order. Additive only —
  no existing signature changes; the filter lives in the pure
  `logic/CitizenRoster` seam. Tournaments' hook resolves the method
  reflectively in its own try/catch and degrades to an empty list
  against older builds (their re-audit V13 residual: champion
  tab-completion had no enumeration to complete from).

Named conservative defaults: the pilgrimage picker excludes nothing
the manager itself would refuse (the manager files for any record);
the town gates unify on the GUI's stricter `canManage`, never on
the text leg's weaker membership test.

Files: gui/NpcHub.java (pilgrimage picker + site prompt, sweep
amount prompt, commission-ship handler), gui/TownHub.java (store
writes + start-project call through the gated paths), command/
NpcCommand.java (route ship through commissionShip), command/
TownCommand.java (store through designateStore; startproject verb
+ help + completion), NpcManager.java (commissionShip,
citizenNames), TownManager.java (designateStore; startNextProject
actor gate), logic/CitizenRoster.java (new), pom.xml + plugin.yml
(1.5.26 / 1.5.26-hybrid1). Tests: 875/875 per variant (872
baseline + 3 new: Section67AddendumTest pins the CitizenRoster
filter and the canManage predicate; the Bukkit-bound call paths
carry no unit seam, as with §67's other manager-resident gates).
Staged to staged-parity/ with SHA256SUMS.txt; 1.5.26 supersedes
1.5.25 in the cumulative train. Nothing deployed.

### §67 addendum 2 — pre-deploy fix wave (NPCs 1.5.27 / 1.5.27-hybrid1, 2026-11-29, STAGED not deployed)

Tyler ordered a fresh full interface-parity sweep of the mop-up
code before the cumulative train ships ("Pre deploy, run an
audit") and ruled B: fix all 56 fleet-wide findings first. The
NPCs share is six items (PD-1…PD-6). Nothing else moves; no gate,
price or manager rule changes — every fix aligns a door with the
parser/manager law already in force.

- **PD-1 (residual) — pilgrimage picker cap.** The §67-addendum
  picker iterated the correct set (`manager.records()`) but broke
  silently at 45 heads. It now pages on the house pattern (the
  Gazette's per-player page state, generalized: page state per
  panel key, Prev/Next arrows carrying `§8pg:<key>:<dir>` lore,
  page math in `logic/GuiSteps`). Every record is reachable.
- **PD-2 — pilgrimage completion.** Tab completion for
  `/npc requests pilgrimage` offered CITIZENs only while the
  parser and the GUI accept any record; it now offers the full
  record set the parser resolves.
- **PD-3 — NpcHub silent truncations (grouped).** Every capped
  list/picker in NpcHub now pages on the same pattern: roster
  (workers/citizens), payroll rows, standing outlaws, town
  company approvals, memorials, departures, Director briefing
  lines, NPC-faction overview, politics lines, ambassadors
  (appoint + expel strips), ambassador target picker, politics
  faction picker, ballots (lines + vote buttons), ideology
  (lines + target picker), espionage (lines + agents + targets),
  transport routes, prisoners, family households, marry picker,
  heir picker, marriage transfers, courtship (propose list +
  the shared foster sequence), foster hosts, requests (citizen +
  shadow boards as one sequence, and the infrastructure queue),
  Great Projects list and the project-company picker. The one
  exception is the Politics decide strip (9 slots, no free nav
  slots in its panel): beyond 9 pending it renders an explicit
  overflow pointer to the full text leg
  (`/npc politics decide <id> approve|deny`) — the Town Needs
  overflow-indicator precedent, never a silent cut.
- **PD-4 — the other hubs (grouped).** Same pattern in TownHub
  (town list, election Vote buttons — every candidate reachable,
  Appoint-Mayor candidates, town citizens, annex picker,
  villages), MercenaryHub (board, captain roster + offers,
  contracts, enemy picker), HousingBoard (board units,
  investments rows, invest company/town/project pickers),
  UnionHub (locals) and BackupMarketHub (tradeable items).
- **PD-5 — empty completions.** Tab completion now offers what
  the parsers accept at: `/npc spy plant|recall|mission|report`
  (plantable citizens by plantAgent's own rule, your agents,
  faction names), `/npc politics decide` (your faction's pending
  request ids; approve|deny follows) and `support|recognize|
  mediate` (NPC-faction names), `/npc ideology view|campaign|
  stop` (faction names), `/npc director plan add` (the template
  set — now ONE canonical list, `GuiSteps.PLAN_TEMPLATES`, read
  by the hub picker and the completion alike), and
  `/merc band officer|release` (your band's member names —
  officer also offers citizen-roster names, release only the
  sellsword members captainReleaseMember resolves).
- **PD-6 — dead verb removed.** `/npc project allocate` did
  nothing but re-print the project list, yet help, the usage
  string and tab completion all advertised it. The verb is
  removed from all three (and its no-op case with it); no
  allocation act was invented.

Files: logic/GuiSteps.java (page math + PLAN_TEMPLATES),
gui/NpcHub.java, gui/TownHub.java, gui/MercenaryHub.java,
gui/HousingBoard.java, gui/UnionHub.java, gui/BackupMarketHub.java,
command/NpcCommand.java, command/MercCommand.java, pom.xml +
plugin.yml (1.5.27 / 1.5.27-hybrid1). Tests: 879/879 per variant
(875 baseline + 4 new: PreDeployParityTest pins the page math —
page windows tile any list with no gaps or repeats — and the
canonical plan-template set). Staged to staged-parity/ with
SHA256SUMS.txt; 1.5.27 supersedes 1.5.26 in the cumulative train.
Nothing deployed.

### §67 addendum 3 — the full-audit fix wave (1.5.28)

The full audit (622 surfaces, 79 violations across the fleet)
found 12 NPCs items; Tyler's ruling (2026-11-29): fix ALL, then
re-audit, then ship. Stricter leg wins throughout; every genuine
policy choice below is named.

- **FA-2 (LARGE) — the mandate/AI gates move INTO the manager.**
  `TownManager.setTownMandate` now takes the faction + actor and
  refuses at execution unless `canManage` (mayor or leader) — the
  refusal sentence is the text leg's own, verbatim ("Only the
  town's mayor or the faction leader sets its mandate.").
  `setTownAi` takes the faction + actor and refuses unless the
  actor is the faction leader ("Only the faction leader flips a
  town's AI switch." — the text leg's sentence, now returned by
  the manager and printed by both legs). The admin cross-faction
  AI path is a separate, named method, `setTownAiAsAdmin`: its
  gate is the `argutusnpcs.admin` permission, judged at execution
  in the command (the only place a CommandSender exists; console
  has no faction role to judge in the manager). **Named extension
  beyond the audit's two verbs:** `setMandateCap` had the identical
  render-only shape (leader pre-check in the text leg, none in the
  manager) and gained the same leader gate ("Only the faction leader
  sets mandate caps."). TownHub's three buttons pass the actor and
  surface the manager's refusal; no render-only gate survives on
  any of the three writes.
- **FA-1 — memorials.** The `/npc town` memorials text leg drops
  its silent `.limit(20)` and prints the whole list, matching the
  paging GUI.
- **FA-3/FA-4 — usage truth.** plugin.yml usage strings for
  /npc, /merc and /town now enumerate the live subcommand sets
  (fleet, accept, decline, accept-captain, help for /merc; needs,
  annex, village, give, givefood, store, startproject, help for
  /town; the ~30 previously omitted /npc verbs). The `/npc hire`
  usage is built from the `NpcRole` enum itself (citizens ·
  workers), so it names all 17 roles and cannot drift from the
  parser again.
- **FA-5 — one candidate set.** `/town candidates` filters its
  citizen pool through `validateCandidate` — the exact filter the
  TownHub Appoint-Mayor panel applies — so both legs present the
  same appointment pool (players stay unvalidated on both legs,
  as the GUI presents them).
- **FA-6 — route list read parity.** Text `/npc route list`
  adopts the GUI's restriction: factionless viewers are refused
  ("The route network is a faction matter — join a faction to see
  it."); members see ALL routes, matching NpcHub, which renders
  the route panel only inside a faction.
- **FA-7 — free entry for step-only amounts (7 instances).**
  House treatment per instance: **(a)** Director budget/action
  caps — POINTER (the buttons' lore now names the exact text
  form, `/npc director budget <daily> [action]`): the caps are
  coarse round-number knobs, and a mis-typed cap is a standing
  daily spend, so the explicit command is the safer door
  (HousingBoard overflow-pointer precedent). **(b)** Politics
  support — SHIFT-PROMPT: shift-clicking the Amount button opens
  the chat capture for any positive amount; the step ladder
  stays on a plain click (V-28 pattern). **(c)** Village give —
  a "Give custom…" button beside the 100/500/1000 steps, chat
  prompt into the same `giveMoney` call. **(d)** Merc hire term —
  SHIFT-PROMPT on the Term button (any positive day count into
  `hireDaysSel`); the 3/7/14/30 cycle stays on a plain click.
  **(e)** Merc renew — a "Renew custom…" button beside +7/+30,
  chat prompt into the same `renewContract` + hirer resolution.
  **(f)** Invest ladder — a "Custom amount…" button; ladder and
  prompt both execute through one extracted `runInvest` helper.
  **(g)** Backup-market quantities — "Buy custom…" / "Sell
  custom…" buttons, chat prompts into the same guiBuy/guiSell
  code (the trade caps still judge).
- **FA-8 — completion scoping.** /merc hire|join|fleet band
  position offers band ids AND names (underscores for spaces —
  both forms the parser resolves). renew/release offer only live
  contracts signed by one of the caller's own principals (self /
  own faction / own company — the set the manager will accept).
  accept/decline offer only the caller's own band's PENDING
  offers. hire target completes by type (field: faction names;
  garrison: the caller's faction claim keys; escort: none —
  **named choice:** the escort target is free descriptive route
  text, bodyguard takes no target), and the ROE slot completes
  WEAPONS_FREE/SOLDIERS_ONLY/CAPTURE_PREFERRED (fleet blockade
  targets complete faction names too). /property arg-2: sell/
  rent/buyback offer only the sender's own units (buy/info keep
  all). /invest completes the project position with the town's
  needs-report templates — the GUI picker's own set — on both
  the personal and company paths.
- **FA-9 — band roster pages.** MercenaryHub's band-detail
  roster heads page at 9/page (arrows at 34/35, page key
  `band-roster`); the silent 9-cap is gone.
- **FA-10 — board information parity.** HousingBoard non-owner
  rows now carry the full /property info field set in lore
  (appraisal, effective rent + owner-set rent when set, tenancy)
  from the same manager reads. **Named choice:** row-lore
  enrichment rather than a new detail view — click behaviour is
  unchanged (one-step buy stays); the gap was information only.
- **FA-11 — multi-word invest towns.** /invest resolves the
  town as every token before the project (personal) / between
  the company and the project (company path), exact match first
  then the house partial match (townByName's semantics) — the
  same remainder-join shape TownCommand uses for founding.
- **FA-12 — Director panel pointer.** The shared panel provider
  (`directorPanelLines`, read by both legs) appends "… and N
  earlier entries — /npc director log prints the full log" past
  8 entries on the player-faction branch; the NPC-faction branch
  gains the honest panel-local note (no text door exists for
  another faction's log).

Files: TownManager.java, NpcManager.java, command/NpcCommand.java,
command/TownCommand.java, command/MercCommand.java,
PropertyCommands.java, gui/TownHub.java, gui/NpcHub.java,
gui/MercenaryHub.java, gui/HousingBoard.java,
gui/BackupMarketHub.java, pom.xml + plugin.yml (1.5.28 /
1.5.28-hybrid1). Tests: 879/879 per variant — the baseline holds;
the wave adds no new pure-logic surface (the FA-2 gates reuse the
existing canManage/isLeader predicates at the manager's write
path, the rest is surface wiring on existing code paths).
Staged to staged-parity/ with SHA256SUMS.txt; 1.5.28 supersedes
1.5.27 in the cumulative train. Nothing deployed.

### §67 addendum 4 — the re-audit tail fix (1.5.29)

Re-audit 2 of the fix wave closed 78 of 79 items and found one
residual in NPCs, exposed by the FA-11 widening itself; Tyler's
ruling (2026-11-29): fix the tail first, then ship.

- **NEW-1 — /invest project completion follows multi-word towns.**
  FA-11 made the parser read the town as every token before the
  project, but the FA-8 completion fired only at the single-token
  positions (personal arg 2, company arg 4), so a town like
  "Collective Reach" — parser-reachable since 1.5.28 — had no
  usable project completion on either path. The completer now
  resolves the town through one pure rule,
  `logic/InvestCompletion.projectTownName`: the join of every
  complete token before the one being typed (personal: args[0..];
  company: args[2..], past the single-token company name). At the
  old positions the join degenerates to the single token FA-8
  read, so single-word-town behaviour is unchanged; the town,
  company-name and info positions return null and keep their own
  branches. Templates still come from `projectTemplatesOf` — the
  parser's own acceptance set, unchanged.

Files: PropertyCommands.java, logic/InvestCompletion.java (new),
pom.xml + plugin.yml (1.5.29 / 1.5.29-hybrid1). Tests: 884/884
per variant (879 baseline + 5 new InvestCompletionTest pins:
single-word parity on both paths, multi-word resolution on both
paths, non-project positions null). Staged to staged-parity/
with SHA256SUMS.txt; 1.5.29 supersedes 1.5.28 in the cumulative
train. Nothing deployed.

### §67 addendum 5 — the GUI-flow fix wave (1.5.30)

Tyler's GUI-flow audit (2026-11-29) walked every screen for flow
sense — reachability, dead ends, honest state — and NPCs carried
3 LARGE + 14 SMALL. Tyler ruled (B): fix them all. Every item
below is closed in 1.5.30; the text legs are untouched except
where a shared manager method is named.

- **L-1 — Property gets its hub door.** The Housing Board +
  Investments (6 screens) were reachable only by guessing
  `/property board`, and the board root had no exit but closing.
  The hub gains a "Property & Investments" button (slot 47);
  `HousingBoard` gains the `setBackToHub` wiring every sibling
  panel already had, and its root gains a Back (ARROW, slot 49).
- **L-2 — roster clicks resolve by RECORD IDENTITY.** Citizen
  names come from a pool and repeat; the Workers/Citizens roster
  matched clicks by display name, first match wins, and the
  detail screen behind it fires and releases. Rows now carry the
  record id in lore (`logic/ClickIdentity.npcLore`), and the
  click resolves through `NpcManager.recordById` — the clicked
  record is the opened record. The name match survives only as a
  fallback for rows without the lore. Pinned by ClickIdentityTest
  (duplicate names resolve to the clicked row).
- **L-3 — Great Projects: named selection + the two-click arm.**
  The action row never named its target and Abandon/Demolish
  executed on one click. The panel now renders a "Selected:"
  header, every action button names the project, and Abandon /
  Demolish run the plugin's arm discipline through the pure
  `logic/ArmGate` state machine (first click arms, second on the
  same project+verb executes, selection change clears). Pinned
  by ArmGateTest.
- **S-1 — Payroll gets its Back** (totals move to slot 47).
- **S-2 — the rename prompt lands back on the town detail** —
  armed, refused, or cancelled alike (founding's pattern).
- **S-3 — chat prompts are visible, expiring, and return you.**
  `ChatPrompt` gains: a printed armed state with the cancel route
  and the 60-second expiry; a sweep that disarms stale prompts
  (a late chat line is NOT consumed); an onCancel that reopens
  the panel the prompt was launched from, wired at all fifteen
  call sites (propose chain, rededicate, support amount, sweep
  funding, pilgrimage, founding, rename, village custom-give,
  invest custom amount, band founding, renew custom, term,
  backup-market quantity). NAMED CHOICES: expiry is passive —
  only an explicit cancel reopens a panel; a replacing prompt
  supersedes (the old prompt's onCancel does not run); quit
  disarms, as before.
- **S-4 — Move Citizen: Back returns to the Citizens roster,**
  and clicking a citizen the viewer cannot move explains itself
  instead of opening a picker whose every destination refuses.
  One helper (`canMoveFrom`) judges render and click alike.
- **S-5 — Marry resolves by id.** The picker already stamped the
  id in row lore but resolved by name substring. The GUI now
  calls the new `NpcManager.marryById`; `marry(name)` keeps its
  first-match semantics for the text leg — both run one body.
- **S-6 — the Invest Amount screen restates the flow:** town,
  project template, and purse (your own, or the company named)
  on a header item.
- **S-7 — the town buyback is two-click.** A sale of your home
  no longer executes on a shift-click: the first arms at the
  printed 0.8× price, the second sells; any other unit action
  disarms.
- **S-8 — band and fleet signings get a Confirm Signing panel,**
  mirroring the /npc Hire confirm the audit held up as the norm:
  band, service, term, ROE, and the full quote (fleet quotes show
  the §29.11 crew + hull split, computed by the same FleetMath
  the signing uses). The click resolves the hirer first (a
  refusal explains itself at the click, as before); the CONFIRM
  re-resolves and re-judges every gate fresh, then executes
  through the same hireBand/hireFleet calls. Enemy-named
  signings stage from the target picker the same way.
- **S-9 — village give doors are hidden when gated** (money:
  leader viewers only; food: faction members only) — Town
  Detail's hide-gated pattern, not render-then-refuse.
- **S-10 — empty states** for the roster, Payroll, Memorials and
  Departures, in the voice of the panels that already had them.
- **S-11 — Back is ARROW at slot 49 in every 54-slot panel**
  (Transport, Towns, Mercenary Board/Band/Captain/Contracts,
  Housing Board root + sub-panels — the sub-panels were BARRIER
  at 53). NAMED EXCEPTIONS: the Family panel keeps Back at 53
  (slot 49 is Dynasty & Line — §67 V-20's documented fix), and
  the 45-slot panels keep Back at 40, uniform in their class.
  On the Mercenary Board, My Contracts takes the vacated 53.
- **S-12 — the confirm pair is EMERALD_BLOCK / BARRIER at 11/15**
  in 27-slot confirm screens (Hire Confirm conformed; button
  names unchanged, so dispatch holds). The new Confirm Signing
  panel is born to the standard.
- **S-13 — the hub's Season item says what it does** ("opens no
  panel"), matching Server counts' signposting.
- **S-14 — Town & Roads and Towns cross-reference each other**
  in their hub lore.

Files: gui/NpcHub.java, gui/TownHub.java, gui/HousingBoard.java,
gui/MercenaryHub.java, gui/BackupMarketHub.java, gui/ChatPrompt.java,
NpcManager.java (marryById), ArgutusNpcs.java (board wiring),
logic/ClickIdentity.java + logic/ArmGate.java (new),
pom.xml + plugin.yml (1.5.30 / 1.5.30-hybrid1). Tests: baseline
884 + 8 new pins (ClickIdentityTest 4, ArmGateTest 4) per variant.
Staged to staged-flow/ with SHA256SUMS.txt. Nothing deployed —
the wave ships on Tyler's word with the rest of the GUI-flow fixes.

### §67 addendum 6 — the GUI-flow tail (1.5.31)

The 1.5.30 re-audit closed 15 of NPCs' 17 findings and left two
PARTIALs plus one NEW. Tyler ruled (A) on the tail (2026-11-29):
fix it all, then ship. All three items are closed in 1.5.31.

- **NEW-1 — the Confirm Signing panel quotes the principal who
  will actually be charged.** The panel computed its quote under
  the player's PERSONAL employer record ("PLAYER:" + uuid) for
  every signing, while execution signed through the resolved
  principal — faction, company, or player — and hireBand /
  hireFleet re-quoted under that principal's employer key. Price
  is a function of the employer's reputation (the signing
  fraction steps up below 50), so whenever the principal's
  reputation differed from the player's, the panel's signing
  fee / wage / total could differ from the charge — under lore
  asserting "the posted price is the price." The panel and the
  execution now share ONE resolution, `resolveSignPick` (the
  enemy-named faction route, resolveFleetHirer, and
  resolveBandHirer, picked by the staged signing's mode/type):
  the panel resolves first — a refusal explains itself and no
  panel opens — and quotes through `quoteFor` under
  `pick.hirer().employerKey()` / `name()`, the identical inputs
  the manager charges through; the CONFIRM re-resolves through
  the same helper and re-judges every gate fresh, as before.
  The panel also names the principal ("Signing as: <name>
  (<kind>)"). Pinned by SignQuotePrincipalTest: at divergent
  reputations the principal's quote exceeds the personal quote
  in signing and total (wages never price reputation); at equal
  reputations the quotes agree exactly. SCOPE NOTE: the Band
  panel's per-type hire buttons still preview under the personal
  record — the audit scoped NEW-1 to the binding confirm quote,
  and the buttons are a menu preview, not a promise; the confirm
  is where the price binds.
- **S-12 residual — Politics Decide conforms.** Its APPROVE was
  plain EMERALD; it is now EMERALD_BLOCK at slot 11, matching
  Hire Confirm, Confirm Founding, and Confirm Signing (DENY was
  already BARRIER at 15). Button names unchanged, so dispatch
  holds.
- **S-11 residual — the Family panel's Back at 53 is a NAMED
  EXCEPTION, Tyler-ruled.** The panel's household list pages
  through slot 44 (36/page, arrows at 36/37) and its button row
  is fully occupied — 45 Household summary, 46 Memorials, 47
  Your household, 48 Marry a citizen, 49 Dynasty & Line,
  50 Marriage transfers, 51 Designate heir, 52 Courtship &
  Fosterage, 53 Back. No layout gives Back slot 49 without
  displacing Dynasty & Line (the §67 V-20 item) or another
  button, so per Tyler's tail instruction the layout STANDS and
  the deviation is documented here and in-code as ruled, not
  residual: Family is the one 54-slot panel whose Back sits at
  53. If a future redesign frees a bottom-row slot, the
  exception lapses and Back takes 49.

Files: gui/MercenaryHub.java (resolveSignPick; quote + execution
share it), gui/NpcHub.java (Politics Decide icon; Family
exception comment), pom.xml + plugin.yml (1.5.31 /
1.5.31-hybrid1). Tests: 892 baseline + 3 new pins
(SignQuotePrincipalTest) per variant. Staged to staged-tail/
with SHA256SUMS.txt — ships with the GUI-flow tail train on
Tyler's (A) ruling.

### §67 addendum 7 — the shipped-code audit fixes (1.5.32)

A fresh whole-surface audit of the SHIPPED 1.5.31 code (both
lenses, 2026-11-29) re-verified all 20 prior NPCs items CLOSED
and found two NEW SMALLs. Tyler ruled fix-all-40 across the
suite; NPCs' two close here in 1.5.32.

- **NEW-A — Fire / release on the NPC Detail screen is armed.**
  Dismissal is the plugin's hardest irreversible: `NpcManager.fire`
  despawns the NPC, marks it QUIT and REMOVES the record, with no
  fee back — yet the detail button and `/npc fire` both executed
  on a single click/command, the one irreversible on that screen
  with no arm (Release beside it is two-click; prisoner Execute
  is two-step; Great Projects Abandon/Demolish are ArmGate-armed).
  Both legs now run the house discipline. GUI: a per-player
  `ArmGate` in NpcHub keyed `ArmGate.key("fire", <record id>)` —
  the first click arms and the re-render shows it ("Fire / release
  — click again to CONFIRM", PERMANENT lore), the second click on
  the SAME record executes; any other detail action disarms the
  gate first, so an arm is a decision about this click, never a
  standing state. Text: `/npc fire <name>` follows the
  pendingRelease/pendingExecute idiom — a `pendingFire` arm keyed
  by record id; the first run states the finality and the
  confirming run; the second dismisses. NAMED CHOICE: the key
  construction is a shared pure helper (`ArmGate.key`) rather
  than an inline literal, so FireArmTest pins the exact keying
  the hub dispatches on — per-record keys mean a click on another
  record re-arms and can never confirm this record's dismissal.
  There is no wrong-target risk to fix (the detail screen has
  been id-keyed since the L-2 fix); this is ceremony parity
  against a misclick costing a hire fee, applied on both legs so
  neither is the soft door.
- **NEW-B — the rename/dissolve leader gate lives in
  TownManager.** `renameTown` validated the name only and
  `dissolveTown` checked existence/capital only; the leader rule
  was enforced at the edges (TownCommand's usage gates, TownHub's
  render gate) — exactly the placement the 1.5.28 FA-2 fix moved
  away from when `setTownAi`/`setMandateCap` took the actor and
  began judging `isLeader` at the write path. Both verbs now take
  the actor UUID and judge `isLeader` as their first gate, with
  refusal wording identical to the edges' long-standing lines
  ("Only the faction leader renames/dissolves towns."); the edge
  checks stay as render/usage mirrors and no shipped path's
  behaviour changes. Both pre-1.5.32 signatures are deleted, so
  no ungated overload survives for a future caller to inherit.
  NAMED CHOICE: no `…AsAdmin` overload was added (the setTownAi
  precedent) — dissolve/rename have never had a non-leader
  caller; if an admin path is ever needed it gets its own named
  method and its own permission gate, never a quiet bypass.
  Pinned by TownGatePlacementTest (reflection, SeamSurfaceTest
  style): the gated shapes exist exactly and the old shapes are
  gone.

Files: logic/ArmGate.java (key helper), gui/NpcHub.java (fire
arm + render + disarm-on-other-action), command/NpcCommand.java
(pendingFire two-step), TownManager.java (leader gates at the
write paths), command/TownCommand.java + gui/TownHub.java
(call sites pass the actor), pom.xml + plugin.yml (1.5.32 /
1.5.32-hybrid1). Tests: 895 baseline + 7 new pins (FireArmTest
×4, TownGatePlacementTest ×3) = 902 per variant, all green.
Staged to staged-auditfix/ with SHA256SUMS.txt — ships with the
audit-fix train on Tyler's word.

### §67 addendum 8 — the code-quality pass (1.5.33)

Tyler's order (2026-11-29): "optimize the code and make it
legible for agents and humans." Behaviour-preserving ONLY: no
locked number, no semantics, no surface moves; commands,
permissions, config keys and persisted YAML keys are frozen.
Proof burden: full suites green at the same counts (902/902
per variant), seams resolving, trees byte-identical except
plugin.yml version + known API lines.

- **Optimized — the per-second `tick()` (NpcManager).** Three
  wastes, one pass: (1) the "is any player near this NPC" test
  streamed `world.getPlayers()` per embodied record and called
  `getLocation()` (a fresh allocation) on every player AND on
  the entity inside the predicate — worst case O(records ×
  players) location reads + allocations per tick. The tick now
  builds ONE lazy per-world player-location snapshot (P reads
  per tick total) and each record's entity location is read
  once into a local (refreshed only after the leash teleport).
  Identical results: the tick runs on the main thread, so no
  player moves while it executes; the only mid-loop teleports
  are the NPC entities' own, whose refreshed location is used
  exactly where the old code re-read it. (2) The projects loop
  ran a full `records.values()` scan PER active project, with
  an `entityOf` map scan per builder candidate —
  O(projects × records × entities). It now makes ONE pre-pass
  building the set of factions with a working builder on site
  (the anyMatch predicate verbatim), then a set lookup per
  project; the no-builder fallback reuses the same player
  snapshot. Safe because BuildEngine holds no reference to the
  manager's records, so stepping a project cannot change the
  predicate mid-loop. (3) `playerNear`'s per-record entity
  re-reads are gone with (1). Bukkit-bound path, so the
  evidence is the call-count argument above, not a benchmark;
  no pure-logic hot path had a real win (Traits.byName is
  enum valueOf, ModifierStack.resolve is a fixed small loop).
- **Renamed — `NpcManager.merc` → `mercStore`.** One name, two
  concepts: in MercCommand/MercenaryHub the field `merc` is the
  Mercenary MANAGER, while NpcManager's `merc` was the
  Mercenary STORE (its accessor was already `mercStore()`).
  After the rename, `merc` means the manager everywhere and
  the store is `mercStore` everywhere. Field is private, no
  persisted key carries the name, no seam pins it.
- **Removed — seven dead methods, grep-proved.** Each name's
  ONLY occurrence across main+test was its own declaration
  (plus, for schoolingDaily, one javadoc mention): NpcManager's
  `schoolingDaily()`, `shocksDaily()` and the `townProjectsByOwner()`
  stub they fed, and `windDownPass()`; MercenaryManager's
  `hirerDeposit`, `hirerBalance`, `breachCountOf`. NAMED
  FLAG for Tyler: the four NpcManager removals are COMPLETE
  daily passes (education/schooling, random shocks, the
  NPC-toggle wind-down) that were never wired into runDaily —
  they have been OFF in production by never being called, and
  removing them changes nothing that runs. Their pure logic
  (EducationMath, ShockMath, ToggleMath.windDownBatch) and its
  tests REMAIN, and tombstone comments mark both sites: wiring
  any of them live is a behaviour change that needs its own
  SPEC entry, never a silent resurrection.
- **Deliberately left alone.** `entityOf`'s linear scan (it
  returns the first LIVE entity in map-iteration order; a
  maintained reverse index would bake in a one-entity-per-record
  assumption the code does not enforce, for a ~µs saving at
  hundreds of entries). The veteran-aura scan inside
  `modifiersFor` (inputs mutate during the daily loop — a
  veteran can die earlier in the same cycle — so a snapshot
  would change who receives the aura; the method is also
  called from GUI/hire paths at arbitrary times).
  `recordsOfTown`/`citizensOfTown` full scans (once-a-day and
  per-click paths at small n; callers interleave reads with
  mutations of the very key a grouped index would key on).
  `drawFood`'s repeated chest reads (the LIVE inventory is the
  semantics — contents change as citizens draw). NpcManager
  was NOT split: at 11k lines it is one orchestrator whose
  passes share the records map and the fixed daily order;
  a split mid-freeze risks seam breakage for no behavioural
  gain, and the two-responsibility test does not honestly
  pass — the focused domains already live in their own
  managers.
- **Legibility.** `ARCHITECTURE.md` added at the repo root
  (entry points, manager map, seams/hooks, state files, the
  daily/hourly cycle flow, conventions). The stale "1.0.0" in
  ArgutusNpcs' class javadoc dropped. §-traceability was
  already carried by class javadoc on every manager; the
  architecture map now names the § ranges per manager in one
  place.

Files: NpcManager.java (tick snapshot + builder-faction
pre-pass + mercStore rename + four dead passes removed with
tombstones), MercenaryManager.java (three dead helpers
removed), ArgutusNpcs.java (javadoc), ARCHITECTURE.md (new),
pom.xml + plugin.yml (1.5.33 / 1.5.33-hybrid1). No test was
added, removed or edited: the removed methods had no tests
and the optimizations are Bukkit-bound; counts hold at
902/902 per variant. Staged to staged-quality/ with
SHA256SUMS.txt — HOLD for Tyler's ship word (the 22:31
conditional push covered the audit-fix wave only).

## 68. Dense housing and the ruler's seat (NPCs 1.5.34 / 1.5.34-hybrid1, 2026-11-30, BUILT not staged — the 1.5.34 wave stages cumulatively at a later stage)

**WAVE HEADER — 1.5.34.** Tyler's order (main chat,
2026-11-30): "Finish it all" — the full designed wave builds
under this one version. §68 is its first stage (the apartment
block + the ruler's seat); the later stages (§69 hotels, §70
construction law, §71 company donations, §72 contribution log,
the vampire-church law) add their sections under this header
and keep version 1.5.34. Nothing in the wave is staged or
deployed until the cumulative set is staged at the wave's end.

Tyler's orders, main chat, 2026-11-29 16:47 EST: "Can you add
an apartment block as an eventual upgrade" + "and a mayors
mansion" + "and office included". Refinement 16:48: "Or
govenor or whatever faction type" — the building is NOT
literally a mayor's mansion: it is the **ruler's seat**,
residence + office as one building mechanically, its NAME and
flavor following the town's government type. Amendment +
answered questions, 2026-11-29 17:01 EST (the design record
is APARTMENT-MANSION-DESIGN.md, folded in here): the seat's
reserved unit is the RULER'S residence for the town — the
local mayor's seat day-to-day, AND the faction ruler's
residence and office when visiting or ruling from that town;
the in-place house→apartment upgrade ships as designed with
the spare-bed guard; the anarchist Commons House ships as
designed ("Yep, anarchists are anarchists") — designation-
only, no reserved resident. **FLAGGED READING (Q1):** the
seat's TOWN tier gate rests on Gord's reading of Tyler's
17:01 answer — Tyler did not answer the gate question in so
many words; his residence phrasing ("from the city or town or
whatever") pointed at the seat existing at town level. TOWN
ships; the reading is flagged here and in the build report so
he can reverse it.

### 68.1 The two templates

| | APARTMENT_BLOCK | RULERS_SEAT |
|---|---|---|
| Role | housing line's dense successor | ruler's residence + office, one per town |
| Tier gate | TOWN (10 qualifying) | TOWN (10 qualifying) |
| Units | 6 home units (+6 beds) | 1 reserved unit (the ruler's residence) |
| Footprint | 11×9, wall height 5 | 9×7, wall height 4 (the TOWN_HALL/HOSPITAL shell) |
| Bill | PRIMARY 120 · OAK_LOG 45 · GLASS 12 · WOOL 12 = 189 | PRIMARY 150 · OAK_LOG 45 · GLASS 16 · WOOL 8 = 219 |
| Layout blocks | 393 (≈ 3¼ h at 120 blocks/hour) | 247 (≈ 2 h) |
| §52 investment | yes — rent pool exists, houses' rails | **no** — no rent pool (68.3 S5) |
| Runway class | SECURE_HOUSING (kept under short runway) | institution/prestige (paused under short runway) |

For scale: CITIZEN_HOUSE bills 70 (98 layout blocks, +2 beds);
TOWN_HALL bills 210, the signature buildings 212 — the seat
at 219 sits deliberately at signature scale, the apartment at
189 just under civic scale. Both bills resolve PRIMARY through
BuildMaterials.styleFor like every template (§19 skinning is
automatic — a collective block is timber, a fascist block is
stone brick; materials fix at queue time, the seat's NAME
re-derives at every render, 68.3 S7/S8). Layout flavour: the
apartment carries three wool bed pairs (the house/ward
convention, six units); the seat carries a bed pair in the
residence wing beside the counter row that reads as the
office's desk front — the office is part of the floor plan,
not a sign on the door.

### 68.2 The apartment block

**A1 — Six units per plot.** PropertyMath.unitsForTemplate
returns 6 for APARTMENT_BLOCK and NpcManager.bedCapacityOf
carries the same completed-count term it already carries for
CITIZEN_HOUSE and HUT (+6 per completed apartment block).
Units are §52 units — the abstraction is the shipped one (a
5×5 cottage holds 2 units); the block's 11×9 shell holds 6
the same way. Six, not eight: at 6 the per-unit bill is 31.5
items against the house's 35 (~10% cheaper per bed before
counting plots and queue slots); at 8 the shell would have to
grow past the warehouse's footprint.

**A2 — Bill and build.** As tabled above. The savings are
structural: one plot instead of three, one project slot under
the build-concurrency caps instead of three, one §60 block
map to maintain instead of three. The honest cost is
wall-clock: one apartment takes ≈ 3¼ h in a single slot;
three houses in three slots deliver their 6 beds in ~50
minutes at CITY concurrency. Apartments are how a town
densifies when plots, slots, or land — not hours — are the
constraint.

**A3 — Tier gate: TOWN.** The bootstrap house stays the only
housing below TOWN (A7); the HAMLET queue (2 houses) gains
nothing. Housing pressure is a TOWN→CITY problem — the
shipped queue carries 4 houses at TOWN and 8 at CITY — so the
density tool arrives exactly when the sprawl does.

**A4 — "Eventual upgrade" = both paths, one mechanism.**
(a) *Fresh-plot queueing (the default):* in TownPlanner's
housing segment, once tier ≥ TOWN, a remaining housing
deficit of **4 or more** — the threaded citizens − housed
counts, SeatMath.housingDeficit/apartmentForDeficit — is
covered by one APARTMENT_BLOCK at the head of the segment
instead of two more houses (TOWN: 1 apartment + 2 houses;
CITY: 1 + 6). Smaller deficits, and every unthreaded call,
still draw houses exactly as before. Completed apartments net
out through the callers' completed-template subtraction
exactly as houses do. (b) *In-place upgrade:*
NpcManager.upgradeToApartment (player leg) /
directorAutoUpgrade (Director leg) over one shared core,
doUpgradeToApartment. A completed CITIZEN_HOUSE plot upgrades
in place: the apartment project starts on the SAME plot
origin (stamped upgradeOf), the house decommissions at start
(state UPGRADED — it stops counting toward beds, units and
completion tallies), its tenants rehome into free TOWN units
in the same town on the shipped §53 rail (tenancy moves; a
rehome grants no ownership, per §53), and its §52 units are
removed. Bed capacity dips by 2 for the ≈ 3¼ h build
(SeatMath.bedsDuringUpgrade) and lands at +4 net at
completion (bedsAfterUpgrade), when the apartment mints its
6 units through the ordinary completion seam. The Director
auto-upgrades **only** when spare capacity covers the dip
(SeatMath.directorUpgradeAllowed: capacity after −2 still ≥
citizens), wired into TownManager.townBuildPass (subject
towns) and NpcManager.autoStartFor (the capital), each under
its existing mandate/AI gates and only with no project
underway. A player-ordered upgrade is warned about the dip on
both legs before confirming (SeatMath.UPGRADE_WARNING, the
same text on the TownHub button's lore + arm message and on
the /town upgradeapartment first run) — the spare-bed guard
is Director-only because it is a *scheduling* choice, not an
access gate. No third path and no teleporting residents.

**A5 — Property rails, unchanged.** Apartment units are
created at completion by the shipped PropertyData.createUnits
path (TOWN-owned, untenanted, unlisted until the daily pass
prices them). Appraisal is per unit on the existing formula —
PropertyMath.appraisal already divides the priced bill by the
unit count, so an apartment unit appraises at its 1/6 share
with no new math. Rent is per unit under the §53
per-government table, including §65's rent-at-cap
auto-pricing. §52 investment extends to apartment projects on
the houses' exact terms (escrow into the queued project,
49% share cap, rent-pool payouts under the 150% ROI
retirement) — the rent pool exists, so the rail honestly
applies. §60 maintenance covers the block's recorded map like
any project building.

**A6 — §65 ledger verdict: the loop still closes, and
density doesn't inflate it.** §65.2's rent income is per
*tenanted unit*: 20 units × 4 (the fascist cap) = 80/day
whether those units sit in ten houses or in three apartment
blocks and change. The good-day ledger is therefore
**unchanged: OUT 707.5, IN 749.2, NET +41.7/day (+5.9%)** —
the seat likewise adds zero operating lines (68.3 S5/S6).
What apartments move sits outside the operating account by
§65's own definition: one-time build spend is investment,
and plot/slot economy is capital efficiency, not income. Two
effects are named but deliberately **not counted**: fewer
house plots *may* let a town hold fewer claims (the 140/day
upkeep is the Factions plugin's per-chunk line — density does
not mechanically shrink claims, so no saving is booked), and
one large block map draws marginally less §60 repair
material than three house maps (shared walls — real, small,
unbooked). The badly-run ledger is likewise unchanged.
§62 bootstrap behaviour is byte-identical (A7).

**A7 — Bootstrap safety.** Neither template can appear below
TOWN. The NONE-tier bootstrap path (TownPlanner.
bootstrapHouses and the §62 queue) is untouched; the HAMLET
queue gains no entries. The first house of a founding town
is unreachable by either building — by construction, not by
a check that could regress (pinned in Section68Test).

### 68.3 The ruler's seat

One template — RULERS_SEAT — one building mechanically: a
residence with a working office in it. Everything
government-specific about it is *derived*, never stored (S7).

**S1 — One per town, enforced at two points.** (a) The
planner emits RULERS_SEAT at most once per town queue, and
the callers' completed-template subtraction nets out a
completed or active seat — the same mechanism that keeps one
TAVERN and one HOSPITAL per town. (b) A hard guard at project
start: BuildEngine.startProject refuses (null) a seat project
for a town that already holds a completed or ACTIVE
RULERS_SEAT (the pure verdict is SeatMath.seatStanding,
resolved to scope by BuildEngine.seatStanding: a town-stamped
project belongs to its town; an UNSTAMPED seat — the capital's
pre-§36 records and player-designated seats, which carry no
town stamp — belongs to the capital scope). The player
designate path checks the same guard with the same refusal.
One seat per town; a faction with three towns has three
seats, which is correct.

**S2 — Tier gate: TOWN (flagged reading, see the header).**
The seat joins the planner's civic segment at the tier where
towns already raise the WAREHOUSE and HOSPITAL, in the civic
tail after the government signature building and before
TOWN_HALL (CITY-only in the shipped queue): the ruler
presides before the hall exists — in a TOWN-tier town the
seat *is* the government building — and prestige never
outranks beds, shops, the warehouse, or the hospital for
materials or slots. Queue order after this build (planner,
HAMLET+): houses (the A4a apartment rule inside the segment)
→ industry shops → doctrine overlays → market stall → tavern
→ warehouse → hospital → mercantile hall → signature →
**ruler's seat** → town hall (CITY).

**S3 — Bill and build.** As tabled above (219 items, 247
layout blocks, ≈ 2 h). The WOOL line is the residence's soft
furnishing (the HOSPITAL's bedding idiom); GLASS 16 matches
MARKET_HALL's glazing.

**S4 — The residence: the ruler's, local or visiting
(amended 2026-11-29 17:01, Tyler's ruling).** Tyler's words:
"Ruler needs a residence of some kind to use when visiting
and maybe even when ruling from the city or town or
whatever." The reserved unit is therefore **the ruler's
residence for that town**: the local mayor's seat day-to-day,
AND the faction ruler's residence and office when visiting
or ruling from that town. The reservation logic is unchanged
(never listed, never sold, never rented); only the occupancy
story broadens. The seat rides the town leadership rail that
already exists (Town.mayorKind NONE / LEADER / PLAYER / NPC
+ mayorId + mayorName, seated and re-seated by government
mode through TownManager):

- On completion the seat registers **one** §52 unit through
  PropertyData.createUnits (unitsForTemplate(RULERS_SEAT) =
  1) carrying a **reserved** flag (PropertyData.isReserved):
  never listed (the listings pass clears and skips it), never
  sold (propertyBuy refuses it by name; it can never become
  PLAYER-owned, so listing/rent/buyback are unreachable and
  the ownership grant skips it), never rented (the rent pass
  skips it — zero rent, no miss cycles), exempt from the §53
  eviction-rehome machinery as source AND target, and skipped
  by the backfill tenant matcher. It is a §52 unit but NOT a
  bed: bedCapacityOf carries no seat term.
- If mayorKind is **NPC**, the sitting mayor-citizen is the
  unit's tenant at zero rent, assigned by the daily property
  pass's new seat beat (NpcManager.propertySeatTenancy) — the
  mayor is housed through the unit like any housed citizen,
  and that is the whole mechanical content of "the mansion
  houses the mayor." No new housing system.
- If mayorKind is **PLAYER** or **LEADER**, the unit stands
  reserved and untenanted: the seat is that ruler's residence
  in name, draw, and readout — under the 17:01 ruling this is
  the normal case, not an edge. No tenancy mechanics attach,
  because players hold no bed assignment anywhere in the
  system and the seat invents none.
- **On a mayor change** the seat beat moves the tenancy to
  whoever the rail names next; the outgoing mayor-citizen
  returns to the general housing pool and is re-bedded by the
  ordinary assignment pass if a unit is free — no eviction
  protection is invented for ex-rulers.
- **On a government change** the resident is simply whoever
  the mayor rail names under the new government; the
  building, its unit, and its block map do not move. Only the
  name changes (S7).

**S5 — Funding: treasury rails; §52 investment deliberately
NOT extended.** The seat builds from faction storage through
the ordinary build rails, shortfall to §50 buy contracts —
exactly how the signature buildings and TOWN_HALL are funded
today. §52 investment positions pay out of a project's
**rent pool** and retire at 150% of principal; the seat's
only unit is reserved at zero rent, so it has no pool and a
position in it could never retire. RULERS_SEAT therefore
joins INSTITUTION_TEMPLATES (the /invest + /invest company
refusal set). A player who wants to fund the seat donates
materials to storage — a rail that already exists.

**S6 — The office: functions kept, each on its named rail.**
1. **§63 tourism landmark draw — KEPT.** TourismMath gains
   the SEAT draw at **weight 2** — the MARKET/TAVERN class,
   below CAPITAL (3): a ruler's seat is worth the road, but
   the capital itself is the bigger fact, and headlineDraw
   keeps CAPITAL ahead of SEAT (the seat adds weight; it does
   not steal the headline). DestFacts gains the seat fact +
   the derived seat name (the pre-§68 constructor shape is
   kept, delegating with no seat); the draw's spoken noun is
   the *derived seat name* (DestFacts.headlineNoun; the
   return bark and gazette resolve it at render through the
   noun-taking verdictLine/gazetteLine overloads) — a tourist
   talks about "the Governor's Residence," never about "the
   ruler's seat." TourismManager gathers the fact from a
   completed seat in the town (a designated, unstamped seat
   reads as the capital's, the S1 scope rule).
2. **§60 maintenance — KEPT, trivially.** The seat is a
   completed project with a recorded block map; §60 maintains
   it like every project building, at no special priority.
3. **The existing mayor readouts — KEPT.** /town info and
   the TownHub town detail already print the mayor line
   (mayorLine); the seat adds its occupancy state to those
   same readouts (68.4), not a new screen.
**Rejected, named (no rail exists — inventing one is out of
scope):** a civic/planning anchor (nothing in TownPlanner or
the Director keys off a seat — no planner bonus, range, or
anchor effect); a §49/Director proposal desk (annexation
proposals and Director approvals already surface through the
hub buttons and /npc approveannex / denyannex — the office is
not a second inbox); a §52 property class of its own (one
reserved unit on the ordinary unit rail is the whole property
content — not listable, not a company asset, not collateral);
tier credit, treasury effects, staff (the seat counts toward
nothing in the tier ladder beyond its resident being housed,
pays nothing, employs nobody — no servants system, no court,
no audience queue).

**S7 — The name table (derived, per government).** The
stored project record carries only the template id
RULERS_SEAT. The display name resolves at render time from
the town's **current** government through the pure
logic/SeatNames (seatName / officeName / hasReservedUnit),
called by every surface that names the building: the planner
queue's readouts (the Town Needs rollup names queued and
active seat projects by it), BuildEngine's project-started
and project-completed lines (BuildEngine.displayName), the
§52 reserved unit's surfaces, the §63 draw noun, and the
seat readout line. A government change therefore renames the
seat on the next render with no migration.

| Government | Seat name | Office name |
|---|---|---|
| Republic | Mayor's Residence | Mayor's Office |
| Fascist | Governor's Residence | Governor's Office |
| Monarchy | Monarch's Manor | Royal Office |
| Theocracy | High Priest's Residence | Consistory |
| Collective | Coordinator's Quarters | Communal Office |
| Oligarchy | Magistrate's Residence | Magistrate's Office |
| Anarchist | Commons House | Commons Desk |
| Warband | Chieftain's Hall-House | War Table |
| Junta | Commander's Headquarters-Residence | Command Office |
| Feudal | Lord's Hall | Estate Office |
| Technocracy | Administrator's Residence | Administrative Office |

Notes on the honest fits: Fascist takes Tyler's "governor"
(a state-appointed administrator is the fascist idiom, and
Argutus itself is a Fascist imperium); Feudal's seat is the
*town* lord's hall, distinct from the faction-landmark MANOR
signature — a feudal faction can hold both, in different
roles; Junta takes Tyler's "commander's
headquarters-residence" verbatim. An unknown government id
resolves to the republic row — BuildMaterials.styleFor's own
fallback rule.

**Where the concept strains — flagged, not smoothed over:**
- **Anarchist.** There is no ruler, and there is no planner
  (buildQueue returns an empty queue for anarchist towns), so
  the anarchist seat is **never Director-queued and houses
  nobody as ruler**: it exists only if players designate and
  build it (S9), it is a Commons House — a civic seat with
  **no reserved unit** (createUnits reads the project's
  recorded government; SeatNames.hasReservedUnit is false
  only for anarchist, so its unit registers as an ordinary
  town unit) — and the Commons Desk is a desk. Tyler's call
  was taken at 17:01 (Q3): it ships this way.
- **Collective.** A collective has no ruler either, but it
  does have the mayor rail (a coordinator seated by its mode)
  and a planner. The seat therefore works mechanically —
  resident = the sitting coordinator (the NPC branch of the
  seat beat), tenancy moving as the rail moves — and only the
  *name* carries the humility: quarters, not a mansion. The
  bricks are the same bill; a collective that finds the
  prestige obscene can simply never build the queued project.

**S8 — Skinning: §19 already keys off government.** Bills and
layouts resolve PRIMARY through BuildMaterials.styleFor, so
both templates skin per government with no new table. One
asymmetry, stated plainly: materials are fixed at **queue
time** (the recorded block map is §60 truth), while the
**name** re-derives at every render (S7). A seat built under
a monarchy keeps its bricks under a republic — it is renamed,
not re-skinned. That matches every other building in the
system.

**S9 — Anarchist path, and designation generally.** Both new
templates join the player **designate** family (the §66
hospital/tavern pattern, text leg completed by §67): the
NpcHub Designate panel gains APARTMENT_BLOCK and RULERS_SEAT
beside /npc designate's completion list (which gains both,
and /npc point gains the seat's desk point). A player
designates a standing building and BuildingValidator judges
it: the seat requires a **desk** point (requiredPoints — the
validator's existing vocabulary; the office is a desk row)
and at least one bed in the footprint (the residence);
the apartment requires the unit count its template promises
— 6 beds read from the structure, as houses read theirs
(BuildingValidator.designationUnitsError; capacityFrom reads
beds for both, the designated-hospital rule). Designation is
the only path by which either building exists in an
anarchist town, and an alternate path everywhere else. The
seat's one-per-town guard (S1b) binds designation exactly as
it binds the queue (NpcManager.designateBuilding checks
BuildEngine.seatStanding on the capital scope — designated
projects carry no town stamp, so a designated seat is the
capital-scope seat; a designated seat also stamps its build
government on the project record, like a Director-built one,
so createUnits can judge the reserved flag and appraisals
price under it).

### 68.4 Interface parity — surfaces from birth (§67 law)

Every new surface ships GUI + text legs, same data, same
rules. Existing template-driven readouts (project lists, the
Town Needs beds/materials lines, property unit lists) carry
both buildings automatically and are named as carried, not
rebuilt.

**Apartment block.** Director queueing: automatic (A4a) —
visible in the TownHub projects/Town Needs panels ↔ /town
needs + project readout lines (carried, the queued seat and
apartment naming per S7). Player designate: NpcHub designate
panel ↔ /npc designate APARTMENT_BLOCK (S9); both judge
through BuildingValidator, both name the same refusal lines.
In-place upgrade: TownHub town detail gains the "Upgrade to
apartment block" button (slot 18, under canManage render)
↔ /town upgradeapartment <town> with tab completion — one
manager call (NpcManager.upgradeToApartment, canManage
judged inside), the SeatMath.UPGRADE_WARNING printed/clicked
identically on both legs, each leg two-step (button arm /
command arm) before executing; the Director's stricter
auto rule is Director-only (A4b). Readouts: /town info
beds/units lines ↔ TownHub town detail (carried); property
unit lists on both legs (carried — apartment units are
ordinary units).

**Ruler's seat.** Director queueing: automatic (S2) —
TownHub panels ↔ /town readout lines (carried), under the
derived name on both. Player designate: NpcHub designate
panel ↔ /npc designate RULERS_SEAT (S9); the one-per-town
refusal is the same sentence on both legs ("This town
already has a ruler's seat — one per town."). Resident
readout: /town info gains "Seat: <derived name> (<office
name>) — <resident line>" beside the existing mayor line ↔
the TownHub town detail lore gains the same line; both read
NpcManager.seatLine (mayor rail + the seat unit's
reservation, one data source; the resident line's pure form
is SeatMath.residentLine). Completion/gazette: the
project-completion line and the §63 bark/gazette noun use
the derived name (S6.1, S7) — chat text on both, since these
surfaces are text-native already. The /town usage string and
help name the new verb.

### 68.5 Planner integration and the runway rule (§65.5)

The GrowthLoop runway gate keeps SECURE_FOOD, SECURE_HOUSING,
ASSIGN_JOBS and pauses growth and QUEUE_INSTITUTION under
short runway. **Apartments are housing** — an apartment
project is SECURE_HOUSING business (deficit-driven, A4a),
queued and continued under short runway like a house; the
in-place upgrade is likewise housing business (its Director
leg runs in the build passes, not the institution step).
**The seat is QUEUE_INSTITUTION-class**: under short runway
the Director will not start it. Wiring: beside the plan-level
gate (an approved-plan/auto-plan seat start only ever runs
inside directorInstitutions, which the omitted
QUEUE_INSTITUTION step already suppresses), BuildEngine's
two auto-start paths consult a per-faction runway verdict
NpcManager installs (BuildEngine.setSeatRunwayGate — the
§65 dashboard's runwayDays against the same
director.sustainability-runway-days threshold the GrowthLoop
gate reads; ≤ 0 disables): when the head of the remaining
queue is a seat and the runway is short, the auto-start
returns and the queued seat waits for the buffer. A seat
already ACTIVE when the runway shortens finishes (buildings
under construction are never abandoned mid-map — the §60
record would be a ruin); the pause binds *starts*, as it does
everywhere else in the gate. Player-ordered starts
(designate, approve, /town startproject) are not
runway-gated — the runway rule governs the Director's own
scheduling, not a ruler's command.

### 68.6 What does NOT change (locked numbers)

Stated explicitly, as the brief demands: the 25/day wage,
§65's industry output (28) and per-gov multipliers, the §56
sell caps (incl. fascist/collective 4%), the §53 rent caps
and the 2/day default, the §52 share cap (49%) and ROI line
(150%), the tier ladder (HAMLET 5 / TOWN 10 / CITY 20
qualifying citizens), the 120 blocks/hour build rate, and
the §62 bootstrap are all untouched. Everything in §68 is a
**new** table entry — two templates, two bills, two unit
counts (6, 1), one draw weight (2) — not a move of an
existing number. The §65 ledgers close on the shipped
numbers with both buildings in the world (A6); the seat's
one-time 219-item bill is investment spend, ≈ 3–4 days of the
reference city's good-day margin, once, with zero operating
lines after (no rent, no wage, no upkeep of its own — §60
repair draws from the town's ordinary maintenance stock like
every building).

### 68.7 Judgment calls (named)

- **One pre-existing test re-pinned.** TownPlannerTest.
  hamletAndCityQueuesUnaffectedByThreadedCounts asserted the
  §62 law that threaded counts change nothing at HAMLET+;
  §68's A4a deliberately makes the threaded counts drive the
  density rule at TOWN+, so the test's CITY half now threads
  a sub-4 deficit (40 citizens / 38 housed) for the
  identical-queue claim, and Section68Test pins the ≥4
  behaviour. The HAMLET half is untouched and still holds.
- **§52 positions on an upgraded house are not settled.**
  The upgrade removes the house's units; its investor
  positions keep their records but the project's rent pool
  leaves the books with its units, so they simply never pay
  again. No settlement rail was invented for a case the brief
  does not name; the dissolution sweep (dead towns) is
  unchanged. Named here so a future ruling can add one
  deliberately.
- **Designated seats are capital-scope.** Designated projects
  carry no town stamp (the shipped §-designation shape), so a
  designated seat counts as the capital's seat for the
  one-per-town guard and the §63 draw, and a subject town's
  Director queue is not netted by it. The alternative —
  inventing a town stamp for designations — would rewrite
  every designated building's scope, not just the seat's.
- **The seat's runway gate binds the auto-start paths.** The
  approved-plan path was already plan-gated (§65.5); the new
  BuildEngine gate covers checkAutoStart/checkAutoStartScoped
  heads. TownManager.startNextProject (a player clicking
  Approve) is a player-ordered start and is not gated, per
  68.5's rule.

Files (per tree; src identical except the plugin.yml version
line): logic/SeatNames.java + logic/SeatMath.java (new),
logic/BuildMaterials.java (two bills), logic/Templates.java
(two footprints + interior flavour), logic/TownPlanner.java
(A4a density rule + S2 civic-tail seat), logic/PropertyMath
.java (unit counts 6/1), logic/BuildingValidator.java
(designation truth), logic/TourismMath.java (SEAT draw,
DestFacts seat fact + headlineNoun, noun-taking bark/gazette
overloads), store/PropertyData.java (reserved flag +
isReserved), build/BuildEngine.java (S1b hard guard,
seatStanding, runway gate, derived-name start/completion
lines, displayName), NpcManager.java (bedCapacityOf +6 term,
seat runway gate wiring, propertySeatTenancy + seatLine,
reserved-unit skips across listings/rent/rehome/grant/
backfill, propertyBuy/propertySetListing reserved refusals,
RULERS_SEAT into INSTITUTION_TEMPLATES, the upgrade core +
player/Director legs, capital auto-upgrade hook, Town Needs
seat naming, designateBuilding §68 checks + gov stamp),
TownManager.java (townBuildPass auto-upgrade),
TourismManager.java (seat fact + derived-name bark/gazette),
gui/TownHub.java (seat line, upgrade button + arm),
gui/NpcHub.java (designate panel types), command/
TownCommand.java (upgradeapartment verb + arm + seat line +
help/completion), command/NpcCommand.java (designate/point
completions), plugin.yml (version + /town usage), pom.xml +
plugin.yml (1.5.34 / 1.5.34-hybrid1). Tests: 925/925 per
variant (902 baseline + 23 new: Section68Test pins the
bills/footprints/layout counts, both TOWN gates, the
bootstrap's byte-identity, the density rule at its boundary,
the upgrade bed arithmetic + spare-bed guard, seatStanding
scopes, the Director seat start gate, the reserved unit's
creation shape incl. the anarchist exception, six ordinary
apartment units, SeatNames for all 11 governments, the
resident lines, the designation unit counts, and the SEAT
draw's weight/headline/noun; TownPlannerTest re-pinned as
named above). NOT staged and NOT deployed — §68 is stage one
of the 1.5.34 wave; the cumulative set stages at the wave's
end on Tyler's order. No GitHub push.

## 69. Tourism lodging: the hotel and the B&B (NPCs 1.5.34 / 1.5.34-hybrid1, 2026-11-30, BUILT not staged — stage two of the 1.5.34 wave under the §68 wave header)

Tyler's order, main chat, 2026-11-29 17:06 EST: "I guess also
add a hotel and stuff and bnbs — for tourism." Design of record:
HOTEL-DESIGN.md, folded in here. Built under the wave order
2026-11-30 ("Finish it all"). **SETTLED ANSWERS, adopted at
build:** Q1 — the B&B is a DESIGNATED §52 unit (a `bnb` flag on
the unit record, 2 guest rooms; must be citizen- or
player-owned), NOT a project template. Q2 — the planner queues
AT MOST ONE hotel per town; players may designate more;
capacities stack.

### 69.1 The two scales at a glance

| | HOTEL | B&B |
|---|---|---|
| Scale | project building — the town's commercial house | household — one §52 unit, spare rooms |
| Comes to exist by | planner queue (one per town) or player designation (stacking) | owner designates their own unit (69.3) |
| Footprint | 13×9, wall height 5 | — (the unit already stands) |
| Bill | PRIMARY 160 · OAK_LOG 55 · GLASS 20 · WOOL 16 = 251 | none — no build, no plot, no queue slot |
| Layout blocks | 455 (≈ 3¾ h at the shipped 120 blocks/hour) | — |
| Guest rooms | **8** (`lodging.hotel-rooms`) | **2** per unit (`lodging.bnb-rooms`) |
| Tier gate | TOWN | none — any town with §52 units |
| Staff | SHOPKEEPER citizen (the innkeeper) | the householder is the staff |
| Nightly rate | 5 (`lodging.hotel-nightly-rate`) | 4 (`lodging.bnb-nightly-rate`) |
| §52 investment | yes — real income pool (69.4) | **no** — a household takes no investors |
| §63 draw | HOTEL, weight 2 | none — a spare room pulls nobody |
| Runway class | QUEUE_INSTITUTION (paused under short runway) | outside the queue entirely |

For scale: TOWN_HALL bills 210 items, the §68 seat 219,
MARKET_HALL 166 — the hotel at 251 is the largest commercial
build short of a §30 Great Project. The B&B bills nothing: its
whole point is that the building already exists.

### 69.2 Lodging on the §63 rails — capture, not a new system

§63's stay-day spend was always *fictioned* as "lodging, food
and shopping in one §16-pattern transfer" (§63.2), dissolving
into the destination's §52 pool. §69 cuts exactly one seam into
`TourismManager` (the pure judge is `logic/LodgingMath`):

1. At **arrival** (the OUT → STAY transition), the tourist is
   assigned a lodging house if the destination has one with a
   free room that night (fill order, 69.4). The assignment —
   house kind + project/unit id (`tour-lodge-kind` /
   `tour-lodge-id` on the trip record, absent-safe: pre-1.5.34
   records read as unlodged) — is **held for the whole stay**.
   A lodged tourist's stay gains `lodging.stay-bonus-days`
   (default 1) at arrival, and the phase day is recomputed
   there, nowhere else (the tavern bonus is decided at
   generation; the lodging bonus can only be judged at
   arrival, when occupancy is a fact).
2. Each **stay day**, the planned spend is computed exactly as
   shipped §63 (cap 15, or 22.5 in a tavern town — the tavern
   multiplier applies first; lodging adds **no** cap change of
   its own). The lodging charge is then **carved out of that
   planned spend**, never added on top:
   `charge = min(nightly rate, planned spend)` (hotel 5/night,
   B&B 4/night), paid to the assigned house's operator on the
   §66 rail (69.4). The remainder follows the shipped routing
   untouched (tavern till → village purse → §52 pool →
   dissolution fallback). The purse is debited once, for the
   same total as shipped §63. Transfers only; no mint anywhere.
3. A tourist who finds no free room is **unlodged**: their trip
   is byte-identical to shipped §63 — same stay, same spend,
   same routing (pinned in Section69Test). Lodging is not a
   gate on visiting: every town that draws tourists today keeps
   drawing them.

**Capacity** is a per-town, per-night count, derived — never
stored as a depleting resource: capacity = Σ standing hotel
rooms + Σ B&B guest rooms (OPEN houses only, 69.4); occupancy =
touring records in STAY phase at this destination holding a
lodging assignment. One room holds one tourist (a trip is one
citizen; §69 invents no parties).

**Pilgrims — the NAMED GAP.** §63's flow is the trip source
NPCs runs; Faith's pilgrims travel on the Faith plugin's own
rails and NPCs never sees their arrivals (the §63.5 honesty
pattern — NPCs reads proxies, it does not reach into Faith).
Faith exposes no visitor-arrival hook, and §69 does not invent
one. Lodging therefore serves the visitors NPCs' rails bring —
§63 tourists (and any future NPCs-side visitor source);
pilgrims do not lodge until Faith exposes a visitor-arrival
hook, at which point they lodge on these exact rails with no
design change. The houses are built for them; the seam is
named, not faked.

### 69.3 How each scale comes to exist

**The hotel: a template on the shipped rails.** HOTEL joins
`Templates.footprint` (13×9×5; its layout carries four wool bed
pairs for the eight guest rooms, the house/ward convention at
hotel scale), `BuildMaterials.bill` (PRIMARY resolving per §19
government style like every template), the planner, and the
designate family, exactly as HOSPITAL and TAVERN did in §66. A
completed HOTEL project is a **station** in `HealingManager`'s
sense: `stationsOf(t, "HOTEL")`, capacity =
`lodging.hotel-rooms` (8) for a built hotel, or the validator's
counted beds clamped to the band (min 4, cap 12 —
`LodgingMath.designatedHotelRooms`) for a designated one, the
designated-capacity pattern §66 set for hospital beds. A
designation must hold at least 4 guest beds
(`BuildingValidator.designationUnitsError`). Planner emits at
most one per town (the callers' completed-template
subtraction, the tavern/hospital mechanism — Q2); players may
designate further hotels and their rooms stack — capacity is a
sum, not a flag.

**Tier gate: TOWN.** The hotel joins the planner's civic
segment at TOWN/CITY, on the HOSPITAL's tier. Queue position:
after HOSPITAL, before the mercantile hall — the §68 order
becomes houses → industry shops → doctrine overlays → market
stall → tavern → warehouse → hospital → **hotel** →
mercantile hall → signature → ruler's seat → town hall (CITY).
Nothing a town *needs* waits behind it. Doctrine: the ascetic
doctrine that removes the market row and the tavern does
**not** remove the hotel — shelter for travellers is
hospitality, not indulgence; a named judgment call, reversible
in one planner line (pinned in Section69Test).

**The B&B: a designated §52 unit, not a building (Q1).** A
`bnb` flag on the unit record (`PropertyData.isBnb` /
`setBnb`, absent-safe — the flag is the whole new storage) is
set through ONE manager call, `NpcManager.propertySetBnb`,
behind both interface legs (69.6). Rules of the flag
(`LodgingMath.bnbFlagError` — the same refusal sentences on
both legs): the unit must be **owned by a CITIZEN or a
PLAYER** — a TOWN-owned unit cannot be a B&B (the town's scale
is the hotel; a town does not run spare rooms), and the seat's
RESERVED unit never can. A citizen B&B's householder is its
owner-tenant: the unit's tenant must be the owning citizen
themselves — a citizen-owned unit tenanted by someone else is
a rental, and its landlord does not keep a B&B in somebody
else's home. A player-owned unit carries no tenancy condition.
Guest rooms per B&B: 2. One B&B per unit; a citizen who owns
two units may flag both. **Who flips the flag:** the player
owner of a PLAYER unit; for a CITIZEN unit, the leader of the
unit's faction, on the householder's behalf — the householder
is a citizen and has no hands to click with (the
designate-family precedent; a named judgment call).

### 69.4 Operators, staff, and where the coin lands

**The hotel runs on §66.8's derivation, verbatim.** A hotel's
operator is read off the §52 books exactly as a hospital's or
tavern's is (`HealingManager.operatorOf`): the largest live
§52 investment position on the HOTEL project operates it
(PLAYER or COMPANY, paid on their own rails); a designated
hotel is its designator's business; an unfunded public build
is the TOWN's. The nightly charge pays through the same
`payOperator` switch §66 built: COMPANY → company treasury,
PLAYER → Vault wallet, TOWN → the §52 town pool. One extension
the B&B forces, made in the shared switch so all stations gain
it honestly (`payOperator`'s new CITIZEN case): a **CITIZEN**
operator → the citizen's purse (the §52.3 citizen-rent
precedent — purses are how citizens are paid everywhere in
this system). A B&B's operator is its owner by construction:
a citizen householder is paid into their purse on that case; a
player owner into their Vault wallet. A free village's lodging
pays the **village purse** (the VILLAGE case, 69.5).

**Staffing.** A built hotel is OPEN when an ACTIVE, uninjured
**SHOPKEEPER** citizen of the town is on staff — the
innkeeper, the existing role set's honest equivalent, on the
barkeep precedent: `HealingManager.innkeeperStaffed` IS the
barkeep check. Named plainly: the §66 predicates are
town-level booleans, so one shopkeeper satisfies both the
tavern and the hotel checks; §69 follows the pattern rather
than inventing a staffing ledger, and says so. An unstaffed
hotel takes no guests (capacity that night is 0). Stock: an
open hotel draws `lodging.hotel-food-per-day` (default 4)
food units from the town's real food chest at the daily beat
(the tavern's stock rail at hotel scale, inside the
day-watermarked healing pass); a dry or unreadable chest
closes the hotel to *new* assignments that night — guests
already holding rooms finish their stay (their breakfast is
the house's problem, priced into the rate; no new rule is
invented for it). A B&B is staffed by its householder by
definition: a citizen B&B is open while its householder is
ACTIVE, uninjured, and home (not touring, not away); a player
B&B is open while flagged (a player's comings and goings are
not simulated anywhere in this system, and §69 does not
start). A B&B with guests booked draws
`lodging.bnb-food-per-day` (default 1) from the town food
chest per occupied night; a dry or unreadable chest means no
guests that night — the tavern's rule at household scale. All
open predicates' arithmetic is `LodgingMath.hotelOpen` /
`bnbOpen` / `stockCovers`, test-pinned.

**Fill order.** When a tourist arrives and several houses have
rooms: the hotel first (the commercial house, built for this),
then B&Bs in unit-registry order. Within multiple hotels,
project order. The order is fixed and testable, not a roll
(`LodgingMath.fillOrder` / `assign`).

**§52 investment: extended to the hotel, refused to the B&B.**
The seat (§68 S5) refused investment because its only unit is
reserved at zero rent — no pool, a position could never
retire. The hotel is the opposite case: it has a real, nightly
income stream. HOTEL is therefore **not** added to §52.4's
institution exclusion list (`INSTITUTION_TEMPLATES`); it is
investable like any queued build — escrow into the queued
project, queue priority, position formation at completion, all
verbatim — and it mints no §52 units of its own
(`unitsForTemplate` stays 0; its income is the nightly charge,
not rent). Its income reaches positions on the two rails
§66.8 already runs: town-operated, the nightly charges land
in the §52 pool and `townPoolDaily` splits them pro-rata under
the shipped caps (incomeShareTotal ≤ 49%, payouts capped at
the 150% ROI retirement); investor-operated, the operator
*is* the largest position and takes the coin directly. The
B&B takes no positions: there is no project to escrow into,
and a household's spare-room income is the householder's,
whole. Named, not an oversight (pinned: no tier ever queues a
"B&B" template — the flag is the only route).

**If the operator cannot be paid** (a PLAYER operator while
Vault has no live economy — `HealingManager.operatorPayable`):
the night's charge is not taken — the guest lodges free that
night and the full planned spend routes as usual, rather than
coin entering limbo, on §52.6(4)'s precedent.

**Runway class.** The hotel is QUEUE_INSTITUTION-class: under
short runway the Director will not start one
(`LodgingMath.directorMayStartHotel`; wired through the same
BuildEngine runway gate the §68 seat installed — the gate now
binds RULERS_SEAT and HOTEL heads on both auto-start paths). A
hotel already ACTIVE when the runway shortens finishes; the
pause binds starts, as everywhere else in the gate.
Player-ordered starts are not runway-gated.

### 69.5 The draw picture

**HOTEL joins `TourismMath.Draw` at weight 2** — the
MARKET / TAVERN / SEAT class, below CAPITAL (3). `DestFacts`
gains a `hotel` fact (a completed HOTEL project standing in
the town; open-or-not is a nightly fact and the draw reads
standing, exactly as the TAVERN draw reads `tavernPresent`,
not `tavernOpen`; the pre-§69 constructor shapes delegate with
no hotel). Headline order: HOTEL slots after TAVERN and
before CITY — among the weight-2 peers the order is cosmetic,
and a tourist who came for the hotel says so: the spoken noun
is **"the hotel"** (`Draw.noun()`). No §63 weight moves; SEAT
(2) and HOTEL (2) are peers and coexist.

**The B&B draws nothing** — named decision: one household's
spare rooms do not pull a traveller across the map. A B&B
earns from the flow other draws bring (pinned: no B&B draw
exists in the table).

**Villages.** A free village's lodging earns its purse on the
tourist rail exactly like its census tavern (§66.12): the
nightly charge (at the B&B rate — household scale) of a lodged
tourist whose house is the village's lodging lands in the
**village purse**, and the generic routing is skipped for that
share. Village lodging is read by the §64 census the way the
census reads everything — a building it can point at: the
census already counts real beds in real houses (`bedRefs`); a
village's lodging is read as **spare beds — beds in village
houses beyond the village's resident count, capped at 4**
(`LodgingMath.villageSpareBeds`, computed in
`SiteSurvey.scanVillage` with the house count as the census's
resident-household proxy). The census puts `lodging` = that
count; a village-born town annexed into a faction keeps the
credit the way it keeps its census tavern (§66.12's
completedCount credit pattern: census lodging is never
replaced by a queued duplicate — the Director builds a HOTEL
in such a town only as the town-scale step up, and both
capacities sum, since capacity is a sum over houses).
**Lodging is a service, not culture.** A village never
*originates* a lodging draw (no new VILLAGE_SIGHT source —
the sights stay church / library / cartographer); it hosts
the flow those draws and its tavern bring, and earns for
hosting. Copy-and-relay is untouched: nothing about a
village's inn makes it a landmark, a style source, or a
culture origin. §64's law holds verbatim.

### 69.6 §65 reconciliation — the ledgers still close

Lodging moves **no new money into existence and no new money
into a tourist's day**: the nightly charge is carved from the
stay-day spend whose cap (15, or 22.5 in a tavern town) and
purse fraction §69 does not touch (pinned: charge + remainder
reconstructs the plan exactly, at every plan size). §65.3
lever 6 counted tourism "at shipped §63 rates (≈ +5/day for a
capital city) — not inflated, not tuned"; §69 keeps that
promise arithmetically. The §65.2 good-day ledger is therefore
**unchanged: OUT 707.5, IN 749.2, NET +41.7/day (+5.9%)** —
the tourism line inside it is the same 5, differently
*routed*. Shown as §65 honesty requires, as a memo line under
the ledger, never folded in:

  MEMO — lodging, reference city, stated occupancy: the
  +5/day tourism line implies ≈ 0.4 lodged-or-not stay-days
  per day at the shipped spend plan (≈ 10–15/day spend).
  IF the reference city runs a TOWN-operated hotel and its
  guests lodge there, ≈ 5 × 0.4 ≈ **2/day of that line routes
  through the hotel's books into the same §52 pool** — same
  account, same total, a named door. IF a PRIVATE operator
  runs the hotel, that ≈ 2/day leaves the treasury loop to
  the operator — an honest leak of exactly the §66.11
  private-tavern kind (the operator's business income); worst
  case, every tourist night captured privately, the leak is
  the whole tourism line (≈ 5/day) and the good day reads
  ≈ +36.7 — still inside the band, stated, not hidden.

Two §69 effects are real income the ledger does **not** book,
named so nobody books them later by accident: (1) the lodged
stay extension (+1 night) adds purse-bounded stay-days — a
lodged tourist spends another day, bounded by the purse they
carried and the 14-day cooldown; it is an import of other
towns' coin, worth roughly +1–2/day to a lodging capital at
shipped arrival rates, and §65's discipline (counted at
shipped rates, not inflated) leaves it **unbooked upside**;
(2) B&B income lands in citizen purses and player wallets —
household income outside the treasury ledger entirely, like
§52.3 citizen rent; it sustains households, not the town
account, and appears in no §65 line.

**The badly-run case does not change: −300/day stands.** Its
ledger already assumes tourism 0 — no visitors, no lodging
income; a badly-run town that builds a grand hotel owns an
empty grand hotel (its build bill is one-time investment
spend, ≈ 4–5 days of the good-day margin, and §65's runway
rule already pauses QUEUE_INSTITUTION starts — the hotel's
class — when the buffer thins). Lodging income is
visitor-dependent by construction; it rewards towns that
draw, and it rescues nobody. Sustainability stays earned.

### 69.7 Interface parity — surfaces from birth

Tyler's interface law (GUI path · text path · same data, same
rules) applies to every new surface. Readouts that already
carry stations and units (Town Needs, property lists, project
lists) gain lodging by extension of their existing records and
are named as carried, not rebuilt.

- **Designate a hotel**: the TownHub/NpcHub designate panel
  gains HOTEL ↔ `/npc designate HOTEL` — the §66/§67 designate
  family, both legs judging through `BuildingValidator` (beds
  → rooms), both printing the same refusal lines.
- **Flag a B&B**: HousingBoard unit row action "Run as B&B" /
  "Stop running as B&B" (shift+right-click on a unit the
  viewer may flag) ↔ `/property bnb <unit> [on|off]` with tab
  completion — one manager call (`propertySetBnb`); the
  ownership / town-owned / tenant-mismatch refusals are the
  same sentences on both legs. The board's unit rows and the
  `/property mine` / `/property info` text show the B&B flag
  and the unit's lifetime guest-nights on both legs.
- **Operate**: no daily player action exists or is needed —
  the operator derivation (69.4) is automatic on both legs
  because there is only one derivation. The operator's
  identity is *read out* on both legs (below), never set
  through a second door.
- **Readouts**: Town Needs gains a **Lodging** section from
  one `NeedsMath.LodgingNeed` record, printed identically in
  the TownHub panel (slot 33) and `/town needs`: hotel
  standing/rooms/operator, B&Bs standing and their keepers,
  tonight's occupancy (lodged / capacity), and lifetime
  guest-nights (a new TownStore counter, `townGuestNights`,
  beside `townVisitors`). Lodging, like §66.7's Care, is
  REPORTED, never gated: the Needs `allMet` verdict ignores
  it — a lodging-less town is a town whose visitors sleep
  informal, not an unmet need. (`NeedsMath.Report`'s pre-§69
  constructor delegates with no lodging.)
- **Invest**: a queued HOTEL appears in `/invest` targets and
  the housing board's Investments page by the existing rails
  (carried — it is a queued project not on the exclusion
  list); positions on a completed hotel read out through
  `/invest info` and the board identically, as today.
- **The tourist's side**: no new surface — the trip-report
  bark and gazette gain "the hotel" as a headline noun through
  `Draw.noun()` (69.5), chat text on both, as §63's story
  layer already is.

### 69.8 What does NOT change (locked numbers)

Stated explicitly: the 25/day wage; the §63 trip numbers
(min-purse 40, daily-chance 0.05, cooldown 14, stay 1–2,
daily-spend-cap 15, spend fraction 0.25) and every existing
§63 draw weight; the tavern's stay bonus (+1) and cap
multiplier (×1.5) — lodging's stay bonus is a separate,
additional config on its own key; the §53 rent caps; the §52
share cap (49%) and ROI line (150%); §56's caps and floors;
the tier ladder; 120 blocks/hour. Everything in §69 is a
**new** table entry — one template, one bill, two room counts
(8, 2), two nightly rates (5, 4), one draw weight (2) — not a
move of an existing number. New config, one `lodging:`
section: enabled (true), hotel-rooms (8),
hotel-nightly-rate (5), hotel-food-per-day (4), bnb-rooms
(2), bnb-nightly-rate (4), bnb-food-per-day (1),
stay-bonus-days (1).

### 69.9 Judgment calls (named)

- **The citizen-B&B flag door.** The brief has the owner flag
  their own unit; a citizen owner has no hands. The faction
  leader of the unit's faction flags a citizen unit on the
  householder's behalf (69.3) — the only playable door, on the
  designate-family precedent. Player units are flagged by
  their owner only, as designed.
- **Village census residents.** The census cannot count
  vanilla villagers (they are never plugin citizens, §64.1);
  `scanVillage` reads spare beds beyond the house count — the
  census's own resident-household proxy — capped at 4. The
  pure rule (`LodgingMath.villageSpareBeds(beds, residents)`)
  takes the resident count explicitly, so a better resident
  source can be threaded later without a design change.
- **The village lodging rate.** The brief prices village
  lodging's purse credit but names no village rate; a village's
  spare beds are household scale, so the B&B rate (4) applies —
  stated here so a future ruling can move it deliberately.
- **Guest-nights count paid and unpaid lodged nights alike.**
  The TownStore `townGuestNights` counter and a B&B unit's
  `bnbGuestNights` increment on every lodged stay day the
  tourist actually spends (a night the operator could not be
  paid still happened — the guest slept there). The coin, not
  the night, is what the cannot-pay rule withholds.
- **The hotel food draw is per open hotel, not per guest.**
  The brief's stock rail is the tavern's: a flat daily draw
  (4/day) for an open hotel, 1 per occupied B&B night. Two
  designated hotels in one town each draw their 4 — capacity
  stacking has a stock cost, which is the honest price of Q2.

Files (per tree; src identical except the plugin.yml version
line): NEW logic/LodgingMath.java (capacity sum, charge clamp,
fill order, open predicates' arithmetic, B&B eligibility,
designated-rooms band, village spare beds, runway verdict),
logic/Templates.java (HOTEL footprint + guest-room bed pairs),
logic/BuildMaterials.java (HOTEL bill), logic/TownPlanner.java
(hotel after HOSPITAL, before the mercantile hall; ascetic
keeps it), logic/BuildingValidator.java (HOTEL capacity =
counted beds; ≥4-bed designation truth), logic/TourismMath.java
(HOTEL draw + DestFacts hotel fact), logic/NeedsMath.java
(LodgingNeed record + Report section, pre-§69 constructor
kept), store/PropertyData.java (bnb flag + guest-night
counter), store/TownStore.java (townGuestNights counter,
persisted beside townVisitors), model/NpcRecord.java
(tour-lodge-kind / tour-lodge-id, absent-safe),
build/SiteSurvey.java (census lodging), build/BuildEngine.java
(hotel joins the seat's runway gate), HealingManager.java
(HOTEL station rooms, lodgingStations / assignLodging /
lodgingOccupancy / lodgingSummary, payOperator CITIZEN +
VILLAGE cases + operatorPayable / payStationOperator, the
daily lodging stock draw inside the healing pass),
TourismManager.java (arrival assignment + stay bonus, the
stay-day carve-out, the HOTEL destination fact),
NpcManager.java (townNeedsReport lodging section,
propertySetBnb + bnbRightsError), gui/TownHub.java (Needs
Lodging item), gui/NpcHub.java (designate panel HOTEL),
gui/HousingBoard.java (B&B row action + flag/guest-night
lore), command/TownCommand.java (/town needs Lodging
section), command/NpcCommand.java (designate completion),
PropertyCommands.java (/property bnb + flag display +
completion), resources/config.yml (lodging: section),
resources/plugin.yml (/property usage gains bnb; version
unchanged at 1.5.34 / 1.5.34-hybrid1 — the wave does not
bump). Tests: 953/953 per variant (925 baseline + 28 new:
Section69Test pins the hotel bill/footprint/layout count,
the TOWN gate, the queue position after HOSPITAL and before
the mercantile hall, the ascetic exception, the planner's
one-hotel cap, the runway class, fill order hotel-before-B&B,
capacity stacking and open-only counting, assignment
exhaustion, the carve-out clamp at planned spend (5/4, never
additive, tavern-cap plan unchanged), unlodged byte-identity
of stay and spend, +1 stay night only when lodged, staffing/
food closure for hotel and B&B, the designated-rooms band,
B&B designation rules (ownership, owner-tenant, town-owned
and reserved refusals, flag round-trip), the HOTEL draw's
weight/headline order/noun, the B&B's drawlessness, village
spare beds capped at 4, and the §65 carve-out identity). No
pre-existing test was re-pinned. NOT staged and NOT
deployed — §69 is stage two of the 1.5.34 wave; the
cumulative set stages at the wave's end on Tyler's order. No
GitHub push.

## 70. The construction law: a started build does not stop (NPCs 1.5.34 / 1.5.34-hybrid1, 2026-11-30, BUILT not staged — stage three of the 1.5.34 wave under the §68 wave header)

Tyler's order, main chat, 2026-11-29 18:25 EST: "once started
let it continue even if players build something or remove
something, especially if its just a tree or bush or something.
they might be doing it to get it out of the way." And 18:28:
"if it doesnt get it in enough time, it will buy it." Design
of record: CONSTRUCTION-LAW-DESIGN.md, folded in here. Built
under the wave order 2026-11-30 ("Finish it all").

**THE LAW (70.0).** Once a project has started, it continues
until it is complete or lawfully stopped (70.8). The world
changing under it is never a stop: a player REMOVING blocks at
the site never halts construction; a player PLACING blocks at
the site never halts construction; foliage removal is a
non-event (a tree the plan expected to clear, already gone
when the builder arrives, reads as already-cleared — the
player may be helping). A material stock-out idles a build
only when nothing it still owes is payable from stock on
hand — and idling is not stopping: the project stays ACTIVE,
its contracts stay posted, and it resumes the step stock
returns. "Construction stopped" is never the outcome of a
player's edits.

The incident behind it (diagnosed live 2026-11-29): Tyler
felled a tree at his capital's plot and the CITIZEN_HOUSE
build appeared to stop. The tree was innocent — the engine
had hit an OAK_PLANKS stock-out and halted the WHOLE build at
the first unpayable entry (71/98 placed, chest at zero
planks), never looking at the entries behind it. And had the
tree stood in a not-yet-placed footprint cell, `placeOne`
would have skipped those entries PERMANENTLY — silent holes
in the finished house. Both defects die here.

### 70.1 What the shipped engine did (the four defects)

1. **Strict layout order, monotonic cursor** — nothing behind
   the cursor was ever revisited.
2. **Obstruction = permanent skip** — a target cell whose
   block was not in REPLACEABLE was passed over forever
   ("conservative: never replace an existing block"); logs
   and leaves were not in REPLACEABLE, so a standing tree in
   the footprint meant permanent holes. No record survived.
3. **Stock-out = whole-build halt** — `placeOne` returned
   false at the first unpayable entry; every later entry,
   payable or not, waited behind the one missing material.
4. **Removed plan blocks were invisible** — the cursor never
   went back, and §60's scan diffed COMPLETED buildings only,
   so a block broken mid-build was a permanent hole; and
   completion fired on cursor exhaustion (all entries
   VISITED, not all entries STANDING).

### 70.2 The model change — from a cursor to a bill

`placed` stays the high-water cursor (entries before it have
been VISITED). Two persisted fields join the project record
(absent = empty/default; old saves load unchanged):

- **`pending-blocks`** — the CONSTRUCTION BILL: entries
  visited but not standing — skipped, unpayable, or knocked
  out after placement. Encoded exactly as §60's
  `repair-blocks` (space-joined layout entries). Placed
  entries dedupe by cell; shipbuild consume entries
  (`C:MATERIAL`) never dedupe — each is a unit owed.
- **`held-entries`** — the bill's annotated subset the
  builder's hands are off (70.4), encoded
  `x,y,z,MATERIAL>STANDING` so the readout names what stands
  in the way.

The step algorithm (the pure planning half lives in
`logic/BuildMath`; `BuildEngine` keeps the world-touching
shell — the MaintenanceMath split): **bill first** (what the
build already owes is older work than anything new), **then
the cursor**; one step attempts at most
**`building.skip-window` (default 64)** entries past its last
placement across bill + cursor combined, so a deep stock-out
cannot make a step scan a 2,000-entry layout end-to-end.
**Every failure is a bill entry, never a return-false.** A
step that places nothing changes no placement state: the
project idles, ACTIVE. Both steppers (live `stepProject`,
§37 `remoteStepProject`) run the same reworked core, as they
shared `placeOne` before. Shipbuild consume entries and
tunnel excavation entries (`R:`) flow through the same bill:
a shipbuild stock-out pends its consume entry and the scan
continues; excavation entries never stock out and never
bill, and their lava/water rule is untouched (70.8). Rates
and the builder-presence gate are unchanged.

### 70.3 Case 1 — foliage in a footprint cell

**The builder clears foliage at the step that needs the cell;
a player who cleared it first is a non-event.**

- **The foliage set (one definition, shared):** everything
  in REPLACEABLE ∪ `TerraformMath.VEGETATION` (SitePrep's
  plant list, hoisted to TerraformMath in this section so
  prep and the build step read ONE set) ∪ every material
  with `isLog || isLeaves` in `TerraformMath.
  DEFAULT_WHITELIST` — the natural logs and leaves of every
  wood type. **Stripped logs are not foliage** (an axe made
  them — player work, 70.4). The classifier is
  `BuildMath.classify` / `BuildMath.isFoliage`.
- **The act is cell-local.** The builder sets the cell to AIR
  and places the plan block **in the same step** — clearing
  is not separately rate-charged. No flood-fill: only the
  layout's own cells are ever cleared. SitePrep's whole-tree
  felling stays a start-of-project act; the per-step pass is
  the remainder for whatever prep missed, whatever grew
  back, whatever stood in a cell prep's budget never
  reached.
- **Protection still governs.** Per-step clearing judges the
  cell through `TerraformMath.removalRejection` with the
  project's faction facts whenever the protection layers are
  available (via SitePrep's per-step gate). Any rejection →
  the entry pends as HELD. **No protection layer → foliage
  clearing stands down entirely** — prep's posture, inherited
  verbatim: protection is not optional. A player-planted
  sapling grown into the footprint is judged by registry and
  seed-diff; doubt protects it. A registry-proved log is not
  foliage at all — it classifies as an ordinary solid
  (70.4). Foliage clearing follows the terraform master
  switch + per-faction toggle: off → pend, not fell.
- **Drops ride prep's haul rail.** Cleared logs route to the
  project's material chest (`storeForProject`); logs that
  don't fit drop at the cell; **leaves and plants vanish**.
- **Stock is checked before anything is cleared:** an
  unpayable foliage/clear entry pends with the cell
  untouched.
- **The player's axe is a non-event by construction** — an
  already-cleared cell reads AIR (REPLACEABLE) and nothing
  anywhere records that anything happened.

### 70.4 Case 2 — a player-placed block in a footprint cell

**The builder removes the obstruction and places the plan
block — except the protected classes, which pend as held and
are never touched.** Every non-REPLACEABLE occupant is
classified by `BuildMath.classify` into:

- **CLEAR** — foliage (70.3), or an ordinary solid. Removed
  and replaced in the same step. This includes a block the
  Core registry records as player-placed: the registry
  protects player work from TERRAIN PREP (§35); it does not
  outrank the project's own recorded layout, which predates
  the edit. A removed obstruction the registry proves
  player-placed **drops at the cell** — the player's
  property, recoverable where it stood, never silently
  destroyed, never into the material chest. An unrecorded
  solid vanishes (it reads as terrain).
- **HELD** — hands off; the entry joins the bill as held
  with the standing material named, and the build continues
  with everything else. The held classes, exhaustively:
  **any block entity** (TileState — a placed chest is never
  opened, read, spilled, or voided; its contents are not the
  build's business); **unbreakables** (bedrock); **another
  plan's cells** (any cell recorded in a COMPLETED project's
  block map or another ACTIVE project's layout — plan-vs-plan
  resolves first-come; the later plan pends, never
  demolishes); **liquid** standing in the cell; **cells in
  another faction's claim**; **foliage the protection layers
  reject** (70.3).
- **Visibility.** The first time an entry is held (or the
  obstruction changes), the project emits an `NpcEvents` line
  naming the project, the cell, and what stands in the way.
  Moving the obstruction frees the entry at the next step
  that attempts it — no human has to tell the build.
- **Switch.** `building.clear-obstructions` (default
  `true`): false restores the conservative posture for
  CLEAR-class solids — as PENDING, never again as permanent
  skips. The bill is §70's regardless of the switch.

### 70.5 Case 3 — a player removes a block the build placed

**The build re-places what's missing, found by the §60 scan
turned on ACTIVE projects.** `BuildEngine.
scanActiveProjectDamage` is `scanProjectDamage` restricted
to the **visited prefix** (entry index < `placed`), run for
ACTIVE BUILDING projects on the same Director surfaces and
cadence §60 already runs on (inside the §60 maintenance
pass, under its gates). The fold-in (`constructionPass`): a
visited entry observed **missing** joins the bill; a visited
entry observed **altered** also joins the bill, and 70.4's
classifier judges the standing block when the bill is
worked. **The named divergence from §60:** after completion,
altered means hands-off forever (§60's shipped rule,
unchanged); DURING construction the plan outranks the edit.
The boundary is the completion flip (70.9) and it is
deliberately sharp.

**Material accounting is honest double-pay.** Re-placement
consumes from the project chest through the same `consume`
call as first placement — the town pays again for a block a
player broke; the broken block's drop was the player's
salvage. If the chest can't pay, the entry pends and its
contract posts (70.6/70.7). **Self-healing:** if anyone
restores the cell before the bill is worked, the next scan
reads it intact and the entry leaves the bill unworked,
exactly §60's off-the-bill rule. (The scan-cap arithmetic is
the brief's: at cap 2048 vs the 120/hour build rate the scan
outruns the build by an order of magnitude at every
realistic size; no new budget.)

### 70.6 Case 4 — material stock-out: keep building what's payable

An entry whose material the chest can't pay joins the bill,
its shortfall contract posts (the shipped rail, unchanged in
price and funding), and the scan moves to the next entry
**within the same step**. The step ends on a placement, on
its budget (remote step), or on the skip-window bound —
never on a refusal. Bill-first ordering means the moment
stock lands — a hauler's delivery, a player's deposit, the
70.7 import — the next step works the bill before new
layout. Layout order is structural in appearance only:
`setType` placement simulates no support physics, so the
final standing set is identical whatever order entries place
in; what skip-ahead changes is the mid-build silhouette,
and completion correctness is order-independent here.

**Dedupe is a set.** `contractPostedFor` is now a
comma-joined SET of material names (a legacy single value
parses as a one-element set): one open contract per missing
material per project, each riding its own 70.7 clock. A
material leaves the set when an entry of that material
places again, so a later second stock-out of the same
material can post afresh. `repairContractPostedFor` takes
the same set semantics through the shared helper (its step
behaviour is otherwise untouched).

### 70.7 Case 5 — the buy clock: "if it doesn't get it in enough time, it will buy it"

**The buy-it rule was ALREADY SHIPPED in §50** — the
deadline import (`directorDeadlineImports`): an engine
shortfall contract ("Town project supply: …", FACTION /
DELIVERY / OPEN, qty 64, 72-hour expiry) untouched for
`director.procure-after-days` (**default 2 wall-clock days,
kept**) imports at **max(1.5× market, the contract's own
unit price)** (`director.import-price-mult`), treasury-paid,
money burned, bounded by the daily cap 400 / action cap 200
/ reserve floor (`TradeMath.importQuote`), into the
project's own chest, the contract cancelled exactly once.
§70 does not rebuild any of that — the locked numbers do not
move. §70 names the clock (start = the shortfall contract's
`createdAt`, the same instant the first entry pends for
stock; one clock per material per project; worst case =
deadline + one step) and repairs the three edge gaps where
the shipped chain broke:

- **GAP-1 — partial delivery was import-proof.** The
  selection skipped any contract with `delivered() > 0`.
  FIXED: `TradeMath.deadlineImportable` covers the REMAINDER
  of an unaccepted partially-delivered contract
  (`TradeMath.remaining` already computed the owed slice).
  ACCEPTED contracts stay untouchable (Republic law: a
  poster cannot cancel an accepted contract); for those, the
  deadline's arrival is logged on the Director's activity
  rail + briefing (`IMPORT_WAIT`), and the shortfall's
  effective deadline extends to the contract's own 72-hour
  expiry, where GAP-2's hygiene lets the engine re-post and
  the fresh contract runs its own clock. Worst case for an
  accepted-and-abandoned contract: 72 h + 2 days — bounded
  and named, never forever.
- **GAP-2 — the dedupe flag outlived its contract.**
  `contractPostedFor` was cleared only at project creation
  and after a successful import — never when a hauler filled
  the contract or it expired, so a second stock-out of the
  same material posted nothing and ran no clock. FIXED (flag
  hygiene, local to the engine): when the stall path finds
  the chest short and the flag set names the material, it
  verifies the board (`CompaniesHook.
  liveSupplyContractExists` — a live OPEN/ACCEPTED contract
  carrying this project's description + item) before
  honouring the dedupe (`BuildMath.flagStale`). No live
  contract → the flag is stale → the material leaves the set
  and re-posts on the spot. No Companies change.
- **GAP-3 — delivery could feed the wrong twin.**
  `importChestFor` / `clearEngineContractFlag` matched
  projects by template name alone. FIXED: `engineProjectFor`
  prefers the project whose store chest equals the
  contract's §67-stamped delivery point
  (`BuildMath.preferByDeliveryPoint`; `CompaniesHook.
  ContractInfo` now carries `deliveryPoint`, read
  reflectively, absent on pre-1.3.4 Companies); template
  match remains the fallback when no stamp resolves, and the
  flag clear touches only the chosen project, removing only
  the imported material from its set.

**When the treasury can't cover it** (shipped §50, named):
the import slices to what the caps allow; the remainder
re-enters the normal flow and re-posts at the next stall,
its clock restarting with the new contract. At or below the
reserve floor the quote is zero and the contract stands,
pass after pass, until its 72-hour expiry — where GAP-2's
hygiene re-posts and the clock runs again. The deadline
slips; it does not disappear, and it never reaches through
the floor. No credit, no debt, no priority queue beyond the
shipped oldest-contract-first order.

### 70.8 What still stops a build

The survivors, named so the law is never read as "nothing
can ever stop": **governance** (cancellation, pause,
abandonment by the town/Director rails that own the project
— untouched); **geology** (a TUNNEL/SUBWAY excavation entry
that hits lava or water sets the shipped terminal BLOCKED
state and reports — the ground refused, not a player);
**the world ending** (an origin whose world is gone: the
live step CANCELS, the remote step waits silently — both
shipped). And the non-stops, in so many words: builder
absence is a pace gate, stock-out is an idle (70.6–70.7),
and **any block placed or removed by any player at any cell
of the site is not on this list and never joins it.**

### 70.9 §60 interplay — the handoff at completion

**Completion judge** (`BuildMath.completionVerdict`, run by
the steppers when a step leaves the cursor swept, and by
the Director construction pass): a project completes when
(a) the cursor has swept the full layout, (b) the
construction bill holds no unheld entries, and (c) a
verification scan finds no missing entries among OBSERVED
cells (observed-missing cells fold back onto the bill
instead of completing over a hole). Unobserved cells
(unloaded chunks) DEFER the verdict: under §60 unknown is
not damage; under §70 unknown is not standing either.

**Completion with holds.** If every remaining bill entry is
held (70.4), the project completes WITH holds: state
COMPLETE, `held-entries` persisting on the record. A
building is not hostage to a player's chest standing in one
cell. From the flip, §60 treats held cells exactly as
altered — reported, hands off — and §52 unit minting
proceeds on the template as shipped. The handoff is clean
by construction: the bill is empty of everything but holds
at the flip, so §60 inherits nothing but the recorded map
it already reads. A swap made an hour AFTER completion
stands where the same swap an hour BEFORE would have been
cleared under 70.5 — the boundary is the state flip, named
here as the known seam, not discovered later as a bug.

### 70.10 Parity — surfaces

No new surface; the three touch-points are existing pairs,
each fed by one source, shipped both legs in the same
change:

- **Town Needs** (TownHub GUI panel ↔ `/town needs` text):
  `NeedsMath.remainingBill` is bill-aware — a project's
  needs are its cursor-remaining entries PLUS its
  construction bill (deduped by entry), and held entries
  gain their own line naming the obstruction
  (`BuildMath.heldLine`: "held: OAK_LOG — a CHEST stands in
  the way"). Both legs render the one NeedsMath report.
- **Project progress** (NpcHub Town & Roads panel ↔
  `/npc town` text): the per-project line is
  `BuildMath.progressLine` via `BuildEngine.
  progressLineFor` — "83/98 standing · 3 pending · 1 held" —
  from the one source both legs consume.
- **Events**: the first-hold line (70.4) and §50's import
  lines ride `NpcEvents` and the Director activity log,
  which the Gazette and event surfaces already render on
  both legs.

### 70.11 Config and persistence — summary

**New config** (both trees' `config.yml`, commented in the
house style): `building.skip-window: 64` (entries one step
may attempt past its last placement), `building.
clear-obstructions: true` (the 70.4 CLEAR-class master
switch). **Reused, unmoved:** `building.blocks-per-hour`
(120), `director.procure-after-days` (2), `director.
import-price-mult` (1.5), `director.terraform.*`,
`director.maintenance-scan-cap` (2048).

**Persistence** (project map; absent = empty/default, old
saves load unchanged): `pending-blocks` (the construction
bill, §60's encoding), `held-entries`
(`x,y,z,MATERIAL>STANDING` records), `contractPostedFor`
(now a comma-joined set; `repairContractPostedFor` the
same).

**Files:** logic/BuildMath.java (new — the classifier, the
step scan planner, the bill/held bookkeeping, the
completion judge, the progress/held readout strings, the
dedupe-set + GAP-2/GAP-3 helpers), logic/TerraformMath.java
(VEGETATION hoisted — one foliage definition),
logic/TradeMath.java (deadlineImportable +
acceptedPastDeadline — the GAP-1 verdicts),
logic/NeedsMath.java (bill-aware remainingBill + ProjectNeed
held lines, pre-§70 constructor kept), build/BuildEngine.java
(the stepWork core replacing placeOne's halt/skip semantics,
constructionPass + scanActiveProjectDamage, set-valued
dedupe with board verification, GAP-3-aware flag clearing
lives in NpcManager), build/SitePrep.java (the per-step
foliage gate: terraformOn / protectionReady /
foliageRejection), hook/CompaniesHook.java (ContractInfo
carries the §67 deliveryPoint; liveSupplyContractExists),
NpcManager.java (GAP-1 selection + accepted-deadline
briefing, GAP-3 engineProjectFor feeding importChestFor +
clearEngineContractFlag, the §70.5 construction fold-in in
the §60 pass, bill-aware townNeedsReport), gui/NpcHub.java
+ command/NpcCommand.java (the one progress line, both
legs), gui/TownHub.java + command/TownCommand.java (held
lines, both legs), resources/config.yml (the two building
keys). Tests: 979/979 per variant (953 baseline + 26 new:
Section70Test pins P1–P25 of the design brief — the foliage
classes and their protection postures, the held classes and
their naming, the §60/§70 altered seam from both sides,
skip-ahead + bill-first resume, the skip-window bound, the
dedupe set, the §50 price fence, GAP-1 remainder import +
accepted-untouchable, GAP-2 flag hygiene on fill and on
expiry, GAP-3 chest preference, the reserve-floor zero
quote, standing-not-visited completion, completion with
holds, and the P25 parity fixture — plus the bill-encoding
edges). No pre-existing test was re-pinned; one NeedsMath
null-entry guard was hardened in passing. NOT staged and
NOT deployed — §70 is stage three of the 1.5.34 wave; the
cumulative set stages at the wave's end on Tyler's order.
No GitHub push.

## 71. Company donations — giving by government law (NPCs 1.5.34 / 1.5.34-hybrid1, 2026-11-30, BUILT not staged — stage four of the 1.5.34 wave under the §68 wave header)

Tyler's order (main chat, 2026-11-29 18:31 EST): "let companies
donate, based on government type." The design brief
(COMPANY-DONATIONS-DESIGN.md) is folded in here as built. The
Companies side shipped first (ArgutusCompanies 1.3.14: the
write-off act, the waiver flag, the stateLevy seam, the HQ
claim key, and the reflective record seam); this stage builds
the NPCs side against those exact signatures. **Settled
questions (Tyler's "finish it all", 2026-11-30): Q1 — titles
are the §41 words (Benefactor · Patron · Pillar · Founder) on
the coin ladder 250 / 1,000 / 2,500 / 7,500. Q2 — teeth are
SOFT for v1: Director-book arrears + seizure-risk index +5
per missed assessment + roll-shame on the Fascist/Junta rows;
NO contract-board exclusion. Q3 — the ladder as stated.**

### 71.1 The gift definition — uniform across all eleven governments

A gift is exactly one of three forms, all exactly valued, all
recorded at the moment of the act: **(1) COIN** — company
treasury → the receiving town's faction, withdrawn via
CompaniesHook.companyTreasuryWithdraw, minimum 1, no return
expected; **(2) LOAN WRITE-OFF** — a faction-borrower loan
forgiven by the creditor company's CEO (Companies'
BankManager.forgiveLoan), valued owed − paid
(DonationPolicyMath.writeOffValue); **(3) CONTRACT-PAYOUT
WAIVER** — declared at acceptance in Companies
(acceptContract(..., asGift)), valued at the waived payout.
**Raw goods into a chest do NOT count in v1** — named
exclusion, no attribution rail exists. A gift NEVER forms an
escrow, a position, or a refund right (§71.7's separation from
§56.5 is absolute: investCompany never writes the donor
ledger; donateCompany takes no project/template argument at
all). NPC state companies do NOT donate in v1 — the rail is
player-CEO-shaped, exactly like §56.5.

### 71.2 The record seam (Companies → NPCs)

Companies books forms 2 and 3 into NPCs through ONE reflective
entry point, resolved by its NpcsHook exactly as
`NpcManager.recordCompanyGift(UUID factionId, UUID companyId,
double amount, String form)` (public, boolean). Forms are
Companies' DonationMath strings — "COIN" / "WRITE_OFF" /
"WAIVER" — accepted exactly (case-insensitive); anything else,
raw goods included, books nothing and returns false. The seam
books HONOUR ONLY: Companies' act already moved the money
(the debt died, the escrow refunded), so no coin moves here.
NPCs unavailable ⇒ the Companies act still completes with no
honour booked (money never waits on recognition). The
signature is pinned in DonationSeamTest.

### 71.3 The ledger and the roll

DirectorEntry gains `companyDonors` (company UUID →
{name, total, gifts, first, ceo, standing}), `donationArrears`
("companyUuid|amount|day" per missed assessment) and
`donationRisk` (company UUID → seizure-risk points accrued in
this book) — all persisted in npc-factions.yml; pre-1.5.34
books load absent = empty. Pure logic in the new
CompanyDonorMath beside DonorMath (DonorMath itself is
count-based and is NOT bent). One provider,
NpcManager.companyDonorRollLines(factionId) beside
donorRollLines, feeds every surface and applies the receiving
government's credit framing in the provider so the legs
cannot drift. Ordering: total descending, ties by first-gift
seniority. Lines print "<Title> <Company> — <total> given" —
the word GIVEN, never INVESTED. A dissolved company's line
persists with a "(dissolved)" marker (display-only: the
manager checks Companies liveness; the record is never
erased). Read on the §41 surfaces: /town info text and the
TownHub town detail (both gain a "Company Roll of Honour:"
block beside the §41 roll), and the Director briefing
("Company benefactors: …" + one "Donation arrears: …" line
per owing company).

### 71.4 The per-government table (DonationPolicyMath)

Config family `director.donation-policy.<gov-id>.{posture,
assess-pct, floor, cap-pct, landing, credit}` with
DonationPolicyMath.defaultPolicy as the key-by-key fallback —
the §53 shape. POSTURE + AUTHORITY read the company's HOME
town government (the faction owning its HQ claim:
CompaniesHook.CompanyInfo gained `hqClaimKey` via Companies'
companyHqClaimKey / Company.hqClaimKey, resolved through the
Factions claim index — FactionsHook.factionIdAtClaimKey). No
HQ claim, or an unowned claim ⇒ HOMELESS: voluntary rows
only, no assessment reaches it. LANDING + RECOGNITION read
the RECEIVING town's government (§53 precedent). FOREIGN
giving is allowed on exactly that split. Free villages are
REFUSED as targets (named refusal in donateCompany; §64's
leaning stays a faction leader's own hand).

| Gov | Posture | Assessment | Lands | Credit |
|---|---|---|---|---|
| Fascist | COMPELLED | 5%/wk, CEO pays | treasury | STATE-ABSORBED — "by direction of the State" |
| Collective | COMPELLED | surplus sweep above 250 floor, auto via stateLevy | §52 pool | THE COLLECTIVE — one commons line, no company line |
| Junta | EXPECTED | 5%/wk | treasury | COUNCIL_BOOK — the book remembers both ways |
| Monarchy | ENCOURAGED | voluntary, CEO only | treasury | PERSONAL — company AND CEO named, "by royal notice" |
| Theocracy | EXPECTED | tithe 2%/wk, state-faith-adherent CEOs only; alms otherwise | treasury (offerings) | TEMPLE — temple thanks; tithe-standing (faithful/alms) prints beside the name |
| Republic | VOLUNTARY | none | treasury | PUBLIC register |
| Oligarchy | VOLUNTARY | none | treasury | RANKED ledger by coin — a gift buys NO vote or ruling |
| Feudal | EXPECTED | customary, no % (assesses 0; a sub-100 week reads as a slight, flavour only) | treasury, whole | PERSONAL LOYALTY — company + CEO named |
| Technocracy | EXPECTED | formula 3%/wk, auto-debited via stateLevy | treasury | DATA — the record feeds the §17-tribunal performance file by standing in the book |
| Warband | VOLUNTARY | none | treasury | ANNOUNCED — "counted a friend of the band" |
| Anarchist | VOLUNTARY | none, CEO only | §52 pool | NONE — no roll, no titles; activity-log entry only |

Assessments are weekly, judged in the daily cycle
(donationAssessmentDaily, beside townPoolDaily) when
dayIndex % 7 == 0: % of company treasury ABOVE a 500 floor
(250 for the Collective sweep), capped at 10% of treasury
(the Collective sweep's cap is the treasury itself — a sweep
is whole by definition). Theocracy adherence reads Faith's
state-faith seam: an NPC CEO's faith directly; a player CEO
adheres when their own faction IS the receiving faction.

### 71.5 Enforcement — the soft teeth (settled Q2)

(1) An ARREARS entry in the receiving (home) faction's
Director book per missed assessment, printed in the briefing
until cured; paying that faction a gift ≥ the arrears total
through the coin verb cures them (the assessment-payment path
IS the coin verb, §71.9 of the brief). (2) Seizure-risk +5
per missed assessment. **Seam gap, named:** Companies 1.3.14
exposes NO seizure-risk write (its §17.6 index has no public
mutator NPCs can call), so the +5 accrues in the Director
book's own `donationRisk` index — recorded, briefing-visible
through the arrears lines, and ready to mirror the day
Companies ships a seam; no cross-plugin write was invented.
(3) Roll-shame: on Fascist/Junta rows an owing company's roll
line carries "· IN ARREARS". Auto-debit exists ONLY on the
Collective/Technocracy rows and rides Companies'
stateLevy (its own gate refuses every other government);
a refused levy falls back to arrears — assessed, not taken.
There is NO contract-board exclusion (pinned false in
DonationPolicyMath.boardExclusion).

### 71.6 The coin verb and surfaces (§67 parity)

NpcManager.donateCompany(Player, CompanyInfo, Town, amount)
is the one manager path: CEO check inside with §56.5's exact
refusal voice ("Only the leader of X can commit its
treasury"), Companies-down refusal mirroring investCompany,
failed withdrawal books nothing, failed landing refunds the
treasury whole. Text leg: /donate <town> <amount> (and
/donate company <company> <town> <amount> for multi-company
CEOs) in PropertyCommands beside /invest, registered as its
own command in plugin.yml. GUI leg: HousingBoard's
investments page gains a Give (company)… action beside
Invest, running a company → town → amount flow whose final
click calls the same donateCompany. The roll surfaces are
§71.3's. The write-off and waiver acts themselves live in
Companies (its bank/contract surfaces, both legs there);
NPCs receives their bookings via §71.2's seam only.

### 71.7 §65 agreement

Gifts are treasury income with NO wage-loop return; the
Director never plans on them (§65.5's runway math ignores
unlanded gifts; a landed gift is just treasury). No locked
§65 number moves. Where a gift lands in the §52 pool
(Collective, Anarchist) it services that town's positions
under the §52 protocol — those regimes' own logic, named in
the brief, not a §71 bug; everywhere else gifts land in the
faction treasury, which pays no positions.

### 71.8 Build record

Files: logic/CompanyDonorMath.java + logic/DonationPolicyMath.java
(new, pure), store/NpcFactionStore.java (DirectorEntry §71
ledgers + persistence), hook/CompaniesHook.java (CompanyInfo
hqClaimKey; separately-resolved stateLevy + companyHqClaimKey
seams, pre-1.3.14 jars degrade to voluntary-only, never a hook
failure), hook/FactionsHook.java (factionIdAtClaimKey),
NpcManager.java (donationPolicyOf, companyHomeGovernment /
companyHomeFaction, donateCompany, recordCompanyGift,
companyDonorRollLines, companyDonationArrearsLines,
donationAssessmentDaily in the daily cycle, briefing lines),
PropertyCommands.java (/donate + completion),
gui/HousingBoard.java (Give flow), gui/TownHub.java +
command/TownCommand.java (company roll, both legs),
ArgutusNpcs.java (command registration), resources/plugin.yml
(donate command), resources/config.yml (donation-policy
table). Tests: 979 → **1013 per variant** (+34: Section71Test
— the gift definition (three forms count, raw goods don't),
ladder boundaries 249/250 · 999/1000 · 2499/2500 · 7499/7500,
all eleven government rows, assessment math (floor exemption
at exactly 500, pct-of-above-floor, 10% cap, collective
sweep, tithe adherence), weekly cadence, soft teeth (no
board exclusion pinned, +5 risk, fascist/junta shame only),
auto-debit government gate, arrears bookkeeping, per-faction
isolation, dissolved-marker display-only, given-never-invested;
DonationSeamTest — recordCompanyGift's exact signature as
Companies resolves it, the hook seams, CompanyInfo's HQ key
incl. the pre-§71 homeless shape). Sources byte-identical
across variants except plugin.yml (version line only).
Version unchanged at 1.5.34 / 1.5.34-hybrid1. NOT staged and
NOT deployed — §71 is stage four of the 1.5.34 wave; the
cumulative set stages at the wave's end on Tyler's order.
No GitHub push.

## 72. Contribution log + loyalty bonuses — the city remembers, and thanks (NPCs 1.5.34 / 1.5.34-hybrid1, 2026-11-30, BUILT — final stage of the 1.5.34 wave; the wave's cumulative staging follows this section)

Tyler's order (main chat, 2026-11-29 18:36 EST): "start having
the cities log it and give out bonus's for loyalty, even just
putting stuff in the chest for the city or faction to sell."
The design brief (CONTRIBUTION-LOYALTY-DESIGN.md) is folded in
here as built. **Settled questions (Tyler's "finish it all",
2026-11-30): Q1 — titles inherit §71's: the §41 words
(Benefactor · Patron · Pillar · Founder) on the shared ladder
250 / 1,000 / 2,500 / 7,500 cumulative credited value,
delegated to CompanyDonorMath.titleFor so the vocabulary
cannot drift. Q2 — the bonus rate is FLAT 10%; the bend lives
in eligibility, destination and framing. Q3 — standing is
PER-FACTION; the per-town memory of each act lives in the
faction's activity book, naming the town.**

### 72.1 The book — a third ledger, one reading

DirectorEntry gains `contributors` (player UUID →
{name, value, acts, first, unbonused, net, capday, capused}),
persisted in npc-factions.yml beside the untouched §41
`donors` and §71 `companyDonors`; pre-1.5.34 books load
absent = empty. Pure logic in the new ContributorMath (the
brief's "ContributionMath" name is taken by §25's Phase 9
membership scoring, which is not bent either — named here so
the divergence is on the record). PLAYERS only: citizens
cannot contribute (no citizen has a deposit act; the Director
never books contributions for itself, its citizens, or its
state companies), and companies are never in this ledger.
One merged reading, NpcManager.contributionRollLines: §72
player contributors and §71 company donors in ONE value
ordering (value descending, first-gift seniority breaks
ties), each line carrying its species in its verb —
"<Title> <name> — <value> contributed" (player) /
"<Title> <Company> — <total> given" (§71's line, unchanged).
The reading prints as a "Contributions:" section under the
rolls on TownHub town detail, /town info, and the Director
briefing — one provider, both legs (§67 law). §71's own
framed Company Roll section keeps its §71 surfaces beside it.

### 72.2 The goods rail — putting stuff in the chest counts

A new ContributionChestListener (registered in ArgutusNpcs)
observes the towns' designated stores — the material AND
food refs resolved through TownStore.storeFor(t) per town;
household stores are not town stores. It observes at HIGHEST
with ignoreCancelled=true and NEVER un-cancels: Factions'
claim protection decides who may open the chest at all, and
§72 credits only deposits the world already allowed. The
pure classifier ContributionChestMath is fail-closed (any
action it does not recognize credits NOTHING): cursor
placements (PLACE_ALL/ONE/SOME) credit the placed count;
shift-click from the player's inventory credits what
actually lands, computed from the pre-click chest (space
from existing stacks + empty slots; a full chest credits 0);
drags credit per-slot deltas (new − old over the store's raw
slots), exact by construction; swaps and hotbar swaps net
both directions in the same event; pickups, COLLECT_TO_CURSOR
and shift-click OUT are withdrawals feeding the netting.
Hoppers, droppers, other plugins and the Director's own
hauls have no player and credit nothing —
InventoryMoveItemEvent is never read (pinned by the
listener's handler list). Settled fact respected: no test or
default makes one chest both material and food for the same
town — the §50 surplus exporter reads the material chest and
prices everything in it; §72 does not change store
designation.

### 72.3 Valuation — deposit-time market value

A goods contribution books at DEPOSIT-TIME market value
through the shipped §50 layer — the manager's marketReference
(live MarketPriceHook price → the daily snapshot shadow →
no price), canonical name mapping inherited from the hook
(WOOL → WHITE_WOOL) — at the moment the items land, credited
at FULL market reference, NOT the 0.5 export rate (the gift
measures what it is worth to the town: consumed goods
displace purchases at or above reference; only the surplus
slice ever realizes 0.5×). Unpriced materials book at 0 and
are still logged (activity entry + netting state + the
feedback line's "the market prices it at nothing") — no
FLAT_REFERENCE floor is invented for honour.

### 72.4 Anti-cycling — high-water netting + the daily cap

Per (faction, giver, material), the contributor record's
`net` map holds {deposited, withdrawn, highwater}: credited
value books ONLY on the amount by which the giver's net
position (deposited − withdrawn) rises ABOVE its previous
highwater, priced at that moment's reference. A withdrawal
never un-books value already credited (the gift stood) — but
re-depositing the same goods refills toward the highwater
and books exactly 0 until genuinely new goods push past it.
Town consumption (the exporter selling, BuildEngine
consuming, citizens eating) is not a withdrawal and never
touches a giver's counters. A withdrawal that drops a net
position below its highwater logs a RECLAIMED activity
entry — the book remembers both directions. Backstop:
credited GOODS value per giver per faction is capped per
day (director.contribution.daily-value-cap, default 500);
deposits past the cap still land and advance the netting,
booking 0 further credit that day. Coin gifts are exempt —
coin cannot cycle. The named residual hole stands as the
brief left it (two colluding insiders; bounded by the cap
and visible in the book); no cross-player stock provenance
was invented.

### 72.5 The bonus engine — loyalty, paid weekly, in coin

On the weekly beat (loyaltyBonusDaily, in the daily cycle
beside the §71 assessment beat, judged when dayIndex % 7
== 0), each contributor with unbonused ≥ 50
(director.loyalty-bonus.min-unbonused) is due rate ×
unbonused from LoyaltyBonusMath's table (config family
director.loyalty-bonus.<gov-id>.{rate, eligibility,
destination, adherent-split}, key-by-key fallback). Payment
rides the shipped offline-deposit seam (the §51 settlement
sweep's economy().depositPlayer), treasury-funded through
Factions' treasuryWithdraw; the accumulator zeroes ONLY on
a successful deposit — a failed payment refunds the treasury
whole and retries next beat, never double-pays. Milestone
payments at ladder crossings are REJECTED (the weekly
percentage already pays on the same value): a crossing is
marked where it happens — a CONTRIBUTION_MILESTONE activity
entry and a Director briefing line. Perks are REJECTED for
v1 (no rent relief, no purchase priority, no fee waivers —
coin only, as the brief ruled). **Companies are NOT bonused
— §71's wall:** the engine reads ONLY §72's contributors; a
§71 gift "comes back never," and a company's reward is its
standing on the roll.

### 72.6 The government bend — the eleven rows

Posture reads the RECEIVING faction's government. The rate
is flat 10% on every row but the Theocracy's split:

| Gov | Eligibility | Destination | Framing |
|---|---|---|---|
| Republic | everyone | coin | fully public — bonus lines print on the public register beside the gifts |
| Fascist | faction MEMBERS only (foreign gifts book, never bonused) | coin | "The State's gratitude" |
| Monarchy | everyone | coin | royal bounty, paid in the crown's name |
| Theocracy | everyone, SPLIT: state-faith adherents 10%, others 5% (adherence read by §71's state-faith seam) | coin | alms-return |
| Collective | everyone — NO individual payment | the week's pool deposits into the §52 town pool of the capital town | the commons thanks the commons |
| Oligarchy | everyone | coin | payments printed on the ranked ledger (the CONTRIBUTION_BONUS activity entry) |
| Anarchist | — | NONE: no contributor standing kept (activity chronicle only), so no bonus beat runs | mutual aid is its own reward |
| Warband | everyone | coin | announced gift-exchange |
| Junta | faction MEMBERS only | coin | council-framed, recorded beside the member's name |
| Feudal | everyone | coin | the liege's generosity, reported up to the faction book (the activity entry) |
| Technocracy | everyone | coin, exactly 10%, auto-paid | DATA — the payment line prints the formula's inputs (unbonused × rate = bonus; pool cap) |

### 72.7 §65 agreement — capped three ways, self-suspending

(1) Proportionality: a bonus is at most 10% of value the
town actually received and still holds un-thanked. (2) The
weekly pool cap: total bonuses in one beat ≤ 10% of
(treasury − reserve floor) (director.loyalty-bonus.pool-
cap-pct, default 10, floor from the shipped dashboard's
reserveFloor read); if the computed bonuses exceed the
pool, ALL defer whole — nothing is paid, nothing is zeroed.
(3) The runway suspension: no beat runs while the faction's
runway (dashboardFor's SustainabilityMath read) is below
director.sustainability-runway-days (30, the §65.5
threshold), and no payment may take the treasury to or
below the reserve floor. No locked §65 number moves.

### 72.8 Edges and surfaces

**Player coin (the completeness rail):** /town donate
<town> <amount> (TownCommand, beside /town info) and a
Donate… action on the TownHub town detail (amount by chat
prompt) — one manager path, NpcManager.donatePlayer:
Vault-withdraw the player (real money moves or nothing
does), treasuryDeposit the town's faction, book at full
face value; minimum 1; free villages refused (§64's leaning
stays a faction leader's own hand). Both legs refuse
identically (no town, amount ≤ 0 / < 1, insufficient balance
books nothing). Deliberately NOT §71's /donate — two verbs,
two books. **Foreign generosity books always**; the bonus
follows the receiving government's eligibility row.
**Dissolution:** §49/Factions law; §72 adds no erasure.
**Deposit feedback (§72.10):** one aggregated chat line per
(player, town) per 10-second window — summed items, credited
value, standing; withdrawals never trigger it; unpriced
deposits report the market's nothing inside the same line.
The activity entry (CONTRIBUTION, amount = credited value)
books per deposit EVENT — the book is exact even where the
chat is kind. A giver whose credited goods value in a day
crosses 100 earns a Director briefing line. **The bonus
read:** a CONTRIBUTION_BONUS activity entry per payment
(giver, amount, framing — Technocracy prints the formula's
inputs); the receiver is told by chat when online, and an
offline loyalist's deposit lands silently with the entry
waiting in the book (§51 precedent).

### 72.9 Build record

Files: logic/ContributorMath.java + logic/ContributionChestMath.java
+ logic/LoyaltyBonusMath.java (new, pure),
ContributionChestListener.java (new; registered in
ArgutusNpcs.java), store/NpcFactionStore.java (DirectorEntry
contributors ledger + persistence), NpcManager.java
(loyaltyPolicyOf, contributionRollLines, donatePlayer,
recordGoodsDeposit / recordGoodsWithdrawal, the aggregated
feedback window, markContributionMilestone, loyaltyBonusDaily
in the daily cycle, briefing Contributions line),
command/TownCommand.java (/town donate + Contributions
section + help + completion), gui/TownHub.java (Donate…
action + Contributions lore), resources/plugin.yml (town
usage gains donate), resources/config.yml (contribution +
loyalty-bonus families). Tests: 1013 → **1037 per variant**
(+24: Section72Test — deposit-time valuation incl. the
snapshot shadow selection and unpriced-books-0-and-logs, the
canonical name mapping, high-water netting incl.
re-deposit = 0 and partial-refill, withdrawal never
un-booking lifetime value, the 500/day cap at exactly 500
with coin exempt, ladder boundaries shared with §71, merged
roll ordering with species verbs, per-faction separation,
the classifier table incl. full-chest shift-click = 0 and
exact cursor/drag amounts, bonus math (flat 10%, the 50
dust minimum, pool cap defer-all, runway suspension, floor
breach), the eleven-row table verbatim, the Theocracy 10/5
split, Fascist/Junta member gating, Collective pool routing,
Anarchist no-standing, companies never in the bonus
population; ContributionSeamTest — the manager surface
signatures both legs call, and the listener's handler list
pinning InventoryMoveItemEvent as never read). Sources
byte-identical across variants except plugin.yml (version
line only). Version unchanged at 1.5.34 / 1.5.34-hybrid1 —
**§72 completes the 1.5.34 wave's SPEC sections (§68–§72);
the cumulative wave set is staged at staged-wave1/ on
Tyler's order.** No GitHub push.

### 72.10 Audit-fix addendum — Wave 1 audit (2026-11-30)

A fresh-eyes audit of §§68–72 found three LARGE holes; all
three are fixed in this addendum, version unchanged at
1.5.34 / 1.5.34-hybrid1, staged set at staged-wave1/
replaced. Tests: 1037 → **1044 per variant** (+7 pins).
Sources byte-identical across variants except plugin.yml
(version line only). NOT deployed.

- **L1 — §72 Collective loyalty bonus minted money.** The
  POOL branch of NpcManager.loyaltyBonusDaily credited the
  capital's §52 town pool with NO treasury debit anywhere.
  It now withdraws the whole total from the faction treasury
  FIRST, exactly like the coin branch below it
  (LoyaltyBonusMath.settlePool is the pure verdict): on
  withdraw failure nothing moves — no pool credit, no
  zeroed unbonused accumulators — and the beat retries whole
  next week. Pins: Section72Test
  collectivePoolBonusIsPaidFromTheTreasury (treasury debited
  exactly the credited amount; accumulators zeroed only on
  success) + collectivePoolBonusWithFailedWithdrawMovesNothing.
- **L2 — §70 "outside own claims" held class unimplemented.**
  BuildMath's classifier knew only a DIFFERENT faction's
  claim, so a solid in an UNCLAIMED footprint cell was
  cleared in-step instead of pending HELD. The claim fact is
  now "not the building town's own claim"
  (BuildMath.outsideOwnClaim, threaded from BuildEngine:
  claimOwner null OR foreign ⇒ outside): unclaimed and
  foreign cells pend HELD with the obstruction named (held
  reason OUTSIDE_OWN_CLAIM); own-claim cells keep the
  shipped FOLIAGE/CLEAR/OPEN behaviour. Pins: Section70Test
  P8b (unclaimed solid HELD, named) + P8c (own claim CLEARs,
  foreign still HELD); P8's held-reason assertion corrected
  to the renamed class, verdict unchanged.
- **L3 — §68 seat guard scoped per-world, not per-town.**
  SeatMath.seatStanding counted ANY unstamped seat against
  every capital-scope query and never read faction-id, so
  one faction's designated seat blocked all other factions'
  designations and every other capital's Director seat
  start. The verdict now keys on the town and its faction:
  a seat counts against a town when its town-id stamp equals
  the town's id, or it is an unstamped (designated) seat
  whose faction-id is the town's owning faction AND the
  town is that faction's capital; the designate leg
  (NpcManager.designateBuilding) judges the designating
  faction's OWN capital, not global scope. Pins:
  Section68Test twoFactionsCanEachDesignateASeat +
  oneTownCannotGainASecondSeatViaThePlannerPath +
  oneTownCannotGainASecondSeatViaDesignation; the
  seatStandingScopes unstamped assertions corrected to the
  per-faction scope (they had encoded the bug).

---

## 73. Cities give quests — Director quest pass + ruler commissions + the pilgrim read (NPCs 1.5.36 / 1.5.36-hybrid1, 2026-11-30, BUILT + STAGED at staged-quests/, NOT deployed)

Patch **N-1** of MMO-DESIGN §10 (Integration Amendment — cities &
factions give quests), plus the **N-2** pilgrim read that rides it
(§10.6, NPCs row). The poster side only: ArgutusMmo judges
objectives and pays class XP; NPCs posts, escrows, and reads.

**IA-2 settlements, as built (quoted):** "The Director,
autonomously, needs-driven" posts the matching family "gated
exactly as its material contracts are gated (§50.1): capital AI
on, mandate above ADVISOR for player factions, and every coin
judged through `directorCanSpend`"; "The purse is the TOWN
treasury, escrowed at posting through the exact rail Director
contracts already use"; "under the §65.5 runway rule … Director
quest posting suspends"; "The town's ruler / faction leader,
manually … is not Director-capped, but it obeys IA-5's per-quest
cap and the treasury's balance." IA-5's module-side walls ride
`MmoHook.questPostingAllowed(factionId, "TOWN", reward)` —
checked BEFORE any escrow moves, in both flows. A
`registerQuest` refusal unwinds as cancel + refund
(`CompaniesHook.cancelOpenContract` + treasury deposit),
mirroring the Director's existing refund discipline; the flow's
decision logic is pure (`logic/QuestPostFlow`) and pinned.

**The pass.** `NpcManager.directorQuestPass` runs inside the
Director's existing cadence — at the end of `runPlayerDirector`
(capital-AI + mandate-above-ADVISOR gates, as §50 trade) and
`runNpcFactionDirector` (capital-AI gate; NPC factions' budget
law is the reserve floor, as with their contracts; an NPC
faction at war may post F1 war service through the same pass,
poster = the NPC faction, spec `posterFactionId` + `count`).
Selection is pure (`logic/QuestNeedsMath.select`, priority
C4 → C2 → C1 → F1 → C5): §66 injuries or a guard-pressure state
(injured guard / grievances held) → **C2** clear-the-threat
(spec: town-centre point, `quests.c2-radius` 48, `quests.c2-count`
12); food-days below the reserve or a hospital stock need →
**C1** supply-the-house (DELIVERY via the existing
`postDeliveryContract`, stamped to the town's designated store
chest as Director contracts are; flavour scale only —
`quests.c1-item` PAPER ×16, or BREAD when the need is food);
a pilgrimage filed and in progress → **C4** escort-the-pilgrim
(spec: `citizenId`, `quests.c4-radius` 32). One quest per
faction per pass; a live board row with the same reserved
description ("Quest: <FAMILY> — <town name>", EXACTLY) dedupes.
**C5 boss bounty is wired and honestly dormant:** it posts only
when `MmoHook.encounterSourceExists(quests.c5-boss-id)` answers
true; the default boss id is blank and no encounter sources
exist yet, so C5 posts nothing.

**The hook.** `hook/MmoHook` (new) — house RetryableHook
pattern, registered in the retry driver. Reflectively resolves
the ArgutusMmo plugin class and, each in its own fail-soft
try/catch (the CompaniesHook stamp pattern), the public seams
`questPostingAllowed(UUID,String,double)`,
`registerQuest(String,UUID,UUID,String,UUID,Map)`,
`questFamilyKnown(String)`, `encounterSourceExists(String)`.
Absent module → every call false, no quest posts, nothing else
in NPCs changes. Resolution is lazy; no test requires the
module present (MmoHookAbsentTest pins the no-server shape).
`CompaniesHook.postServiceContract` (new) mirrors
`postDeliveryContract` with Kind.SERVICE — same ctor / insert /
save pattern, escrow withdrawn by the caller before posting.

**Ruler manual posting.** The leader of the town's faction —
and only the leader — commissions C1/C2/C3/C4 as applicable to
the town's state (`QuestNeedsMath.manualApplicable`; C3's spec
point is the **town centre** — the choice is named here: no
designated guard-post point is read by this patch). Surfaces
with full parity over the one provider pair
(`NpcManager.questPanelLines` / `postManualQuest`): a Quest
panel in the Towns hub flow (town detail → "Quests — issue
commission", two-click arm at the config default reward) and
`/town quest [post <family> <reward>]`. Presentation is
Overlord-flavoured, presentation only: the panel frames the act
as "Issue commission — by decree of <faction>"; confirmations
are administrative in tone. Mechanics unchanged.

**N-2 — the pilgrim read, and its honest gaps.** The pilgrimage
state found: NPCs holds only the §F13.4 FILING
(`town.citizenRequests`, kind PILGRIMAGE — removed at grant);
the in-progress journey is **Faith's** `PilgrimState` (keyed
`C:<citizenUuid>` in FaithData, citizen transit phases
OUTBOUND / STAY / RETURN advanced by Faith's daily cycle),
reached reflectively through Faith's public shape
(`ArgutusFaith#manager → FaithManager#data → pilgrim(key)`).
`NpcManager` exposes, public and reflection-friendly:
`pilgrimActive(UUID)` (a Faith citizen phase stands, or the
journey status is ACTIVE — **a mere filing is NOT progress**:
the citizen has not departed until Faith sends them),
`pilgrimDestination(UUID)` (the current leg's temple locRef
from Faith's registry, circuit-aware; falls back to the filed
request's site LABEL before any Faith state exists — a label,
not a position), `pilgrimArrived(UUID)` (the STAY phase IS
arrival, or `citizenRiteDone` — OUTBOUND/RETURN are not
arrival; no flag is faked), and `pilgrimPosition(UUID)`
(the citizen's live entity position "world;x;y;z" when an
entity is embodied here, else **null** — GAP, named: citizen
pilgrims travel as abstract §F13.4 transit, a phase + day
counts, so there is no embodied walking position to report
while on the road, and this read never fabricates one).

**Config.** New `quests:` block (enabled, director-posting,
expiry-hours 72, per-family rewards, C1 item/amount/food item,
C2/C3/C4 radius + count defaults, F1 count, `c5-boss-id`,
per-family toggles) — all design defaults, house style.

**Tests.** 1053 → **1073 per variant** (+20: QuestNeedsMathTest
— the selection matrix injuries→C2, guard-pressure→C2, food→C1,
stock→C1, pilgrimage→C4 + priority, war→F1, C5 only when the
source exists, toggles, the runway suspension predicate, the
exact description shape, spec shapes, manual applicability;
QuestPostFlowTest — the gate conjunction pinning directorCanSpend
+ module caps BEFORE withdrawal, the manual conjunction, and
register-refusal → CANCEL_AND_REFUND; MmoHookAbsentTest;
PilgrimReadShapeTest — the N-2 signature shapes). Sources
byte-identical across variants except plugin.yml (version line
only). Staged at staged-quests/ on the parent order. NOT
deployed. No GitHub push.

## 74. Cross-server seams for unitary factions — NPCs patch (Wave 2 Item 5, 2026-11-30, BUILT + STAGED at staged-cross5/, NOT deployed)

Version note: this patch was built against the 1.5.36 stamp; the tree's version advanced to **1.5.37 / 1.5.37-hybrid1** during the build (external stamp change, 2026-11-30 22:06 UTC), so the staged cross5 jars are stamped 1.5.37 and contain these seams. The seam content is exactly the 1.5.36 patch described below.

A patch bump carrying ONLY the two NPCs-side seams Factions SPEC §U1 names; no other NPCs behaviour moves.

**(a) Town factionId re-point sweep (Factions §U1 §7.2 step 6).** `logic/TownRepoint` + `NpcManager.repointTownFaction(retiringId, survivorId)`: when a faction record retires in a cross-server merge, every town whose `factionId` names the retiring record re-points to the survivor; the sweep is idempotent, never touches free villages (factionId ""), citizens, or town treasuries, persists via the normal save, and logs the re-pointed town ids. This is the seam the Factions merge tooling calls.

**(b) Director claim-first protocol (§U1 §10, NPCs half).** `logic/DirectorClaimGate` + `FactionsHook.directorJudge()` (reflective on the Factions 1.6.12 plugin seam `unitarySharedRecordFresh` / `unitaryClaimDirectorAct`; either method absent — pre-1.6.12 Factions, unitary disabled, record unreadable — makes the judge refuse). Both Director claim actions (`directorBuyClaim`, `directorViceroyBuyClaim`) now judge the faction's shared state FRESH and claim the act (keyed by target chunk + day) in the shared record BEFORE claiming; any refusal (seam down, or the act already claimed by either server's Director) stops the claim — refuse-don't-guess, with the VICEROY path logging the refusal as PAUSED with the gate's verdict. Per-world physical Director acts are not gated.

**Tests.** 1073 → **1076 per variant** (+3: `Cross5SeamsTest` — re-point sweep incl. idempotence and free-village exclusion, claim-gate verdicts incl. seam-down/throwing/already-claimed, seam surface shapes). Factions pin T24 (sibling seams against Factions 1.6.12) passes from the Factions side; no sibling recompile was forced, so no other plugin takes a bump. Sources byte-identical across variants except plugin.yml (version line only). Staged at staged-cross5/. NOT deployed.

## 75. Citizen homeland bonuses — the citizen-side homeland track (NPCs 1.5.38 / 1.5.38-hybrid1, 2026-12-01, Tyler's order)

Tyler's orders, 2026-12-01: "Give citizens race bonuses for their citizenship" / "But dont mess with player stuff" / "Make it separate." This section is that build: a SEPARATE citizen-side track that lives entirely inside ArgutusNPCs. ArgutusRaces and ArgutusFactions are not touched — not one line; player race bonuses, player homeland synergy, and every player-facing path keep byte-identical behaviour. NPCs only READS: the faction composition tier comes through the existing FactionsHook (`FactionInfo.compositionStatus` / `compositionRace`, the same reflective reads the migration filter already uses), and land ownership through the existing `claimOwnerAt`. If the hook is down, or the composition cannot be read, citizens get NOTHING — fail-closed, no guessing, no cached second copy of any composition figure.

**Who is a citizen (named call).** Citizenship = a faction-owned NPC record (`ownerType == FACTION`), of either kind — a faction's hired workers and its released citizens are both its citizens for this track; the WORKER/CITIZEN kind split is an employment distinction, not a citizenship one. Player-household records and company records hold no faction citizenship and get nothing. The citizen's race is the record's EFFECTIVE tag (`MigrationMath.effectiveRaceTag` — the subrace wins), exactly as composition itself reads a person: a vampire citizen's homeland race is VAMPIRE.

**Tier mapping (mirror of Factions `HomelandSynergy.strengthFor`).** ETHNOSTATE → the state race at strength 1.0, every other citizen 0.0 (the honorary/second-class exclusion is the same law for citizens as for players: a non-state citizen in an ethnostate gets nothing). DOMINANT → state race 0.5, others 0.0. MELTING_POT → every citizen 0.5 at their own race's bonus. FOUNDING / MIXED / unreadable → 0.0. One bridge, named: Factions stores race ids lowercase and NPCs stores citizen tags uppercase, so the mirror compares case-insensitively; the tier semantics are otherwise identical.

**Half-strength math (mirror, pinned by tests).** Additive magnitudes scale linearly — `scaled(base, strength) = base × strength` (Factions' own formula): Elf speed +5% × 0.5 = +2.5%, Dwarf ore chance 0.10 × 0.5 = 0.05. Damage factors interpolate toward 1.0 — `damageFactor(base, strength) = 1 − (1 − base) × strength`: a halving (0.5) at full strength is 0.5, at half strength 0.75 (a quarter reduction), at zero strength 1.0.

**Land gate.** Every bonus applies only while the citizen's entity stands inside its OWN faction's claimed land (`claimOwnerAt(entity location) == the citizen's faction`). Outside it, nothing — the homeland is the homeland.

**The translations (citizen systems only).** LIVE in v1, on systems citizens actually have:
- **Dwarf** — ore double-drop: a citizen MINER breaking an ore block (the Factions ore test verbatim: name ends `_ORE`, or ANCIENT_DEBRIS) rolls `scaled(0.10, strength)` once per block; on a pass the block's real drops double. Live work only.
- **Halfling** — crop double-drop: a citizen FARMER's harvest rolls `scaled(0.15, strength)` once per harvest; on a pass the real drops double. Live work only.
- **Orc** — guard melee: citizen GUARD damage (monster and player targets alike) is multiplied by `1 + scaled(0.05, strength)`, the Factions PvE formula.
- **Human** — citizen XP (NAMED CALL: citizens have no job payouts, so the Human homeland bonus — +5% job payouts for players — translates to the citizen analogue, XP): each LIVE XP grant (the live `deposit()` path, live baker conversions, live hauler moves) rolls `scaled(0.05, strength)` for +1 bonus XP. The simulated paths never roll (see scope).
- **Elf** — movement speed: an `argutusnpcs:citizen_homeland_speed` ADD_SCALAR modifier on the citizen entity's MOVEMENT_SPEED at `scaled(0.05, strength)`, synced on the existing 1-second tick in the Factions pattern (add when due, remove when not); only ever applied to citizen Villager entities.
- **Tiefling** — Hellish Rebuke: when an embodied citizen is damaged by a living attacker, roll `scaled(0.10, strength)` to set the attacker alight for 60 ticks (the Races rebuke duration, max-merged with existing fire). NAMED CALL: citizens carry no base rebuke (their subrace shows in record math only), so for citizens the homeland points ARE the trigger chance — there is no player-style +10 on top of a citizen base 20% that does not exist.

DORMANT in v1 — the math is implemented and pinned by tests, but the citizen substrate does not exist, so there is nothing live to act on (the Aarakocra discipline: name it, do not invent it):
- **Vampire** — sunlight factor (`damageFactor(0.5, strength)`): citizens take no sunlight damage in the current embodiment — no sun-burn system touches citizen entities in either plugin (the Races citizen package is record math: traits/standing/faith). Nothing to halve.
- **Demon** — water/rain factor (`damageFactor(0.5, strength)`): citizens take no water or rain damage (the demon water-acid is a player-only effects-engine mechanic). Drowning is an air mechanic, not water damage, and is explicitly NOT mapped.
- **Merfolk** — dry-out pause: citizens have no dry-out clock. Nothing to pause.
- **Treant** — Verdant Presence radius (`strength > 0 → 12, else 8`, the Factions FULL/BASE pair): citizens project no verdant aura. No radius to widen.
- **Aarakocra** — no citizen analogue: citizens do not fly (Tyler's brief names this no-op itself).

**Scope lines.** The §37 away-work simulation is OUT of scope and untouched — `simulateDeposit` and the simulated baker path never consult this track, and drop doubling acts only on real drops from real blocks in live work. No economy number moves: no wage, payout, cap, price, or treasury figure changes anywhere; the only yields that change are real live-work drops rolled above. Kill switch: `citizen-homeland.enabled` (default true).

**Base note (build discipline).** Built on the SEAM-FREE 1.5.37 base — the deployed villagefix jars (vanilla `7fcb906e…`, hybrid `43e8cf92…`) — NOT on the main tree, which carries the undeployed §74 seams: wiring those in would gate both Director claim paths behind a Factions seam the live Factions build does not expose, silently stopping Director claim purchases. The §74 sources are undisturbed in the main tree; this build's jars were class-list-diffed against the live jars and the delta is §75 only (plus the version stamp). The build tree lives at `build-1538/` and is the held push's source root for the same reason.

**Tests.** Baseline (seam-free reconstruction) verified first: full suite green on both variants and jar class lists identical to live. §75 adds `CitizenHomelandMathTest` (+14 per variant): tier mapping incl. ethnostate state-race-only and the honorary exclusion, melting-pot all-races, founding/mixed/null fail-closed, the case bridge, linear scaling, the damage-factor mirror (0.5 / 0.75 / 1.0), the treant radius pair, the ore test, per-race chance helpers at full and half strength, and the named no-op set (AARAKOCRA / MERFOLK / TREANT carry no live bonus; VAMPIRE / DEMON carry factors only). Final counts in the build report. Sources byte-identical across variants except plugin.yml (version line only). Staged at staged-homeland/. GitHub push prepared, NOT fired.

## 76. Player companies employ NPCs — the manual door (NPCs 1.5.38 / 1.5.38-hybrid1, 2026-12-06, Tyler's order)

Tyler's order, 2026-12-06: "let npcs go on player companies to work as employees for them." Until this section, COMPANY ownership was something only NPC-company directors created: a director hired a faction's resident citizens into its company, re-roled them to the company's industry, and fired them back to RESIDENT citizens. A PLAYER-founded company could hold player members but never NPC hands — a CEO's own household workers and his faction's citizens had no road onto his company's payroll, even though every rail they would ride (company treasury wages through `ownerWithdraw`, company storage deposits, the Companies-side employee roster) already existed and was owner-generic. This section adds the door; it builds no parallel system.

**Eligibility (the gate, `logic/CompanyEmploymentMath`).** The hiring player is the CEO of a player-founded company, judged through the Companies hook exactly as the rest of the plugin judges companies (`companyOf` + ceo). NPC companies and state companies never hire through this door — their CEO is a citizen record, and the gate additionally refuses any company carrying an NPC-company book or a state-company tag by name, so the refusal says the real reason. Two pools are eligible: (a) the CEO's own household workers (`ownerType PLAYER`, owner the CEO, kind WORKER), and (b) the CEO's faction's own people (`ownerType FACTION`, owner the CEO's faction, kind CITIZEN or WORKER, any role). Living state for the door is ACTIVE or UNPAID_WARNING (the two working states — `StrikeMath.willWork` treats both as working). Gate order is contract: hook, CEO standing, NPC-company book, state-company book, pool ownership, pool shape, living state, cap. With the Companies hook down, the door refuses cleanly.

**Verification widening (2026-12-06, Gord — read before judging this section's first build).** As first built, pool (b) required kind CITIZEN + role RESIDENT + state ACTIVE — the NPC-company HIRE predicate. Gord's pre-deploy check against the live vanilla books showed what that meant in practice: a player CEO's actual crew is trade-holding faction records (kind WORKER farmers/fishers, kind CITIZEN builders/bakers), every one of them in UNPAID_WARNING — the door as built could hire almost nobody it existed for. Tyler's order was "have all my workers transfer to it"; the widening above (any role, both kinds, both working states) is the order's plain meaning. The §78 Director's hire pool widened in step (it gathers the same pool inline). The NPC-company predicate is unchanged where it belongs — NPC companies still hire RESIDENT citizens and re-role them.

**Hire effect.** The NPC-company HIRE flip, verbatim: `ownerType → COMPANY`, `ownerId → the company id`, `companies.addEmployee(companyId, npcId)`. ONE named difference: the record KEEPS its role and kind. A director hires a resident and re-roles them to an industry slot; a player CEO hires a person — a farmer stays a farmer, a household miner stays a miner. The cap is the existing `caps.workers-per-company` (default 10), counted as the COMPANY-owned records of that company. The entity's display name re-applies (the name carries the owner suffix).

**Fire effect (release).** CEO only, his own company only: `ownerType → FACTION` (the CEO's faction), kind and role KEPT (the exact mirror of this door's hire — the NPC-company FIRE re-roles to RESIDENT because its hires were residents; this door hires trade-holders, so release must not demolish the trade), and the Companies-side roster entry removed through the new mirror seam `CompaniesHook.removeEmployee` (the one place this door is tidier than the director's FIRE, which predates the seam and leaves its roster entries behind). Two gap calls, both fail-closed in the house pattern: a CEO with no faction cannot release (a released employee lands as his faction's citizen; with no faction there is nowhere to land, so the employee simply stays employed), and DEAD/QUIT records refuse (the gone keep no allegiance to change). Neither hire nor release writes a gazette/annals event — the director's HIRE/FIRE are silent in the same way.

**Surfaces (parity).** The hub NPC detail page carries an "Employ by \<company\>" button when the viewer is a player-company CEO and the record passes the gate, and a "Release from \<company\>" button on his own company's employees — two-step arm/confirm in the §38 release discipline, re-judging the gate on the confirming click. Text parity: `/npc company hire <name>` and `/npc company fire <name>`, same checks, same two-step confirm, tab completion over the CEO's pools. One gate implementation (`NpcManager.companyHireCheck` / `companyFireCheck`) serves the arm step, the command's first step, and the act itself.

**Wages and work.** Nothing new: the daily pass derives the wage from kind and draws it through `ownerWithdraw` by OWNER, produce feeds `town.companyStorage` by owner, and the company modifiers read through `companies.byId(ownerId)` — every COMPANY-owned path was audited for NPC-company-book assumptions and none exists outside the director loop itself (which iterates books), founding dedupe, and the rival countdown's `containsKey` read, all of which treat a player company id correctly by absence. A COMPANY-owned record under a player company id works with no NPC-company book present. No wage amount or work behaviour changes.

**Scope note (named).** Pool (b) takes the CEO's faction's people as they are — trade-holders included, per the verification widening above. It does not take another faction's people, BAND records, or anyone already COMPANY-owned; household citizens (kind CITIZEN under PLAYER ownership) are not a shape the household system produces and stay refused.

**Tests.** 1085 → **1115 per variant** (+30: `CompanyEmploymentMathTest` — both pools hiring incl. the widened faction pool and the UNPAID_WARNING working state, hook-down first, non-CEO, both book refusals, ownership and faction refusals, every ineligible shape, striking/inactive states, the cap at and below the limit, gate-order pinning, and the fire mirror incl. other-company, non-CEO, gone, and factionless-CEO refusals). Sources byte-identical across variants except plugin.yml (version line only). Staged at staged-company-employees/. NOT deployed.

## 77. Zombie immunity and cure (NPCs 1.5.38 / 1.5.38-hybrid1, 2026-12-06, Tyler's order)

Tyler's order, 2026-12-06: "make it so my npcs cannot turn into zombies, and fix the ones that did." The exposure was vanilla's, not the plugin's: a plugin NPC is a villager entity, and a zombie's killing blow converts villagers to zombie villagers through `EntityTransformEvent` (reason INFECTION). The plugin had zero zombie handling — the record kept its ACTIVE state and its stale entity link while its body wandered off as a zombie villager, and no road led back. This section applies to ALL plugin NPCs, any owner.

**Immunity (the choke point).** `NpcManager.onInfectionTransform`: any transform whose RESULT is a zombie villager is cancelled when the source entity is linked to an NPC record — by the entity map, or by the record id stamped in the entity's persistent data (the two linkages every managed NPC carries; the stamp is read the way `adopt()` reads it). The verdict is pure (`logic/ZombieGuardMath.blocksTransform`): linked + ZOMBIE_VILLAGER result, nothing else. Unlinked villagers transform exactly as vanilla intends, and no other transform (a cured zombie villager, a drowned zombie) is this section's business.

**The record side.** A conversion is not a death, and the books now hold that by construction: the death pipeline keys off `EntityDeathEvent`, which a transform never fires, so no record is ever marked DEAD for turning. The plugin's only DEAD paths remain the deliberate ones (the death event itself, natural death, execution). One honest edge: a turned body that is DESTROYED before it can be cured dies by the ordinary death event when the adoption sweep has it mapped — that is a killing, not a conversion, and this section does not pretend otherwise.

**Cure (`/npc cure <name>`).** Standing: an admin (`argutusnpcs.admin`), the NPC's owner, their faction's LEADER, or their company's CEO — the manager judges it (`cureCheck`). The cure finds the zombie-villager body carrying the record's identity, in order: the record's currently linked entity (vanilla conversion copies the entity's data, PDC included, into the zombie villager, so the adoption sweep maps turned bodies on chunk load), the record's stored entity ref, then a scan of loaded zombie villagers by PDC stamp, falling back to the display name (conversion keeps the custom name). On a find: the zombie is removed, every stale entity link is cleared, the record is restored to ACTIVE with role, owner, level, XP and purse untouched, and the person respawns through the ordinary `spawn()` path at their anchor — relinked by spawn itself. The verdict is pure (`ZombieGuardMath.cureCheck`): a found body always cures, whatever state the books hold; no body + a DEAD/QUIT record is "gone" (a turned NPC whose zombie was destroyed is genuinely lost — the cure does not resurrect the honestly dead); no body + a living record is "not-found". FORM CHOSEN: the command, not an on-enable scan — this codebase's repair tools are commands, and an enable scan would see only loaded chunks anyway. THE STATED LIMIT: a zombie standing in an UNLOADED chunk is unfindable until its chunk loads (walk to where they were last seen) — the same limit the whole entity model lives under; the refusal message says so instead of faking a search.

**Sun shield (Tyler's addendum, 2026-12-06: "make the zombie thing not vulnerable to the sun").** A turned body awaiting cure does not burn in daylight: the plain `EntityCombustEvent` (the sunlight ignition) is cancelled for any record-linked zombie-villager body (`ZombieGuardMath.blocksSunCombustion`). Only the sun is judged — the ByBlock (lava/fire) and ByEntity (flaming attacks) subclasses are separate event classes and burn exactly as vanilla intends, so fire can still kill a turned NPC before its cure; daylight cannot. Wild (unlinked) zombie villagers burn as vanilla.

**Tests.** 1115 → **1128 per variant** (+13: `ZombieGuardMathTest` — linked infection blocked, unlinked free, cure/drowned/other transforms never blocked, the cure verdicts incl. body-found-overrides-books and the gone/not-found split, and the sun shield's four verdicts). Sources byte-identical across variants except plugin.yml (version line only). Staged at staged-company-employees/. NOT deployed.

## 78. A Director for player companies (NPCs 1.5.38 / 1.5.38-hybrid1, 2026-12-06, Tyler's order)

Tyler's order, 2026-12-06: "add it so the companies can be auto run." §76 let a CEO hire and release NPC employees by hand; this section gives a player-founded company the same day-to-day automation an NPC company has — the NPC-company director's discipline, on the §76 rails, in the snapshot/decide shape of `NpcCompanyDirector`. No new automation style is invented.

**Opt-in.** Per company, CEO-only, default OFF: `/npc company director on|off`. State lives in ArgutusNPCs in a per-server book keyed by company id (`town.playerCompanyDirectors`, beside the `town.npcCompanies` books; persisted in the town store), because NPC employees are per-server records even though the company is cross-server — the Director manages THIS server's NPC employees of that company. The toggle refuses NPC and state companies through the §76 door gate (they run their own directors). Turning it OFF stops all director actions from the next beat; employees stay as they are. A company that ceases to exist stands its Director down (book disabled, logged). No hub button: the hub has no company view — company surfaces live on the NPC detail page, whose slot belongs to the §76 buttons — and a per-NPC home for a per-company toggle would fight the layout; the command is the surface.

**The daily beat** runs in the daily cycle immediately after `runNpcCompanyDirectors()`, for each opted-in company, verdicts by `logic/PlayerCompanyDirectorMath` (snapshot → ordered actions), every act logged through `NpcEvents` — the channel the NPC-company director's own consequential acts (relocations, wind-downs) use:
1. **SHED** — when the treasury no longer holds the payroll reserve for the current roster (or the roster stands above the cap), employees are released back to the CEO's faction through the §76 release flip, most-recently-hired first (the Companies roster's hire stamps, read through the new `CompaniesHook.employeeHiredAt` seam; unstamped employees count as longest-serving), until the roster fits the reserve — company employees never rot into unpaid strikes while a shed would prevent it. A factionless CEO's company cannot shed (nowhere for released employees to land — the §76 refusal, logged once per beat, nobody shed).
2. **FEED** — provisions judged exactly as the NPC-company director judges them (total company storage under 20): post the same treasury-funded buy contract (16 BREAD for 60, 72 hours), refunded if the board refuses it.
3. **DELIVER** — accept + deliver an open board contract the company can fulfil from its company storage (the NPC director's scan verbatim: DELIVERY kind, unaccepted, not self-posted; no age window since 1.5.50, §18.4).
4. **HIRE** — at most one per beat (the NPC director's cadence): while employees stand below `caps.workers-per-company` AND the treasury holds at least `npc-companies.hire-reserve-days` (7) days of payroll for the WOULD-BE roster (current roster cost + the candidate's cost), hire from the §76 pool — the CEO's household workers first, then his faction's own people — through the §76 hire flip, trades kept. Daily costs are the payroll pass's own figures (`modifiersFor(r).dailyWage()` + the citizens admin fee).

**Hard fences (structural).** The Director never touches player members or roles, claims, diplomacy, prices, or the CEO's faction Director/mandate — none are inputs or outputs of the verdict. It never hires beyond the cap, and with the Companies hook down the beat does not run at all. Manual §76 hires/fires while the Director is ON are simply the roster it finds next beat; there is no lockstep to break.

**Tests.** 1128 → **1142 per variant** (+14: `PlayerCompanyDirectorMathTest` — the hire reserve judged on the would-be roster incl. the exact-boundary miss, first-hire reserve, cap and empty-pool refusals, shed at/below/exactly the reserve, over-cap shed while rich, shed-and-hire exclusivity, the shed-needed verdict set, provisions and delivery actions, the quiet day, and action ordering). Sources byte-identical across variants except plugin.yml (version line only). Staged at staged-company-employees/. NOT deployed.

## 79. Productivity raise — calibration (NPCs 1.5.38 / 1.5.38-hybrid1, 2026-12-06, Tyler's order)

Tyler's order, 2026-12-06: "raise their productivity." Two config defaults move; no wage, price, or other number moves with them, and no code changes — both keys were already read from config:
- `workers.away-work.efficiency`: **0.5 → 0.75** — an unwatched (simulated) workday now yields three quarters of a watched one, up from half.
- `director.industry-output-per-worker`: **28 → 42** — at the §65 calibration (~0.55/unit) a staffed industry worker grosses ≈23.1/day against the 25/day wage, close to covering the wage before the §65 government production multiplier rides on top; still far below a player's gathering rate. The §65 reasoning stands; only the figures move, and the comments beside both keys say so in place.

The live servers take the same two values at deploy time (config edits beside the jar swap — the deployed configs are not the repo defaults). Staged at staged-company-employees/. NOT deployed.

## 79.1 Hotfix (NPCs 1.5.39 / 1.5.39-hybrid1, 2026-12-06, Gord) — a death settles once; the Argutus revival

**The double-settlement bug.** `NpcManager.onDeath` judged `state != QUIT` but never `state != DEAD`, and the world on 2026-12-06 held DUPLICATE bodies for single records (three distinct Faelar entities, two Rosies, two Mashkas — distinct entity uuids in the vanilla log). Every body death re-ran the full death waterfall: memorial, funeral burn, estate split. One person could be buried three times in an afternoon. The fix is one condition — an already-DEAD record settles nothing; the duplicate body is simply unmapped. (Why duplicate bodies spawn at all is a separate open investigation in the adoption/spawn sweeps; this hotfix removes the corruption it caused.) The day's trigger, for the record: a zombie killed Dagna the guard at 13:37 EST; infection turned townsfolk (the pre-§77 world), the turned attacked the town, guards and citizens fought back, and the brawl cascaded for half an hour — 13 Argutus records ended DEAD, several more than once. §77's immunity, live the same afternoon, closes the trigger: plugin NPCs can no longer turn, so no patient-zero cascade can start again.

**The revival (Tyler's order, 2026-12-06: "fix the dead count").** The 13 DEAD Argutus records on vanilla were restored to ACTIVE by direct record surgery while the server was stopped (state flip only — anchors, roles, levels untouched; purses stay where the waterfalls left them, at or near zero, and refill from wages). The duplicate memorials in town.yml stand as history; the estate transfers are not unwound. Revival is an admin act, not a mechanic: there is still no in-game resurrection, and §77's cure remains the only road back for the turned.
## 80. Industry sites + the corporate office (NPCs 1.5.40 / 1.5.40-hybrid1, 2026-12-06, Tyler's orders — rebased onto 1.5.39 by Gord at merge; staged at staged-industry-sites/)

Tyler's orders, 2026-12-06: "Build the industry-site set" · "like factory farms for plants and animals for farming for example" · "allow a corporate office hq to must exist in faction territory depending on faction type and relation to company / who owns company etc" (the HQ half of that order is Companies §21, in ArgutusCompanies 1.3.17 — this section is the building half). Numbered §80 because §76–§79 belong to the 1.5.38 wave on its own branch; the sections reunite when the branches do.

### 80.1 The sites (one per TownPlanner industry)

Each industry in `TownPlanner.SHOP_FOR_INDUSTRY` gains a SITE — the productive works, where the shop is the trade's storefront (`TownPlanner.siteTemplateFor`, proven by `IndustrySitesTest`):

| Industry | Site | The build |
|---|---|---|
| farmer | FACTORY_FARM | A fenced 15×13 industrial farm: dirt crop rows under wheat, gravel irrigation channels every third row, and a back-third animal pen (inner fence + gate, hay stack, roofed shelter bay). An industrial farm, not a cottage garden. |
| miner | MINE_WORKS | A 7×7 shaft house under a log headframe (legs, crossbeam, iron pulley), rails running the floor, a furnace pair at the back wall. |
| fisher | CANNERY | A 9×7 processing hall: two fence drying racks across the floor, the barrel row the catch is packed into. |
| woodcutter | SAWMILL | A 9×7 mill hall: two-high log piles stand in the yard inside, a stonecutter for the saw bench. |
| digger | MATERIALS_YARD | An open 11×9 gravel yard in a fence: chest/barrel storage bays along the back, an open-fronted shelter shed. |
| hunter | GAME_HALL | A 9×7 lodge: smoking campfires at the back corners under a rack row. |

Plus **CORPORATE_OFFICE** (9×7 hall: lectern desk, charter shelves, the office vault chest) — the physical seat of a company's HQ under Companies §21. All seven are ordinary §19 templates: `Templates` footprint + layout (the farm and the yard generate bespoke open-air layouts; the halls ride the shared shell with trade flavour), `BuildMaterials` bills in real materials under every government style, and all seven are registered in `MaterialVariants.ALL_TEMPLATES`. Layouts are cell-unique by test — the §70 construction bill derives from the layout verbatim, so no cell may be placed twice.

### 80.2 How a site gets built (the queue)

A site is a normal BUILDING project with two extra stamps — `company-id` and `company-name` — started through `BuildEngine.startProject` with the company's own store key (`COMPANY:<id>`), so its materials draw from the **company's material chest**, never the host's. The host faction (the HQ territory's owner; for NPC companies their home faction; falling back to the CEO's faction) lends its builders: the project steps live when the host's builders are present and in the §37 away-work remote pass like every other project of that faction. One active build per faction at a time remains the engine's standing behaviour — a company site queues in the same line as the town's own builds.

- **NPC companies** queue their site automatically on the Director cycle (`runNpcCompanyDirectors`), once they have an HQ (their home-faction anchor), when `director.industry-sites-enabled` (default true) and no site project was ever queued for them: the project id is stamped into the company book (`site-project-id`), so a cancelled site is never silently re-queued — re-ordering is a decision, not an accident.
- **Player companies**: the CEO orders the build — `/npc company sitebuild` for the industry site, `/npc company sitebuild office` for the CORPORATE_OFFICE (command + tab completion; the §67 parity hub button is a follow-up, the command is the door in this build). The seam for the player-company Director of the 1.5.38 wave is `NpcManager.startCompanySite / startCompanyOffice` themselves — public, error-string-returning, and already HQ-law gated; that branch's Director calls them unchanged when it lands.
- **The §21 gate**: every start first consults Companies' `hqLawVerdict` through the NPCs `CompaniesHook` seam (reflective, resolved separately like the §71 seams; a pre-1.3.17 Companies jar reads as ungated, fail-soft). No lawful HQ, no site — the refusal text is Companies' own.

The site origin stands one footprint east of the HQ (claim centre for player companies, faction home for NPC companies); §35 site prep grades it like any other build.

### 80.3 Function, not decoration (the output gate)

A company's staffed output routes through its site. In the §37 away-work pass, a COMPANY-owned production worker's simulated yield — computed by `AwayWorkMath.yieldAmount`, untouched — is scaled by `IndustryMath.siteFactor` at the deposit seam: **100%** while the company's site for its *current* industry stands (a COMPLETE company-stamped project under that industry's site template), **50%** while it does not. The percentages are config (`director.industry-site-output-with-site-pct` / `director.industry-site-output-without-site-pct`), the factor is judged once per company per day, and a company baker's conversion cap rides the same gate. Industries with no site template (bakery, banking, security…) are never gated — the factor reads 1.0 — and live-gathered deposits are never scaled: a worker holding real blocks deposits real blocks. The §56 town-industry engine is a faction system and is not gated; the company path gated here is the company-storage production the NPC company director trades from (the §65-style company analogue).

### 80.4 What this section does not do

No production math was forked (`productionUnits`, `yieldAmount` unchanged; the gate multiplies results at the seam). No site is required for a company to exist, trade, or hold claims — the gate prices the missing works, it does not ban the company. Damage/repair of a standing site rides §60 maintenance like any completed project; standing is judged on the project record, and §60's repair pass is what keeps the record honest.

## 82. The wage day judged before it is spent (NPCs 1.5.46 / 1.5.46-hybrid1, 2026-12-06 — the auto-pay fix, Gord's diagnosis, Tyler's order: "revive and fix any bugs you know of")

The diagnosis (2026-12-06, from the live vanilla books): the daily wage beat fired on time and the Argutus faction's shared treasury held 5,170.42, yet citizens went unevenly unpaid — the roster's tail unpaid-days 3, its middle 1, its head 0. Four defects compounded: (1) the loop withdrew each wage BEFORE drawing food and counted the day paid only when both succeeded, so a paid-but-unfed wage was withdrawn and destroyed; (2) the withdrawal was judged against Factions' LOCAL in-memory ledger, which learns the shared balance only at Factions' own beat — twenty seconds AFTER the NPCs beat ran — so the day was judged against yesterday's money; (3) the citizens' admin fee was withdrawn even on failed days, its result ignored; (4) the Director's food-security step ran AFTER the wage loop, so a short chest was discovered by citizens going hungry, not by the Director buying food.

### 82.1 Judge before moving money (WageDayMath)

`runDaily` now computes the whole wage day on paper before a single coin moves (`NpcManager.judgeWageDay` → `logic.WageDayMath.judge`). The roster is every record the wage loop's main path settles — the same classification the loop applies (no dead/quit/disabled, no bands, no prisoners; children, elders, the injured and the touring keep their own paths; §83 zombie existences are excluded). Each due carries the wage the loop will compute (same modifiers, same §57 union floor), the citizens' admin fee, and the food draw in items. Owners are judged in roster order against (a) the owner's treasury — for factions, the FRESH shared balance (§82.3) — and (b) the edible count of the owner's food chest. The verdict per citizen is SETTLED or SHORT, and the simulation deducts only for SETTLED citizens: a SHORT citizen's wage, fee and food are never touched, in the simulation or in the world.

### 82.2 Atomic settlement

The wage loop executes the judgement verdict-for-verdict. A SHORT verdict touches nothing: no withdrawal, no food, no fee — the citizen's unpaid-days machinery runs exactly as it did for an unpaid day, because that is what it is. A SETTLED verdict settles as one act (`settleWage`): withdraw, then draw; if the draw still fails against the judged chest (a same-morning race — another pass ate first), the wage is refunded to the owner in full on the spot and the day counts unpaid. Under no path is a paid-but-unfed wage destroyed. The food draw itself is now count-then-take (`drawFood` counts the chest's edible items before removing any): the old draw ate slot-by-slot and reported failure after a partial meal was already gone — the same destruction in miniature, now closed for every drawFood caller (children, elders, the injured included). The admin fee is judged inside the precompute for citizens and taken only on a settled day; the injured stipend path and the touring path likewise take the fee only on a day that actually paid. Money a settled citizen spends later in the same beat lands in treasuries after the judgement and is judged tomorrow — the day is judged once, in the open, at its start.

### 82.3 The fresh shared treasury (the unitary seam)

`FactionsHook.treasuryWithdraw` and `treasuryDeposit` now route through Factions' unitary seam: the hook resolves `ArgutusFactions.unitary()` and the service's `freshApply(faction, manager)` / `writeThrough(faction, manager)` reflectively (a separate, optional resolution in the §71/§80 seam pattern). Every treasury movement fresh-applies the shared record over the live faction FIRST — the balance check reads the ledger the shared record just set — mutates, and writes the result back through the field-owned merge, so NPC money lands on the shared record the moment it moves instead of diverging in a local cache until Factions' next save. A fresh-apply that throws refuses the movement (refuse-don't-guess: a half-applied record is never mutated blind); a write-through failure is logged and healed by Factions' own save path, which runs the same writeThrough. When the seam is absent (a pre-unitary Factions, or unitary disabled with no shared record), both operations degrade to the pre-1.5.46 local path exactly — in that world the local copy is all there is, which is Factions' own doctrine. The wage day's judging read is `FactionsHook.treasuryBalanceFresh`: the shared record's own treasury figure via the existing `unitarySharedRecordFresh` seam, falling back to the local ledger whenever the seam cannot speak.

### 82.4 The Director buys food before wages are judged

The Director's food-security step — the SECURE_FOOD step of both Director runners, with the same dashboards, reserve targets (`npc-faction.food-reserve-days` / `director.food-reserve-days`, default 5), capital-AI and mandate gates — now runs as a pre-pass at the top of `runDaily`, BEFORE the wage loop and the judgement, so a food contract's money is spent in the open and the wage day is judged against what remains. The full Director cycle later in `runDaily` runs with the step suppressed (`suppressDirectorFoodStep`): one food contract per faction per day from this beat. The §55 decision passes are untouched — they never routed through `runDaily` and judge SECURE_FOOD as they always have. And when the chest still cannot feed the roster, the judgement logs it the morning it starts, naming names: `the food chest of <owner> cannot feed its whole roster today — <names> will go unfed (atomic settlement: their wages are NOT withdrawn)`; a pure treasury shortfall logs its own line naming the unpaid. Tests: `WageDayMathTest` (the tail of the roster settles when the treasury truly covers it; a food-short citizen is SHORT with the wage provably never deducted — the next citizen settles on the untouched money; the fee counts against the treasury; money-short citizens are not named unfed; owners judge independently).

## 83. Zombie citizens (NPCs 1.5.46 / 1.5.46-hybrid1, 2026-12-06 — Tyler's rulings, verbatim: "let the zombies exist off rotten flesh" · zombie NPCs "shouldnt attack their fellow npcs")

§77 made plugin NPCs immune to turning, and §51.10's sweep auto-cured any zombie-only record it found — the turned body was removed and a villager respawned in its place, as if the turning had never happened. Tyler's ruling replaces the second half of that law: a turned body the sweep finds is not an error to be undone. It is the citizen, in a zombie existence.

### 83.1 The representation

A zombie existence is a FLAG on the record, not a state: `NpcRecord.zombie` (persisted `zombie`) plus the fleshless-day counter `zombieFleshlessDays` (persisted `zombie-fleshless-days`; pre-1.5.46 records carry neither key and read as living). The record's living state (ACTIVE, UNPAID_WARNING, …) is untouched by the flag — the cure restores it exactly — and its role, owner, level, XP and purse are the person's own throughout. `BodyReconcileMath.plan` now returns `zombieStands` where it once returned `autoCure`: a zombie-only record's plan keeps the first zombie (preference order) as the survivor and removes any further zombies as DUPLICATE; a villager survivor clears the flag as stale residue. `reconcileBodies` links the standing zombie like any survivor (entity map + entity ref), sets the flag, zeroes the counter, and logs one line. `spawn()` refuses a zombie-flagged record outright: no spawn road (chunk-load respawn, recall, relocation) ever re-bodies a zombie existence as a living villager. The only roads out of the existence are the cure (§83.4) and starvation (§83.3).

### 83.2 Mutual non-aggression

Record-linked bodies do not fight each other across the grave. `NpcManager.onNpcTargeting` (EntityTargetLivingEntityEvent) cancels targeting — and clears the target — whenever `ZombieGuardMath.blocksTargeting` judges the pair: BOTH sides record-linked (on any identity road: entity map, PDC stamp, stored ref, display name) and a zombie-villager body on either side. A record-linked zombie never targets a fellow NPC record; no record-linked NPC ever targets a record-linked zombie. Wild zombie villagers are vanilla's business in both directions — they attack NPCs exactly as they always have, and §77 still decides what a bite may turn (nothing).

### 83.3 Sustenance: rotten flesh, sunlight, starvation

At the daily beat a zombie existence runs the flesh beat instead of the wage loop (`zombieDailyBeat`, in `runDaily` where the band skip stands): one ROTTEN_FLESH is drawn from the same chest its living self ate from (the owner's store food chest, else its own assigned chest — `drawRottenFlesh`). A fed day resets the fleshless counter; a fleshless day advances it (`ZombieGuardMath.fleshlessDaysAfter`). At `zombie.starve-days` (default 3) consecutive fleshless days the existence ends in a TRUE death through the ordinary settlement — `dieNaturally`, memorial and estate waterfall included, cause recorded as starvation — never a silent removal. Sunlight: the §77 sun-shield extends to zombie existences unchanged in mechanism (`onSunCombustion` already shields every identity-linked zombie villager, and a standing zombie is identity-linked by construction). Tyler's standing ruling is that the turned do not burn; the shield is therefore unconditional — flesh governs the starvation counter, never the sunlight. A zombie existence is excluded from the wage judgement and the wage loop, the weekly purse tax, the dread/migration pass, and the §37 away-work pass: its purse sits untouched and it stands where it turned.

### 83.4 The cure still restores

`/npc cure` (§77's gate: admin, owner, faction leader, company CEO) restores a zombie existence to a living villager: every turned body is removed, the flag and counter are cleared FIRST (spawn refuses a flagged record by design), the record returns to ACTIVE, and the person respawns through the ordinary spawn path with role, owner, level, XP and purse intact. A zombie existence whose body is gone entirely (killed by hand, lost to a cleanup) is likewise curable: with no bodies standing, the cure clears the mark and re-bodies the record. §77's transform immunity is UNCHANGED — no new turns are possible; zombie existences arise only from turned bodies the sweep finds (pre-§77 orphans and any body turned by means outside the plugin's guard). Tests: `BodyReconcileMathTest` (a lone zombie stands — survivor is the zombie, no removals; two zombies — the first stands, the second is a duplicate; the sweep is idempotent over a standing zombie; villager+zombie still keeps the villager), `ZombieGuardMathTest` (the targeting matrix both directions, wild and unlinked pairs untouched; the flesh counter and the starvation threshold).

## 84. The CEO cap exemption (NPCs 1.5.46 / 1.5.46-hybrid1, 2026-12-06 — Tyler's order: "allow me to employ as many npcs as i want in my company")

New config `caps.unlimited-ceos`: a list of player UUID strings, default empty. When the hiring company's CEO UUID is on the list, `caps.workers-per-company` does not bind that company — through either door: the §76 hire check (`CompanyEmploymentMath.hireCheck` gains a trailing `capExempt` fact; the cap gate is the only gate the exemption lifts — companies-off, not-ceo, NPC/state company, ownership, eligibility and active-state refusals all still bind) and the §78 player-company Director (`PlayerCompanyDirectorMath.effectiveCap(cap, exempt)` feeds both the Director's hiring snapshot and its shed-to-cap loop, so an exempt company is never shed back down to a cap it does not have; the Director's reserve-based shedding — a company that cannot afford its roster still sheds — is untouched). Everyone not on the list keeps the cap exactly as before, at both doors. The list is the whole law: read live from config on every check, matched case-insensitively, and empty exempts nobody. Tests: `CompanyEmploymentMathTest` (exempt CEO hires at and past the cap; the exemption lifts no other gate; a non-exempt CEO is still refused at the cap), `PlayerCompanyDirectorMathTest` (the effective cap; an exempt Director hires past the configured cap and does not shed for it; a non-exempt Director at cap still cannot hire).

## 85. The roster learns to say whose (NPCs 1.5.47 / 1.5.47-hybrid1, 2026-12-06 — Tyler's order, tapped choice: "Build it — owner line + grouped roster")

The My Workers / Citizens rosters mixed three different kinds of "yours" in one undifferentiated list: the viewer's own household, his company's employees, and his faction's citizens. Tyler, live, 2026-12-06: company NPCs "show up in the npc thing alongside everything else... kinda confusing" — and the roster lore (race, role, level, wage, purse) gave no way to tell one kind from another short of opening each record. §85 is the legibility fix, judged as pure decisions in `logic/RosterOwnerMath` and rendered by the hub and the text twin alike.

### 85.1 One owner line on every row

Every roster head's lore gains ONE owner line, placed after the wage/purse lines and before the §66 injury line: PLAYER-owned by the viewer — `§aYours personally`; COMPANY-owned — `§6Company: <name>` with the name resolved through the Companies hook (`NpcManager.ownerDisplayName`), falling back to `§6Company employee` when the hook is down or the company unresolvable; FACTION-owned — `§bFaction: <name>` through the Factions hook, falling back to `§bFaction citizen`; BAND-owned or anything else visible — `§7<TYPE NAME>`. The line is present on every row by construction: the pure function takes the owner type and a nullable resolved name and renders the class line when the name is absent — a down hook degrades the label, never the row, and never crashes the panel.

### 85.2 Grouped ordering

The rows sort into owner bands before anything renders: the viewer's own (PLAYER) first, then COMPANY, then FACTION, then anything else. The sort is stable — within a band the roster keeps its existing order exactly — and pagination applies AFTER the grouping, so the pages cut the grouped list and nobody migrates between pages because a band boundary moved. The text twin `/npc list` reads the same grouping over the same `visibleTo` roster, and its owner segment gains the company/faction NAME where resolvable (`owner COMPANY MecCorp`, `owner FACTION Argutus`); PLAYER and BAND lines print the bare type as before. Tests: `RosterOwnerMathTest` (band ranks; interleaved input groups correctly; stability within a band, including the input list left unmutated; the owner line for all four classes with names, and the class fallbacks on null/blank names and a null type).

## 86. The Company Staff window (NPCs 1.5.47 / 1.5.47-hybrid1, 2026-12-06 — Tyler's follow-up, same minute: "or access the company npcs work behavior in a gui window or command")

Tyler's second ask of the same minute: a dedicated door to his company people's work behavior, instead of hunting them through the mixed roster. The hub gains a **Company Staff** panel, and `/npc company staff` is its text twin.

### 86.1 The door is CEO-only

The hub button renders ONLY when the viewer personally CEOs at least one company — judged by `NpcManager.playerCompaniesCeoOf`, the §76 exclusion doctrine (a player-founded company whose CEO is the viewer; NPC companies and state companies are never a player's staff window) applied over the Companies hook's full company list, so a CEO of several companies is seen whole. A non-CEO never sees the button; `/npc company staff` refuses a non-CEO cleanly in chat rather than opening an empty window. The button is a NAME_TAG: `Material.BRIEFCASE` exists in neither Paper API this plugin builds against (checked 1.21.1 and 26.3) — recorded as the seam, revisited only if the material ever lands.

### 86.2 Membership and the rows

The window's roster is exactly the COMPANY-owned records whose owner id is one of the viewer's companies — `RosterOwnerMath.isStaff` over the CEO lookup — DEAD/QUIT excluded as on every roster. Another CEO's employees are never here; neither are the viewer's faction citizens or his household. A CEO of several companies sees his staff grouped by company (hook order between firms, roster order within), and §85's owner line names the firm on every row. Beyond the standard roster lore each row adds the two work-behavior lines, both read straight off the record: `§7Zone: set — near x,y,z` when the record's zone ref decodes, else `§7Zone: not set (works at anchor)`; and `§7Work: <ROLE> · <STATE>`. Clicking a row resolves by the row's ClickIdentity, exactly as the rosters do, and opens the EXISTING NPC detail panel unchanged — bed, zone, chest, recall and the §76 employ/release door all live there already; the staff window is the CEO's index into it, not a second management surface. Pagination reuses the hub machinery under its own `company-staff` key. Tests: `RosterOwnerMathTest` (staff membership is exactly the viewer's companies' employees — other CEOs', faction citizens, household and degenerate facts all refuse; the zone line on both branches, malformed refs reading as unset; the work line's shape) — the panel-hidden-for-non-CEOs fact is the render gate itself (`playerCompaniesCeoOf` empty → no button, and the command's refusal reads the same lookup).

## 87. The store designation writes the store the workers eat from (NPCs 1.5.49 / 1.5.49-hybrid1, 2026-12-08 — audit fix-list #4, finding B2; Tyler's order: "Fix it")

The 2026-12-07 audit confirmed the mismatch in both halves (AUDIT §2.2 B2). Every food/material READ in the daily economy resolves per RECORD owner: the food draw and the §82 wage-day precompute read `storeFor(ownerKeyOf(record))` (`foodInventoryFor`), the baker's sources and the worker output chest read the same owner store — a PLAYER-owned worker eats from the `PLAYER:<uuid>` store, a FACTION citizen from the `FACTION:<id>` store, buckets keyed verbatim by that string (TownStore.storeFor). But the two designation surfaces — `/npc store` (NpcCommand) and the hub Stores panel (NpcHub) — resolved the WRITE by the DESIGNATOR's faction membership: faction key if in a faction, else player key. A faction member with personal (PLAYER-owned) workers who followed the obvious command designated the FACTION's food chest; his own workers kept drawing from his never-designated PLAYER store (empty food ref → per-record chest fallback → unfed → the unpaid/unfed strike track). The reply was a bare "§aDesignated." — nothing named which store was set. This is the trap that starved Tyler's builder Rowan (player-owned, wage 25) while his chests stood stocked.

**The fix (logic/StoreDesignation, shared by both surfaces).** For the two CHEST fields (material, food), a designation now writes EVERY owner store the designator feeds through this surface: his own PLAYER store always, plus his FACTION store when he has one (`StoreDesignation.chestTargets`). The faction write is exactly the write the old code made — faction and company behaviour unchanged, byte for byte — and the PLAYER write is the one the readers always expected. The confirmation NAMES the stores set: "Designated as YOUR food chest." for a solo player; "Designated as YOUR food chest and your FACTION's food chest." for a faction member. The panel's Material/Food buttons carry the same naming in their lore. The bare `/npc store` readout, for a faction member, now prints BOTH stores in labelled lines (YOUR stores — the one his own workers eat and deliver at — and his FACTION's stores); the factionless readout is unchanged.

**Not the same bug — pinned unchanged.** The single-store fields (plot, prison, cancelMode) keep the pre-§87 resolution (`StoreDesignation.singleTarget`: faction when in a faction, else the player's own), because their readers resolve exactly that way: faction projects read the faction store's plot/cancelMode, and a prisoner's holder key is that same ternary (NpcManager.capturePrisoner). Their confirmations on both surfaces now name the store ("(your FACTION's)" / "(YOUR)") and nothing else about them moves. The per-TOWN stores (/town store, TownManager.designateStore — already gated and already named, "Designated for <town>.") are a different bucket system and are untouched, as are the internal faction writers (Phase 9 seeding, Director auto-chest and its undo).

**Untouched law.** Wage law, the 2-food-units/day defaults, the 04:00 America/Detroit beat and the §82 atomic settlement (judge the whole day, settle atomically) are exactly as they were; no settlement or draw code moved — this section changes only which stores a designation writes and what the confirmations say. Stacked on §51.11 (1.5.48): 1.5.49 carries the backup-market mint fix unchanged.

Tests: `StoreDesignationTest` (chest targets — solo player, faction member's both-stores, no empties/duplicates; single-target resolution pinned on both branches; the confirmation names for both fields and both cases) and `StoreKeyAgreementTest` (at the TownStore seam: the fixed write path run verbatim, then the draw's own read expression — a faction member's PLAYER-owned worker resolves the designated food chest, a FACTION citizen still resolves the faction store, material agrees the same way, a solo player's designation lands in his own store, the verbatim-keying fact the bug rested on, and a save/load round-trip of the designations). The Bukkit-bound click/command paths themselves carry no unit seam, as with §67's other surface fixes; the resolution and naming they share are the pinned seam.

## 88. Open competition + named rivals (NPCs 1.5.50 / 1.5.50-hybrid1, 2026-12-10 — Tyler's orders: "Rip out all player supremacy and restore Zephyr" · "start naming the ceos and stuff so people can see names for rivals")

**The repeal.** §18.4 is rewritten as open competition: the rival
wind-down countdown, the 12h player-first contract window (both
director scans — NPC companies and §78 player-company Directors), the
founding block when a player company serves the industry, and the
config keys `player-first-window-hours`, `bid-discount-percent`,
`rival-wind-down-days` are all removed. A rival player company is not
an input to `NpcCompanyDirector.decide` at all; the snapshot loses the
rival and player-first fields, and a fulfilable board contract is
accepted and delivered immediately. Insolvency debt/wind-down, the
founding loan as debt, the structural caps (1 per faction per
industry, 6 server-wide), and the hire/expand reserves are untouched.

**Re-charter.** A WOUND_DOWN book carrying `rivalSince` was killed by
the repealed rule, not the market: on the existing
`checkNpcCompanies` roads (daily cycle, citizen join, late-connect)
it re-charters under its own CEO — a QUIT CEO revives ACTIVE with
unpaid-days reset — under the book's stored name, founding loan from
the faction treasury as debt, up to 3 residents hired, book back to
ACTIVE with the stamp cleared, `company_rechartered` event emitted.
Same gates as founding (capital AI, tier, government auto-approve).
An insolvency book carries no stamp and never auto-recharters
(`NpcCompanyDirector.recharterEligible`, test-pinned).

**Named rivals.** One display shape everywhere players meet the
competition — "Company Name — CEO <Name>" (`logic/CompanyNaming`):
books store `name` + `ceo-name` at founding/re-charter (older books
backfilled additively at the founding check); contracts posted by a
company (NPC or §78 player-company) carry the display as the board
poster name; founding, re-charter, relocation, debt
(`company_debt`), and wind-down events name the CEO; the Town panel
and `/npc town` print the faction's NPC companies with CEOs named
(same lines, GUI+text parity); a CEO's nameplate reads CEO, not
resident. Companies 1.3.20 resolves an NPC CEO's record name in
`playerName` (reflection into ArgutusNpcs) so `/company list`,
`/company info`, and the hub name the rival instead of an 8-char
UUID stub. Citizen-request audit: §24.3's board requests were
company-competition protection and now contest openly; §28.7's
Requests-panel claims are player-only by construction (personal
wants, inventory delivery) and unchanged.

Tests: NPCs 1248 → **1254 per variant** (director suite: rival does
not wind down, contract acceptable immediately, re-charter
eligibility; `CompanyNamingTest` ×5); Companies **306 per variant**
unchanged (the name resolution is a Bukkit-bound reflection seam).

## 89. Company influence (NPCs 1.5.51 / 1.5.51-hybrid1, 2026-12-10 — Tyler: "make it so")

Design brief: COMPANY-INFLUENCE-DESIGN.md §§1–12. Principle: companies
influence government through the existing sympathy machinery, never by
directly flipping it. Money, named CEOs, visible counterplay. Same rules
for player and NPC companies (§88 open competition stands).

### 89.1 Climate preference
Each company computes its preferred government from climate economics
(`CompanyInfluenceMath.climateScore` over the Companies climate table
defaults, mirrored in NPCs to avoid a hard dependency): tax rate,
upkeep subsidy, contract rate (industry-weighted), tribute per claim,
claim cost, faith premium, crew amplification, charter burden, seizure
legality (config `influence.seizure-aversion`, default 0.5). Host ==
preference ⇒ regime supporter; otherwise lobbyist. Player companies may
override the target (`/npc influence target <gov|auto>`).

### 89.2 Lobbying + regime support (daily beat)
NPC companies lobby automatically; player companies opt in
(`/npc influence on|off`, GUI toggle on the /bribe panel). Spend is a
capped slice of treasury above the reserve floor (defaults: reserve
1000, 5%/day, flat cap 500), withdrawn and gone for lobbying, donated
to the faction treasury for supporters (§71 rail, honour titles apply
through the donor ledger). Sympathy moves in the host faction's
IdeologyPressure book (shadow book for player factions) with
square-root diminishing returns (`points-per-sqrt-coin` 0.08),
per-company daily cap 1.5 points, and the aggregate cap: companies
together move at most 40% of a day's sympathy movement
(`aggregate-share-cap` 0.40 against `citizen-delta-baseline` 6.0, floor
0.6 points). Every act is announced naming company + CEO with a spend
tier (token/modest/serious/heavy), never exact coin. Politics panel
(`/npc politics`, GUI parity) gains the company-influence section:
company — CEO, preference, power band, last spend tier, scandals;
legitimacy movers; Republic policy; non-profits.

Per-government modifiers (§4): Republic legal/public ×1.0; Oligarchy
×1.5; Collective ×0.5 with floor voice 0.05; Monarchy/Feudal patronage
(donation rail) ×2.0, open lobbying ×0.5; Theocracy ×0.4 toward
faith-hostile targets else ×0.9; Technocracy ×0.9 + CEO-level scaling
capped +0.4; Warband ×1.2 toward Warband, ×0.2 otherwise (raid risk is
the §89.7 tribute tool); Fascist/Junta ×1.2 toward self, ×0.7 otherwise
plus seizure-risk accrual on anti-regime lobbying (feeds §89.7/§71
exposure). Anarchist: no state, no influence either direction.

### 89.3 Extremes: coup funding + exit
A company above `coup-funding-treasury-threshold` (20000) under a
hostile regime may fund the opposition through the existing
`supportFunding` rail, capped `coup-funding-daily-cap` 1000/day,
attributed by company + CEO name (`supportFunder`). NPC companies
default ON (`coup-funding-npc-default` true); player companies explicit
opt-in (`/npc influence coup on`). Exit remains the existing relocation
rail; the departing-company annals line already names the CEO (§88).

### 89.4 Company-forced referendums (Tyler's ruling)
NPC companies are pressure-only in player factions. A PLAYER company
may force a referendum in a player faction only under an election
government (Republic/Collective/Oligarchy), or in an NPC faction under
any government, when company-driven sympathy reaches PRESSURE (≥40)
and the company is a material contributor (≥25% of the movement).
The existing REFERENDUM ballot opens (subject `company:<id>`); citizens
and player members vote, standard tally, no player privilege; a win
flips the government through the ballot-result path (the NPC-faction
guard is extended for this ballot origin only — ordinary pressure law
unchanged). Non-election governments allow no referendum. Cooldown
`referendum-cooldown-days` 14 per faction.

### 89.5 Government limit/grow tools (§7)
Company power = treasury + workers×150 + claims×400 + contract
volume×0.5, banded against faction treasury (≥0.25/0.75/2.0 ⇒ band
1/2/3). Leaders wield tools via `/npc govtool <tool> <company>`
(GUI parity on the influence panel): ban-lobbying/unban (Fascist/
Junta/Theocracy), cap/uncap (influence spend halved), subsidize/
patronage/charter (treasury→company, default 500), tithe/tribute/
ceiling levy (5% of company treasury, cap 1000), audit (scandals on
record ⇒ fine; clean ⇒ certified + legitimacy). Arbitrary acts cost
legitimacy; Republic procedure costs none. Cooldown
`gov-tool-cooldown-days` 7. NPC governments act on band-≥2 companies
by type on the daily beat (Fascist/Junta ban, Collective/Theocracy/
Warband levy, Technocracy audit, Oligarchy/Monarchy/Feudal subsidize,
else cap), named in annals. Anarchist: no state tools.

### 89.6 Republic corporate-involvement policy (§8)
Republics choose: allowed (default — legal lobbying, forced
referendums, panel visibility) or barred (lobbying spend refused at
the rail, not confiscated; no forced referendum; firms remain licensed
and seizure-protected). Changed by POLICY ballot, never leader decree:
leader proposes (`/npc policy propose`, GUI button), citizens+members
vote, honest ballot restores legitimacy. Cooldown
`policy-ballot-cooldown-days` 30. Only Republics choose.

### 89.7 Corruption and bribes (§9)
`/bribe` opens the chest GUI (official → favour → confirm naming
official, favour, price, exposure risk); text parity:
`/bribe officials|favours|offers|ledger`, `/bribe <official> <favour>
[amount] confirm`, `/bribe accept|decline|report <id>`. A bribe buys a
decision, never a government type, referendum outcome, or rival
deletion. Favour catalogue with base prices (`BribeMath`): charter
800, cap-exemption 600, contract-preference 400, audit-pass 500,
tax-softened 350, seizure-called-off 1200, arrears-forgiven 450,
policy-ballot 700, referendum-timing 650, rival-investigated 550,
nationalization-delayed 1500, stop-lobbying 500, relocate 900.
Asking price scales with company power, official susceptibility
(persona: MISER 0.9 … PRINCIPLED 0.05; rumour-tier hints only), and
legitimacy (cheap officials under a rotten crown). Money moves company
treasury → official purse (NPC record purse or player Vault balance);
declined/reported offers refund. NPC officials decide at once; player
officials answer via offers. Favours act inside existing systems
(cap lifted, seizure-risk cleared, arrears softened, policy ballot
unlocked, rival lobbying stopped); ledger favours are read by the
systems they name. Active favours face daily discovery rolls (size,
repeat scandals, government — Technocracy likeliest, Oligarchy
quietest — legitimacy); exposure posts a named scandal (company, CEO,
official, favour), drops legitimacy, adds company scandal +
seizure-risk, and files a Justice `bribery` offense. Favour lifetime
`bribe-favour-days` 14. Private officials (priests, bankers,
shopkeepers with purse) initiate bribes from their own coin, capped
by `private-bribe-daily-chance` 0.25; player officials receive them as
offers. Player-company bribes are always explicit, never automatic.

### 89.8 Legitimacy interlock (§10)
Crown legitimacy is the master dial, filed through Crown's sized door
(reflective, no hard dependency) and mirrored in the politics panel's
named movers ledger. Scandal cost scales with favour size, official
rank, and government (barred Republic ×1.8 hardest, Oligarchy ×0.4,
Warband ×0.3). Clean acts restore: report-bribe +2, honest ballot
+1.5, clean audit +1, open donation +0.5, purge +3. High legitimacy:
officials expensive, discovery likelier, anti-regime lobbying slower
(factor 1.3 at legitimacy 0 → 0.7 at 100). Regime support and verified
non-profit output prop legitimacy visibly. Arbitrary gov tools cost
legitimacy (§89.5); law-bound Republic procedure costs none.

### 89.9 Non-profits (§11) + church charity arms (§12)
Charter type beside companies: mission instead of industry
(relief-kitchen, orphanage, hospital-fund, veterans-aid,
temple-charity, mutual-aid, scholarship-fund), named director, holds
treasury, cannot distribute profit. Daily mission spend (10% of
treasury, cap 300; surplus above 5000 forced to mission output) is
verified output: raises legitimacy (0.05 per sqrt coin, cap 2/day,
per-government modifier — Collective/Theocracy ×1.4, Fascist ×0.4,
Junta veterans-aid ×1.3 else ×0.6) and bends sympathy toward the host
government. Mission-spend ratio bands: ≥0.7 healthy, ≥0.5 review,
below fraud-suspect; ratio audit discovery (Technocracy/Oligarchy
+0.04) exposes extraction as a named scandal with legitimacy cost;
fraud-suspect exposure revokes the charter. Founding: players
(`/npc nonprofit found <mission> <name...>`, donate via
`/npc nonprofit donate <amount> <name...>`; GUI panel parity), NPC
citizens when suffering share (unpaid citizens) ≥0.3, cap 3 per
faction. Non-profits do not lobby or force referendums; directors as
private officials still can bribe (§89.7) at mission risk. Honour
follows verified output, not parked coin — the laundering vector is
the ratio audit.
Church arms: every held temple (ArgutusFaith, reflective read of
`manager().temples()`) auto-charters "<Religion> Relief" directed by
its priest or a named lay director — backfilled on first 1.5.51 daily
beat, one per temple, exempt from the faction cap. Funding: tithe
slice of host faction treasury (`church-tithe-percent` 0.01/day, cap
100) plus direct donations; church and charity books are separate —
cross-book extraction is exactly what the ratio audit catches. Temple
falls ⇒ arm dissolves, remaining coin to mission output, never the
priest's purse. Dark faiths get the same structure; the audit judges
ratios, not theology.

### 89.10 Config + tests
All defaults live under `influence:` in config.yml (documented inline;
listed in the 1.5.51 checkpoint). No locked numbers changed. Pure math
factored and tested: `CompanyInfluenceMath` (preference, spend caps,
40% aggregate, gov modifiers, power bands, referendum gates,
legitimacy factor), `BribeMath` (catalogue, susceptibility, pricing,
accept/report/discovery, scandal cost), `NonprofitMath` (missions,
ratio bands, surplus, output legitimacy, gov flavour, fraud
discovery). Institutions (design §§13–21: press, unions/guilds,
parties, courts, insurance, universities, shareholders/takeovers,
tariffs/embargoes, whistleblowers) are 1.5.52+ waves, checkpointed
separately — not in this build.

## 90. Institutions wave 1 (NPCs 1.5.53 / 1.5.53-hybrid1, 2026-12-10 — Tyler: "start it all")

Design §§13–15. Pure math: `PressMath`, `UnionGuildMath`, `PartyMath`
(tested). Books (additive, TownStore): `press-outlets`,
`political-parties`; §57 union locals gain leader/wage-floor/
endorsement/quality-mark/underground/lockout fields. Daily beat
`institutionsDaily` runs inside the §89 beat. Editors, union leaders
and party leaders are private officials in `/bribe officials` (§9
rails; new favours `press-burial`, `union-stand-down`,
`party-endorsement`). Politics panel (`influenceLines`) carries press,
union and party lines. GUI + text parity: `/npc press|party` +
BribeHub Press/Parties panels; `/union leaders|bargain|endorse|
lockout|guild-entry` + UnionHub leader lore/bargain button.

### 90.1 Press (§13)
Outlets are organizations: company/state/church/underground/party/
workers, named editor, owner, reach, credibility, treasury. Native
organs charter automatically (Fascist/Junta/Monarchy/Feudal/
Technocracy/Warband gazette, Collective workers' paper, Theocracy
approved bulletin), a church bulletin per church charity arm, a
company paper for companies over `press-company-paper-threshold`
(barred-involvement Republics refuse company papers — §8 applies),
underground pamphlets where censorship is active (Fascist/Junta/
Theocracy) or always under Anarchist pamphlet wars. Amplification:
reach × credibility scales scandal legitimacy cost, lobbying/support
sympathy + legitimacy, relief legitimacy, and censorship/ban costs;
independent weight boosts to `press-max-boost`, a rival-owned paper
counts `press-rival-factor`× ("hits twice"), the subject's own paper
buries (factor shrinks, burial counter rises — espionage DOCUMENTS
reports prove burials and cut credibility). Censorship by type:
Republic cannot censor, Anarchist cannot, Fascist/Junta censor all
but the state gazette, Theocracy censors underground/party (heresy),
Monarchy/Feudal underground only; censorship costs legitimacy and
raises underground credibility. Oligarchy buys editors instead
(credibility falls). Advertising is a company spend into outlet
treasury with a capped sympathy tick toward the company's preferred
government, editor named. Outlets are buyable by companies (editor
retained); upkeep, reach drift and credibility decay run daily.

### 90.2 Unions & guilds (§14)
Over the §57 locals (premium/dues/strike arithmetic unchanged):
named leaders backfilled from members; weekly wage bargaining tables
a demanded floor % (arrears/membership raise it, contentment lowers
it) — employer accepts when affordable or a strike would cost more,
agreed floor raises the effective premium %; refusal leaves
arrears/strike theater. Coordinated strikes: at
`union-coordinated-strike-share` of a faction's locals striking, the
rest walk out (strike-legal modes only). Endorsement follows
contentment (arrears → challenger, settled → incumbent) with a capped
sympathy tick, change-only. Guilds (GUILD/CHARTERED modes): quality
mark when contented/arrears-free/enough members (contract-preference
flag + entry-fee premium), apprenticeship education growth for
members, craft-monopoly entry fee to the fund. Per-government
treatment table in `UnionGuildMath.treatment` (Collective absorbed,
Junta banned, Fascist syndicate, Republic protected, Oligarchy
bribed, Feudal/Monarchy chartered, Anarchist syndicate-free);
suppressed locals under ban/syndicate organize underground (named
leader, annals). Counterplay: settle/raise wages, bribe the leader
(§9, `union-stand-down`), lockout (production stops, grievance
sympathy to the challenger, timed), relocate/exit existing; government
acts via §89.7 tools + recognition state in the treatment table.

### 90.3 Political parties (§15)
A movement at `party-formation-threshold` sympathy formalizes: named
leader, treasury, platform government, membership from share,
candidate = leader. Initial state by type: BANNED under
Fascist/Junta/Theocracy opposition, ABSORBED under Collective, else
ACTIVE. Player-founded parties (`/npc party found <gov> <name...>`,
cost becomes treasury). Donations player/company, named, honour or
scandal by government/state (banned-party gifts scandal the party).
Daily campaign spend-vs-spend toward the platform, published through
the press factor; parties over `party-paper-threshold` found their
own paper. Ban (Fascist/Junta/Theocracy/Monarchy/Feudal), absorb
(Collective, treasury to pool), buy (company, leader retained,
scandal), split on scandal (splinter party, treasury share by
`PartyMath.splitShare`). Lobbying may target a party
(`/npc influence party <name>`): spend routes to party treasury at a
1.25× sympathy multiplier, leader pockets a susceptibility-scaled
slice (conserved to leader purse/party treasury; exposure rolls add
party scandals). Party power = treasury + members + sympathy (§7
shape).

### 90.4 Folded-in §89 limitations
Espionage bribe-ledger peek: DOCUMENTS reports now name active
bribes in the target faction (payer/CEO → official, favour) and prove
press burials (credibility cost, counter cleared); bribe discovery
gets espionage attention when a foreign agent is resident. Climate
preference now reads live Companies config overrides reflectively
(`ArgutusCompanies` config `climate.<gov>.<key>`: charter-required,
tax-rate, upkeep-subsidy, contract-rate, tribute-per-claim,
claim-cost-factor, faith-premium, crew-amp, seizures-allowed) over
the SPEC defaults. Still open (named, not dropped): six ledger-only
bribe favours (charter/contract-preference/audit-pass/
referendum-timing/rival-investigated/relocate), non-profit
staff/claims, exit sympathy shock, church tithe source. Institutions
§§16–21 remain later waves.

### 90.5 Config + tests
All defaults under `institutions:` in config.yml (documented inline;
listed in the 1.5.53 checkpoint). No locked numbers changed.

## 91. Institutions wave 2 (NPCs 1.5.54 / 1.5.54-hybrid1, 2026-12-10 — Tyler: "start it all")

Design §§16–18. Pure math: `CourtMath`, `InsuranceMath`,
`UniversityMath` (tested). Books (additive, TownStore): `court-judges`,
`court-cases`, `insurance-mutuals`, `insurance-policies`,
`universities`. Daily beats `courtsDaily`/`insuranceDaily`/
`universitiesDaily` run inside `institutionsDaily`. Judges, mutual
directors and rectors are private officials in `/bribe officials`
(§9 rails; new favours `court-ruling` 700, `insurance-claim` 500,
`admissions` 450, `grades` 350 — asking price scales with legitimacy
via `BribeMath`). Politics panel (`influenceLines`) carries court,
insurance and university lines. GUI + text parity: `/npc
court|insurance|university` + BribeHub Courts/Insurance/Universities
panels. Reflective cross-plugin hooks only (Justice offense records);
no hard dependencies.

### 91.1 Courts and judges (§16)
A named judge takes the bench per faction at `court-min-citizens`,
flavour by government: Republic independent court (credibility 0.8,
judicial independence — removal refused at legitimacy cost 4),
Fascist/Junta regime court (fast, predictable, credibility 0.3),
Monarchy royal justice, Feudal lord's court, Theocracy temple court,
Collective people's tribunal, Technocracy evidence tribunal
(evidence weighted hardest), Oligarchy market court, Warband/
Anarchist arbitration. Cases file from bribery exposure, non-profit
and insurance fraud audits, caught theft/smuggling (crime log),
contract disputes (unpaid workers), antitrust (company power band ≥
`court-antitrust-power-band`), rival-investigated bribes, and player
filing (`/npc court file <company>`). Hearing delay by type (regime
1 day, Republic/Technocracy 3). Verdict: evidence spine, regime bias,
precedent — a closed case binds similar kinds for
`court-precedent-days` (90, a season) — and a bribed judge
(`court-ruling` favour) collapses the payer's case. Guilty fines
(kind-scaled, cap `court-fine-cap`) move defendant company/citizen →
faction treasury; Justice offense record filed reflectively;
legitimacy by bench credibility (regime guilty verdicts cost).
Appeals where the type allows (Republic/Technocracy/Collective/
Monarchy/Oligarchy/Theocracy; fee `court-appeal-fee`, flip chance by
type/credibility, fine refunded on reversal); Fascist/Junta/Feudal/
Warband/Anarchist: the word stands. Leader `remove-judge` works only
where the type allows, at legitimacy cost.

### 91.2 Insurance mutuals (§17)
Non-profit charter variant (§11): no distribution, mission = claims
paid, staff wages are overhead, ratio audit + director-extraction
fraud rails (discovery sharpened by university audit quality §91.3,
espionage attention), fraud scandal files a court case. A mutual
auto-charters per faction at `insurance-min-citizens`, kind by type
(Fascist state insurer, Collective universal pool, Anarchist mutual
aid, Junta war-risk, Theocracy temple, Oligarchy market), named
director + staff. Policies: hosted companies auto-enroll above
`insurance-enroll-threshold`, citizens enroll, players
`enroll-company|enroll|donate|claim|found`. Premiums daily,
risk-priced: scandals, seizure-risk, lobbying spend and coup
exposure all price in (`InsuranceMath.companyRisk`) — insured
companies take bigger risks and pay for them. Payouts on death, war
(civil war), disaster (plague), company collapse, and wage arrears
(workers paid from the claim, unpaid days cleared). Solvency pure
math: expected daily claims vs reserve ratio over
`insurance-reserve-season-days`; payout is full, backstopped
(government share by type — Fascist/Collective 1.0, Republic/
Technocracy 0.5 reserve regulation, Anarchist 0), or partial with
insolvency scandal + legitimacy cost; coin is conserved, never
minted. `insurance-claim` bribe makes the director approve the
payer's claim at once.

### 91.3 Universities (§18)
Auto-charter per faction at `university-min-citizens`, kind by type
(Technocracy technocratic institute — its power base, funded 2×;
Theocracy seminary; Fascist state academy, loyalty curriculum;
Republic independent university; Oligarchy endowed university;
Collective workers' education; Junta officer academy; Monarchy/
Feudal royal college; Warband/Anarchist free school). Named rector +
faculty; enrolled citizens are students, daily education gain on the
existing 0..100 rail (efficiency through the education rate bonus).
Funding: tuition from student purses, state grant by type, donations,
endowed chairs (`endow <amt> <gov>` — donor named, leaning shifts at
`university-endowment-threshold`). Research output (students ×
faculty quality × treasury) lends audit quality to non-profit/
insurance fraud discovery and a press-credibility tick to faction
outlets. Ideology incubation drifts sympathy toward the faculty
leaning (capped). Campus unrest (students + suffering + leaning at
odds with the regime; Fascist/Junta suppress visible unrest) swells
an active party's membership or drifts sympathy — movement fuel for
§15. Admissions/grades bribes (§9): rector admits the payer's
workers or inflates their education. Player founding costs
`university-found-cost` (becomes treasury).

### 91.4 Folded-in limitations
- Six ledger-only bribe favours now act directly: `charter`
  (charter-until; cap exemption in influence spend + subsidized flag),
  `contract-preference` (contract-pref-until; preferred contract
  selection + completion bonus), `audit-pass` (audit-pass-until read
  and consumed by the gov audit tool), `referendum-timing`
  (referendum cooldown cleared), `rival-investigated` (rival
  seizure-risk + fraud court case), `relocate` (relocate-requested
  read by the NPC-company relocation rail).
- Non-profit staff/claims modeled: named staff, staff wages overhead,
  mission spend pays named claimants (unpaid citizens), claims
  counted — generic non-profits and insurance mutuals alike.
- Guild quality mark read by contract pricing: NPC-mediated contract
  completion bonus (`contract-quality-bonus`, host treasury →
  company, conserved) plus preferred selection; contract-preference
  adds `contract-preference-bonus`. Companies' own board price has
  no reflective quality/pricing seam (checked) — the NPCs-side
  pricing read is what stands.
- Party-candidate ballot line: ELECTION ballots list active party
  candidates (`<candidate> (<party>)`) with citizen blocs by platform
  sympathy; a winning candidate is named leader, party membership
  boosted, sympathy drifts to platform.
- Still open (named, not dropped): exit sympathy shock; church tithe
  source (host faction treasury). Institutions §§19–21 (shareholders,
  tariffs, whistleblowers) remain later waves.

### 91.5 Config + tests
All defaults under `institutions:` in config.yml (documented inline;
listed in the 1.5.54 checkpoint). No locked numbers changed.

## 92. Institutions wave 3 — FINAL (NPCs 1.5.55 / 1.5.55-hybrid1, 2026-12-10 — Tyler: "start it all")

Design §§19–21, closing §§13–21. Pure math: `ShareholderMath`,
`TariffMath`, `WhistleblowerMath` (tested). Books (additive, TownStore):
`shareholder-votes`, `tariff-policies`, `whistleblowers`. Daily beats
`shareholdersDaily`/`tariffsDaily`/`whistleblowersDaily` run inside
`institutionsDaily`. Customs inspectors and large NPC investors are
private officials in `/bribe officials` (§9 rails; new favours
`shareholder-vote` 650, `tariff-exemption` 600, `silence-whistleblower`
800). Politics panel (`influenceLines`) carries shareholder, tariff and
whistleblower lines. GUI + text parity: `/npc shares|tariff|whistle` +
BribeHub Shareholders/Tariffs/Whistleblowers panels. Reflective
cross-plugin hooks only; shareholder acts use the Companies 1.3.21
governance seam (Companies SPEC §23) resolved separately — a pre-1.3.21
Companies jar keeps citizen investing and reads holdings, acts refuse.

### 92.1 Shareholder power (§19)
Shares already existed (Companies §19 market); governance activates.
Holdings/outstanding/payout read reflectively from the registry
(freshListing). Shareholder votes (`ceo-removal`, `merger`, `charter`,
`dividend`) weigh free shares: quorum `shareholder-quorum-share` of
outstanding, passage needs majority of cast plus a kind threshold of
outstanding (merger/charter half, CEO-removal/dividend quarter).
Proposal thresholds by stake (merger 20%, CEO-removal/charter 10%,
dividend 5%). NPC holders vote their interest daily (scandal-driven CEO
removal, citizen dividend hunger, anti-raider charter); a paid
`shareholder-vote` bribe votes yes. Player holders vote/propose via
`/npc shares` personally or through their company. Player companies are
fully exposed — same rails, no privilege. Outcomes act through
Companies §23: CEO removal installs the appointee
(`governanceInstallCeo`, old CEO to employees), merger parents the
target to the acquirer (subsidiary keeps claims/crew,
`shareholder-merger-treasury-share` of treasury moves), charter adopts
the poison-pill clause where law allows (Republic/Oligarchy/Monarchy/
Feudal/Technocracy/Theocracy; not Collective/Fascist/Junta/Warband/
Anarchist), dividend sets the payout ratio. Hostile takeover: a rich
NPC company (named CEO, treasury over
`shareholder-raid-treasury-threshold`) accumulates toward control
through `companyBuy` at a government pace (Oligarchy raiders' market
fastest, Republic disclosure slowest); players raid with
`/npc shares raid`. Republic/Technocracy disclosure announces stake-band
crossings (5/10/25/50%) with a legitimacy tick for working law. An
adopted poison pill triggers at 20% raider stake: pool shares issue
pro-rata ex-raider (`poisonPillDilute`, dilution not confiscation,
cooldown-gated). Control reached installs the acquirer's CEO and
parents the target — named hostile takeover in annals. Collective
private-stake cap (25%) binds in Companies `coreBuy` for every private
buyer. Fascist golden share: the state `factionBuy`s into strategic
listed firms (miner/banking/hunter); the holding vetoes private control
exercise and non-approved CEO installation in Companies. Dividend vs
reinvestment: large holders (stake ≥ `shareholder-large-holder-share`)
press the payout ratio daily toward trait preference (MISER cash out,
ZEALOT reinvest), capped move, named in annals; large citizen investors
are private officials (§9).

### 92.2 Tariffs and embargoes (§20)
Faction trade policy as a government tool (§7 extension). Per-faction
policy book: headline rate, ally preferential rate, embargoed
industries/origins, exemptions, revenue total, named customs inspector
(private official). Default rates and law bands by type (Warband
tribute, Feudal tolls — the primitive forms; Anarchist none). Republic
and Collective set the headline rate by BALLOT inside the law band
(leader proposes, citizens decide, cooldown); other types decree.
Oligarchy (and Monarchy/Feudal/Warband/Fascist/Junta) sells exemptions
priced on rate × treasury × season; a Republic may not — equal law, or
bribe the inspector (`tariff-exemption` favour waves goods through).
Applied where coin actually moves: NPC-mediated contract completions in
the host faction pay the tariff slice company → faction treasury
(conserved; domestic firms pay nothing; ally origin pays the ally rate
via Factions relation), plus a capped daily levy proxy on foreign
player firms hosted in the faction. Embargoed or heavily tariffed
firms smuggle: attempt chance rises with the rate avoided, the named
inspector's diligence catches (a bribed inspector waves through);
caught = fine to faction treasury, `SMUGGLE|caught` crime log, Justice
smuggling offense, court case. Companies respond: price pain costs
legitimacy press-amplified, parties campaign on it (sympathy to
platform), and at `tariff-exit-threshold` hosted NPC firms prepare to
relocate — exit as pressure (§92.4). Leader acts
`/npc tariff set|ally-set|propose|embargo-industry|embargo-faction|lift-embargo`,
firms `/npc tariff exempt`.

### 92.3 Whistleblowers (§21)
A named citizen with evidence spawns from real rails: active bribes
(corruption), non-profit fraud scandals (fraud), capped daily pending
per faction. Evidence quality by kind/documentation/audit quality
scales the scandal. Choices resolve after `whistle-resolve-days` (or
sooner by player act `/npc whistle publish|report|silence|protect`):
publish via press (scandal legitimacy cost × press factor, company
scandals/seizure-risk, Justice offense, court case), report to
court/government (case filed; Republic protection law and Collective
hero honour gain legitimacy, Theocracy confessor seal withholds the
name, Fascist/Junta report embarrasses the regime), sell silence
(culprit company pays the whistleblower's purse; extortion Justice
record; sold silence leaks on discovery rolls into a worse publish), or
be silenced (bribe/exile/disappeared by type — Fascist/Junta traitor,
Oligarchy price on their head, Warband oath-breaker; Republic/
Collective protection makes it rare, leader `protect` quarters it).
A `silence-whistleblower` bribe on the culprit's book buys the quiet.
False whistleblowers (`whistle-false-share`) collapse on publish/report
into a defamation court case against them and legitimacy restored.

### 92.4 Folded-in limitations
- Exit sympathy shock CLOSED: NPC-company relocation (existing rail,
  incl. tariff-driven exit) posts the named annals line and a one-time
  press-amplified sympathy shock toward the company's preferred
  government in the abandoned faction, legitimacy cost — "citizens ask
  why" (§5 exit as pressure).
- Church tithe source CHECKED, still open: ArgutusFaith exposes no
  temple income book (offerings deposit straight into the host faction
  treasury; `temples()` carries no income/treasury field), so the §89.12
  tithe slice still draws the host faction treasury. Closing it needs a
  Faith-side temple income ledger — a different plugin's wave, named
  here, not silently dropped.
- Guild quality mark in Companies' own board pricing: unchanged from
  §91.4 (no reflective seam; NPCs-side completion bonus stands).

### 92.5 Config + tests
All defaults under `institutions:` in config.yml (documented inline;
listed in the 1.5.55 checkpoint). Companies 1.3.21 adds three
`stock-market.governance.*` defaults. No locked numbers changed.
