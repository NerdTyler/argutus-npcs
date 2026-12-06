package com.argutus.npcs.logic;

import java.util.Locale;
import java.util.Set;

/**
 * Company donation policy (SPEC §71, NPCs 1.5.34) — the pure math
 * behind per-government company giving. The GIFT DEFINITION is
 * uniform across all eleven governments (§71.2); this table
 * governs only posture, authority, landing and credit:
 *
 *   COMPELLED   the state assesses weekly (fascist, collective)
 *   EXPECTED    assessed weekly, arrears remembered (junta,
 *               theocracy tithe, technocracy formula, feudal
 *               custom — feudal carries no % and assesses 0)
 *   ENCOURAGED  voluntary, honour-priced (monarchy)
 *   VOLUNTARY   no assessment exists (republic, oligarchy,
 *               warband, anarchist)
 *
 * Assessment base: % of company treasury ABOVE a floor, weekly
 * (dayIndex % 7 == 0), capped at 10% of treasury — the state
 * directs giving; it does not liquidate firms by instalments.
 * The Collective row is the surplus sweep: 100% of treasury
 * above its 250 operating floor (its cap is the treasury
 * itself, so the sweep is whole). Auto-debit exists ONLY where
 * the state moves money itself — collective + technocracy —
 * riding Companies' stateLevy seam, which honours exactly
 * those two government ids.
 *
 * Teeth are SOFT for v1 (Tyler's settled Q2): Director-book
 * arrears, a seizure-risk index +5 per missed assessment
 * (recorded in the Director book — Companies exposes no
 * seizure-risk write seam in 1.3.14, see §71 SPEC note), and
 * roll-shame on the Fascist/Junta rows. NO contract-board
 * exclusion: {@link #boardExclusion()} is pinned false.
 *
 * Bukkit-free: money is doubles, governments are lowercase ids.
 */
public final class DonationPolicyMath {
    private DonationPolicyMath() {}

    public enum Posture { COMPELLED, EXPECTED, ENCOURAGED, VOLUNTARY }
    public enum Landing { TREASURY, POOL }
    public enum Credit { STATE_ABSORBED, COLLECTIVE, COUNCIL_BOOK, PERSONAL, TEMPLE, PUBLIC, RANKED, LOYALTY, DATA, ANNOUNCED, NONE }

    /**
     * One government's donation law.
     *
     * @param assessPct  % of treasury above the floor assessed weekly (0 = no assessment)
     * @param floor      treasuries at or below this owe nothing
     * @param capPct     no single assessment exceeds this % of treasury
     * @param autoDebit  the state moves the money itself (stateLevy rows only)
     * @param faithTithe the assessment binds only state-faith-adherent CEOs (theocracy)
     */
    public record Policy(Posture posture, double assessPct, double floor, double capPct,
                         Landing landing, Credit credit, boolean autoDebit, boolean faithTithe) {}

    /** Unknown governments: voluntary giving to the treasury, public credit — no assessment. */
    public static final Policy FALLBACK = new Policy(Posture.VOLUNTARY, 0, 500, 10, Landing.TREASURY, Credit.PUBLIC, false, false);

    /** Tyler's §71.4 table (settled 2026-11-30), keyed by lowercase government id. */
    public static Policy defaultPolicy(String governmentId) {
        if (governmentId == null) return FALLBACK;
        return switch (governmentId.toLowerCase(Locale.ROOT)) {
            case "fascist" -> new Policy(Posture.COMPELLED, 5, 500, 10, Landing.TREASURY, Credit.STATE_ABSORBED, false, false);
            case "collective" -> new Policy(Posture.COMPELLED, 100, 250, 100, Landing.POOL, Credit.COLLECTIVE, true, false);
            case "junta" -> new Policy(Posture.EXPECTED, 5, 500, 10, Landing.TREASURY, Credit.COUNCIL_BOOK, false, false);
            case "monarchy" -> new Policy(Posture.ENCOURAGED, 0, 500, 10, Landing.TREASURY, Credit.PERSONAL, false, false);
            case "theocracy" -> new Policy(Posture.EXPECTED, 2, 500, 10, Landing.TREASURY, Credit.TEMPLE, false, true);
            case "republic" -> new Policy(Posture.VOLUNTARY, 0, 500, 10, Landing.TREASURY, Credit.PUBLIC, false, false);
            case "oligarchy" -> new Policy(Posture.VOLUNTARY, 0, 500, 10, Landing.TREASURY, Credit.RANKED, false, false);
            case "feudal" -> new Policy(Posture.EXPECTED, 0, 500, 10, Landing.TREASURY, Credit.LOYALTY, false, false);
            case "technocracy" -> new Policy(Posture.EXPECTED, 3, 500, 10, Landing.TREASURY, Credit.DATA, true, false);
            case "warband" -> new Policy(Posture.VOLUNTARY, 0, 500, 10, Landing.TREASURY, Credit.ANNOUNCED, false, false);
            case "anarchist" -> new Policy(Posture.VOLUNTARY, 0, 500, 10, Landing.POOL, Credit.NONE, false, false);
            default -> FALLBACK;
        };
    }

    /** Assessments are judged weekly: at the daily beat when dayIndex % 7 == 0. */
    public static boolean assessmentWeek(long dayIndex) {
        return dayIndex >= 0 && dayIndex % 7 == 0;
    }

    /** True when this row assesses at all (a % exists and the posture binds). */
    public static boolean assessed(Policy p) {
        return p != null && p.assessPct() > 0
                && (p.posture() == Posture.COMPELLED || p.posture() == Posture.EXPECTED);
    }

    /**
     * The weekly assessment owed on a treasury: pct of the
     * above-floor surplus, capped at capPct of the whole treasury,
     * rounded to cents. At or below the floor: 0. A faith-tithe
     * row binds only adherent CEOs.
     */
    public static double assessmentAmount(double treasury, Policy p, boolean ceoAdherent) {
        if (!assessed(p)) return 0;
        if (p.faithTithe() && !ceoAdherent) return 0;
        if (treasury <= p.floor()) return 0;
        double due = (treasury - p.floor()) * Math.max(0, p.assessPct()) / 100.0;
        double cap = treasury * Math.max(0, p.capPct()) / 100.0;
        return Math.round(Math.min(due, cap) * 100.0) / 100.0;
    }

    /** Auto-debit rows: ONLY collective + technocracy (the stateLevy gate's own rule, mirrored). */
    public static boolean autoDebitAllowed(String governmentId) {
        return "collective".equalsIgnoreCase(governmentId) || "technocracy".equalsIgnoreCase(governmentId);
    }

    // ------------------------------------------------------------ the gift definition (§71.2, uniform)

    /** The three Companies form strings (DonationMath.FORM_* in ArgutusCompanies 1.3.14). */
    public static final String FORM_COIN = "COIN";
    public static final String FORM_WRITE_OFF = "WRITE_OFF";
    public static final String FORM_WAIVER = "WAIVER";
    private static final Set<String> GIFT_FORMS = Set.of(FORM_COIN, FORM_WRITE_OFF, FORM_WAIVER);

    /** True when the form string is one of the three gift forms. Raw goods ("GOODS") are NOT a gift in v1. */
    public static boolean isGiftForm(String form) {
        return form != null && GIFT_FORMS.contains(form.trim().toUpperCase(Locale.ROOT));
    }

    /** A gift counts when its form counts and its value is real (positive). */
    public static boolean countsAsGift(String form, double amount) {
        return isGiftForm(form) && amount > 0;
    }

    /** §71.2 form 2's value: owed − paid at forgiveness, never negative. */
    public static double writeOffValue(double totalOwedLocked, double paidTotal) {
        return Math.max(0, totalOwedLocked - paidTotal);
    }

    // ------------------------------------------------------------ soft teeth (§71.4, settled Q2)

    /** Seizure-risk index points per missed assessment (the §17 bond-default number). */
    public static final int SEIZURE_RISK_PER_MISS = 5;

    /** v1 has NO contract-board exclusion for arrears — pinned. */
    public static boolean boardExclusion() { return false; }

    /** Roll-shame prints beside the name only on the Fascist/Junta rows. */
    public static boolean rollShame(String governmentId) {
        return "fascist".equalsIgnoreCase(governmentId) || "junta".equalsIgnoreCase(governmentId);
    }

    /** Feudal flavour: a week's gift below this, with no assessment, still reads as a slight (no teeth). */
    public static final double FEUDAL_SLIGHT_BELOW = 100;

    // ------------------------------------------------------------ arrears book entries

    /** Arrears entry shape in the Director book: "companyUuid|amount|day". */
    public static String arrearsEntry(String companyUuid, double amount, long day) {
        return companyUuid + "|" + String.format(Locale.ROOT, "%.2f", Math.max(0, amount)) + "|" + day;
    }

    public static String arrearsCompany(String entry) {
        if (entry == null) return "";
        int cut = entry.indexOf('|');
        return cut < 0 ? entry : entry.substring(0, cut);
    }

    public static double arrearsAmount(String entry) {
        if (entry == null) return 0;
        String[] parts = entry.split("\\|");
        if (parts.length < 2) return 0;
        try { return Double.parseDouble(parts[1]); } catch (NumberFormatException e) { return 0; }
    }

    public static long arrearsDay(String entry) {
        if (entry == null) return -1;
        String[] parts = entry.split("\\|");
        if (parts.length < 3) return -1;
        try { return Long.parseLong(parts[2]); } catch (NumberFormatException e) { return -1; }
    }

    /** Total arrears a company owes in one book (0 when clear). */
    public static double arrearsTotal(java.util.List<String> arrears, String companyUuid) {
        double sum = 0;
        if (arrears != null) for (String e : arrears)
            if (companyUuid != null && companyUuid.equals(arrearsCompany(e))) sum += arrearsAmount(e);
        return sum;
    }

    /** True when an arrears entry for this company was already booked on this day (once per missed week). */
    public static boolean arrearsBookedOn(java.util.List<String> arrears, String companyUuid, long day) {
        if (arrears == null) return false;
        for (String e : arrears)
            if (companyUuid != null && companyUuid.equals(arrearsCompany(e)) && arrearsDay(e) == day) return true;
        return false;
    }
}
