# NPCs 1.5.50 / Companies 1.3.20 — build notes (2026-12-10)

Order: Tyler — "Rip out all player supremacy and restore Zephyr" +
"start naming the ceos and stuff so people can see names for rivals".

Suites (surefire): NPCs 1254/1254 vanilla + 1254/1254 hybrid;
Companies 306/306 vanilla + 306/306 hybrid. Zero failures/errors/skips.
Trees byte-identical except plugin.yml version line (both plugins).

Jars + hashes: SHA256SUMS.txt in this directory.
Vanilla deployed 2026-12-10 10:38 EST (0 players in deploy chain;
Done 10:39:02; SEVERE 0; ArgutusNpcs 1.5.50 + ArgutusCompanies
1.3.20 in plugin list). Old jars: ArgutusNpcs.jar.bak-pre1550,
ArgutusCompanies.jar.bak-pre1320; config.yml.bak-pre1550 +
town.yml.bak-pre1550 beside live files; supremacy config keys removed
live; town.yml Zephyr book stamped name/ceo-name.
Hybrid NOT deployed: nerdtyler online at every check — jars staged
at ThinkPad /tmp (hash-verified), deploy on next empty window
(back up jars/config, remove 3 config keys while stopped, chown
1000:1000 chmod 644, fresh count in restart chain).

Zephyr re-charter: mechanic live on vanilla; did NOT fire at boot
late-connect. Gates: gov fascist (auto-approve ✓), treasury 4102 ≥
1000 loan ✓, capital AI on ✓, CEO record QUIT/unpaid 3 (revivable),
CEO not in Companies store ✓. Blocker: tier cache — recalcTier
counts housed CITIZEN-kind only (2 → NONE), while the daily cycle
counts housed+fed+paid faction records (14 housed ACTIVE). The
daily 04:00 beat recomputes tier then calls checkNpcCompanies, so
re-charter fires then if ≥10 qualify fed+paid. Book still
WOUND_DOWN + rivalSince as of deploy verification.
