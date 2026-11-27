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
- **Q13.** Player speed on faction roads (§20): the draft is NPC-only
  efficiency, player effect config-gated **OFF**. Should a small player
  speed effect on your own faction's roads ever be turned on?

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
  around existing structures.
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
