package com.argutus.npcs.logic;

import java.time.DayOfWeek;

/**
 * Festival calendar (SPEC §24.4) — pure date/government logic for the
 * v1.1 "Alive" update. One shared MARKET DAY per week plus one
 * signature observance per government. All effects are small,
 * config'd, and applied by the runtime in 1.1; this class only
 * answers "what day is it for this faction".
 */
public final class FestivalCalendar {
    private FestivalCalendar() {}

    public static boolean isMarketDay(DayOfWeek today, DayOfWeek marketDay) {
        return today == marketDay;
    }

    /** Signature observance name per government (flavor + the small mechanical touch in SPEC §24.4). */
    public static String signatureObservance(String governmentId) {
        if (governmentId == null) return "";
        return switch (governmentId.toLowerCase()) {
            case "fascist" -> "Parade Day";
            case "monarchy" -> "Royal Feast";
            case "republic" -> "Civic Holiday";
            case "theocracy" -> "Holy Day";
            case "collective" -> "Harvest Commune";
            case "oligarchy" -> "Trade Fair";
            case "anarchist" -> "Un-Festival";
            case "warband" -> "Glory Day";
            case "junta" -> "Inspection Day";
            case "feudal" -> "Lord's Banquet";
            case "technocracy" -> "Expo";
            default -> "";
        };
    }

    /** The signature observance falls on the same weekday as market day by default (one festival rhythm). */
    public static boolean isSignatureDay(String governmentId, DayOfWeek today, DayOfWeek festivalDay) {
        return !signatureObservance(governmentId).isEmpty() && today == festivalDay;
    }

    /** Veteran seniority tiers by days alive+employed (SPEC §24.6). */
    public static String veteranTitle(long daysAlive, int elderAtDays, int ancientAtDays) {
        if (daysAlive >= Math.max(1, ancientAtDays)) return "the Ancient";
        if (daysAlive >= Math.max(1, elderAtDays)) return "the Elder";
        return "";
    }
}
