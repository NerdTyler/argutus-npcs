package com.argutus.npcs.hook;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §43 (1.5.8) enclaves on the NPCs side: the pure claim gate
 * behind FactionsHook.claimForFaction carries ownership + cap
 * and NO adjacency term, and the expansion search offers the
 * nearest unclaimed chunk — adjacent first, but no longer
 * adjacency-gated — so Director-bought claims (QUEUE_CLAIM
 * approvals, directorBuyClaim) live under Tyler's 2026-11-28
 * 20:45 enclaves ruling exactly as hand claims do since
 * Factions 1.6.3.
 */
class FactionsClaimGateTest {

    private static final UUID FACTION = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER = UUID.fromString("22222222-2222-2222-2222-222222222222");

    // ---------- the claim gate ----------

    @Test void unclaimedUnderCapPasses() {
        // The gate has no distance input at all: an unclaimed chunk
        // passes wherever it sits — adjacent or across the map.
        assertEquals(FactionsHook.ClaimResult.CLAIMED, FactionsHook.claimGate(FACTION, null, 0, 10));
        assertEquals(FactionsHook.ClaimResult.CLAIMED, FactionsHook.claimGate(FACTION, null, 9, 10));
    }

    @Test void foreignOwnedRefuses() {
        assertEquals(FactionsHook.ClaimResult.CLAIMED_BY_OTHER, FactionsHook.claimGate(FACTION, OTHER, 0, 10));
    }

    @Test void ownChunkReadsAlreadyOwned() {
        assertEquals(FactionsHook.ClaimResult.ALREADY_OWNED, FactionsHook.claimGate(FACTION, FACTION, 3, 10));
    }

    @Test void capStillRefuses() {
        assertEquals(FactionsHook.ClaimResult.AT_CAP, FactionsHook.claimGate(FACTION, null, 10, 10));
        assertEquals(FactionsHook.ClaimResult.AT_CAP, FactionsHook.claimGate(FACTION, null, 11, 10));
    }

    @Test void negativeCapMeansNoCap() {
        assertEquals(FactionsHook.ClaimResult.CLAIMED, FactionsHook.claimGate(FACTION, null, 100000, -1));
    }

    @Test void ownershipOutranksCap() {
        // Precedence as in the pre-§43 gate: ownership is judged
        // before the cap, so a foreign chunk at cap still reads
        // CLAIMED_BY_OTHER (the refund paths key off the result).
        assertEquals(FactionsHook.ClaimResult.CLAIMED_BY_OTHER, FactionsHook.claimGate(FACTION, OTHER, 10, 10));
        assertEquals(FactionsHook.ClaimResult.ALREADY_OWNED, FactionsHook.claimGate(FACTION, FACTION, 10, 10));
    }

    // ---------- the expansion search ----------

    private static Map<String, UUID> owners(Object... kv) {
        Map<String, UUID> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], (UUID) kv[i + 1]);
        return m;
    }

    @Test void adjacentUnclaimedOfferedFirst() {
        Set<String> claims = Set.of("world:0:0");
        Map<String, UUID> claimOwner = owners("world:0:0", FACTION);
        int[] t = FactionsHook.nearestUnclaimedChunk(claims, claimOwner, "world");
        assertArrayEquals(new int[]{1, 0}, t);
    }

    @Test void nonAdjacentOfferedWhenRingIsForeign() {
        // Every cardinal neighbour belongs to another faction: the
        // pre-§43 search returned null here. The BFS crosses the
        // foreign ring and offers the nearest unclaimed chunk.
        Set<String> claims = Set.of("world:0:0");
        Map<String, UUID> claimOwner = owners(
                "world:0:0", FACTION,
                "world:1:0", OTHER, "world:-1:0", OTHER, "world:0:1", OTHER, "world:0:-1", OTHER);
        int[] t = FactionsHook.nearestUnclaimedChunk(claims, claimOwner, "world");
        assertArrayEquals(new int[]{2, 0}, t);
    }

    @Test void foreignChunksAreNeverTheOffer() {
        // A lone foreign chunk next door and open land beyond: the
        // offer is an unclaimed chunk, never the foreign one.
        Set<String> claims = Set.of("world:0:0");
        Map<String, UUID> claimOwner = owners("world:0:0", FACTION, "world:1:0", OTHER);
        int[] t = FactionsHook.nearestUnclaimedChunk(claims, claimOwner, "world");
        assertNotNull(t);
        assertFalse(t[0] == 1 && t[1] == 0);
        assertFalse(claimOwner.containsKey("world:" + t[0] + ":" + t[1]));
    }

    @Test void noLandInWorldOffersNothing() {
        Set<String> claims = Set.of("nether:0:0");
        Map<String, UUID> claimOwner = owners("nether:0:0", FACTION);
        assertNull(FactionsHook.nearestUnclaimedChunk(claims, claimOwner, "world"));
        assertNull(FactionsHook.nearestUnclaimedChunk(Set.of(), claimOwner, "world"));
    }

    @Test void fullyClaimedReachOffersNothing() {
        Set<String> claims = Set.of("world:0:0");
        Map<String, UUID> claimOwner = new HashMap<>();
        int r = FactionsHook.EXPANSION_SEARCH_STEPS + 2;
        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++)
            claimOwner.put("world:" + x + ":" + z, (x == 0 && z == 0) ? FACTION : OTHER);
        assertNull(FactionsHook.nearestUnclaimedChunk(claims, claimOwner, "world"));
    }

    @Test void offerIsDeterministicAcrossSetOrder() {
        Set<String> a = new HashSet<>(java.util.List.of("world:0:0", "world:5:5", "world:-3:2"));
        Set<String> b = new HashSet<>(java.util.List.of("world:-3:2", "world:5:5", "world:0:0"));
        Map<String, UUID> claimOwner = owners("world:0:0", FACTION, "world:5:5", FACTION, "world:-3:2", FACTION);
        int[] ta = FactionsHook.nearestUnclaimedChunk(a, claimOwner, "world");
        int[] tb = FactionsHook.nearestUnclaimedChunk(b, claimOwner, "world");
        assertNotNull(ta);
        assertArrayEquals(ta, tb);
    }
}
