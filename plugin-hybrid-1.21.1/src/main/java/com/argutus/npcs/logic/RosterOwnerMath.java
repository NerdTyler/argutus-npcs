package com.argutus.npcs.logic;

import com.argutus.npcs.model.OwnerType;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * §85/§86 (1.5.47) — the roster's owner legibility, as pure decisions.
 *
 * §85: the My Workers / Citizens rosters (and their /npc list twin)
 * mixed the viewer's own people, his company's employees and his
 * faction's citizens in one undifferentiated list — Tyler, live,
 * 2026-12-06: company NPCs "show up in the npc thing alongside
 * everything else... kinda confusing". Every row now carries ONE
 * owner line, and the rows sort into owner bands (his own first,
 * then company, then faction, then anything else) so the layout
 * itself teaches the split. The name on the line is resolved by the
 * caller through the owning hook; this class only judges the facts
 * it is handed, so a down hook degrades to the class line, never to
 * a crash or a missing line.
 *
 * §86: the Company Staff window's membership and work-behavior
 * lines — again judged here from record facts (owner type/id, the
 * zone ref, role, state), rendered by the hub.
 */
public final class RosterOwnerMath {
    private RosterOwnerMath() {}

    // ------------------------------------------------------------- §85 bands

    /**
     * The band a row sorts into: the viewer's own people first (0),
     * then his company's employees (1), then his faction's citizens
     * (2), then anything else the roster can show (3 — bands, strays,
     * a null type). Lower sorts earlier.
     */
    public static int bandOf(OwnerType type) {
        if (type == null) return 3;
        return switch (type) {
            case PLAYER -> 0;
            case COMPANY -> 1;
            case FACTION -> 2;
            case BAND -> 3;
        };
    }

    /**
     * A copy of {@code rows} stable-sorted into owner bands: band
     * order per {@link #bandOf}, and within a band the input order
     * survives untouched (List.sort is stable, and the comparator
     * reads the band alone). Pagination cuts the grouped list, so the
     * caller groups BEFORE it pages.
     */
    public static <T> List<T> grouped(List<T> rows, Function<T, OwnerType> ownerOf) {
        List<T> out = new ArrayList<>(rows);
        out.sort((a, b) -> Integer.compare(bandOf(ownerOf.apply(a)), bandOf(ownerOf.apply(b))));
        return out;
    }

    // ------------------------------------------------------- §85 owner line

    /**
     * The one owner line a roster row carries. {@code resolvedName}
     * is the company or faction display name when the owning hook
     * resolved it, else null — the line then falls back to the owner
     * CLASS, so the line is present on every row, hook or no hook:
     * PLAYER → "§aYours personally"; COMPANY → "§6Company: <name>"
     * or "§6Company employee"; FACTION → "§bFaction: <name>" or
     * "§bFaction citizen"; anything else → "§7<TYPE NAME>" ("§7UNKNOWN"
     * for a null type — a record always has a type, but the line
     * never crashes and is never omitted).
     */
    public static String ownerLine(OwnerType type, String resolvedName) {
        if (type == null) return "§7UNKNOWN";
        String name = resolvedName == null || resolvedName.isBlank() ? null : resolvedName;
        return switch (type) {
            case PLAYER -> "§aYours personally";
            case COMPANY -> name != null ? "§6Company: " + name : "§6Company employee";
            case FACTION -> name != null ? "§bFaction: " + name : "§bFaction citizen";
            case BAND -> "§7BAND";
        };
    }

    // ------------------------------------------------------ §86 staff facts

    /**
     * Company Staff membership: the record is COMPANY-owned and its
     * owner id is one of the VIEWER's companies. Another CEO's
     * employees, faction citizens and the viewer's own household are
     * all somebody else's window.
     */
    public static boolean isStaff(OwnerType type, String ownerId, Set<String> viewerCompanyIds) {
        return type == OwnerType.COMPANY && ownerId != null && viewerCompanyIds != null
                && viewerCompanyIds.contains(ownerId);
    }

    /**
     * The staff row's zone line, from the record's zone ref alone:
     * a decodable ref reads "§7Zone: set — near x,y,z"; a blank or
     * malformed ref reads "§7Zone: not set (works at anchor)" — the
     * worker's live-work centre falls back to the anchor either way,
     * so the line states the fact, never a guess.
     */
    public static String zoneLine(String zoneRef) {
        String[] p = LocRef.decode(zoneRef);
        if (p == null) return "§7Zone: not set (works at anchor)";
        return "§7Zone: set — near " + p[1] + "," + p[2] + "," + p[3];
    }

    /** The staff row's work line: the record's role and state, verbatim. */
    public static String workLine(String roleName, String stateName) {
        return "§7Work: " + roleName + " · " + stateName;
    }
}
