package com.argutus.npcs.logic;

/**
 * Universities (SPEC §91.3, NPCs 1.5.54 — design §18). Pure math:
 * institution kind + funding by government, student education gain,
 * research outputs (audit quality / press credibility / efficiency),
 * ideology incubation drift, campus unrest. The manager owns the
 * university book; rector is a private official (§9 admissions/grades).
 */
public final class UniversityMath {
    private UniversityMath() {}

    private static double clamp01(double v) { return Math.max(0, Math.min(1, v)); }
    private static double r4(double v) { return Math.round(v * 10000.0) / 10000.0; }
    private static double r2(double v) { return Math.round(v * 100.0) / 100.0; }
    private static String g(String gov) { return gov == null ? "" : gov.toLowerCase(); }

    /** Institution kind by government (design §18 table). */
    public static String universityKind(String gov) {
        return switch (g(gov)) {
            case "technocracy" -> "technocratic institute"; // its power base
            case "theocracy" -> "seminary";
            case "fascist" -> "state academy";              // loyalty curriculum
            case "republic" -> "independent university";    // independent charter
            case "oligarchy" -> "endowed university";       // endowed chairs
            case "collective" -> "workers' education";
            case "junta" -> "officer academy";
            case "monarchy", "feudal" -> "royal college";
            case "warband", "anarchist" -> "free school";
            default -> "university";
        };
    }

    /** Faculty ideological leaning the institution incubates (sympathy drift target). */
    public static String facultyLeaning(String gov) {
        return switch (g(gov)) {
            case "fascist", "junta" -> g(gov);        // loyalty curriculum: incumbent
            case "theocracy" -> "theocracy";
            case "technocracy" -> "technocracy";
            case "collective" -> "collective";
            case "oligarchy" -> "oligarchy";
            case "monarchy", "feudal" -> g(gov);
            case "republic" -> "republic";            // independent, but republican norms
            case "warband", "anarchist" -> "anarchist";
            default -> "republic";
        };
    }

    /** Daily state grant by type, scaled by students (capped by caller config). */
    public static double stateGrant(String gov, int students, double perStudent, double cap) {
        double mult = switch (g(gov)) {
            case "technocracy" -> 2.0;   // power base, funded like it
            case "fascist", "junta", "theocracy", "collective" -> 1.5;
            case "monarchy", "feudal" -> 1.0;
            case "republic" -> 0.5;      // independent charter: mostly tuition/donations
            case "oligarchy" -> 0.25;    // endowed chairs instead
            case "warband", "anarchist" -> 0.0;
            default -> 0.5;
        };
        return r2(Math.min(Math.max(0, cap), Math.max(0, students) * Math.max(0, perStudent) * mult));
    }

    /** Daily education gain per enrolled student (existing 0..100 education rail). */
    public static double studentGain(String gov, double facultyQuality, double baseGain) {
        double mult = switch (g(gov)) {
            case "technocracy" -> 1.5;
            case "collective" -> 1.2;
            case "fascist", "junta" -> 0.8;  // loyalty hours crowd out study
            case "warband", "anarchist" -> 0.7;
            default -> 1.0;
        };
        return r4(Math.max(0, baseGain) * mult * (0.5 + clamp01(facultyQuality)));
    }

    /** Research output 0..1 from students, faculty quality and treasury health. */
    public static double researchOutput(int students, double facultyQuality, double treasury) {
        double scale = Math.min(1.0, Math.max(0, students) / 20.0);
        double funded = Math.min(1.0, Math.max(0, treasury) / 5000.0);
        return r4(clamp01(scale * 0.5 + clamp01(facultyQuality) * 0.3 + funded * 0.2));
    }

    /** Audit-quality factor research lends fraud discovery (§17/§11 audits). */
    public static double auditQuality(double researchOutput) {
        return r4(clamp01(researchOutput));
    }

    /** Press-credibility tick research lends outlets in the faction. */
    public static double pressCredibilityTick(double researchOutput) {
        return r4(clamp01(researchOutput) * 0.01);
    }

    /** Ideology-incubation sympathy drift per day toward the faculty leaning (capped). */
    public static double incubationDrift(int students, int citizens, double cap) {
        if (citizens <= 0) return 0;
        double share = Math.min(1.0, (double) Math.max(0, students) / citizens);
        return r4(Math.min(Math.max(0, cap), share * Math.max(0, cap) * 2.0));
    }

    /**
     * Campus unrest chance: many students + arrears/contentment pain +
     * a leaning at odds with the regime. Fascist loyalty curriculum
     * suppresses visible unrest (it goes underground instead).
     */
    public static double unrestChance(int students, double sufferingShare, String gov, String leaning) {
        if (students < 3) return 0;
        double c = 0.02 + clamp01(sufferingShare) * 0.25 + Math.min(0.1, students * 0.005);
        if (leaning != null && !leaning.equalsIgnoreCase(g(gov))) c += 0.08;
        if (g(gov).equals("fascist") || g(gov).equals("junta")) c *= 0.5;
        return r4(Math.max(0, Math.min(0.6, c)));
    }

    /** Endowed-chair leaning shift: a big donor bends the faculty toward their government. */
    public static boolean endowmentShiftsLeaning(double amount, double threshold) {
        return amount >= Math.max(0, threshold);
    }
}
