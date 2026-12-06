package com.argutus.npcs.logic;

/**
 * Government rent policy (SPEC §53, NPCs 1.5.16) — the pure math
 * behind owner-set rent under per-government landlord law. §52
 * shipped rent as one flat rate (director.rent-per-day) paid
 * automatically; Tyler's order (2026-11-29 12:12: "so will
 * players be able to charge rent? yes please — based on gov
 * design") makes the rent OWNER-SET, with each government
 * imposing its own regime on the TOWN the unit sits in:
 *
 *   FREE          owner sets, sanity cap, no tax (republic, oligarchy)
 *   CAPPED        owner sets up to the cap (fascist, monarchy,
 *                 theocracy, warband, junta, feudal)
 *   SOCIALIZED    owner cannot set; rent is fixed and routes
 *                 ENTIRELY to the town asset pool (collective)
 *   UNENFORCEABLE no rent is collected at all (anarchist)
 *   FORMULA       owner cannot set; rent derives from the
 *                 unit's appraisal each cycle (technocracy)
 *
 * The defaults in {@link #defaultPolicy} are Tyler's table as
 * ordered; every value is overridden by config
 * (director.rent-policy.&lt;gov&gt;.mode|cap|tax-percent) at the
 * call site, so the table here is the fallback, not a second law.
 *
 * Bukkit-free: money is doubles, governments are the lowercase
 * ids the code carries, appraisal is a caller-supplied number.
 */
public final class RentPolicyMath {
    private RentPolicyMath() {}

    /** The landlord regimes a government can impose. */
    public enum Mode { FREE, CAPPED, SOCIALIZED, UNENFORCEABLE, FORMULA }

    /**
     * One government's landlord law.
     *
     * @param mode       the regime
     * @param cap        the most rent an owner may set (FREE's cap is a sanity cap);
     *                   meaningless for SOCIALIZED / UNENFORCEABLE / FORMULA
     * @param taxPercent share of a PLAYER landlord's receipts skimmed to the
     *                   town treasury (citizen landlords are exempt in v1)
     */
    public record Policy(Mode mode, double cap, double taxPercent) {}

    /** Unknown governments: §52 behaviour — owner-set or the flat default, uncapped, untaxed. */
    public static final Policy FALLBACK = new Policy(Mode.FREE, Double.POSITIVE_INFINITY, 0);

    /** Tyler's policy table (2026-11-29) — the config defaults, keyed by lowercase government id. */
    public static Policy defaultPolicy(String governmentId) {
        if (governmentId == null) return FALLBACK;
        return switch (governmentId.toLowerCase(java.util.Locale.ROOT)) {
            case "republic" -> new Policy(Mode.FREE, 10, 0);
            case "fascist" -> new Policy(Mode.CAPPED, 4, 0);
            case "monarchy" -> new Policy(Mode.CAPPED, 4, 25);
            case "theocracy" -> new Policy(Mode.CAPPED, 2, 0);
            case "collective" -> new Policy(Mode.SOCIALIZED, 0, 0);
            case "oligarchy" -> new Policy(Mode.FREE, 10, 10);
            case "anarchist" -> new Policy(Mode.UNENFORCEABLE, 0, 0);
            case "warband" -> new Policy(Mode.CAPPED, 6, 0);
            case "junta" -> new Policy(Mode.CAPPED, 3, 0);
            case "feudal" -> new Policy(Mode.CAPPED, 4, 25);
            case "technocracy" -> new Policy(Mode.FORMULA, 0, 0);
            default -> FALLBACK;
        };
    }

    /** True when the regime lets an owner name a rent at all (FREE / CAPPED towns only). */
    public static boolean ownerSettable(Policy p) {
        return p.mode() == Mode.FREE || p.mode() == Mode.CAPPED;
    }

    /** The fixed socialized rent (collective): the same for every unit, paid to the pool. */
    public static final double SOCIALIZED_RENT = 1;

    /**
     * The rent a unit actually charges this cycle:
     *   FREE / CAPPED  — the owner-set rent (or the §52 flat default when unset), clamped to the cap;
     *   SOCIALIZED     — the fixed socialized rent, owner-set ignored;
     *   UNENFORCEABLE  — 0, always;
     *   FORMULA        — max(1, round(appraisal × formulaRate)), owner-set ignored.
     */
    public static double effectiveRent(Policy p, Double ownerSet, double defaultRent, double appraisal, double formulaRate) {
        return switch (p.mode()) {
            case FREE, CAPPED -> clampForSetting(p, ownerSet != null ? ownerSet : Math.max(0, defaultRent));
            case SOCIALIZED -> SOCIALIZED_RENT;
            case UNENFORCEABLE -> 0;
            case FORMULA -> Math.max(1, Math.round(Math.max(0, appraisal) * Math.max(0, formulaRate)));
        };
    }

    /**
     * §65 (1.5.23): the rent a TOWN-owned unit charges when the
     * Director prices it. A town is a landlord like any other
     * under its government's law — when nobody has set a rent on
     * a town unit and the town's Director is running (directorPriced),
     * a CAPPED regime prices the unit at the lawful cap instead
     * of drifting at the §52 flat default: the town acting in its
     * own interest under its own law, from real tenant purses.
     * Every other regime (and every owner-set rent, and any town
     * whose Director is off) resolves exactly as {@link #effectiveRent}.
     */
    public static double townRent(Policy p, Double ownerSet, double defaultRent, double appraisal,
                                  double formulaRate, boolean directorPriced) {
        if (directorPriced && ownerSet == null && p.mode() == Mode.CAPPED) return Math.max(0, p.cap());
        return effectiveRent(p, ownerSet, defaultRent, appraisal, formulaRate);
    }

    /** What an owner is allowed to STORE as their set rent under this policy: never negative, never above the cap. */
    public static double clampForSetting(Policy p, double requested) {
        if (!ownerSettable(p)) return 0;
        return Math.min(Math.max(0, requested), Math.max(0, p.cap()));
    }

    /** A tax split that conserves money exactly: tax is rounded to cents, the owner keeps the rest. */
    public record Split(double tax, double ownerNet) {}

    /**
     * Skim the policy tax from a PLAYER landlord's receipt. Citizen
     * landlords are exempt in v1 (pass playerLandlord = false) and
     * the town/pool route is never taxed — the pool's remainder
     * already lands in the treasury.
     */
    public static Split split(double grossPaid, double taxPercent, boolean playerLandlord) {
        double gross = Math.max(0, grossPaid);
        if (!playerLandlord || taxPercent <= 0 || gross <= 0) return new Split(0, gross);
        double tax = Math.round(gross * Math.min(100, taxPercent) / 100.0 * 100.0) / 100.0;
        return new Split(tax, gross - tax);
    }

    // ------------------------------------------------------------ non-payment teeth

    /** The consecutive zero-payment counter after one cycle: any payment resets it, a zero increments it. */
    public static int nextMissCycles(int current, boolean paidSomething) {
        return paidSomething ? 0 : Math.max(0, current) + 1;
    }

    /** Eviction (rehoming) is due at this many CONSECUTIVE zero-payment cycles; a threshold ≤ 0 disables it. */
    public static boolean evictionDue(int missCycles, int threshold) {
        return threshold > 0 && missCycles >= threshold;
    }

    // ------------------------------------------------------------ GUI rent ladder

    /**
     * The HousingBoard's right-click rent ladder: unset → cap →
     * half cap → 1 → 0 → unset (duplicates collapsed). Returns the
     * next OWNER-SET value, or null for "unset" (the §52 default
     * applies). Only meaningful in owner-settable regimes.
     */
    public static Double nextRentStep(Double currentSet, Policy p) {
        double cap = Math.max(0, p.cap());
        double[] steps = {cap, Math.max(1, Math.floor(cap / 2)), 1, 0};
        if (currentSet == null) return steps[0];
        double cur = currentSet;
        for (int i = 0; i < steps.length; i++) {
            if (Math.abs(steps[i] - cur) < 1e-9) {
                // Advance to the next DISTINCT step, or wrap to unset.
                for (int j = i + 1; j < steps.length; j++) if (Math.abs(steps[j] - cur) > 1e-9) return steps[j];
                return null;
            }
        }
        return steps[0]; // an off-ladder value (set by text) restarts the ladder at the cap
    }
}
