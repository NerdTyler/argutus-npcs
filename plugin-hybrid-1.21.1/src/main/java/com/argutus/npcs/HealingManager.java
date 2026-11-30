package com.argutus.npcs;

import com.argutus.npcs.build.BuildEngine;
import com.argutus.npcs.hook.FactionsHook;
import com.argutus.npcs.logic.HealthMath;
import com.argutus.npcs.logic.InjuryMath;
import com.argutus.npcs.logic.LodgingMath;
import com.argutus.npcs.model.NpcKind;
import com.argutus.npcs.model.NpcRecord;
import com.argutus.npcs.model.NpcRole;
import com.argutus.npcs.model.NpcState;
import com.argutus.npcs.model.OwnerType;
import com.argutus.npcs.model.Town;
import com.argutus.npcs.store.IndustryData;
import com.argutus.npcs.store.NpcFactionStore;
import com.argutus.npcs.store.PropertyData;
import org.bukkit.inventory.Inventory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Injury, healing and the tavern runtime (SPEC §66, 1.5.24 — Tyler
 * 2026-11-29 15:33–15:38 EST). The daily pass, day-watermarked like
 * §63 tourism and §64 villages so the daily cycle and every Director
 * decisions pass may call it and it still acts once per day:
 *
 *  1. RECOVERY — every injured citizen's remaining days tick down;
 *     at zero they are back on their feet (the injury COUNT — the
 *     mark — never decreases).
 *  2. TAVERN STOCK — each town tavern that is staffed draws its
 *     day's drink/food stock from the town's real food chest. A dry
 *     chest or no barkeep means a closed tavern: no bonus that day.
 *  3. INJURY — every working citizen's day carries the injury
 *     chance of their trade (InjuryMath's danger table × exposure).
 *     The injured are routed to the best care their town and their
 *     government offer — staffed hospital, temple, unstaffed ward,
 *     a sister town's hospital down the §58 road, or home — the fee
 *     moves on the §66.8 rails, and a third strike is judged by
 *     InjuryMath's death rule and dies through the EXISTING death
 *     machinery (dieNaturally: waterfall, memorial, annals).
 *
 * Stations are not a new registry: a station IS a completed HOSPITAL
 * or TAVERN project (Director-built or player-designated), and its
 * operator is read off the §52 books — the largest live investment
 * position operates it (a company, or a player; citizens operate
 * through the NPC companies they run, the only citizen rail §52
 * honestly has), a designated building is its designator's, and an
 * unfunded public build is the TOWN's, its fees landing in the §52
 * town pool where its investors are paid from like any asset.
 */
public final class HealingManager {
    private final NpcManager manager;
    private final Random random = new Random();

    public HealingManager(NpcManager manager) { this.manager = manager; }

    private org.bukkit.configuration.file.FileConfiguration cfg() { return manager.plugin().getConfig(); }
    public boolean enabled() { return cfg().getBoolean("injury.enabled", true); }
    private int hospitalBeds() { return Math.max(1, cfg().getInt("injury.hospital-beds", 4)); }
    private double feeMinor() { return cfg().getDouble("injury.fee-minor", 10); }
    private double feeSerious() { return cfg().getDouble("injury.fee-serious", 25); }
    private double feeGrievous() { return cfg().getDouble("injury.fee-grievous", 50); }
    private boolean tavernEnabled() { return cfg().getBoolean("tavern.enabled", true); }
    // §69 (1.5.34) lodging config — the one `lodging:` section (brief §7).
    public boolean lodgingEnabled() { return cfg().getBoolean("lodging.enabled", true); }
    private int hotelRoomsCfg() { return Math.max(0, cfg().getInt("lodging.hotel-rooms", LodgingMath.HOTEL_ROOMS)); }
    public double hotelRate() { return cfg().getDouble("lodging.hotel-nightly-rate", LodgingMath.HOTEL_RATE); }
    public double bnbRate() { return cfg().getDouble("lodging.bnb-nightly-rate", LodgingMath.BNB_RATE); }
    private int hotelFoodPerDay() { return Math.max(0, cfg().getInt("lodging.hotel-food-per-day", LodgingMath.HOTEL_FOOD_PER_DAY)); }
    private int bnbFoodPerDay() { return Math.max(0, cfg().getInt("lodging.bnb-food-per-day", LodgingMath.BNB_FOOD_PER_DAY)); }
    private int bnbRoomsCfg() { return Math.max(0, cfg().getInt("lodging.bnb-rooms", LodgingMath.BNB_ROOMS)); }
    private int tavernStockPerDay() { return Math.max(0, cfg().getInt("tavern.stock-food-per-day", 2)); }

    private long day() { return manager.town().dayIndex; }

    // ------------------------------------------------------------ stations

    /** One standing station: a completed project, its operator read off the §52 books. */
    public record Station(String projectId, String kind, String operatorType, String operatorId,
                          int beds, boolean staffed) {
        public int occupied(NpcManager manager) {
            int n = 0;
            for (NpcRecord r : manager.records()) {
                if (r.injured() && projectId.equals(r.injStation())) n++;
            }
            return n;
        }
        public boolean hasFreeBed(NpcManager manager) { return occupied(manager) < beds; }
    }

    /** Does this project belong to this town? (The §36 stamp rule, capital fallback included.) */
    private boolean projectOfTown(Map<String, Object> p, Town t) {
        Object stamped = p.get("town-id");
        if (t.id.equals(String.valueOf(stamped))) return true;
        return t.capital && (stamped == null || String.valueOf(stamped).isBlank())
                && t.factionId.equals(String.valueOf(p.get("faction-id")));
    }

    /**
     * The operator of a station project: the largest live §52 position
     * operates it; a designated building belongs to its designator;
     * anything else is the town's own public house.
     */
    private String[] operatorOf(Map<String, Object> project) {
        String projectId = String.valueOf(project.getOrDefault("id", ""));
        Map<String, Object> best = null;
        double bestPrincipal = 0;
        for (Map<String, Object> pos : PropertyData.positionsOfProject(manager.town().propertyPositions, projectId)) {
            if (Boolean.TRUE.equals(pos.get("retired"))) continue;
            double principal = pos.get("principal") instanceof Number n ? n.doubleValue() : 0;
            if (principal > bestPrincipal) { bestPrincipal = principal; best = pos; }
        }
        if (best != null) {
            return new String[]{PropertyData.investorType(best), PropertyData.investorId(best)};
        }
        if (Boolean.TRUE.equals(project.get("designated")) && project.get("builder-id") != null
                && !String.valueOf(project.get("builder-id")).isBlank()) {
            return new String[]{"PLAYER", String.valueOf(project.get("builder-id"))};
        }
        return new String[]{"TOWN", ""};
    }

    /** All standing stations of one kind ("HOSPITAL" / "TAVERN") in one town. */
    public List<Station> stationsOf(Town t, String kind) {
        List<Station> out = new ArrayList<>();
        if (t == null || t.dissolved) return out;
        for (Map<String, Object> p : manager.town().projects) {
            if (!kind.equals(String.valueOf(p.getOrDefault("template", "")))) continue;
            if (!"COMPLETE".equals(p.get("state"))) continue;
            if (!projectOfTown(p, t)) continue;
            String[] op = operatorOf(p);
            int capacity = p.get("capacity") instanceof Number n ? n.intValue() : 0;
            int beds = "HOSPITAL".equals(kind)
                    ? (capacity > 0 ? capacity : hospitalBeds())
                    // §69 (1.5.34, L2): a HOTEL station's capacity is its guest
                    // ROOMS — the config count (8) for a built hotel, or the
                    // validator's counted beds clamped to the band (min 4,
                    // cap 12) for a designated one.
                    : "HOTEL".equals(kind)
                    ? (capacity > 0 ? LodgingMath.designatedHotelRooms(capacity)
                            : LodgingMath.builtHotelRooms(hotelRoomsCfg()))
                    : Math.max(0, capacity);
            // §69: a HOTEL's staff check is the innkeeper — an ACTIVE,
            // uninjured SHOPKEEPER, the barkeep check verbatim (the §66
            // predicates are town-level booleans; one shopkeeper satisfies
            // both, named in SPEC §69, not hidden).
            boolean staffed = "HOSPITAL".equals(kind) ? healerStaffed(t) : barkeepStaffed(t);
            out.add(new Station(String.valueOf(p.getOrDefault("id", "")), kind, op[0], op[1], beds, staffed));
        }
        return out;
    }

    /** A healer on staff: an ACTIVE, uninjured HEALER citizen of the town. */
    public boolean healerStaffed(Town t) {
        for (NpcRecord r : manager.towns().citizensOfTown(t)) {
            if (r.role() == NpcRole.HEALER && r.state() == NpcState.ACTIVE && !r.injured()) return true;
        }
        return false;
    }

    /** A priest in residence: an ACTIVE, uninjured PRIEST citizen of the town. */
    public boolean priestStaffed(Town t) {
        for (NpcRecord r : manager.towns().citizensOfTown(t)) {
            if (r.role() == NpcRole.PRIEST && r.state() == NpcState.ACTIVE && !r.injured()) return true;
        }
        return false;
    }

    /** The tavern's barkeep: a SHOPKEEPER citizen — the existing role set's honest equivalent (§66.10). */
    public boolean barkeepStaffed(Town t) {
        for (NpcRecord r : manager.towns().citizensOfTown(t)) {
            if (r.role() == NpcRole.SHOPKEEPER && r.state() == NpcState.ACTIVE && !r.injured()) return true;
        }
        return false;
    }

    /**
     * The Faith door in this town: a completed temple-family building
     * (or a §64 village church) AND a priest in residence. NPCs-side,
     * exactly like the §64 church — the Faith registry is not touched.
     */
    public boolean templeAvailable(Town t) {
        if (t == null || t.dissolved || !priestStaffed(t)) return false;
        if (t.churchPresent) return true;
        for (Map<String, Object> p : manager.town().projects) {
            String template = String.valueOf(p.getOrDefault("template", ""));
            if (!("TEMPLE".equals(template) || "SHRINE".equals(template) || "CATHEDRAL".equals(template))) continue;
            if ("COMPLETE".equals(p.get("state")) && projectOfTown(p, t)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------ taverns

    /** A tavern stands here: a completed project, or a §64 census tavern in a village-born town. */
    public boolean tavernPresent(Town t) {
        if (t == null || t.dissolved) return false;
        if (!stationsOf(t, "TAVERN").isEmpty()) return true;
        return (t.village || t.villageOrigin) && t.villageCensus.getOrDefault("tavern", 0) >= 1;
    }

    /**
     * Is the town's tavern OPEN today (the §66.10 accelerator live)?
     * A built tavern needs its barkeep and its stock on hand; a census
     * tavern is a standing villager business that keeps its own hours
     * and draws its own stock from the village farms. Live predicate —
     * the daily pass consumes the built tavern's stock as the proof.
     */
    public boolean tavernOpen(Town t) {
        if (!tavernEnabled() || !tavernPresent(t)) return false;
        if (!stationsOf(t, "TAVERN").isEmpty()) {
            if (!barkeepStaffed(t)) return false;
            return foodUnitsAvailable(t) >= tavernStockPerDay();
        }
        return true; // census tavern: the villagers' own house, open on their own stock
    }

    /** Edible units readable in the town's food chest right now (-1 when the chest cannot be read). */
    private int foodUnitsAvailable(Town t) {
        Map<String, String> store = manager.towns().storeFor(t);
        Inventory inv = BuildEngine.chestInventoryAt(store.getOrDefault("food", ""));
        if (inv == null) return -1;
        int units = 0;
        for (var stack : inv.getContents()) {
            if (stack != null && stack.getType().isEdible()) units += stack.getAmount();
        }
        return units;
    }

    /** The town a citizen belongs to for care and tavern purposes (their town, else their faction's capital). */
    public Town homeTownOf(NpcRecord r) {
        if (r == null) return null;
        Town t = r.townId() == null || r.townId().isBlank() ? null : manager.towns().townById(r.townId());
        if (t != null) return t;
        if (r.ownerType() == OwnerType.FACTION) {
            for (Town cand : manager.town().towns) {
                if (cand.capital && r.ownerId().equals(cand.factionId) && !cand.dissolved) return cand;
            }
        }
        return null;
    }

    /** True when this citizen's home town has an open tavern today. */
    public boolean tavernOpenFor(NpcRecord r) {
        Town t = homeTownOf(r);
        return t != null && tavernOpen(t);
    }

    /**
     * Route one day's services spend into the home town's tavern till
     * (the §66.10 spending channel). Returns true when a tavern took
     * the coin — the caller then skips the generic services channel.
     */
    public boolean tavernServicesSpend(NpcRecord r, double amount) {
        if (amount <= 0) return false;
        Town t = homeTownOf(r);
        return t != null && tavernTillSpend(t, amount);
    }

    /**
     * Pay coin into a town's tavern till — the same rail for a citizen's
     * services share (§16 loop) and a tourist's stay-day spend (§63):
     * the tavern is where visitor money actually changes hands. A free
     * village's tavern earns the village purse; a census tavern inside
     * a faction town lands in the town pool (the village keeps no
     * separate books there); a built tavern pays its operator.
     */
    public boolean tavernTillSpend(Town t, double amount) {
        if (amount <= 0 || t == null || !tavernOpen(t)) return false;
        if (t.village) {
            t.villagePurse = Math.round((t.villagePurse + amount) * 100.0) / 100.0;
            return true;
        }
        List<Station> taverns = stationsOf(t, "TAVERN");
        if (taverns.isEmpty()) { // census tavern — the coin lands in the town pool
            var pool = IndustryData.poolEntry(manager.town().townPools, t.id, t.factionId, true);
            IndustryData.poolCredit(pool, amount);
            return true;
        }
        payOperator(taverns.get(0), t, amount);
        return true;
    }

    /**
     * Can this operator actually be PAID tonight? A PLAYER operator
     * needs a live Vault economy; every other rail is internal. §69
     * (L5, on §52.6(4)'s precedent): when the operator cannot be paid
     * the night's charge is NOT taken — the guest lodges free rather
     * than coin entering limbo.
     */
    public boolean operatorPayable(Station st) {
        if (st == null) return false;
        return !"PLAYER".equals(st.operatorType()) || manager.economy() != null;
    }

    /** Pay a station's operator on their own rail — the public §69 door onto the §66.8 switch. */
    public boolean payStationOperator(Station st, Town town, double amount) {
        if (amount <= 0 || !operatorPayable(st)) return false;
        payOperator(st, town, amount);
        return true;
    }

    /** Pay a station's operator on their own rail: company treasury, player wallet, or the town pool. */
    private void payOperator(Station st, Town town, double amount) {
        if (amount <= 0) return;
        switch (st.operatorType()) {
            // §69 (1.5.34, L5): the CITIZEN case the B&B forces, made in the
            // shared switch so all stations gain it honestly — a citizen
            // operator (a B&B householder) is paid into their PURSE, the
            // §52.3 citizen-rent precedent.
            case "CITIZEN" -> {
                NpcRecord householder = null;
                try { householder = manager.recordById(st.operatorId()); } catch (RuntimeException ignored) { }
                if (householder != null) householder.setPurseBalance(
                        Math.round((householder.purseBalance() + amount) * 100.0) / 100.0);
            }
            // §69: a free village's lodging earns the VILLAGE PURSE (L6).
            case "VILLAGE" -> {
                if (town != null) town.villagePurse = Math.round((town.villagePurse + amount) * 100.0) / 100.0;
            }
            case "COMPANY" -> {
                if (manager.companies().available()) {
                    try { manager.companies().companyTreasuryDeposit(UUID.fromString(st.operatorId()), amount); }
                    catch (IllegalArgumentException ignored) { }
                }
            }
            case "PLAYER" -> {
                var eco = manager.economy();
                if (eco != null) {
                    try { eco.depositPlayer(org.bukkit.Bukkit.getOfflinePlayer(UUID.fromString(st.operatorId())), amount); }
                    catch (IllegalArgumentException ignored) { }
                }
            }
            default -> { // TOWN (public house): the fee lands in the §52 pool its investors share
                var pool = IndustryData.poolEntry(manager.town().townPools, town.id, town.factionId, true);
                IndustryData.poolCredit(pool, amount);
            }
        }
    }

    // ------------------------------------------------------------ the daily pass

    /** The daily healing pass: recovery, tavern stock, then the day's injuries. Once per dayIndex. */
    public void dailyHealing() {
        if (!enabled()) return;
        var store = manager.town();
        if (store.lastHealingDay == day()) return;
        store.lastHealingDay = day();
        boolean changed = progressRecovery();
        changed |= tavernStockPass();
        changed |= lodgingStockPass(); // §69: hotel + occupied-B&B food draws, same watermark
        changed |= injuryPass();
        if (changed) manager.save();
    }

    private boolean progressRecovery() {
        boolean changed = false;
        for (NpcRecord r : new ArrayList<>(manager.records())) {
            if (!r.injured()) continue;
            if (r.state() == NpcState.DEAD || r.state() == NpcState.QUIT) { clearInjury(r); changed = true; continue; }
            r.setInjDays(r.injDays() - 1);
            changed = true;
            if (!r.injured()) {
                String care = r.injCare();
                clearInjury(r);
                Town home = homeTownOf(r);
                if (home != null) {
                    var entry = manager.phase9().directorIfPresent(home.factionId);
                    if (entry != null) NpcFactionStore.logActivity(entry, day(), "HEALING", 0,
                            r.name() + " recovered (" + care.toLowerCase() + " care) — back to work.", "", "");
                }
            }
        }
        return changed;
    }

    private void clearInjury(NpcRecord r) {
        r.setInjDays(0);
        r.setInjSeverity("");
        r.setInjCare("");
        r.setInjCareTown("");
        r.setInjStation("");
    }

    /** Built taverns draw the day's stock from the town food chest — real supply, nothing conjured. */
    private boolean tavernStockPass() {
        if (!tavernEnabled() || tavernStockPerDay() <= 0) return false;
        boolean changed = false;
        for (Town t : manager.town().towns) {
            if (t.dissolved || t.village) continue;
            if (stationsOf(t, "TAVERN").isEmpty()) continue; // census taverns stock themselves
            if (!barkeepStaffed(t)) continue;
            Map<String, String> store = manager.towns().storeFor(t);
            Inventory inv = BuildEngine.chestInventoryAt(store.getOrDefault("food", ""));
            if (inv == null) continue; // unreadable chest: unknown is not zero — no draw, no verdict
            int need = tavernStockPerDay();
            for (var stack : inv.getContents()) {
                if (need <= 0) break;
                if (stack == null || !stack.getType().isEdible()) continue;
                int take = Math.min(need, stack.getAmount());
                if (BuildEngine.consume(inv, stack.getType(), take)) need -= take;
            }
            if (need < tavernStockPerDay()) changed = true;
        }
        return changed;
    }

    // ------------------------------------------------------------ injury

    private boolean eligible(NpcRecord r) {
        if (r.kind() != NpcKind.CITIZEN) return false;
        if (r.state() != NpcState.ACTIVE && r.state() != NpcState.IDLE) return false;
        if (r.injured() || r.touring() || manager.isChild(r)) return false;
        if (r.ownerType() != OwnerType.FACTION && r.ownerType() != OwnerType.PLAYER) return false;
        return InjuryMath.dangerFor(r.role()) > 0;
    }

    private boolean injuryPass() {
        if (!manager.factions().available()) return false;
        List<NpcRecord> roster = new ArrayList<>();
        for (NpcRecord r : manager.records()) if (eligible(r)) roster.add(r);
        // Junta triage starts before the dice: its guards are routed first,
        // so when beds run short the soldiers already hold them (§66.9).
        roster.sort(Comparator.comparingInt(r -> {
            FactionsHook.FactionInfo f = factionOf(r);
            return f != null && "junta".equalsIgnoreCase(f.governmentId()) && r.role() == NpcRole.GUARD ? 0 : 1;
        }));
        boolean changed = false;
        for (NpcRecord r : roster) {
            Town home = homeTownOf(r);
            boolean atWar = factionAtWar(r);
            boolean forceHeld = home != null && !home.forceHolder.isBlank();
            double exposure = InjuryMath.exposureMult(r.role() == NpcRole.GUARD, atWar, forceHeld);
            if (!InjuryMath.injuredToday(InjuryMath.dangerFor(r.role()), exposure, random.nextDouble())) continue;
            changed |= applyInjury(r, home);
        }
        return changed;
    }

    private FactionsHook.FactionInfo factionOf(NpcRecord r) {
        if (!manager.factions().available()) return null;
        if (r.ownerType() == OwnerType.FACTION) {
            try { return manager.factions().byId(UUID.fromString(r.ownerId())); }
            catch (IllegalArgumentException e) { return null; }
        }
        if (r.ownerType() == OwnerType.PLAYER) {
            try { return manager.factions().factionOf(UUID.fromString(r.ownerId())); }
            catch (IllegalArgumentException e) { return null; }
        }
        return null;
    }

    private boolean factionAtWar(NpcRecord r) {
        FactionsHook.FactionInfo mine = factionOf(r);
        if (mine == null) return false;
        for (FactionsHook.FactionInfo other : manager.factions().allFactions()) {
            if (!other.id().equals(mine.id()) && manager.factions().atWarBetween(mine.id(), other.id())) return true;
        }
        return false;
    }

    /** Where an injured citizen will actually be cared for. */
    private record Route(InjuryMath.Care care, Town town, Station station) {}

    private Route routeCare(NpcRecord r, Town home, String gov, InjuryMath.GovCare gc) {
        if (home == null) return new Route(InjuryMath.Care.HOME, null, null);
        boolean temple = gc.templeRouted() && templeAvailable(home)
                && (!r.faith().isBlank() || "theocracy".equalsIgnoreCase(gov));
        if (gc.operate() == InjuryMath.Operate.FAITH_FIRST && temple) return new Route(InjuryMath.Care.TEMPLE, home, null);
        Station staffed = bestStation(home, gc, true);
        if (staffed != null) return new Route(InjuryMath.Care.STATION, home, staffed);
        if (temple) return new Route(InjuryMath.Care.TEMPLE, home, null);
        Station unstaffed = bestStation(home, gc, false);
        if (unstaffed != null) return new Route(InjuryMath.Care.STATION_UNSTAFFED, home, unstaffed);
        // §58's road, as an OPTION: a sister town's staffed hospital, when it has a bed.
        for (Town t : manager.town().towns) {
            if (t.dissolved || t.village || t.id.equals(home.id)) continue;
            if (!t.factionId.equals(home.factionId)) continue;
            Station sister = bestStation(t, gc, true);
            if (sister != null) return new Route(InjuryMath.Care.STATION, t, sister);
        }
        return new Route(InjuryMath.Care.HOME, home, null);
    }

    /** The best usable hospital in a town under this government: operator allowed, staffing as asked, a bed free. */
    private Station bestStation(Town t, InjuryMath.GovCare gc, boolean staffedWanted) {
        Station best = null;
        for (Station st : stationsOf(t, "HOSPITAL")) {
            if (st.staffed() != staffedWanted) continue;
            if (!InjuryMath.operatorAllowed(gc, st.operatorType())) continue;
            if (!st.hasFreeBed(manager)) continue;
            if (best == null) { best = st; continue; }
            // Public before private under the mixed/state settlements; first standing otherwise.
            if ("TOWN".equals(st.operatorType()) && !"TOWN".equals(best.operatorType())
                    && gc.operate() != InjuryMath.Operate.PRIVATE_FREE) best = st;
        }
        return best;
    }

    private boolean applyInjury(NpcRecord r, Town home) {
        FactionsHook.FactionInfo f = factionOf(r);
        String gov = f != null ? f.governmentId() : "republic";
        InjuryMath.GovCare gc = InjuryMath.careFor(gov);
        double quality = HealthMath.healthcareQuality(gov);
        InjuryMath.Severity sev = InjuryMath.severityFor(random.nextDouble());
        int countAfter = r.injCount() + 1;
        Route route = routeCare(r, home, gov, gc);
        r.setInjCount(countAfter);
        // THE THIRD STRIKE: judged on the care they will actually receive.
        if (InjuryMath.thirdStrikeKills(countAfter, route.care(), quality, gc.survivalBonus(), random.nextDouble())) {
            manager.dieNaturally(r, "died of their injuries — the " + ordinal(countAfter) + " wound was one too many");
            return true;
        }
        boolean away = route.town() != null && home != null && !route.town().id.equals(home.id);
        r.setInjSeverity(sev.name());
        r.setInjCare(route.care().name());
        r.setInjCareTown(away && route.town() != null ? route.town().id : "");
        r.setInjStation(route.station() != null ? route.station().projectId() : "");
        r.setInjDays(InjuryMath.recoveryDays(sev, countAfter - 1, route.care(), quality, away));
        chargeFee(r, route, sev, gov, gc, f);
        Town logTown = home != null ? home : route.town();
        if (logTown != null) {
            var entry = manager.phase9().directorIfPresent(logTown.factionId);
            if (entry != null) NpcFactionStore.logActivity(entry, day(), "INJURY", 0,
                    r.name() + " was injured (" + sev.name().toLowerCase() + ", injury #" + countAfter + ") — "
                            + route.care().name().toLowerCase() + " care, " + r.injDays() + " day(s) to recover.", "", "");
        }
        return true;
    }

    private static String ordinal(int n) {
        return switch (n) { case 1 -> "first"; case 2 -> "second"; case 3 -> "third"; default -> n + "th"; };
    }

    // ------------------------------------------------------------ fees (§66.8: real transfers, one rail)

    /**
     * Charge one treatment's fee on the §66.9 payer split. Every coin
     * is a real transfer: patient purse, faction treasury, anarchist
     * mutual aid out of the town pool. A payer who cannot pay does
     * not go into debt — the provider absorbs the shortfall; no debt
     * machinery is invented for a hospital bill.
     */
    private void chargeFee(NpcRecord r, Route route, InjuryMath.Severity sev, String gov,
                           InjuryMath.GovCare gc, FactionsHook.FactionInfo f) {
        if (route.care() == InjuryMath.Care.HOME || route.town() == null) return; // home care is just time — no provider, no fee
        double fee = InjuryMath.feeFor(sev, gc, feeMinor(), feeSerious(), feeGrievous());
        if (fee <= 0) return;
        boolean adherent = f != null && manager.faith().available()
                && !manager.faith().stateFaithOf(f.id()).isBlank()
                && manager.faith().stateFaithOf(f.id()).equals(r.faith());
        double share = InjuryMath.patientShareFor(gc, gov, r.role(),
                route.care() == InjuryMath.Care.TEMPLE ? InjuryMath.Care.TEMPLE : InjuryMath.Care.STATION, adherent);
        double patientDue = Math.round(fee * share * 100.0) / 100.0;
        double treasuryDue = Math.round((fee - patientDue) * 100.0) / 100.0;
        double paid = 0;
        double fromPurse = Math.min(r.purseBalance(), patientDue);
        if (fromPurse > 0) { r.setPurseBalance(r.purseBalance() - fromPurse); paid += fromPurse; }
        double shortfall = patientDue - fromPurse;
        if (shortfall > 0 && gc.mutualAid()) {
            var pool = IndustryData.poolEntry(manager.town().townPools, route.town().id, route.town().factionId, false);
            if (pool != null) paid += IndustryData.poolDraw(pool, shortfall); // the neighbours carry the rest
        }
        if (treasuryDue > 0 && f != null && manager.factions().treasuryWithdraw(f.id(), treasuryDue)) paid += treasuryDue;
        if (paid <= 0) return;
        if (route.care() == InjuryMath.Care.TEMPLE || route.station() == null) {
            // The temple's fee lands in the town pool — the faith's upkeep fund,
            // shared onward by the §52 pool protocol like any town income.
            var pool = IndustryData.poolEntry(manager.town().townPools, route.town().id, route.town().factionId, true);
            IndustryData.poolCredit(pool, paid);
        } else {
            payOperator(route.station(), route.town(), paid);
        }
    }

    /** The one-line injury state for citizen panels — GUI and text print this same line (§66.7 parity). */
    public static String injuryLine(NpcRecord r) {
        if (r.injured()) {
            return "Injured — " + r.injSeverity().toLowerCase() + ", " + r.injDays() + " day(s) left"
                    + " · care: " + r.injCare().toLowerCase().replace('_', ' ')
                    + " · injuries so far: " + r.injCount();
        }
        if (r.injCount() > 0) return "Injuries survived: " + r.injCount() + " (the mark — the third can kill)";
        return "";
    }

    // ------------------------------------------------------------ §69 lodging (1.5.34)

    /** The innkeeper: an ACTIVE, uninjured SHOPKEEPER citizen of the town — the barkeep check, verbatim (§69 L4). */
    public boolean innkeeperStaffed(Town t) { return barkeepStaffed(t); }

    /** A standing hotel in this town (built or designated), open or not — the §63 draw reads standing. */
    public boolean hotelPresent(Town t) {
        return t != null && !stationsOf(t, "HOTEL").isEmpty();
    }

    /**
     * Every lodging house of a town as a §66-sense Station, in registry
     * order (hotels in project order, then B&Bs in unit-registry order —
     * LodgingMath.fillOrder applies the fixed hotel-first fill): HOTEL
     * stations from stationsOf; BNB pseudo-stations from flagged §52
     * units (operator = the unit's owner: CITIZEN householder or PLAYER);
     * and, for a free village, its census lodging (operator VILLAGE —
     * the charge lands in the village purse). A station's beds() is its
     * rooms; staffed() reads as OPEN tonight for lodging purposes.
     */
    public List<Station> lodgingStations(Town t) {
        List<Station> out = new ArrayList<>();
        if (t == null || t.dissolved || !lodgingEnabled()) return out;
        int food = foodUnitsAvailable(t);
        for (Station st : stationsOf(t, "HOTEL")) {
            boolean open = LodgingMath.hotelOpen(true, st.staffed(), food, hotelFoodPerDay());
            out.add(new Station(st.projectId(), "HOTEL", st.operatorType(), st.operatorId(), st.beds(), open));
        }
        for (Map<String, Object> u : PropertyData.unitsOfTown(manager.town().propertyUnits, t.id, t.factionId)) {
            if (!PropertyData.isBnb(u)) continue;
            String ownerType = String.valueOf(u.getOrDefault("ownerType", ""));
            String ownerId = String.valueOf(u.getOrDefault("ownerId", ""));
            boolean open;
            if ("CITIZEN".equals(ownerType)) {
                NpcRecord householder = null;
                try { householder = manager.recordById(ownerId); } catch (RuntimeException ignored) { }
                boolean active = householder != null && householder.state() == NpcState.ACTIVE;
                boolean injured = householder != null && householder.injured();
                boolean away = householder == null || householder.touring();
                open = LodgingMath.bnbOpen(true, true, true, active, injured, away, food, bnbFoodPerDay());
            } else if ("PLAYER".equals(ownerType)) {
                open = LodgingMath.bnbOpen(true, true, false, false, false, false, food, bnbFoodPerDay());
            } else {
                continue; // a TOWN-owned unit can never be flagged (LodgingMath refuses it) — belt and braces
            }
            out.add(new Station(PropertyData.unitId(u), "BNB", ownerType, ownerId, bnbRoomsCfg(), open));
        }
        if (t.village) {
            int spare = t.villageCensus.getOrDefault("lodging", 0);
            if (spare > 0) out.add(new Station("village-lodging", "VILLAGE", "VILLAGE", "", spare, true));
        }
        return out;
    }

    /** The pure-logic houses of a town (fill-order input for LodgingMath). */
    public List<LodgingMath.House> lodgingHouses(Town t) {
        List<LodgingMath.House> out = new ArrayList<>();
        for (Station st : lodgingStations(t)) {
            LodgingMath.Kind kind = "HOTEL".equals(st.kind()) ? LodgingMath.Kind.HOTEL : LodgingMath.Kind.BNB;
            out.add(new LodgingMath.House(kind, st.projectId(), st.beds(), st.staffed()));
        }
        return out;
    }

    /** Rooms held tonight per house id: STAY-phase trips at this destination with a lodging assignment. */
    public java.util.Map<String, Integer> lodgingOccupancy(Town t) {
        java.util.Map<String, Integer> occ = new java.util.HashMap<>();
        if (t == null) return occ;
        for (NpcRecord r : manager.records()) {
            if (!r.lodged() || !"STAY".equals(r.tourPhase()) || !t.id.equals(r.tourDest())) continue;
            occ.merge(r.tourLodgeId(), 1, Integer::sum);
        }
        return occ;
    }

    /**
     * Assign an arriving tourist a lodging house (LodgingMath's fixed
     * fill order). Returns the Station assigned, or null when no open
     * house has a free room — the tourist is then UNLODGED and their
     * trip is byte-identical to shipped §63.
     */
    public Station assignLodging(Town t) {
        LodgingMath.House pick = LodgingMath.assign(lodgingHouses(t), lodgingOccupancy(t));
        if (pick == null) return null;
        for (Station st : lodgingStations(t)) if (st.projectId().equals(pick.id())) return st;
        return null;
    }

    /**
     * The daily lodging stock draw (§69 L4/L5): each OPEN hotel draws
     * its food-per-day from the town food chest; each B&B with guests
     * booked tonight draws its food-per-day. A dry chest draws what
     * exists and the house closes to NEW assignments (the open
     * predicates read the chest live) — guests already holding rooms
     * finish their stay; no new rule is invented for them. Runs inside
     * the day-watermarked healing pass.
     */
    private boolean lodgingStockPass() {
        if (!lodgingEnabled()) return false;
        boolean changed = false;
        for (Town t : manager.town().towns) {
            if (t.dissolved || t.village) continue;
            List<Station> houses = lodgingStations(t);
            if (houses.isEmpty()) continue;
            Map<String, String> store = manager.towns().storeFor(t);
            Inventory inv = BuildEngine.chestInventoryAt(store.getOrDefault("food", ""));
            if (inv == null) continue; // unreadable chest: no draw, no verdict
            var occ = lodgingOccupancy(t);
            for (Station st : houses) {
                int need = "HOTEL".equals(st.kind())
                        ? (st.staffed() ? hotelFoodPerDay() : 0)
                        : (occ.getOrDefault(st.projectId(), 0) > 0 ? bnbFoodPerDay() : 0);
                for (var stack : inv.getContents()) {
                    if (need <= 0) break;
                    if (stack == null || !stack.getType().isEdible()) continue;
                    int take = Math.min(need, stack.getAmount());
                    if (BuildEngine.consume(inv, stack.getType(), take)) need -= take;
                }
                if (need < ("HOTEL".equals(st.kind()) ? hotelFoodPerDay() : bnbFoodPerDay())) changed = true;
            }
        }
        return changed;
    }

    /** The lodging rollup for one town — the same facts on the GUI panel and in chat (Town Needs parity). */
    public NeedsMathLodging lodgingSummary(Town t) {
        List<Station> houses = lodgingStations(t);
        boolean hotelStanding = false; int hotelRooms = 0; String hotelOperator = "";
        int bnbCount = 0, bnbOpen = 0; List<String> keepers = new ArrayList<>();
        int capacity = 0, lodged = 0;
        var occ = lodgingOccupancy(t);
        for (Station st : houses) {
            if ("HOTEL".equals(st.kind())) {
                hotelStanding = true; hotelRooms += st.beds();
                if (hotelOperator.isBlank()) hotelOperator = st.operatorType();
            } else if ("BNB".equals(st.kind())) {
                bnbCount++; if (st.staffed()) bnbOpen++;
                if ("CITIZEN".equals(st.operatorType())) {
                    NpcRecord h = null;
                    try { h = manager.recordById(st.operatorId()); } catch (RuntimeException ignored) { }
                    keepers.add(h != null ? h.name() : "a citizen");
                } else keepers.add("a player");
            }
            if (st.staffed()) capacity += st.beds();
            lodged += occ.getOrDefault(st.projectId(), 0);
        }
        int guestNights = t == null ? 0 : manager.town().townGuestNights.getOrDefault(t.id, 0);
        return new NeedsMathLodging(hotelStanding, hotelRooms, hotelOperator, bnbCount, bnbOpen,
                keepers, capacity, lodged, guestNights);
    }

    /** Alias kept short for the NeedsMath record construction in NpcManager. */
    public record NeedsMathLodging(boolean hotelStanding, int hotelRooms, String hotelOperator,
                                   int bnbCount, int bnbOpen, List<String> bnbKeepers,
                                   int capacity, int lodgedTonight, int guestNights) {}

    // ------------------------------------------------------------ reporting (Town Needs parity)

    /** The healing/leisure rollup for one town — the same facts on the GUI panel and in chat. */
    public com.argutus.npcs.logic.NeedsMath.CareNeed careSummary(Town t) {
        int beds = 0, free = 0;
        boolean staffed = false;
        for (Station st : stationsOf(t, "HOSPITAL")) {
            beds += st.beds();
            free += Math.max(0, st.beds() - st.occupied(manager));
            staffed |= st.staffed();
        }
        int injured = 0;
        for (NpcRecord r : manager.towns().citizensOfTown(t)) if (r.injured()) injured++;
        List<Station> taverns = stationsOf(t, "TAVERN");
        String tavernOperator = "";
        if (!taverns.isEmpty()) tavernOperator = taverns.get(0).operatorType();
        else if (tavernPresent(t)) tavernOperator = "VILLAGE"; // the census tavern keeps itself
        return new com.argutus.npcs.logic.NeedsMath.CareNeed(beds, free, staffed, templeAvailable(t),
                injured, tavernPresent(t), tavernOpen(t), tavernOperator);
    }
}
