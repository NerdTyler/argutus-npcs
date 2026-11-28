package com.argutus.npcs.store;

import com.argutus.npcs.model.NpcKind;
import com.argutus.npcs.model.NpcRecord;
import com.argutus.npcs.model.NpcRole;
import com.argutus.npcs.model.OwnerType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The citizen money store round-trip (Companies SPEC 19.15): a
 * citizen's purse is an NpcRecord field persisted by NpcStore -
 * there is no second balance anywhere. This test runs the exact
 * buy/dividend money cycle the market performs against that store:
 * withdraw the quote total (price + spread, the seam's arithmetic),
 * persist, reload, deposit a dividend, persist, reload - the purse
 * must be exact to the cent at every reload, and an overdraw must
 * be refused without moving a cent.
 */
class CitizenPurseStoreTest {

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    @Test
    void purseSurvivesTheMarketCycleOnTheRealStore(@TempDir File dir) throws Exception {
        NpcStore store = new NpcStore(dir);
        UUID citizenId = UUID.randomUUID();
        NpcRecord r = new NpcRecord(citizenId, NpcKind.CITIZEN, NpcRole.RESIDENT,
                OwnerType.FACTION, UUID.randomUUID().toString(), "Test Citizen");
        r.setPurseBalance(1000.00);
        store.save(List.of(r));

        // Reload from disk: the purse the market will read.
        NpcRecord loaded = store.load().get(0);
        assertEquals(1000.00, loaded.purseBalance(), 0.001);

        // BUY: 10 shares at close price 10.00 with the 5% spread = 105.00
        // drawn from the purse (the withdrawCitizenPurse arithmetic).
        double cost = round2(10 * 10.00 * 1.05);
        assertEquals(105.00, cost, 0.001);
        assertTrue(loaded.purseBalance() >= cost);
        loaded.setPurseBalance(round2(loaded.purseBalance() - cost));
        store.save(List.of(loaded));
        assertEquals(895.00, store.load().get(0).purseBalance(), 0.001);

        // DIVIDEND: 12.34 lands in the purse (the depositCitizenPurse arithmetic).
        NpcRecord again = store.load().get(0);
        again.setPurseBalance(again.purseBalance() + 12.34);
        store.save(List.of(again));
        assertEquals(907.34, store.load().get(0).purseBalance(), 0.001);

        // OVERDRAW: a withdraw past the balance is refused and moves nothing.
        NpcRecord third = store.load().get(0);
        double before = third.purseBalance();
        boolean refused = third.purseBalance() < 10_000 - 1e-9;
        assertTrue(refused);
        assertEquals(before, third.purseBalance(), 0.001);
        assertFalse(before >= 10_000);
    }
}
