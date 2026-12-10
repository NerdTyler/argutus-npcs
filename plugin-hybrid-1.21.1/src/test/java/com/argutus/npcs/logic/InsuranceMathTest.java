package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
/** §91.2 insurance mutuals pure math (1.5.54). */
class InsuranceMathTest {
    @Test void kindByGovernment() {
        assertEquals("state insurer", InsuranceMath.mutualKind("fascist"));
        assertEquals("universal pool", InsuranceMath.mutualKind("collective"));
        assertEquals("mutual aid", InsuranceMath.mutualKind("anarchist"));
        assertEquals("mutual", InsuranceMath.mutualKind("republic"));
    }
    @Test void riskPricesLobbyingAndCoupExposure() {
        double clean = InsuranceMath.companyRisk(0, 0, 0, false, 0);
        assertTrue(InsuranceMath.companyRisk(3, 0, 0, false, 0) > clean);
        assertTrue(InsuranceMath.companyRisk(0, 0, 500, false, 0) > clean);
        assertTrue(InsuranceMath.companyRisk(0, 0, 0, true, 0) > clean);
        assertTrue(InsuranceMath.companyRisk(0, 5, 0, false, 0.5) > clean);
        assertTrue(InsuranceMath.companyRisk(99, 99, 99999, true, 1) <= 1.0);
    }
    @Test void premiumScalesWithRiskAndCoverage() {
        assertTrue(InsuranceMath.premium(10000, 0.9, 0.002) > InsuranceMath.premium(10000, 0.1, 0.002));
        assertTrue(InsuranceMath.premium(20000, 0.5, 0.002) > InsuranceMath.premium(10000, 0.5, 0.002));
        assertEquals(0, InsuranceMath.premium(0, 0.5, 0.002), 0.001);
    }
    @Test void solvencyMath() {
        double exp = InsuranceMath.expectedDailyClaims(100000, 0.5, 0.01);
        assertEquals(500, exp, 0.001);
        assertTrue(InsuranceMath.reserveRatio(20000, exp, 30) > 1.0);
        assertTrue(InsuranceMath.solvent(InsuranceMath.reserveRatio(20000, exp, 30), 1.0));
        assertFalse(InsuranceMath.solvent(InsuranceMath.reserveRatio(1000, exp, 30), 1.0));
        assertEquals(99.0, InsuranceMath.reserveRatio(0, 0, 30), 0.001);
    }
    @Test void payoutPartialOnInsolvencyNeverMinted() {
        assertEquals(1000, InsuranceMath.payout(1000, 5000, 0), 0.001);
        assertEquals(600, InsuranceMath.payout(1000, 400, 200), 0.001);
        assertEquals(0, InsuranceMath.payout(1000, 0, 0), 0.001);
    }
    @Test void backstopByType() {
        assertEquals(1.0, InsuranceMath.backstopShare("fascist"), 0.001);
        assertEquals(1.0, InsuranceMath.backstopShare("collective"), 0.001);
        assertEquals(0.0, InsuranceMath.backstopShare("anarchist"), 0.001);
        assertTrue(InsuranceMath.backstopShare("republic") > InsuranceMath.backstopShare("oligarchy"));
    }
    @Test void claimAmounts() {
        assertTrue(InsuranceMath.claimAmount("collapse", 10000) > InsuranceMath.claimAmount("wage-arrears", 10000));
        assertEquals(5000, InsuranceMath.claimAmount("death", 10000), 0.001);
    }
    @Test void fraudDiscoveryAuditQuality() {
        assertTrue(InsuranceMath.fraudDiscoveryChance("republic", 1.0, false)
                > InsuranceMath.fraudDiscoveryChance("republic", 0.0, false));
        assertTrue(InsuranceMath.fraudDiscoveryChance("technocracy", 0.5, true)
                > InsuranceMath.fraudDiscoveryChance("anarchist", 0.5, false));
    }
    @Test void insolvencyCost() {
        assertTrue(InsuranceMath.insolvencyLegitimacyCost(1000, 0, "fascist")
                > InsuranceMath.insolvencyLegitimacyCost(1000, 900, "fascist"));
        assertTrue(InsuranceMath.insolvencyLegitimacyCost(1000, 0, "fascist")
                > InsuranceMath.insolvencyLegitimacyCost(1000, 0, "anarchist"));
        assertEquals(0, InsuranceMath.insolvencyLegitimacyCost(0, 0, "republic"), 0.001);
    }
}
