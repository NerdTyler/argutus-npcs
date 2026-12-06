package com.argutus.npcs.logic;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Ship math (ArgutusNPCs v1.1): the SHIP extension of the transport
 * family (TransportMath.Mode.SHIP). Ships invert the road bargain:
 * a segment of open water is cheap to "build", but the ship itself
 * is a serious capital asset — the bill below — and the sea is only
 * middling-safe: storms and blockades are the shipper's taxes.
 * Port fees are tolls: they reuse TransportMath.toll with Mode.SHIP
 * so caps, grades and relations work exactly like a road toll-post.
 * Pure logic, tested.
 */
public final class ShipMath {
    private ShipMath() {}

    /**
     * The ship asset bill by capacity tier. Tier 1 is a sloop, tier 2
     * a cargo brig (roughly double, notably more iron), tier 3 an
     * armed merchantman with iron reinforcement.
     */
    public static Map<String, Integer> shipBill(int capacityTier) {
        Map<String, Integer> bill = new LinkedHashMap<>();
        switch (clampTier(capacityTier)) {
            case 1 -> {
                bill.put("OAK_PLANKS", 120);
                bill.put("IRON_INGOT", 10);
                bill.put("WHITE_WOOL", 16);
            }
            case 2 -> {
                bill.put("OAK_PLANKS", 260);
                bill.put("IRON_INGOT", 32);
                bill.put("WHITE_WOOL", 36);
            }
            default -> { // tier 3, armed
                bill.put("OAK_PLANKS", 420);
                bill.put("IRON_INGOT", 64);
                bill.put("WHITE_WOOL", 48);
                bill.put("IRON_BLOCK", 8);
            }
        }
        return bill;
    }

    /** Cargo capacity in units by tier: 64 / 160 / 320. */
    public static int shipCapacity(int capacityTier) {
        return switch (clampTier(capacityTier)) {
            case 1 -> 64;
            case 2 -> 160;
            default -> 320;
        };
    }

    /** A port fee IS a toll: the SHIP row of the shared fare/toll family. */
    public static double portFee(double ownerRate, double baseRoadCap, int grade, TransportMath.Relation relation) {
        return TransportMath.toll(ownerRate, TransportMath.Mode.SHIP, baseRoadCap, grade, relation);
    }

    /** Storm season makes the sea 1.6x as dangerous; calm season is the plain SHIP safety factor. */
    public static double stormDangerMultiplier(boolean seasonStorm) {
        return seasonStorm ? 1.6 : 1.0;
    }

    /**
     * How effective a blockade is: each armed ship closes off more of
     * the approaches (diminishing), and port guards break it up —
     * ten guards cut its effectiveness by 40%. No ships, no blockade.
     */
    public static double blockadeEffectiveness(int armedShips, int portGuards) {
        if (armedShips <= 0) return 0.0;
        double coverage = 1.0 - Math.pow(0.6, armedShips);
        double guardRelief = 1.0 - 0.04 * Math.min(10, Math.max(0, portGuards));
        return Math.max(0, Math.min(0.95, coverage * guardRelief));
    }

    private static int clampTier(int tier) { return Math.max(1, Math.min(3, tier)); }
}
