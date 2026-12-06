package com.argutus.npcs.hook;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;

/**
 * §67 (1.5.25) delivery-rail pins: the Director-contract stamp resolves
 * Contract.stampDelivery(String, String) in its OWN seam — a pre-1.3.4
 * Companies jar (no such method) must yield null, never a hook failure,
 * and a null method must be a silent no-op.
 */
class CompaniesHookStampTest {
    /** Companies 1.3.4 shape: the stamp door exists and records its arguments. */
    public static class NewShaped {
        String gotOrigin; String gotPoint;
        public void stampDelivery(String originTown, String deliveryPoint) { gotOrigin = originTown; gotPoint = deliveryPoint; }
    }
    /** Pre-1.3.4 shape: no stamp door at all. */
    public static class OldShaped {
        public void postDeliveryContract() { }
    }

    @Test void resolvesOnThe134Shape(){
        assertNotNull(CompaniesHook.findStampDelivery(NewShaped.class),
                "the 1.3.4 Contract shape must resolve the stamp");
    }
    @Test void missingOnTheOldShapeIsNullNotFailure(){
        assertNull(CompaniesHook.findStampDelivery(OldShaped.class),
                "old-jar tolerance: a missing stamp method is null, and the hook lives on");
    }
    @Test void applyStampPassesTheStoreStringsThrough(){
        var stub = new NewShaped();
        var m = CompaniesHook.findStampDelivery(NewShaped.class);
        assertTrue(CompaniesHook.applyStamp(m, stub, "Argutus", "world;100;64;-200"));
        assertEquals("Argutus", stub.gotOrigin);
        assertEquals("world;100;64;-200", stub.gotPoint, "the TownStore value passes through as-is — Companies parses for display");
    }
    @Test void applyStampWithNullMethodIsASilentNoOp(){
        var stub = new NewShaped();
        assertFalse(CompaniesHook.applyStamp(null, stub, "Argutus", "world;0;0;0"));
        assertNull(stub.gotOrigin, "nothing was stamped");
    }
}
