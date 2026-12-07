package com.argutus.npcs.logic;

/**
 * Zombie immunity and cure (SPEC §77, NPCs 1.5.38 — Tyler's order
 * 2026-12-06: "make it so my npcs cannot turn into zombies, and fix
 * the ones that did"). Pure logic for the two verdicts; NpcManager
 * gathers the facts (entity linkage, body search) and acts.
 *
 * THE PROBLEM: a plugin NPC is a vanilla villager entity, and
 * vanilla infection (a zombie's killing blow, per the world
 * difficulty) converts villagers into zombie villagers through
 * EntityTransformEvent. Nothing in the plugin caused it and,
 * before this section, nothing stopped it: the record kept its
 * ACTIVE state and its stale entity link while its body wandered
 * off as a zombie villager — the villager was gone, the books said
 * otherwise, and no road led back.
 *
 * THE IMMUNITY is a choke-point verdict, not a property: a
 * transform whose RESULT is a zombie villager is cancelled when
 * the source entity is linked to an NPC record (the manager's
 * entity map, or the record id stamped in the entity's persistent
 * data — the two linkages every managed NPC carries). Unlinked
 * villagers transform exactly as vanilla intends; other transform
 * results (a cured zombie villager becoming a villager again, a
 * drowned zombie) are never this door's business. And the record
 * side holds by construction: a conversion is not a death — the
 * death pipeline keys off EntityDeathEvent, which a transform
 * never fires, so no record is ever marked DEAD for turning.
 *
 * THE CURE judges one question — is there a zombie-villager body
 * carrying this record's identity? When there is, the cure always
 * proceeds, whatever state the books hold: the body IS the person,
 * and the manager restores the record to ACTIVE with role, owner
 * and purse untouched (the zombie is removed and a villager is
 * respawned and relinked through the ordinary spawn path — the
 * linkage model carries no profession/trade state the record
 * doesn't already hold). When there is no body, the verdict names
 * why: a DEAD or QUIT record has nobody left to cure ("gone" — a
 * turned NPC whose zombie body was destroyed before the cure is
 * genuinely lost, and this law says so rather than resurrecting
 * the honestly dead), and a living record with no zombie found
 * was either never turned or its zombie stands in an unloaded
 * chunk ("not-found" — walk to where they were last seen).
 */
public final class ZombieGuardMath {
    private ZombieGuardMath() {}

    /**
     * @param linkedToRecord the source entity is a managed NPC (entity map or PDC stamp)
     * @param transformedType the transform result's entity type name
     * @return true when the transform must be cancelled
     */
    public static boolean blocksTransform(boolean linkedToRecord, String transformedType) {
        return linkedToRecord && "ZOMBIE_VILLAGER".equals(transformedType);
    }

    /**
     * Tyler's addendum (2026-12-06): "make the zombie thing not
     * vulnerable to the sun." A turned body awaiting its cure must
     * not burn up in daylight first — sunlight is the one ignition
     * source this verdict judges. The manager passes only the
     * PLAIN combust event here (the sunlight ignition); the
     * ByBlock (lava, fire blocks) and ByEntity (flaming attacks)
     * subclasses are different event classes and never reach this
     * verdict, so fire can still kill a turned NPC — the sun can't.
     *
     * @param linkedToRecord  the entity is a managed NPC (entity map or PDC stamp)
     * @param zombieVillagerBody the entity is a zombie villager (a turned body)
     * @param plainCombustEvent  the event is the plain sunlight combustion, not a subclass
     * @return true when the combustion must be cancelled
     */
    public static boolean blocksSunCombustion(boolean linkedToRecord, boolean zombieVillagerBody, boolean plainCombustEvent) {
        return linkedToRecord && zombieVillagerBody && plainCombustEvent;
    }

    /**
     * @param state       the record's state name
     * @param zombieFound a zombie-villager body carrying the record's identity was found
     * @return a refusal code ("gone" / "not-found"), or null when the cure may proceed
     */
    public static String cureCheck(String state, boolean zombieFound) {
        if (zombieFound) return null;
        if ("DEAD".equals(state) || "QUIT".equals(state)) return "gone";
        return "not-found";
    }

    /**
     * §83 (1.5.46) MUTUAL NON-AGGRESSION — Tyler's ruling
     * 2026-12-06: zombie NPCs "shouldnt attack their fellow npcs".
     * A zombie citizen exists among its people; it does not hunt
     * them, and they do not hunt it. The verdict judges a targeting
     * event between two bodies: the non-aggression is AMONG
     * RECORDS — both sides must be record-linked, and a zombie
     * body on either side settles it. Wild zombie villagers
     * (unlinked) are vanilla's business in both directions, and a
     * linked zombie may still target the unlinked (players
     * included) exactly as vanilla intends — the law covers
     * fellow NPCs only.
     *
     * @param attackerLinked     the attacking entity carries an NPC record's identity
     * @param attackerZombieBody the attacking entity is a zombie-villager body
     * @param targetLinked       the targeted entity carries an NPC record's identity
     * @param targetZombieBody   the targeted entity is a zombie-villager body
     * @return true when the targeting must be cancelled
     */
    public static boolean blocksTargeting(boolean attackerLinked, boolean attackerZombieBody,
                                          boolean targetLinked, boolean targetZombieBody) {
        return attackerLinked && targetLinked && (attackerZombieBody || targetZombieBody);
    }

    /**
     * §83 (1.5.46): the flesh ledger. A zombie existence eats
     * rotten flesh, not bread: one flesh a day from its owner's
     * food stores resets the count; a fleshless day increments it.
     */
    public static int fleshlessDaysAfter(boolean fed, int currentDays) {
        return fed ? 0 : Math.max(0, currentDays) + 1;
    }

    /** §83: the starvation verdict — this many consecutive fleshless days is a true death. */
    public static boolean starved(int fleshlessDays, int starveDays) {
        return fleshlessDays >= Math.max(1, starveDays);
    }
}
