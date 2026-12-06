package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.List;

/**
 * Director AUTO-CHEST math (SPEC §25.7 amendment extension, Tyler
 * ruling 2026-11-28 15:13 EST): a VICEROY-mandate player-faction
 * Director whose leader opted in may designate an EXISTING chest
 * inside the faction's ALREADY-OWNED claims as the food and/or
 * material store when a slot is undesignated — the NPC-faction seed
 * precedent (one chest serves both stores) applied to player
 * factions. Pure logic — the runtime gathers candidates, this class
 * judges them.
 *
 * Hard scope, mirroring auto-plot: NEVER overrides an existing
 * designation, NEVER places a chest block (designate existing chests
 * only — placing blocks in a player base is outside the ruling),
 * NEVER reaches outside owned claims. Selection is nearest-to-HQ,
 * deterministic on ties. When nothing is eligible the plan is empty
 * and the runtime changes no state.
 */
public final class AutoChestMath {
    private AutoChestMath() {}

    /** Store slot keys in the town store map (fill order: food, then material). */
    public static final String FOOD = "food";
    public static final String MATERIAL = "material";

    /** One candidate chest as surveyed by the runtime. */
    public record Candidate(int x, int y, int z, boolean inOwnedClaim, boolean isChest) {}

    /** Why a candidate was rejected, or null when it is designatable. */
    public static String rejectionReason(Candidate c) {
        if (c == null) return "NO_CANDIDATE";
        if (!c.isChest()) return "NOT_A_CHEST";                    // only real chests hold stores (hub designation rule)
        if (!c.inOwnedClaim()) return "OUTSIDE_OWNED_CLAIMS";      // auto-chest NEVER reaches outside owned claims
        return null;
    }

    public static boolean isEligible(Candidate c) {
        return rejectionReason(c) == null;
    }

    /**
     * Nearest eligible candidate to HQ wins (x/z distance, as the
     * town is laid out on the ground plane); ties break by lower x,
     * then lower z, then lower y, so the choice is deterministic and
     * testable. Returns null when no candidate is eligible — the
     * Director then does nothing (and logs why); it never places a
     * chest to force the outcome.
     */
    public static Candidate selectNearest(List<Candidate> candidates, int hqX, int hqZ) {
        Candidate best = null;
        long bestDist = Long.MAX_VALUE;
        for (Candidate c : candidates == null ? List.<Candidate>of() : candidates) {
            if (!isEligible(c)) continue;
            long dx = (long) c.x() - hqX, dz = (long) c.z() - hqZ;
            long dist = dx * dx + dz * dz;
            if (best == null || dist < bestDist
                    || (dist == bestDist && (c.x() < best.x()
                        || (c.x() == best.x() && (c.z() < best.z()
                            || (c.z() == best.z() && c.y() < best.y())))))) {
                best = c;
                bestDist = dist;
            }
        }
        return best;
    }

    /** The store slots still undesignated (blank/null ref = missing), in fill order. */
    public static List<String> missingSlots(String foodRef, String materialRef) {
        List<String> missing = new ArrayList<>();
        if (foodRef == null || foodRef.isBlank()) missing.add(FOOD);
        if (materialRef == null || materialRef.isBlank()) missing.add(MATERIAL);
        return missing;
    }

    /**
     * The designation plan: which missing slots the chosen chest
     * fills. One chest may fill BOTH slots (the seed precedent).
     * Existing designations are never in the plan — they are not
     * missing, so they are never overridden. Empty when nothing is
     * missing or no eligible chest was chosen: a no-op with no
     * state change.
     */
    public static List<String> planFills(String foodRef, String materialRef, Candidate chosen) {
        if (!isEligible(chosen)) return List.of();
        return missingSlots(foodRef, materialRef);
    }
}
