package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*; import java.util.List;
class TraditionModifiersTest {
    // Audit E-2 wiring: the tradition layer sits in ModifierStack between doctrine and company.
    @Test void bountifulHarvestCutsFoodDrawThroughTheStack(){
        var layers = List.of(TraditionModifiers.layerFor(List.of("bountiful_harvest"), 0.9, 0.9));
        var r = ModifierStack.resolve(0.28, 10, Traits.NONE, "farmer", layers);
        assertEquals(0.9, r.foodMult(), 0.001, "Bountiful Harvest must produce the x0.9 food draw through modifiersFor's stack");
    }
    @Test void noTraditionLeavesFoodDrawUntouched(){
        var layers = List.of(TraditionModifiers.layerFor(List.of(), 0.9, 0.9));
        var r = ModifierStack.resolve(0.28, 10, Traits.NONE, "farmer", layers);
        assertEquals(1.0, r.foodMult(), 0.001);
        var other = List.of(TraditionModifiers.layerFor(List.of("seafaring"), 0.9, 0.9));
        assertEquals(1.0, ModifierStack.resolve(0.28, 10, Traits.NONE, "farmer", other).foodMult(), 0.001,
                "an unrelated tradition must not touch the food draw");
    }
    @Test void hallOfTheDeadSlowsStrikesInsideTheClamp(){
        var layers = List.of(TraditionModifiers.layerFor(List.of("hall_of_the_dead"), 0.9, 0.9));
        var r = ModifierStack.resolve(0.28, 10, Traits.NONE, "guard", layers);
        assertEquals(0.9, r.strikeSpeedMult(), 0.001);
        assertEquals(1.0, r.foodMult(), 0.001);
    }
    @Test void traditionLayerIsNeutralOnMoneyTerms(){
        var layer = TraditionModifiers.layerFor(List.of("bountiful_harvest", "hall_of_the_dead", "archivists"), 0.9, 0.9);
        assertEquals(1.0, layer.wageMult(), 0.001); assertEquals(1.0, layer.rateMult(), 0.001);
        assertEquals(1.0, layer.taxMult(), 0.001); assertEquals(1.0, layer.xpMult(), 0.001);
    }
    @Test void archivistsEducationAndHallAuraAndBountifulPlague(){
        assertEquals(1.15, TraditionModifiers.educationGainMult(List.of("archivists"), 1.15), 0.001);
        assertEquals(1.0, TraditionModifiers.educationGainMult(List.of("seafaring"), 1.15), 0.001);
        assertEquals(1.25, TraditionModifiers.veteranAuraMult(List.of("hall_of_the_dead"), 1.25), 0.001);
        assertEquals(1.0, TraditionModifiers.veteranAuraMult(List.of(), 1.25), 0.001);
        assertEquals(0.75, TraditionModifiers.plaguePropensityMult(List.of("bountiful_harvest"), 0.75), 0.001);
        assertEquals(1.0, TraditionModifiers.plaguePropensityMult(List.of("archivists"), 0.75), 0.001);
    }
    @Test void traditionIdsAreCaseInsensitive(){
        assertTrue(TraditionModifiers.holds(List.of("BOUNTIFUL_HARVEST"), TraditionModifiers.BOUNTIFUL_HARVEST));
        assertFalse(TraditionModifiers.holds(null, TraditionModifiers.BOUNTIFUL_HARVEST));
    }
}
