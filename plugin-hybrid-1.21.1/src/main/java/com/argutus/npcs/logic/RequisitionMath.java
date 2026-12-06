package com.argutus.npcs.logic;

import java.util.Comparator;

/**
 * Inter-town requisition arithmetic (SPEC §58, NPCs 1.5.18) —
 * Tyler's ruling (2026-11-29 13:06): "they can pull from the
 * other cities if needed and the cities get compensated."
 *
 * A needy town of a faction pulls real goods chest-to-chest from
 * a sister town of the SAME faction (never cross-faction — that
 * stays §50/contracts/infra-request territory), and the faction
 * treasury compensates the supplying town's §52 asset pool at
 * the §50 price layer. This class is the pure arithmetic: what
 * counts as surplus, how much of a need the treasury can pay
 * for, and which sister town supplies first.
 *
 * Tyler's second ruling on §58 (2026-11-29 13:08: "depending on
 * the faction type") makes the TERMS per-government, in the
 * §53/§56/§57 pattern: the policy table below sets each
 * government's mode (MARKET / COMMANDED / FREE_FLOW / NONE), its
 * compensation % of the §50 price-layer value, and the buffer %
 * that protects the supplier's own bills. The Amendment-2
 * defaults (buffer 25, comp 100%) survive as the MARKET-mode
 * baseline — the unknown-government fallback.
 *
 * Bukkit-free: counts are ints, money is doubles, towns are keys.
 */
public final class RequisitionMath {
    private RequisitionMath() {}

    // ------------------------------------------------------------ government policy (Amendment 3)

    /** The requisition regimes a government can impose. */
    public enum Mode {
        /** Full price, supplier protected — property rights (republic, oligarchy, technocracy). */
        MARKET,
        /** The state orders the transfer; compensation is whatever the regime decrees, including none (fascist, junta, warband, feudal, monarchy, theocracy). */
        COMMANDED,
        /** Socialized flow: goods are the collective's, transfers are logged but never paid (collective). */
        FREE_FLOW,
        /** Requisition does not exist: towns are sovereign (anarchist). */
        NONE
    }

    /**
     * One government's requisition terms.
     *
     * @param mode          the regime
     * @param compPct       compensation as % of the §50 price-layer unit value, paid treasury → supplier town pool (clamped 0–100 at use)
     * @param bufferPct     the supplier-protection buffer, % of the supplier's reserved bills (clamped 0–90 at use)
     * @param dynamicBuffer technocracy: the buffer is the supplier's own bills + 15% — forecast allocation, in the §56 dynamic-cap style (mechanically bufferPct over the reserved bills, flagged so the table reads honestly)
     */
    public record Policy(Mode mode, int compPct, int bufferPct, boolean dynamicBuffer) {}

    /** Unknown governments: the Amendment-2 MARKET baseline — full price, 25% buffer. */
    public static final Policy FALLBACK = new Policy(Mode.MARKET, 100, 25, false);

    /** Tyler's requisition table (2026-11-29 13:08) — the config defaults (director.requisition-policy.&lt;gov&gt;.mode|comp-pct|buffer-pct); this table is the fallback, not a second law. */
    public static Policy defaultPolicy(String governmentId) {
        if (governmentId == null) return FALLBACK;
        return switch (governmentId.toLowerCase(java.util.Locale.ROOT)) {
            case "collective" -> new Policy(Mode.FREE_FLOW, 0, 10, false);
            case "fascist" -> new Policy(Mode.COMMANDED, 0, 10, false);
            case "junta" -> new Policy(Mode.COMMANDED, 0, 10, false);
            case "warband" -> new Policy(Mode.COMMANDED, 0, 0, false);
            case "feudal" -> new Policy(Mode.COMMANDED, 25, 25, false);
            case "monarchy" -> new Policy(Mode.COMMANDED, 50, 25, false);
            case "theocracy" -> new Policy(Mode.COMMANDED, 0, 25, false);
            case "republic" -> new Policy(Mode.MARKET, 100, 40, false);
            case "oligarchy" -> new Policy(Mode.MARKET, 100, 30, false);
            case "technocracy" -> new Policy(Mode.MARKET, 100, 15, true);
            case "anarchist" -> new Policy(Mode.NONE, 0, 0, false);
            default -> FALLBACK;
        };
    }

    /** Requisition exists at all under this law (anarchist NONE short-circuits the whole beat — no transfers, no logs). */
    public static boolean requisitionAllowed(Policy p) {
        return p.mode() != Mode.NONE;
    }

    /** Compensation % as actually applied: clamped to 0–100 whatever config says. */
    public static int effectiveCompPct(Policy p) {
        return Math.max(0, Math.min(100, p.compPct()));
    }

    /** Buffer % as actually applied: clamped to 0–90 whatever config says. */
    public static int effectiveBufferPct(Policy p) {
        return Math.max(0, Math.min(90, p.bufferPct()));
    }

    /** The per-unit compensation: the §50 price-layer unit value scaled by the regime's comp %. Zero-comp regimes pay nothing — the transfer still executes. */
    public static double unitComp(double unitPrice, Policy p) {
        return Math.max(0, unitPrice) * effectiveCompPct(p) / 100.0;
    }

    // ------------------------------------------------------------ surplus (the §50 definition, mirrored)

    /**
     * A supplier's sellable/pullable surplus of one item: stock
     * minus its own reserved project bills minus a buffer of
     * bufferPct% of the reserved quantity (rounded up) — the
     * §50 surplus definition (TradeMath.surplusQty), mirrored so
     * a requisition can never strip what a town's own builds
     * already claimed.
     */
    public static int surplusAfterBuffer(int stock, int reserved, int bufferPct) {
        if (stock <= 0) return 0;
        int r = Math.max(0, reserved);
        int buffer = (int) Math.ceil(r * Math.max(0, bufferPct) / 100.0);
        return Math.max(0, stock - r - buffer);
    }

    /**
     * The food analogue of the protected buffer: a sister town
     * keeps enough food on hand for its own citizens at the
     * requisition threshold — only food above its own
     * citizens × days line can be pulled.
     */
    public static int foodSurplus(int onHand, int citizens, int daysThreshold) {
        return Math.max(0, onHand - Math.max(0, citizens) * Math.max(0, daysThreshold));
    }

    /** A town's food shortfall against the threshold: citizens × days − food on hand (its own stores + the faction store already counted in). */
    public static int foodShortfall(int citizens, int daysThreshold, int onHand) {
        return Math.max(0, Math.max(0, citizens) * Math.max(0, daysThreshold) - Math.max(0, onHand));
    }

    // ------------------------------------------------------------ payable quantity

    /**
     * How many whole units actually move: the need, the
     * supplier's surplus, and what the treasury can pay for above
     * its reserve floor under the remaining daily budget —
     * whichever runs out first. An unpriced (zero/negative unit
     * price) good never moves on credit: compensation is the
     * heart of the ruling, so a price of 0 means no requisition.
     */
    public static int payableQty(int needed, int surplus, double spendableAboveFloor, double unitPrice) {
        if (needed <= 0 || surplus <= 0 || unitPrice <= 0) return 0;
        int affordable = (int) Math.floor(Math.max(0, spendableAboveFloor) / unitPrice);
        return Math.min(Math.min(needed, surplus), affordable);
    }

    // ------------------------------------------------------------ supplier ordering

    /** One sister town's candidacy for one item: its key and its surplus of the item. */
    public record Supplier(String townKey, int surplus) {}

    /** Deterministic supplier order: largest surplus first; ties break on the town key, so every pass picks the same sister. */
    public static final Comparator<Supplier> SUPPLIER_ORDER =
            Comparator.comparingInt(Supplier::surplus).reversed().thenComparing(Supplier::townKey);
}
