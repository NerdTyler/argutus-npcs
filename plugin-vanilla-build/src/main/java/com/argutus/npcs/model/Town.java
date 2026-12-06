package com.argutus.npcs.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One town of a faction (SPEC §36). The CAPITAL town's id IS the
 * faction id — stable across migration, so a blank citizen town
 * assignment reads as "capital" and the capital reuses the
 * faction's existing store/Director book with zero data movement.
 * Bukkit-free; the store serialises via toMap/fromMap.
 */
public final class Town {
    public String id = "";
    public String factionId = "";
    public String name = "";
    public String centerRef = "";          // LocRef of the town center ("" until known)
    public boolean capital = false;
    public long foundedDay = 0;
    public String founderName = "";
    public boolean dissolved = false;
    // Mayor seat (capital: mayorKind stays LEADER — the faction leader IS the mayor).
    public String mayorKind = "NONE";      // NONE | LEADER | PLAYER | NPC
    public String mayorId = "";            // player uuid or npc id ("" when NONE/LEADER)
    public String mayorName = "";
    public long mayorSinceDay = -1;
    public long termEndDay = -1;           // election/scoreboard term end (day index); -1 = none running
    public long vacantSinceDay = -1;       // appointment vacancy clock for auto-fill
    /** Leader-set cap on the town Director's mandate (a Mandate name); the mayor may set the mandate up to this. */
    public String mandateCap = "STEWARD";
    /** §44 (1.5.9): THIS town's Faction AI switch — Tyler's ruling is city-by-city, so the flag lives here, not on the faction. Default ON; OFF = the Director makes no decisions for this town. */
    public boolean aiEnabled = true;
    // Open election state (ELECTION governments).
    public boolean electionOpen = false;
    public long electionCloseDay = -1;
    public List<String> candidates = new ArrayList<>();      // candidate keys: "P:<uuid>" | "N:<npcId>"
    public Map<String, String> votes = new LinkedHashMap<>(); // voter player uuid -> candidate key

    // ------------------------------------------------------------ §64 village polity (1.5.22)
    /** True while this town is a FREE village: a town-tier polity with NO faction (factionId ""). Set false forever at annexation/founding-union. */
    public boolean village = false;
    /** True for any town that began as a village (founded upon or annexed) — its standing stock, census and copied culture outlive the free state. */
    public boolean villageOrigin = false;
    /** Standing village stock from the census: real beds and houses that were already in the world. NOT §52 project units (no block map, no appraisal). */
    public int villageBeds = 0;
    public int villageHouses = 0;
    /** LocRefs of the village's bed blocks — §62 bed assignment may hand these to citizens. */
    public List<String> villageBedRefs = new ArrayList<>();
    /** The building census by type (houses/farms/smithy/pens/shepherd/fisher/butcher/tannery/fletcher/mason/library/cartographer/church…), counted at registration and on rescan. */
    public Map<String, Integer> villageCensus = new LinkedHashMap<>();
    /** A free village's own purse and food store (abstract balances on the §50 rail — never a faction treasury). */
    public double villagePurse = 0;
    public int villageFood = 0;
    /** The leaning ledger: "factionId|VECTOR" -> points. Points only ever arrive from real flows (VillageMath). */
    public Map<String, Double> leaning = new LinkedHashMap<>();
    /** Force tracking: the faction currently holding center+majority of the footprint, and for how many consecutive days. */
    public String forceHolder = "";
    public int forceDays = 0;
    /** Seizure unrest: arrivals/recruitment blocked through this day (bed assignment is not). -1 = none. */
    public long unrestUntilDay = -1;
    /** Factions that seized this village once: the peaceful road back is closed to them permanently. */
    public List<String> peaceBarred = new ArrayList<>();
    /** Project ids already credited to the BUILDING leaning vector (completion is credited once). */
    public List<String> villageCreditedBuilds = new ArrayList<>();
    public long villageStockDay = -1;   // last stock rescan day
    public long discoveredDay = -1;
    // The village church (Tyler 14:45): a standing religious site, UNCLAIMED at registration (churchFaith "").
    public boolean churchPresent = false;
    public String churchFaith = "";              // the holding faith's id ("" = unclaimed)
    public String churchContestedFaith = "";     // challenger in a rededication interval ("" = uncontested)
    public long churchContestedUntilDay = -1;
    // Culture (Amendment 2 + the 14:41 correction): copied and relayed, NEVER originated by the village.
    public String culture = "";                  // current copied culture (a government id; "" = culturally blank)
    public Map<String, Double> cultureHeritage = new LinkedHashMap<>();
    public Map<String, Double> cultureFloor = new LinkedHashMap<>();
    public String cultureChallenger = "";        // gov whose pressure is currently challenging the incumbent
    public int cultureChallengeDays = 0;
    /** The current holder's government + since when (heritage accrual and the long-holding floor stamp). */
    public String holderGov = "";
    public String holderFaction = "";
    public long holderSinceDay = -1;

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id); m.put("faction", factionId); m.put("name", name); m.put("center", centerRef);
        m.put("capital", capital); m.put("founded-day", foundedDay); m.put("founder", founderName);
        m.put("dissolved", dissolved);
        m.put("mayor-kind", mayorKind); m.put("mayor-id", mayorId); m.put("mayor-name", mayorName);
        m.put("mayor-since", mayorSinceDay); m.put("term-end", termEndDay); m.put("vacant-since", vacantSinceDay);
        m.put("mandate-cap", mandateCap);
        m.put("ai-enabled", aiEnabled);
        m.put("election-open", electionOpen); m.put("election-close", electionCloseDay);
        m.put("candidates", new ArrayList<>(candidates));
        m.put("votes", new LinkedHashMap<>(votes));
        // §64: village polity state. Written always; pre-1.5.22 saves simply lack the keys and default (see fromMap).
        m.put("village", village); m.put("village-origin", villageOrigin);
        m.put("village-beds", villageBeds); m.put("village-houses", villageHouses);
        m.put("village-bed-refs", new ArrayList<>(villageBedRefs));
        m.put("village-census", new LinkedHashMap<>(villageCensus));
        m.put("village-purse", villagePurse); m.put("village-food", villageFood);
        m.put("leaning", new LinkedHashMap<>(leaning));
        m.put("force-holder", forceHolder); m.put("force-days", forceDays);
        m.put("unrest-until", unrestUntilDay);
        m.put("peace-barred", new ArrayList<>(peaceBarred));
        m.put("village-credited-builds", new ArrayList<>(villageCreditedBuilds));
        m.put("village-stock-day", villageStockDay); m.put("discovered-day", discoveredDay);
        m.put("church-present", churchPresent); m.put("church-faith", churchFaith);
        m.put("church-contested-faith", churchContestedFaith); m.put("church-contested-until", churchContestedUntilDay);
        m.put("culture", culture);
        m.put("culture-heritage", new LinkedHashMap<>(cultureHeritage));
        m.put("culture-floor", new LinkedHashMap<>(cultureFloor));
        m.put("culture-challenger", cultureChallenger); m.put("culture-challenge-days", cultureChallengeDays);
        m.put("holder-gov", holderGov); m.put("holder-faction", holderFaction); m.put("holder-since", holderSinceDay);
        return m;
    }

    public static Town fromMap(Map<String, Object> m) {
        Town t = new Town();
        t.id = String.valueOf(m.getOrDefault("id", ""));
        t.factionId = String.valueOf(m.getOrDefault("faction", ""));
        t.name = String.valueOf(m.getOrDefault("name", ""));
        t.centerRef = String.valueOf(m.getOrDefault("center", ""));
        t.capital = Boolean.TRUE.equals(m.get("capital"));
        t.foundedDay = m.get("founded-day") instanceof Number n ? n.longValue() : 0;
        t.founderName = String.valueOf(m.getOrDefault("founder", ""));
        t.dissolved = Boolean.TRUE.equals(m.get("dissolved"));
        t.mayorKind = String.valueOf(m.getOrDefault("mayor-kind", "NONE"));
        t.mayorId = String.valueOf(m.getOrDefault("mayor-id", ""));
        t.mayorName = String.valueOf(m.getOrDefault("mayor-name", ""));
        t.mayorSinceDay = m.get("mayor-since") instanceof Number n ? n.longValue() : -1;
        t.termEndDay = m.get("term-end") instanceof Number n ? n.longValue() : -1;
        t.vacantSinceDay = m.get("vacant-since") instanceof Number n ? n.longValue() : -1;
        t.mandateCap = String.valueOf(m.getOrDefault("mandate-cap", "STEWARD"));
        t.aiEnabled = !Boolean.FALSE.equals(m.get("ai-enabled")); // §44: absent (pre-1.5.9 saves) = ON — every existing town behaves exactly as before
        t.electionOpen = Boolean.TRUE.equals(m.get("election-open"));
        t.electionCloseDay = m.get("election-close") instanceof Number n ? n.longValue() : -1;
        if (m.get("candidates") instanceof List<?> l) for (Object o : l) t.candidates.add(String.valueOf(o));
        if (m.get("votes") instanceof Map<?, ?> mp) mp.forEach((k, v) -> t.votes.put(String.valueOf(k), String.valueOf(v)));
        // §64: village polity state — every key optional (pre-1.5.22 saves load as an ordinary faction town).
        t.village = Boolean.TRUE.equals(m.get("village"));
        t.villageOrigin = Boolean.TRUE.equals(m.get("village-origin"));
        t.villageBeds = m.get("village-beds") instanceof Number n ? n.intValue() : 0;
        t.villageHouses = m.get("village-houses") instanceof Number n ? n.intValue() : 0;
        if (m.get("village-bed-refs") instanceof List<?> l) for (Object o : l) t.villageBedRefs.add(String.valueOf(o));
        if (m.get("village-census") instanceof Map<?, ?> mp) mp.forEach((k, v) -> { if (v instanceof Number n) t.villageCensus.put(String.valueOf(k), n.intValue()); });
        t.villagePurse = m.get("village-purse") instanceof Number n ? n.doubleValue() : 0;
        t.villageFood = m.get("village-food") instanceof Number n ? n.intValue() : 0;
        if (m.get("leaning") instanceof Map<?, ?> mp) mp.forEach((k, v) -> { if (v instanceof Number n) t.leaning.put(String.valueOf(k), n.doubleValue()); });
        t.forceHolder = String.valueOf(m.getOrDefault("force-holder", ""));
        t.forceDays = m.get("force-days") instanceof Number n ? n.intValue() : 0;
        t.unrestUntilDay = m.get("unrest-until") instanceof Number n ? n.longValue() : -1;
        if (m.get("peace-barred") instanceof List<?> l) for (Object o : l) t.peaceBarred.add(String.valueOf(o));
        if (m.get("village-credited-builds") instanceof List<?> l) for (Object o : l) t.villageCreditedBuilds.add(String.valueOf(o));
        t.villageStockDay = m.get("village-stock-day") instanceof Number n ? n.longValue() : -1;
        t.discoveredDay = m.get("discovered-day") instanceof Number n ? n.longValue() : -1;
        t.churchPresent = Boolean.TRUE.equals(m.get("church-present"));
        t.churchFaith = String.valueOf(m.getOrDefault("church-faith", ""));
        t.churchContestedFaith = String.valueOf(m.getOrDefault("church-contested-faith", ""));
        t.churchContestedUntilDay = m.get("church-contested-until") instanceof Number n ? n.longValue() : -1;
        t.culture = String.valueOf(m.getOrDefault("culture", ""));
        if (m.get("culture-heritage") instanceof Map<?, ?> mp) mp.forEach((k, v) -> { if (v instanceof Number n) t.cultureHeritage.put(String.valueOf(k), n.doubleValue()); });
        if (m.get("culture-floor") instanceof Map<?, ?> mp) mp.forEach((k, v) -> { if (v instanceof Number n) t.cultureFloor.put(String.valueOf(k), n.doubleValue()); });
        t.cultureChallenger = String.valueOf(m.getOrDefault("culture-challenger", ""));
        t.cultureChallengeDays = m.get("culture-challenge-days") instanceof Number n ? n.intValue() : 0;
        t.holderGov = String.valueOf(m.getOrDefault("holder-gov", ""));
        t.holderFaction = String.valueOf(m.getOrDefault("holder-faction", ""));
        t.holderSinceDay = m.get("holder-since") instanceof Number n ? n.longValue() : -1;
        return t;
    }
}
