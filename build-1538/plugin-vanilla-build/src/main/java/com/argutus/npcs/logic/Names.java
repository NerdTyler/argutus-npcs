package com.argutus.npcs.logic;

import java.util.List;
import java.util.Random;

/** Name pools per race tag + NPC company name generation. Pure logic, tested. Race is flavour only. */
public final class Names {
    private Names() {}

    private static final List<String> HUMAN = List.of("Bram", "Edith", "Tomas", "Maren", "Col", "Sella", "Odo", "Petra", "Hale", "Wren");
    private static final List<String> ELF = List.of("Aelar", "Sylvaris", "Liriel", "Thandrel", "Elowen", "Faelar", "Nimue", "Caelum");
    private static final List<String> DWARF = List.of("Baldric", "Dagna", "Thorek", "Helga", "Bromm", "Sigrun", "Kazrik", "Torvi");
    private static final List<String> VAMPIRE = List.of("Vesper", "Lucien", "Mirela", "Casimir", "Odessa", "Ravenna", "Stelian");
    private static final List<String> ORC = List.of("Ghorza", "Ugluk", "Mashka", "Durgat", "Sharra", "Bolg", "Yazneg");
    private static final List<String> HALFLING = List.of("Pippin", "Rosie", "Milo", "Poppy", "Fenn", "Tilda", "Barley");
    private static final List<String> TIEFLING = List.of("Zevlor", "Lilith", "Morthos", "Verity", "Ash", "Despair", "Ruin");
    private static final List<String> MERFOLK = List.of("Nerissa", "Coral", "Tide", "Marlin", "Waverly", "Pelagia", "Brine");
    private static final List<String> DEMON = List.of("Azmodea", "Belial", "Cinder", "Malphas", "Vex", "Onira");
    private static final List<String> AARAKOCRA = List.of("Zephyr", "Kestrel", "Aerie", "Talon", "Skye", "Rook");
    private static final List<String> TREANT = List.of("Oakheart", "Mossbeard", "Willow", "Rowan", "Birch", "Alder");
    private static final List<String> GENERIC = List.of("Ash", "Bryn", "Cobb", "Dessa", "Elm", "Falk", "Greta", "Hobb", "Ilsa", "Joren");

    public static List<String> poolFor(String race) {
        if (race == null) return GENERIC;
        return switch (race.toUpperCase()) {
            case "HUMAN" -> HUMAN;
            case "ELF" -> ELF;
            case "DWARF" -> DWARF;
            case "VAMPIRE" -> VAMPIRE;
            case "ORC" -> ORC;
            case "HALFLING" -> HALFLING;
            case "TIEFLING" -> TIEFLING;
            case "MERFOLK" -> MERFOLK;
            case "DEMON" -> DEMON;
            case "AARAKOCRA" -> AARAKOCRA;
            case "TREANT" -> TREANT;
            default -> GENERIC;
        };
    }

    public static final List<String> RACES = List.of("HUMAN", "ELF", "DWARF", "VAMPIRE", "ORC", "HALFLING",
            "TIEFLING", "MERFOLK", "DEMON", "AARAKOCRA", "TREANT");

    public static String pickName(String race, long seed) {
        List<String> pool = poolFor(race);
        return pool.get(new Random(seed).nextInt(pool.size()));
    }

    public static String pickRace(long seed) {
        return RACES.get(new Random(seed).nextInt(RACES.size()));
    }

    public static Traits pickTrait(long seed) {
        Traits[] all = Traits.values();
        return all[new Random(seed * 31 + 7).nextInt(all.length)];
    }

    private static String industryWord(String industry) {
        if (industry == null) return "General";
        return switch (industry.toLowerCase()) {
            case "miner" -> "Mining";
            case "woodcutter" -> "Logging";
            case "digger" -> "Excavation";
            case "farmer" -> "Harvest";
            case "fisher" -> "Fishing";
            case "hunter" -> "Security";
            default -> "General";
        };
    }

    private static final List<String> COMPANY_SUFFIX = List.of("Co", "Company", "Works", "Guild", "Collective", "Partners");

    /** Deterministic NPC company name from the CEO's name + industry, e.g. "Bram Mining Co". */
    public static String companyName(String ceoName, String industry, long seed) {
        String suffix = COMPANY_SUFFIX.get(new Random(seed).nextInt(COMPANY_SUFFIX.size()));
        String base = (ceoName == null || ceoName.isBlank()) ? "Argutus" : ceoName;
        return base + " " + industryWord(industry) + " " + suffix;
    }
}
