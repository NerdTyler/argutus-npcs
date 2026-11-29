package com.argutus.npcs.logic;

/**
 * Faction Director math (SPEC §25, revised 2026-11-27): ONE decision
 * engine serves NPC factions (full-auto, handicapped) and player
 * factions (mandate-scoped aide). This class holds the testable
 * rules: the mandate × action gating matrix, budget caps, the NPC
 * handicap block, and the graduation handicap-lift. Pure logic.
 */
public final class FactionDirectorMath {
    private FactionDirectorMath() {}

    /** Mandate levels a player-faction leader can grant (default OFF, revocable instantly). */
    public enum Mandate { OFF, ADVISOR, STEWARD, VICEROY }

    /** The Director's action vocabulary — shared with the company director's world. */
    public enum Action {
        PROPOSE,              // briefing / suggested actions (advisor)
        POST_BUY_CONTRACT,    // standing orders: food/materials within budget
        PAY_WAGES,            // payroll execution under standing orders
        MAINTAIN_ROADS,       // keep routes at grade
        APPROVE_REQUEST,      // citizen/transit requests under a value cap
        HIRE_CITIZENS,        // toward a leader-set population target
        QUEUE_BUILDING,       // from the leader-approved plan list
        AUTO_PLOT,            // §25.7 amendment (2026-11-28): VICEROY + leader opt-in ONLY — pick a plot inside ALREADY-OWNED claims
        AUTO_PLAN,            // §25.7 amendment (2026-11-28): VICEROY + leader opt-in ONLY — auto-approve STOCK templates only
        AUTO_CHEST,           // §25.7 amendment extension (2026-11-28): VICEROY + leader opt-in ONLY — designate EXISTING store chests, never place one
        FOUND_COMPANY,        // state companies (government-gated, §25 C)
        DECLARE_WAR,          // NEVER for a director, at any mandate
        NATIONALIZE,          // NEVER
        CHANGE_GOVERNMENT,    // NEVER
        DISMISS_NPC           // NEVER — a director cannot purge (no Dread generation)
    }

    /** Actions a director may NEVER perform, whatever the mandate — hard limits, not config. */
    public static boolean neverAllowed(Action a) {
        return a == Action.DECLARE_WAR || a == Action.NATIONALIZE
                || a == Action.CHANGE_GOVERNMENT || a == Action.DISMISS_NPC;
    }

    /**
     * Mandate gating for PLAYER factions. NPC factions run their own
     * full-auto column via {@link #npcFactionAllowed(Action)}.
     */
    public static boolean mandateAllows(Mandate m, Action a) {
        if (neverAllowed(a)) return false;
        return switch (m) {
            case OFF -> false;
            case ADVISOR -> a == Action.PROPOSE;
            case STEWARD -> a == Action.PROPOSE || a == Action.POST_BUY_CONTRACT || a == Action.PAY_WAGES
                    || a == Action.MAINTAIN_ROADS || a == Action.APPROVE_REQUEST;
            case VICEROY -> true; // everything except the NEVER list; company founding additionally needs the government gate (foundingAllowed)
        };
    }

    /** NPC factions: the Director is the executive — everything except the NEVER list and offensive-war/espionage rules (checked separately). */
    public static boolean npcFactionAllowed(Action a) {
        return !neverAllowed(a);
    }

    /**
     * §44 (1.5.9): the Faction AI gate — TOWN flag × mandate. Tyler's
     * ruling is city-by-city, so the flag is the DECIDING TOWN's
     * ai-enabled (model/Town), never a faction-wide one: a town whose
     * flag is OFF gets no Director decisions at ANY mandate level
     * (VICEROY included), while a sibling town with ON proceeds under
     * the same mandate untouched. ON preserves the mandate's own
     * behaviour exactly (an OFF mandate still decides nothing). NPC
     * factions call this with VICEROY — their standing executive
     * level — so the town flag alone decides.
     */
    public static boolean aiDecides(boolean townAiEnabled, Mandate mandate) {
        return townAiEnabled && mandate != Mandate.OFF;
    }

    /** State-company founding also requires VICEROY — or a one-click leader approval of an advisor proposal (runtime path). */
    public static boolean foundingAllowed(Mandate m, boolean leaderApprovedProposal) {
        return m == Mandate.VICEROY || leaderApprovedProposal;
    }

    /** Which governments' states found companies at all (Republic/Oligarchy/Anarchist asymmetry, SPEC §25 C). */
    public static boolean governmentFoundsStateCompanies(String governmentId) {
        if (governmentId == null) return false;
        return switch (governmentId.toLowerCase()) {
            case "fascist", "collective", "junta", "theocracy", "monarchy", "feudal", "technocracy" -> true;
            default -> false; // republic + oligarchy manage charters instead; anarchist has no state
        };
    }

    /** Anarchist directors cap at STEWARD (a "coordinator", not a state). */
    public static Mandate mandateCap(String governmentId) {
        if (governmentId != null && governmentId.equalsIgnoreCase("anarchist")) return Mandate.STEWARD;
        return Mandate.VICEROY;
    }

    /**
     * AUTO-PLOT gate (§25.7 amendment): VICEROY mandate AND the
     * leader's autoplot opt-in AND the budget caps. Any one missing =
     * no auto action. Lower mandates ignore the toggle entirely.
     */
    public static boolean autoPlotAllowed(Mandate m, boolean optIn, double actionCost,
                                          double spentToday, double actionCap, double dailyCap) {
        return m == Mandate.VICEROY && optIn && mandateAllows(m, Action.AUTO_PLOT)
                && withinBudget(actionCost, spentToday, actionCap, dailyCap);
    }

    /** AUTO-PLAN gate (§25.7 amendment): same shape as auto-plot — VICEROY + opt-in + budget. */
    public static boolean autoPlanAllowed(Mandate m, boolean optIn, double actionCost,
                                          double spentToday, double actionCap, double dailyCap) {
        return m == Mandate.VICEROY && optIn && mandateAllows(m, Action.AUTO_PLAN)
                && withinBudget(actionCost, spentToday, actionCap, dailyCap);
    }

    /** AUTO-CHEST gate (§25.7 amendment extension): same shape as auto-plot — VICEROY + opt-in + budget. */
    public static boolean autoChestAllowed(Mandate m, boolean optIn, double actionCost,
                                           double spentToday, double actionCap, double dailyCap) {
        return m == Mandate.VICEROY && optIn && mandateAllows(m, Action.AUTO_CHEST)
                && withinBudget(actionCost, spentToday, actionCap, dailyCap);
    }

    /** Budget enforcement: a single action and a whole day both respect their caps. */
    public static boolean withinBudget(double actionCost, double spentToday, double actionCap, double dailyCap) {
        return actionCost <= Math.max(0, actionCap) && spentToday + actionCost <= Math.max(0, dailyCap);
    }

    // ---------- the NPC handicap block (config npc-faction.*) ----------

    public record Handicap(double claimCapFraction, int citizenCap, double buildCadenceMult,
                           double bidPenaltyExtra, int expansionIntervalDays, double reserveRatio) {
        public static Handicap defaults(int playerCitizenCap) {
            return new Handicap(1.0 / 3.0, Math.min(15, playerCitizenCap), 0.7, 0.10, 3, 0.35);
        }
    }

    public static int npcClaimCap(int playerClaimCap, Handicap h) {
        return Math.max(1, (int) Math.floor(playerClaimCap * h.claimCapFraction()));
    }

    /** Director competence: project progress runs at the cadence multiplier (0.7 = slower towns). */
    public static double handicappedProgress(double baseProgress, Handicap h) {
        return baseProgress * h.buildCadenceMult();
    }

    /** NPC-faction company bids are worse: the NPC-company bid discount PLUS the faction handicap. */
    public static double effectiveBidDiscount(double npcCompanyDiscount, Handicap h) {
        return Math.min(0.9, npcCompanyDiscount + h.bidPenaltyExtra());
    }

    /** Expansion decisions happen on the interval, not daily opportunism. */
    public static boolean expansionDay(int daysSinceFounding, Handicap h) {
        return daysSinceFounding % Math.max(1, h.expansionIntervalDays()) == 0;
    }

    /** Graduation lift: as an NPC faction becomes a player faction, handicaps decay toward 1.0 (no handicap) at the config rate. */
    public static double liftedClaimFraction(double currentFraction, double liftPerDay, int daysSinceGraduation) {
        return Math.min(1.0, currentFraction + Math.max(0, liftPerDay) * Math.max(0, daysSinceGraduation));
    }

    /** Offensive war/espionage against PLAYER factions is forbidden for NPC factions (defense + NPC-vs-NPC allowed). */
    public static boolean offensiveActionAllowed(boolean targetIsPlayerFaction, boolean defensive) {
        return defensive || !targetIsPlayerFaction;
    }
}
