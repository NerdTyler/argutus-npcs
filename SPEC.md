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
   director cycle, player-first contract window, debt/wind-down flow.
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
3. **ACCEPT_CONTRACT** — only contracts whose **player-first window**
   (`npc-companies.player-first-window-hours: 12`) expired unclaimed.
   An NPC company never takes work a player wanted.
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

### 18.4 Player supremacy (structural, not a promise)
- NPC companies **bid worse than players** by config
  (`bid-discount-percent: 15`): on any contested contract, a player
  bid wins on price math alone.
- Caps: 1 per faction per industry, ~6 server-wide (config).
- **A player founding a company in the same industry + territory**
  starts a countdown (`rival-wind-down-days: 7`): when it expires the
  NPC company winds down or becomes **buyable at a discount** — the
  coded director returns WIND_DOWN the moment the countdown flag is
  set. NPCs never fight a player for a market.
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
   then to **everyone** when the window lapses. NPC companies sit
   behind their own additional player-first window (§18.3) and the
   §21.3 fallback window, in that order: players, then player
   companies, then NPCs.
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
autonomous NPC companies (founding when Town-tier + unserved industry
+ approval rule + treasury loan all hold; daily director; contracts
behind the 12h player-first window; rival wind-down; relocation),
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
Player-completed; NPC companies may take them only behind the
player-first window. Cap: 1 active request per citizen, reward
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
   escrowed max budget. Companies bid (player-first window, then NPC
   companies). Ownership terms stated up front: **requester-owned**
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
Founded with treasury loans under Companies law (player-first
contract windows respected; state-enterprise climate per §18.6),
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
