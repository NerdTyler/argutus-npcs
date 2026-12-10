package com.argutus.npcs.logic;

/**
 * Unions & guilds, second layer (SPEC §90.2, NPCs 1.5.53 — design
 * §14) over the §57 locals: named-leader wage bargaining, coordinated
 * strikes, referendum endorsement, guild craft monopoly /
 * apprenticeship / quality mark, per-government treatment, and
 * company/government counterplay pricing. §57 premium/dues/strike
 * arithmetic stays in LaborUnionMath — nothing there is retuned.
 */
public final class UnionGuildMath {
    private UnionGuildMath() {}

    private static double r4(double v) { return Math.round(v * 10000.0) / 10000.0; }
    private static double r2(double v) { return Math.round(v * 100.0) / 100.0; }

    /** How a government treats independent labour organization (§14 table). */
    public static String treatment(String gov) {
        if (gov == null) return "none";
        return switch (gov.toLowerCase()) {
            case "collective" -> "absorbed";        // voice without independence
            case "fascist" -> "syndicate";          // state syndicate, underground organizing
            case "junta" -> "banned";               // independent unions banned
            case "republic" -> "protected";         // protected, restriction only by ballot
            case "oligarchy" -> "bribed";           // leaders are bought
            case "feudal", "monarchy" -> "chartered"; // guilds chartered by the lord/crown
            case "theocracy" -> "guild";            // approved guilds, faith tithe
            case "technocracy" -> "council";
            case "anarchist" -> "syndicate-free";   // syndicates are the closest thing to government
            case "warband" -> "none";
            default -> "none";
        };
    }

    /** Underground organizing happens where independent locals are banned/syndicated. */
    public static boolean undergroundOrganizing(String gov) {
        String t = treatment(gov);
        return t.equals("banned") || t.equals("syndicate");
    }

    /**
     * Wage-floor demand a named leader tables: arrears and discontent
     * raise it, contentment lowers it, membership gives it weight.
     * Returns demanded floor as % over base wage, capped.
     */
    public static double bargainingDemandPct(double currentFloorPct, int arrearsDays,
                                             int contentDays, int members, double capPct) {
        double demand = Math.max(0, currentFloorPct);
        demand += Math.min(15, Math.max(0, arrearsDays) * 3.0);
        if (contentDays >= LaborUnionMath.CONTENT_DAYS) demand -= 2.0;
        demand += Math.min(5, Math.max(0, members) * 0.25);
        return r2(Math.max(0, Math.min(Math.max(0, capPct), demand)));
    }

    /**
     * Employer verdict on a demand, deterministic: accepts when the
     * treasury covers the raise with margin, or when a strike would
     * cost more than the raise; refuses (arrears/strike theater) else.
     */
    public static boolean employerAccepts(double demandPct, double currentFloorPct,
                                          double employerTreasury, double dailyWageBill,
                                          boolean strikeThreatCredible) {
        double raise = Math.max(0, demandPct - currentFloorPct) / 100.0 * Math.max(0, dailyWageBill);
        if (raise <= 0) return true;
        if (employerTreasury >= raise * 30) return true;          // a month of the raise in hand
        return strikeThreatCredible && employerTreasury >= raise * 7;
    }

    /** Coordinated strike: enough same-faction locals striking together pull the rest out. */
    public static boolean coordinatedStrike(int strikingLocals, int totalLocals, double shareThreshold) {
        if (totalLocals <= 0 || strikingLocals <= 0) return false;
        return (double) strikingLocals / totalLocals >= Math.max(0, Math.min(1, shareThreshold));
    }

    /** Referendum endorsement sympathy tick: membership share + fund voice, capped. */
    public static double endorsementEffect(int members, int citizens, double fund, double cap) {
        double share = citizens <= 0 ? 0 : (double) Math.max(0, members) / citizens;
        double pts = share * 2.0 + Math.min(0.3, Math.sqrt(Math.max(0, fund)) * 0.005);
        return r4(Math.min(Math.max(0, cap), pts));
    }

    // ------------------------------------------------------------ guilds

    /** Guild entry fee (craft monopoly rent), scaled by quality standing. */
    public static double guildEntryFee(double baseFee, boolean qualityMark) {
        return r2(Math.max(0, baseFee) * (qualityMark ? 1.5 : 1.0));
    }

    /** Quality mark: contented, arrears-free, enough masters to vouch. */
    public static boolean qualityMarkEligible(int contentDays, double arrearsAmount, int members, int minMembers) {
        return contentDays >= LaborUnionMath.CONTENT_DAYS && arrearsAmount <= 0 && members >= minMembers;
    }

    /** Contract-preference bonus a quality mark earns (fraction, capped by caller config). */
    public static double qualityContractBonus(boolean qualityMark, double bonus) {
        return qualityMark ? Math.max(0, bonus) : 0;
    }

    /** Apprenticeship skill growth per day under a guild (masters teach). */
    public static double apprenticeshipGain(int masters, boolean qualityMark) {
        if (masters <= 0) return 0;
        return r4(Math.min(0.05, 0.01 + masters * 0.002) * (qualityMark ? 1.5 : 1.0));
    }

    /** Craft monopoly: non-guild hiring in the craft costs the entry fee or is refused where chartered. */
    public static boolean monopolyBlocks(String gov, boolean guildExists, boolean entrantPaidFee) {
        if (!guildExists || entrantPaidFee) return false;
        String t = treatment(gov);
        return t.equals("chartered") || t.equals("guild");
    }

    // ------------------------------------------------------------ counterplay

    /** Lockout: employer shuts the local out — production stops, grievance grows (caller posts it). */
    public static double lockoutGrievance(int members, int lockoutDays) {
        return r4(Math.min(2.0, Math.max(0, members) * 0.05 + Math.max(0, lockoutDays) * 0.1));
    }

    /** Dues treasury after a day: dues in, stipends/organizing out, never negative. */
    public static double treasuryAfter(double fund, double duesIn, double stipendsOut, double organizingOut) {
        return r2(Math.max(0, fund + Math.max(0, duesIn) - Math.max(0, stipendsOut) - Math.max(0, organizingOut)));
    }

    /** Bribe-the-leader price scale by treatment: Oligarchy cheap, Collective near-impossible. */
    public static double leaderBribeScale(String gov) {
        return switch (treatment(gov)) {
            case "bribed" -> 0.6;
            case "protected" -> 1.2;
            case "absorbed" -> 2.0;
            case "banned", "syndicate" -> 0.8;
            default -> 1.0;
        };
    }
}
