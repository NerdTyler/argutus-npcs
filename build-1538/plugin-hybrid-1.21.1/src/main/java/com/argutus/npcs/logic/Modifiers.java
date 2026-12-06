package com.argutus.npcs.logic;

import java.util.Set;

/**
 * One layer of the NPC modifier stack (SPEC §17): a government, a doctrine,
 * or a company effect, expressed as multipliers. Layers combine
 * multiplicatively in {@link ModifierStack}; hard caps live there, not here.
 * boostedRoles + roleRateMult give role-specific rate boosts (doctrines,
 * Junta guard conscripts) without touching other roles.
 */
public record Modifiers(double wageMult, double rateMult, double foodMult, double taxMult,
                        double strikeSpeedMult, double hireFeeMult, double xpMult,
                        int workerCapBonus, boolean factionOwnedAllowed, boolean wageEqualized,
                        Set<String> boostedRoles, double roleRateMult) {

    public static Modifiers neutral() {
        return new Modifiers(1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 0, true, false, Set.of(), 1.0);
    }

    /** Convenience constructor for table rows that only set multipliers. */
    public static Modifiers of(double wage, double rate, double food, double tax,
                               double strikeSpeed, double hireFee) {
        return new Modifiers(wage, rate, food, tax, strikeSpeed, hireFee, 1.0, 0, true, false, Set.of(), 1.0);
    }

    public Modifiers withWorkerCapBonus(int bonus) {
        return new Modifiers(wageMult, rateMult, foodMult, taxMult, strikeSpeedMult, hireFeeMult,
                xpMult, bonus, factionOwnedAllowed, wageEqualized, boostedRoles, roleRateMult);
    }

    public Modifiers withFactionOwnedAllowed(boolean allowed) {
        return new Modifiers(wageMult, rateMult, foodMult, taxMult, strikeSpeedMult, hireFeeMult,
                xpMult, workerCapBonus, allowed, wageEqualized, boostedRoles, roleRateMult);
    }

    public Modifiers withWageEqualized(boolean equalized) {
        return new Modifiers(wageMult, rateMult, foodMult, taxMult, strikeSpeedMult, hireFeeMult,
                xpMult, workerCapBonus, factionOwnedAllowed, equalized, boostedRoles, roleRateMult);
    }

    public Modifiers withXpMult(double xp) {
        return new Modifiers(wageMult, rateMult, foodMult, taxMult, strikeSpeedMult, hireFeeMult,
                xp, workerCapBonus, factionOwnedAllowed, wageEqualized, boostedRoles, roleRateMult);
    }

    public Modifiers withBoostedRoles(Set<String> roles, double roleRate) {
        return new Modifiers(wageMult, rateMult, foodMult, taxMult, strikeSpeedMult, hireFeeMult,
                xpMult, workerCapBonus, factionOwnedAllowed, wageEqualized, roles, roleRate);
    }

    /** Rate multiplier this layer gives a specific role (role names are Core job ids, lowercase). */
    public double rateMultFor(String role) {
        double m = rateMult;
        if (role != null && boostedRoles.contains(role.toLowerCase())) {
            m *= roleRateMult;
        }
        return m;
    }
}
