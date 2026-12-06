# §64 Village founding — builder brief (Tyler order, main chat, 2026-11-29 14:36 EST)

Tyler's words: "Allow npc factions to start from villager villages."
Version: NPCs **1.5.22**, built after §63 tourism (1.5.21) stages — one tree,
one builder at a time. A new NPC faction doesn't have to be born on raw dirt:
when the formation process finds a villager village, it may found its capital
there and start from what the village already is.

## Formation
- Extend the formation survey (§ "formation survey", 1.5.7: deterministic
  spiral survey to 2,000 blocks, persisted cursor, daily generation budget).
  A located village (beds / workstations / bell / house structures) is a
  VALID founding site and PREFERRED over raw terrain within the survey's
  existing rails — same determinism, same budget, same cursor. No second
  search system.
- Ownership is respected exactly as for any founding: a village whose
  footprint intersects another faction's claims is blocked. Footprint claims
  go through the normal claim rails (live tier prices, daily/action caps);
  name in SPEC how the founding-claim-free rule applies to the footprint's
  first chunk and how the rest price.

## The head start (real, but honestly mapped)
- Village beds count as the town's standing housing stock from day one: a
  persisted village-stock record at founding (bed count, house count) feeds
  bed capacity, so the §62 bootstrap and recruitment start PAST the no-beds
  bottleneck — beds > citizens means arrivals can land immediately.
- Bed assignment (§62 directorAssignBeds) may assign village beds as a
  citizen's bedRef.
- Village houses are NOT §52 project units: no block map, no appraisal bill —
  so they are not sellable property and not §60-maintained (same named
  exclusion as player-designated buildings). If village beds are destroyed,
  capacity drops on the next stock re-scan; re-scan only reads LOADED chunks,
  and unloaded means "keep last count" (§60 honesty: unknown is not damage).

## Vanilla villagers — the named decision
- The village's vanilla villagers REMAIN ordinary villagers. They are not
  converted into plugin citizens, not deleted, not conscripted, not paid.
  Citizens are the plugin's own people (wages, purses, jobs); the town is
  founded AROUND the villagers, and plugin citizens arrive on the normal
  rails. Villager trades/AI stay vanilla. Conversion is the rejected
  alternative — it would smuggle economy and identity decisions into a
  founding rule. State this in SPEC §64 verbatim as a decision, not a gap.

## No conjuring
- Founding consumes the normal formation budget. Treasury, wages, Director,
  land upkeep on the footprint claims: standard rails from day one. The
  only gift is geography — beds and roofs that already exist in the world.
- Village loot chests are untouched and are NOT faction stores unless the
  existing store-designation rails (incl. the capital's auto-chest setting)
  pick one, exactly as they would for any chest.
- Town naming: §48 per-government themed names as usual; the village imposes
  no name. Capital ★ marking as usual.

## Player-facing parity
- Founding at a village is a Director-book / annals event ("founded at the
  village…", with the site named by coordinates/nearest landmark per
  existing event style). Per the interface law, any fact shown on a GUI
  surface ships with text parity and vice versa — no GUI-only facts.

## Tests
Pin: village preferred over raw terrain in survey order; claimed-village
blocked; village bed stock feeds capacity at founding; destroyed-bed rescan
lowers capacity (loaded chunks only); villagers untouched (no citizen
records created for them); footprint claims priced/capped on normal rails.
Baseline at build start = the 1.5.21 test count; all stay green.

---

# §64 AMENDMENT — the village polity substrate (Tyler, main chat, 2026-11-29 14:38 EST)

Tyler's words: "Start all villager villages as a town tier type of some kind
that can be annexed, but not every village is part of a faction but they can
be annexed through money, force, religion, food, etc other things i cant
think of." This amendment is the SUBSTRATE under everything above: founding
at a village becomes one path among several, not the only door.

## Every village is a polity from the start
- When a village is generated/found (the formation survey's rails discover
  it; a village a player walks into registers the same way), it registers
  as an **independent village-tier town**: its own town record, its own
  deterministic seeded name, **no faction allegiance**. Polity tier VILLAGE
  sits outside the population ladder (NONE/HAMLET/TOWN/CITY counts plugin
  citizens; a free village's people are vanilla villagers).
- The §64 village-stock record (beds/houses) hangs off this town record.
  The village also holds a modest **village purse + food store**, seeded at
  registration and refilled slowly by its own farm-surplus exports on the
  §50 rail (capped, abstracted — villagers farm; the surplus is real goods
  priced on the normal rail, not a mint). This purse is what trade and
  buyout vectors honestly move against.
- Most villages on the map are free villages. A village never annexed
  stays free **indefinitely** — no decay into anyone's hands, ever.

## Annexation vectors — every one rides existing rails
A persisted **leaning ledger** on the village record tracks, per faction,
per-vector points. Points only ever come from real flows:

| Vector | Rail | What actually moves |
|---|---|---|
| Money (buyout) | treasury gifts / goods valued at §50 prices into village stock | real money/goods; threshold scales with the village's stock appraisal (§52-style) |
| Food | deliveries into the village food store | real food, sustained — gratitude **decays**, a single dump fades |
| Religion | the faction's state faith holds a registered temple (any tier) inside the village (Faith registry/presence machinery) | a real temple + time; accrues daily while it stands |
| Protection | raid/siege defense events resolved at the village (player kills + citizen guard engagements the war rails already resolve) | real fights won |
| Trade | caravan/market volume with the village purse | real goods, both directions |
| Building | commissioned projects completed in the footprint (§ requests COMMISSION rail) | real materials + labour |
| Kinship | faction citizens resident in the village (bedRef there); children born there count double | real people living there — slowest, smallest |
| Proximity | a faction town within config range | nothing moves — geography only; **capped below the annexation threshold, can never annex alone** |
| Force | war/overclaim machinery: hold the village CENTER claim (§49 gate) + a majority of the footprint for N consecutive days | claims and war costs — see seizure rules |

## Acceptance model
- **Peaceful annexation (the village agrees):** a faction's total leaning
  ≥ the annexation threshold AND strictly leads every rival faction's
  leaning by a config margin. Execution rides the §49 annexation machinery
  with the consent flag set: no unrest, village stock intact, annals record
  a union. Player factions execute via `/town annex` two-step (the command
  shows the village's leaning state first). NPC factions work it through
  Director rails — budgets and mandates bind; factions with human members
  keep §49's proposal/approval rule, pure-NPC factions act autonomously.
- **Forced annexation (seizure):** the force conditions are met regardless
  of leaning. Costs, named: an **unrest period** on the seized village (no
  arrivals/recruitment land there until it lapses; bed assignment still
  works), the annals record a **SEIZURE** (other Directors read the
  faction's annexation history where relation/posture hooks already
  exist), and the seizer's peaceful leaning with that village is zeroed —
  if they ever lose the town, the peaceful road back is closed to them.
- **What an annexed village becomes:** a town of the annexing faction,
  remapped through the §49/§52 annexation machinery — village stock intact
  (beds/houses carry over; tier recomputed on the normal ladder from its
  plugin-citizen population, with the §62 bootstrap seeing the standing
  beds), village purse/stores folding in through existing store
  designation, villagers still villagers (the named decision above stands
  in full).
- **The founding path, reframed:** §64's original case — a NEW faction's
  formation choosing a free village — is a founding union: the faction is
  born there, no leaning required, the village becomes its capital town
  directly. Annexation is the growth path for factions that already exist.
  Both end at the same town record.

## Amendment tests
Pin additionally: village registers factionless on discovery; leaning only
accrues from real flows (each vector's source event, incl. food decay);
proximity alone never reaches threshold; peaceful annexation requires the
lead margin; seizure applies unrest + zeroes the seizer's peaceful leaning;
annexed village keeps stock and villagers; unannexed villages persist
factionless across daily cycles. Baseline = 1.5.21 count, all green.

---

# §64 AMENDMENT 2 — village culture (Tyler, main chat, 2026-11-29 14:41 EST)

Tyler's words: "the city-state village builds their buildings around a
culture type which is determined by past or nearby faction types."

## Every free village carries a culture
A village is not culturally blank. Its culture — a government-type identity —
is determined by influence from two sources, tracked as per-government
**cultureScores** on the village town record:

- **Past (heritage):** factions that previously held, annexed, or heavily
  influenced the village leave their culture behind. While a faction holds
  the village, its government type accrues heritage daily; after the holding
  ends the heritage persists and decays very slowly, and a long holding
  (config days) stamps a **permanent remnant floor** — a village once held
  long by a Theocracy keeps a Theocracy streak forever.
- **Nearby (pressure):** the faction types around the village exert current
  pressure daily, by proximity (the same neighborhood scan as the proximity
  leaning vector, feeding culture instead of leaning). A state-faith temple
  standing in the village adds pressure of its owner's government type; a
  faction dominating the leaning ledger bleeds a small culture contribution.

**Determination:** culture = argmax(heritage + pressure), recomputed at the
daily cycle. **Ties go to heritage** — the past outranks the present.
**Birth state:** a newly registered village with no holder history and no
nearby faction starts culturally **blank** (see the correction below) — it
copies its first culture from the first real influence that reaches it.

## Culture is what the village builds in
Style resolution becomes **per-town**: anything constructed in the village —
commissioned projects through the Building vector, any village-side
construction, its §19 signature landmark — follows its culture's entry in
the EXISTING §19 per-government build-style table (layout, primary material,
road material/width, landmark). No second style system. Ordinary
faction-founded towns carry culture = founder's government, so their
building behavior is unchanged; villages are where culture can differ from
the owner and drift.

## Culture moves slowly, and the conflict rule
Heritage is sticky, pressure is current, and **pressure wins only on
sustained dominance**: the challenger must exceed the incumbent culture's
heritage-inclusive score by a config margin (default 1.5×) and hold that
excess for a config run of consecutive days (default 7) before the culture
flips. A flip never zeroes the old culture's scores — the old culture
becomes heritage. So a determined neighbor turns a village's culture over
weeks of game days, not hours; a long-held village may take a season, and
its remnant never fully washes out. All rates are config keys; culture
changes come from real presence over real time, never from a menu click.

## Annexation doesn't wipe it
Annexation changes allegiance, not culture. The annexed village keeps its
culture as a town of the new faction — the new owner's Director builds
there in the local culture unless and until influence shifts it — and the
new holder's government starts accruing heritage from day one of the
holding. The map keeps the archaeology of who held what, where.

## Amendment 2 tests
Pin: culture determination (heritage vs pressure, tie → heritage); the flip
margin + sustained-days rule (a one-day spike never flips); style lookup
resolving to the town's culture for a village project while a faction town
still resolves to its founder's government; annexation preserving
cultureScores; remnant floor surviving long decay.

## Correction to Amendment 2 — copy and spread, never a centre
(Tyler, main chat, 2026-11-29 14:41 EST: "they copy and spread culture,
they arent a centre of culture.")

- **A village never originates culture.** There is no village-born culture
  type and no seeded native culture — the earlier "deterministic seeded
  pick" birth culture is removed. Every culture a village carries traces
  back to a faction's government type; the village is a vessel, not a
  source. A village with no holder history and no nearby faction is
  culturally **blank**: it has no signature-style identity until it copies
  one, and while blank it builds in vanilla vernacular (see the blank
  building rule below — it does NOT borrow the commissioning faction's
  style).
- **Villages copy** — from past holders (heritage) and nearby factions
  (pressure), per Amendment 2 unchanged.
- **Villages spread what they copied, as a relay:** a village carrying
  culture X contributes **attenuated** pressure of type X to neighboring
  villages' culture scores (config relay factor, weaker than a real faction
  town's pressure — a carrier, not a centre), and exerts no culture
  pressure on faction towns. A faction founded at the village (founding
  union) or annexing it inherits the copied culture as the town's local
  character — still the original faction's government type, wearing the
  village as its carrier, never a new "village culture."
- Influence originates at factions. Villages relay. Any model element that
  treats a village as a culture origin is a bug against this ruling.

Correction tests: a blank village has no culture and builds in the
commissioner's style; relayed pressure from a village is denominated in the
copied government type and weaker than direct faction pressure; no code
path can create a culture score whose origin is the village itself.

---

# §64 ADDITION — the village church (approved by Tyler, main chat, 2026-11-29 14:45 EST: "make it so")

Grounded in the shipped Faith mechanics (FAITH-SPEC §F8 conversion pressure,
§F9 presence condition + contested temples, §F13 pilgrimages) — no parallel
system.

1. **The vanilla church is the village's standing religious site —
   UNCLAIMED at registration.** It belongs to no Argutus faith; it is the
   village's own sacred building and pulpit, registered as a religious site
   on the village's town record (holder = none).
2. **Earning rule — Faith's own yardstick.** The village's presence
   population is its resident **plugin citizens** (bedRef in the village);
   vanilla villagers never convert and never count — with no resident
   citizens, no faith can hold the church (the pulpit waits for a
   congregation). A faith earns the church when its adherent share among
   resident citizens reaches Faith's presence threshold
   (`switching.presence-percent`, default 10 — the §F9 presence condition).
   Adherents arrive only via shipped rails: missionary citizens of
   proselytizing faiths residing/assigned in the village, returning
   pilgrims' household-scale missionary effect (§F13), and §F8 conversion
   pressure (priest + missionary + state pressure × susceptibility)
   converting residents over time.
3. **Once earned,** the church registers in the Faith registry as that
   faith's temple in the village — holy-site status follows §F11.1 as
   written (a faith's first TEMPLE-tier registration becomes a holy site;
   if the village church is that registration, the consequence stands,
   named here rather than special-cased away). Presence accrues from it
   daily, and it drives the **Religion annexation vector** for the
   faction(s) whose **state faith** is the holding faith; a holding faith
   with no state-faith faction drives no vector (still a pilgrimage draw)
   until adopted.
4. **One faith holds it at a time — displacement.** A challenger takes the
   pulpit when it (a) meets presence-percent among resident citizens AND
   (b) **strictly exceeds the incumbent's adherent share** (the incumbency
   advantage). The church then sits **contested** for a rededication
   interval (config, default 2 days — §F9's "rededicated (real builder
   time to convert) or it stays contested") with presence accrual paused
   for both sides; then the challenger holds it. Forced path: a faction
   that seizes the village may rededicate the church by force per §F4
   Warband trophy practice, carrying the seizure's costs.
5. **Pilgrimage draw:** a held church is a minor pilgrimage destination
   under §F13's destination rules for its faith, and adds a scaled-down
   HOLY_SITE draw weight for §63 tourism (village scale, config).
6. **Culture ruling respected:** the church is a building and a pulpit,
   never a culture source — the holding faith supplies the meaning. Its
   architecture stays the village's (vanilla, or copied culture for any
   later project-built religious structure per the style rules). Culture
   pressure from a held church is denominated in the **holding faction's**
   government type — it is the temple the culture amendment already
   described. An unclaimed church exerts nothing and accrues nothing.
7. **Parity:** the `/town annex` leaning display and its text-parity
   surface both show who holds the village church (faith name, plus the
   state-faith faction if any).

Church tests: unclaimed church accrues nothing; earning at the presence
threshold via resident adherents; displacement requires exceeding the
incumbent and the contested interval pauses accrual; the church drives the
religion vector only via a state-faith faction; no culture score ever
originates from the church itself.

---

# §64 ADDITION — the blank building rule (approved by Tyler, main chat, 2026-11-29 14:45 EST)

- **A culturally blank village builds in vanilla vernacular.** Blank
  culture resolves to: extend and repair in the village's existing biome
  palette — the vanilla village style it generated with (plains
  oak/cobble, desert sandstone, taiga spruce, etc.). No §19 layout is
  imposed, and there is **no signature landmark**: landmarks are cultural
  statements, and a blank village has none to make.
- This is deliberately NOT a neutral Argutus style row — do not add a
  "blank" row to the §19 table. Blank means absence of influence, not a
  designed culture.
- The moment the village copies a culture, new builds follow that
  culture's §19 row; the existing vanilla buildings stay standing as the
  layer underneath, never restyled retroactively.
- This rule supersedes the earlier correction draft's fallback
  (commissioning faction's style). Implementation boundary, stated
  honestly: vernacular extension is free-form placement in the biome
  palette without layout/landmark; whatever part of that the build engine
  cannot honestly do gets documented in SPEC §64 as a named limit.

Blank-rule tests: a blank village project resolves to its biome palette
with no landmark and no §19 layout; a village that copies a culture
mid-queue builds its next project in the copied §19 row while its earlier
vanilla buildings remain untouched.

---

# §64 FOLD-IN — the rest of the village buildings (Tyler, main chat, 2026-11-29 14:45 EST)

Tyler's words: "fold in the rest of the building types to fit into the npc
director." The church and the houses are spoken for; this is everything
else a vanilla village generates. **No building is scenery.** At village
registration the village-stock record gains a **building census** by type,
and every type has a defined role on existing rails:

| Building | Role in the Director's world |
|---|---|
| Houses (all sizes) | Housing stock: beds for §62 assignment/recruitment; §63 lodging capacity |
| Church | Faith site (unclaimed → held temple per the church section); pilgrimage + tourism draw; Religion vector engine |
| Smithy | **Working §56 smithing industry site** — registers as the town's smithing industry, staffable by a smith citizen; export source for the village purse; Director never queues a duplicate |
| Farm plots | Food production into the village food store; farmer workplace; counts toward Director food security; free-village refill scales with farm count |
| Animal pens / stables | Livestock: food + leather/wool trickle into stock; animal-handling workplace |
| Shepherd hut | Wool output into stock/exports; shepherd workplace |
| Fisherman hut | Fish into the food store; fisher workplace |
| Butcher | Meat processing — livestock → food-store supply at better yield; butcher workplace; food-industry site |
| Tannery / leatherworker | Leather output + exports; leatherworker workplace |
| Fletcher | Fletching output (arrows) to military stores/exports; fletcher workplace |
| Mason house | Stone/building-material output; mason workplace; feeds village-side vernacular repairs |
| Library | §63 tourism minor draw; institution credit in Director planning; librarian workplace |
| Cartographer house | Exploration credit for the town's survey picture; cartographer workplace; minor tourism draw |
| Meeting point / bell (incl. the well) | **Civic anchor** — the town's planning center: Director planning and the leaning/culture range scans measure from the bell; gather/event anchor |

**The Director plans WITH them.** In an annexed or founded-upon village,
the Director counts what already stands before it builds: standing
buildings satisfy their planning needs (industry, food security,
institution, civic anchor) exactly as if the town had built them — a
village with a smithy doesn't get a duplicate industry project queued
ahead of its real needs, farms present count toward food security, the
bell serves as the town's civic anchor.

**Honest limit, kept:** village buildings are functional roles, not §52
property units — no block maps, no appraisals. The named exceptions that
honestly earn registry-level status: the **church** (Faith registry), the
**smithy** (industry registration), the **bell** (civic anchor).

**Free villages:** the purse/food refill is computed from the actual
census — a village with farms and a smithy refills faster than three
houses and a well. The census also shapes **courtship**: leaning accrual
gets a needs modifier (config multiplier) — vectors supplying what the
village lacks accrue faster. A farmless village is more food-courted; a
smithless village values building and trade more. What a free village HAS
determines what it can be courted with and what it needs.

Culture/blank style rules apply to any Director-built equivalents in the
village, per the sections already folded in.

Building tests: census recorded at registration; standing smithy blocks a
duplicate industry queue; farms count into food security; refill rate
scales with census; needs modifier accelerates the lacking vector only.
