package com.argutus.npcs.logic;

import java.util.List;

/**
 * The single modifier pipeline every NPC runs through (SPEC §17.1):
 * base → personal trait → race tag (visual only, contributes NOTHING —
 * there is deliberately no race parameter) → faction government →
 * faction doctrine → faction tradition (TraditionModifiers, Factions
 * traditions addendum channel 2) → company (industry / tier /
 * climate) → hard caps.
 *
 * Hard caps enforced here: worker rate fraction never exceeds 50% of a
 * player (absolute ceiling, same as RateMath); strike-speed product is
 * clamped to [0.25, 2.0]; if ANY layer equalizes wages (Collective,
 * collectivized company), trait wage differences are wiped.
 */
public final class ModifierStack {
    private ModifierStack() {}

    public record Result(double rateFraction, double dailyWage, double foodMult, double taxMult,
                         double strikeSpeedMult, double hireFeeMult, double xpMult, int workerCapBonus) {}

    public static Result resolve(double baseRateFraction, double baseWage, Traits trait, String role,
                                 List<Modifiers> layers) {
        double rate = baseRateFraction * (trait == null ? 1.0 : trait.rateMult);
        double wageMult = (trait == null ? 1.0 : trait.wageMult);
        double food = (trait == null ? 1.0 : trait.foodMult);
        double tax = 1.0, strike = 1.0, hireFee = 1.0, xp = 1.0;
        int capBonus = 0;
        boolean equalized = false;
        if (layers != null) {
            for (Modifiers m : layers) {
                if (m == null) continue;
                rate *= m.rateMultFor(role);
                wageMult *= m.wageMult();
                food *= m.foodMult();
                tax *= m.taxMult();
                strike *= m.strikeSpeedMult();
                hireFee *= m.hireFeeMult();
                xp *= m.xpMult();
                capBonus += m.workerCapBonus();
                equalized |= m.wageEqualized();
            }
        }
        if (equalized) {
            // Recompute wage without the trait layer: everyone paid alike.
            double w = 1.0;
            if (layers != null) for (Modifiers m : layers) if (m != null) w *= m.wageMult();
            wageMult = w;
        }
        double rateFraction = Math.max(0.0, Math.min(0.50, rate));
        double strikeClamped = Math.max(0.25, Math.min(2.0, strike));
        double wage = Math.round(baseWage * wageMult * 100.0) / 100.0;
        return new Result(rateFraction, wage, food, tax, strikeClamped, hireFee, xp, capBonus);
    }
}
