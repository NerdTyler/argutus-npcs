package com.argutus.npcs.logic;

/**
 * Contract delivery + pricing math (SPEC §21): the pure numbers behind
 * the material-supply loop.
 * - Partial deliveries are paid proportionally per batch from escrow as
 *   they land in the material chest; the remainder releases on
 *   completion; expiry refunds whatever escrow is left.
 * - Prices are a market reference plus an urgency premium tier, so a
 *   faction that wants stone NOW pays for the privilege — transparently.
 * All money here is escrowed poster funds moving to a supplier:
 * transfers, never faucets.
 */
public final class DeliveryMath {
    private DeliveryMath() {}

    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }

    /** Total earned once `deliveredQty` of `requiredQty` has landed, against a full escrow. */
    public static double proportionalPayment(double escrowTotal, int deliveredQty, int requiredQty) {
        if (requiredQty <= 0 || deliveredQty <= 0 || escrowTotal <= 0) return 0.0;
        int capped = Math.min(deliveredQty, requiredQty);
        return round2(escrowTotal * capped / (double) requiredQty);
    }

    /** What this batch pays: the new proportional total minus what was already paid. Never negative, never past escrow. */
    public static double batchPayment(double escrowTotal, double alreadyPaid, int deliveredTotalQty, int requiredQty) {
        double due = proportionalPayment(escrowTotal, deliveredTotalQty, requiredQty) - alreadyPaid;
        return round2(Math.max(0.0, Math.min(due, escrowTotal - alreadyPaid)));
    }

    public static boolean isComplete(int deliveredQty, int requiredQty) {
        return requiredQty > 0 && deliveredQty >= requiredQty;
    }

    /** Escrow returned to the poster when a contract expires partially delivered. */
    public static double expiryRefund(double escrowTotal, double alreadyPaid) {
        return round2(Math.max(0.0, escrowTotal - alreadyPaid));
    }

    /** Urgency premium multiplier by tier: 0 standard, 1 priority, 2 urgent, 3 desperate. */
    public static double urgencyMultiplier(int urgencyTier) {
        return switch (Math.max(0, Math.min(3, urgencyTier))) {
            case 1 -> 1.15; case 2 -> 1.35; case 3 -> 1.60; default -> 1.00;
        };
    }

    /** Posted unit/total price: market reference scaled by the urgency tier. */
    public static double contractPrice(double marketReferenceTotal, int urgencyTier) {
        return round2(Math.max(0.0, marketReferenceTotal) * urgencyMultiplier(urgencyTier));
    }

    /** Percent supplied, for the "Town Hall 62% supplied" project display. */
    public static int percentSupplied(int deliveredQty, int requiredQty) {
        if (requiredQty <= 0) return 0;
        return Math.min(100, 100 * Math.max(0, deliveredQty) / requiredQty);
    }
}
