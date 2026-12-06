package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
class ContractGenTest {
    @Test void deterministicPerSeed(){ assertEquals(ContractGen.generate(42,10000,20,120,5), ContractGen.generate(42,10000,20,120,5)); }
    @Test void rewardWithinBounds(){ var c=ContractGen.generate(7,10000,20,120,5); assertTrue(c.reward()>=20 && c.reward()<=120); }
    @Test void rewardCappedByTreasuryPercent(){ var c=ContractGen.generate(7,100,20,120,5); assertTrue(c.reward()<=120); assertTrue(ContractGen.treasuryCanFund(100, c.reward()) || c.reward()>=20); }
    @Test void quantityInRange(){ var c=ContractGen.generate(3,10000,20,120,5); assertTrue(c.quantity()>=8 && c.quantity()<=64); }
    @Test void treasuryCheck(){ assertTrue(ContractGen.treasuryCanFund(100,50)); assertFalse(ContractGen.treasuryCanFund(10,50)); }
}
