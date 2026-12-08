package com.argutus.npcs.store;

import com.argutus.npcs.NpcManager;
import com.argutus.npcs.logic.StoreDesignation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §87 (1.5.49, audit B2 / fix-list #4) — write/read key agreement at
 * the TownStore seam. The food draw (NpcManager.foodInventoryFor,
 * §82) reads the chest as:
 *     town.storeFor(ownerKeyOf(record)).getOrDefault("food", "")
 * with ownerKeyOf mapping a PLAYER-owned record to
 * NpcManager.playerKey(ownerId) and a FACTION record to
 * NpcManager.factionKey(ownerId); the worker output chest reads the
 * same owner store's "material". This test runs the FIXED
 * designation write exactly as /npc store and the hub Stores panel
 * now run it (every key of StoreDesignation.chestTargets) and proves
 * both reads resolve the designated chest — and that the stores are
 * keyed verbatim, the fact the old faction-only write starved
 * personal workers on.
 */
class StoreKeyAgreementTest {

    private static final UUID PLAYER_ID = UUID.randomUUID();
    private static final UUID FACTION_ID = UUID.randomUUID();
    private static final String FOOD_REF = "world;-25;74;-45";
    private static final String MATERIAL_REF = "world;-20;74;-40";

    /** The fixed write path, verbatim from the two surfaces. */
    private static void designate(TownStore town, String field, String ref, boolean inFaction) {
        String playerKey = NpcManager.playerKey(PLAYER_ID);
        String factionKey = inFaction ? NpcManager.factionKey(FACTION_ID) : null;
        for (String k : StoreDesignation.chestTargets(playerKey, factionKey))
            town.storeFor(k).put(field, ref);
    }

    /** The draw's read for one record: its owner's store, by ownerKeyOf's mapping. */
    private static String readFor(TownStore town, boolean playerOwned, String field) {
        String ownerKey = playerOwned ? NpcManager.playerKey(PLAYER_ID) : NpcManager.factionKey(FACTION_ID);
        return town.storeFor(ownerKey).getOrDefault(field, "");
    }

    @Test void factionMembersPersonalWorkerEatsFromTheDesignatedChest(@TempDir Path dir) {
        TownStore town = new TownStore(dir.toFile());
        designate(town, "food", FOOD_REF, true);
        // Rowan's case: a PLAYER-owned worker of a faction member. Pre-§87 the
        // write landed only in the FACTION store and this read came back "" —
        // the worker failed the food half of every beat on a stocked chest.
        assertEquals(FOOD_REF, readFor(town, true, "food"),
                "the player-owned worker's draw must resolve the designated food chest");
    }

    @Test void factionCitizenStillEatsFromTheFactionStore(@TempDir Path dir) {
        TownStore town = new TownStore(dir.toFile());
        designate(town, "food", FOOD_REF, true);
        assertEquals(FOOD_REF, readFor(town, false, "food"),
                "faction behaviour unchanged: the faction store receives the designation as before");
    }

    @Test void materialChestAgreesTheSameWay(@TempDir Path dir) {
        TownStore town = new TownStore(dir.toFile());
        designate(town, "material", MATERIAL_REF, true);
        assertEquals(MATERIAL_REF, readFor(town, true, "material"), "worker output reads the owner store's material chest");
        assertEquals(MATERIAL_REF, readFor(town, false, "material"));
    }

    @Test void soloPlayerDesignationLandsInHisOwnStore(@TempDir Path dir) {
        TownStore town = new TownStore(dir.toFile());
        designate(town, "food", FOOD_REF, false);
        assertEquals(FOOD_REF, readFor(town, true, "food"));
    }

    @Test void storesAreKeyedVerbatimSoAFactionOnlyWriteFeedsNoPersonalWorker(@TempDir Path dir) {
        // The fact B2 rested on: buckets are keyed by the exact owner string,
        // so the pre-§87 write (faction store only) leaves the PLAYER store's
        // food ref blank — the draw then falls back to the record's own chest
        // or fails. Pinned so the two halves of the fix can never drift apart.
        TownStore town = new TownStore(dir.toFile());
        town.storeFor(NpcManager.factionKey(FACTION_ID)).put("food", FOOD_REF);
        assertEquals("", readFor(town, true, "food"));
        assertEquals(FOOD_REF, readFor(town, false, "food"));
    }

    @Test void designationsSurviveSaveLoad(@TempDir Path dir) throws Exception {
        File folder = dir.toFile();
        TownStore town = new TownStore(folder);
        designate(town, "food", FOOD_REF, true);
        designate(town, "material", MATERIAL_REF, true);
        town.save();

        TownStore reloaded = new TownStore(folder);
        reloaded.load();
        assertEquals(FOOD_REF, readFor(reloaded, true, "food"));
        assertEquals(FOOD_REF, readFor(reloaded, false, "food"));
        assertEquals(MATERIAL_REF, readFor(reloaded, true, "material"));
        assertEquals(MATERIAL_REF, readFor(reloaded, false, "material"));
    }
}
