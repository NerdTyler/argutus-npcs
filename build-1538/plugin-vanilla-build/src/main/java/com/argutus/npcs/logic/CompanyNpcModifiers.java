package com.argutus.npcs.logic;

/**
 * Company-side NPC modifiers (SPEC §17.4): industry match, company tier,
 * and government-climate status (chartered / monopoly / blessed /
 * certified / vassal / collectivized, per ArgutusCompanies §7).
 * Same small scale as Companies' own bonuses — identity, not power creep.
 */
public final class CompanyNpcModifiers {
    private CompanyNpcModifiers() {}

    /** Worker whose role matches the company's declared industry works +10%. */
    public static Modifiers forIndustryMatch(boolean matches) {
        return matches ? Modifiers.of(1.00, 1.10, 1.00, 1.00, 1.00, 1.00) : Modifiers.neutral();
    }

    /** Higher-tier companies run slightly better crews and house more of them. */
    public static Modifiers forTier(int tier) {
        int t = Math.max(1, Math.min(5, tier));
        return new Modifiers(1.0, 1.0 + 0.02 * (t - 1), 1.0, 1.0, 1.0, 1.0, 1.0,
                t - 1, true, false, java.util.Set.of(), 1.0);
    }

    /** Climate status of the company's HQ territory (Companies §7 statuses). */
    public static Modifiers forClimateStatus(String status) {
        if (status == null) return Modifiers.neutral();
        return switch (status.toLowerCase()) {
            // State protection: wages subsidised a little, strikes rare.
            case "chartered" -> Modifiers.of(0.95, 1.00, 1.00, 1.00, 0.75, 1.00);
            // Exclusive trade: a bit faster, a bit pricier to run.
            case "monopoly" -> Modifiers.of(1.05, 1.05, 1.00, 1.00, 1.00, 1.00);
            // Blessed crews eat less and almost never strike.
            case "blessed" -> Modifiers.of(1.00, 1.00, 0.90, 1.00, 0.50, 1.00);
            // Certification is an efficiency boost — kept small on purpose.
            case "certified" -> Modifiers.of(1.00, 1.05, 1.00, 1.00, 1.00, 1.00);
            // The lord carries part of the cost of a vassal company's crew.
            case "vassal" -> Modifiers.of(0.95, 1.00, 0.95, 1.00, 1.00, 1.00);
            // Collectivized: wages equalized across traits, communal food −5%.
            case "collectivized" -> Modifiers.of(1.00, 1.00, 0.95, 1.00, 1.00, 1.00)
                    .withWageEqualized(true);
            default -> Modifiers.neutral();
        };
    }
}
