package com.argutus.npcs.logic;

/**
 * State-religion choice & switching rules (FAITH-SPEC §F9).
 * Switching is a DECISION, not a toggle: authority by government,
 * a presence condition for the incoming faith, a 30-day cooldown,
 * a wartime ban, rededication costs, and the abandoned-faithful
 * consequences — including the loyalist remnant when a majority
 * faith is dropped. Pure logic, tested.
 */
public final class FaithSwitchMath {
    private FaithSwitchMath() {}

    public enum Authority { DECREE, DECREE_WITH_COUNCIL, MEMBER_VOTE, CONCLAVE, FIEF_ASSENT, TRIBUNAL, CHARTER_AMENDMENT, CONSENSUS, GLORY_DEED }

    /** Who may authorize a state-faith change, mirroring each government's decision style. */
    public static Authority authorityFor(String governmentId) {
        if (governmentId == null) return Authority.DECREE;
        return switch (governmentId.toLowerCase()) {
            case "fascist", "monarchy" -> Authority.DECREE;
            case "junta" -> Authority.DECREE_WITH_COUNCIL;
            case "republic", "collective" -> Authority.MEMBER_VOTE;
            case "theocracy" -> Authority.CONCLAVE; // and a regime event — see FAITH-SPEC §F9
            case "feudal" -> Authority.FIEF_ASSENT; // fiefs may keep the old faith: instant patchwork
            case "technocracy" -> Authority.TRIBUNAL;
            case "oligarchy" -> Authority.CHARTER_AMENDMENT;
            case "anarchist" -> Authority.CONSENSUS; // mostly fails to bind anyone, flavorfully
            case "warband" -> Authority.GLORY_DEED; // the chief's word after a glory deed
            default -> Authority.DECREE;
        };
    }

    /**
     * Theocracy founding privilege (Tyler's rule): a faction founded
     * as a Theocracy designs its religion inside the founding flow —
     * name, 2 tenets, stance — at NO separate founding cost, state
     * faith set automatically, founder recorded as prophet-figure.
     * A later CONVERSION to Theocracy without a state faith grants
     * the same one-time found-or-adopt privilege.
     */
    public static boolean theocracyFoundingPrivilege(boolean foundedAsTheocracy,
                                                     boolean convertedToTheocracyWithoutStateFaith) {
        return foundedAsTheocracy || convertedToTheocracyWithoutStateFaith;
    }

    /**
     * Presence condition: the incoming faith needs a real foothold —
     * ≥10% of citizens adherent OR an active temple/shrine of it in
     * faction land. Waived for secularization (switching to NO state
     * faith) and for the Theocracy founding privilege.
     */
    public static boolean presenceSatisfied(double incomingSharePercent, boolean hasTempleOfFaith,
                                            boolean switchingToNone, boolean foundingPrivilege) {
        if (switchingToNone || foundingPrivilege) return true;
        return incomingSharePercent >= 10.0 || hasTempleOfFaith;
    }

    /**
     * Cooldown + wartime ban: minimum days between state-faith
     * changes (config, default 30), and NO switches during a
     * declared war — except government-change-forced ones (a flip or
     * coup that changes the government drags the settlement with it).
     */
    public static boolean timingAllowed(int daysSinceLastChange, int cooldownDays,
                                        boolean inDeclaredWar, boolean forcedByGovernmentChange) {
        if (inDeclaredWar && !forcedByGovernmentChange) return false;
        return daysSinceLastChange >= Math.max(0, cooldownDays);
    }

    /** Rededication cost scales with temples held — every temple converts or stays contested. */
    public static double rededicationCost(double perTempleCost, int templesHeld) {
        return Math.max(0, perTempleCost) * Math.max(0, templesHeld);
    }

    /**
     * The loyalist remnant: dropping a faith that held at least half
     * the citizens forms a movement defending the old faith (§26
     * machinery) — a schism seed and a civil-war fault line.
     */
    public static boolean loyalistRemnantForms(double oldFaithSharePercent) {
        return oldFaithSharePercent >= 50.0;
    }

    /**
     * NPC director switch conditions — the ONLY ways an NPC faction
     * changes its state faith: (a) the state faith collapsed below
     * the floor while another faith exceeded it for a sustained
     * period, (b) a PIOUS/REFORMER persona won leadership (presence
     * still required, checked by the caller), or (c) a civil-war
     * settlement imposed it.
     */
    public static boolean npcSwitchAllowed(double stateFaithSharePercent, double challengerSharePercent,
                                           int sustainedDays, int requiredSustainedDays, double floorPercent,
                                           boolean reformerLeader, boolean civilWarImposed) {
        if (civilWarImposed) return true;
        if (reformerLeader) return true;
        return stateFaithSharePercent < floorPercent
                && challengerSharePercent > stateFaithSharePercent
                && sustainedDays >= Math.max(1, requiredSustainedDays);
    }
}
