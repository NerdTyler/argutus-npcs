# ArgutusNPCs 1.5.47 (§85 + §86) — roster owner line + grouped ordering, the Company Staff window

Built on `gord/industry-sites` @ 3e2a08c (NPCs 1.5.46). SPEC §85, §86.
Suites: **1220/1220 green in BOTH trees** (1.5.46's 1211 + 9 new:
RosterOwnerMathTest 9). House recipe (Maven 3.9.11 offline `-o`, MAVEN_OPTS
with IPv4 + user.home; JDK 25 vanilla / JDK 21 hybrid). The two source trees
remain byte-identical except plugin.yml's version line (verified by
`diff -rq` after the mirror). Jars carry plugin.yml 1.5.47 / 1.5.47-hybrid1
(verified post-build, inside the jars). No push, no deploy, no live-server
contact.

Both items built as specified. Nothing was stopped as unbuildable.

## §85 — roster owner line + grouped ordering (Tyler's tapped choice)

- New pure class `logic/RosterOwnerMath`: `bandOf` (PLAYER 0, COMPANY 1,
  FACTION 2, BAND/null 3), `grouped` (a copy stable-sorted by band alone —
  input order survives within a band, the input list is never mutated),
  `ownerLine(type, resolvedName)` (PLAYER → `§aYours personally`; COMPANY →
  `§6Company: <name>` / fallback `§6Company employee`; FACTION →
  `§bFaction: <name>` / fallback `§bFaction citizen`; BAND → `§7BAND`;
  null type → `§7UNKNOWN` — the line renders on every row, hook or no hook).
- `NpcManager.ownerDisplayName(record)` (NEW seam): the company name via
  CompaniesHook.byId or the faction name via FactionsHook.byId when the
  owning hook resolves it, else null; malformed owner ids and hook failures
  degrade to null, i.e. to the class line.
- `NpcHub.openList` (My Workers / Citizens): lore is built by a NEW shared
  helper `rosterLore(p, r, staff)` (extracted so the two roster doors can
  never drift); the owner line lands after the wage/purse lines and before
  the §66 injury line. Rows are grouped via `RosterOwnerMath.grouped`
  BEFORE `paginate` — pages cut the grouped list.
- `/npc list` (text twin): iterates the same grouped `visibleTo` roster;
  the owner segment gains the resolved name (`owner COMPANY MecCorp`,
  `owner FACTION Argutus`); PLAYER/BAND print the bare type as before.

## §86 — the Company Staff window

- `NpcManager.playerCompaniesCeoOf(player)` (NEW seam): EVERY
  player-founded company the viewer personally CEOs — the §76 exclusions
  from `playerCompanyCeoOf` (NPC-company book, state companies) applied
  over `CompaniesHook.allCompanies()`, so a CEO of several is seen whole.
  Empty when the hook is down or the viewer CEOs nothing.
- Hub door: slot 48, NAME_TAG, `§eCompany Staff`, rendered ONLY when
  `playerCompaniesCeoOf` is non-empty. (Material seam: `Material.BRIEFCASE`
  exists in neither Paper API — verified absent from the 1.21.1 and 26.3
  API jars — so the brief's fallback NAME_TAG is used.)
- `NpcHub.openCompanyStaff` (public; the command twin calls it): membership
  is `RosterOwnerMath.isStaff` (COMPANY-owned AND owner id ∈ the viewer's
  company ids) over all records, DEAD/QUIT excluded; rows group by company
  (hook order between firms, stable roster order within). Row lore is the
  shared `rosterLore(..., staff=true)`: standard lines + the §85 owner line
  (naming the firm) + `RosterOwnerMath.zoneLine(zoneRef)` (`§7Zone: set —
  near x,y,z` on a decodable ref, else `§7Zone: not set (works at anchor)`)
  + `RosterOwnerMath.workLine(role, state)` (`§7Work: <ROLE> · <STATE>`).
  Pagination reuses the hub machinery under its own `company-staff` key
  (reopenPage case added); row clicks resolve by ClickIdentity in the
  existing roster click branch (title match extended) and open the EXISTING
  `openNpcDetail` unchanged — bed/zone/chest/recall/employ-release all live
  there already. Empty roster explains itself, the §67 S-10 pattern.
- `/npc company staff`: refuses a non-CEO cleanly in chat (never an empty
  window); opens the window for a CEO. Tab completion and the /npc help +
  company usage lines name it.

## Tests

`RosterOwnerMathTest` (9, both trees): band ranks incl. null; interleaved
input groups into bands; stability within a band + input unmutated; empty
and null-typed rows; owner lines for all four classes WITH names; class
fallbacks on null/blank names and null type; staff membership = exactly the
viewer's companies' employees (other CEO's company, faction, household,
BAND, null facts all refuse); zone line both branches (malformed refs read
as unset); work line shape. The panel-hidden-for-non-CEOs fact is the
render gate itself — the button and the command refusal read the same
`playerCompaniesCeoOf` lookup the membership uses.
