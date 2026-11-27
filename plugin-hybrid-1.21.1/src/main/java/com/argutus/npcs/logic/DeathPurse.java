package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.List;

/**
 * Death-purse waterfall (SPEC §5/§16, Tyler 2026-11-27): a dead NPC's
 * unspent purse is NOT burned. It flows back into the system:
 *   1. funeral/memorial cost (the only burn; doubles for Dread kills)
 *   2. estate share to the faction treasury, by government table
 *   3. household remainder split equally: company crew first, then
 *      faction citizens, then the owner; if literally nobody exists,
 *      the remainder burns (near-impossible edge, named in SPEC).
 * Pure transfer minus the funeral fee — killing for redistribution
 * creates nothing. Conservation: funeral + estate + household +
 * burnedRemainder == purse (to the cent).
 */
public final class DeathPurse {
    private DeathPurse() {}

    public record Share(String recipientKey, double amount) {}
    public record Result(double funeralBurn, double estate, List<Share> household, double burnedRemainder) {}

    public static double estatePercent(String governmentId) {
        if (governmentId == null) return 0;
        return switch (governmentId.toLowerCase()) {
            case "fascist" -> 0.50;
            case "feudal" -> 0.60;   // lord's right; two-level lord/crown split flattens to treasury (no two-level API)
            case "monarchy" -> 0.40;
            case "junta" -> 0.40;
            case "theocracy" -> 0.30; // temple tithe -> treasury
            case "technocracy" -> 0.25;
            case "republic" -> 0.20;
            case "oligarchy" -> 0.10; // cheap probate: money stays in private hands
            case "collective" -> 1.00; // to the communal pool = the faction treasury that funds stipends/dividends
            case "warband" -> 0.50;   // chief's tribute -> treasury
            case "anarchist" -> 0.0;  // no state to inherit
            default -> 0.0;
        };
    }

    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }

    /**
     * @param purse          the dead NPC's unspent purse (>= 0)
     * @param governmentId   victim's faction government, or null
     * @param factionOwned   whether an estate share applies at all (faction citizens/workers)
     * @param funeralCost    base funeral/memorial cost (config)
     * @param dreadKill      true when the owner killed their own (funeral multiplier applies)
     * @param dreadFuneralMultiplier config multiplier for dread-kill funerals
     * @param crewKeys       other NPC employees of the victim's company (recipient keys "NPC:<uuid>")
     * @param citizenKeys    citizens of the victim's faction (recipient keys "NPC:<uuid>")
     * @param ownerKey       fallback recipient ("NPC:<uuid>", "PLAYER:<uuid>", "FACTION:<uuid>") or null
     */
    public static Result distribute(double purse, String governmentId, boolean factionOwned,
                                    double funeralCost, boolean dreadKill, double dreadFuneralMultiplier,
                                    List<String> crewKeys, List<String> citizenKeys, String ownerKey) {
        return distribute(purse, governmentId, factionOwned, funeralCost, dreadKill, dreadFuneralMultiplier,
                List.of(), crewKeys, citizenKeys, ownerKey);
    }

    /**
     * v1.1 Generations: CHILDREN/household are the FIRST heirs — when
     * the deceased leaves living children, the household remainder
     * goes to them before crew, citizens or owner (SPEC §28.1).
     */
    public static Result distribute(double purse, String governmentId, boolean factionOwned,
                                    double funeralCost, boolean dreadKill, double dreadFuneralMultiplier,
                                    List<String> childrenKeys, List<String> crewKeys, List<String> citizenKeys, String ownerKey) {
        double p = Math.max(0, purse);
        double funeral = Math.min(p, round2(Math.max(0, funeralCost) * (dreadKill ? Math.max(1.0, dreadFuneralMultiplier) : 1.0)));
        double remainder = round2(p - funeral);
        double estate = factionOwned ? round2(remainder * estatePercent(governmentId)) : 0;
        double rest = round2(remainder - estate);
        List<String> recipients = childrenKeys != null && !childrenKeys.isEmpty() ? childrenKeys
                : crewKeys != null && !crewKeys.isEmpty() ? crewKeys
                : citizenKeys != null && !citizenKeys.isEmpty() ? citizenKeys
                : ownerKey != null ? List.of(ownerKey) : List.of();
        List<Share> shares = new ArrayList<>();
        double burned = 0;
        if (recipients.isEmpty()) {
            burned = rest;
        } else if (rest > 0) {
            double each = round2(rest / recipients.size());
            double given = 0;
            for (int i = 0; i < recipients.size(); i++) {
                double amt = (i == recipients.size() - 1) ? round2(rest - given) : each;
                shares.add(new Share(recipients.get(i), amt));
                given = round2(given + amt);
            }
        }
        return new Result(funeral, estate, shares, burned);
    }
}
