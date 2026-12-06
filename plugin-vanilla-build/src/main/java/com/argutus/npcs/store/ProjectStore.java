package com.argutus.npcs.store;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * Great Projects persistence (projects.yml, SPEC §30) — separate from
 * TownStore.projects (catalog builds) so the monumental layer carries
 * its own record shape: stages, joint partners, builder credit (R23),
 * append-only dedications (R25), contractor/supplier companies (R21),
 * and the Great Work mint ledger (intent ledgered when Artifacts is
 * absent — a mint is never faked).
 */
public final class ProjectStore {
    private final File file;
    public final Map<String, ProjectRec> projects = new LinkedHashMap<>();
    /** Append-only Annals mirror for project events (completions, abandonments, razes, rededications). */
    public final List<String> annals = new ArrayList<>();
    /** Great Work mint intents that could not be delivered to Artifacts (faction|clazz|name|material|makers|deliverTo|day). */
    public final List<String> mintLedger = new ArrayList<>();
    /** ARENA building-type registrations from sibling plugins (§28.10d API): type -> registrant plugin. */
    public final Map<String, String> registeredBuildingTypes = new LinkedHashMap<>();

    public static final class ProjectRec {
        public String id = "";
        public String type = "";              // ProjectMath.Type name
        public String hostFaction = "";        // uuid
        public String hostName = "";
        public List<String> partners = new ArrayList<>();       // faction uuids incl. host
        public Map<String, Double> shares = new LinkedHashMap<>(); // faction uuid -> bill share
        public String state = "DRAFT";         // DRAFT | ACTIVE | PAUSED | COMPLETE | ABANDONED | RUIN | DEMOLISHING
        public int stage = 0;                  // current stage index
        public double progress = 0;            // builder-days into current stage
        public String anchorRef = "";          // LocRef of the plot anchor
        public String claimKey = "";
        public String dedication = "";         // named at approval (R25)
        public List<String> dedicationHistory = new ArrayList<>(); // append-only rededications
        public String originalBuilder = "";    // faction uuid — permanent builder credit (R23)
        public String originalBuilderName = "";
        public String approvedBy = "";         // leader name at approval
        public long startDay = -1, completeDay = -1;
        public int priority = 0;               // leader-set order (lower draws first)
        public String contractorCompany = "";  // general contractor company id (R21), "" = own citizens
        public String supplierCompany = "";    // supply-contract company id (R21)
        public String pauseReason = "";
        public boolean damaged = false;
        public int damagedStages = 0;
        public String greatWorkClazz = "", greatWorkName = "", greatWorkMaterial = "", makersLabel = "";
        public String mintResult = "";         // artifact id returned by Artifacts, or "LEDGERED" when the hook was absent
        public List<String> log = new ArrayList<>();

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id); m.put("type", type); m.put("host", hostFaction); m.put("host-name", hostName);
            m.put("partners", partners); m.put("shares", shares); m.put("state", state);
            m.put("stage", stage); m.put("progress", progress); m.put("anchor", anchorRef); m.put("claim", claimKey);
            m.put("dedication", dedication); m.put("dedication-history", dedicationHistory);
            m.put("builder", originalBuilder); m.put("builder-name", originalBuilderName);
            m.put("approved-by", approvedBy); m.put("start-day", startDay); m.put("complete-day", completeDay);
            m.put("priority", priority); m.put("contractor", contractorCompany); m.put("supplier", supplierCompany);
            m.put("pause-reason", pauseReason); m.put("damaged", damaged); m.put("damaged-stages", damagedStages);
            m.put("gw-clazz", greatWorkClazz); m.put("gw-name", greatWorkName); m.put("gw-material", greatWorkMaterial);
            m.put("makers", makersLabel); m.put("mint-result", mintResult); m.put("log", log);
            return m;
        }
        @SuppressWarnings("unchecked")
        public static ProjectRec fromMap(Map<String, Object> m) {
            ProjectRec r = new ProjectRec();
            r.id = str(m, "id"); r.type = str(m, "type"); r.hostFaction = str(m, "host"); r.hostName = str(m, "host-name");
            if (m.get("partners") instanceof List<?> l) for (Object o : l) r.partners.add(String.valueOf(o));
            if (m.get("shares") instanceof Map<?, ?> sm) sm.forEach((k, v) -> r.shares.put(String.valueOf(k), v instanceof Number n ? n.doubleValue() : 0.0));
            r.state = str(m, "state", "DRAFT"); r.stage = num(m, "stage"); r.progress = dbl(m, "progress");
            r.anchorRef = str(m, "anchor"); r.claimKey = str(m, "claim");
            r.dedication = str(m, "dedication");
            if (m.get("dedication-history") instanceof List<?> l) for (Object o : l) r.dedicationHistory.add(String.valueOf(o));
            r.originalBuilder = str(m, "builder"); r.originalBuilderName = str(m, "builder-name");
            r.approvedBy = str(m, "approved-by"); r.startDay = lng(m, "start-day", -1); r.completeDay = lng(m, "complete-day", -1);
            r.priority = num(m, "priority"); r.contractorCompany = str(m, "contractor"); r.supplierCompany = str(m, "supplier");
            r.pauseReason = str(m, "pause-reason"); r.damaged = Boolean.TRUE.equals(m.get("damaged")); r.damagedStages = num(m, "damaged-stages");
            r.greatWorkClazz = str(m, "gw-clazz"); r.greatWorkName = str(m, "gw-name"); r.greatWorkMaterial = str(m, "gw-material");
            r.makersLabel = str(m, "makers"); r.mintResult = str(m, "mint-result");
            if (m.get("log") instanceof List<?> l) for (Object o : l) r.log.add(String.valueOf(o));
            return r;
        }
        private static String str(Map<String, Object> m, String k) { return str(m, k, ""); }
        private static String str(Map<String, Object> m, String k, String d) { Object v = m.get(k); return v == null ? d : String.valueOf(v); }
        private static int num(Map<String, Object> m, String k) { return m.get(k) instanceof Number n ? n.intValue() : 0; }
        private static double dbl(Map<String, Object> m, String k) { return m.get(k) instanceof Number n ? n.doubleValue() : 0; }
        private static long lng(Map<String, Object> m, String k, long d) { return m.get(k) instanceof Number n ? n.longValue() : d; }
    }

    public ProjectStore(File dataFolder) { this.file = new File(dataFolder, "projects.yml"); }

    public void load() {
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        for (Map<?, ?> m : y.getMapList("projects")) {
            Map<String, Object> mm = new LinkedHashMap<>();
            m.forEach((k, v) -> mm.put(String.valueOf(k), v));
            ProjectRec r = ProjectRec.fromMap(mm);
            if (!r.id.isBlank()) projects.put(r.id, r);
        }
        annals.addAll(y.getStringList("annals"));
        mintLedger.addAll(y.getStringList("mint-ledger"));
        var sec = y.getConfigurationSection("registered-building-types");
        if (sec != null) for (String k : sec.getKeys(false)) registeredBuildingTypes.put(k, sec.getString(k, ""));
    }

    public void save() throws IOException {
        YamlConfiguration y = new YamlConfiguration();
        List<Map<String, Object>> list = new ArrayList<>();
        for (ProjectRec r : projects.values()) list.add(r.toMap());
        y.set("projects", list);
        y.set("annals", annals.size() > 300 ? annals.subList(annals.size() - 300, annals.size()) : annals);
        y.set("mint-ledger", mintLedger);
        for (var e : registeredBuildingTypes.entrySet()) y.set("registered-building-types." + e.getKey(), e.getValue());
        AtomicFiles.saveYaml(y, file);
    }

    public List<ProjectRec> ofFaction(UUID factionId) {
        List<ProjectRec> out = new ArrayList<>();
        for (ProjectRec r : projects.values()) if (r.partners.contains(String.valueOf(factionId)) || r.hostFaction.equals(String.valueOf(factionId))) out.add(r);
        return out;
    }
    public long activeCount(UUID factionId) {
        return ofFaction(factionId).stream().filter(r -> "ACTIVE".equals(r.state) || "PAUSED".equals(r.state)).count();
    }
}
