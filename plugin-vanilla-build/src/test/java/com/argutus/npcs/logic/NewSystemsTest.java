package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** Tests for the 1.0.0 runtime logic: LocRef, Names, WorkMath, Templates, AtrocityMath, DreadMath, DeathPurse, MigrationMath. */
class NewSystemsTest {

    // ---------- LocRef ----------
    @Test void locRefRoundTrip() {
        String ref = LocRef.encode("world", 12, 64, -30);
        assertEquals("world;12;64;-30", ref);
        String[] p = LocRef.decode(ref);
        assertEquals("world", p[0]);
        assertEquals(64, Integer.parseInt(p[2]));
        assertTrue(LocRef.valid(ref));
        assertFalse(LocRef.valid("junk"));
        assertFalse(LocRef.valid(null));
        assertEquals(5.0, LocRef.distance("w;0;0;0", "w;3;0;4"), 0.001); // 3-4-5 in the horizontal plane
        assertTrue(LocRef.distance("w;0;0;0", "w;0;99;0") > 98); // vertical counts too (3D)
        assertEquals(Double.MAX_VALUE, LocRef.distance("w;0;0;0", "nether;0;0;0"));
    }

    // ---------- Names ----------
    @Test void namesAreDeterministicAndRacial() {
        for (String race : Names.RACES) {
            String n = Names.pickName(race, 42L);
            assertNotNull(n);
            assertEquals(n, Names.pickName(race, 42L));
        }
        String company = Names.companyName("Branna", "miner", 7L);
        assertTrue(company.startsWith("Branna"));
        assertTrue(company.contains("Mining"));
    }

    // ---------- WorkMath ----------
    @Test void workMathRates() {
        assertEquals(320, WorkMath.actionCooldownTicks(0.25)); // 4s player cadence at 25% = 16s
        assertEquals(160, WorkMath.actionCooldownTicks(0.5));
        assertEquals(600, WorkMath.builderPlacementTicks(120, 1.0));
        assertEquals(0.336, WorkMath.fisherCatchChance(0.28), 0.001);
        assertEquals(0.6, WorkMath.fisherCatchChance(2.0), 0.001); // hard ceiling
    }

    // ---------- Templates ----------
    @Test void templatesHaveFloorWallsRoof() {
        var layout = Templates.layout("CITIZEN_HOUSE", "republic");
        assertTrue(layout.size() > 50);
        assertTrue(layout.stream().anyMatch(s -> s.endsWith(",OAK_PLANKS")));
        assertEquals(layout.size(), Templates.blockCount("CITIZEN_HOUSE", "republic"));
        var stall = Templates.layout("MARKET_STALL", "anarchist");
        assertFalse(stall.isEmpty());
        int[] fp = Templates.footprint("TOWN_HALL");
        assertEquals(9, fp[0]);
    }

    // ---------- AtrocityMath ----------
    @Test void reparationHalvesWithinWindow() {
        assertEquals(250, AtrocityMath.reparation(250, 0), 0.001);
        assertEquals(125, AtrocityMath.reparation(250, 1), 0.001);
        assertEquals(62.5, AtrocityMath.reparation(250, 2), 0.001);
        assertEquals(0, AtrocityMath.reparation(0, 3), 0.001);
    }

    @Test void infamyDecaysOnePerPeriod() {
        long now = 100 * 86_400_000L;
        assertEquals(3, AtrocityMath.decayedInfamy(3, now, now, 7));
        assertEquals(2, AtrocityMath.decayedInfamy(3, now - 7 * 86_400_000L, now, 7));
        assertEquals(0, AtrocityMath.decayedInfamy(2, now - 30 * 86_400_000L, now, 7));
        assertTrue(AtrocityMath.isOutlaw(3, 3));
        assertFalse(AtrocityMath.isOutlaw(2, 3));
    }

    @Test void atrocityDefinition() {
        assertTrue(AtrocityMath.isAtrocity(false, false, false, false, false));
        assertFalse(AtrocityMath.isAtrocity(true, false, false, false, false));  // guard = combatant
        assertFalse(AtrocityMath.isAtrocity(false, true, false, false, false));  // own NPC
        assertFalse(AtrocityMath.isAtrocity(false, false, true, false, false));  // outlaw's people unprotected
        assertTrue(AtrocityMath.isAtrocity(false, false, false, false, true));   // war alone does not exempt by default
        assertFalse(AtrocityMath.isAtrocity(false, false, false, true, true));   // exemption toggle + war
    }

    // ---------- DreadMath ----------
    @Test void dreadBuffCapsAtTenPercent() {
        assertEquals(0.0, DreadMath.rateBonus(0), 0.001);
        assertEquals(0.06, DreadMath.rateBonus(3), 0.001);
        assertEquals(0.10, DreadMath.rateBonus(5), 0.001);
        assertEquals(0.10, DreadMath.rateBonus(50), 0.001);
    }

    @Test void dreadStrikeInvertsPastThreshold() {
        assertEquals(1.0, DreadMath.strikeMult(0, 3), 0.001);
        assertTrue(DreadMath.strikeMult(3, 3) < 1.0);            // fear suppresses
        assertEquals(0.6, DreadMath.strikeMult(20, 20), 0.001);  // suppression floor (at threshold)
        assertEquals(1.25, DreadMath.strikeMult(4, 3), 0.001);   // inversion: x1.25 per excess
        assertEquals(1.5625, DreadMath.strikeMult(5, 3), 0.001);
    }

    @Test void dreadThresholdsAndTyrant() {
        assertEquals(5, DreadMath.effectiveThreshold(3, "fascist"));
        assertEquals(5, DreadMath.effectiveThreshold(3, "junta"));
        assertEquals(2, DreadMath.effectiveThreshold(3, "republic"));
        assertEquals(2, DreadMath.effectiveThreshold(3, "collective"));
        assertEquals(3, DreadMath.effectiveThreshold(3, "monarchy"));
        assertTrue(DreadMath.isTyrant(6, DreadMath.effectiveTyrantAt(6, "monarchy")));
        assertFalse(DreadMath.isTyrant(6, DreadMath.effectiveTyrantAt(6, "fascist"))); // fascist tyrant line is 8
        assertEquals(1.25, DreadMath.hireFeeMult(4, 3), 0.001);
        assertEquals(2, DreadMath.decayed(3));
        assertEquals(0, DreadMath.decayed(0));
    }

    // ---------- DeathPurse ----------
    @Test void waterfallGovernmentTable() {
        assertEquals(0.5, DeathPurse.estatePercent("fascist"), 0.001);
        assertEquals(0.6, DeathPurse.estatePercent("feudal"), 0.001);
        assertEquals(1.0, DeathPurse.estatePercent("collective"), 0.001);
        assertEquals(0.0, DeathPurse.estatePercent("anarchist"), 0.001);
        assertEquals(0.1, DeathPurse.estatePercent("oligarchy"), 0.001);
    }

    @Test void waterfallFallbackOrder() {
        // crew first
        var r1 = DeathPurse.distribute(1000, "republic", true, 10, false, 2.0,
                List.of("NPC:a", "NPC:b"), List.of("NPC:c"), "PLAYER:x");
        assertEquals(10, r1.funeralBurn(), 0.001);
        assertEquals(198, r1.estate(), 0.001); // 20% of 990
        assertEquals(2, r1.household().size());
        assertEquals(396, r1.household().get(0).amount(), 0.001);
        // citizens next
        var r2 = DeathPurse.distribute(1000, "republic", true, 10, false, 2.0,
                List.of(), List.of("NPC:c"), "PLAYER:x");
        assertEquals(1, r2.household().size());
        assertEquals("NPC:c", r2.household().get(0).recipientKey());
        // owner last
        var r3 = DeathPurse.distribute(1000, null, false, 10, false, 2.0,
                List.of(), List.of(), "PLAYER:x");
        assertEquals(0, r3.estate(), 0.001);
        assertEquals(990, r3.household().get(0).amount(), 0.001);
        // nobody: burns, and conservation still holds
        var r4 = DeathPurse.distribute(1000, "anarchist", true, 10, false, 2.0,
                List.of(), List.of(), null);
        assertEquals(990, r4.burnedRemainder(), 0.001);
        assertTrue(r4.household().isEmpty());
    }

    @Test void waterfallDreadFuneralDoubles() {
        var r = DeathPurse.distribute(100, "monarchy", true, 10, true, 2.0, List.of(), List.of(), "PLAYER:x");
        assertEquals(20, r.funeralBurn(), 0.001);
    }

    @Test void waterfallConservationRandomized() {
        Random rnd = new Random(99);
        String[] govs = {"fascist", "feudal", "monarchy", "junta", "theocracy", "technocracy", "republic", "oligarchy", "collective", "warband", "anarchist", null};
        for (int i = 0; i < 500; i++) {
            double purse = rnd.nextDouble() * 5000;
            var r = DeathPurse.distribute(purse, govs[rnd.nextInt(govs.length)], rnd.nextBoolean(), 10,
                    rnd.nextBoolean(), 2.0,
                    rnd.nextBoolean() ? List.of("NPC:a", "NPC:b", "NPC:c") : List.of(),
                    rnd.nextBoolean() ? List.of("NPC:d") : List.of(),
                    rnd.nextBoolean() ? "PLAYER:x" : null);
            double out = r.funeralBurn() + r.estate() + r.burnedRemainder()
                    + r.household().stream().mapToDouble(DeathPurse.Share::amount).sum();
            assertEquals(purse, out, 0.011, "conservation failed at purse " + purse);
        }
    }

    // ---------- MigrationMath ----------
    @Test void exitMultipliers() {
        assertEquals(2.0, MigrationMath.exitMultiplier("anarchist", false), 0.001);
        assertEquals(1.5, MigrationMath.exitMultiplier("republic", false), 0.001);
        assertEquals(0.5, MigrationMath.exitMultiplier("theocracy", false), 0.001);
        assertEquals(0.25, MigrationMath.exitMultiplier("theocracy", true), 0.001); // cursed binds hardest
        assertEquals(0.35, MigrationMath.exitMultiplier("feudal", false), 0.001);
        assertEquals(0.15, MigrationMath.exitMultiplier("warband", false), 0.001);
        assertFalse(MigrationMath.mayMigrate("warband", false));
        assertTrue(MigrationMath.mayMigrate("warband", true));
        assertTrue(MigrationMath.mayMigrate("republic", false));
    }

    @Test void migrationChanceTraits() {
        assertEquals(0.5, MigrationMath.migrateChance(0.5, "collective", false, "NONE"), 0.001);
        assertEquals(0.25, MigrationMath.migrateChance(0.5, "collective", false, "LOYAL"), 0.001);
        assertEquals(0.95, MigrationMath.migrateChance(0.5, "anarchist", false, "RESTLESS"), 0.001); // capped
    }

    @Test void destinationScoring() {
        var good = new MigrationMath.DestFacts(1.0, 1.0, 0, 2, 100, 0);
        var bad = new MigrationMath.DestFacts(0.0, 0.0, 6, 0, 5000, 0);
        assertTrue(MigrationMath.destinationScore(good, false) > MigrationMath.destinationScore(bad, false));
        var wagey = new MigrationMath.DestFacts(0.5, 0.5, 0, 1, 0, 1.0);
        assertTrue(MigrationMath.destinationScore(wagey, true) > MigrationMath.destinationScore(wagey, false)); // oligarchy doubles wage pull
    }

    @Test void acceptanceRules() {
        assertTrue(MigrationMath.accepts(false, "elf", null, false, true));
        assertFalse(MigrationMath.accepts(false, "elf", null, false, false)); // no room
        assertFalse(MigrationMath.accepts(false, "elf", null, true, true));   // at war with origin
        assertFalse(MigrationMath.accepts(true, "elf", "demon", false, true)); // ethnostate mismatch
        assertTrue(MigrationMath.accepts(true, "demon", "demon", false, true));
    }

    @Test void effectiveRaceTagSubraceUnity() {
        assertEquals("DWARF", MigrationMath.effectiveRaceTag("DWARF", ""));
        assertEquals("DWARF", MigrationMath.effectiveRaceTag("DWARF", "  "));
        assertEquals("DWARF", MigrationMath.effectiveRaceTag("DWARF", null));
        assertEquals("VAMPIRE", MigrationMath.effectiveRaceTag("DWARF", "VAMPIRE"));
        assertEquals("HUMAN", MigrationMath.effectiveRaceTag("HUMAN", null));
    }

    @Test void acceptanceUsesEffectiveRaceTag() {
        String vampireTag = MigrationMath.effectiveRaceTag("DWARF", "VAMPIRE"); // turned dwarf reads VAMPIRE
        assertTrue(MigrationMath.accepts(true, vampireTag, "VAMPIRE", false, true));
        assertFalse(MigrationMath.accepts(true, vampireTag, "DWARF", false, true));
        String plainTag = MigrationMath.effectiveRaceTag("DWARF", "");
        assertTrue(MigrationMath.accepts(true, plainTag, "DWARF", false, true));
        assertFalse(MigrationMath.accepts(true, plainTag, "VAMPIRE", false, true));
    }

    @Test void companyRelocationAndCooldown() {
        assertTrue(MigrationMath.companyRelocationEligible(true, false, 0, 3, false, false));
        assertTrue(MigrationMath.companyRelocationEligible(false, false, 3, 3, false, false));
        assertFalse(MigrationMath.companyRelocationEligible(false, false, 2, 3, false, false));
        assertTrue(MigrationMath.cooldownActive(1000, 1000 + 3 * 86_400_000L, 7));
        assertFalse(MigrationMath.cooldownActive(1000, 1000 + 8 * 86_400_000L, 7));
    }
}
