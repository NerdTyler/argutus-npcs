package com.argutus.npcs;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 10 seam contract tests: the EXACT public shapes sibling plugins
 * probe reflectively. Schemes 1.0.0 (EspionageHook/NpcsHook),
 * Tournaments 1.0.0 (citizen purse + ARENA), Artifacts 1.0.0 (the mint
 * hook NPCs calls), Factions 1.6.0 (the tradition API NPCs feeds).
 */
class SeamSurfaceTest {

    private static Method m(Class<?> c, String name, Class<?>... pt) throws Exception {
        return c.getMethod(name, pt);
    }

    @Test void schemesEspionageProbesExistExactly() throws Exception {
        // EspionageHook: getMethod("agentTurned", UUID, UUID) expecting Boolean
        assertEquals(boolean.class, m(NpcManager.class, "agentTurned", UUID.class, UUID.class).getReturnType());
        // getMethod("counterIntelligence", UUID) expecting a Number (double)
        assertEquals(double.class, m(NpcManager.class, "counterIntelligence", UUID.class).getReturnType());
        // getMethod("sweepFunding", UUID) expecting a Number (divided by 100 by the probe)
        assertEquals(double.class, m(NpcManager.class, "sweepFunding", UUID.class).getReturnType());
        // Pre-existing access probes Schemes also uses:
        m(NpcManager.class, "agentAccessLevel", UUID.class, UUID.class);
        m(NpcManager.class, "effectiveAccessLevel", UUID.class, UUID.class);
    }

    @Test void schemesKillCitizenShapesExist() throws Exception {
        // NpcsHook tries killCitizen with (UUID) and (String) single-arg shapes.
        m(NpcManager.class, "killCitizen", UUID.class);
        m(NpcManager.class, "killCitizen", String.class);
    }

    @Test void politicsCastSurfaceExists() throws Exception {
        assertEquals(Map.class, m(NpcManager.class, "politicsCast", UUID.class).getReturnType());
        m(NpcManager.class, "politicsCast", String.class);
    }

    @Test void companiesCitizenInvestorSeamsExist() throws Exception {
        // Companies 1.3.0 NpcsHook probes the manager's purse seam family
        // (SPEC 19.15): balance read, withdraw, receivability, display name.
        assertEquals(double.class, m(NpcManager.class, "citizenPurse", UUID.class).getReturnType());
        assertEquals(boolean.class, m(NpcManager.class, "withdrawCitizenPurse", UUID.class, double.class).getReturnType());
        assertEquals(boolean.class, m(NpcManager.class, "citizenReceivable", UUID.class).getReturnType());
        assertEquals(String.class, m(NpcManager.class, "citizenName", UUID.class).getReturnType());
        // Companies' own citizen API that NPCs' MarketHook consumes:
        // (shapes live in ArgutusCompanies; asserted here as the contract record)
        m(NpcManager.class, "citizenInvestingDaily");
    }

    @Test void tournamentsPurseAndArenaSeamsExist() throws Exception {
        assertEquals(boolean.class, m(NpcManager.class, "depositCitizenPurse", UUID.class, double.class).getReturnType());
        m(NpcManager.class, "depositCitizenPurse", String.class, double.class);
        m(NpcManager.class, "citizenPurse", UUID.class);
        assertEquals(boolean.class, m(NpcManager.class, "registerBuildingType", String.class, String.class).getReturnType());
        m(NpcManager.class, "isBuildingTypeRegistered", String.class);
    }

    @Test void artifactsHookTargetsThePublishedMintSignature() throws Exception {
        // NPCs' own hook must invoke exactly Artifacts 1.0.0's published shape.
        var hook = com.argutus.npcs.hook.ArtifactsHook.class;
        assertEquals(String.class, m(hook, "mintGreatWorkArtifact", String.class, String.class, String.class,
                String.class, String.class, String.class).getReturnType());
    }

    @Test void traditionHookTargetsFactionsPublishedShape() throws Exception {
        var hook = com.argutus.npcs.hook.TraditionHook.class;
        m(hook, "recordTraditionProgress", UUID.class, String.class, double.class, boolean.class);
    }

    @Test void mercenaryFleetSurfaceExists() throws Exception {
        m(MercenaryManager.class, "hireFleet", MercenaryManager.Hirer.class,
                com.argutus.npcs.store.MercenaryStore.BandRec.class, String.class, int.class,
                String.class, String.class, String.class, String.class);
        m(MercenaryManager.class, "capabilityOf", com.argutus.npcs.store.MercenaryStore.BandRec.class);
        m(NpcManager.class, "bandCapability", String.class);
        m(NpcManager.class, "recordSeaService", String.class, double.class);
    }

    @Test void projectSurfaceExists() throws Exception {
        m(NpcManager.class, "proposeProject", org.bukkit.entity.Player.class, String.class, String.class, String.class);
        m(NpcManager.class, "approveProject", org.bukkit.entity.Player.class, String.class);
        m(NpcManager.class, "projectControl", org.bukkit.entity.Player.class, String.class, String.class);
        m(NpcManager.class, "rededicateProject", org.bukkit.entity.Player.class, String.class, String.class);
        m(NpcManager.class, "filePilgrimageRequest", com.argutus.npcs.model.NpcRecord.class, String.class);
        m(NpcManager.class, "faithSettlementResolved", UUID.class);
    }

    @Test void bandRecNavalFieldsRoundTrip() {
        var b = new com.argutus.npcs.store.MercenaryStore.BandRec();
        b.id = "b1"; b.seaServiceDays = 12.5; b.hasLandRecord = false; b.hulls = 2;
        var c = new com.argutus.npcs.store.MercenaryStore.ContractRec();
        c.id = "c1"; c.group = "FLEET"; c.type = "BLOCKADE_SERVICE"; c.hullWage = 30;
        var bb = com.argutus.npcs.store.MercenaryStore.BandRec.fromMap(b.toMap());
        assertEquals(12.5, bb.seaServiceDays); assertFalse(bb.hasLandRecord); assertEquals(2, bb.hulls);
        var cc = com.argutus.npcs.store.MercenaryStore.ContractRec.fromMap(c.toMap());
        assertEquals("FLEET", cc.group); assertEquals("BLOCKADE_SERVICE", cc.type); assertEquals(30.0, cc.hullWage);
    }
}
