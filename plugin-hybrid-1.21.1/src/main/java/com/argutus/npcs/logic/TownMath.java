package com.argutus.npcs.logic;

import com.argutus.npcs.model.NpcRecord;

import java.util.List;

/**
 * Multiple towns per faction (SPEC §36, Tyler ruling 2026-11-28):
 * the pure rules — government → mayor-selection mapping (all eleven
 * ArgutusFactions governments), town founding gates, per-tier town
 * caps, mayor power gates, the citizen seniority table (appointment
 * auto-fill + technocracy scoreboard) and migration town choice.
 * Bukkit-free; NpcRecord is a Bukkit-free model, safe to rank here.
 */
public final class TownMath {
    private TownMath() {}

    /** How a town's mayor seat is filled, read off the faction's government. */
    public enum SelectionMode { APPOINTMENT, ELECTION, SCOREBOARD, NONE }

    /**
     * The eleven governments, mapped (SPEC §36.2). APPOINTMENT:
     * fascist, monarchy, junta, feudal, theocracy, warband.
     * ELECTION: republic, collective, oligarchy (no separate
     * "democracy" government id exists in ArgutusFactions).
     * SCOREBOARD: technocracy — ruled by the scoreboard, the seat
     * goes to the top of the merit table. NONE: anarchist — no
     * rulers, the seat does not exist. Unknown ids default to
     * APPOINTMENT (leader-run) until mapped — documented, not silent.
     */
    public static SelectionMode selectionModeFor(String governmentId) {
        if (governmentId == null) return SelectionMode.APPOINTMENT;
        return switch (governmentId.toLowerCase()) {
            case "fascist", "monarchy", "junta", "feudal", "theocracy", "warband" -> SelectionMode.APPOINTMENT;
            case "republic", "collective", "oligarchy" -> SelectionMode.ELECTION;
            case "technocracy" -> SelectionMode.SCOREBOARD;
            case "anarchist" -> SelectionMode.NONE;
            default -> SelectionMode.APPOINTMENT;
        };
    }

    /** Town cap by CAPITAL tier: below HAMLET the capital stands alone. */
    public static int townCapFor(PopulationTiers.Tier capitalTier, int hamletTowns, int townTowns, int cityTowns) {
        if (capitalTier == null) return 1;
        return switch (capitalTier) {
            case NONE -> 1;
            case HAMLET -> Math.max(1, hamletTowns);
            case TOWN -> Math.max(1, townTowns);
            case CITY -> Math.max(1, cityTowns);
        };
    }

    /**
     * Founding gate outcomes, evaluated in declaration order (SPEC §36.1).
     * There is NO distance gate: the §36 minimum town separation
     * (towns.min-distance-blocks, default 100) was REMOVED by Tyler's
     * 2026-11-28 20:32 ruling ("Allow cities to be whatever distance
     * apart") — towns may sit at any distance, including adjacent;
     * only ownership gates a founding. SPEC §42.5 carries the audit list.
     */
    public enum FoundingBlock { OK, DISABLED, CLAIM_NOT_OWNED, AT_CAP, CANNOT_AFFORD }

    public record FoundingFacts(boolean enabled, boolean centerClaimOwned, int currentTowns, int townCap,
                                double treasury, double charterCost) {}

    public static FoundingBlock foundingBlock(FoundingFacts f) {
        if (!f.enabled()) return FoundingBlock.DISABLED;
        if (!f.centerClaimOwned()) return FoundingBlock.CLAIM_NOT_OWNED;
        if (f.currentTowns() >= f.townCap()) return FoundingBlock.AT_CAP;
        if (f.treasury() < f.charterCost()) return FoundingBlock.CANNOT_AFFORD;
        return FoundingBlock.OK;
    }

    /**
     * Mayor power gate (SPEC §36.2): town scope only, the Director
     * NEVER list binds unchanged, and mayoral spending respects the
     * town budget cap (single action AND the day). Cross-town and
     * capital-seat actions are refused here (the capital is the
     * leader's own seat — there is no mayor to gate).
     */
    public static boolean mayorActionAllowed(boolean sameTown, boolean capitalTown,
                                             FactionDirectorMath.Action action,
                                             double cost, double spentToday, double dailyBudgetCap) {
        if (!sameTown || capitalTown) return false;
        if (action != null && FactionDirectorMath.neverAllowed(action)) return false;
        if (cost < 0) return false;
        return cost <= Math.max(0, dailyBudgetCap) && spentToday + cost <= Math.max(0, dailyBudgetCap);
    }

    /**
     * The seniority / merit table ordering (SPEC §36.2): level,
     * then age, then tenure (earliest created-day first), then
     * name, then id — total and deterministic, so appointment
     * auto-fill, election candidacy and the technocracy scoreboard
     * all read the same table. Returns negative when a outranks b.
     */
    public static int seniorityCompare(NpcRecord a, NpcRecord b) {
        int c = Integer.compare(b.level(), a.level());
        if (c != 0) return c;
        c = Integer.compare(b.ageDays(), a.ageDays());
        if (c != 0) return c;
        c = Long.compare(a.createdDay(), b.createdDay());
        if (c != 0) return c;
        c = a.name().compareToIgnoreCase(b.name());
        if (c != 0) return c;
        return a.id().compareTo(b.id());
    }

    /** The town's senior citizen (top of the table), or null when the town has none. */
    public static NpcRecord pickSenior(List<NpcRecord> citizens) {
        NpcRecord best = null;
        for (NpcRecord r : citizens) if (best == null || seniorityCompare(r, best) < 0) best = r;
        return best;
    }

    /** Up to n most-senior citizens, table order (election candidacy pool). */
    public static List<NpcRecord> seniorPool(List<NpcRecord> citizens, int n) {
        return citizens.stream().sorted(TownMath::seniorityCompare).limit(Math.max(0, n)).toList();
    }

    /** One town as a migration destination candidate (SPEC §36.4). */
    public record TownSlot(String townId, int citizens, int cap, boolean capital, String name) {}

    /**
     * Migration town choice: among towns with room, prefer the
     * fuller town (gravity — join a living town, not an empty
     * plot); the capital wins ties, then name A→Z. Returns the
     * chosen town id, or "" when every town is full (the caller
     * falls back to the capital — a migrant is never left in limbo).
     */
    public static String pickMigrationTown(List<TownSlot> towns) {
        TownSlot best = null;
        for (TownSlot t : towns) {
            if (t.citizens() >= t.cap()) continue;
            if (best == null
                    || t.citizens() > best.citizens()
                    || (t.citizens() == best.citizens() && t.capital() && !best.capital())
                    || (t.citizens() == best.citizens() && t.capital() == best.capital()
                        && t.name().compareToIgnoreCase(best.name()) < 0)) {
                best = t;
            }
        }
        return best == null ? "" : best.townId();
    }
}
