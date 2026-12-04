package com.argutus.npcs.store;

import com.argutus.npcs.logic.ContributionMath;
import com.argutus.npcs.logic.FactionDirectorMath;
import com.argutus.npcs.logic.GrowthLoopMath;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * Phase 9 persistence (npc-factions.yml): NPC/system-faction control
 * state + the per-faction Director book for BOTH NPC factions and
 * player factions (mandates, postures, briefings, activity log,
 * claim-approval queue, state companies). Map-based, house style —
 * later Phase 9 waves (politics, espionage, mercenaries) read and
 * extend these entries through the public getters/setters; the
 * control-state TRANSITIONS themselves belong to the politics wave,
 * this wave only stores state and defaults it to DIRECTOR.
 */
public final class NpcFactionStore {

    /** One NPC/system faction's Director book. */
    public static final class FactionEntry {
        public String factionId = "";
        public String name = "";
        public String governmentId = "";
        public ContributionMath.Control control = ContributionMath.Control.DIRECTOR;
        /** Director persona slot — the politics wave fills this (BUILDER/MERCHANT/...); empty until then. */
        public String persona = "";
        public long foundedDay = 0;
        public String origin = "";              // SEEDED | SPLINTER | EMERGENT
        public String founderNpcId = "";
        public String capitalRef = "";          // BuildEngine locRef of the capital point
        public GrowthLoopMath.Stage stage = GrowthLoopMath.Stage.SEEDLING;
        public int beds = 0;                    // bed capacity the Director defends (houses raise it)
        public long lastExpansionDay = -1;
        public double spentToday = 0;
        public long spentDay = -1;
        public double soldToday = 0;            // §50 (1.5.15): surplus-sale value banked today (the daily sell ledger)
        public long soldDay = -1;
        public List<String> log = new ArrayList<>();       // "day|text" capped
        // ---- Phase 9 wave 2 (politics / graduation / regency / ideology) ----
        public String leaderName = "";            // current NPC leader citizen name (persona holder)
        public String leaderNpcId = "";
        public long lastLeadershipDay = -1;       // day of the last leadership change / election
        public long graduatedDay = -1;            // day a player reached LEADER (graduation)
        public String leaderPlayer = "";          // graduated player-leader uuid ("" = none)
        public long leaderLastActiveDay = -1;     // last day the graduated leader was seen active
        public boolean abdicated = false;
        public String founderMemorial = "";       // founder record written at graduation
        public double supportFunding = 0;         // accumulated player-funded "support opposition" money
        public String supportFunder = "";         // last funder faction id (attribution/grievance risk)
        public double splitMeter = 0;             // civil-war split pressure 0..1
        public String civilWarWith = "";          // other side's faction id while a civil war runs
        public long civilWarSinceDay = -1;
        public double warExhaustion = 0;          // 0..1, rises daily during civil war
        public long rebelCampDays = -1;           // >=0 while this entry is a rebel camp counting down
        public List<String> alliances = new ArrayList<>();   // "otherFactionId|STANDARD|FULL_PACT|day|score"
        public List<String> proposals = new ArrayList<>();   // officer proposals: "day|playerUuid|KIND|detail"
        public Map<String, String> recognition = new LinkedHashMap<>(); // civilWarPairKey -> recognized factionId (this faction's stance)
        public Map<String, Double> sympathy = new LinkedHashMap<>();    // ideology (government id) -> percent share
        public List<String> campaigns = new ArrayList<>();   // "sourceFactionId|ideology|channel|dailyCost|day"
        public boolean censorship = false;
        public boolean borderControls = false;
        public double counterPropagandaPerDay = 0;
        public String movementStage = "NONE";     // last reported ideology stage of the leading challenger
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("faction", factionId); m.put("name", name); m.put("government", governmentId);
            m.put("control", control.name()); m.put("persona", persona); m.put("founded-day", foundedDay);
            m.put("origin", origin); m.put("founder", founderNpcId); m.put("capital", capitalRef);
            m.put("stage", stage.name()); m.put("beds", beds); m.put("last-expansion-day", lastExpansionDay);
            m.put("spent-today", spentToday); m.put("spent-day", spentDay);
            m.put("sold-today", soldToday); m.put("sold-day", soldDay);
            m.put("log", new ArrayList<>(log));
            m.put("leader-name", leaderName); m.put("leader-npc", leaderNpcId);
            m.put("last-leadership-day", lastLeadershipDay); m.put("graduated-day", graduatedDay);
            m.put("leader-player", leaderPlayer); m.put("leader-last-active-day", leaderLastActiveDay);
            m.put("abdicated", abdicated); m.put("founder-memorial", founderMemorial);
            m.put("support-funding", supportFunding); m.put("support-funder", supportFunder);
            m.put("split-meter", splitMeter); m.put("civil-war-with", civilWarWith);
            m.put("civil-war-since", civilWarSinceDay); m.put("war-exhaustion", warExhaustion);
            m.put("rebel-camp-days", rebelCampDays); m.put("alliances", new ArrayList<>(alliances));
            m.put("proposals", new ArrayList<>(proposals)); m.put("recognition", new LinkedHashMap<>(recognition));
            Map<String, Object> sym = new LinkedHashMap<>(); sympathy.forEach((k, v) -> sym.put(k, v));
            m.put("sympathy", sym); m.put("campaigns", new ArrayList<>(campaigns));
            m.put("censorship", censorship); m.put("border-controls", borderControls);
            m.put("counter-propaganda", counterPropagandaPerDay); m.put("movement-stage", movementStage);
            return m;
        }
        public static FactionEntry fromMap(Map<String, Object> m) {
            FactionEntry e = new FactionEntry();
            e.factionId = String.valueOf(m.getOrDefault("faction", ""));
            e.name = String.valueOf(m.getOrDefault("name", ""));
            e.governmentId = String.valueOf(m.getOrDefault("government", ""));
            try { e.control = ContributionMath.Control.valueOf(String.valueOf(m.getOrDefault("control", "DIRECTOR"))); } catch (Exception ignored) {}
            e.persona = String.valueOf(m.getOrDefault("persona", ""));
            e.foundedDay = m.get("founded-day") instanceof Number n ? n.longValue() : 0;
            e.origin = String.valueOf(m.getOrDefault("origin", ""));
            e.founderNpcId = String.valueOf(m.getOrDefault("founder", ""));
            e.capitalRef = String.valueOf(m.getOrDefault("capital", ""));
            try { e.stage = GrowthLoopMath.Stage.valueOf(String.valueOf(m.getOrDefault("stage", "SEEDLING"))); } catch (Exception ignored) {}
            e.beds = m.get("beds") instanceof Number n ? n.intValue() : 0;
            e.lastExpansionDay = m.get("last-expansion-day") instanceof Number n ? n.longValue() : -1;
            e.spentToday = m.get("spent-today") instanceof Number n ? n.doubleValue() : 0;
            e.spentDay = m.get("spent-day") instanceof Number n ? n.longValue() : -1;
            e.soldToday = m.get("sold-today") instanceof Number n ? n.doubleValue() : 0; // §50: absent (pre-1.5.15 saves) = nothing sold yet
            e.soldDay = m.get("sold-day") instanceof Number n ? n.longValue() : -1;
            if (m.get("log") instanceof List<?> l) for (Object o : l) e.log.add(String.valueOf(o));
            e.leaderName = String.valueOf(m.getOrDefault("leader-name", ""));
            e.leaderNpcId = String.valueOf(m.getOrDefault("leader-npc", ""));
            e.lastLeadershipDay = m.get("last-leadership-day") instanceof Number n ? n.longValue() : -1;
            e.graduatedDay = m.get("graduated-day") instanceof Number n ? n.longValue() : -1;
            e.leaderPlayer = String.valueOf(m.getOrDefault("leader-player", ""));
            e.leaderLastActiveDay = m.get("leader-last-active-day") instanceof Number n ? n.longValue() : -1;
            e.abdicated = Boolean.TRUE.equals(m.get("abdicated"));
            e.founderMemorial = String.valueOf(m.getOrDefault("founder-memorial", ""));
            e.supportFunding = m.get("support-funding") instanceof Number n ? n.doubleValue() : 0;
            e.supportFunder = String.valueOf(m.getOrDefault("support-funder", ""));
            e.splitMeter = m.get("split-meter") instanceof Number n ? n.doubleValue() : 0;
            e.civilWarWith = String.valueOf(m.getOrDefault("civil-war-with", ""));
            e.civilWarSinceDay = m.get("civil-war-since") instanceof Number n ? n.longValue() : -1;
            e.warExhaustion = m.get("war-exhaustion") instanceof Number n ? n.doubleValue() : 0;
            e.rebelCampDays = m.get("rebel-camp-days") instanceof Number n ? n.longValue() : -1;
            if (m.get("alliances") instanceof List<?> l) for (Object o : l) e.alliances.add(String.valueOf(o));
            if (m.get("proposals") instanceof List<?> l) for (Object o : l) e.proposals.add(String.valueOf(o));
            if (m.get("recognition") instanceof Map<?, ?> mp) mp.forEach((k, v) -> e.recognition.put(String.valueOf(k), String.valueOf(v)));
            if (m.get("sympathy") instanceof Map<?, ?> mp) mp.forEach((k, v) -> { if (v instanceof Number n) e.sympathy.put(String.valueOf(k), n.doubleValue()); });
            if (m.get("campaigns") instanceof List<?> l) for (Object o : l) e.campaigns.add(String.valueOf(o));
            e.censorship = Boolean.TRUE.equals(m.get("censorship"));
            e.borderControls = Boolean.TRUE.equals(m.get("border-controls"));
            e.counterPropagandaPerDay = m.get("counter-propaganda") instanceof Number n ? n.doubleValue() : 0;
            e.movementStage = String.valueOf(m.getOrDefault("movement-stage", "NONE"));
            return e;
        }
    }

    /** One PLAYER member's NPC-faction membership book (§25.1–25.6): contribution sources, rank, tenure. */
    public static final class MemberEntry {
        public String factionId = "";
        public String player = "";               // uuid
        public String playerName = "";
        public String rank = "RECRUIT";
        public String townId = "";              // §36 (1.5.0): the player's town assignment ("" = capital)
        public long joinedDay = 0;
        public long lastActiveDay = 0;
        public double taxesPaid = 0;             // last Factions lifetimeContribution reading (delta-accrued)
        public double lastContributionReading = 0;
        public int contractsCompleted = 0;       // remainder-fed counters (see SPEC §28.17)
        public int materialsSupplied = 0;
        public int caravanRuns = 0;
        public int defenseActions = 0;
        public int insiderDread = 0;
        public boolean expelled = false;
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("faction", factionId); m.put("player", player); m.put("name", playerName); m.put("rank", rank);
            m.put("town", townId);
            m.put("joined-day", joinedDay); m.put("last-active-day", lastActiveDay);
            m.put("taxes-paid", taxesPaid); m.put("last-contribution-reading", lastContributionReading);
            m.put("contracts", contractsCompleted); m.put("materials", materialsSupplied);
            m.put("caravans", caravanRuns); m.put("defense", defenseActions);
            m.put("insider-dread", insiderDread); m.put("expelled", expelled);
            return m;
        }
        public static MemberEntry fromMap(Map<String, Object> m) {
            MemberEntry e = new MemberEntry();
            e.factionId = String.valueOf(m.getOrDefault("faction", ""));
            e.player = String.valueOf(m.getOrDefault("player", ""));
            e.playerName = String.valueOf(m.getOrDefault("name", ""));
            e.rank = String.valueOf(m.getOrDefault("rank", "RECRUIT"));
            e.townId = String.valueOf(m.getOrDefault("town", ""));
            e.joinedDay = m.get("joined-day") instanceof Number n ? n.longValue() : 0;
            e.lastActiveDay = m.get("last-active-day") instanceof Number n ? n.longValue() : 0;
            e.taxesPaid = m.get("taxes-paid") instanceof Number n ? n.doubleValue() : 0;
            e.lastContributionReading = m.get("last-contribution-reading") instanceof Number n ? n.doubleValue() : 0;
            e.contractsCompleted = m.get("contracts") instanceof Number n ? n.intValue() : 0;
            e.materialsSupplied = m.get("materials") instanceof Number n ? n.intValue() : 0;
            e.caravanRuns = m.get("caravans") instanceof Number n ? n.intValue() : 0;
            e.defenseActions = m.get("defense") instanceof Number n ? n.intValue() : 0;
            e.insiderDread = m.get("insider-dread") instanceof Number n ? n.intValue() : 0;
            e.expelled = Boolean.TRUE.equals(m.get("expelled"));
            return e;
        }
    }

    /**
     * One ballot (§25.10). The Director administers ballots — opens,
     * counts, publishes — and NEVER casts, alters or pre-fills one:
     * playerBallots is written ONLY by the ballot-cast path.
     */
    public static final class BallotEntry {
        public String id = "";
        public String factionId = "";
        public String kind = "";                 // ELECTION | REFERENDUM | EXPULSION | RECOGNITION | MEDIATION | ALLIANCE | DEMAND
        public String question = "";
        public List<String> options = new ArrayList<>();
        public long openedDay = 0;
        public long closesAtMillis = 0;          // window end (config hours, and always spans a daily reset)
        public boolean open = true;
        public String subject = "";              // expulsion subject player uuid (excluded from this ballot)
        public Map<String, Integer> citizenBlocs = new LinkedHashMap<>();  // option -> citizen votes (population-share blocs)
        public Map<String, String> playerBallots = new LinkedHashMap<>();  // player uuid -> option (one each, changeable)
        public List<String> noticed = new ArrayList<>();                   // players who got the one login notice
        public String resultLine = "";
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id); m.put("faction", factionId); m.put("kind", kind); m.put("question", question);
            m.put("options", new ArrayList<>(options)); m.put("opened-day", openedDay);
            m.put("closes-at", closesAtMillis); m.put("open", open); m.put("subject", subject);
            Map<String, Object> cb = new LinkedHashMap<>(); citizenBlocs.forEach((k, v) -> cb.put(k, v));
            m.put("citizen-blocs", cb); m.put("player-ballots", new LinkedHashMap<>(playerBallots));
            m.put("noticed", new ArrayList<>(noticed)); m.put("result", resultLine);
            return m;
        }
        public static BallotEntry fromMap(Map<String, Object> m) {
            BallotEntry e = new BallotEntry();
            e.id = String.valueOf(m.getOrDefault("id", ""));
            e.factionId = String.valueOf(m.getOrDefault("faction", ""));
            e.kind = String.valueOf(m.getOrDefault("kind", ""));
            e.question = String.valueOf(m.getOrDefault("question", ""));
            if (m.get("options") instanceof List<?> l) for (Object o : l) e.options.add(String.valueOf(o));
            e.openedDay = m.get("opened-day") instanceof Number n ? n.longValue() : 0;
            e.closesAtMillis = m.get("closes-at") instanceof Number n ? n.longValue() : 0;
            e.open = !Boolean.FALSE.equals(m.get("open"));
            e.subject = String.valueOf(m.getOrDefault("subject", ""));
            if (m.get("citizen-blocs") instanceof Map<?, ?> mp) mp.forEach((k, v) -> { if (v instanceof Number n) e.citizenBlocs.put(String.valueOf(k), n.intValue()); });
            if (m.get("player-ballots") instanceof Map<?, ?> mp) mp.forEach((k, v) -> e.playerBallots.put(String.valueOf(k), String.valueOf(v)));
            if (m.get("noticed") instanceof List<?> l) for (Object o : l) e.noticed.add(String.valueOf(o));
            e.resultLine = String.valueOf(m.getOrDefault("result", ""));
            return e;
        }
    }

    /** One faction's Director mandate book (player factions; NPC factions run full-auto and need none). */
    public static final class DirectorEntry {
        public String factionId = "";
        public FactionDirectorMath.Mandate mandate = FactionDirectorMath.Mandate.OFF;
        public GrowthLoopMath.Posture posture = GrowthLoopMath.Posture.MAINTAIN;
        public int populationTarget = 0;
        public double dailyBudgetCap = 500;
        public double actionCap = 250;
        public double requestAutoApproveCap = 50;
        public int stateCompanyMax = 2;
        public double stateCompanyBudgetCap = 1000;
        public List<String> industryWhitelist = new ArrayList<>();
        public List<String> approvedPlan = new ArrayList<>();   // leader-approved building templates (VICEROY queue source)
        public boolean autoPlot = false;   // §25.7 amendment (2026-11-28): leader opt-in, VICEROY only, default OFF
        public boolean autoPlan = false;   // §25.7 amendment (2026-11-28): leader opt-in, VICEROY only, default OFF
        public boolean autoChest = false;  // §25.7 amendment extension (2026-11-28): leader opt-in, VICEROY only, default OFF
        public boolean terraform = true;   // §35 (2026-11-28): site prep — Tyler's ruling is "allow", so default ON (unlike the opt-ins above); leader may switch it off
        public boolean awayWork = true;    // §37 (2026-11-28): self-running NPCs — Tyler's order is "make him do it", so default ON like terraform; leader may switch it off
        public boolean farm = false;       // §76 (1.5.39): faction farms — Tyler's order is "let them farm on my land UNTIL I SAY OTHERWISE": an opt-in, default OFF for every faction; the leader flips it with /npc director farm on|off
        // §41 (1.5.6): the DONOR LEDGER — donor player uuid -> {name, count, first} for citizens
        // GIFTED to this faction via §38 release (see DonorMath). Per-faction by construction:
        // this book belongs to one faction. Absent in pre-1.5.6 saves = an empty ledger (no backfill).
        public Map<String, Object> donors = new LinkedHashMap<>();
        // §71 (1.5.34): the COMPANY DONOR LEDGER — company uuid -> {name, total, gifts, first, ceo, standing}
        // for COIN given to this faction (see CompanyDonorMath), plus the donation ARREARS book
        // ("companyUuid|amount|day" per missed weekly assessment) and the seizure-risk index the
        // soft teeth accrue in this book (Companies 1.3.14 exposes no seizure-risk write seam).
        // Absent in pre-1.5.34 saves = empty ledgers (no backfill).
        public Map<String, Object> companyDonors = new LinkedHashMap<>();
        // §72 (1.5.34): the CONTRIBUTOR LEDGER — player uuid -> {name, value, acts, first, unbonused,
        // net, capday, capused} for PLAYER coin + goods given to this faction (see ContributorMath).
        // PLAYERS only: companies are never bonused (§71's wall) and citizens cannot contribute.
        // Absent in pre-1.5.34 saves = an empty ledger (no backfill).
        public Map<String, Object> contributors = new LinkedHashMap<>();
        public List<String> donationArrears = new ArrayList<>();
        public Map<String, Integer> donationRisk = new LinkedHashMap<>();
        public List<String> briefing = new ArrayList<>();       // latest daily briefing lines
        public List<String> activityLog = new ArrayList<>();    // "day|action|cost|detail|undoKind|undoRef" capped
        public List<String> claimQueue = new ArrayList<>();     // "world,x,z,day" — leader one-click approval ONLY
        public List<String> annexQueue = new ArrayList<>();     // §49 (1.5.14): "townId,day" — Director annex PROPOSALS; leader approval ONLY, never auto-executes
        public double spentToday = 0;
        public long spentDay = -1;
        public double soldToday = 0;            // §50 (1.5.15): surplus-sale value banked today (the daily sell ledger, separate from spent)
        public long soldDay = -1;
        public String lastPauseReason = "";
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("faction", factionId); m.put("mandate", mandate.name()); m.put("posture", posture.name());
            m.put("population-target", populationTarget); m.put("daily-budget-cap", dailyBudgetCap);
            m.put("action-cap", actionCap); m.put("request-cap", requestAutoApproveCap);
            m.put("state-max", stateCompanyMax); m.put("state-budget-cap", stateCompanyBudgetCap);
            m.put("industries", new ArrayList<>(industryWhitelist)); m.put("plan", new ArrayList<>(approvedPlan));
            m.put("auto-plot", autoPlot); m.put("auto-plan", autoPlan); m.put("auto-chest", autoChest);
            m.put("terraform", terraform);
            m.put("away-work", awayWork);
            m.put("farm", farm);
            Map<String, Object> dn = new LinkedHashMap<>();
            donors.forEach((k, v) -> dn.put(k, v instanceof Map<?, ?> e ? new LinkedHashMap<>(cast(e)) : v));
            m.put("donors", dn);
            Map<String, Object> cd = new LinkedHashMap<>();
            companyDonors.forEach((k, v) -> cd.put(k, v instanceof Map<?, ?> e ? new LinkedHashMap<>(cast(e)) : v));
            m.put("company-donors", cd);
            Map<String, Object> cb = new LinkedHashMap<>();
            contributors.forEach((k, v) -> cb.put(k, v instanceof Map<?, ?> e ? deepCopy(cast(e)) : v));
            m.put("contributors", cb);
            m.put("donation-arrears", new ArrayList<>(donationArrears));
            m.put("donation-risk", new LinkedHashMap<>(donationRisk));
            m.put("briefing", new ArrayList<>(briefing)); m.put("log", new ArrayList<>(activityLog));
            m.put("claims", new ArrayList<>(claimQueue)); m.put("annex-queue", new ArrayList<>(annexQueue));
            m.put("spent-today", spentToday); m.put("spent-day", spentDay);
            m.put("sold-today", soldToday); m.put("sold-day", soldDay);
            m.put("pause", lastPauseReason);
            return m;
        }
        public static DirectorEntry fromMap(Map<String, Object> m) {
            DirectorEntry e = new DirectorEntry();
            e.factionId = String.valueOf(m.getOrDefault("faction", ""));
            try { e.mandate = FactionDirectorMath.Mandate.valueOf(String.valueOf(m.getOrDefault("mandate", "OFF"))); } catch (Exception ignored) {}
            try { e.posture = GrowthLoopMath.Posture.valueOf(String.valueOf(m.getOrDefault("posture", "MAINTAIN"))); } catch (Exception ignored) {}
            e.populationTarget = m.get("population-target") instanceof Number n ? n.intValue() : 0;
            e.dailyBudgetCap = m.get("daily-budget-cap") instanceof Number n ? n.doubleValue() : 500;
            e.actionCap = m.get("action-cap") instanceof Number n ? n.doubleValue() : 250;
            e.requestAutoApproveCap = m.get("request-cap") instanceof Number n ? n.doubleValue() : 50;
            e.stateCompanyMax = m.get("state-max") instanceof Number n ? n.intValue() : 2;
            e.stateCompanyBudgetCap = m.get("state-budget-cap") instanceof Number n ? n.doubleValue() : 1000;
            if (m.get("industries") instanceof List<?> l) for (Object o : l) e.industryWhitelist.add(String.valueOf(o));
            if (m.get("plan") instanceof List<?> l) for (Object o : l) e.approvedPlan.add(String.valueOf(o));
            e.autoPlot = Boolean.TRUE.equals(m.get("auto-plot"));
            e.autoPlan = Boolean.TRUE.equals(m.get("auto-plan"));
            e.autoChest = Boolean.TRUE.equals(m.get("auto-chest"));
            e.terraform = !Boolean.FALSE.equals(m.get("terraform")); // §35: absent (pre-1.4.3 saves) = ON, the ruling's default
            e.awayWork = !Boolean.FALSE.equals(m.get("away-work")); // §37: absent (pre-1.5.2 saves) = ON, the order's default
            e.farm = Boolean.TRUE.equals(m.get("farm")); // §76: absent (pre-1.5.39 saves) = OFF, the order's default
            // §41: absent (pre-1.5.6 saves) = an empty ledger — the honour starts clean, never an error.
            if (m.get("donors") instanceof Map<?, ?> dm) dm.forEach((k, v) -> {
                if (v instanceof Map<?, ?> ve) e.donors.put(String.valueOf(k), new LinkedHashMap<>(cast(ve)));
            });
            // §71: absent (pre-1.5.34 saves) = empty company ledgers — honour starts clean, never an error.
            if (m.get("company-donors") instanceof Map<?, ?> dm) dm.forEach((k, v) -> {
                if (v instanceof Map<?, ?> ve) e.companyDonors.put(String.valueOf(k), new LinkedHashMap<>(cast(ve)));
            });
            // §72: absent (pre-1.5.34 saves) = an empty contributor ledger — standing starts clean, never an error.
            if (m.get("contributors") instanceof Map<?, ?> dm) dm.forEach((k, v) -> {
                if (v instanceof Map<?, ?> ve) e.contributors.put(String.valueOf(k), deepCopy(cast(ve)));
            });
            if (m.get("donation-arrears") instanceof List<?> l) for (Object o : l) e.donationArrears.add(String.valueOf(o));
            if (m.get("donation-risk") instanceof Map<?, ?> rm) rm.forEach((k, v) -> {
                if (v instanceof Number n) e.donationRisk.put(String.valueOf(k), n.intValue());
            });
            if (m.get("briefing") instanceof List<?> l) for (Object o : l) e.briefing.add(String.valueOf(o));
            if (m.get("log") instanceof List<?> l) for (Object o : l) e.activityLog.add(String.valueOf(o));
            if (m.get("claims") instanceof List<?> l) for (Object o : l) e.claimQueue.add(String.valueOf(o));
            if (m.get("annex-queue") instanceof List<?> l) for (Object o : l) e.annexQueue.add(String.valueOf(o)); // §49: absent (pre-1.5.14 saves) = no proposals pending
            e.spentToday = m.get("spent-today") instanceof Number n ? n.doubleValue() : 0;
            e.spentDay = m.get("spent-day") instanceof Number n ? n.longValue() : -1;
            e.soldToday = m.get("sold-today") instanceof Number n ? n.doubleValue() : 0; // §50: absent (pre-1.5.15 saves) = nothing sold yet
            e.soldDay = m.get("sold-day") instanceof Number n ? n.longValue() : -1;
            e.lastPauseReason = String.valueOf(m.getOrDefault("pause", ""));
            return e;
        }
    }

    private final File file;
    public final Map<String, FactionEntry> npcFactions = new LinkedHashMap<>();   // factionId -> entry
    public final Map<String, DirectorEntry> directors = new LinkedHashMap<>();    // factionId -> entry (player factions)
    public final Map<String, DirectorEntry> townDirectors = new LinkedHashMap<>(); // §36: "factionId|townId" -> entry (NON-capital towns; the capital uses directors)
    public final List<Map<String, Object>> stateCompanies = new ArrayList<>();    // {company-id, faction-id, form, industry, founded-day}
    public final Map<String, MemberEntry> members = new LinkedHashMap<>();        // "factionId|playerUuid" -> membership book (wave 2)
    public final List<BallotEntry> ballots = new ArrayList<>();                   // open + recently closed ballots (wave 2)
    public boolean seeded = false;
    /** §42 (1.5.7): the capital site survey's spiral cursor — the next candidate index to evaluate. Persisted so the widened search resumes across daily cycles instead of restarting at spawn. Absent in pre-1.5.7 books = 0 (survey starts at the center). */
    public long seedSurveyCursor = 0;

    public MemberEntry member(String factionId, String playerUuid) {
        return members.computeIfAbsent(factionId + "|" + playerUuid, k -> {
            MemberEntry e = new MemberEntry(); e.factionId = factionId; e.player = playerUuid; return e;
        });
    }
    public MemberEntry memberIfPresent(String factionId, String playerUuid) { return members.get(factionId + "|" + playerUuid); }
    public List<MemberEntry> membersOf(String factionId) {
        List<MemberEntry> out = new ArrayList<>();
        for (MemberEntry e : members.values()) if (e.factionId.equals(factionId)) out.add(e);
        return out;
    }
    public List<BallotEntry> openBallots(String factionId) {
        List<BallotEntry> out = new ArrayList<>();
        for (BallotEntry b : ballots) if (b.open && b.factionId.equals(factionId)) out.add(b);
        return out;
    }

    public NpcFactionStore(File dataFolder) { this.file = new File(dataFolder, "npc-factions.yml"); }

    public FactionEntry npcFaction(String factionId) { return npcFactions.get(factionId); }
    public boolean isNpcFaction(String factionId) { return npcFactions.containsKey(factionId); }
    public DirectorEntry directorFor(String factionId) {
        return directors.computeIfAbsent(factionId, k -> { DirectorEntry e = new DirectorEntry(); e.factionId = k; return e; });
    }
    public DirectorEntry directorIfPresent(String factionId) { return directors.get(factionId); }
    /** §36: the Director book of a NON-capital town (the capital's book is {@link #directorFor}). */
    public DirectorEntry townDirectorFor(String factionId, String townId) {
        return townDirectors.computeIfAbsent(factionId + "|" + townId, k -> { DirectorEntry e = new DirectorEntry(); e.factionId = factionId; return e; });
    }
    public DirectorEntry townDirectorIfPresent(String factionId, String townId) { return townDirectors.get(factionId + "|" + townId); }

    public void load() {
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        seeded = y.getBoolean("seeded", false);
        seedSurveyCursor = y.getLong("seed-survey-cursor", 0);
        for (Map<?, ?> m : y.getMapList("npc-factions")) {
            Map<String, Object> mm = cast(m);
            FactionEntry e = FactionEntry.fromMap(mm);
            if (!e.factionId.isBlank()) npcFactions.put(e.factionId, e);
        }
        for (Map<?, ?> m : y.getMapList("directors")) {
            Map<String, Object> mm = cast(m);
            DirectorEntry e = DirectorEntry.fromMap(mm);
            if (!e.factionId.isBlank()) directors.put(e.factionId, e);
        }
        for (Map<?, ?> m : y.getMapList("town-directors")) {
            Map<String, Object> mm = cast(m);
            DirectorEntry e = DirectorEntry.fromMap(mm);
            String key = String.valueOf(mm.getOrDefault("town-key", ""));
            if (!key.isBlank()) townDirectors.put(key, e);
        }
        for (Map<?, ?> m : y.getMapList("state-companies")) stateCompanies.add(cast(m));
        for (Map<?, ?> m : y.getMapList("members")) {
            MemberEntry e = MemberEntry.fromMap(cast(m));
            if (!e.factionId.isBlank() && !e.player.isBlank()) members.put(e.factionId + "|" + e.player, e);
        }
        for (Map<?, ?> m : y.getMapList("ballots")) {
            BallotEntry e = BallotEntry.fromMap(cast(m));
            if (!e.id.isBlank()) ballots.add(e);
        }
    }

    public void save() throws IOException {
        YamlConfiguration y = new YamlConfiguration();
        y.set("seeded", seeded);
        y.set("seed-survey-cursor", seedSurveyCursor);
        List<Map<String, Object>> nf = new ArrayList<>();
        for (FactionEntry e : npcFactions.values()) nf.add(e.toMap());
        y.set("npc-factions", nf);
        List<Map<String, Object>> ds = new ArrayList<>();
        for (DirectorEntry e : directors.values()) ds.add(e.toMap());
        y.set("directors", ds);
        List<Map<String, Object>> td = new ArrayList<>();
        for (var e2 : townDirectors.entrySet()) {
            Map<String, Object> mm = e2.getValue().toMap();
            mm.put("town-key", e2.getKey());
            td.add(mm);
        }
        y.set("town-directors", td);
        y.set("state-companies", stateCompanies);
        List<Map<String, Object>> ms = new ArrayList<>();
        for (MemberEntry e : members.values()) ms.add(e.toMap());
        y.set("members", ms);
        List<Map<String, Object>> bs = new ArrayList<>();
        for (BallotEntry e : ballots) bs.add(e.toMap());
        y.set("ballots", bs);
        AtomicFiles.saveYaml(y, file);
    }

    private static Map<String, Object> cast(Map<?, ?> m) {
        Map<String, Object> out = new LinkedHashMap<>();
        m.forEach((k, v) -> out.put(String.valueOf(k), v));
        return out;
    }

    /** §72: deep copy for nested ledger maps (the contributor netting state is a map inside the entry map). */
    private static Map<String, Object> deepCopy(Map<String, Object> m) {
        Map<String, Object> out = new LinkedHashMap<>();
        m.forEach((k, v) -> out.put(k, v instanceof Map<?, ?> sub ? deepCopy(cast(sub)) : v));
        return out;
    }

    /** Append a capped activity line: "day|action|cost|detail|undoKind|undoRef". */
    public static void logActivity(DirectorEntry e, long day, String action, double cost, String detail, String undoKind, String undoRef) {
        e.activityLog.add(day + "|" + action + "|" + (long) cost + "|" + detail.replace("|", "/") + "|" + undoKind + "|" + undoRef);
        while (e.activityLog.size() > 100) e.activityLog.remove(0);
    }
    public static void logFaction(FactionEntry e, long day, String text) {
        e.log.add(day + "|" + text.replace("|", "/"));
        while (e.log.size() > 100) e.log.remove(0);
    }
}
