package com.argutus.npcs.logic;

/**
 * Player-citizen marriage (Tyler 2026-11-27): pure math for the
 * generations interlock. FLAGGED DECISIONS (SPEC §28.11, defaults
 * UNCONFIRMED by Tyler): Q1 marriageable = any unmarried adult
 * citizen of the player's own faction; Q2 spouse keeps job/desk
 * and faction as-is; Q4 one spouse (universal default).
 */
public final class MarriageMath {

    private MarriageMath() {}

    /** Eligibility under the Q1 default: adult, unmarried, alive, a citizen (not a worker hire). */
    public static boolean eligible(boolean adult, boolean unmarried, boolean alive, boolean citizen) {
        return adult && unmarried && alive && citizen;
    }

    /**
     * Proposal acceptance: a content, paid, healthy citizen in a
     * low-Dread town is likelier to accept. Base 0.55 (config
     * marriage.base-acceptance), clamped [0.05, 0.95].
     */
    public static double acceptChance(double base, int unpaidDays, double health, int dreadStacks, boolean sameFaction) {
        double c = base;
        c -= Math.min(0.30, unpaidDays * 0.05);
        c += (health - 50.0) / 500.0;              // +/- 0.10 across the health range
        c -= Math.min(0.25, dreadStacks * 0.05);
        if (!sameFaction) c -= 0.20;               // Q1 default is own-faction; cross-faction is harder
        return Math.max(0.05, Math.min(0.95, c));
    }

    public static boolean accepted(double chance, double roll) { return roll < chance; }

    /**
     * Child race (races math): the player parent contributes RACE,
     * the citizen parent contributes their race tag; same race ->
     * that race; different -> coin flip; unknown player race ("")
     * -> citizen parent's race.
     */
    public static String childRace(String playerRace, String citizenRace, double roll) {
        String pr = playerRace == null ? "" : playerRace.trim();
        String cr = citizenRace == null || citizenRace.isBlank() ? "HUMAN" : citizenRace.trim();
        if (pr.isEmpty()) return cr;
        if (pr.equalsIgnoreCase(cr)) return cr;
        return roll < 0.5 ? pr : cr;
    }

    /** The lineage record stored on the child: Crown/succession layers read this flag. */
    /**
     * SPOUSE CAP (Tyler 2026-11-27, Q4 SETTLED): a person's cap =
     * their faith's doctrine as filtered by their faction's civil
     * ceiling. THEOCRACY: faith governs entirely. REPUBLIC/
     * COLLECTIVE: civil registration cap 1 (beyond it a faith
     * ceremony is unregistered — children hold dormant claims).
     * FASCIST/MONARCHY/FEUDAL: plural where faith allows. All
     * others: civil law silent — faith decides; faithless = 1.
     */
    public static int spouseCap(boolean faithPlural, int faithPluralCap, String governmentId) {
        String g = governmentId == null ? "" : governmentId.toLowerCase();
        int faithCap = faithPlural ? Math.max(1, faithPluralCap) : 1;
        return switch (g) {
            case "republic", "collective" -> 1;
            default -> faithCap;
        };
    }

    /** The informed computation line the GUI shows — never a surprise refusal. */
    public static String capLine(boolean faithPlural, int faithPluralCap, String governmentId, int cap) {
        return "Faith permits " + (faithPlural ? faithPluralCap : 1)
                + " · Civil law (" + (governmentId == null || governmentId.isBlank() ? "none" : governmentId) + ") registers "
                + ("republic".equalsIgnoreCase(governmentId) || "collective".equalsIgnoreCase(governmentId) ? "1" : "no lower cap")
                + " · Your cap: " + cap;
    }

    public static String lineageRecord(String playerUuid) {
        return playerUuid == null || playerUuid.isBlank() ? "" : "player:" + playerUuid;
    }
}
