package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
class TraitsTest {
    @Test void lookupCaseInsensitive(){ assertEquals(Traits.STRONG, Traits.byName("strong")); }
    @Test void unknownFallsBackNone(){ assertEquals(Traits.NONE, Traits.byName("bogus")); }
    @Test void loyalHasGrace(){ assertEquals(1, Traits.LOYAL.strikeGraceDays); }
}
