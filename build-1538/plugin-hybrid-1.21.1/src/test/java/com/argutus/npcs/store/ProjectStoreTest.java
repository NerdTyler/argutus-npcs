package com.argutus.npcs.store;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ProjectStoreTest {

    @Test void projectRecRoundTrips() {
        var r = new ProjectStore.ProjectRec();
        r.id = "p1"; r.type = "GREAT_WORK"; r.hostFaction = "f1"; r.hostName = "Argutus";
        r.partners.addAll(List.of("f1", "f2")); r.shares.put("f1", 0.6); r.shares.put("f2", 0.4);
        r.state = "ACTIVE"; r.stage = 2; r.progress = 3.5;
        r.dedication = "The Forge of Saint Gord"; r.dedicationHistory.add("1: (unnamed) -> The Forge of Saint Gord");
        r.originalBuilder = "f1"; r.originalBuilderName = "Argutus";
        r.contractorCompany = "c1"; r.greatWorkClazz = "MASTERWORK"; r.mintResult = "LEDGERED";
        var back = ProjectStore.ProjectRec.fromMap(r.toMap());
        assertEquals("GREAT_WORK", back.type);
        assertEquals(List.of("f1", "f2"), back.partners);
        assertEquals(0.6, back.shares.get("f1"));
        assertEquals(2, back.stage); assertEquals(3.5, back.progress);
        assertEquals("The Forge of Saint Gord", back.dedication);
        assertEquals(1, back.dedicationHistory.size());
        assertEquals("c1", back.contractorCompany);
        assertEquals("LEDGERED", back.mintResult);
    }

    @Test void prePhase10SavesLoadClean() {
        var back = ProjectStore.ProjectRec.fromMap(Map.of("id", "old", "type", "WALLS"));
        assertEquals("DRAFT", back.state);
        assertTrue(back.partners.isEmpty());
    }
}
