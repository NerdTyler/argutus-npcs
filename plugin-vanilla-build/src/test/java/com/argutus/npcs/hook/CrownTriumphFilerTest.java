package com.argutus.npcs.hook;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*; import java.util.UUID;
class CrownTriumphFilerTest {
    /** Crown-shaped stub: EXACTLY the plugin-class append ArgutusCrown offers — (UUID, String eventClass, String context). */
    public static class CrownShaped {
        UUID gotFaction; String gotClass; String gotContext; boolean accept = true;
        public boolean recordLegitimacyEvent(UUID factionId, String eventClass, String context) {
            gotFaction = factionId; gotClass = eventClass; gotContext = context; return accept;
        }
    }
    /** The pre-fix shape: only the old (UUID,int,String) door exists — the filer must NOT match it. */
    public static class OldShaped {
        boolean called = false;
        public boolean recordLegitimacyEvent(UUID factionId, int delta, String label) { called = true; return true; }
    }
    /** Manager-door stub: plugin class refuses the class, manager files it sized. */
    public static class SizedManager {
        UUID gotFaction; String gotCause; double gotSize;
        public boolean fileLegitimacyEvent(UUID factionId, String cause, double size) {
            gotFaction = factionId; gotCause = cause; gotSize = size; return true;
        }
    }
    public static class RefusingPlugin {
        final SizedManager mgr = new SizedManager();
        public boolean recordLegitimacyEvent(UUID factionId, String eventClass, String context) { return false; }
        public SizedManager manager() { return mgr; }
    }

    @Test void filesThroughTheRealThreeStringSignature(){
        var stub = new CrownShaped(); UUID fid = UUID.randomUUID();
        assertTrue(CrownTriumphFiler.file(stub, fid, 4, "Cathedral completed by Argutus"));
        assertEquals(fid, stub.gotFaction);
        assertEquals(CrownTriumphFiler.TRIUMPH_CLASS, stub.gotClass, "first string is the event CLASS (kind/category)");
        assertTrue(stub.gotContext.contains("Cathedral completed by Argutus"), "second string is the context text");
        assertTrue(stub.gotContext.contains("+4"));
    }
    @Test void oldIntSignatureIsNotMatched(){
        var stub = new OldShaped();
        assertFalse(CrownTriumphFiler.file(stub, UUID.randomUUID(), 4, "x"),
                "the (UUID,int,String) shape that caused F-8 must never be invoked");
        assertFalse(stub.called);
    }
    @Test void refusedClassFallsBackToTheSizedManagerDoor(){
        var stub = new RefusingPlugin(); UUID fid = UUID.randomUUID();
        assertTrue(CrownTriumphFiler.file(stub, fid, 4, "Walls completed"));
        assertEquals(fid, stub.mgr.gotFaction);
        assertEquals(4.0, stub.mgr.gotSize, 0.001);
    }
    @Test void nothingAvailableReturnsFalse(){
        assertFalse(CrownTriumphFiler.file(new Object(), UUID.randomUUID(), 4, "x"));
        assertFalse(CrownTriumphFiler.file(null, UUID.randomUUID(), 4, "x"));
    }
}
