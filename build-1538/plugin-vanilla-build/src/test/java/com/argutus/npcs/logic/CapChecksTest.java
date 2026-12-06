package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
class CapChecksTest {
    private final CapChecks.Caps caps=new CapChecks.Caps(3,10,10,80);
    @Test void underCapsAllowed(){ assertNull(CapChecks.checkWorker(2,5,5,40,caps,"PLAYER")); }
    @Test void playerCapBlocks(){ assertEquals("player-cap", CapChecks.checkWorker(3,0,0,0,caps,"PLAYER")); }
    @Test void companyCapBlocks(){ assertEquals("company-cap", CapChecks.checkWorker(0,10,0,0,caps,"COMPANY")); }
    @Test void factionCapBlocks(){ assertEquals("faction-cap", CapChecks.checkWorker(0,0,10,0,caps,"FACTION")); }
    @Test void serverCapBlocksFirst(){ assertEquals("server-cap", CapChecks.checkWorker(0,0,0,80,caps,"PLAYER")); }
    @Test void citizenCaps(){ assertNull(CapChecks.checkCitizen(5,10,20,80)); assertEquals("owner-cap", CapChecks.checkCitizen(20,10,20,80)); assertEquals("server-cap", CapChecks.checkCitizen(0,80,20,80)); }
}
