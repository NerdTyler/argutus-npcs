package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 1.5.31 (GUI-flow re-audit NEW-1): the Mercenary Confirm Signing panel
 * quoted under the player's PERSONAL employer record while execution
 * charged the RESOLVED faction/company principal. A quote is a function
 * of the employer's reputation — the signing fraction steps up below
 * the honest line — so quoting under any key but the charged
 * principal's can misstate the price under a panel asserting "the
 * posted price is the price." These pins hold that precondition (the
 * divergence is real, and it vanishes exactly when reputations agree);
 * the panel itself now resolves the principal through the same
 * resolveSignPick the execution uses and quotes under
 * pick.hirer().employerKey() / name().
 */
class SignQuotePrincipalTest {

    private static MercenaryMath.Soldier s(String key, MercenaryMath.Rank rank, int battles, boolean vet) {
        return new MercenaryMath.Soldier(key, rank, 3, battles, vet, false);
    }

    private static MercenaryMath.Tuning tuning() {
        return new MercenaryMath.Tuning(10, 0.5, 0.02, 0.25, 0.5, 0.5, 1.0, 500, 4, 0.25, 0.25, 20, 0.5);
    }

    private static List<MercenaryMath.Soldier> roster() {
        return List.of(s("a", MercenaryMath.Rank.PRIVATE, 2, false),
                s("b", MercenaryMath.Rank.SERGEANT, 6, true),
                s("c", MercenaryMath.Rank.PRIVATE, 1, false));
    }

    private static MercenaryMath.Soldier captain() {
        return s("cap", MercenaryMath.Rank.CAPTAIN, 8, true);
    }

    @Test
    void principalQuoteDivergesFromPersonalQuoteWhenReputationsDiverge() {
        // The 1.5.30 panel's lie, priced: a spotless personal record (50)
        // quoted for a signing the faction principal (20, two defaults in)
        // would be charged for.
        var personal = MercenaryMath.quote(roster(), captain(), MercenaryMath.ContractType.GARRISON, 14, 50, tuning());
        var principal = MercenaryMath.quote(roster(), captain(), MercenaryMath.ContractType.GARRISON, 14, 20, tuning());
        assertEquals(personal.dailyWage(), principal.dailyWage(), 0.001,
                "wages never price reputation — only the signing fraction does");
        assertTrue(principal.signing() > personal.signing(),
                "the defaulted principal posts more skin than the personal quote showed");
        assertTrue(principal.termTotal() > personal.termTotal(),
                "so the confirmed total understated the charge");
    }

    @Test
    void quotesAgreeExactlyWhileReputationsAgree() {
        // The audit's common early case: both records at the start line,
        // the old panel happened to tell the truth.
        var personal = MercenaryMath.quote(roster(), captain(), MercenaryMath.ContractType.ESCORT, 7, 50, tuning());
        var principal = MercenaryMath.quote(roster(), captain(), MercenaryMath.ContractType.ESCORT, 7, 50, tuning());
        assertEquals(personal, principal);
    }

    @Test
    void signingFractionStepsUpBelowTheHonestLineOnly() {
        assertEquals(0.25, MercenaryMath.signingFractionFor(0.25, 50), 0.001, "at the line: base fraction");
        assertEquals(0.25, MercenaryMath.signingFractionFor(0.25, 90), 0.001, "above the line: base fraction");
        assertEquals(0.55, MercenaryMath.signingFractionFor(0.25, 20), 0.001, "30 under the line: +0.30 of skin");
    }
}
