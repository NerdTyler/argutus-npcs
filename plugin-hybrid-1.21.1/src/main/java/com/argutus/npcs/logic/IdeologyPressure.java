package com.argutus.npcs.logic;

import java.util.Set;

/**
 * Ideology pressure (SPEC §26, HOI4-style): a faction's ideology IS
 * its government; its NPC population carries a sympathy distribution
 * that drifts daily under border drift, funded campaigns, espionage
 * boosts, and people vectors (migrants, caravans, allies).
 *
 * HARD RULE: pressure never changes a PLAYER faction's government.
 * In player factions sympathy lives only in their NPC citizens and
 * surfaces as agitation, ideological strikes and migration pull —
 * the stages stop at S3 effects there. Only NPC factions can flip.
 * Pure logic, tested.
 */
public final class IdeologyPressure {
    private IdeologyPressure() {}

    // ---------- government vector table (push strength / innate resistance, 0..1) ----------

    public static double pushStrength(String governmentId) {
        if (governmentId == null) return 0.3;
        return switch (governmentId.toLowerCase()) {
            case "fascist", "theocracy", "collective", "anarchist" -> 0.9;
            case "republic", "technocracy", "oligarchy" -> 0.55;
            case "monarchy" -> 0.4;
            case "junta" -> 0.3;
            case "feudal" -> 0.2;
            case "warband" -> 0.05; // near-zero ideological push; fear is a separate track
            default -> 0.3;
        };
    }

    public static double resistance(String governmentId) {
        if (governmentId == null) return 0.4;
        return switch (governmentId.toLowerCase()) {
            case "fascist", "theocracy", "junta" -> 0.85;
            case "collective", "technocracy", "oligarchy", "monarchy", "feudal" -> 0.5;
            case "republic" -> 0.2;  // open society cuts both ways
            case "anarchist" -> 0.0; // nobody manning the gate — and nobody steering theirs either
            case "warband" -> 0.6;
            default -> 0.4;
        };
    }

    /** Anarchist pressure is UNSTEERABLE: drift happens, but no campaign can aim or stop it — including theirs. */
    public static boolean campaignCanAim(String sourceGovernmentId) {
        return sourceGovernmentId == null || !sourceGovernmentId.equalsIgnoreCase("anarchist");
    }

    // ---------- ideological distance (0 = same, 1 = opposite) ----------

    private static final Set<String> NEAR = Set.of(
            "fascist|monarchy", "fascist|junta", "monarchy|feudal", "junta|warband",
            "anarchist|collective", "collective|republic", "theocracy|monarchy",
            "technocracy|oligarchy", "oligarchy|republic", "technocracy|republic");
    private static final Set<String> OPPOSITE = Set.of(
            "fascist|collective", "fascist|anarchist", "anarchist|junta", "anarchist|fascist",
            "theocracy|anarchist", "collective|feudal", "anarchist|monarchy", "anarchist|theocracy");

    private static String pair(String a, String b) {
        String x = a.toLowerCase(), y = b.toLowerCase();
        return x.compareTo(y) <= 0 ? x + "|" + y : y + "|" + x;
    }

    public static double ideologicalDistance(String fromGov, String toGov) {
        if (fromGov == null || toGov == null) return 0.7;
        if (fromGov.equalsIgnoreCase(toGov)) return 0.0;
        String p = pair(fromGov, toGov);
        if (NEAR.contains(p)) return 0.35;
        if (OPPOSITE.contains(p)) return 1.0;
        return 0.7;
    }

    /** Pushing Fascist into a Monarchy is easier than into a Collective: distance damps the flow. */
    public static double distanceFactor(String fromGov, String toGov) {
        return 1.0 - ideologicalDistance(fromGov, toGov) * 0.6;
    }

    // ---------- susceptibility: unhappiness is the multiplier ----------

    /**
     * Content populations barely drift; miserable ones radicalize.
     * unpaidFraction/hungryFraction are 0..1 shares of the target's citizens.
     */
    public static double susceptibility(double unpaidFraction, double hungryFraction, int dreadStacks, boolean warLosing) {
        double s = 0.25
                + Math.max(0, Math.min(1, unpaidFraction)) * 1.5
                + Math.max(0, Math.min(1, hungryFraction)) * 1.0
                + Math.min(1.0, Math.max(0, dreadStacks) * 0.1)
                + (warLosing ? 0.75 : 0);
        return Math.min(3.0, s);
    }

    // ---------- daily drift composition ----------

    /**
     * One source's daily sympathy drift (percentage points) toward its
     * ideology in the target. Sources sum at runtime: passive border
     * drift (campaignBoost 0), funded campaigns (boost > 0 via a real
     * channel), espionage boosts (stronger per coin — modeled as a
     * higher boost), migrant carry and trade pull (small constants).
     * Infrastructure connections are ideology pipes: channelBonus
     * scales with link quality (road 1.0, tunnel 1.25, subway 1.5).
     */
    public static double dailyDrift(double baseRatePercent, String sourceGov, String targetGov,
                                    double targetSusceptibility, double proximityFactor,
                                    double campaignBoost, double channelBonus) {
        double flow = baseRatePercent
                * pushStrength(sourceGov)
                * (1.0 - resistance(targetGov) * 0.7)
                * distanceFactor(sourceGov, targetGov)
                * Math.max(0, targetSusceptibility)
                * Math.max(0, proximityFactor)
                * (1.0 + Math.max(0, campaignBoost))
                * Math.max(0.5, channelBonus);
        return Math.round(flow * 10000.0) / 10000.0;
    }

    /** Trade pull: consumer goods ARE propaganda — doubled for Oligarchy sources. */
    public static double tradePull(double tradeVolume, String sourceGov) {
        double base = Math.min(0.3, Math.max(0, tradeVolume) / 10000.0);
        return sourceGov != null && sourceGov.equalsIgnoreCase("oligarchy") ? base * 2 : base;
    }

    /** Migrants carry their ideology home with them. */
    public static double migrantCarry(int migrantsFromSourceIdeology) {
        return Math.min(0.5, Math.max(0, migrantsFromSourceIdeology) * 0.05);
    }

    /** Warband pressure is FEAR, not sympathy: a separate small compliance track, never conflated. */
    public static double fearCompliance(double raidsWonNearby, double proximityFactor) {
        return Math.round(Math.min(0.4, Math.max(0, raidsWonNearby) * 0.05) * Math.max(0, proximityFactor) * 10000.0) / 10000.0;
    }

    // ---------- stages & the flip ----------

    public enum Stage { NONE, AWARENESS, MOVEMENT, PRESSURE, FLIP_READY }

    public static Stage stageFor(double sympathyPercent) {
        if (sympathyPercent >= 60) return Stage.FLIP_READY;
        if (sympathyPercent >= 40) return Stage.PRESSURE;
        if (sympathyPercent >= 25) return Stage.MOVEMENT;
        if (sympathyPercent >= 10) return Stage.AWARENESS;
        return Stage.NONE;
    }

    /** Movement names per ideology (S2 flavor + politics-panel identity). */
    public static String movementName(String ideologyGov) {
        if (ideologyGov == null) return "The Movement";
        return switch (ideologyGov.toLowerCase()) {
            case "fascist" -> "National Revival Front";
            case "collective" -> "Workers' Committees";
            case "theocracy" -> "The Faithful Awakening";
            case "anarchist" -> "The Free Communes";
            case "monarchy" -> "The Restoration League";
            case "republic" -> "The Civic Union";
            case "technocracy" -> "The Rationalist Circle";
            case "oligarchy" -> "The Prosperity Party";
            case "junta" -> "The Officers' Patriotic League";
            case "feudal" -> "The Old Rights Men";
            case "warband" -> "The Strong Hand";
            default -> "The Movement";
        };
    }

    /**
     * The flip: S4 needs the share AND a political trigger (election
     * win, ideological coup, receptive leader conversion) — and the
     * target must be an NPC faction. PLAYER FACTIONS NEVER FLIP:
     * this returns false for them at any share, by hard rule.
     */
    public static boolean flipEligible(double sympathyPercent, boolean politicalTrigger, boolean targetIsPlayerFaction) {
        if (targetIsPlayerFaction) return false;
        return sympathyPercent >= 60 && politicalTrigger;
    }

    /** Player factions cap at PRESSURE effects (agitation, ideological strikes, migration pull) — never government change. */
    public static Stage effectiveStage(double sympathyPercent, boolean targetIsPlayerFaction) {
        Stage s = stageFor(sympathyPercent);
        if (targetIsPlayerFaction && s == Stage.FLIP_READY) return Stage.PRESSURE;
        return s;
    }
}
