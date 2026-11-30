package com.argutus.npcs.logic;

import java.util.List;
import java.util.Locale;

/**
 * The §72.3 goods-rail classifier (NPCs 1.5.34) — pure,
 * Bukkit-free, FAIL-CLOSED: any inventory flow it does not
 * recognize credits NOTHING (unnamed flows don't count).
 * Mirrors Companies' DeliveryChestMath in shape, moved to the
 * other side of the counter: that math credits a hauler's
 * contract from what lands in a stamped chest; this one
 * credits a citizen's standing from what lands in his town's
 * own designated store.
 *
 * Hoppers, droppers, other plugins and the Director's own
 * hauls have no player and credit nothing — the listener that
 * consumes this classifier never reads InventoryMoveItemEvent
 * at all (pinned in Section72Test by the listener's handler
 * list). A citizen's hand is not a player's hand.
 */
public final class ContributionChestMath {
    private ContributionChestMath() {}

    /** What one inventory flow IS, for contribution purposes. */
    public enum Flow {
        /** Cursor placement into the town store (PLACE_ALL / PLACE_ONE / PLACE_SOME). */
        DEPOSIT_CURSOR,
        /** Shift-click from the player's own inventory into the store — credit what actually lands. */
        DEPOSIT_SHIFT,
        /** Cursor swap on a store slot: incoming credits, outgoing debits, same event (§72.5 nets both). */
        SWAP,
        /** Hotbar swap on a store slot: same netting as SWAP. */
        HOTBAR_SWAP,
        /** Any hand taking goods OUT of the store (pickup, collect, shift-out, drop-from-slot): no credit, feeds netting. */
        WITHDRAWAL,
        /** Anything else — credits nothing, debits nothing. */
        NONE
    }

    /**
     * Classify one InventoryClickEvent by its Bukkit action name
     * and whether the clicked inventory is the TOP (the town
     * store). Fail-closed: unknown actions, and placements into
     * the player's own inventory, are NONE.
     */
    public static Flow classify(String actionName, boolean clickedTop) {
        if (actionName == null) return Flow.NONE;
        String a = actionName.trim().toUpperCase(Locale.ROOT);
        return switch (a) {
            case "PLACE_ALL", "PLACE_ONE", "PLACE_SOME" -> clickedTop ? Flow.DEPOSIT_CURSOR : Flow.NONE;
            case "MOVE_TO_OTHER_INVENTORY" -> clickedTop ? Flow.WITHDRAWAL : Flow.DEPOSIT_SHIFT;
            case "SWAP_WITH_CURSOR" -> clickedTop ? Flow.SWAP : Flow.NONE;
            case "HOTBAR_SWAP", "HOTBAR_MOVE_AND_READD" -> clickedTop ? Flow.HOTBAR_SWAP : Flow.NONE;
            case "PICKUP_ALL", "PICKUP_HALF", "PICKUP_ONE", "PICKUP_SOME",
                 "COLLECT_TO_CURSOR", "DROP_ALL_SLOT", "DROP_ONE_SLOT" -> clickedTop ? Flow.WITHDRAWAL : Flow.NONE;
            default -> Flow.NONE;
        };
    }

    /** Units a cursor placement actually puts down (PLACE_SOME is bounded by the slot's remaining space). */
    public static int cursorPlaced(String actionName, int cursorCount, int currentCount, int maxStack) {
        if (actionName == null || cursorCount <= 0) return 0;
        return switch (actionName.trim().toUpperCase(Locale.ROOT)) {
            case "PLACE_ALL" -> cursorCount;
            case "PLACE_ONE" -> 1;
            case "PLACE_SOME" -> Math.max(0, Math.min(cursorCount, maxStack - Math.max(0, currentCount)));
            default -> 0;
        };
    }

    /** Units a pickup actually takes (for netting): ALL/SOME take the stack, HALF rounds up, ONE takes one. */
    public static int pickupTaken(String actionName, int currentCount) {
        if (actionName == null || currentCount <= 0) return 0;
        return switch (actionName.trim().toUpperCase(Locale.ROOT)) {
            case "PICKUP_ALL", "PICKUP_SOME", "COLLECT_TO_CURSOR", "DROP_ALL_SLOT" -> currentCount;
            case "PICKUP_HALF" -> (currentCount + 1) / 2;
            case "PICKUP_ONE", "DROP_ONE_SLOT" -> 1;
            default -> 0;
        };
    }

    /** One chest slot's contents for the shift-click landing computation (a null slot in the list = an empty slot). */
    public record Stack(String material, int count, int maxStack) {}

    /**
     * What a shift-click actually lands in the chest, computed
     * from the PRE-CLICK chest exactly as Companies'
     * DeliveryChestListener.credit computes it: space from
     * existing stacks of the same material plus empty slots,
     * bounded by what was offered. A full chest lands 0 — and
     * nothing is booked for items that never landed.
     */
    public static int shiftLanded(List<Stack> chestSlots, String material, int incomingMaxStack, int offered) {
        if (chestSlots == null || material == null || offered <= 0) return 0;
        int max = Math.max(1, incomingMaxStack);
        long space = 0;
        for (Stack s : chestSlots) {
            if (s == null) space += max;
            else if (material.equals(s.material())) space += Math.max(0, s.maxStack() - s.count());
        }
        return (int) Math.min(offered, space);
    }

    /** One drag slot's delta (new stack − old stack): positive is a deposit, negative a withdrawal. Exact by construction. */
    public static int dragDelta(int oldCount, int newCount) {
        return newCount - oldCount;
    }
}
