package com.argutus.npcs.store;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * Espionage persistence (espionage.yml, SPEC §25.11): agent REPORTS
 * (banded facts, handler-secret) and per-faction counter-intelligence
 * SWEEP funding. Cover state itself rides the citizen record
 * (NpcRecord cover fields — the same map-based store as faith/ideology,
 * per §25.11's pre-provisioning note). Map-based, house style.
 */
public final class EspionageStore {

    /** One agent report. Facts above RESIDENT are BANDED (bandLow..bandHigh), never exact. */
    public static final class ReportEntry {
        public String id = "";
        public String handler = "";      // handler faction id — the ONLY faction that may read this
        public String target = "";       // target faction id
        public String agentId = "";
        public String agentName = "";
        public String access = "RESIDENT";
        public String topic = "PUBLIC";  // PUBLIC | TREASURY | STOCKPILE | GARRISON | IDEOLOGY_FAITH | DOCUMENTS
        public String detail = "";
        public double bandLow = 0;
        public double bandHigh = 0;
        public double width = 0;         // original band half-width (decay widens from this)
        public long day = 0;             // dayIndex the report was filed
        /** INTERNAL ONLY: a turned (double) agent's report is false. Never shown to the handler. */
        public boolean falseReport = false;

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id); m.put("handler", handler); m.put("target", target);
            m.put("agent", agentId); m.put("agent-name", agentName); m.put("access", access);
            m.put("topic", topic); m.put("detail", detail);
            m.put("low", bandLow); m.put("high", bandHigh); m.put("width", width);
            m.put("day", day); m.put("false", falseReport);
            return m;
        }
        public static ReportEntry fromMap(Map<String, Object> m) {
            ReportEntry e = new ReportEntry();
            e.id = String.valueOf(m.getOrDefault("id", ""));
            e.handler = String.valueOf(m.getOrDefault("handler", ""));
            e.target = String.valueOf(m.getOrDefault("target", ""));
            e.agentId = String.valueOf(m.getOrDefault("agent", ""));
            e.agentName = String.valueOf(m.getOrDefault("agent-name", ""));
            e.access = String.valueOf(m.getOrDefault("access", "RESIDENT"));
            e.topic = String.valueOf(m.getOrDefault("topic", "PUBLIC"));
            e.detail = String.valueOf(m.getOrDefault("detail", ""));
            e.bandLow = m.get("low") instanceof Number n ? n.doubleValue() : 0;
            e.bandHigh = m.get("high") instanceof Number n ? n.doubleValue() : 0;
            e.width = m.get("width") instanceof Number n ? n.doubleValue() : 0;
            e.day = m.get("day") instanceof Number n ? n.longValue() : 0;
            e.falseReport = Boolean.TRUE.equals(m.get("false"));
            return e;
        }
    }

    private final File file;
    public final List<ReportEntry> reports = new ArrayList<>();
    /** factionId -> treasury/day the faction funds counter-intelligence sweeps with. */
    public final Map<String, Double> sweepFunding = new LinkedHashMap<>();
    /** "handler|target" -> dayIndex of the last ON-DEMAND report (cooldown book). */
    public final Map<String, Long> lastDemandDay = new LinkedHashMap<>();
    private int reportSeq = 0;

    public EspionageStore(File dataFolder) { this.file = new File(dataFolder, "espionage.yml"); }

    public String nextReportId() { return "R-" + (++reportSeq); }

    public List<ReportEntry> reportsFor(String handlerFactionId) {
        List<ReportEntry> out = new ArrayList<>();
        for (ReportEntry e : reports) if (e.handler.equals(handlerFactionId)) out.add(e);
        return out;
    }

    /** Drop reports older than the retention window (by dayIndex age); keeps the store bounded. */
    public void prune(long currentDay, int retentionDays) {
        reports.removeIf(e -> currentDay - e.day > Math.max(1, retentionDays));
        while (reports.size() > 400) reports.remove(0);
    }

    public void load() {
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        reportSeq = y.getInt("report-seq", 0);
        for (Map<?, ?> m : y.getMapList("reports")) {
            ReportEntry e = ReportEntry.fromMap(cast(m));
            if (!e.id.isBlank()) reports.add(e);
        }
        var sweeps = y.getConfigurationSection("sweeps");
        if (sweeps != null) for (String k : sweeps.getKeys(false)) sweepFunding.put(k, sweeps.getDouble(k));
        var demand = y.getConfigurationSection("last-demand");
        if (demand != null) for (String k : demand.getKeys(false)) lastDemandDay.put(k, demand.getLong(k));
    }

    public void save() throws IOException {
        YamlConfiguration y = new YamlConfiguration();
        y.set("report-seq", reportSeq);
        List<Map<String, Object>> rs = new ArrayList<>();
        for (ReportEntry e : reports) rs.add(e.toMap());
        y.set("reports", rs);
        for (var e : sweepFunding.entrySet()) y.set("sweeps." + e.getKey(), e.getValue());
        for (var e : lastDemandDay.entrySet()) y.set("last-demand." + e.getKey(), e.getValue());
        AtomicFiles.saveYaml(y, file);
    }

    private static Map<String, Object> cast(Map<?, ?> m) {
        Map<String, Object> out = new LinkedHashMap<>();
        m.forEach((k, v) -> out.put(String.valueOf(k), v));
        return out;
    }
}
