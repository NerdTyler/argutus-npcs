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
        return t;
    }
}
