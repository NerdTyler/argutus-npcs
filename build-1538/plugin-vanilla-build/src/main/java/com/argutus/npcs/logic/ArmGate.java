package com.argutus.npcs.logic;

/**
 * §67 addendum 5 (1.5.30, GUI-flow L-3) — the two-click confirm arm
 * as one pure state machine, so every destructive panel runs the
 * same discipline the release/dissolve/annex arms established:
 * the first click on a key ARMS it (nothing executes), the second
 * click on the SAME key executes and disarms; arming a different
 * key replaces the arm (the old target is safe); a selection
 * change clears the gate outright. One gate per player per panel.
 */
public final class ArmGate {
    private String armed;

    /**
     * §67 addendum 7 (1.5.32, audit-fix NEW-A): the one key shape
     * every arm uses — verb + ":" + target id — so a gate armed on
     * one record can never be confirmed by a click on another, and
     * the construction itself is pinned by FireArmTest.
     */
    public static String key(String verb, String targetId) { return verb + ":" + targetId; }

    /**
     * Register a click on {@code key}. Returns true when this click
     * EXECUTES (the key was already armed); false when it only arms.
     */
    public boolean click(String key) {
        if (key != null && key.equals(armed)) { armed = null; return true; }
        armed = key;
        return false;
    }

    /** True when {@code key} is the currently armed key. */
    public boolean isArmed(String key) { return key != null && key.equals(armed); }

    /** The currently armed key, or null. */
    public String armed() { return armed; }

    /** Drop any arm (selection changed, panel closed, action done). */
    public void clear() { armed = null; }
}
