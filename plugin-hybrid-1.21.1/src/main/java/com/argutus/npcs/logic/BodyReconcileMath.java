package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Identity reconciliation (SPEC §51.10, NPCs 1.5.45 — the
 * duplicate-body / orphan-zombie fix). Pure verdicts; NpcManager
 * gathers the loaded bodies and executes the plan.
 *
 * THE BUG (two town brawls, 2026-12-06): one record could hold
 * TWO bodies at once. The manager's entity map is a LOADED-entity
 * index — it only ever contains bodies that are loaded right now
 * and linked (spawned by the manager, or adopted from their PDC
 * stamp on chunk load). The spawn guard and the chunk-load
 * respawn pass nevertheless treated "no map entry" as "no body
 * exists": a record whose body stood in an UNLOADED chunk away
 * from its anchor got a second body minted when the anchor chunk
 * loaded. The map then happily held both, each body died and
 * turned independently (double memorials — 1.5.39 stopped the
 * double SETTLEMENT, not the double body), and a body that had
 * turned into a zombie villager before §77 (1.5.38) was an
 * orphan: the transform had given it a NEW entity UUID, its
 * linkage was whatever survived, and §77's checks — keyed to the
 * entity map and the PDC stamp — could not see a zombie whose
 * only remaining identity was its custom NAME.
 *
 * THE VERDICTS. Identity is judged on three roads: the entity
 * map / PDC stamp / stored entity ref (the UUID roads), and the
 * display name (the name road — the plugin's own format,
 * "&lt;Name&gt;[ &lt;title&gt;] — &lt;Role&gt;…", colour-stripped;
 * the separator is required, so a plain name-tagged vanilla mob
 * is never claimed). Given every loaded body carrying one
 * record's identity, in preference order (UUID-linked bodies
 * first, villagers before zombies, then UUID order — the
 * manager sorts), the plan is:
 *
 *   - A villager survives: the FIRST villager in preference
 *     order is the record's one body. Every other body is
 *     removed — extra villagers as DUPLICATE, zombie villagers
 *     as ORPHAN_ZOMBIE. Removals are silent by construction in
 *     the manager (Entity.remove() fires no death pipeline: no
 *     memorial, no estate waterfall, no drops, no died line).
 *   - Zombie-only: no villager to keep. (§83, 1.5.46 — this
 *     verdict REPLACES 1.5.45's auto-cure.) The FIRST zombie in
 *     preference order STANDS as the record's one body: the
 *     plan's survivor is the zombie and zombieStands is set —
 *     the manager links it and marks the record a zombie
 *     existence (§83: it persists, eats rotten flesh, and never
 *     fights its fellows). Every FURTHER zombie is an extra
 *     body and is removed as DUPLICATE. Tyler's ruling
 *     2026-12-06: "let the zombies exist off rotten flesh" —
 *     a turned body the sweep finds is a citizen in a bad way,
 *     not an error to delete; §77's cure remains the deliberate
 *     road back, and §77's immunity means no NEW turns arise.
 *   - No bodies: empty plan — and the spawn path reads the same
 *     verdict in reverse: any matching body at all BLOCKS a
 *     spawn, so a second body can never be minted over an
 *     unlinked same-name body standing in a loaded chunk.
 *
 * Idempotence is structural: run the plan over its own result
 * (the survivor alone) and the plan is empty.
 */
public final class BodyReconcileMath {
    private BodyReconcileMath() {}

    public enum BodyKind { VILLAGER, ZOMBIE_VILLAGER }

    public enum RemovalReason { DUPLICATE, ORPHAN_ZOMBIE }

    /** One loaded body carrying a record's identity. uuidLinked = matched on a UUID road (map, PDC stamp, stored ref); false = name road only. */
    public record Body(UUID entityId, BodyKind kind, boolean uuidLinked) {}

    public record Removal(UUID entityId, RemovalReason reason) {}

    /** survivor = the one body that stays (null when none does); zombieStands = the survivor is a zombie villager standing as a §83 zombie existence. */
    public record Plan(UUID survivor, List<Removal> removals, boolean zombieStands) {}

    /**
     * The reconciliation plan for one record's loaded bodies,
     * judged in the order given (the manager passes them in
     * preference order: UUID-linked first, villagers before
     * zombies, then UUID order).
     */
    public static Plan plan(List<Body> bodies) {
        if (bodies == null || bodies.isEmpty()) return new Plan(null, List.of(), false);
        Body survivor = null;
        for (Body b : bodies) {
            if (b.kind() == BodyKind.VILLAGER) { survivor = b; break; }
        }
        boolean zombieStands = false;
        if (survivor == null) {
            // §83: zombie-only — the first zombie STANDS as the body.
            survivor = bodies.get(0);
            zombieStands = true;
        }
        List<Removal> removals = new ArrayList<>();
        for (Body b : bodies) {
            if (b.entityId().equals(survivor.entityId())) continue;
            removals.add(new Removal(b.entityId(),
                    b.kind() == BodyKind.ZOMBIE_VILLAGER && !zombieStands ? RemovalReason.ORPHAN_ZOMBIE : RemovalReason.DUPLICATE));
        }
        return new Plan(survivor.entityId(), List.copyOf(removals), zombieStands);
    }

    /** The spawn-path verdict: any loaded body carrying the record's identity — villager or zombie, linked or name-only — blocks minting another. */
    public static boolean spawnBlocked(List<Body> matchingBodies) {
        return matchingBodies != null && !matchingBodies.isEmpty();
    }

    /** The §77 linkage verdict, widened (§51.10): an entity is a managed NPC when ANY identity road matches — map, PDC stamp, or display name. */
    public static boolean identityLinked(boolean mapHit, boolean pdcHit, boolean nameHit) {
        return mapHit || pdcHit || nameHit;
    }

    /** The cure verdict (§51.10): when the record has BOTH a living villager body and a turned one, the cure is orphan removal only — no unlink, no respawn. */
    public static boolean cureIsOrphanRemoval(boolean livingVillagerPresent, boolean zombiePresent) {
        return livingVillagerPresent && zombiePresent;
    }

    /**
     * The name road: does a colour-stripped custom name carry a
     * record's identity? The plugin's display format is
     * "&lt;Name&gt;[ &lt;title&gt;] — &lt;Role&gt;…": the head
     * before the " — " separator must be the record's name, or
     * the name plus a title ("Dagna the Elder"). The separator
     * is REQUIRED — a bare name (a name-tagged vanilla mob) is
     * never claimed by this road.
     */
    public static boolean nameMatches(String strippedCustomName, String recordName) {
        if (strippedCustomName == null || recordName == null || recordName.isBlank()) return false;
        int sep = strippedCustomName.indexOf(" — ");
        if (sep < 0) return false;
        String head = strippedCustomName.substring(0, sep).trim();
        return head.equals(recordName) || head.startsWith(recordName + " ");
    }
}
