package com.argutus.npcs.logic;

import java.util.List;

/**
 * §67 (1.5.25) — the GUI panels' stepped-parameter cycles. Where a
 * text command takes a free number or name, the GUI steps through
 * a fixed ladder instead (the house constrained-parameter pattern:
 * the ladder is printed on the button, so the constraint is never
 * hidden). Pure functions so the parity tests can pin the ladders.
 */
public final class GuiSteps {
    private GuiSteps() {}

    /**
     * The Director's approved-plan template set (§25.7): the picker
     * in the hub, the /npc director plan add completion and the
     * planner all read THIS list — one set, so the doors can never
     * drift apart (pre-deploy fix wave, 1.5.27, PD-5).
     */
    public static final List<String> PLAN_TEMPLATES = List.of("CITIZEN_HOUSE", "BAKERY", "TACKLE_SHOP", "LUMBER_YARD",
            "SMITHY", "GUARD_POST", "WAREHOUSE", "HOSPITAL", "TAVERN", "MARKET_STALL", "MARKET_HALL", "TOWN_HALL",
            "BARN", "WORKSHOP", "WATCHTOWER", "LIBRARY");

    // ---------------------------------------------------------------
    // Panel paging (pre-deploy fix wave, 1.5.27, PD-1/PD-3/PD-4):
    // every actionable GUI list pages on the Gazette pattern — no
    // silent caps. Pure math so the parity tests can pin it.

    /** Pages needed for {@code total} rows at {@code perPage} rows a page (always ≥ 1). */
    public static int pageCount(int total, int perPage) {
        if (perPage <= 0) return 1;
        return Math.max(1, (Math.max(0, total) + perPage - 1) / perPage);
    }

    /** Clamp a stored page into the valid range for the current list size. */
    public static int clampPage(int page, int total, int perPage) {
        return Math.min(Math.max(0, page), pageCount(total, perPage) - 1);
    }

    /** First row index (inclusive) of a page. */
    public static int pageStart(int page, int perPage) { return Math.max(0, page) * perPage; }

    /** Last row index (exclusive) of a page, bounded by the list size. */
    public static int pageEnd(int page, int perPage, int total) {
        return Math.min(Math.max(0, total), pageStart(page, perPage) + perPage);
    }

    /** Mercenary hire terms (days): 7 → 14 → 30 → 60 → 7. */
    public static int nextHireDays(int cur) {
        return switch (cur) {
            case 7 -> 14;
            case 14 -> 30;
            case 30 -> 60;
            default -> 7;
        };
    }

    /** Rules of engagement: SOLDIERS_ONLY → CAPTURE_PREFERRED → WEAPONS_FREE → SOLDIERS_ONLY. */
    public static String nextRoe(String cur) {
        return switch (cur == null ? "" : cur) {
            case "SOLDIERS_ONLY" -> "CAPTURE_PREFERRED";
            case "CAPTURE_PREFERRED" -> "WEAPONS_FREE";
            default -> "SOLDIERS_ONLY";
        };
    }

    /** Counter-propaganda absolute steps (per day): 0 → 10 → 25 → 50 → 100 → 250 → 0. */
    public static double nextCounterStep(double cur) {
        double[] steps = {0, 10, 25, 50, 100, 250};
        for (double s : steps) if (s > cur) return s;
        return 0;
    }

    /** Opposition-support amounts: 100 → 250 → 500 → 1000 → 2500 → 100. */
    public static double nextSupportAmount(double cur) {
        double[] steps = {100, 250, 500, 1000, 2500};
        for (double s : steps) if (s > cur) return s;
        return 100;
    }
}
