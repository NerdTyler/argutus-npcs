package com.argutus.npcs.store;

import com.argutus.npcs.logic.PropertyMath;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * §52 (1.5.15) — the property books: home UNITS, project ESCROWS
 * and investor POSITIONS, kept as map lists in TownStore (the
 * town/project data family) and manipulated through these static
 * helpers so the accounting is unit-testable without a server.
 *
 * Unit map:      {projectId, unitIndex, townId, factionId,
 *                 ownerType TOWN|CITIZEN|PLAYER, ownerId,
 *                 tenant (citizen id, "" = none), listedPrice?}
 * Escrow map:    {townId, factionId, template, balance,
 *                 total, contributions {playerId: amount}}
 * Position map:  {playerId, projectId, townId, factionId,
 *                 template, principal, returned, target,
 *                 totalContributed, retired}
 *                 §56 (1.5.18): + investorType PLAYER|COMPANY and
 *                 investorId — a COMPANY escrow contribution (key
 *                 "COMPANY:<uuid>" in the escrow book) forms a
 *                 company position whose payouts route to the
 *                 company treasury, not a Vault account. Pre-1.5.18
 *                 positions carry no investorType and read as
 *                 PLAYER with investorId = playerId (absent-safe).
 *
 * Absent-safe throughout, like every store in this tree: a
 * missing key reads as the empty value.
 */
public final class PropertyData {
    private PropertyData() {}

    // ------------------------------------------------------------ units

    public static String unitId(Map<String, Object> unit) {
        return String.valueOf(unit.get("projectId")) + "#" + unit.getOrDefault("unitIndex", 0);
    }

    /**
     * Create a completed house project's units (TOWN-owned,
     * untenanted, unlisted until the daily pass prices them).
     * Idempotent per project — completion and backfill may both call.
     * Returns how many units were created.
     */
    public static int createUnits(List<Map<String, Object>> units, Map<String, Object> project) {
        String template = String.valueOf(project.getOrDefault("template", ""));
        int n = PropertyMath.unitsForTemplate(template);
        if (n <= 0) return 0;
        String pid = String.valueOf(project.get("id"));
        for (Map<String, Object> u : units) if (pid.equals(String.valueOf(u.get("projectId")))) return 0;
        int created = 0;
        for (int i = 0; i < n; i++) {
            Map<String, Object> u = new LinkedHashMap<>();
            u.put("projectId", pid);
            u.put("unitIndex", i);
            u.put("townId", String.valueOf(project.getOrDefault("town-id", "")));
            u.put("factionId", String.valueOf(project.getOrDefault("faction-id", "")));
            u.put("ownerType", "TOWN");
            u.put("ownerId", "");
            u.put("tenant", "");
            // §68 (1.5.34, S4): the ruler's seat registers ONE unit carrying
            // the RESERVED flag — never listed, never sold, never rented,
            // exempt from the §53 eviction-rehome machinery; its tenancy is
            // the mayor rail's, assigned by the seat pass. The anarchist
            // Commons House is the one exception (SeatNames.hasReservedUnit):
            // its unit is an ordinary town unit. The project's recorded gov
            // decides; an unstamped gov reads as non-anarchist (Director-built
            // seats always carry their build government).
            if ("RULERS_SEAT".equals(template)
                    && com.argutus.npcs.logic.SeatNames.hasReservedUnit(
                            String.valueOf(project.getOrDefault("gov", "")))) {
                u.put("reserved", true);
            }
            units.add(u);
            created++;
        }
        return created;
    }

    /** §68 (1.5.34): whether this unit is a ruler's-seat RESERVED unit (absent key = ordinary unit). */
    public static boolean isReserved(Map<String, Object> unit) {
        return Boolean.TRUE.equals(unit.get("reserved"));
    }

    /**
     * §69 (1.5.34, L4/Q1 settled): whether this unit is flagged as a B&B —
     * the designated-§52-unit route: a flag on the unit record is the whole
     * new storage (absent key = not a B&B, the §52 absent-safe pattern).
     * No template, no bill, no plot, no queue. Eligibility is judged by
     * LodgingMath.bnbFlagError at flag time.
     */
    public static boolean isBnb(Map<String, Object> unit) {
        return Boolean.TRUE.equals(unit.get("bnb"));
    }

    /** Set or clear the §69 B&B flag (clearing removes the key — absent reads as not-a-B&B). */
    public static void setBnb(Map<String, Object> unit, boolean on) {
        if (on) unit.put("bnb", true); else unit.remove("bnb");
    }

    /** §69: guest-nights lodged in this B&B unit, lifetime (the readout's "last night's guests" family). */
    public static int bnbGuestNights(Map<String, Object> unit) {
        return unit.get("bnbGuestNights") instanceof Number n ? n.intValue() : 0;
    }

    public static void addBnbGuestNight(Map<String, Object> unit) {
        unit.put("bnbGuestNights", bnbGuestNights(unit) + 1);
    }

    public static Map<String, Object> findUnit(List<Map<String, Object>> units, String unitId) {
        for (Map<String, Object> u : units) if (unitId(u).equals(unitId)) return u;
        return null;
    }

    public static List<Map<String, Object>> unitsOfTown(List<Map<String, Object>> units, String townId, String factionId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> u : units) {
            if (String.valueOf(u.getOrDefault("townId", "")).equals(townId)
                    && String.valueOf(u.getOrDefault("factionId", "")).equals(factionId)) out.add(u);
        }
        return out;
    }

    /** The listed price of a unit, or null when it is not on the board. */
    public static Double listedPrice(Map<String, Object> unit) {
        return unit.get("listedPrice") instanceof Number n ? n.doubleValue() : null;
    }

    /** §53 (1.5.16): the owner-set daily rent of a unit, or null when unset (the policy default applies). */
    public static Double ownerRent(Map<String, Object> unit) {
        return unit.get("rentPerDay") instanceof Number n ? n.doubleValue() : null;
    }

    /** §53 (1.5.16): consecutive zero-payment rent cycles of the unit's current tenancy (persisted on the unit). */
    public static int rentMissCycles(Map<String, Object> unit) {
        return unit.get("rentMissCycles") instanceof Number n ? n.intValue() : 0;
    }

    public static void setRentMissCycles(Map<String, Object> unit, int cycles) {
        if (cycles <= 0) unit.remove("rentMissCycles"); else unit.put("rentMissCycles", cycles);
    }

    // ------------------------------------------------------------ escrows

    public static Map<String, Object> escrowFor(List<Map<String, Object>> escrows, String townId, String template,
                                                String factionId, boolean create) {
        for (Map<String, Object> e : escrows) {
            if (!String.valueOf(e.getOrDefault("townId", "")).equals(townId)) continue;
            if (!String.valueOf(e.getOrDefault("template", "")).equals(template)) continue;
            // Capital projects carry townId "" — the faction id is what separates one capital's escrow from another's.
            if (factionId != null && !factionId.isBlank()
                    && !factionId.equals(String.valueOf(e.getOrDefault("factionId", "")))) continue;
            return e;
        }
        if (!create) return null;
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("townId", townId);
        e.put("factionId", factionId);
        e.put("template", template);
        e.put("balance", 0.0);
        e.put("total", 0.0);
        e.put("contributions", new LinkedHashMap<String, Object>());
        escrows.add(e);
        return e;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> contributions(Map<String, Object> escrow) {
        if (escrow.get("contributions") instanceof Map<?, ?> m) return (Map<String, Object>) m;
        Map<String, Object> c = new LinkedHashMap<>();
        escrow.put("contributions", c);
        return c;
    }

    public static double escrowBalance(Map<String, Object> escrow) {
        return escrow.get("balance") instanceof Number n ? n.doubleValue() : 0;
    }

    public static double escrowTotal(Map<String, Object> escrow) {
        return escrow.get("total") instanceof Number n ? n.doubleValue() : 0;
    }

    /** A player's contribution lands: balance and gross total both rise (draws only ever touch the balance). */
    public static void escrowContribute(Map<String, Object> escrow, String playerId, double amount) {
        if (amount <= 0) return;
        escrow.put("balance", escrowBalance(escrow) + amount);
        escrow.put("total", escrowTotal(escrow) + amount);
        Map<String, Object> c = contributions(escrow);
        double prev = c.get(playerId) instanceof Number n ? n.doubleValue() : 0;
        c.put(playerId, prev + amount);
    }

    /** Draw from the balance toward a contract cost — escrow spends FIRST. Returns the drawn amount. */
    public static double escrowDraw(Map<String, Object> escrow, double cost) {
        double drawn = PropertyMath.escrowDraw(escrowBalance(escrow), cost);
        if (drawn > 0) escrow.put("balance", escrowBalance(escrow) - drawn);
        return drawn;
    }

    /** A failed contract post refunds its escrow draw in full, exactly like the treasury refund path. */
    public static void escrowRefundDraw(Map<String, Object> escrow, double drawn) {
        if (drawn > 0) escrow.put("balance", escrowBalance(escrow) + drawn);
    }

    /**
     * Dissolution: the unspent balance refunds pro-rata across
     * contributions. Returns playerId → refund and zeroes the balance.
     */
    public static Map<String, Double> escrowDissolveRefunds(Map<String, Object> escrow) {
        Map<String, Double> out = new LinkedHashMap<>();
        double balance = escrowBalance(escrow);
        if (balance <= 0) return out;
        Map<String, Object> c = contributions(escrow);
        List<String> ids = new ArrayList<>(c.keySet());
        double[] weights = new double[ids.size()];
        for (int i = 0; i < ids.size(); i++) weights[i] = c.get(ids.get(i)) instanceof Number n ? n.doubleValue() : 0;
        double[] shares = PropertyMath.prorata(balance, weights);
        for (int i = 0; i < ids.size(); i++) if (shares[i] > 0) out.put(ids.get(i), shares[i]);
        escrow.put("balance", 0.0);
        return out;
    }

    // ------------------------------------------------------------ positions

    /**
     * Form positions at project completion from the project's
     * escrow: each contributor's principal is their gross
     * contribution; the share basis (target + total contributed)
     * is snapshotted onto the position so later escrow movement
     * can never rewrite history. Idempotent per project.
     */
    public static int formPositions(List<Map<String, Object>> positions, Map<String, Object> escrow,
                                    String projectId, double target) {
        for (Map<String, Object> pos : positions) if (projectId.equals(String.valueOf(pos.get("projectId")))) return 0;
        Map<String, Object> c = contributions(escrow);
        int formed = 0;
        for (var e : c.entrySet()) {
            double principal = e.getValue() instanceof Number n ? n.doubleValue() : 0;
            if (principal <= 0) continue;
            Map<String, Object> pos = new LinkedHashMap<>();
            // §56 (1.5.18): a "COMPANY:<uuid>" contributor key forms a COMPANY position.
            boolean company = e.getKey().startsWith(COMPANY_KEY_PREFIX);
            pos.put("investorType", company ? "COMPANY" : "PLAYER");
            pos.put("investorId", company ? e.getKey().substring(COMPANY_KEY_PREFIX.length()) : e.getKey());
            pos.put("playerId", company ? "" : e.getKey());
            pos.put("projectId", projectId);
            pos.put("townId", String.valueOf(escrow.getOrDefault("townId", "")));
            pos.put("factionId", String.valueOf(escrow.getOrDefault("factionId", "")));
            pos.put("template", String.valueOf(escrow.getOrDefault("template", "")));
            pos.put("principal", principal);
            pos.put("returned", 0.0);
            pos.put("target", target);
            pos.put("totalContributed", escrowTotal(escrow));
            pos.put("retired", false);
            positions.add(pos);
            formed++;
        }
        return formed;
    }

    public static List<Map<String, Object>> positionsOfProject(List<Map<String, Object>> positions, String projectId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> pos : positions)
            if (projectId.equals(String.valueOf(pos.get("projectId"))) && !Boolean.TRUE.equals(pos.get("retired"))) out.add(pos);
        return out;
    }

    public static double posDouble(Map<String, Object> pos, String key) {
        return pos.get(key) instanceof Number n ? n.doubleValue() : 0;
    }

    // ------------------------------------------------------------ §56 investor identity

    /** Escrow contribution key prefix for company money (the contributions map is keyed by investor). */
    public static final String COMPANY_KEY_PREFIX = "COMPANY:";

    public static String companyKey(String companyId) { return COMPANY_KEY_PREFIX + companyId; }

    /** PLAYER or COMPANY — pre-1.5.18 positions have no investorType and are PLAYER positions. */
    public static String investorType(Map<String, Object> pos) {
        return String.valueOf(pos.getOrDefault("investorType", "PLAYER"));
    }

    /** The investor's own id (player uuid or company uuid); falls back to playerId on pre-1.5.18 positions. */
    public static String investorId(Map<String, Object> pos) {
        String id = String.valueOf(pos.getOrDefault("investorId", ""));
        return id.isBlank() ? String.valueOf(pos.getOrDefault("playerId", "")) : id;
    }

    // ------------------------------------------------------------ town events (§49 annex / dissolution)

    /** Annexation remap: every book keyed to the absorbed town follows it to its new id. */
    public static void remapTown(List<Map<String, Object>> units, List<Map<String, Object>> escrows,
                                 List<Map<String, Object>> positions, String oldTownId, String newTownId,
                                 String newFactionId) {
        if (oldTownId == null || newTownId == null || oldTownId.equals(newTownId)) {
            // Same id (non-capital annexation): only the faction changes.
            if (newFactionId != null) {
                for (Map<String, Object> u : units) if (oldTownId.equals(String.valueOf(u.getOrDefault("townId", "")))) u.put("factionId", newFactionId);
                for (Map<String, Object> e : escrows) if (oldTownId.equals(String.valueOf(e.getOrDefault("townId", "")))) e.put("factionId", newFactionId);
                for (Map<String, Object> p : positions) if (oldTownId.equals(String.valueOf(p.getOrDefault("townId", "")))) p.put("factionId", newFactionId);
            }
            return;
        }
        for (Map<String, Object> u : units) if (oldTownId.equals(String.valueOf(u.getOrDefault("townId", "")))) { u.put("townId", newTownId); if (newFactionId != null) u.put("factionId", newFactionId); }
        for (Map<String, Object> e : escrows) if (oldTownId.equals(String.valueOf(e.getOrDefault("townId", "")))) { e.put("townId", newTownId); if (newFactionId != null) e.put("factionId", newFactionId); }
        for (Map<String, Object> p : positions) if (oldTownId.equals(String.valueOf(p.getOrDefault("townId", "")))) { p.put("townId", newTownId); if (newFactionId != null) p.put("factionId", newFactionId); }
    }
}
