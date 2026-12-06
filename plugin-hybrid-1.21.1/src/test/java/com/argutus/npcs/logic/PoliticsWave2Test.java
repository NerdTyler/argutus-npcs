package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Phase 9 wave 2 (SPEC §25.9/§25.10/§26): franchise table, the tally with NO PLAYER PRIVILEGE, coup shifts, ideology runtime helpers. */
class PoliticsWave2Test {

    @Test void franchiseTable() {
        // All-member governments
        assertEquals(PoliticsMath.Franchise.ALL, PoliticsMath.franchiseFor("republic", "RECRUIT", false));
        assertEquals(PoliticsMath.Franchise.ALL, PoliticsMath.franchiseFor("collective", "MEMBER", false));
        assertEquals(PoliticsMath.Franchise.ALL, PoliticsMath.franchiseFor("anarchist", "MEMBER", false));
        // Technocracy: skill-score electorate
        assertEquals(PoliticsMath.Franchise.COUNCIL_SCORE, PoliticsMath.franchiseFor("technocracy", "MEMBER", false));
        // Feudal: officers+
        assertEquals(PoliticsMath.Franchise.NONE, PoliticsMath.franchiseFor("feudal", "MEMBER", false));
        assertEquals(PoliticsMath.Franchise.OFFICERS, PoliticsMath.franchiseFor("feudal", "OFFICER", false));
        // Theocracy: state faith only (faith present)
        assertEquals(PoliticsMath.Franchise.STATE_FAITH, PoliticsMath.franchiseFor("theocracy", "MEMBER", true));
        assertEquals(PoliticsMath.Franchise.NONE, PoliticsMath.franchiseFor("theocracy", "LEADER", false));
        // Theocracy WITHOUT Faith: fallback officer+
        assertEquals(PoliticsMath.Franchise.OFFICERS, PoliticsMath.franchiseFor("theocracy", "OFFICER", false, false, ""));
        assertEquals(PoliticsMath.Franchise.NONE, PoliticsMath.franchiseFor("theocracy", "MEMBER", true, false, ""));
        // Junta: enlisted officers Lieutenant+ via the military ladder; §25.2 rank fallback when no military record
        assertEquals(PoliticsMath.Franchise.OFFICERS, PoliticsMath.franchiseFor("junta", "MEMBER", false, true, "LIEUTENANT"));
        assertEquals(PoliticsMath.Franchise.NONE, PoliticsMath.franchiseFor("junta", "OFFICER", false, true, "SERGEANT"));
        assertEquals(PoliticsMath.Franchise.OFFICERS, PoliticsMath.franchiseFor("junta", "OFFICER", false, true, ""));
        // NO ballots exist at all:
        for (String gov : new String[]{"fascist", "monarchy", "warband"})
            assertEquals(PoliticsMath.Franchise.NONE, PoliticsMath.franchiseFor(gov, "LEADER", true), gov);
    }

    @Test void tallyBlocsFirstPlayersAddedNoPrivilege() {
        // Citizens outvote the players 30-10 against the players' unanimous 3: the citizens' result STANDS.
        var r = PoliticsMath.tally(Map.of("KEEP", 30, "CHANGE", 10), Map.of("CHANGE", 3), 2);
        assertEquals("KEEP", r.winner());
        assertTrue(r.citizensPrevailed());
        assertEquals(40, r.citizenVotes());
        assertEquals(3, r.playerVotes());
        assertEquals(2, r.abstentions()); // abstentions counted as abstentions, never assigned
        assertEquals(13, (int) r.totals().get("CHANGE")); // players added AFTER blocs: 10 citizens + 3 players
        // Players CAN swing a close one — that is the point of recruiting them.
        var close = PoliticsMath.tally(Map.of("KEEP", 20, "CHANGE", 19), Map.of("CHANGE", 3), 0);
        assertEquals("CHANGE", close.winner());
        assertFalse(close.citizensPrevailed());
        // A player's ballot is exactly one vote: 1 player never outweighs 2 citizens.
        var one = PoliticsMath.tally(Map.of("A", 2, "B", 0), Map.of("B", 1), 0);
        assertEquals("A", one.winner());
    }

    @Test void coupShiftAndChallenge() {
        assertEquals("junta", PoliticsMath.governmentAfterCoup("republic", true, true));
        assertEquals("republic", PoliticsMath.governmentAfterCoup("republic", false, true));
        assertEquals("republic", PoliticsMath.governmentAfterCoup("republic", true, false)); // shift not allowed
        assertEquals("monarchy", PoliticsMath.governmentAfterCoup("monarchy", true, true)); // outside the shift set
        assertTrue(PoliticsMath.challengeSucceeds(10, 1, 0.5));
        assertFalse(PoliticsMath.challengeSucceeds(1, 10, 0.5));
        assertEquals(14, PoliticsMath.scheduledIntervalDays("republic", 14, 21, 7));
        assertEquals(0, PoliticsMath.scheduledIntervalDays("monarchy", 14, 21, 7)); // event-driven only
        assertEquals(7, PoliticsMath.scheduledIntervalDays("anarchist", 14, 21, 7)); // rotating spokesperson flavor
    }

    @Test void splitMeterComposition() {
        assertEquals(0.0, PoliticsMath.splitMeter(0, 0, 0), 1e-9);
        assertTrue(PoliticsMath.splitMeter(1, 1, 1) > 0.99);
        assertTrue(PoliticsMath.splitMeter(0.9, 0, 0) < PoliticsMath.splitMeter(0.9, 0.9, 0.9));
    }

    @Test void ideologyRuntimeHelpers() {
        // No channel, no campaign.
        assertEquals(0, IdeologyPressure.channelBonusFor("NONE"), 1e-9);
        assertEquals(0, IdeologyPressure.channelBonusFor(null), 1e-9);
        assertFalse(IdeologyPressure.channelExists(""));
        assertTrue(IdeologyPressure.channelBonusFor("SUBWAY") > IdeologyPressure.channelBonusFor("TUNNEL"));
        // Cost scales with target population + distance.
        assertTrue(IdeologyPressure.campaignDailyCost(20, 1000, 1.5, 2) > IdeologyPressure.campaignDailyCost(5, 100, 1.5, 2));
        // applyDrift conserves the total and moves share to the pushed ideology.
        Map<String, Double> d = new LinkedHashMap<>(Map.of("republic", 90.0, "collective", 10.0));
        var out = IdeologyPressure.applyDrift(d, "collective", 10);
        assertEquals(20.0, out.get("collective"), 0.01);
        assertEquals(100.0, out.values().stream().mapToDouble(Double::doubleValue).sum(), 0.01);
        // Defenses cut incoming drift; censorship strongest for fascist/junta/theocracy; republic pays liberty.
        assertTrue(IdeologyPressure.defenseFactor(0, false, true, "fascist") < IdeologyPressure.defenseFactor(0, false, true, "republic"));
        assertTrue(IdeologyPressure.defenseFactor(50, true, true, "junta") < 0.3);
        assertEquals(0.15, IdeologyPressure.censorshipStrikeRisk("republic", true), 1e-9);
        assertEquals(0.0, IdeologyPressure.censorshipStrikeRisk("junta", true), 1e-9);
        // Purges halve-ish the target sympathy at full intensity.
        assertEquals(25.0, IdeologyPressure.purgeDrop(50, 1.0), 1e-9);
        // HARD RULE re-checked at this layer too: player factions never flip, stages cap at S3.
        assertFalse(IdeologyPressure.flipEligible(95, true, true));
        assertEquals(IdeologyPressure.Stage.PRESSURE, IdeologyPressure.effectiveStage(95, true));
        assertEquals(IdeologyPressure.Stage.FLIP_READY, IdeologyPressure.effectiveStage(95, false));
    }

    @Test void personaSteeringValues() {
        // The Director reads persona each cycle: MISER hoards + breaks pacts, POPULIST opens migration, MERCHANT drops tolls.
        assertTrue(PoliticsMath.personaEffects(PoliticsMath.Persona.POPULIST).migrationOpennessMult() > 1.0);
        assertTrue(PoliticsMath.personaEffects(PoliticsMath.Persona.MISER).migrationOpennessMult() < 1.0);
        assertEquals(PoliticsMath.Persona.BUILDER, PoliticsMath.personaForRoll(0));
        assertEquals(PoliticsMath.Persona.MISER, PoliticsMath.personaForRoll(3));
    }
}
