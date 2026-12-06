package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
class DeliveryMathTest {
    @Test void proportionalPaymentScales(){ assertEquals(50.0, DeliveryMath.proportionalPayment(200, 32, 128), 0.001); assertEquals(200.0, DeliveryMath.proportionalPayment(200, 128, 128), 0.001); }
    @Test void overDeliveryNeverPaysPastEscrow(){ assertEquals(200.0, DeliveryMath.proportionalPayment(200, 999, 128), 0.001); }
    @Test void batchPaymentIsIncremental(){ assertEquals(50.0, DeliveryMath.batchPayment(200, 0, 32, 128), 0.001); assertEquals(50.0, DeliveryMath.batchPayment(200, 50, 64, 128), 0.001); assertEquals(0.0, DeliveryMath.batchPayment(200, 100, 64, 128), 0.001); }
    @Test void completionAndRefund(){ assertTrue(DeliveryMath.isComplete(128,128)); assertFalse(DeliveryMath.isComplete(64,128)); assertEquals(150.0, DeliveryMath.expiryRefund(200, 50), 0.001); }
    @Test void urgencyTiers(){ assertEquals(1.00, DeliveryMath.urgencyMultiplier(0), 0.001); assertEquals(1.15, DeliveryMath.urgencyMultiplier(1), 0.001); assertEquals(1.35, DeliveryMath.urgencyMultiplier(2), 0.001); assertEquals(1.60, DeliveryMath.urgencyMultiplier(3), 0.001); assertEquals(1.60, DeliveryMath.urgencyMultiplier(99), 0.001); }
    @Test void contractPriceAppliesPremium(){ assertEquals(270.0, DeliveryMath.contractPrice(200, 2), 0.001); assertEquals(200.0, DeliveryMath.contractPrice(200, 0), 0.001); }
    @Test void percentSuppliedForProjectDisplay(){ assertEquals(62, DeliveryMath.percentSupplied(80, 128)); assertEquals(100, DeliveryMath.percentSupplied(200, 128)); assertEquals(0, DeliveryMath.percentSupplied(0, 128)); }
}
