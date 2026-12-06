# Annexation — design (Tyler ordered 2026-11-29 10:41 EST: "Build annexation after naming")

Status: DESIGN LOCKED by Gord, dispatch fires the moment the §48 naming build
(1.5.13) reports back — same trees, builders must not run concurrently.
Target: NPCs 1.5.14 / 1.5.14-hybrid1, SPEC §49. NPCs plugin only; Factions
read via the existing hook (claim ownership), no Factions changes.

## Why
Rename (§48) follows ownership, but no code path transfers a Town record
between factions (factionId is set only at creation). War/overclaim in
Factions moves land claims; the town — citizens, chests, Director book,
mayor — stays with its founding faction. Annexation closes that gap:
conquer the ground, take the city, then rename it (§48).

## Rules (Gord's calls; Tyler can veto any before dispatch)
1. COMMAND: `/town annex <town>` — leader-only, two-step confirm (same
   pending pattern as found/rename/dissolve). Resolves the town globally
   by name (townAnywhere), refuses own-faction towns.
2. GATE: the annexer's faction must own the town's CENTER claim, checked
   live via FactionsHook at command time (both steps). Owning the ground
   is the title deed — how you got it (war, overclaim) is Factions' law.
3. CAP: the annexed town counts toward the annexer's town cap; at cap =
   refusal, same message family as founding. No charter/occupation fee —
   the war was the price.
4. CAPITAL RULE: a LIVING faction's capital is NOT annexable (the capital
   record's id IS its faction id — the invariant stays bulletproof).
   A capital becomes annexable only when its faction no longer exists in
   Factions (dead faction = free city). On capital annexation the record
   gets a NEW town id, capital=false, and its citizens' townId references
   are remapped to the new id.
5. TRANSFER SET (all of it moves, atomically, then both sides save):
   - Town record: factionId → annexer, capital=false, name KEPT (rename
     afterwards is the annexer's §48 right), tier/center/chest refs/build
     plot/mandate cap/Faction-AI flag all travel unchanged.
   - Citizens assigned to the town: records move to the annexer's citizen
     collection; jobs/purses/home-town assignments travel (townId remap
     only in the capital case, rule 4).
   - MAYOR SEAT: vacated on annexation (mayorKind reset, seat vacant) —
     a foreign mayor does not keep office under new rule; the annexer's
     government rules refill the seat through the normal §36 paths.
   - Exploration: refuse while the town has a party currently OUT
     (origin or destination), message says why — no stranded parties.
6. LOGGING: TOWN_ANNEXED in the annexer's Director book, TOWN_LOST in the
   victim's book when the victim faction still exists (non-capital case),
   plus a FACTION_EVENT post (bridge-safe event family, like TOWN_FOUNDED).
7. DIRECTOR (amended by Tyler 2026-11-29 10:44 EST: "Faction director can
   annex — only with human permission if one is present"): the Director
   MAY annex, evaluated in its decision passes for any town meeting all
   gates above, under this permission split:
   - PURE NPC FACTION (no human player members): the Director annexes
     autonomously when the gates hold. NPC factions can genuinely conquer
     and absorb towns, same as they found and grow them.
   - FACTION WITH ANY HUMAN MEMBER: the Director never executes alone —
     it files an ANNEX PROPOSAL (project-proposal pattern: Director
     briefing + hub) and the human leader approves or lets it sit.
     Approval re-checks every gate at execution time. A proposal never
     auto-executes because humans are offline — "present" means the
     faction HAS humans, not that one is online right now.
   Player leaders can always annex directly via the command (rule 1)
   without any proposal. NPC-founded towns of dead factions are
   annexable like any other.
8. OUT OF SCOPE v1: satisfaction/morale shock for transferred citizens,
   partial-town seizure (claims % thresholds), tribute/occupation income,
   Factions-side war changes.

## Build shape (mirror §48 patterns)
- logic/AnnexMath.java (pure): eligibility from a facts record —
  ALREADY_OWN / NOT_LEADER handled at command layer; facts: centerOwned,
  targetIsCapital, victimFactionAlive, atCap, partyOut → verdict enum with
  exact refusal strings at the command layer.
- TownManager.annexTown(...): the transfer, unit-tested where the seams
  allow; TownCommand `annex` case + help + tab completion.
- Tests: AnnexMath full matrix, capital-remap, mayor vacating, cap refusal.
- SPEC §49 in the established style; staged-names-style dir staged-annex/;
  build+test+stage only, deploy behind the fresh player-count gate.
