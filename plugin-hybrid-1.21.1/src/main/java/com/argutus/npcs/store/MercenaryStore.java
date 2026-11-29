package com.argutus.npcs.store;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * Mercenary persistence (mercenaries.yml, SPEC §29): bands, contracts,
 * player members, employer records, pending offers to player-captain
 * bands, war-party records, and the Crown casualty ledger (the shipped
 * seam for §29.7 until Crown exposes an ingestion API — see the Phase 9
 * record in SPEC §28.19). Map-based, house style. A band is registered
 * HERE, never in the Companies registry (§29.10 flagged note).
 */
public final class MercenaryStore {

    public static final class BandRec {
        public String id = "";
        public String name = "";
        public String epithet = "";
        public String kind = "NPC";            // NPC | PLAYER_FOUNDED
        public String captainKey = "";         // NPC:<citizenId> | PLAYER:<uuid>
        public String captainName = "";
        public List<String> roster = new ArrayList<>();          // citizen record ids
        public Map<String, String> ranks = new LinkedHashMap<>(); // citizenId -> ladder rank name
        public Map<String, Integer> battles = new LinkedHashMap<>(); // citizenId -> battles present
        public List<String> deserters = new ArrayList<>();        // citizen ids carrying a desertion record
        public String musterWorld = "world";
        public double musterX, musterY, musterZ;
        public double purse = 0;
        public String state = "AVAILABLE";     // AVAILABLE | ON_CONTRACT | REFITTING | DISSOLVED
        public long foundedDay = 0;
        public String founderKey = "";         // PLAYER:<uuid> for founded bands
        public int taken, honored, battlesFought, casualties, defaultsSuffered;
        public int internalMissed = 0;         // consecutive internal payroll misses (player-captain insolvency)
        public long captainLastActiveDay = 0;  // player-captain activity watermark (regency mirror)
        public String actingCaptain = "";      // citizen id holding the band while the captain is absent/offered
        public String captainOfferTo = "";     // member key the sword is currently offered to
        public long deposeCooldownUntilDay = 0;
        public String deposeCandidate = "";    // member key named by the open deposition vote
        public Map<String, Boolean> deposeVotes = new LinkedHashMap<>(); // officer key -> yes
        public List<String> log = new ArrayList<>();
        // §29.11 fleet service (Phase 10): naval capability is EARNED from sea-service days.
        public double seaServiceDays = 0;      // roster-accumulated escort/trade sailing days
        public boolean hasLandRecord = true;   // band has held land contracts (DUAL-SERVICE when naval is earned)
        public int hulls = 0;                  // band-held hulls (band assets, §28.6 ship record pattern)

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id); m.put("name", name); m.put("epithet", epithet); m.put("kind", kind);
            m.put("captain", captainKey); m.put("captain-name", captainName);
            m.put("roster", new ArrayList<>(roster)); m.put("ranks", new LinkedHashMap<>(ranks));
            m.put("battles", new LinkedHashMap<>(battles)); m.put("deserters", new ArrayList<>(deserters));
            m.put("world", musterWorld); m.put("x", musterX); m.put("y", musterY); m.put("z", musterZ);
            m.put("purse", purse); m.put("state", state); m.put("founded", foundedDay); m.put("founder", founderKey);
            m.put("taken", taken); m.put("honored", honored); m.put("fought", battlesFought);
            m.put("casualties", casualties); m.put("defaults", defaultsSuffered);
            m.put("internal-missed", internalMissed); m.put("captain-active", captainLastActiveDay);
            m.put("acting", actingCaptain); m.put("offer-to", captainOfferTo);
            m.put("depose-cooldown", deposeCooldownUntilDay); m.put("depose-candidate", deposeCandidate);
            Map<String, Object> dv = new LinkedHashMap<>(); deposeVotes.forEach(dv::put);
            m.put("depose-votes", dv); m.put("log", new ArrayList<>(log));
            m.put("sea-days", seaServiceDays); m.put("land-record", hasLandRecord); m.put("hulls", hulls);
            return m;
        }
        public static BandRec fromMap(Map<String, Object> m) {
            BandRec b = new BandRec();
            b.id = str(m, "id"); b.name = str(m, "name"); b.epithet = str(m, "epithet");
            b.kind = str(m, "kind", "NPC"); b.captainKey = str(m, "captain"); b.captainName = str(m, "captain-name");
            for (Object o : list(m, "roster")) b.roster.add(String.valueOf(o));
            map(m, "ranks").forEach((k, v) -> b.ranks.put(k, String.valueOf(v)));
            map(m, "battles").forEach((k, v) -> b.battles.put(k, v instanceof Number n ? n.intValue() : 0));
            for (Object o : list(m, "deserters")) b.deserters.add(String.valueOf(o));
            b.musterWorld = str(m, "world", "world");
            b.musterX = num(m, "x"); b.musterY = num(m, "y"); b.musterZ = num(m, "z");
            b.purse = num(m, "purse"); b.state = str(m, "state", "AVAILABLE");
            b.foundedDay = (long) num(m, "founded"); b.founderKey = str(m, "founder");
            b.taken = (int) num(m, "taken"); b.honored = (int) num(m, "honored"); b.battlesFought = (int) num(m, "fought");
            b.casualties = (int) num(m, "casualties"); b.defaultsSuffered = (int) num(m, "defaults");
            b.internalMissed = (int) num(m, "internal-missed"); b.captainLastActiveDay = (long) num(m, "captain-active");
            b.actingCaptain = str(m, "acting"); b.captainOfferTo = str(m, "offer-to");
            b.deposeCooldownUntilDay = (long) num(m, "depose-cooldown"); b.deposeCandidate = str(m, "depose-candidate");
            map(m, "depose-votes").forEach((k, v) -> b.deposeVotes.put(k, Boolean.TRUE.equals(v) || "true".equals(String.valueOf(v))));
            for (Object o : list(m, "log")) b.log.add(String.valueOf(o));
            b.seaServiceDays = num(m, "sea-days"); b.hasLandRecord = !Boolean.FALSE.equals(m.get("land-record"));
            b.hulls = (int) num(m, "hulls");
            return b;
        }
    }

    public static final class ContractRec {
        public String id = "";
        public String bandId = "";
        public String type = "GARRISON";       // GARRISON | FIELD_SERVICE | ESCORT | BODYGUARD
        public String hirerKind = "FACTION";   // FACTION | COMPANY | PLAYER
        public String hirerId = "";
        public String hirerName = "";
        public String target = "";             // claim key | enemy faction id | route name | ""
        public String targetName = "";
        public String roe = "SOLDIERS_ONLY";
        public int termDays = 0;
        public long startDay = 0;
        public int daysServed = 0;
        public String state = "ACTIVE";        // ACTIVE | WARNING | VOID | COMPLETED | RELEASED
        public double signingPaid = 0;
        public double dailyWage = 0;
        public double perSoldierDay = 0;
        public int detachment = 0;             // soldiers billed (bodyguard cap applies here)
        public int missedDays = 0;
        public String endedBy = "";
        public String endHow = "";
        public String partyState = "";         // "" | TRAVELING | DEPLOYED | RETURNING (war-party record)
        public int travelDaysLeft = 0;
        public String partyLocation = "";
        public int casualtiesFed = 0;          // band casualties already entered in the Crown ledger for this contract
        public boolean aarFiled = false;
        public String group = "LAND";          // LAND | FLEET (§29.11 fleet contract group)
        public double hullWage = 0;            // daily hull share of the wage (quote split, §29.11)

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id); m.put("band", bandId); m.put("type", type);
            m.put("hirer-kind", hirerKind); m.put("hirer", hirerId); m.put("hirer-name", hirerName);
            m.put("target", target); m.put("target-name", targetName); m.put("roe", roe);
            m.put("term", termDays); m.put("start", startDay); m.put("served", daysServed); m.put("state", state);
            m.put("signing", signingPaid); m.put("wage", dailyWage); m.put("per-soldier", perSoldierDay);
            m.put("detachment", detachment); m.put("missed", missedDays);
            m.put("ended-by", endedBy); m.put("end-how", endHow);
            m.put("party-state", partyState); m.put("travel-left", travelDaysLeft); m.put("party-loc", partyLocation);
            m.put("cas-fed", casualtiesFed); m.put("aar", aarFiled);
            m.put("group", group); m.put("hull-wage", hullWage);
            return m;
        }
        public static ContractRec fromMap(Map<String, Object> m) {
            ContractRec c = new ContractRec();
            c.id = str(m, "id"); c.bandId = str(m, "band"); c.type = str(m, "type", "GARRISON");
            c.hirerKind = str(m, "hirer-kind", "FACTION"); c.hirerId = str(m, "hirer"); c.hirerName = str(m, "hirer-name");
            c.target = str(m, "target"); c.targetName = str(m, "target-name"); c.roe = str(m, "roe", "SOLDIERS_ONLY");
            c.termDays = (int) num(m, "term"); c.startDay = (long) num(m, "start"); c.daysServed = (int) num(m, "served");
            c.state = str(m, "state", "ACTIVE"); c.signingPaid = num(m, "signing"); c.dailyWage = num(m, "wage");
            c.perSoldierDay = num(m, "per-soldier"); c.detachment = (int) num(m, "detachment");
            c.missedDays = (int) num(m, "missed"); c.endedBy = str(m, "ended-by"); c.endHow = str(m, "end-how");
            c.partyState = str(m, "party-state"); c.travelDaysLeft = (int) num(m, "travel-left");
            c.partyLocation = str(m, "party-loc"); c.casualtiesFed = (int) num(m, "cas-fed"); c.aarFiled = Boolean.TRUE.equals(m.get("aar"));
            c.group = str(m, "group", "LAND"); c.hullWage = num(m, "hull-wage");
            return c;
        }
        public boolean live() { return "ACTIVE".equals(state) || "WARNING".equals(state); }
        public long endDay() { return startDay + Math.max(0, termDays); }
    }

    public static final class MemberRec {
        public String player = "";             // uuid
        public String name = "";
        public String bandId = "";
        public double standing = 50;
        public String rank = "RECRUIT";
        public int callsAnswered, callsMissed, battles, contractsCompleted;
        public long joinedDay = 0;
        public String callContract = "";       // contract id of the outstanding call ("" = none)
        public boolean callAnswered = false;
        public String serviceContract = "";    // BAND SERVICE flag: contract the member operates under
        public int breachRecords = 0;          // Justice-readable desertion/breach count (prices in, never bars)
        public boolean loginNotice = false;    // a call/warning waits for the next login

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("player", player); m.put("name", name); m.put("band", bandId); m.put("standing", standing);
            m.put("rank", rank); m.put("answered", callsAnswered); m.put("missed", callsMissed);
            m.put("battles", battles); m.put("completed", contractsCompleted); m.put("joined", joinedDay);
            m.put("call", callContract); m.put("call-answered", callAnswered); m.put("service", serviceContract);
            m.put("breaches", breachRecords); m.put("notice", loginNotice);
            return m;
        }
        public static MemberRec fromMap(Map<String, Object> m) {
            MemberRec r = new MemberRec();
            r.player = str(m, "player"); r.name = str(m, "name"); r.bandId = str(m, "band");
            r.standing = m.get("standing") instanceof Number n ? n.doubleValue() : 50;
            r.rank = str(m, "rank", "RECRUIT"); r.callsAnswered = (int) num(m, "answered"); r.callsMissed = (int) num(m, "missed");
            r.battles = (int) num(m, "battles"); r.contractsCompleted = (int) num(m, "completed");
            r.joinedDay = (long) num(m, "joined"); r.callContract = str(m, "call"); r.callAnswered = Boolean.TRUE.equals(m.get("call-answered"));
            r.serviceContract = str(m, "service"); r.breachRecords = (int) num(m, "breaches"); r.loginNotice = Boolean.TRUE.equals(m.get("notice"));
            return r;
        }
    }

    public static final class EmployerRec {
        public String key = "";                // FACTION:<id> | COMPANY:<id> | PLAYER:<uuid>
        public String name = "";
        public double reputation = 50;
        public int defaults = 0;
        public int honored = 0;
        public List<String> debts = new ArrayList<>();  // "bandId|amount|day|reason" — collectible ledger debts
        public List<String> log = new ArrayList<>();

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", key); m.put("name", name); m.put("reputation", reputation);
            m.put("defaults", defaults); m.put("honored", honored);
            m.put("debts", new ArrayList<>(debts)); m.put("log", new ArrayList<>(log));
            return m;
        }
        public static EmployerRec fromMap(Map<String, Object> m) {
            EmployerRec e = new EmployerRec();
            e.key = str(m, "key"); e.name = str(m, "name");
            e.reputation = m.get("reputation") instanceof Number n ? n.doubleValue() : 50;
            e.defaults = (int) num(m, "defaults"); e.honored = (int) num(m, "honored");
            for (Object o : list(m, "debts")) e.debts.add(String.valueOf(o));
            for (Object o : list(m, "log")) e.log.add(String.valueOf(o));
            return e;
        }
        public double totalDebt() {
            double sum = 0;
            for (String d : debts) { String[] p = d.split("\\|"); if (p.length >= 2) try { sum += Double.parseDouble(p[1]); } catch (NumberFormatException ignored) {} }
            return Math.round(sum * 100.0) / 100.0;
        }
    }

    public static final class OfferRec {
        public String id = "";
        public String bandId = "";
        public String hirerKind = "FACTION";
        public String hirerId = "";
        public String hirerName = "";
        public String type = "GARRISON";
        public String target = "";
        public String targetName = "";
        public String roe = "SOLDIERS_ONLY";
        public int termDays = 0;
        public double signing = 0;
        public double dailyWage = 0;
        public String state = "PENDING";       // PENDING | ACCEPTED | DECLINED | EXPIRED
        public long day = 0;
        public String advice = "";             // captain-math shown as ADVICE (§29.6)

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id); m.put("band", bandId); m.put("hirer-kind", hirerKind); m.put("hirer", hirerId);
            m.put("hirer-name", hirerName); m.put("type", type); m.put("target", target); m.put("target-name", targetName);
            m.put("roe", roe); m.put("term", termDays); m.put("signing", signing); m.put("wage", dailyWage);
            m.put("state", state); m.put("day", day); m.put("advice", advice);
            return m;
        }
        public static OfferRec fromMap(Map<String, Object> m) {
            OfferRec o = new OfferRec();
            o.id = str(m, "id"); o.bandId = str(m, "band"); o.hirerKind = str(m, "hirer-kind", "FACTION");
            o.hirerId = str(m, "hirer"); o.hirerName = str(m, "hirer-name"); o.type = str(m, "type", "GARRISON");
            o.target = str(m, "target"); o.targetName = str(m, "target-name"); o.roe = str(m, "roe", "SOLDIERS_ONLY");
            o.termDays = (int) num(m, "term"); o.signing = num(m, "signing"); o.dailyWage = num(m, "wage");
            o.state = str(m, "state", "PENDING"); o.day = (long) num(m, "day"); o.advice = str(m, "advice");
            return o;
        }
    }

    private final File file;
    public final Map<String, BandRec> bands = new LinkedHashMap<>();
    public final Map<String, ContractRec> contracts = new LinkedHashMap<>();
    public final Map<String, MemberRec> members = new LinkedHashMap<>();       // player uuid -> member
    public final Map<String, EmployerRec> employers = new LinkedHashMap<>();   // employer key -> record
    public final List<OfferRec> offers = new ArrayList<>();
    /** §29.7 Crown seam: "factionId|amount|day|note" — mercenary-casualty exhaustion owed to hirers. */
    public final List<String> crownLedger = new ArrayList<>();
    private int bandSeq = 0, contractSeq = 0, offerSeq = 0;

    public MercenaryStore(File dataFolder) { this.file = new File(dataFolder, "mercenaries.yml"); }

    public String nextBandId() { return "B-" + (++bandSeq); }
    public String nextContractId() { return "MC-" + (++contractSeq); }
    public String nextOfferId() { return "MO-" + (++offerSeq); }

    public BandRec band(String id) { return id == null ? null : bands.get(id); }
    public BandRec bandByName(String name) {
        if (name == null) return null;
        for (BandRec b : bands.values()) if (b.name.equalsIgnoreCase(name.trim())) return b;
        return null;
    }
    public ContractRec contract(String id) { return id == null ? null : contracts.get(id); }
    public ContractRec liveContractOf(String bandId) {
        for (ContractRec c : contracts.values()) if (c.bandId.equals(bandId) && c.live()) return c;
        return null;
    }
    public List<ContractRec> contractsOfHirer(String kind, String id) {
        List<ContractRec> out = new ArrayList<>();
        for (ContractRec c : contracts.values()) if (c.hirerKind.equals(kind) && c.hirerId.equals(id)) out.add(c);
        return out;
    }
    public List<MemberRec> membersOf(String bandId) {
        List<MemberRec> out = new ArrayList<>();
        for (MemberRec m : members.values()) if (m.bandId.equals(bandId)) out.add(m);
        return out;
    }
    public EmployerRec employer(String key, String name, double startReputation) {
        return employers.computeIfAbsent(key, k -> {
            EmployerRec e = new EmployerRec(); e.key = k; e.name = name == null ? "" : name; e.reputation = startReputation; return e;
        });
    }
    /** Total citizen population across all live bands (the §29.3 band-population cap input). */
    public int totalBandPopulation() {
        int n = 0;
        for (BandRec b : bands.values()) if (!"DISSOLVED".equals(b.state)) n += b.roster.size();
        return n;
    }
    public double crownOwed(UUID factionId) {
        double sum = 0;
        String prefix = factionId.toString() + "|";
        for (String e : crownLedger) if (e.startsWith(prefix)) { String[] p = e.split("\\|"); if (p.length >= 2) try { sum += Double.parseDouble(p[1]); } catch (NumberFormatException ignored) {} }
        return Math.round(sum * 100.0) / 100.0;
    }

    public void load() {
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        bandSeq = y.getInt("band-seq", 0); contractSeq = y.getInt("contract-seq", 0); offerSeq = y.getInt("offer-seq", 0);
        for (Map<?, ?> m : y.getMapList("bands")) { BandRec b = BandRec.fromMap(cast(m)); if (!b.id.isBlank()) bands.put(b.id, b); }
        for (Map<?, ?> m : y.getMapList("contracts")) { ContractRec c = ContractRec.fromMap(cast(m)); if (!c.id.isBlank()) contracts.put(c.id, c); }
        for (Map<?, ?> m : y.getMapList("members")) { MemberRec r = MemberRec.fromMap(cast(m)); if (!r.player.isBlank()) members.put(r.player, r); }
        for (Map<?, ?> m : y.getMapList("employers")) { EmployerRec e = EmployerRec.fromMap(cast(m)); if (!e.key.isBlank()) employers.put(e.key, e); }
        for (Map<?, ?> m : y.getMapList("offers")) { OfferRec o = OfferRec.fromMap(cast(m)); if (!o.id.isBlank()) offers.add(o); }
        crownLedger.addAll(y.getStringList("crown-ledger"));
    }

    public void save() throws IOException {
        YamlConfiguration y = new YamlConfiguration();
        y.set("band-seq", bandSeq); y.set("contract-seq", contractSeq); y.set("offer-seq", offerSeq);
        List<Map<String, Object>> bs = new ArrayList<>(); for (BandRec b : bands.values()) bs.add(b.toMap());
        y.set("bands", bs);
        List<Map<String, Object>> cs = new ArrayList<>(); for (ContractRec c : contracts.values()) cs.add(c.toMap());
        y.set("contracts", cs);
        List<Map<String, Object>> ms = new ArrayList<>(); for (MemberRec r : members.values()) ms.add(r.toMap());
        y.set("members", ms);
        List<Map<String, Object>> es = new ArrayList<>(); for (EmployerRec e : employers.values()) es.add(e.toMap());
        y.set("employers", es);
        List<Map<String, Object>> os = new ArrayList<>(); for (OfferRec o : offers) os.add(o.toMap());
        y.set("offers", os);
        y.set("crown-ledger", new ArrayList<>(crownLedger));
        AtomicFiles.saveYaml(y, file);
    }

    static String str(Map<String, Object> m, String k) { Object v = m.get(k); return v == null ? "" : String.valueOf(v); }
    static String str(Map<String, Object> m, String k, String dflt) { String v = str(m, k); return v.isBlank() ? dflt : v; }
    static double num(Map<String, Object> m, String k) { return m.get(k) instanceof Number n ? n.doubleValue() : 0; }
    @SuppressWarnings("unchecked")
    static List<Object> list(Map<String, Object> m, String k) { return m.get(k) instanceof List<?> l ? (List<Object>) l : List.of(); }
    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Map<String, Object> m, String k) {
        if (m.get(k) instanceof Map<?, ?> raw) { Map<String, Object> out = new LinkedHashMap<>(); raw.forEach((a, b) -> out.put(String.valueOf(a), b)); return out; }
        return Map.of();
    }
    private static Map<String, Object> cast(Map<?, ?> m) {
        Map<String, Object> out = new LinkedHashMap<>();
        m.forEach((k, v) -> out.put(String.valueOf(k), v));
        return out;
    }
}
