package com.argutus.npcs;

import com.argutus.npcs.hook.FactionsHook;
import com.argutus.npcs.hook.NpcEvents;
import com.argutus.npcs.logic.ExplorationMath;
import com.argutus.npcs.logic.LocRef;
import com.argutus.npcs.logic.PopulationTiers;
import com.argutus.npcs.logic.TourismMath;
import com.argutus.npcs.model.NpcKind;
import com.argutus.npcs.model.NpcRecord;
import com.argutus.npcs.model.OwnerType;
import com.argutus.npcs.model.Town;
import com.argutus.npcs.store.IndustryData;
import com.argutus.npcs.store.NpcFactionStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/**
 * Secular tourism runtime (SPEC §63, 1.5.21 — Tyler 2026-11-29 14:20–14:23 EST).
 *
 * The trip SOURCE the §16 money loop never had: pilgrims (Faith §F13)
 * and cure-seekers already travel and spend; §63 sends ordinary
 * citizens out for their own reasons. A trip is day-grained and
 * simulated at the daily cycle, exactly like migration transit and
 * exploration parties (§37's pattern — no force-loaded chunks, no
 * fake walking): the citizen despawns at departure, the phases tick
 * at the daily beat, and they respawn at home on return.
 *
 * Phases: OUT (travel days by distance, ExplorationMath rails) →
 * STAY (one §16-pattern spend per day into the DESTINATION town's
 * §52 pool — a transfer out of the tourist's purse, never a mint;
 * a purse that runs dry ends the stay early) → RETURN (travel days)
 * → home: cooldown, a possible trip-report bark, one gazette line.
 *
 * The pass runs off a dayIndex watermark in TownStore, so it may be
 * invoked from the daily cycle AND every Director decisions pass
 * (§59) yet acts exactly once per day.
 */
public final class TourismManager {
    private final NpcManager manager;
    private final Random random = new Random();

    public TourismManager(NpcManager manager) { this.manager = manager; }

    private org.bukkit.configuration.file.FileConfiguration cfg() { return manager.plugin().getConfig(); }
    public boolean enabled() { return cfg().getBoolean("tourism.enabled", true); }
    private double minPurse() { return cfg().getDouble("tourism.min-purse", 40); }
    private double dailyChance() { return cfg().getDouble("tourism.daily-chance", 0.05); }
    private int cooldownDays() { return Math.max(0, cfg().getInt("tourism.cooldown-days", 14)); }
    private int stayMin() { return Math.max(1, cfg().getInt("tourism.stay-days-min", 1)); }
    private int stayMax() { return Math.max(stayMin(), cfg().getInt("tourism.stay-days-max", 2)); }
    private double spendCap() { return cfg().getDouble("tourism.daily-spend-cap", 15); }
    private double spendFraction() { return cfg().getDouble("tourism.spend-fraction-of-purse", 0.25); }
    private double barkChance() { return cfg().getDouble("tourism.bark-chance", 0.4); }
    private int reportDays() { return Math.max(1, cfg().getInt("tourism.report-days", 3)); }
    private int gazetteCap() { return Math.max(0, cfg().getInt("tourism.gazette-max-per-day", 3)); }

    private long day() { return manager.town().dayIndex; }

    /** Lifetime tourist arrivals at a town — the destination's visible draw (§63 visibility). */
    public int visitorCount(Town t) {
        if (t == null) return 0;
        return manager.town().townVisitors.getOrDefault(t.id, 0);
    }

    /** The daily tourism pass: progression first (trips already out), then new departures. */
    public void dailyTourism() {
        if (!enabled() || !manager.factions().available()) return;
        var store = manager.town();
        if (store.lastTourismDay == day()) return; // watermark: once per dayIndex, whichever surface calls first
        store.lastTourismDay = day();
        boolean changed = progressTrips();
        changed |= generateTrips();
        if (changed) manager.save();
    }

    // ------------------------------------------------------------ progression

    private boolean progressTrips() {
        boolean changed = false;
        for (NpcRecord r : new ArrayList<>(manager.records())) {
            if (!r.touring()) continue;
            // A tourist who died or quit mid-trip leaves no story behind.
            if (r.state() == com.argutus.npcs.model.NpcState.DEAD || r.state() == com.argutus.npcs.model.NpcState.QUIT) {
                clearTrip(r); changed = true; continue;
            }
            switch (r.tourPhase()) {
                case "OUT" -> { if (day() >= r.tourPhaseDay()) { arriveAtDestination(r); changed = true; } }
                case "STAY" -> { stayDay(r); changed = true; }
                case "RETURN" -> { if (day() >= r.tourPhaseDay()) { arriveHome(r); changed = true; } }
                default -> { clearTrip(r); changed = true; }
            }
        }
        return changed;
    }

    private void arriveAtDestination(NpcRecord r) {
        r.setTourPhase("STAY");
        r.setTourPhaseDay(day() + r.tourStayDays());
        manager.town().townVisitors.merge(r.tourDest(), 1, Integer::sum);
        // §69 (1.5.34, L1): the lodging assignment is made HERE, at arrival —
        // the one seam §69 cuts into §63. A house with a free room tonight
        // (fixed fill order: hotel first, then B&Bs) is assigned and HELD
        // for the whole stay, and a lodged tourist gains the lodging stay
        // bonus (+1 night by default), judged at arrival and nowhere else —
        // the phase day is recomputed here. No free room = unlodged = the
        // trip stays byte-identical to shipped §63.
        Town dest = manager.towns().townById(r.tourDest());
        if (dest != null && manager.healing().lodgingEnabled()) {
            var house = manager.healing().assignLodging(dest);
            if (house != null) {
                r.setTourLodgeKind(house.kind());
                r.setTourLodgeId(house.projectId());
                r.setTourStayDays(com.argutus.npcs.logic.LodgingMath.lodgedStayDays(r.tourStayDays(),
                        cfg().getInt("lodging.stay-bonus-days", com.argutus.npcs.logic.LodgingMath.STAY_BONUS_DAYS), true));
                r.setTourPhaseDay(day() + r.tourStayDays());
            }
        }
    }

    /** One stay day: spend through the §16 pattern into the destination town's §52 pool. */
    private void stayDay(NpcRecord r) {
        if (day() >= r.tourPhaseDay()) { beginReturn(r); return; }
        Town dest = manager.towns().townById(r.tourDest());
        // §66.10 (1.5.24): in a tavern town the day's cap rises — the tavern is
        // where the money changes hands. The purse they carry still bounds it.
        double cap = com.argutus.npcs.logic.TavernMath.spendCap(spendCap(),
                cfg().getDouble("tavern.tourist-spend-cap-mult", 1.5),
                dest != null && manager.healing().tavernOpen(dest));
        double spend = TourismMath.dailySpend(r.purseBalance(), cap, spendFraction());
        if (spend <= 0) { beginReturn(r); return; } // purse ran dry — the stay ends early, they head home
        // §69 (1.5.34, L1): the lodging CARVE-OUT. The planned spend above is
        // computed exactly as shipped §63 (the tavern cap multiplier first;
        // lodging adds NO cap change). A lodged tourist's nightly rate is
        // carved out of that plan — never added on top — and paid to the
        // assigned house's operator on the §66 rail; the REMAINDER follows
        // today's routing untouched. The purse is debited once, below, for
        // the same total as today. If the operator cannot be paid (a PLAYER
        // operator while Vault has no live economy) the charge is not taken:
        // the guest lodges free that night and the full plan routes as usual.
        double charge = 0;
        if (dest != null && r.lodged()) {
            var houses = manager.healing().lodgingStations(dest);
            com.argutus.npcs.HealingManager.Station house = null;
            for (var st : houses) if (st.projectId().equals(r.tourLodgeId())) { house = st; break; }
            double rate = "HOTEL".equals(r.tourLodgeKind())
                    ? manager.healing().hotelRate() : manager.healing().bnbRate();
            double carved = com.argutus.npcs.logic.LodgingMath.charge(rate, spend);
            if (carved > 0 && house != null && manager.healing().payStationOperator(house, dest, carved)) {
                charge = carved;
                manager.town().townGuestNights.merge(dest.id, 1, Integer::sum);
                if ("BNB".equals(r.tourLodgeKind())) {
                    var unit = com.argutus.npcs.store.PropertyData.findUnit(manager.town().propertyUnits, r.tourLodgeId());
                    if (unit != null) com.argutus.npcs.store.PropertyData.addBnbGuestNight(unit);
                }
            }
        }
        double remainder = com.argutus.npcs.logic.LodgingMath.remainder(spend, charge);
        r.setPurseBalance(Math.max(0, r.purseBalance() - spend));
        r.setTourSpent(r.tourSpent() + spend);
        if (remainder > 0 && dest != null && manager.healing().tavernTillSpend(dest, remainder)) {
            // §66.10: the tavern took the coin (operator's till / village purse /
            // town pool for a census house) — the generic pool credit below is skipped.
        } else if (remainder > 0 && dest != null && dest.village) {
            // §64: a free village has no faction pool — the coin lands in the village purse.
            dest.villagePurse = Math.round((dest.villagePurse + remainder) * 100.0) / 100.0;
        } else if (remainder > 0 && dest != null) {
            var pool = IndustryData.poolEntry(manager.town().townPools, dest.id, dest.factionId, true);
            IndustryData.poolCredit(pool, remainder);
        } else if (remainder <= 0) {
            // §69: the whole plan was the night's lodging charge — nothing remains to route.
        } else {
            // The destination dissolved mid-stay: the coin still lands in its faction's
            // treasury (the §16 goods-channel fallback) rather than vanishing.
            try { manager.factions().treasuryDeposit(UUID.fromString(r.tourDestFaction()), spend); }
            catch (IllegalArgumentException ignored) { }
        }
    }

    private void beginReturn(NpcRecord r) {
        r.setTourPhase("RETURN");
        r.setTourPhaseDay(day() + Math.max(1, r.tourTravelDays()));
    }

    private void arriveHome(NpcRecord r) {
        Town home = homeTownOf(r);
        String homeName = home != null ? home.name : "home";
        var homeFaction = r.ownerType() == OwnerType.FACTION ? manager.factions().byId(safeUuid(r.ownerId())) : null;
        String factionName = homeFaction != null ? homeFaction.name() : "";
        TourismMath.Draw draw = parseDraw(r.tourDraw());
        int stayedDays = Math.max(1, r.tourStayDays());
        TourismMath.SpendBand band = TourismMath.spendBand(r.tourSpent(), stayedDays, spendCap());
        // §68 (1.5.34): a seat headline speaks the destination's DERIVED seat
        // name, resolved at render like every seat surface (S7) — a tourist
        // talks about "the Governor's Residence", never "the ruler's seat".
        String drawNoun = draw == null ? "the sights" : draw.noun();
        if (draw == TourismMath.Draw.SEAT) {
            Town dest = manager.towns().townById(r.tourDest());
            if (dest != null) {
                var df = manager.factions().byId(safeUuid(dest.factionId));
                if (df != null) drawNoun = com.argutus.npcs.logic.SeatNames.seatName(df.governmentId());
            }
        }
        // The report (Tyler 14:22): sometimes, on return, they talk about the trip.
        if (TourismMath.rollSucceeds(random.nextDouble(), barkChance())) {
            r.setTourReport(TourismMath.verdictLine(r.tourDestName(), drawNoun, band, stayedDays,
                    TourismMath.roadTrouble(r.tourTravelDays()), random.nextInt(3)));
            r.setTourReportUntil(day() + reportDays());
        }
        // One gazette line per trip at faction scope, capped per day against spam.
        var store = manager.town();
        if (store.tourismLinesDay != day()) { store.tourismLinesDay = day(); store.tourismLinesToday = 0; }
        if (store.tourismLinesToday < gazetteCap()) {
            store.tourismLinesToday++;
            NpcEvents.emit(manager.plugin(), "tourism", r.name(), "-",
                    TourismMath.gazetteLine(r.name(), homeName, factionName, r.tourDestName(), drawNoun, band, stayedDays));
        }
        if (home != null) {
            var entry = manager.towns().directorFor(home);
            if (entry != null) NpcFactionStore.logActivity(entry, day(), "TOURISM", 0,
                    r.name() + " returned from " + r.tourDestName() + " (spent " + (long) r.tourSpent() + ").", "", "");
        }
        clearTrip(r);
        r.setTourCooldownUntil(day() + cooldownDays());
        manager.spawn(r); // back on home ground
    }

    private void clearTrip(NpcRecord r) {
        r.setTourDest(""); r.setTourDestName(""); r.setTourDestFaction(""); r.setTourPhase("");
        r.setTourPhaseDay(-1); r.setTourTravelDays(0); r.setTourStayDays(0); r.setTourSpent(0); r.setTourDraw("");
        r.setTourLodgeKind(""); r.setTourLodgeId(""); // §69: the room is released with the trip
    }

    // ------------------------------------------------------------ generation

    private boolean generateTrips() {
        boolean changed = false;
        for (NpcRecord r : new ArrayList<>(manager.records())) {
            if (r.kind() != NpcKind.CITIZEN || r.ownerType() != OwnerType.FACTION) continue;
            Town home = homeTownOf(r);
            if (home == null || home.dissolved) continue;
            var f = manager.factions().byId(safeUuid(r.ownerId()));
            if (f == null) continue;
            // Standing exclusions the math can't see: planted agents don't vacation,
            // ambassadors hold their post, and the town's NPC mayor stays and governs
            // (the exploration-party precedent).
            if (r.isAgent() || !r.ambassadorTo().isBlank()) continue;
            if (r.injured()) continue; // §66 (1.5.24): the injured heal at home — no road trips from a sickbed
            if ("NPC".equals(home.mayorKind) && home.mayorId.equals(r.id().toString())) continue;
            boolean crisis = factionInCrisis(f.id());
            if (!TourismMath.citizenEligible(r.purseBalance(), minPurse(), r.state().name(),
                    manager.isChild(r), r.state() == com.argutus.npcs.model.NpcState.PRISONER,
                    crisis, r.touring(), day(), r.tourCooldownUntil())) continue;
            if (!TourismMath.rollSucceeds(random.nextDouble(), dailyChance())) continue;
            var dests = destinationFacts(home, f);
            TourismMath.DestFacts pick = TourismMath.pickDestination(dests, random.nextDouble());
            if (pick == null) continue;
            Town dest = manager.towns().townById(pick.townId());
            if (dest == null) continue;
            double distance = LocRef.distance(home.centerRef, dest.centerRef);
            if (distance >= Double.MAX_VALUE / 2) continue; // different worlds / unknown ground — no honest road
            int travelDays = ExplorationMath.travelDays(distance,
                    cfg().getDouble("towns.exploration.blocks-per-day", 100));
            r.setTourDest(dest.id);
            r.setTourDestName(dest.name);
            r.setTourDestFaction(dest.factionId);
            r.setTourDraw(pick.headlineDraw() == null ? "" : pick.headlineDraw().name());
            r.setTourTravelDays(travelDays);
            // §66.10 (1.5.24): a tavern at the destination buys a longer stay —
            // the lodging is half the trip. The purse still ends it early.
            r.setTourStayDays(com.argutus.npcs.logic.TavernMath.stayDays(
                    TourismMath.stayDays(random.nextDouble(), stayMin(), stayMax()),
                    cfg().getInt("tavern.tourist-stay-bonus-days", 1),
                    manager.healing().tavernOpen(dest)));
            r.setTourSpent(0);
            r.setTourPhase("OUT");
            r.setTourPhaseDay(day() + travelDays);
            manager.despawn(r); // the road takes them — they are simply gone until they return
            var entry = manager.towns().directorFor(home);
            if (entry != null) NpcFactionStore.logActivity(entry, day(), "TOURISM", 0,
                    r.name() + " set out for " + dest.name + " (" + r.tourTravelDays() + " day(s) on the road).", "", "");
            changed = true;
        }
        return changed;
    }

    // ------------------------------------------------------------ facts

    /** The citizen's home town (blank townId reads as the capital, §36). */
    public Town homeTownOf(NpcRecord r) {
        if (r.ownerType() != OwnerType.FACTION) return null;
        UUID fid = safeUuid(r.ownerId());
        if (fid == null) return null;
        String tid = TownManager.effectiveTownId(r);
        if (tid == null || tid.isBlank() || tid.equals(fid.toString())) return manager.towns().capitalOf(fid);
        Town t = manager.towns().townById(tid);
        return t != null ? t : manager.towns().capitalOf(fid);
    }

    /** War with anyone, or an active plague at home — either keeps a faction's people home and its towns unvisited. */
    public boolean factionInCrisis(UUID factionId) {
        if (factionId == null) return false;
        for (FactionsHook.FactionInfo other : manager.factions().allFactions()) {
            if (other.id().equals(factionId)) continue;
            if (manager.factions().atWarBetween(factionId, other.id())) return true;
        }
        var plague = manager.town().plague.get(factionId.toString());
        return plague != null && Boolean.TRUE.equals(plague.get("active"));
    }

    private List<TourismMath.DestFacts> destinationFacts(Town home, FactionsHook.FactionInfo homeFaction) {
        List<TourismMath.DestFacts> out = new ArrayList<>();
        for (FactionsHook.FactionInfo f : manager.factions().allFactions()) {
            boolean atWar = !f.id().equals(homeFaction.id()) && manager.factions().atWarBetween(homeFaction.id(), f.id());
            boolean crisis = factionInCrisis(f.id());
            for (Town t : manager.towns().townsOf(f.id())) {
                if (t.dissolved || t.centerRef == null || t.centerRef.isBlank()) continue;
                boolean great = hasGreatProject(t, f);
                boolean holy = manager.build().completedCountForTown(t.id, "TEMPLE") > 0 || hasCathedral(t, f);
                boolean market = manager.build().completedCountForTown(t.id, "MARKET_HALL") > 0
                        || manager.build().completedCountForTown(t.id, "MARKET_STALL") > 0;
                boolean city = manager.towns().townTier(t) == PopulationTiers.Tier.CITY;
                // §64: a village-origin town with a held church or a standing
                // library/cartographer's offers the minor village-sights draw.
                boolean villageDraw = t.villageOrigin && (!t.churchFaith.isBlank()
                        || t.villageCensus.getOrDefault("library", 0) > 0
                        || t.villageCensus.getOrDefault("cartographer", 0) > 0);
                // §66.10 (1.5.24): a standing tavern is a draw in its own right.
                boolean tavern = manager.healing().tavernPresent(t);
                // §68 (1.5.34, S6.1): a completed ruler's seat draws at weight 2,
                // spoken of by its derived name under the town's government.
                // A designated seat carries no town stamp — it reads as the
                // capital's, the same scope rule SeatMath.seatStanding uses.
                boolean seat = manager.build().completedCountForTown(t.id, "RULERS_SEAT") > 0;
                if (!seat && t.capital) {
                    for (var pr : manager.town().projects) {
                        Object stamped = pr.get("town-id");
                        if ("RULERS_SEAT".equals(String.valueOf(pr.getOrDefault("template", "")))
                                && "COMPLETE".equals(String.valueOf(pr.getOrDefault("state", "")))
                                && f.id().toString().equals(String.valueOf(pr.getOrDefault("faction-id", "")))
                                && (stamped == null || String.valueOf(stamped).isBlank())) { seat = true; break; }
                    }
                }
                // §69 (1.5.34, L6): a standing HOTEL draws at weight 2 — the
                // draw reads standing, exactly as the tavern draw reads present.
                boolean hotel = manager.healing().hotelPresent(t);
                out.add(new TourismMath.DestFacts(t.id, t.id.equals(home.id), atWar, crisis,
                        t.capital, great, holy, false, market, city, villageDraw, tavern,
                        seat, seat ? com.argutus.npcs.logic.SeatNames.seatName(f.governmentId()) : "", hotel));
            }
        }
        // §64: FREE villages are destinations in their own right — a held
        // church, a library or a cartographer's house is worth the walk
        // (village scale: the VILLAGE_SIGHT draw only). A village under
        // seizure unrest is no place to holiday.
        for (Town t : manager.villages().freeVillages()) {
            if (t.centerRef == null || t.centerRef.isBlank()) continue;
            boolean draw = !t.churchFaith.isBlank()
                    || t.villageCensus.getOrDefault("library", 0) > 0
                    || t.villageCensus.getOrDefault("cartographer", 0) > 0;
            // §66.10 (1.5.24): a free village's census tavern draws — and earns its purse the same way.
            boolean tavern = t.villageCensus.getOrDefault("tavern", 0) > 0;
            out.add(new TourismMath.DestFacts(t.id, t.id.equals(home.id), false,
                    manager.villages().unrestActive(t),
                    false, false, false, false, false, false, draw, tavern));
        }
        return out;
    }

    /** A completed §30 Great Project (GREAT_WORK or CATHEDRAL) anchored in this town of its host faction. */
    private boolean hasGreatProject(Town t, FactionsHook.FactionInfo f) {
        return anchoredComplete(t, f, "GREAT_WORK") || anchoredComplete(t, f, "CATHEDRAL");
    }

    private boolean hasCathedral(Town t, FactionsHook.FactionInfo f) { return anchoredComplete(t, f, "CATHEDRAL"); }

    /**
     * §30 projects are faction-level records; a project belongs to the
     * town of its host faction whose center is NEAREST its anchor.
     */
    private boolean anchoredComplete(Town t, FactionsHook.FactionInfo f, String type) {
        for (var p : manager.projects().projects.values()) {
            if (!"COMPLETE".equals(p.state) || !type.equals(p.type)) continue;
            if (!f.id().toString().equals(p.hostFaction)) continue;
            Town nearest = null; double best = Double.MAX_VALUE;
            for (Town cand : manager.towns().townsOf(f.id())) {
                if (cand.dissolved || cand.centerRef == null || cand.centerRef.isBlank()) continue;
                double d = LocRef.distance(cand.centerRef, p.anchorRef);
                if (d < best) { best = d; nearest = cand; }
            }
            if (nearest != null && nearest.id.equals(t.id)) return true;
        }
        return false;
    }

    private TourismMath.Draw parseDraw(String s) {
        if (s == null || s.isBlank()) return null;
        try { return TourismMath.Draw.valueOf(s); } catch (IllegalArgumentException e) { return null; }
    }

    private UUID safeUuid(String s) {
        if (s == null || s.isBlank()) return null;
        try { return UUID.fromString(s); } catch (IllegalArgumentException e) { return null; }
    }
}
