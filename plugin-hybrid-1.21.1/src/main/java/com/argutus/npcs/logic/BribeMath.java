package com.argutus.npcs.logic;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Corruption and bribes (SPEC §89.9, NPCs 1.5.51 — Tyler's order
 * 2026-12-10). Pure math: favour catalogue and base prices,
 * susceptibility by persona/trait, asking price, discovery chance,
 * scandal legitimacy cost, per-government flavour modifiers.
 * A bribe buys a decision, never a government type.
 */
public final class BribeMath {
    private BribeMath() {}

    /** Favour id -> base price (coin). Prices scale with power/susceptibility/legitimacy. */
    public static Map<String, Double> favours() {
        Map<String, Double> m = new LinkedHashMap<>();
        m.put("charter", 800.0);            // charter/monopoly grant or renewal
        m.put("cap-exemption", 600.0);      // workers/claims cap exemption
        m.put("contract-preference", 400.0);
        m.put("audit-pass", 500.0);
        m.put("tax-softened", 350.0);
        m.put("seizure-called-off", 1200.0);
        m.put("arrears-forgiven", 450.0);
        m.put("policy-ballot", 700.0);      // propose Republic involvement ballot
        m.put("referendum-timing", 650.0);
        m.put("rival-investigated", 550.0);
        m.put("nationalization-delayed", 1500.0);
        m.put("stop-lobbying", 500.0);      // bribe a rival CEO
        m.put("relocate", 900.0);
        m.put("press-burial", 450.0);       // §90.1 editor buries a story
        m.put("union-stand-down", 600.0);   // §90.2 union leader calls off a strike
        m.put("party-endorsement", 550.0);  // §90.3 party leader endorses
        m.put("court-ruling", 700.0);       // §91.1 judge collapses payer's case
        m.put("insurance-claim", 500.0);    // §91.2 mutual director approves a claim
        m.put("admissions", 450.0);         // §91.3 rector admits payer's workers
        m.put("grades", 350.0);             // §91.3 rector inflates grades/education
        m.put("shareholder-vote", 650.0);   // §92.1 large holder votes as paid
        m.put("tariff-exemption", 600.0);   // §92.2 inspector waves goods through / exemption
        m.put("silence-whistleblower", 800.0); // §92.3 buy a whistleblower's silence
        return m;
    }

    public static boolean knownFavour(String id) {
        return id != null && favours().containsKey(id.toLowerCase());
    }

    public static double basePrice(String favourId) {
        return favourId == null ? 0 : favours().getOrDefault(favourId.toLowerCase(), 0.0);
    }

    /**
     * Susceptibility 0..1 from persona/trait words: MISER cheap,
     * principled personas refuse. Unknown reads middling.
     */
    public static double susceptibility(String personaOrTrait) {
        if (personaOrTrait == null) return 0.45;
        return switch (personaOrTrait.toUpperCase()) {
            case "MISER", "GREEDY" -> 0.9;
            case "POPULIST" -> 0.55;
            case "MILITANT" -> 0.35;
            case "PRINCIPLED", "ZEALOT", "HONEST" -> 0.05;
            case "PRAGMATIST" -> 0.6;
            default -> 0.45;
        };
    }

    /** Rumour-tier hint for /bribe officials — never exact math. */
    public static String susceptibilityHint(double susceptibility) {
        if (susceptibility >= 0.75) return "known to take gifts";
        if (susceptibility >= 0.5) return "pragmatic, probably";
        if (susceptibility >= 0.25) return "hard to read";
        return "incorruptible, probably";
    }

    /**
     * Asking price: base × power scale × (1.6 − susceptibility) ×
     * legitimacy price (institutions that work make officials dear).
     */
    public static double askingPrice(String favourId, double companyPower, double susceptibility, double legitimacy) {
        double base = basePrice(favourId);
        if (base <= 0) return 0;
        double powerScale = 1.0 + Math.min(2.0, Math.max(0, companyPower) / 20000.0);
        double susScale = 1.6 - Math.max(0, Math.min(1, susceptibility));
        double legScale = 0.7 + Math.max(0, Math.min(100, legitimacy)) / 100.0 * 0.8; // 0.7..1.5
        return Math.round(base * powerScale * susScale * legScale * 100.0) / 100.0;
    }

    /** Acceptance chance for an offer vs asking: full price ~susceptibility-bound, underpay risks report. */
    public static double acceptChance(double offered, double asking, double susceptibility) {
        if (asking <= 0) return 0;
        double ratio = Math.max(0, offered) / asking;
        double base = Math.max(0, Math.min(1, susceptibility)) * 0.85 + 0.1;
        double chance = base * Math.min(1.25, ratio);
        return Math.round(Math.max(0, Math.min(0.97, chance)) * 10000.0) / 10000.0;
    }

    /** A refused, underpaid offer may be reported — principled officials report most. */
    public static double reportChance(double offered, double asking, double susceptibility) {
        if (asking <= 0) return 0;
        double underpay = Math.max(0, 1.0 - Math.max(0, offered) / asking);
        double principled = 1.0 - Math.max(0, Math.min(1, susceptibility));
        return Math.round(Math.min(0.9, principled * 0.5 + underpay * 0.4) * 10000.0) / 10000.0;
    }

    /**
     * Daily discovery chance while a favour is active: size, repeat
     * offences, espionage attention, government audit culture, and
     * legitimacy (working institutions catch people) all raise it.
     */
    public static double discoveryChance(double amount, int priorScandals, boolean espionageAttention,
                                         String hostGov, double legitimacy) {
        double c = 0.01 + Math.min(0.08, Math.max(0, amount) / 20000.0);
        c += Math.min(0.10, Math.max(0, priorScandals) * 0.03);
        if (espionageAttention) c += 0.05;
        c += govDiscoveryModifier(hostGov);
        c += Math.max(0, Math.min(100, legitimacy)) / 100.0 * 0.03;
        return Math.round(Math.max(0.001, Math.min(0.6, c)) * 10000.0) / 10000.0;
    }

    public static double govDiscoveryModifier(String hostGov) {
        if (hostGov == null) return 0;
        return switch (hostGov.toLowerCase()) {
            case "technocracy" -> 0.06;   // audit trail
            case "republic" -> 0.04;      // illegal, press exists
            case "oligarchy" -> -0.008;   // bribes are Tuesday
            case "warband" -> -0.005;     // tribute by another name
            case "fascist", "junta" -> 0.01;
            default -> 0.0;
        };
    }

    /** Scandal legitimacy cost: favour size + official rank, per-government multiplier. */
    public static double scandalLegitimacyCost(double amount, int officialRank, String hostGov, boolean republicBarred) {
        double cost = 2.0 + Math.min(8.0, Math.max(0, amount) / 500.0) + Math.max(0, officialRank) * 1.5;
        double mult = 1.0;
        if (hostGov != null) {
            mult = switch (hostGov.toLowerCase()) {
                case "republic" -> republicBarred ? 1.8 : 1.5;
                case "oligarchy" -> 0.4;
                case "theocracy" -> 1.3;      // simony
                case "collective" -> 1.2;     // embezzlement
                case "monarchy", "feudal" -> 1.1;
                case "warband" -> 0.3;
                default -> 1.0;
            };
        }
        return Math.round(cost * mult * 100.0) / 100.0;
    }

    /** Clean-act legitimacy gain, capped daily by the caller. */
    public static double cleanActGain(String act) {
        if (act == null) return 0;
        return switch (act.toLowerCase()) {
            case "report-bribe" -> 2.0;
            case "honest-ballot" -> 1.5;
            case "clean-audit" -> 1.0;
            case "open-donation" -> 0.5;
            case "purge-official" -> 3.0;
            default -> 0;
        };
    }
}
