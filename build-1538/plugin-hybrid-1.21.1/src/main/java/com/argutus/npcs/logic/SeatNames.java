package com.argutus.npcs.logic;

/**
 * The ruler's seat — derived names (SPEC §68, NPCs 1.5.34; design
 * APARTMENT-MANSION-DESIGN.md S7, Tyler's orders 2026-11-29 16:47–17:01
 * EST, approved as spec'd).
 *
 * The stored project record carries only the template id RULERS_SEAT.
 * Everything government-specific about the building is DERIVED at
 * render time from the town's CURRENT government through this class —
 * never stored — so a government change renames the seat on the next
 * render with no migration and no stored string to go stale. Bricks
 * do NOT follow the name (§68 S8): materials resolve at queue time
 * through BuildMaterials.styleFor, exactly like every other template.
 *
 * Pure logic: no Bukkit, no state. An unknown government id resolves
 * to the republic row, the same fallback BuildMaterials.styleFor uses.
 */
public final class SeatNames {
    private SeatNames() {}

    /** The seat building's display name under a government ("Mayor's Residence", "Governor's Residence", …). */
    public static String seatName(String governmentId) {
        return switch (norm(governmentId)) {
            case "fascist" -> "Governor's Residence";
            case "monarchy" -> "Monarch's Manor";
            case "theocracy" -> "High Priest's Residence";
            case "collective" -> "Coordinator's Quarters";
            case "oligarchy" -> "Magistrate's Residence";
            case "anarchist" -> "Commons House";
            case "warband" -> "Chieftain's Hall-House";
            case "junta" -> "Commander's Headquarters-Residence";
            case "feudal" -> "Lord's Hall";
            case "technocracy" -> "Administrator's Residence";
            default -> "Mayor's Residence"; // republic + unknown
        };
    }

    /** The office inside the seat, named under the same government ("Mayor's Office", "War Table", …). */
    public static String officeName(String governmentId) {
        return switch (norm(governmentId)) {
            case "fascist" -> "Governor's Office";
            case "monarchy" -> "Royal Office";
            case "theocracy" -> "Consistory";
            case "collective" -> "Communal Office";
            case "oligarchy" -> "Magistrate's Office";
            case "anarchist" -> "Commons Desk";
            case "warband" -> "War Table";
            case "junta" -> "Command Office";
            case "feudal" -> "Estate Office";
            case "technocracy" -> "Administrative Office";
            default -> "Mayor's Office"; // republic + unknown
        };
    }

    /**
     * Whether the seat's §52 unit is RESERVED for the ruler under this
     * government (§68 S4/S7). Every government with a ruler — or a
     * mayor rail standing in for one (collective: the sitting
     * coordinator) — reserves it. ANARCHIST is the one exception
     * (Tyler, 2026-11-29 17:01: "anarchists are anarchists"): no
     * ruler, no ruler's residence — a designated Commons House
     * registers an ordinary town unit.
     */
    public static boolean hasReservedUnit(String governmentId) {
        return !"anarchist".equals(norm(governmentId));
    }

    private static String norm(String governmentId) {
        return governmentId == null ? "" : governmentId.trim().toLowerCase(java.util.Locale.ROOT);
    }
}
