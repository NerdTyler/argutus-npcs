package com.argutus.npcs.logic;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Autonomous growth loop (SPEC §25.12, Phase 9 wave 1): the PURE
 * decision core shared by NPC factions (full-auto, handicapped) and
 * player factions (mandate + posture scoped — the MIRROR). The loop
 * runs IN DEPENDENCY ORDER and steps may not be skipped:
 *   (1) FOOD SECURITY → (2) HOUSING → (3) POPULATION → (4) JOBS →
 *   (5) TERRITORY → (6) INSTITUTIONS.
 * Brakes are structural: food below the reserve target or beds below
 * citizens blocks every later expansion step; unemployment or a food
 * deficit pauses expansion and claim-buying; a treasury below its
 * reserve floor forces CONSOLIDATION behavior (housing/food fixes
 * only) whatever the posture says. Player-faction territory is the
 * QUEUE_CLAIM step here — this class still has no separate "buy a
 * claim" step, but §54 (1.5.16, Tyler's ruling 2026-11-29) reverses
 * the old "land is the leader's signature, NEVER a purchase" law
 * for the VICEROY mandate at EXECUTION time: a VICEROY Director
 * buys the queued step's target outright (ClaimPurchaseMath), and
 * every other mandate still queues it for the leader's signature.
 *
 * The Director's executable vocabulary is {@link Step} minus the
 * proposal/report steps. It deliberately contains NO war,
 * nationalization, government-change, dismiss/kill, ballot or
 * campaign action — the §25.7 NEVER list is enforced by ABSENCE.
 */
public final class GrowthLoopMath {
    private GrowthLoopMath() {}

    /** Growth stages on the same population-tier ladder players climb (§25.12). */
    public enum Stage { SEEDLING, HAMLET, TOWN, CITY }

    /** Leader-set growth posture for PLAYER factions (§25.12 mirror). NPC factions always run GROWTH under the handicap block. */
    public enum Posture { MAINTAIN, GROW, CONSOLIDATE }

    /** One loop step, in dependency order. */
    public enum Step {
        SECURE_FOOD,        // (1) farms/fisheries + reserve; buy contracts on shortfall
        SECURE_HOUSING,     // (2) beds ahead of citizens; projects from real materials, contracts on shortfall
        GROW_POPULATION,    // (3) migration pull on honest merits + modest pool hiring
        ASSIGN_JOBS,        // (4) desks/posts/company foundings absorb citizens
        EXPAND_TERRITORY,   // (5) NPC factions only: buy a contiguous claim when pressing + funded
        QUEUE_CLAIM,        // (5') player factions only: expansion claim — queued for leader approval, or (§54) bought outright by a VICEROY Director
        QUEUE_INSTITUTION,  // (6) school/temple/jail/market/dock/roads at thresholds
        FOUND_STATE_COMPANY,// (4b) §25.8 state companies (government-gated, budget-capped)
        REPORT_ONLY         // advisor/consolidation fallback: briefing lines, no execution
    }

    /** Live dashboard facts — what the Director sees (shown to the leader verbatim). */
    public record Dashboard(int citizens, int beds, int foodDays, int unemployed,
                            double treasury, double reserveFloor, int claims, int claimCap,
                            boolean foodDeficit, boolean projectActive, int runwayDays) {
        public int freeBeds() { return beds - citizens; }
        public boolean belowReserveFloor() { return treasury < reserveFloor; }
    }

    /** The day's plan: ordered steps to execute + the human-readable pause reasons (empty = unpaused). */
    public record Plan(List<Step> steps, List<String> pauseReasons, boolean consolidationMode, boolean runwayMode) {
        public Plan(List<Step> steps, List<String> pauseReasons, boolean consolidationMode) {
            this(steps, pauseReasons, consolidationMode, false);
        }
    }

    public static Stage stageFor(int qualifyingCitizens, int hamletAt, int townAt, int cityAt) {
        return switch (PopulationTiers.tierFor(qualifyingCitizens, hamletAt, townAt, cityAt)) {
            case NONE -> Stage.SEEDLING;
            case HAMLET -> Stage.HAMLET;
            case TOWN -> Stage.TOWN;
            case CITY -> Stage.CITY;
        };
    }

    /** Reserve floor the Director must defend: the larger of the flat floor and the ratio share of treasury law (§25: cautious reserves). */
    public static double reserveFloor(double treasury, double reserveRatio, double flatFloor) {
        return Math.max(0, Math.max(flatFloor, treasury * Math.max(0, Math.min(1, reserveRatio))));
    }

    /** Food reserve target in units: citizens × units/day × reserve days. */
    public static int foodReserveUnits(int citizens, double unitsPerDay, int reserveDays) {
        return (int) Math.ceil(Math.max(0, citizens) * Math.max(0, unitsPerDay) * Math.max(0, reserveDays));
    }

    /**
     * The loop itself. Pure: same dashboard + policy in, same plan out.
     *
     * @param npcFaction   true = NPC faction (full-auto under handicap); false = player faction (mirror)
     * @param mandate      player-faction mandate (ignored for NPC factions, which run VICEROY-equivalent)
     * @param posture      player-faction posture (NPC factions pass GROW)
     * @param expansionDay handicap gate: territory steps only on expansion-interval days (NPC factions)
     * @param claimCost    treasury cost of one claim (0 = unknown/free founding claim)
     */
    public static Plan decide(Dashboard d, boolean npcFaction, FactionDirectorMath.Mandate mandate,
                              Posture posture, int populationTarget, int foodReserveDays,
                              boolean expansionDay, double claimCost) {
        return decide(d, npcFaction, mandate, posture, populationTarget, foodReserveDays,
                expansionDay, claimCost, 0);
    }

    /**
     * The loop, with the §65 (1.5.23) runway gate: when the
     * treasury's runway (SustainabilityMath.runwayDays, carried
     * on the dashboard) falls below {@code runwayThresholdDays}
     * (config director.sustainability-runway-days; ≤ 0 disables
     * the gate), the Director defends the income base before any
     * expansion — food and housing fixes, job assignment and
     * state companies still run (they ARE the income base), but
     * recruitment, territory and institutions pause until the
     * buffer rebuilds. A priority rule, not new money: the same
     * vocabulary, re-ordered by the runway. The reserve-floor
     * consolidation above remains the harder brake beneath it.
     */
    public static Plan decide(Dashboard d, boolean npcFaction, FactionDirectorMath.Mandate mandate,
                              Posture posture, int populationTarget, int foodReserveDays,
                              boolean expansionDay, double claimCost, int runwayThresholdDays) {
        java.util.List<Step> steps = new java.util.ArrayList<>();
        java.util.List<String> pauses = new java.util.ArrayList<>();
        boolean advisorOnly = !npcFaction && mandate != FactionDirectorMath.Mandate.STEWARD
                && mandate != FactionDirectorMath.Mandate.VICEROY;
        boolean viceroy = npcFaction || mandate == FactionDirectorMath.Mandate.VICEROY;
        boolean consolidation = d.belowReserveFloor() || posture == Posture.CONSOLIDATE || d.foodDeficit();
        if (d.belowReserveFloor()) pauses.add("treasury " + (long) d.treasury() + " is below the reserve floor "
                + (long) d.reserveFloor() + " — consolidation mode (food/housing fixes only)");
        if (posture == Posture.CONSOLIDATE && !npcFaction) pauses.add("posture is CONSOLIDATE — hiring freeze, food/housing fixes only");
        if (d.foodDeficit()) pauses.add("food deficit — expansion and claim-buying paused until the town is fed");

        // (1) FOOD SECURITY — always first, never skipped, runs even in consolidation.
        if (d.foodDays() < foodReserveDays) steps.add(Step.SECURE_FOOD);
        // (2) HOUSING — beds ahead of citizens; also a consolidation-legal fix.
        if (d.freeBeds() <= 0) steps.add(Step.SECURE_HOUSING);

        if (advisorOnly) {
            steps.add(Step.REPORT_ONLY);
            if (mandate == FactionDirectorMath.Mandate.OFF) pauses.add("Director mandate is OFF — nothing runs");
            return new Plan(List.copyOf(steps), List.copyOf(pauses), consolidation);
        }
        if (consolidation) {
            steps.add(Step.REPORT_ONLY);
            return new Plan(List.copyOf(steps), List.copyOf(pauses), true);
        }

        // §65 runway gate: a short runway re-orders the day around the income
        // base. Food/housing fixes (already queued above) stay; jobs and state
        // companies stay (they produce the income); recruitment, territory and
        // institutions wait for the buffer. Not consolidation — the town is
        // above its floor and working, just not expanding on a thin purse.
        if (runwayThresholdDays > 0 && d.runwayDays() < runwayThresholdDays) {
            pauses.add("runway " + d.runwayDays() + "d is below the sustainability threshold "
                    + runwayThresholdDays + "d — income base first (food, housing, jobs), "
                    + "recruitment, territory and institutions paused until the buffer rebuilds");
            if (d.unemployed() > 0) steps.add(Step.ASSIGN_JOBS);
            if (viceroy) steps.add(Step.FOUND_STATE_COMPANY);
            return new Plan(List.copyOf(steps), List.copyOf(pauses), false, true);
        }

        // Brakes: unemployment pauses expansion + claims (jobs may still be assigned to fix it).
        boolean unemploymentBrake = d.citizens() > 0 && d.unemployed() * 2 > d.citizens();
        if (unemploymentBrake) pauses.add("unemployment " + d.unemployed() + "/" + d.citizens()
                + " — expansion and claim steps paused until citizens are absorbed into jobs");

        // (3) POPULATION — only with food at reserve AND beds ahead of citizens (the ordering law).
        boolean foodOk = d.foodDays() >= foodReserveDays && !d.foodDeficit();
        boolean bedsOk = d.freeBeds() > 0;
        boolean wantsGrowth = npcFaction || posture == Posture.GROW;
        if (wantsGrowth && viceroy) {
            if (!foodOk) pauses.add("no recruitment push while food (" + d.foodDays() + "d) is below the reserve target (" + foodReserveDays + "d)");
            else if (!bedsOk) pauses.add("no recruitment push while beds (" + d.beds() + ") do not exceed citizens (" + d.citizens() + ")");
            else if (populationTarget > 0 && d.citizens() >= populationTarget) pauses.add("population target " + populationTarget + " reached");
            else steps.add(Step.GROW_POPULATION);
        }
        // (4) JOBS — always allowed when there are unemployed citizens (it lifts the brake).
        if (d.unemployed() > 0) steps.add(Step.ASSIGN_JOBS);
        if (viceroy) steps.add(Step.FOUND_STATE_COMPANY);
        // (5) TERRITORY — gated by food, beds, unemployment, expansion day, cap and treasury-after-reserve.
        boolean pressing = d.claims() > 0 && d.citizens() >= Math.max(1, d.claims()) * 3;
        boolean funded = d.treasury() - claimCost >= d.reserveFloor();
        if (npcFaction) {
            if (!expansionDay) pauses.add("territory: not an expansion day (handicap interval)");
            else if (!foodOk) pauses.add("no claim purchase while food is below the reserve target");
            else if (unemploymentBrake) pauses.add("no claim purchase while unemployment brake is on");
            else if (!pressing) pauses.add("territory: population is not pressing claim capacity");
            else if (d.claims() >= d.claimCap()) pauses.add("territory: NPC claim cap " + d.claimCap() + " reached (handicap ≈1/3 of player cap)");
            else if (!funded) pauses.add("territory: treasury cannot cover claim cost + reserve floor");
            else steps.add(Step.EXPAND_TERRITORY);
        } else if (posture == Posture.GROW && viceroy) {
            // Player factions: the expansion step is QUEUE_CLAIM — queued for leader approval,
            // except that §54 (1.5.16) lets a VICEROY Director BUY the step's target outright
            // at execution (ClaimPurchaseMath.verdict). The plan shape is unchanged.
            if (pressing && foodOk && !unemploymentBrake) steps.add(Step.QUEUE_CLAIM);
            else if (pressing) pauses.add("claims held: food/unemployment brakes apply to the approval queue too");
        }
        // (6) INSTITUTIONS — queued from the town plan at thresholds (TownPlanner owns the queue shape).
        steps.add(Step.QUEUE_INSTITUTION);
        return new Plan(List.copyOf(steps), List.copyOf(pauses), false);
    }

    /** The Director's full executable vocabulary — asserted NEVER-list-free by tests. */
    public static Set<Step> directorVocabulary() { return EnumSet.allOf(Step.class); }

    /** True if a step name smuggles in a NEVER-list action (war/nationalize/government/dismiss/kill/ballot/campaign). */
    public static boolean vocabularyIsClean() {
        for (Step s : Step.values()) {
            String n = s.name();
            if (n.contains("WAR") || n.contains("NATIONAL") || n.contains("GOVERNMENT") || n.contains("DISMISS")
                    || n.contains("KILL") || n.contains("BALLOT") || n.contains("CAMPAIGN") || n.contains("PURGE")) return false;
        }
        // The shared FactionDirectorMath vocabulary must agree: its NEVER actions are never mandate-allowed.
        for (FactionDirectorMath.Action a : FactionDirectorMath.Action.values()) {
            if (FactionDirectorMath.neverAllowed(a)) {
                for (FactionDirectorMath.Mandate m : FactionDirectorMath.Mandate.values()) {
                    if (FactionDirectorMath.mandateAllows(m, a)) return false;
                }
                if (FactionDirectorMath.npcFactionAllowed(a)) return false;
            }
        }
        return true;
    }

    /** §25.8 flavor table: state-company form per government (null = this government founds none / flavor-only). */
    public static String stateCompanyForm(String governmentId) {
        if (governmentId == null) return null;
        return switch (governmentId.toLowerCase()) {
            case "fascist" -> "state enterprise";
            case "collective" -> "co-op";
            case "junta" -> "military supplier";
            case "theocracy" -> "temple workshop";
            case "monarchy" -> "crown company";
            case "feudal" -> "household company";
            case "technocracy" -> "certified firm";
            default -> null; // republic/oligarchy manage charters instead; anarchist has no state
        };
    }

    /** Seed-state shape (§25.12): SEEDED SMALL — a valid seed is a founder + a small founding population at Seedling stage. */
    public static boolean seedShapeValid(int foundingPopulation, int seedPopulationConfig, int citizenCap) {
        return foundingPopulation >= 2 && foundingPopulation <= Math.max(2, seedPopulationConfig) + 1
                && foundingPopulation < Math.max(3, citizenCap);
    }
}
