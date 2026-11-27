package com.argutus.npcs.logic;

import java.util.Set;

/**
 * Faction government + doctrine NPC modifiers (SPEC §17.2/§17.3).
 * DRAFT table — Tyler can veto any row. Decision-rights and cost flavor,
 * small numbers, in line with the Factions additive-cap philosophy.
 * Government ids are the ArgutusFactions government ids, lowercase.
 */
public final class GovNpcModifiers {
    private GovNpcModifiers() {}

    public static Modifiers forGovernment(String governmentId) {
        if (governmentId == null) return Modifiers.neutral();
        return switch (governmentId.toLowerCase()) {
            // State pays part of the wage bill (subsidy), registered labor works a
            // little harder, strikes are suppressed (half speed), purses taxed hard.
            case "fascist" -> Modifiers.of(0.90, 1.05, 1.00, 1.25, 0.50, 1.00);
            // Subjects: royal licence makes hiring pricier, everything else standard.
            case "monarchy" -> Modifiers.of(1.00, 1.00, 1.00, 1.00, 1.00, 1.10);
            // Citizens have rights: strikes are protected and land faster.
            case "republic" -> Modifiers.of(1.00, 1.00, 1.00, 1.00, 1.25, 1.00);
            // DRAFT: tithe replaces the progressive purse tax (SPEC text), the
            // blessed eat less, and the faithful almost never strike.
            case "theocracy" -> Modifiers.of(1.00, 1.00, 0.90, 1.00, 0.25, 1.00);
            // Labor is a commodity: cheaper hires/wages, companies get +2 worker
            // cap, the state barely taxes purses.
            case "oligarchy" -> Modifiers.of(0.95, 1.00, 1.00, 0.50, 1.00, 0.80).withWorkerCapBonus(2);
            // Thralls: half hire fee, cheaper (guard) wages, hungrier, and they
            // strike twice as fast — they owe you nothing. No purse tax (tribute).
            case "warband" -> Modifiers.of(0.85, 1.00, 1.10, 0.00, 2.00, 0.50);
            // Communal feeding −10% food, gentler purse tax, and wages are
            // EQUALIZED: trait wage differences are wiped (everyone paid alike).
            case "collective" -> Modifiers.of(1.00, 1.00, 0.90, 0.75, 1.00, 0.90).withWageEqualized(true);
            // DRAFT: guard conscripts are drilled (+10% guard rate) and cheap;
            // strikes are discouraged but not crushed.
            case "junta" -> Modifiers.of(0.90, 1.00, 1.00, 1.00, 0.75, 0.90)
                    .withBoostedRoles(Set.of("guard"), 1.10);
            // No state: no faction-owned NPCs at all, no purse tax. Player-owned
            // workers use neutral numbers.
            case "anarchist" -> Modifiers.of(1.00, 1.00, 1.00, 0.00, 1.00, 1.00)
                    .withFactionOwnedAllowed(false);
            // DRAFT: fief households eat a little less, purse tax a little gentler
            // (the lord takes his cut in service, not coin).
            case "feudal" -> Modifiers.of(1.00, 1.00, 0.95, 0.90, 1.00, 1.00);
            // DRAFT: base numbers neutral; efficiency comes from the council
            // scoreboard via technocracyRateMult, and NPCs learn a bit faster.
            case "technocracy" -> Modifiers.neutral().withXpMult(1.10);
            default -> Modifiers.neutral();
        };
    }

    public static Modifiers forDoctrine(String doctrineId) {
        if (doctrineId == null) return Modifiers.neutral();
        return switch (doctrineId.toLowerCase()) {
            case "agrarian" -> Modifiers.of(1.00, 1.00, 0.95, 1.00, 1.00, 1.00)
                    .withBoostedRoles(Set.of("farmer"), 1.10);
            case "industrial" -> Modifiers.neutral()
                    .withBoostedRoles(Set.of("miner", "digger", "hauler"), 1.10);
            // Citizens spend and circulate more: purse tax yield up, hiring a
            // touch cheaper (labor market is liquid).
            case "mercantile" -> Modifiers.of(1.00, 1.00, 1.00, 1.25, 1.00, 0.95);
            case "militarist" -> Modifiers.of(1.00, 1.00, 1.00, 1.00, 0.90, 1.00)
                    .withBoostedRoles(Set.of("guard"), 1.10);
            // NPCs level faster; no rate/wage effect (knowledge, not muscle).
            case "scholarly" -> Modifiers.neutral().withXpMult(1.25);
            // Everyone lives lean: wages and food down, and (SPEC) citizen
            // spending/flavor contracts down with them — tax yield follows.
            case "ascetic" -> Modifiers.of(0.90, 1.00, 0.85, 0.75, 1.00, 1.00);
            default -> Modifiers.neutral();
        };
    }

    /**
     * DRAFT Technocracy efficiency: an NPC's rate scales slightly with the
     * ruling council's average total Skill level — capped at +5%, the same
     * "certification boost stays small" discipline as Companies.
     */
    public static double technocracyRateMult(double councilAverageTotalSkillLevels) {
        if (councilAverageTotalSkillLevels <= 0) return 1.0;
        return 1.0 + Math.min(0.05, councilAverageTotalSkillLevels * 0.001);
    }
}
