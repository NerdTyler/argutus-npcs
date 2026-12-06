package com.argutus.npcs.logic;

import java.util.UUID;

/**
 * §39 (1.5.4, audit MED-15) — the pure guard behind
 * CompaniesHook.npcCompleteDelivery: an NPC delivery may only be
 * settled against the LIVE Companies contract record when that
 * record is in state ACCEPTED and its acceptor company is exactly
 * the company asking to settle. Anything else (OPEN, COMPLETED,
 * CANCELLED, EXPIRED, accepted by a different company, no acceptor)
 * refuses: no state change, no deposit. Exactly-once no longer
 * rests on one caller's sequencing.
 */
public final class DeliveryGuard {

    private DeliveryGuard() {}

    public static boolean completable(String liveState, UUID liveAcceptor, UUID companyId) {
        return "ACCEPTED".equals(liveState)
                && liveAcceptor != null
                && companyId != null
                && liveAcceptor.equals(companyId);
    }
}
