package com.argutus.npcs.logic;

import com.argutus.npcs.model.Town;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static com.argutus.npcs.logic.FactionDirectorMath.*;

/**
 * §44 (1.5.9): the per-TOWN Faction AI switch. The gate predicate
 * takes the DECIDING TOWN's flag (Tyler's ruling is city-by-city):
 * OFF blocks that town's Director decisions at every mandate level,
 * ON preserves the mandate's behaviour exactly — and one town's OFF
 * never touches a sibling town's ON.
 */
class DirectorAiTest {

    @Test void offTownBlocksAtEveryMandate() {
        for (Mandate m : Mandate.values())
            assertFalse(aiDecides(false, m), "an AI-OFF town must get no Director decisions at mandate " + m);
    }

    @Test void onTownPreservesTheMandateExactly() {
        assertFalse(aiDecides(true, Mandate.OFF));      // the mandate still rules: OFF decides nothing
        assertTrue(aiDecides(true, Mandate.ADVISOR));
        assertTrue(aiDecides(true, Mandate.STEWARD));
        assertTrue(aiDecides(true, Mandate.VICEROY));
    }

    /** The two-town case, explicitly: capital OFF, sibling ON, same faction, same mandate. */
    @Test void siblingTownsDecideIndependently() {
        Town capital = new Town();
        capital.name = "Argutus";
        capital.capital = true;
        capital.aiEnabled = false;
        Town sibling = new Town();
        sibling.name = "New Town";
        sibling.aiEnabled = true;
        assertFalse(aiDecides(capital.aiEnabled, Mandate.VICEROY),
                "the capital's OFF blocks the capital-seated steps even at VICEROY");
        assertTrue(aiDecides(sibling.aiEnabled, Mandate.VICEROY),
                "the sibling town's ON proceeds under the same mandate, untouched by the capital's OFF");
        assertTrue(aiDecides(sibling.aiEnabled, Mandate.STEWARD));
        assertFalse(aiDecides(capital.aiEnabled, Mandate.STEWARD));
    }

    @Test void townFlagDefaultsOn() {
        assertTrue(new Town().aiEnabled, "a fresh town record starts ON — pre-1.5.9 behaviour");
    }

    @Test void townFlagRoundTrips() {
        Town t = new Town();
        t.id = "town-1";
        t.factionId = "fac-1";
        t.name = "New Town";
        t.aiEnabled = false;
        Town back = Town.fromMap(t.toMap());
        assertFalse(back.aiEnabled, "an OFF switch must survive the save/load round-trip");
        t.aiEnabled = true;
        assertTrue(Town.fromMap(t.toMap()).aiEnabled, "an ON switch must survive the save/load round-trip");
    }

    @Test void pre159TownsLoadAsOn() {
        Town t = new Town();
        t.id = "town-1";
        t.factionId = "fac-1";
        t.name = "Old Town";
        t.aiEnabled = false; // prove the absent key, not the field default, decides
        Map<String, Object> m = t.toMap();
        m.remove("ai-enabled");
        Town back = Town.fromMap(m); // absent key: ON, no error — every pre-1.5.9 town behaves as before
        assertTrue(back.aiEnabled);
    }
}
