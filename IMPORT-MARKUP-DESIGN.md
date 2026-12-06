# §50 amendment — import markup removed for player factions

**Tyler's order, main chat, 2026-11-29 15:10 EST:** "there is a markup?
why? remove it for player factions."

**Status: CANCELLED — reversed by Tyler, main chat, 2026-11-29 15:11
EST: "well, put it back then nvm."** Never built. §50 stands exactly as
originally designed for everyone, player factions included:
max(1.5× market, contract unit price). This file remains only as the
episode record; the ruling is also recorded in SPEC §50. Do not build
from this brief.

## The amendment

- **Player factions:** the §50 deadline import loses its markup. The
  Director imports the unfilled remainder after the 2-full-day contract
  window at **1.0× the Divinity market price** — the
  `max(1.5× market, contract unit price)` formula no longer applies to
  them. The price basis is the same MarketPriceHook live price; the
  fallback chain (live → daily snapshot shadow → flat 2.0) is unchanged.
- **NPC factions:** unchanged — `max(1.5× market, contract unit price)`
  stands.
- Everything else in §50 stays exactly as shipped: build materials only,
  contracts keep their 2 full days of priority first, treasury-paid,
  money burned, budget caps + reserve floor bind, goods land in the
  material chest, the contract is cancelled on import.

## Tyler's trade, recorded as his ruling

At 1.0×, a player-faction treasury is price-indifferent between a
contract filling and an import — the money burns either way from its
perspective. Producers (companies/players selling into the contract)
keep their 2-day head start, but lose their price edge. That is the
trade he chose, knowingly.

## Implementation notes

- The player/NPC split follows the existing Director bookkeeping:
  player factions carry a DirectorEntry; pure-NPC factions do not.
  The import price function takes the faction kind and picks the rate.
- **GUI/text parity:** any surface quoting import or priced-shortfall
  figures (the Town Needs priced-shortfall lines in particular) must
  use the faction's actual rate — a player faction's needs report
  prices shortfalls at 1.0×, an NPC faction's at its 1.5× formula.
- Tests: player-faction import at exactly market; NPC-faction import
  unchanged at the old formula; fallback-chain pricing consistent for
  both; needs-report figures match the faction's rate.
- SPEC: amend §50 with this ruling quoted, dated 2026-11-29 15:10 EST.
