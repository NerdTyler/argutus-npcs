package com.argutus.npcs;

import com.argutus.npcs.hook.CompaniesHook;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §71 (1.5.34) seam contract pins: the EXACT shapes ArgutusCompanies
 * 1.3.14 resolves reflectively, and the shapes NPCs resolves on
 * Companies. Companies' NpcsHook does
 * manager.getClass().getMethod("recordCompanyGift", UUID, UUID,
 * double, String) on NpcManager — a signature drift here silently
 * books no honour, so it is pinned like the Phase 10 seams.
 */
class DonationSeamTest {

    @Test void recordCompanyGiftSignatureAsCompaniesResolvesIt() throws Exception {
        Method m = NpcManager.class.getMethod("recordCompanyGift",
                UUID.class, UUID.class, double.class, String.class);
        assertEquals(boolean.class, m.getReturnType());
    }

    @Test void managerDonationSurfacesExist() throws Exception {
        assertEquals(String.class, NpcManager.class.getMethod("donateCompany",
                org.bukkit.entity.Player.class, CompaniesHook.CompanyInfo.class,
                com.argutus.npcs.model.Town.class, double.class).getReturnType());
        NpcManager.class.getMethod("companyDonorRollLines", UUID.class);
        NpcManager.class.getMethod("companyDonationArrearsLines", UUID.class);
        NpcManager.class.getMethod("donationAssessmentDaily");
        NpcManager.class.getMethod("companyHomeGovernment", CompaniesHook.CompanyInfo.class);
    }

    @Test void companiesHookDonationSeamsExist() throws Exception {
        assertEquals(boolean.class, CompaniesHook.class.getMethod("stateLevy",
                UUID.class, String.class, double.class).getReturnType());
        assertEquals(String.class, CompaniesHook.class.getMethod("companyHqClaimKey", UUID.class).getReturnType());
    }

    @Test void companyInfoCarriesHqClaimKey() throws Exception {
        var full = new CompaniesHook.CompanyInfo(UUID.randomUUID(), "Alpha", UUID.randomUUID(),
                "miner", 100, 3, "world:1:2");
        assertEquals("world:1:2", full.hqClaimKey());
        // the pre-§71 constructor shape reads as homeless (null key)
        var legacy = new CompaniesHook.CompanyInfo(UUID.randomUUID(), "Alpha", UUID.randomUUID(), "miner", 100, 3);
        assertNull(legacy.hqClaimKey());
    }

    @Test void factionsHookClaimKeyResolutionExists() throws Exception {
        assertEquals(UUID.class, com.argutus.npcs.hook.FactionsHook.class
                .getMethod("factionIdAtClaimKey", String.class).getReturnType());
    }
}
