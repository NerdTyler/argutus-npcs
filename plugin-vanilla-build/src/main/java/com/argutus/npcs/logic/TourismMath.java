package com.argutus.npcs.logic;

import java.util.List;

/**
 * Secular tourism (SPEC §63, NPCs 1.5.21 — Tyler's orders 2026-11-29
 * 14:20–14:23 EST: tourism "for rp and also npcs to spend money";
 * returning tourists should "sometimes mention where they visited
 * and how it went"; "build it").
 *
 * The secular twin of Faith §F13 pilgrimage: a citizen with a healthy
 * purse occasionally travels to a town with a DRAW, stays a day or
 * two spending through the §16 visitor pattern (the spend is credited
 * to the destination town's §52 pool — a transfer, never a mint),
 * then travels home and sometimes talks about the trip.
 *
 * Pure logic: the runtime (TourismManager) gathers facts and rolls;
 * this class judges them. Every roll is an explicit parameter so the
 * whole system is deterministic under test.
 */
public final class TourismMath {
    private TourismMath() {}

    /** What makes a town worth the road. Weights are the draw's pull in the weighted pick. */
    public enum Draw {
        GREAT_PROJECT(4), CAPITAL(3), HOLY_SITE(3), TOURNAMENT(3), MARKET(2), CITY(2), VILLAGE_SIGHT(1),
        /** §66 (1.5.24): a standing tavern — where visitor money actually changes hands. */
        TAVERN(TavernMath.DRAW_WEIGHT),
        /** §68 (1.5.34): a completed ruler's seat — the MARKET/TAVERN class
         * (weight 2), below CAPITAL (3): worth the road, but the capital
         * itself is the bigger fact. Its spoken noun is the DERIVED seat
         * name (SeatNames), carried on DestFacts — never "the ruler's seat". */
        SEAT(2),
        /** §69 (1.5.34): a standing HOTEL — the MARKET/TAVERN/SEAT class
         * (weight 2), below CAPITAL (3). Headline order: after TAVERN,
         * before CITY. The draw reads STANDING, not open-or-not (a nightly
         * fact), exactly as the TAVERN draw reads tavernPresent. */
        HOTEL(2);
        public final int weight;
        Draw(int weight) { this.weight = weight; }
        /** Short noun for bark/gazette wording ("the great work", "the market"…). */
        public String noun() {
            return switch (this) {
                case GREAT_PROJECT -> "the great work";
                case CAPITAL -> "the capital";
                case HOLY_SITE -> "the temple";
                case TOURNAMENT -> "the tournament";
                case MARKET -> "the market";
                case CITY -> "the city";
                case VILLAGE_SIGHT -> "the village sights";
                case TAVERN -> "the tavern";
                // Generic fallback only — DestFacts.headlineNoun() substitutes
                // the derived seat name whenever the seat is the headline.
                case SEAT -> "the ruler's residence";
                case HOTEL -> "the hotel";
            };
        }
    }

    /**
     * One candidate destination, facts gathered by the runtime.
     * {@code crisis} = the destination is not safe to visit (its faction
     * is plague-quarantined; war with the tourist's faction is the
     * separate {@code atWar} fact). A town with no draw has weight 0
     * and is never picked.
     */
    public record DestFacts(String townId, boolean home, boolean atWar, boolean crisis,
                            boolean capital, boolean greatProject, boolean holySite,
                            boolean tournament, boolean market, boolean cityTier,
                            boolean villageDraw, boolean tavern, boolean seat, String seatName,
                            boolean hotel) {
        /** §69 (1.5.34): the full shape gains the hotel fact (a completed HOTEL standing in the town). */
        public DestFacts(String townId, boolean home, boolean atWar, boolean crisis,
                         boolean capital, boolean greatProject, boolean holySite,
                         boolean tournament, boolean market, boolean cityTier,
                         boolean villageDraw, boolean tavern, boolean seat, String seatName) {
            this(townId, home, atWar, crisis, capital, greatProject, holySite,
                    tournament, market, cityTier, villageDraw, tavern, seat, seatName, false);
        }
        /** Pre-§68 shape: no seat fact. */
        public DestFacts(String townId, boolean home, boolean atWar, boolean crisis,
                         boolean capital, boolean greatProject, boolean holySite,
                         boolean tournament, boolean market, boolean cityTier,
                         boolean villageDraw, boolean tavern) {
            this(townId, home, atWar, crisis, capital, greatProject, holySite,
                    tournament, market, cityTier, villageDraw, tavern, false, "", false);
        }
        public int weight() {
            int w = 0;
            if (greatProject) w += Draw.GREAT_PROJECT.weight;
            if (capital) w += Draw.CAPITAL.weight;
            if (holySite) w += Draw.HOLY_SITE.weight;
            if (tournament) w += Draw.TOURNAMENT.weight;
            if (seat) w += Draw.SEAT.weight;
            if (market) w += Draw.MARKET.weight;
            if (tavern) w += Draw.TAVERN.weight;
            if (hotel) w += Draw.HOTEL.weight;
            if (cityTier) w += Draw.CITY.weight;
            if (villageDraw) w += Draw.VILLAGE_SIGHT.weight;
            return w;
        }
        /** The single strongest draw this town offers — the one the tourist talks about. CAPITAL stays ahead of SEAT (§68 S6.1). */
        public Draw headlineDraw() {
            if (greatProject) return Draw.GREAT_PROJECT;
            if (capital) return Draw.CAPITAL;
            if (holySite) return Draw.HOLY_SITE;
            if (tournament) return Draw.TOURNAMENT;
            if (seat) return Draw.SEAT;
            if (market) return Draw.MARKET;
            if (tavern) return Draw.TAVERN;
            // §69: HOTEL slots after TAVERN and before CITY among the weight-2 peers.
            if (hotel) return Draw.HOTEL;
            if (cityTier) return Draw.CITY;
            if (villageDraw) return Draw.VILLAGE_SIGHT;
            return null;
        }
        /** The noun the tourist actually speaks for the headline draw — for SEAT, the derived seat name (§68 S6.1/S7). */
        public String headlineNoun() {
            Draw d = headlineDraw();
            if (d == Draw.SEAT && seatName != null && !seatName.isBlank()) return seatName;
            return d == null ? "the sights" : d.noun();
        }
        public boolean eligible() { return !home && !atWar && !crisis && weight() > 0; }
    }

    /** Weighted pick over the ELIGIBLE destinations; roll in [0,1). Null when none are eligible. */
    public static DestFacts pickDestination(List<DestFacts> dests, double roll) {
        if (dests == null) return null;
        int total = 0;
        for (DestFacts d : dests) if (d.eligible()) total += d.weight();
        if (total <= 0) return null;
        double target = Math.max(0.0, Math.min(0.999999, roll)) * total;
        double acc = 0;
        DestFacts last = null;
        for (DestFacts d : dests) {
            if (!d.eligible()) continue;
            last = d;
            acc += d.weight();
            if (target < acc) return d;
        }
        return last;
    }

    /**
     * May this citizen set out today? Every gate is a fact the runtime
     * gathered: purse at/above the floor, an ACTIVE/IDLE state (never
     * ON_STRIKE, never PRISONER), an adult, no active trip, cooldown
     * served, and a home town with no crisis of its own (war or plague
     * at home keeps its people home).
     */
    public static boolean citizenEligible(double purse, double minPurse, String state,
                                          boolean child, boolean prisoner, boolean homeCrisis,
                                          boolean activeTrip, long dayIndex, long cooldownUntilDay) {
        if (purse < Math.max(0, minPurse)) return false;
        if (!"ACTIVE".equals(state) && !"IDLE".equals(state)) return false;
        if (child || prisoner || homeCrisis || activeTrip) return false;
        return !cooldownActive(dayIndex, cooldownUntilDay);
    }

    /** Cooldown runs through cooldownUntilDay inclusive; the citizen may travel again the day after. */
    public static boolean cooldownActive(long dayIndex, long cooldownUntilDay) {
        return cooldownUntilDay >= 0 && dayIndex <= cooldownUntilDay;
    }

    public static boolean rollSucceeds(double roll, double chance) {
        return roll < Math.max(0.0, Math.min(1.0, chance));
    }

    /** Stay length in [minStay, maxStay], seeded by the roll. */
    public static int stayDays(double roll, int minStay, int maxStay) {
        int lo = Math.max(1, minStay), hi = Math.max(lo, maxStay);
        int span = hi - lo + 1;
        int pick = (int) Math.floor(Math.max(0.0, Math.min(0.999999, roll)) * span);
        return lo + pick;
    }

    /**
     * One stay-day's spend: a purse-scaled shopping draw, hard-capped
     * per day, never more than the purse holds. A purse that cannot
     * cover even a token spend (under 1) ends the stay early — the
     * runtime reads a 0 plan as "head home".
     */
    public static double dailySpend(double purse, double dailyCap, double purseFraction) {
        if (purse < 1.0) return 0.0;
        double frac = Math.max(0.0, Math.min(1.0, purseFraction));
        double planned = Math.min(Math.max(0.0, dailyCap), purse * frac);
        double spend = Math.min(purse, planned);
        return round2(spend) < 1.0 ? 0.0 : round2(spend);
    }

    /** How the trip felt, money-wise: the average stay-day spend against the daily cap. */
    public enum SpendBand { BARGAIN, FAIR, PRICEY }

    public static SpendBand spendBand(double totalSpent, int stayDays, double dailyCap) {
        if (stayDays <= 0 || dailyCap <= 0) return SpendBand.FAIR;
        double avg = totalSpent / stayDays;
        if (avg <= 0.40 * dailyCap) return SpendBand.BARGAIN;
        if (avg >= 0.80 * dailyCap) return SpendBand.PRICEY;
        return SpendBand.FAIR;
    }

    /** A hard road: three or more travel days each way makes the journey part of the story. */
    public static boolean roadTrouble(int travelDays) { return travelDays >= 3; }

    /**
     * The trip-report bark (Tyler 14:22): names the destination and
     * gives a verdict keyed to the ACTUAL trip — spend band, stay
     * length, the draw that pulled them, and the road when it was
     * long. {@code variant} (seeded by the runtime) picks the phrasing.
     */
    public static String verdictLine(String destName, Draw draw, SpendBand band,
                                     int stayDays, boolean roadTrouble, int variant) {
        return verdictLine(destName, draw == null ? "the sights" : draw.noun(), band, stayDays, roadTrouble, variant);
    }

    /** §68 (1.5.34): the same bark with the draw noun supplied — a seat headline speaks its derived name (DestFacts.headlineNoun). */
    public static String verdictLine(String destName, String drawNoun, SpendBand band,
                                     int stayDays, boolean roadTrouble, int variant) {
        String dest = (destName == null || destName.isBlank()) ? "away" : destName;
        if (drawNoun == null || drawNoun.isBlank()) drawNoun = "the sights";
        String money = switch (band) {
            case BARGAIN -> "and my purse barely felt it";
            case PRICEY -> "and they saw my purse coming, I swear it";
            case FAIR -> "and it cost what it cost";
        };
        String stay = stayDays <= 1 ? "one night" : stayDays + " nights";
        String road = roadTrouble ? " The road there was a trial, mind you." : "";
        return switch (Math.floorMod(variant, 3)) {
            case 0 -> "Went to " + dest + " — saw " + drawNoun + ", stayed " + stay + ", " + money + "." + road;
            case 1 -> "Just back from " + dest + ". " + stay + " for " + drawNoun + ", " + money + "." + road;
            default -> "You should see " + drawNoun + " at " + dest + ". Stayed " + stay + ", " + money + "." + road;
        };
    }

    /** One-line gazette form of the same return (faction scope, detail carries the names). */
    public static String gazetteLine(String citizen, String homeTown, String factionName,
                                     String destName, Draw draw, SpendBand band, int stayDays) {
        return gazetteLine(citizen, homeTown, factionName, destName,
                draw == null ? "the sights" : draw.noun(), band, stayDays);
    }

    /** §68 (1.5.34): the gazette form with the draw noun supplied (a seat headline speaks its derived name). */
    public static String gazetteLine(String citizen, String homeTown, String factionName,
                                     String destName, String drawNoun, SpendBand band, int stayDays) {
        if (drawNoun == null || drawNoun.isBlank()) drawNoun = "the sights";
        String feel = switch (band) {
            case BARGAIN -> "and came back singing its prices";
            case PRICEY -> "and came back poorer but glad";
            case FAIR -> "and came back content";
        };
        return citizen + " of " + homeTown + " (" + factionName + ") returned from " + destName
                + " — " + (stayDays <= 1 ? "a night" : stayDays + " nights") + " spent at " + drawNoun + ", " + feel + ".";
    }

    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
}
