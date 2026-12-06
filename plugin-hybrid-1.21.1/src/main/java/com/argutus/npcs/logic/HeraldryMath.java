package com.argutus.npcs.logic;

import java.util.*;

/**
 * Bloodline heraldry (Tyler 2026-11-27, SPEC §28.15). Every LINE
 * has ARMS: a banner design (vanilla pattern stack). A generated
 * default derives from the house name hash; founders may design
 * their own. Pure identity — NO mechanics read the arms. When two
 * lines unite, the heir's arms QUARTER both houses; originals are
 * never overwritten.
 */
public final class HeraldryMath {
    private HeraldryMath() {}
    private static final String[] BASES = {"BLACK", "RED", "GREEN", "BLUE", "PURPLE", "BROWN", "GRAY", "CYAN"};
    private static final String[] PATTERNS = {"STRIPE_CENTER", "CROSS", "STRIPE_LEFT", "STRIPE_RIGHT",
            "HALF_HORIZONTAL", "HALF_VERTICAL", "DIAGONAL_LEFT", "DIAGONAL_RIGHT", "BORDER", "RHOMBUS_MIDDLE",
            "TRIANGLE_BOTTOM", "CIRCLE_MIDDLE", "FLOWER", "CREEPER", "SKULL"};

    /** Arms record: base color + pattern ids (color:pattern pairs), as stored on the line record. */
    public static List<String> defaultArms(String houseName) {
        int h = Math.abs((houseName == null ? "House" : houseName).hashCode());
        String base = BASES[h % BASES.length];
        String p1 = "WHITE:" + PATTERNS[(h / 8) % PATTERNS.length];
        String p2 = "YELLOW:" + PATTERNS[(h / 64) % PATTERNS.length];
        return List.of(base, p1, p2);
    }

    /** Quartering: the united heir's arms combine both houses (base of the senior, patterns of both, capped at banner limits). */
    public static List<String> quarter(List<String> senior, List<String> junior) {
        List<String> out = new ArrayList<>();
        if (!senior.isEmpty()) out.add(senior.get(0));
        Set<String> seen = new HashSet<>();
        for (List<String> arms : List.of(senior, junior))
            for (int i = 1; i < arms.size(); i++) if (seen.add(arms.get(i))) out.add(arms.get(i));
        return out.size() > 7 ? out.subList(0, 7) : out; // base + max 6 pattern layers (vanilla banner cap)
    }

    public static String describe(List<String> arms) {
        if (arms == null || arms.isEmpty()) return "no arms";
        return arms.get(0).toLowerCase() + " field, " + (arms.size() - 1) + " charge(s)";
    }
}
