package com.argutus.npcs.logic;

import com.argutus.npcs.model.NpcRole;

import java.util.Map;

/**
 * Injury, healing and the third strike (SPEC §66, 1.5.24 — Tyler
 * 2026-11-29 15:33–15:35 EST). Pure math: every number the runtime
 * needs lives here so the tables can be audited without a server.
 *
 * Tyler's orders, as decided law:
 *  - "let npcs get injured and taken to a hospital/healing station
 *    to get healed" (15:33) — injury comes from REAL dangers: the
 *    work itself, weighted by how dangerous the role is and how
 *    exposed the town is. No random death dice anywhere in §66.
 *  - "let them die after a couple times getting injured" (15:33) —
 *    the mark is persistent: see {@link #thirdStrikeKills}.
 *  - "they can heal slowly on their own, hospital/healing station
 *    speeds it up" (15:34) — baseline recovery is NATURAL and SLOW
 *    everywhere; nobody needs a building to heal. Care is an
 *    accelerator, never a gate.
 *  - "add it into industry as well, so companies and individuals
 *    can setup hospitals to make money" + "based on gov type"
 *    (15:35) — healing is a §56 industry with real fee transfers
 *    and a full per-government healthcare table ({@link #careFor}).
 *
 * THE DEATH RULE, in plain words: a citizen walks away from two
 * injuries. The THIRD injury kills them — unless a staffed hospital
 * or a temple takes them in, and even then survival is a gamble
 * weighted by the quality of care ({@link #thirdStrikeSurvivalChance}).
 * A FOURTH injury always kills; no building and no roll saves them.
 */
public final class InjuryMath {
    private InjuryMath() {}

    // ------------------------------------------------------------ danger

    /**
     * Base injury chance per WORKING day, by role — the danger of
     * the work itself. HOT trades work underground, at height, or
     * under arms; WARM trades work the field with tools; MID trades
     * work at home with fire and blades; COOL roles work indoors.
     * RESIDENTs do not work and never roll.
     */
    public static double dangerFor(NpcRole role) {
        if (role == null) return 0.0;
        return switch (role) {
            case MINER, DIGGER -> 0.018;                    // HOT: underground industry
            case GUARD -> 0.016;                            // HOT: arms + the hunter industry
            case WOODCUTTER, FISHER, BUILDER, HAULER -> 0.010; // WARM: field trades
            case FARMER, BAKER -> 0.006;                    // MID: home trades, tools + fire
            case SHOPKEEPER, BANKER, BROKER, TEACHER,
                 HEALER, PRIEST, AMBASSADOR -> 0.002;       // COOL: indoor service
            case RESIDENT -> 0.0;                           // not working — no roll
        };
    }

    /**
     * Exposure multiplier from town facts: a town HELD BY FORCE
     * (§64 seizure) is a dangerous place to work; a faction AT WAR
     * exposes its guards most and everyone a little.
     */
    public static double exposureMult(boolean guard, boolean factionAtWar, boolean townForceHeld) {
        double m = 1.0;
        if (townForceHeld) m *= 1.5;
        if (factionAtWar) m *= guard ? 1.5 : 1.15;
        return m;
    }

    /** One day's injury roll for one working citizen. */
    public static boolean injuredToday(double danger, double exposureMult, double roll) {
        return roll < Math.max(0.0, danger) * Math.max(0.0, exposureMult);
    }

    // ------------------------------------------------------------ severity + recovery

    public enum Severity {
        MINOR(2), SERIOUS(5), GRIEVOUS(10);
        /** Unassisted recovery days before frailty/care/quality shape them. */
        public final int baseDays;
        Severity(int baseDays) { this.baseDays = baseDays; }
    }

    /** Severity off one roll: most injuries are minor; one in ten is grievous. */
    public static Severity severityFor(double roll) {
        if (roll < 0.60) return Severity.MINOR;
        if (roll < 0.90) return Severity.SERIOUS;
        return Severity.GRIEVOUS;
    }

    /** Where the injured citizen is actually being cared for. */
    public enum Care {
        /** Home, alone with time — Tyler's settled baseline (15:34). */
        HOME(1.0),
        /** A hospital building stands but no healer staffs it: shelter and supplies help some. */
        STATION_UNSTAFFED(0.7),
        /** A temple with a priest: the Faith door — prayer, rest, and a priest's hands. */
        TEMPLE(0.55),
        /** A hospital with a healer on staff: the full accelerator. */
        STATION(0.35);
        /** Recovery-days multiplier: lower is faster. */
        public final double dayMult;
        Care(double dayMult) { this.dayMult = dayMult; }
        /** Care that counts as STAFFED for the third-strike gamble. */
        public boolean staffed() { return this == STATION || this == TEMPLE; }
    }

    /** Frailty: each injury already on the record makes the next one slower to mend. */
    public static double frailtyMult(int priorInjuries) {
        return 1.0 + 0.5 * Math.max(0, priorInjuries);
    }

    /** Government care quality bends recovery a little (HealthMath's table, reused — §66 does not fork it). */
    public static double qualityFactor(double healthcareQuality) {
        return 1.2 - 0.4 * Math.max(0.0, Math.min(1.0, healthcareQuality));
    }

    /**
     * Total recovery days for one injury: severity base × frailty
     * (prior injuries) × care accelerator × government quality,
     * plus the road day when care is in another town (§37 transit —
     * nobody teleports). Always at least one day.
     */
    public static int recoveryDays(Severity sev, int priorInjuries, Care care,
                                   double healthcareQuality, boolean awayFromHome) {
        double days = sev.baseDays * frailtyMult(priorInjuries) * care.dayMult * qualityFactor(healthcareQuality);
        int out = (int) Math.ceil(days);
        if (awayFromHome) out += 1;
        return Math.max(1, out);
    }

    // ------------------------------------------------------------ the third strike

    /**
     * THE DEATH RULE. {@code countAfter} is the citizen's injury
     * count INCLUDING the injury that just landed.
     *  - 1st and 2nd injuries: never fatal, anywhere, under any care.
     *  - 3rd injury: fatal UNLESS the citizen is under staffed care
     *    (a staffed hospital or a temple) AND the survival roll lands.
     *  - 4th injury and beyond: always fatal. No exceptions.
     */
    public static boolean thirdStrikeKills(int countAfter, Care care, double healthcareQuality,
                                           double govSurvivalBonus, double roll) {
        if (countAfter <= 2) return false;
        if (countAfter >= 4) return true;
        if (!care.staffed()) return true;
        return roll >= thirdStrikeSurvivalChance(healthcareQuality, govSurvivalBonus);
    }

    /**
     * Survival chance on a treated third strike: a base one-in-four,
     * plus half the government's care quality, plus any government
     * triage bonus (Technocracy's data triage, §66 table). Even the
     * best care in the world is a gamble, never a certainty.
     */
    public static double thirdStrikeSurvivalChance(double healthcareQuality, double govBonus) {
        double q = Math.max(0.0, Math.min(1.0, healthcareQuality));
        return Math.max(0.0, Math.min(0.9, 0.25 + 0.5 * q + govBonus));
    }

    // ------------------------------------------------------------ fees (§66 industry money)

    /** Base treatment fee by severity, against the 25/day citizen wage (§65's shipped economy). */
    public static double baseFee(Severity sev, double minor, double serious, double grievous) {
        return switch (sev) {
            case MINOR -> minor;
            case SERIOUS -> serious;
            case GRIEVOUS -> grievous;
        };
    }

    // ------------------------------------------------------------ the per-government healthcare table

    /** Who may run a healing station under this government. */
    public enum Operate {
        /** The state only — private stations stand but are never routed a faction patient. */
        STATE_ONLY,
        /** Anyone may operate; the market sets the terms. */
        PRIVATE_FREE,
        /** Temples first; secular stations serve where no temple path exists. */
        FAITH_FIRST,
        /** State and chartered/private provision side by side. */
        MIXED,
        /** No system at all — whoever sets up, sets up. */
        ANY
    }

    /**
     * One government's healthcare settlement: who may operate, what
     * share of the fee the PATIENT bears (the rest is the treasury's,
     * or — in a theocracy at the temple — the faith's upkeep borne by
     * the state), the fee posture multiplier, whether the temple door
     * is routed at all, whether guards take bed priority (military
     * triage), whether a broke patient's share is covered by mutual
     * aid from the town pool, and any triage bonus to the third-
     * strike survival chance. Consistent with the §53 rent table,
     * the §56 market guardrails, the §57 union matrix and the §58
     * requisition table — the same governments, the same characters.
     */
    public record GovCare(Operate operate, double patientShare, double feeMult,
                          boolean templeRouted, boolean guardPriority, boolean mutualAid,
                          double survivalBonus) {}

    private static final Map<String, GovCare> CARE = Map.ofEntries(
            // State hospitals, treasury pays, private practice banned — care as an arm of the state.
            Map.entry("fascist",     new GovCare(Operate.STATE_ONLY,   0.0,  1.0,  false, false, false, 0.0)),
            // State wards, free at the point of care, tax-funded — the collective carries its own.
            Map.entry("collective",  new GovCare(Operate.STATE_ONLY,   0.0,  1.0,  true,  false, false, 0.0)),
            // State-run, efficiency-priced, data-triaged — the patient pays a quarter, triage is the best anywhere.
            Map.entry("technocracy", new GovCare(Operate.STATE_ONLY,   0.25, 0.8,  false, false, false, 0.10)),
            // Military triage: soldiers first, the treasury pays for its own; civilians pay their own way.
            Map.entry("junta",       new GovCare(Operate.STATE_ONLY,   1.0,  1.0,  false, true,  false, 0.0)),
            // The temple IS the system: adherents are carried by the faith (state-borne), others pay.
            Map.entry("theocracy",   new GovCare(Operate.FAITH_FIRST,  0.0,  1.0,  true,  false, false, 0.0)),
            // Crown-chartered provision, split payer — the crown's charity covers half.
            Map.entry("monarchy",    new GovCare(Operate.MIXED,        0.5,  1.0,  true,  false, false, 0.0)),
            // Mixed public/private, split payer, regulated fees.
            Map.entry("republic",    new GovCare(Operate.MIXED,        0.5,  1.0,  true,  false, false, 0.0)),
            // Manor and church provision, dues-funded — dues already paid cover half the coin.
            Map.entry("feudal",      new GovCare(Operate.MIXED,        0.5,  1.0,  true,  false, false, 0.0)),
            // Private clinics, patient pays, market prices — the best care money buys, if you have money.
            Map.entry("oligarchy",   new GovCare(Operate.PRIVATE_FREE, 1.0,  1.25, true,  false, false, 0.0)),
            // A camp surgeon if anyone bothers — coin or kind, no system behind it.
            Map.entry("warband",     new GovCare(Operate.ANY,          1.0,  1.0,  true,  false, false, 0.0)),
            // Voluntary and mutual — nobody's monopoly; the town pool covers a broke neighbour's share.
            Map.entry("anarchist",   new GovCare(Operate.ANY,          1.0,  1.0,  true,  false, true,  0.0))
    );

    /** The healthcare settlement for a government id (unknown ids read as the republic's mixed default). */
    public static GovCare careFor(String governmentId) {
        if (governmentId == null) return CARE.get("republic");
        return CARE.getOrDefault(governmentId.toLowerCase(), CARE.get("republic"));
    }

    /**
     * The patient's share of one treatment's fee, with the table's
     * two named exceptions inside it:
     *  - JUNTA: the treasury pays in full for its own soldiers
     *    (GUARD role) — military triage is also a pay rule.
     *  - THEOCRACY: the table's 0.0 share is the TEMPLE's — an
     *    adherent is carried by the faith. At a secular station an
     *    adherent is still carried (their tithe already paid), but
     *    a non-adherent pays in full.
     */
    public static double patientShareFor(GovCare care, String governmentId, NpcRole role,
                                         Care path, boolean adherent) {
        if (care == null) return 1.0;
        if ("junta".equalsIgnoreCase(governmentId) && role == NpcRole.GUARD) return 0.0;
        if ("theocracy".equalsIgnoreCase(governmentId) && path != null && path != Care.TEMPLE && !adherent) return 1.0;
        return care.patientShare();
    }

    /** May a station with this operator serve a faction patient under this government? */
    public static boolean operatorAllowed(GovCare care, String operatorType) {
        if (care == null || operatorType == null) return true;
        if (care.operate() == Operate.STATE_ONLY) return "TOWN".equals(operatorType);
        return true;
    }

    /** The full fee for one treatment: severity base × the government's price posture. */
    public static double feeFor(Severity sev, GovCare care, double minor, double serious, double grievous) {
        double mult = care == null ? 1.0 : care.feeMult();
        return Math.round(baseFee(sev, minor, serious, grievous) * mult * 100.0) / 100.0;
    }
}
