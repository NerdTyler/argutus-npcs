package com.argutus.npcs.logic;

/**
 * Education (Tyler 2026-11-27): the generations system's lever.
 * Children attending a SCHOOL with a TEACHER accrue education
 * (0..100, kept for life). Effects stay inside the house caps:
 * education moves a worker WITHIN the NPC rate cap, never through
 * it (applied through ModifierStack like every other modifier).
 * Temple schools (TEMPLE building, no SCHOOL) teach at half rate
 * and are the Theocracy/faith path.
 */
public final class EducationMath {

    private EducationMath() {}

    public static final double DEFAULT_DAILY_GAIN = 2.0;
    public static final double LITERACY_THRESHOLD = 25.0;

    /** Daily education gain for a child. No school or no teacher = 0 (temple school: half). */
    public static double dailyGain(boolean hasSchool, boolean hasTemple, boolean hasTeacher, double baseGain) {
        if (!hasTeacher) return 0;
        if (hasSchool) return baseGain;
        if (hasTemple) return baseGain * 0.5;
        return 0;
    }

    /** Schooling tier: 0 none, 1 literate, 2 schooled. */
    public static int tierOf(double education) {
        if (education >= 60) return 2;
        if (education >= LITERACY_THRESHOLD) return 1;
        return 0;
    }

    /** Work-rate bonus per tier (config education.rate-bonus-per-tier, default 0.03). */
    public static double rateBonus(double education, double perTier) {
        return tierOf(education) * perTier;
    }

    /** Literacy gates: Broker/Banker desks require a literate citizen (existing staff grandfathered by callers). */
    public static boolean literacyGate(String roleId, double education) {
        String r = roleId == null ? "" : roleId.toUpperCase();
        if (r.equals("BROKER") || r.equals("BANKER")) return education >= LITERACY_THRESHOLD;
        return true;
    }

    /** Officer/Priest eligibility requires schooling (military/faith interlock). */
    public static boolean leadershipEligible(double education) {
        return education >= LITERACY_THRESHOLD;
    }
}
