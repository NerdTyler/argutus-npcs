package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §39 (1.5.4, audit MED-15): npcCompleteDelivery's live-record guard.
 * Only ACCEPTED + acceptor == settling company may settle; every
 * other live state refuses (no state change, no deposit), so a
 * second settlement of the same contract can never pay twice.
 */
class DeliveryGuardTest {

    private final UUID co = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();

    @Test void acceptedBySameCompanyIsCompletable() {
        assertTrue(DeliveryGuard.completable("ACCEPTED", co, co));
    }

    @Test void openContractCannotBeCompleted() {
        assertFalse(DeliveryGuard.completable("OPEN", null, co));
        assertFalse(DeliveryGuard.completable("OPEN", co, co));
    }

    @Test void alreadyCompletedCannotPayTwice() {
        assertFalse(DeliveryGuard.completable("COMPLETED", co, co));
    }

    @Test void cancelledAndExpiredRefuse() {
        assertFalse(DeliveryGuard.completable("CANCELLED", co, co));
        assertFalse(DeliveryGuard.completable("EXPIRED", co, co));
    }

    @Test void differentAcceptorRefuses() {
        assertFalse(DeliveryGuard.completable("ACCEPTED", other, co));
    }

    @Test void nullsRefuse() {
        assertFalse(DeliveryGuard.completable(null, co, co));
        assertFalse(DeliveryGuard.completable("ACCEPTED", null, co));
        assertFalse(DeliveryGuard.completable("ACCEPTED", co, null));
    }

    @Test void stateNameIsExact() {
        assertFalse(DeliveryGuard.completable("accepted", co, co));
        assertFalse(DeliveryGuard.completable(" ACCEPTED", co, co));
    }
}
