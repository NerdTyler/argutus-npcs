package com.argutus.npcs.logic;

import java.util.List;

/**
 * Whistleblowers (SPEC §92.3, NPCs 1.5.55 — design §21). Pure math:
 * evidence quality, the four choices (publish / report / sell silence /
 * be silenced), protection by government type, scandal scaling, false
 * whistleblowers and defamation. The manager owns the book, names the
 * citizen, and runs press/court/Justice rails.
 */
public final class WhistleblowerMath {
    private WhistleblowerMath() {}

    public static final List<String> KINDS = List.of("corruption", "fraud", "abuse");
    public static final List<String> CHOICES = List.of("publish", "report", "sell-silence", "silenced");

    private static double clamp01(double v) { return Math.max(0, Math.min(1, v)); }
    private static double r2(double v) { return Math.round(v * 100.0) / 100.0; }
    private static double r4(double v) { return Math.round(v * 10000.0) / 10000.0; }
    private static String g(String gov) { return gov == null ? "" : gov.toLowerCase(); }

    /** Evidence quality by source: a documented bribe beats a rumour of abuse. */
    public static double evidenceFor(String kind, boolean documented, double auditQuality) {
        double base = switch (kind == null ? "" : kind.toLowerCase()) {
            case "corruption" -> 0.7;
            case "fraud" -> 0.65;
            default -> 0.45; // abuse: witnessed, harder to prove
        };
        return r4(clamp01(base + (documented ? 0.2 : 0) + clamp01(auditQuality) * 0.1));
    }

    /** Protection posture by government type (design §21 table). */
    public static String protection(String gov) {
        return switch (g(gov)) {
            case "republic" -> "protection law";
            case "collective" -> "hero of the collective";
            case "theocracy" -> "confessor seal";
            case "fascist", "junta" -> "traitor";
            case "oligarchy" -> "price on their head";
            case "technocracy" -> "audit witness";
            case "monarchy", "feudal" -> "crown witness";
            case "warband" -> "oath-breaker";
            case "anarchist" -> "pamphlet war";
            default -> "unprotected";
        };
    }

    /** Legitimacy delta when a true report lands through official channels. */
    public static double reportLegitimacy(String gov, double evidence) {
        double e = clamp01(evidence);
        return r2(switch (g(gov)) {
            case "republic" -> 2.0 + e * 2.0;    // protection law working = legitimacy gain
            case "collective" -> 1.5 + e * 1.5;  // hero
            case "technocracy" -> 1.0 + e;
            case "theocracy" -> 0.5;             // seal kept, quietly
            case "fascist", "junta" -> -1.0;     // the regime is embarrassed by its own
            case "oligarchy" -> -0.5;
            default -> e;
        });
    }

    /** Scandal legitimacy cost when evidence publishes, scaled by quality. */
    public static double publishScandalCost(String gov, double evidence, double amountAtStake) {
        double base = 2.0 + clamp01(evidence) * 6.0 + Math.min(4.0, Math.max(0, amountAtStake) / 1000.0);
        double mult = switch (g(gov)) {
            case "republic" -> 1.4;
            case "oligarchy" -> 0.5;
            case "fascist", "junta" -> 0.8;  // censored press blunts, underground sharpens
            case "theocracy" -> 1.3;
            case "warband" -> 0.3;
            default -> 1.0;
        };
        return r2(base * mult);
    }

    /** Price of silence: evidence is leverage; rich culprits pay more. */
    public static double silencePrice(double evidence, double culpritTreasury, double cap) {
        return r2(Math.min(Math.max(0, cap),
                200 + clamp01(evidence) * 800 + Math.max(0, culpritTreasury) * 0.02));
    }

    /** Extortion discovery: sold silence leaks, worse than the original scandal. */
    public static double extortionDiscoveryChance(double evidence, boolean espionageAttention) {
        return r4(clamp01(0.05 + clamp01(evidence) * 0.15 + (espionageAttention ? 0.08 : 0)));
    }

    /**
     * Silencing risk by government: how likely the culprit/regime moves
     * against the whistleblower instead of answering the evidence.
     * Republic protection law makes it rare and costly; Fascist/Junta
     * treat them as traitors; Oligarchy posts a price.
     */
    public static double silencingChance(String gov, double evidence) {
        double base = switch (g(gov)) {
            case "republic" -> 0.03;
            case "collective" -> 0.02;
            case "technocracy" -> 0.05;
            case "theocracy" -> 0.08;      // seal protects, temple politics remain
            case "monarchy", "feudal" -> 0.15;
            case "oligarchy" -> 0.30;      // price on their head
            case "warband" -> 0.35;
            case "fascist", "junta" -> 0.45; // traitor
            case "anarchist" -> 0.20;
            default -> 0.15;
        };
        return r4(clamp01(base + clamp01(evidence) * 0.1));
    }

    /** How the silencing lands: bribe / exile / worse, by type. */
    public static String silencingForm(String gov, double roll) {
        return switch (g(gov)) {
            case "fascist", "junta" -> roll < 0.5 ? "exile" : "worse";
            case "oligarchy" -> roll < 0.6 ? "bribe" : "worse";
            case "warband" -> roll < 0.4 ? "exile" : "worse";
            default -> roll < 0.7 ? "bribe" : "exile";
        };
    }

    /** False whistleblower collapse chance on publish/report (evidence was fabricated). */
    public static double falseCollapseChance(double evidence) {
        return r4(clamp01(0.9 - clamp01(evidence) * 0.5));
    }

    /** Defamation fine scale when a false whistleblower is exposed in court. */
    public static double defamationExposure(String gov) {
        return switch (g(gov)) {
            case "republic", "technocracy" -> 1.2; // courts have teeth
            case "oligarchy" -> 0.6;               // justice is a market
            case "fascist", "junta" -> 0.4;        // regime already punished them
            default -> 1.0;
        };
    }
}
