package com.argutus.npcs.store;

import com.argutus.npcs.model.Town;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * YAML persistence for everything that is not an NpcRecord: designated
 * stores (material/food chests) per owner, build plots, active/finished
 * build projects, roads, NPC-company bookkeeping, abstract company
 * storage counts, and the daily-processing watermark. Data lives in
 * town.yml next to npcs.yml. All structures are plain maps/lists so the
 * manager can keep them typed in memory and flush wholesale.
 */
public final class TownStore {
    private final File file;
    public final Map<String, Map<String, String>> stores = new LinkedHashMap<>();      // ownerKey -> {material, food, plot, cancelMode}
    public final List<Map<String, Object>> projects = new ArrayList<>();              // build projects (active + recent)
    // §52 (1.5.15): player property books — home units, project escrows, investor positions (PropertyData shapes).
    public final List<Map<String, Object>> propertyUnits = new ArrayList<>();
    public final List<Map<String, Object>> propertyEscrows = new ArrayList<>();
    public final List<Map<String, Object>> propertyPositions = new ArrayList<>();
    // §56/§57 (1.5.18): industry & union books — stock ledgers, per-day revenue, union locals, server-wide market day state (IndustryData shapes).
    public final List<Map<String, Object>> industryStock = new ArrayList<>();
    public final List<Map<String, Object>> industryRevenue = new ArrayList<>();
    public final List<Map<String, Object>> unionLocals = new ArrayList<>();
    public final List<Map<String, Object>> marketDay = new ArrayList<>();
    public final List<Map<String, Object>> townPools = new ArrayList<>(); // §58: per-town §52 asset-pool accounts (requisition compensation)
    public final List<Map<String, Object>> roads = new ArrayList<>();                 // road segments
    public final Map<String, Map<String, Object>> npcCompanies = new LinkedHashMap<>(); // companyId -> bookkeeping
    public final Map<String, Map<String, Object>> playerCompanyDirectors = new LinkedHashMap<>(); // §78 (1.5.38): companyId -> {company-id, enabled} — the player-company Director opt-in books (per-server: NPC employees are per-server records)
    // §89 (1.5.51): company influence books — companyId -> {company-id, opt-in, target, contributed, last-spend, seizure-risk, scandals, coup-opt-in}
    public final Map<String, Map<String, Object>> companyInfluence = new LinkedHashMap<>();
    public final List<Map<String, Object>> bribes = new ArrayList<>(); // §89.9: {id, company-id, company, ceo, official-id, official, favour, amount, state, day, faction-id}
    public final Map<String, Map<String, Object>> republicPolicy = new LinkedHashMap<>(); // §89.8: factionId -> {faction-id, barred, last-ballot-day, last-referendum-day}
    public final List<Map<String, Object>> nonprofits = new ArrayList<>(); // §89.11/12: {id, name, mission, kind, faction-id, director-id, director-name, treasury, mission-total, overhead-total, state, founded-day, scandals, temple-id?, religion-id?}
    public final Map<String, Map<String, Object>> govToolState = new LinkedHashMap<>(); // §89.7: factionId -> {faction-id, last-act-day, banned-lobbying, capped, subsidized, legitimacy-movers}
    // §90 (1.5.53): institutions wave 1 — press outlets + political parties (design §13/§15).
    public final List<Map<String, Object>> pressOutlets = new ArrayList<>(); // {id,name,kind,faction-id,owner-id,owner-name,editor-id,editor-name,editor-trait,reach,credibility,treasury,state,censored,buried,founded-day}
    public final List<Map<String, Object>> politicalParties = new ArrayList<>(); // {id,name,faction-id,platform-gov,leader-id,leader-name,leader-trait,treasury,membership,state,founded-day,candidate,donations,scandals}
    // §91 (1.5.54): institutions wave 2 — courts (§16), insurance mutuals (§17), universities (§18).
    public final List<Map<String, Object>> courtJudges = new ArrayList<>(); // {id,faction-id,judge-id,judge-name,judge-trait,court-kind,credibility,cases-heard,state}
    public final List<Map<String, Object>> courtCases = new ArrayList<>(); // {id,faction-id,kind,defendant-id,defendant-name,company-id,company,plaintiff,evidence,state,verdict,fine,filed-day,heard-day,precedent-until,appeals,source}
    public final List<Map<String, Object>> insuranceMutuals = new ArrayList<>(); // {id,name,kind,faction-id,director-id,director-name,director-trait,treasury,staff,staff-wages-total,claims-paid,claims-total,premiums-total,overhead-total,mission-total,state,scandals,founded-day}
    public final List<Map<String, Object>> insurancePolicies = new ArrayList<>(); // {id,mutual-id,faction-id,holder-id,holder-name,holder-kind,premium,coverage,state,paid-total,claims}
    public final List<Map<String, Object>> universities = new ArrayList<>(); // {id,name,kind,faction-id,rector-id,rector-name,rector-trait,faculty,students,treasury,leaning-gov,research,unrest,state,founded-day,donors,faculty-quality}
    // §92 (1.5.55): institutions wave 3 — shareholders (§19), tariffs (§20), whistleblowers (§21).
    public final List<Map<String, Object>> shareholderVotes = new ArrayList<>(); // {id,company-id,company,kind,proposer-id,proposer-name,proposer-key,target,target-name,state,opened-day,closes-day,votes,result}
    public final Map<String, Map<String, Object>> tariffPolicies = new LinkedHashMap<>(); // factionId -> {faction-id,rate,ally-rate,embargo-industries,embargo-factions,exemptions,revenue-total,last-change-day,ballot-day,inspector-id,inspector-name,inspector-trait,smuggling-caught,smuggling-evaded}
    public final List<Map<String, Object>> whistleblowers = new ArrayList<>(); // {id,faction-id,citizen-id,name,kind,culprit-id,culprit-name,company-id,company,evidence,false-flag,state,created-day,price,source,amount}
    public final Map<String, Map<String, Integer>> companyStorage = new LinkedHashMap<>(); // companyId -> item -> count
    public final Map<String, Map<String, Object>> atrocity = new LinkedHashMap<>();   // playerUuid -> {infamy, lastDecay, outlawUntil, debt, debtOwnerType, debtOwnerId, killLog}
    public final List<String> grievances = new ArrayList<>();                          // "victimFactionId|killerFactionId|epochMillis"
    public final Map<String, Double> bounties = new LinkedHashMap<>();                 // outlawUuid -> funded bounty pool (seized debt only)
    public final Map<String, Integer> dread = new LinkedHashMap<>();                   // ownerKey -> Dread stacks (fear tactics, own-kills)
    public final List<Map<String, Object>> memorials = new ArrayList<>();              // death records incl. purse waterfall distribution
    public final Map<String, Map<String, Object>> migrations = new LinkedHashMap<>();  // npcId -> {arrival, dest-faction, last-migration}
    public final List<String> departures = new ArrayList<>();                          // "factionId|npc|destName|reasons|date" recent departure log
    public final List<String> events = new ArrayList<>();                              // gazette event log: "epochMillis|type|npc|actor|detail" (capped)
    public String lastDailyDate = "";
    public String lastDecisionsDate = ""; // §46 (1.5.11): watermark for the 16:00 decisions-only Director pass
    public long lastTourismDay = -1; // §63 (1.5.21): dayIndex the tourism pass last ran for (watermark — daily cycle + decisions passes share it, the pass acts once per day)
    public long lastHealingDay = -1; // §66 (1.5.24): dayIndex the injury/healing pass last ran for (same watermark discipline as tourism)
    public long lastVillageDay = -1; // §64 (1.5.22): dayIndex the village pass last ran for (same watermark discipline as tourism)
    public final Map<String, Integer> townVisitors = new LinkedHashMap<>(); // §63: townId -> lifetime tourist arrivals (the destination's visible draw)
    public final Map<String, Integer> townGuestNights = new LinkedHashMap<>(); // §69: townId -> lifetime LODGED guest-nights (beside townVisitors, §69 readout)
    public long tourismLinesDay = -1; // §63: dayIndex tourismLinesToday belongs to (gazette anti-spam cap)
    public int tourismLinesToday = 0;
    public String decisionSlotsDate = ""; // §55 (1.5.17): the Detroit date decisionSlotsFired belongs to (rolled by the scheduler tick)
    public final List<Integer> decisionSlotsFired = new ArrayList<>(); // §55: decisions-only slot hours already fired on decisionSlotsDate — the per-slot once-a-day guard
    public String lastWeeklyTaxDate = "";
    // v1.1 (SPEC SS28): routes/ships/prisoners/requests/plague/caravans/crime + the global day counter.
    public final List<Map<String, Object>> routes = new ArrayList<>();                 // transport routes (all modes)
    public final List<Map<String, Object>> ships = new ArrayList<>();                  // commissioned ship assets
    public final Map<String, Map<String, Object>> prisoners = new LinkedHashMap<>();   // npcId -> {holder, origin, capturedAt, jailDays, domestic}
    public final List<Map<String, Object>> citizenRequests = new ArrayList<>();        // citizen wants, escrow held from purses
    public final List<Map<String, Object>> shadowBoard = new ArrayList<>();            // black-market entries (no escrow protection)
    public final Map<String, Map<String, Object>> plague = new LinkedHashMap<>();      // factionId -> {active, sinceDay, quarantined, carePriority}
    public final List<Map<String, Object>> caravans = new ArrayList<>();               // in-transit caravans
    public final List<Map<String, Object>> infRequests = new ArrayList<>();            // infrastructure requests (SPEC 24.8)
    public final List<String> crimeLog = new ArrayList<>();                            // "date|factionId|text" capped
    public final Map<String, String> warPolicy = new LinkedHashMap<>();                // factionId -> KILL|CAPTURE
    public final Map<String, String> heirs = new LinkedHashMap<>();                     // playerUuid -> designated heir npcId (marriage system)
    public final Map<String, String> playerMarriages = new LinkedHashMap<>();         // playerUuid -> spouse playerUuid (player-player marriage)
    public final Map<String, String> householdFactions = new LinkedHashMap<>();       // playerUuid -> household factionId (children's citizenship)
    public final Map<String, String> pendingProposals = new LinkedHashMap<>();        // targetPlayerUuid -> proposerPlayerUuid
    public final Map<String, String> marriageTransfers = new LinkedHashMap<>();       // npcId -> requesting playerUuid (foreign-spouse faction switch awaiting leader permission)
    public final Map<String, String> fosterRequests = new LinkedHashMap<>();          // npcId -> hostFactionId (fosterage awaiting host leader acceptance)
    public final Map<String, Map<String, Object>> lines = new LinkedHashMap<>();      // lineId -> the LINE (bloodline record: founder, house, generation, prestige, grievances)
    public final Map<String, Map<String, Object>> npcFlags = new LinkedHashMap<>();    // factionKey -> {faction, enabled, lastToggleDay, windDownUntil, departed} (per-faction NPC toggle)
    public long dayIndex = 0;                                                          // increments once per daily processing
    // §36 (1.5.0): multiple towns per faction + exploration parties in flight.
    public final List<Town> towns = new ArrayList<>();                                 // every faction's towns (capital id == faction id)
    public final List<Map<String, Object>> parties = new ArrayList<>();              // exploration parties: {id, faction, from-town, site, name, members, guards, depart-day, arrive-day, founder}

    /** Non-dissolved towns of a faction, capital first (insertion order is founding order). */
    public List<Town> townsOf(String factionId) {
        List<Town> out = new ArrayList<>();
        for (Town t : towns) if (t.factionId.equals(factionId) && !t.dissolved) out.add(t);
        out.sort((a, b) -> Boolean.compare(b.capital, a.capital));
        return out;
    }
    public Town townById(String townId) {
        if (townId == null) return null;
        for (Town t : towns) if (t.id.equals(townId)) return t;
        return null;
    }
    /** The faction's capital town record, or null when not yet synthesised (migration creates it). */
    public Town capitalOf(String factionId) {
        for (Town t : towns) if (t.factionId.equals(factionId) && t.capital && !t.dissolved) return t;
        return null;
    }

    public TownStore(File dataFolder) { this.file = new File(dataFolder, "town.yml"); }

    public void load() {
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        lastDailyDate = y.getString("last-daily-date", "");
        lastDecisionsDate = y.getString("last-decisions-date", "");
        decisionSlotsDate = y.getString("decision-slots-date", "");
        decisionSlotsFired.addAll(y.getIntegerList("decision-slots-fired"));
        lastWeeklyTaxDate = y.getString("last-weekly-tax-date", "");
        lastTourismDay = y.getLong("last-tourism-day", -1);
        lastHealingDay = y.getLong("last-healing-day", -1);
        lastVillageDay = y.getLong("last-village-day", -1);
        tourismLinesDay = y.getLong("tourism-lines-day", -1);
        tourismLinesToday = y.getInt("tourism-lines-today", 0);
        var vsec = y.getConfigurationSection("town-visitors");
        if (vsec != null) for (String k : vsec.getKeys(false)) townVisitors.put(k, vsec.getInt(k));
        var gsec = y.getConfigurationSection("town-guest-nights");
        if (gsec != null) for (String k : gsec.getKeys(false)) townGuestNights.put(k, gsec.getInt(k));
        dayIndex = y.getLong("day-index", 0);
        for (Map<?, ?> m : y.getMapList("routes")) routes.add(cast(m));
        for (Map<?, ?> m : y.getMapList("ships")) ships.add(cast(m));
        for (Map<?, ?> m : y.getMapList("prisoners")) { Map<String, Object> pm = cast(m); prisoners.put(String.valueOf(pm.get("npc")), pm); }
        for (Map<?, ?> m : y.getMapList("citizen-requests")) citizenRequests.add(cast(m));
        for (Map<?, ?> m : y.getMapList("shadow-board")) shadowBoard.add(cast(m));
        for (Map<?, ?> m : y.getMapList("plague")) { Map<String, Object> pm = cast(m); plague.put(String.valueOf(pm.get("faction")), pm); }
        for (Map<?, ?> m : y.getMapList("caravans")) caravans.add(cast(m));
        for (Map<?, ?> m : y.getMapList("inf-requests")) infRequests.add(cast(m));
        crimeLog.addAll(y.getStringList("crime-log"));
        for (Map<?, ?> m : y.getMapList("npc-flags")) { Map<String, Object> pm = cast(m); npcFlags.put(String.valueOf(pm.get("faction")), pm); }
        var hs = y.getConfigurationSection("heirs");
        if (hs != null) for (String k : hs.getKeys(false)) heirs.put(k, hs.getString(k, ""));
        var pm = y.getConfigurationSection("playerMarriages");
        if (pm != null) for (String k : pm.getKeys(false)) playerMarriages.put(k, pm.getString(k, ""));
        var hf = y.getConfigurationSection("householdFactions");
        if (hf != null) for (String k : hf.getKeys(false)) householdFactions.put(k, hf.getString(k, ""));
        var pp = y.getConfigurationSection("pendingProposals");
        if (pp != null) for (String k : pp.getKeys(false)) pendingProposals.put(k, pp.getString(k, ""));
        var mt = y.getConfigurationSection("marriageTransfers");
        if (mt != null) for (String k : mt.getKeys(false)) marriageTransfers.put(k, mt.getString(k, ""));
        var fr = y.getConfigurationSection("fosterRequests");
        if (fr != null) for (String k : fr.getKeys(false)) fosterRequests.put(k, fr.getString(k, ""));
        var ls = y.getConfigurationSection("lines");
        if (ls != null) for (String k : ls.getKeys(false)) { Map<String, Object> lm = new LinkedHashMap<>(); var sub = ls.getConfigurationSection(k); if (sub != null) for (String f : sub.getKeys(false)) lm.put(f, sub.get(f)); lines.put(k, lm); }
        var wp = y.getConfigurationSection("war-policy");
        if (wp != null) for (String k : wp.getKeys(false)) warPolicy.put(k, wp.getString(k, "KILL"));
        for (Map<?, ?> m : y.getMapList("stores")) {
            Map<String, String> s = new LinkedHashMap<>();
            m.forEach((k, v) -> s.put(String.valueOf(k), String.valueOf(v)));
            stores.put(s.getOrDefault("owner", ""), s);
        }
        for (Map<?, ?> m : y.getMapList("projects")) projects.add(cast(m));
        for (Map<?, ?> m : y.getMapList("property-units")) propertyUnits.add(cast(m));
        for (Map<?, ?> m : y.getMapList("property-escrows")) propertyEscrows.add(cast(m));
        for (Map<?, ?> m : y.getMapList("property-positions")) propertyPositions.add(cast(m));
        for (Map<?, ?> m : y.getMapList("industry-stock")) industryStock.add(cast(m));
        for (Map<?, ?> m : y.getMapList("industry-revenue")) industryRevenue.add(cast(m));
        for (Map<?, ?> m : y.getMapList("union-locals")) unionLocals.add(cast(m));
        for (Map<?, ?> m : y.getMapList("market-day")) marketDay.add(cast(m));
        for (Map<?, ?> m : y.getMapList("town-pools")) townPools.add(cast(m));
        for (Map<?, ?> m : y.getMapList("roads")) roads.add(cast(m));
        for (Map<?, ?> m : y.getMapList("npc-companies")) {
            Map<String, Object> c = cast(m);
            npcCompanies.put(String.valueOf(c.get("company-id")), c);
        }
        for (Map<?, ?> m : y.getMapList("player-company-directors")) {
            Map<String, Object> c = cast(m);
            playerCompanyDirectors.put(String.valueOf(c.get("company-id")), c);
        }
        for (Map<?, ?> m : y.getMapList("company-influence")) {
            Map<String, Object> c = cast(m);
            companyInfluence.put(String.valueOf(c.get("company-id")), c);
        }
        for (Map<?, ?> m : y.getMapList("bribes")) bribes.add(cast(m));
        for (Map<?, ?> m : y.getMapList("press-outlets")) pressOutlets.add(cast(m));
        for (Map<?, ?> m : y.getMapList("political-parties")) politicalParties.add(cast(m));
        for (Map<?, ?> m : y.getMapList("court-judges")) courtJudges.add(cast(m));
        for (Map<?, ?> m : y.getMapList("court-cases")) courtCases.add(cast(m));
        for (Map<?, ?> m : y.getMapList("insurance-mutuals")) insuranceMutuals.add(cast(m));
        for (Map<?, ?> m : y.getMapList("insurance-policies")) insurancePolicies.add(cast(m));
        for (Map<?, ?> m : y.getMapList("universities")) universities.add(cast(m));
        for (Map<?, ?> m : y.getMapList("shareholder-votes")) shareholderVotes.add(cast(m));
        for (Map<?, ?> m : y.getMapList("tariff-policies")) {
            Map<String, Object> c = cast(m);
            tariffPolicies.put(String.valueOf(c.get("faction-id")), c);
        }
        for (Map<?, ?> m : y.getMapList("whistleblowers")) whistleblowers.add(cast(m));
        for (Map<?, ?> m : y.getMapList("nonprofits")) nonprofits.add(cast(m));
        for (Map<?, ?> m : y.getMapList("republic-policy")) {
            Map<String, Object> c = cast(m);
            republicPolicy.put(String.valueOf(c.get("faction-id")), c);
        }
        for (Map<?, ?> m : y.getMapList("gov-tool-state")) {
            Map<String, Object> c = cast(m);
            govToolState.put(String.valueOf(c.get("faction-id")), c);
        }
        for (Map<?, ?> m : y.getMapList("memorials")) memorials.add(cast(m));
        for (Map<?, ?> m : y.getMapList("migrations")) {
            Map<String, Object> mm = cast(m);
            migrations.put(String.valueOf(mm.get("npc")), mm);
        }
        departures.addAll(y.getStringList("departures"));
        events.addAll(y.getStringList("events"));
        for (Map<?, ?> m : y.getMapList("atrocity")) {
            Map<String, Object> a = cast(m);
            atrocity.put(String.valueOf(a.get("player")), a);
        }
        grievances.addAll(y.getStringList("grievances"));
        var bsec = y.getConfigurationSection("bounties");
        if (bsec != null) for (String k : bsec.getKeys(false)) bounties.put(k, bsec.getDouble(k));
        var dsec = y.getConfigurationSection("dread");
        if (dsec != null) for (String k : dsec.getKeys(false)) dread.put(k, dsec.getInt(k));
        var sec = y.getConfigurationSection("company-storage");
        if (sec != null) {
            for (String companyId : sec.getKeys(false)) {
                Map<String, Integer> items = new LinkedHashMap<>();
                var sub = sec.getConfigurationSection(companyId);
                if (sub != null) for (String item : sub.getKeys(false)) items.put(item, sub.getInt(item));
                companyStorage.put(companyId, items);
            }
        }
        // §36: towns + parties. Absent keys (pre-1.5.0 saves) load as empty —
        // capitals are synthesised by the load-path migration, never here.
        for (Map<?, ?> m : y.getMapList("towns")) {
            Town t = Town.fromMap(cast(m));
            // §64: a FREE village is factionless by design (factionId "") — it must survive the load, or it would vanish every restart.
            if (!t.id.isBlank() && (!t.factionId.isBlank() || t.village)) towns.add(t);
        }
        for (Map<?, ?> m : y.getMapList("parties")) parties.add(cast(m));
    }

    private static Map<String, Object> cast(Map<?, ?> m) {
        Map<String, Object> out = new LinkedHashMap<>();
        m.forEach((k, v) -> out.put(String.valueOf(k), v));
        return out;
    }

    public void save() throws IOException {
        YamlConfiguration y = new YamlConfiguration();
        y.set("last-daily-date", lastDailyDate);
        y.set("last-decisions-date", lastDecisionsDate);
        y.set("decision-slots-date", decisionSlotsDate);
        y.set("decision-slots-fired", new ArrayList<>(decisionSlotsFired));
        y.set("last-weekly-tax-date", lastWeeklyTaxDate);
        y.set("last-tourism-day", lastTourismDay);
        y.set("last-healing-day", lastHealingDay);
        y.set("last-village-day", lastVillageDay);
        y.set("tourism-lines-day", tourismLinesDay);
        y.set("tourism-lines-today", tourismLinesToday);
        for (var e : townVisitors.entrySet()) y.set("town-visitors." + e.getKey(), e.getValue());
        for (var e : townGuestNights.entrySet()) y.set("town-guest-nights." + e.getKey(), e.getValue());
        y.set("day-index", dayIndex);
        y.set("routes", routes);
        y.set("ships", ships);
        y.set("prisoners", new ArrayList<>(prisoners.values()));
        y.set("citizen-requests", citizenRequests);
        y.set("shadow-board", shadowBoard);
        y.set("plague", new ArrayList<>(plague.values()));
        y.set("caravans", caravans);
        y.set("inf-requests", infRequests);
        y.set("crime-log", crimeLog.size() > 200 ? crimeLog.subList(crimeLog.size() - 200, crimeLog.size()) : crimeLog);
        for (var e : warPolicy.entrySet()) y.set("war-policy." + e.getKey(), e.getValue());
        y.set("npc-flags", new ArrayList<>(npcFlags.values()));
        for (var e : heirs.entrySet()) y.set("heirs." + e.getKey(), e.getValue());
        for (var e : playerMarriages.entrySet()) y.set("playerMarriages." + e.getKey(), e.getValue());
        for (var e : householdFactions.entrySet()) y.set("householdFactions." + e.getKey(), e.getValue());
        for (var e : pendingProposals.entrySet()) y.set("pendingProposals." + e.getKey(), e.getValue());
        for (var e : marriageTransfers.entrySet()) y.set("marriageTransfers." + e.getKey(), e.getValue());
        for (var e : fosterRequests.entrySet()) y.set("fosterRequests." + e.getKey(), e.getValue());
        for (var e : lines.entrySet()) for (var f : e.getValue().entrySet()) y.set("lines." + e.getKey() + "." + f.getKey(), f.getValue());
        y.set("stores", new ArrayList<>(stores.values()));
        y.set("projects", projects);
        y.set("property-units", propertyUnits);
        y.set("property-escrows", propertyEscrows);
        y.set("property-positions", propertyPositions);
        y.set("industry-stock", industryStock);
        y.set("industry-revenue", industryRevenue);
        y.set("union-locals", unionLocals);
        y.set("market-day", marketDay);
        y.set("town-pools", townPools);
        y.set("roads", roads);
        y.set("npc-companies", new ArrayList<>(npcCompanies.values()));
        y.set("player-company-directors", new ArrayList<>(playerCompanyDirectors.values()));
        y.set("company-influence", new ArrayList<>(companyInfluence.values()));
        y.set("bribes", bribes.size() > 200 ? bribes.subList(bribes.size() - 200, bribes.size()) : bribes);
        y.set("republic-policy", new ArrayList<>(republicPolicy.values()));
        y.set("gov-tool-state", new ArrayList<>(govToolState.values()));
        y.set("nonprofits", nonprofits);
        y.set("press-outlets", pressOutlets);
        y.set("political-parties", politicalParties);
        y.set("court-judges", courtJudges);
        y.set("court-cases", courtCases.size() > 300 ? courtCases.subList(courtCases.size() - 300, courtCases.size()) : courtCases);
        y.set("insurance-mutuals", insuranceMutuals);
        y.set("insurance-policies", insurancePolicies);
        y.set("universities", universities);
        y.set("shareholder-votes", shareholderVotes.size() > 200 ? shareholderVotes.subList(shareholderVotes.size() - 200, shareholderVotes.size()) : shareholderVotes);
        y.set("tariff-policies", new ArrayList<>(tariffPolicies.values()));
        y.set("whistleblowers", whistleblowers.size() > 200 ? whistleblowers.subList(whistleblowers.size() - 200, whistleblowers.size()) : whistleblowers);
        y.set("memorials", memorials);
        y.set("migrations", new ArrayList<>(migrations.values()));
        y.set("departures", departures);
        y.set("events", events.size() > 300 ? events.subList(events.size() - 300, events.size()) : events);
        y.set("atrocity", new ArrayList<>(atrocity.values()));
        y.set("grievances", grievances);
        for (var e : bounties.entrySet()) y.set("bounties." + e.getKey(), e.getValue());
        for (var e : dread.entrySet()) y.set("dread." + e.getKey(), e.getValue());
        for (var e : companyStorage.entrySet()) {
            for (var item : e.getValue().entrySet()) {
                y.set("company-storage." + e.getKey() + "." + item.getKey(), item.getValue());
            }
        }
        List<Map<String, Object>> ts = new ArrayList<>();
        for (Town t : towns) ts.add(t.toMap());
        y.set("towns", ts);
        y.set("parties", parties);
        AtomicFiles.saveYaml(y, file);
    }

    public Map<String, String> storeFor(String ownerKey) {
        return stores.computeIfAbsent(ownerKey, k -> {
            Map<String, String> s = new LinkedHashMap<>();
            s.put("owner", k);
            s.put("material", "");
            s.put("food", "");
            s.put("plot", "");
            s.put("cancelMode", "stay");
            s.put("prison", "");
            return s;
        });
    }
}
