package com.argutus.npcs.logic;

/**
 * Migration math (SPEC §21): quitting NPCs with somewhere better to go
 * migrate instead of vanishing — level, trait, role and purse travel
 * with them. Pure logic, tested: exit propensity by government,
 * destination scoring, acceptance rules, company relocation
 * eligibility.
 */
public final class MigrationMath {
    private MigrationMath() {}

    /** How easily people may LEAVE a government. Cursed Theocracy binds hardest. */
    public static double exitMultiplier(String governmentId, boolean cursedTheocracy) {
        if (governmentId == null) return 1.0;
        return switch (governmentId.toLowerCase()) {
            case "anarchist" -> 2.0;
            case "republic" -> 1.5;
            case "oligarchy" -> 1.25;
            case "collective", "technocracy" -> 1.0;
            case "monarchy" -> 0.75;
            case "theocracy" -> cursedTheocracy ? 0.25 : 0.5;
            case "junta" -> 0.5;
            case "feudal" -> 0.35;
            case "fascist" -> 0.35;
            case "warband" -> 0.15; // thralls: escape roll only, config-gated at runtime
            default -> 1.0;
        };
    }

    /** Warband thralls are excluded from migration unless the config gate opens. */
    public static boolean mayMigrate(String originGovernmentId, boolean thrallsCanFlee) {
        if (originGovernmentId != null && originGovernmentId.equalsIgnoreCase("warband")) return thrallsCanFlee;
        return true;
    }

    public static double traitMultiplier(String trait) {
        if (trait == null) return 1.0;
        return switch (trait.toUpperCase()) {
            case "LOYAL" -> 0.5;
            case "RESTLESS" -> 2.0;
            default -> 1.0;
        };
    }

    public static double migrateChance(double baseChance, String originGovernmentId, boolean cursed, String trait) {
        double c = baseChance * exitMultiplier(originGovernmentId, cursed) * traitMultiplier(trait);
        return Math.max(0, Math.min(0.95, c));
    }

    /**
     * Facts about a candidate destination. payReliability and
     * foodSecurity are 0..1; wageAdvantage is destination wage minus
     * origin wage (can be negative).
     */
    public record DestFacts(double payReliability, double foodSecurity, int dreadStacks,
                            int tierOrdinal, double distanceBlocks, double wageAdvantage) {}

    /**
     * Destination pull score. Oligarchy context (origin or destination
     * is an oligarchy — people follow the money) doubles the wage term.
     */
    public static double destinationScore(DestFacts f, boolean oligarchyContext) {
        double wageWeight = oligarchyContext ? 2.0 : 1.0;
        return f.payReliability() * 40.0
                + f.foodSecurity() * 30.0
                - f.dreadStacks() * 5.0
                + f.tierOrdinal() * 8.0
                - Math.min(20.0, Math.max(0, f.distanceBlocks()) / 100.0)
                + f.wageAdvantage() * wageWeight * 10.0;
    }

    /** SUBRACE UNITY: the effective race tag is the subrace when carried, else the base race. Ethnostate-facing checks read this. */
    public static String effectiveRaceTag(String race, String subrace) {
        return subrace != null && !subrace.isBlank() ? subrace : race;
    }

    /** Acceptance: room first, war refusal, ethnostate race-tag filter (tag matters for doors, never perks). */
    public static boolean accepts(boolean ethnostate, String npcRaceTag, String stateRaceTag,
                                  boolean atWarWithOrigin, boolean hasRoomAndBed) {
        if (!hasRoomAndBed) return false;
        if (atWarWithOrigin) return false;
        if (ethnostate) {
            if (stateRaceTag == null || npcRaceTag == null) return false;
            if (!stateRaceTag.equalsIgnoreCase(npcRaceTag)) return false;
        }
        return true;
    }

    /** NPC-company relocation eligibility when the host deteriorates. Debt stays on the company's own books. */
    public static boolean companyRelocationEligible(boolean hostTyrant, boolean hostBankrupt,
                                                    int unpaidTenancyDays, int thresholdDays,
                                                    boolean warZoneHq, boolean climateRevoked) {
        return hostTyrant || hostBankrupt || unpaidTenancyDays >= Math.max(1, thresholdDays) || warZoneHq || climateRevoked;
    }

    /** Settle cooldown: a migrant cannot migrate again inside the window. */
    public static boolean cooldownActive(long lastMigrationMillis, long nowMillis, int cooldownDays) {
        return lastMigrationMillis > 0 && nowMillis - lastMigrationMillis < cooldownDays * 86_400_000L;
    }
}
