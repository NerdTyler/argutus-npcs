package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
class CompanyEmploymentMathTest {
    // Hire: a CEO, a clean player company, room under the cap.
    @Test void householdWorkerHires(){ assertNull(CompanyEmploymentMath.hireCheck(true,true,false,false,"PLAYER",true,false,"WORKER","FARMER","ACTIVE",3,10)); }
    @Test void residentCitizenHires(){ assertNull(CompanyEmploymentMath.hireCheck(true,true,false,false,"FACTION",false,true,"CITIZEN","RESIDENT","ACTIVE",3,10)); }
    @Test void hookDownRefusesFirst(){ assertEquals("companies-off", CompanyEmploymentMath.hireCheck(false,false,false,false,"PLAYER",true,false,"WORKER","FARMER","ACTIVE",0,10)); }
    @Test void nonCeoRefused(){ assertEquals("not-ceo", CompanyEmploymentMath.hireCheck(true,false,false,false,"PLAYER",true,false,"WORKER","FARMER","ACTIVE",0,10)); }
    @Test void npcCompanyBookRefused(){ assertEquals("npc-company", CompanyEmploymentMath.hireCheck(true,true,true,false,"FACTION",false,true,"CITIZEN","RESIDENT","ACTIVE",0,10)); }
    @Test void stateCompanyBookRefused(){ assertEquals("state-company", CompanyEmploymentMath.hireCheck(true,true,false,true,"FACTION",false,true,"CITIZEN","RESIDENT","ACTIVE",0,10)); }
    @Test void othersHouseholdWorkerRefused(){ assertEquals("not-owner", CompanyEmploymentMath.hireCheck(true,true,false,false,"PLAYER",false,false,"WORKER","FARMER","ACTIVE",0,10)); }
    @Test void householdCitizenShapeRefused(){ assertEquals("not-eligible", CompanyEmploymentMath.hireCheck(true,true,false,false,"PLAYER",true,false,"CITIZEN","RESIDENT","ACTIVE",0,10)); }
    @Test void foreignCitizenRefused(){ assertEquals("not-your-faction", CompanyEmploymentMath.hireCheck(true,true,false,false,"FACTION",false,false,"CITIZEN","RESIDENT","ACTIVE",0,10)); }
    @Test void roledCitizenHires(){ assertNull(CompanyEmploymentMath.hireCheck(true,true,false,false,"FACTION",false,true,"CITIZEN","FARMER","ACTIVE",0,10)); }
    @Test void factionWorkerKindHires(){ assertNull(CompanyEmploymentMath.hireCheck(true,true,false,false,"FACTION",false,true,"WORKER","FARMER","ACTIVE",0,10)); }
    @Test void factionCrewUnpaidHires(){ assertNull(CompanyEmploymentMath.hireCheck(true,true,false,false,"FACTION",false,true,"WORKER","FISHER","UNPAID_WARNING",0,10)); assertNull(CompanyEmploymentMath.hireCheck(true,true,false,false,"FACTION",false,true,"CITIZEN","BAKER","UNPAID_WARNING",0,10)); }
    @Test void alreadyCompanyOwnedRefused(){ assertEquals("not-eligible", CompanyEmploymentMath.hireCheck(true,true,false,false,"COMPANY",false,false,"WORKER","FARMER","ACTIVE",0,10)); }
    @Test void bandOwnedRefused(){ assertEquals("not-eligible", CompanyEmploymentMath.hireCheck(true,true,false,false,"BAND",false,false,"WORKER","FARMER","ACTIVE",0,10)); }
    @Test void unpaidWarningHires(){ assertNull(CompanyEmploymentMath.hireCheck(true,true,false,false,"PLAYER",true,false,"WORKER","FARMER","UNPAID_WARNING",0,10)); }
    @Test void strikingRefusedAsNotActive(){ assertEquals("not-active", CompanyEmploymentMath.hireCheck(true,true,false,false,"PLAYER",true,false,"WORKER","FARMER","ON_STRIKE",0,10)); }
    @Test void deadRefusedAsNotActive(){ assertEquals("not-active", CompanyEmploymentMath.hireCheck(true,true,false,false,"FACTION",false,true,"CITIZEN","RESIDENT","DEAD",0,10)); }
    @Test void capRefusedAtLimit(){ assertEquals("company-cap", CompanyEmploymentMath.hireCheck(true,true,false,false,"PLAYER",true,false,"WORKER","FARMER","ACTIVE",10,10)); }
    @Test void capAllowsOneBelow(){ assertNull(CompanyEmploymentMath.hireCheck(true,true,false,false,"PLAYER",true,false,"WORKER","FARMER","ACTIVE",9,10)); }
    @Test void stateJudgedBeforeCap(){ assertEquals("not-active", CompanyEmploymentMath.hireCheck(true,true,false,false,"PLAYER",true,false,"WORKER","FARMER","DISABLED",10,10)); }
    // §84 (1.5.46): a cap-exempt CEO hires at and past the cap; the
    // exemption lifts ONLY the cap — every other gate still binds,
    // and a non-exempt CEO at the cap is still refused.
    @Test void exemptCeoHiresAtCap(){ assertNull(CompanyEmploymentMath.hireCheck(true,true,false,false,"PLAYER",true,false,"WORKER","FARMER","ACTIVE",10,10,true)); }
    @Test void exemptCeoHiresPastCap(){ assertNull(CompanyEmploymentMath.hireCheck(true,true,false,false,"PLAYER",true,false,"WORKER","FARMER","ACTIVE",25,10,true)); }
    @Test void exemptCeoStillBoundByOtherGates(){ assertEquals("not-active", CompanyEmploymentMath.hireCheck(true,true,false,false,"PLAYER",true,false,"WORKER","FARMER","ON_STRIKE",25,10,true)); assertEquals("not-ceo", CompanyEmploymentMath.hireCheck(true,false,false,false,"PLAYER",true,false,"WORKER","FARMER","ACTIVE",25,10,true)); }
    @Test void nonExemptCeoStillRefusedAtCap(){ assertEquals("company-cap", CompanyEmploymentMath.hireCheck(true,true,false,false,"PLAYER",true,false,"WORKER","FARMER","ACTIVE",10,10,false)); }
    // Fire: the CEO releases his own company's employee back to his faction.
    @Test void fireAllowed(){ assertNull(CompanyEmploymentMath.fireCheck(true,true,false,false,"COMPANY",true,true,"ACTIVE")); }
    @Test void fireHookDownRefusesFirst(){ assertEquals("companies-off", CompanyEmploymentMath.fireCheck(false,false,false,false,"PLAYER",false,false,"ACTIVE")); }
    @Test void fireNonEmployeeRefused(){ assertEquals("not-employed", CompanyEmploymentMath.fireCheck(true,true,false,false,"FACTION",false,true,"ACTIVE")); }
    @Test void fireOtherCompanyRefused(){ assertEquals("not-your-company", CompanyEmploymentMath.fireCheck(true,false,false,false,"COMPANY",false,true,"ACTIVE")); }
    @Test void fireNonCeoRefused(){ assertEquals("not-ceo", CompanyEmploymentMath.fireCheck(true,false,false,false,"COMPANY",true,true,"ACTIVE")); }
    @Test void fireNpcCompanyRefused(){ assertEquals("npc-company", CompanyEmploymentMath.fireCheck(true,true,true,false,"COMPANY",true,true,"ACTIVE")); }
    @Test void fireStateCompanyRefused(){ assertEquals("state-company", CompanyEmploymentMath.fireCheck(true,true,false,true,"COMPANY",true,true,"ACTIVE")); }
    @Test void fireGoneRefused(){ assertEquals("gone", CompanyEmploymentMath.fireCheck(true,true,false,false,"COMPANY",true,true,"DEAD")); assertEquals("gone", CompanyEmploymentMath.fireCheck(true,true,false,false,"COMPANY",true,true,"QUIT")); }
    @Test void fireFactionlessCeoRefused(){ assertEquals("no-faction", CompanyEmploymentMath.fireCheck(true,true,false,false,"COMPANY",true,false,"ACTIVE")); }
    @Test void fireUnpaidWorkerStillAllowed(){ assertNull(CompanyEmploymentMath.fireCheck(true,true,false,false,"COMPANY",true,true,"UNPAID_WARNING")); }
}
