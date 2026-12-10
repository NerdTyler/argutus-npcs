package com.argutus.npcs;

import com.argutus.npcs.build.BuildEngine;
import com.argutus.npcs.build.SpawnLocator;
import com.argutus.npcs.hook.CompaniesHook;
import com.argutus.npcs.hook.FactionsHook;
import com.argutus.npcs.hook.FaithHook;
import com.argutus.npcs.hook.NpcEvents;
import com.argutus.npcs.logic.*;
import com.argutus.npcs.model.*;
import com.argutus.npcs.store.EspionageStore;
import com.argutus.npcs.store.IndustryData;
import com.argutus.npcs.store.NpcFactionStore;
import com.argutus.npcs.store.NpcStore;
import com.argutus.npcs.store.PriceBackupStore;
import com.argutus.npcs.store.PropertyData;
import com.argutus.npcs.store.TownStore;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.block.data.Ageable;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ArgutusNpcs runtime (SPEC v1.0.0). Owns NPC records, their Villager
 * entities, the work cycles, the daily 04:00 Detroit processing (wages
 * into purses, food, spending, purse tax, tiers, labor fees, flavor
 * contracts, NPC companies) and the autonomous founding/building
 * triggers Tyler ordered: NPC companies found themselves as soon as
 * the SPEC §18 conditions hold, and town projects start as soon as
 * tier + marked plot + materials allow.
 *
 * Entities are Villagers on BOTH variants in 1.0.0 (professions carry
 * the role visually). The Paper Mannequin route for vanilla citizens
 * is deferred: its 26.3 API surface for persistent managed NPCs was
 * not verifiable against the pinned build in this pass, and shipping
 * an unverified entity type risks the live servers (documented
 * deviation, SPEC §2.3).
 */
public final class NpcManager implements Listener {
    static final List<String> INDUSTRIES = List.of("miner", "woodcutter", "digger", "farmer", "fisher", "hunter");
    private static final Set<String> AUTO_APPROVE_GOVS = Set.of("fascist", "monarchy", "oligarchy", "junta", "technocracy");

    private final JavaPlugin plugin;
    private final NpcStore store;
    final TownStore town;
    final NpcFactionStore phase9;
    private final FactionsHook factions;
    private final CompaniesHook companies;
    private final FaithHook faith;
    private final com.argutus.npcs.hook.CrownHook crown;
    private final com.argutus.npcs.hook.JusticeHook justice;
    final com.argutus.npcs.store.EspionageStore esp;
    final com.argutus.npcs.store.MercenaryStore mercStore;
    private final com.argutus.npcs.hook.MilitaryHook military;
    final com.argutus.npcs.store.ProjectStore projectStore;
    private final com.argutus.npcs.hook.ArtifactsHook artifacts;
    private final com.argutus.npcs.hook.TraditionHook tradition;
    private final com.argutus.npcs.hook.CoreHook core;
    private final java.util.Set<String> traditionFed = new java.util.HashSet<>(); // "faction|deed" already fed this enable
    private MercenaryManager mercenary;
    private CitizenInvestor citizenInvestor;
    private com.argutus.npcs.hook.HookRetryDriver hookDriver;
    private final BuildEngine build;
    private final TownManager towns;
    private final TourismManager tourism; // §63 (1.5.21): secular tourism trips
    private final VillageManager villages; // §64 (1.5.22): village founding + village polities
    private final HealingManager healing; // §66 (1.5.24): injury, healing stations, taverns
    private com.argutus.npcs.build.SiteSurvey.VillageScan lastSurveyVillage; // §64: set by findCapitalLocation
    // §39 (1.5.4, MED-5): the Vault economy is a RetryableHook seam,
    // not an enable-time field — see VaultEconomyHook.
    private final com.argutus.npcs.hook.VaultEconomyHook vaultEconomy;
    // §50/§51 (1.5.15): the DivinityEconomy market seam + the price backup store (snapshots, shadow, §51 ledger).
    private final com.argutus.npcs.hook.MarketPriceHook marketPrices;
    private final PriceBackupStore priceBackup;
    // §56 (1.5.18): the DivinityEconomy TRANSACTION seam (the sell side §50 never had).
    private final com.argutus.npcs.hook.DivinityTradeHook divinityTrade;
    // §56/§57 transients (in-memory only, rebuilt every daily cycle): wages actually paid per
    // town industry today (the revenue ledger's wages line), union locals whose premium missed
    // today, technocracy council premium % per town industry, and the decisions slot the
    // Director is currently running in (warband burst pacing reads it).
    private final Map<String, Double> industryWagesToday = new HashMap<>();
    private final Set<String> unionPremiumMissedToday = new HashSet<>();
    private final Map<String, Integer> councilPremiumCache = new HashMap<>();
    private int currentSlotHour = 4;
    private final com.argutus.npcs.hook.MmoHook mmo; // §M (1.5.36, N-1): ArgutusMmo quest poster seams
    private final com.argutus.npcs.hook.FactionsSubSeams factionsSubSeams;
    private final com.argutus.npcs.hook.CrownSubSeams crownSubSeams;
    // §42 (1.5.7): the shared site survey (capital seeding + §36 town
    // founding) and its per-daily-cycle chunk-generation budget.
    private final com.argutus.npcs.build.SiteSurvey siteSurvey;
    private com.argutus.npcs.logic.SiteSurveyMath.Budget surveyBudget;
    private long surveyBudgetDay = Long.MIN_VALUE;
    private NamespacedKey pdcKey;

    final Map<UUID, NpcRecord> records = new LinkedHashMap<>();
    private final Map<UUID, UUID> entityToRecord = new ConcurrentHashMap<>();
    // §36.7 (1.5.1) spawn grace: record id -> spawn time (millis). In-memory only, never persisted.
    private final Map<UUID, Long> spawnGrace = new ConcurrentHashMap<>();
    private final Map<UUID, Long> nextActionAt = new HashMap<>();
    // §37 (1.5.2): project ids stepped LIVE since the last daily cycle (in-memory only;
    // the per-record half of the no-double-dipping rule is NpcRecord.liveWorked, persisted).
    private final Set<String> liveSteppedProjects = new HashSet<>();
    private final Map<UUID, PopulationTiers.Tier> factionTiers = new HashMap<>();
    private final Random random = new Random();
    // v1.1 state
    private int arrivalsToday = 0;      // caravan/migrant arrivals (plague vectors), consumed by runDaily
    private boolean suppressDirectorFoodStep = false; // §82: set only around runDaily's directorDaily() — the food step already ran in the morning pre-pass
    private String festivalToday = "";  // set by the festivals pass, shown in the hub/gazette

    public NpcManager(JavaPlugin plugin, FactionsHook factions, CompaniesHook companies, FaithHook faith) {
        this.plugin = plugin;
        this.factions = factions;
        this.companies = companies;
        this.faith = faith;
        this.mmo = new com.argutus.npcs.hook.MmoHook(plugin.getLogger());
        this.crown = new com.argutus.npcs.hook.CrownHook(plugin.getLogger());
        this.justice = new com.argutus.npcs.hook.JusticeHook(plugin.getLogger());
        this.esp = new com.argutus.npcs.store.EspionageStore(plugin.getDataFolder());
        this.mercStore = new com.argutus.npcs.store.MercenaryStore(plugin.getDataFolder());
        this.military = new com.argutus.npcs.hook.MilitaryHook(plugin.getLogger());
        this.mercenary = new MercenaryManager(this);
        this.projectStore = new com.argutus.npcs.store.ProjectStore(plugin.getDataFolder());
        this.artifacts = new com.argutus.npcs.hook.ArtifactsHook(plugin.getLogger());
        this.tradition = new com.argutus.npcs.hook.TraditionHook(plugin.getLogger());
        // §35 (1.4.3): the placed-block registry hook — site prep's
        // protection layer (a). In the retry driver like every hook.
        this.core = new com.argutus.npcs.hook.CoreHook(plugin.getLogger());
        // §34 (1.4.2): constructed eagerly (was lazy at the first daily
        // pass) so its MarketHook exists for the hook retry driver.
        this.citizenInvestor = new CitizenInvestor(this);
        // §39 (1.5.4): Vault seam + sub-seam driver adapters (MED-3/4/5, LOW-1).
        this.vaultEconomy = new com.argutus.npcs.hook.VaultEconomyHook(plugin.getLogger());
        this.marketPrices = new com.argutus.npcs.hook.MarketPriceHook(plugin);
        this.divinityTrade = new com.argutus.npcs.hook.DivinityTradeHook(plugin);
        this.priceBackup = new PriceBackupStore(plugin.getDataFolder());
        this.factionsSubSeams = new com.argutus.npcs.hook.FactionsSubSeams(factions);
        this.crownSubSeams = new com.argutus.npcs.hook.CrownSubSeams(this.crown);
        this.store = new NpcStore(plugin.getDataFolder());
        this.town = new TownStore(plugin.getDataFolder());
        this.phase9 = new NpcFactionStore(plugin.getDataFolder());
        this.build = new BuildEngine(plugin, town, factions, companies, core,
                fid -> {
                    var e = phase9.directorIfPresent(fid.toString());
                    return e == null || e.terraform; // §35: no Director entry (NPC factions) = terraform ON, per the ruling's default
                });
        // §68 (1.5.34, §68.4): the seat's runway gate — the Director starts no
        // ruler's seat while the faction's runway is under the §65 threshold
        // (the same config the GrowthLoop gate reads; ≤ 0 disables the gate).
        this.build.setSeatRunwayGate(fid -> {
            int threshold = plugin.getConfig().getInt("director.sustainability-runway-days", 30);
            if (threshold <= 0) return false;
            var gateFaction = factions.byId(fid);
            if (gateFaction == null) return false;
            return dashboardFor(gateFaction, phase9.isNpcFaction(fid.toString())).runwayDays() < threshold;
        });
        this.towns = new TownManager(this); // §36 (1.5.0): multiple towns per faction
        this.tourism = new TourismManager(this); // §63 (1.5.21)
        this.villages = new VillageManager(this); // §64 (1.5.22)
        this.healing = new HealingManager(this); // §66 (1.5.24)
        this.siteSurvey = new com.argutus.npcs.build.SiteSurvey(plugin, factions); // §42 (1.5.7)
    }

    /** §42: the shared site survey (one implementation, two callers — seeding + town founding). */
    public com.argutus.npcs.build.SiteSurvey siteSurvey() { return siteSurvey; }

    /**
     * §42: the per-daily-cycle chunk-generation budget, shared by the
     * seeding survey and the town-founding site checks. Refreshes
     * when the day index turns (the enable-time seeding call and the
     * same day's daily pass share one budget — the cap is a per-day
     * generation bound, not a per-call one).
     */
    public com.argutus.npcs.logic.SiteSurveyMath.Budget surveyBudget() {
        if (surveyBudget == null || surveyBudgetDay != town.dayIndex) {
            surveyBudgetDay = town.dayIndex;
            surveyBudget = new com.argutus.npcs.logic.SiteSurveyMath.Budget(siteSurvey.generationBudgetCap());
            siteSurvey.beginCycle();
        }
        return surveyBudget;
    }

    // ------------------------------------------------------------ v1.1 life stages
    public boolean isChild(NpcRecord r) {
        return plugin.getConfig().getBoolean("generations.enabled", true)
                && r.ageDays() >= 0 && r.ageDays() < plugin.getConfig().getInt("generations.child-days", 6);
    }

    public boolean isElder(NpcRecord r) {
        return r.ageDays() >= plugin.getConfig().getInt("generations.elder-days", 60);
    }

    public BuildEngine build() { return build; }
    public TownManager towns() { return towns; }
    public TourismManager tourism() { return tourism; }
    public VillageManager villages() { return villages; }
    public HealingManager healing() { return healing; }
    public JavaPlugin plugin() { return plugin; }
    public FactionsHook factions() { return factions; }
    public CompaniesHook companies() { return companies; }
    public FaithHook faith() { return faith; }
    public com.argutus.npcs.hook.MmoHook mmo() { return mmo; }
    public com.argutus.npcs.hook.CrownHook crown() { return crown; }
    public com.argutus.npcs.hook.JusticeHook justice() { return justice; }
    public com.argutus.npcs.store.EspionageStore espionage() { return esp; }
    public com.argutus.npcs.store.MercenaryStore mercStore() { return mercStore; }
    public com.argutus.npcs.store.ProjectStore projects() { return projectStore; }
    public com.argutus.npcs.hook.ArtifactsHook artifacts() { return artifacts; }
    public com.argutus.npcs.hook.MilitaryHook military() { return military; }
    public com.argutus.npcs.hook.CoreHook core() { return core; }
    public MercenaryManager mercenary() { return mercenary; }
    public Economy economy() { return vaultEconomy.economy(); }
    public com.argutus.npcs.hook.MarketPriceHook marketPrices() { return marketPrices; }
    public com.argutus.npcs.hook.DivinityTradeHook divinityTrade() { return divinityTrade; }
    public PriceBackupStore priceBackup() { return priceBackup; }
    public Random rng() { return random; }
    public TownStore town() { return town; }

    /**
     * 1.5.36 seam (a) — town factionId re-point sweep for cross-server faction
     * merges (Factions SPEC §U1 §7.2 step 6): when a faction record retires in
     * a merge, every town pointing at the retiring id re-points to the
     * survivor. Exposed for the Factions merge tooling / operator path; towns,
     * citizens and town treasuries are otherwise untouched. Returns the number
     * of towns re-pointed.
     */
    public int repointTownFaction(String retiringFactionId, String survivorFactionId) {
        var res = com.argutus.npcs.logic.TownRepoint.repoint(town.towns, retiringFactionId, survivorFactionId);
        if (res.repointed() > 0) {
            save();
            plugin().getLogger().info("[merge] re-pointed " + res.repointed() + " town(s) from faction "
                    + retiringFactionId + " to survivor " + survivorFactionId + ": " + res.townIds());
        }
        return res.repointed();
    }
    public NpcFactionStore phase9() { return phase9; }
    public Collection<NpcRecord> records() { return records.values(); }

    /**
     * §67 addendum (1.5.26): display names of one faction's LIVING
     * citizens (kind CITIZEN, owned by the faction, not DEAD/QUIT), in
     * record order — the enumeration other plugins' hooks complete
     * from (Tournaments' champion tab-completion had only counts and
     * by-name lookups, re-audit V13). Additive: no existing signature
     * changes; consumers resolve it reflectively and degrade to an
     * empty list against older builds.
     */
    public java.util.List<String> citizenNames(java.util.UUID factionId) {
        return com.argutus.npcs.logic.CitizenRoster.citizenNames(records.values(), factionId);
    }
    public PopulationTiers.Tier tierOf(UUID factionId) { return factionTiers.getOrDefault(factionId, PopulationTiers.Tier.NONE); }

    public void enable() {
        pdcKey = new NamespacedKey(plugin, "npc-id");
        for (NpcRecord r : store.load()) records.put(r.id(), r);
        town.load();
        phase9.load();
        priceBackup.load();
        refreshReferenceBasis(); // §51.7 (1.5.38): the modded-item reference basis, from config into the backup book
        propertyBackfill(); // §52 (1.5.15): pre-existing completed houses mint units + tenant matches on first load
        towns.migrate(); // §36: capital synthesis over the loaded state — stores/projects untouched
        esp.load();
        mercStore.load();
        projectStore.load();
        // §39 (1.5.4, MED-5): no enable-time economy resolution — the
        // VaultEconomyHook re-resolves on use and via the retry driver,
        // so a late-registering provider is picked up mid-session.
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        // Gazette event sink (SPEC §24.1): every theater event also lands in the town event log.
        NpcEvents.EVENT_SINK = parts -> {
            town.events.add(System.currentTimeMillis() + "|" + parts[0] + "|" + parts[1] + "|" + parts[2] + "|" + parts[3]);
            while (town.events.size() > 400) town.events.remove(0);
        };
        // Reconcile: adopt live entities, respawn missing ones in loaded chunks.
        for (World w : Bukkit.getWorlds()) {
            for (Entity e : w.getEntities()) adopt(e);
        }
        // §51.10 (1.5.45): the identity reconciliation sweep runs at enable
        // too — duplicate bodies and pre-§77 orphan zombies left over from
        // before the fix are cleaned up on the first boot that carries it.
        reconcileAllBodies();
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
        Bukkit.getScheduler().runTaskTimer(plugin, this::minuteTick, 1200L, 1200L);
        Bukkit.getScheduler().runTaskLater(plugin, this::seedNpcFactionsIfNeeded, 200L);
        // §34 (1.4.2): the ACTIVE hook retry driver — guarantees the
        // later available() call the lazy hook resolution depends on,
        // so a hook that loses the enable race by seconds still
        // connects on a quiet server (the 1.4.0/1.4.1 hybrid bug).
        hookDriver = new com.argutus.npcs.hook.HookRetryDriver(plugin, retryableHooks(),
                plugin.getConfig().getLong("hooks.retry-interval-ticks", 300L),
                plugin.getConfig().getInt("hooks.retry-max-attempts", 40),
                this::onHookLateConnected);
        hookDriver.start(100L);
        plugin.getLogger().info("ArgutusNpcs runtime live: " + records.size() + " NPC records loaded, "
                + town.npcCompanies.size() + " NPC companies, " + town.projects.size() + " build projects, "
                + town.roads.size() + " roads.");
    }

    public void disable() {
        if (hookDriver != null) hookDriver.stop();
        save();
    }

    /** §34 (1.4.2): every hook in the package, in driver order.
     *  §39 (1.5.4): + the Vault economy seam (MED-5) and the sub-seam
     *  adapters for FactionsHook wave-2/tradition (MED-3/4) and the
     *  CrownHook pretender seam (LOW-1). */
    public java.util.List<com.argutus.npcs.hook.RetryableHook> retryableHooks() {
        return java.util.List.of(factions, companies, faith, crown, justice, artifacts,
                military, tradition, core, citizenInvestor.market(),
                vaultEconomy, factionsSubSeams, crownSubSeams, marketPrices, divinityTrade, mmo);
    }

    /**
     * §34 (1.4.2): a hook that was down at enable just connected.
     * Subsystems that read available() dynamically (Director daily
     * pass, BuildEngine, hub, mercenaries, citizen investing) need
     * nothing — their next call simply succeeds. What WAS deferred at
     * enable is re-run here for the Factions hook: the Phase 9 seed
     * check, plus the same per-faction refresh a fresh citizen hire
     * triggers (tier recalculation, NPC-company founding check, town
     * build auto-start), so town building and NPC companies become
     * active immediately instead of at the next daily pass.
     */
    public void onHookLateConnected(String hookName) {
        if (!"ArgutusFactions".equals(hookName)) return;
        plugin.getLogger().info("ArgutusFactions late connect: re-running deferred Phase 9 seed check "
                + "and per-faction refresh (tiers / NPC companies / town building).");
        seedNpcFactionsIfNeeded();
        for (var f : factions.allFactions()) {
            recalcTier(f);
            checkNpcCompanies(f);
            if (towns.capitalAiEnabled(f.id())) autoStartFor(f);
        }
    }

    public void save() {
        try {
            store.save(new ArrayList<>(records.values()));
            try { projectStore.save(); } catch (Exception ignored) {}
            town.save();
            phase9.save();
            priceBackup.save();
            esp.save();
            mercStore.save();
        } catch (IOException e) {
            plugin.getLogger().warning("Failed to save NPC data: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------ owners / money

    public static String playerKey(UUID u) { return "PLAYER:" + u; }
    public static String factionKey(UUID u) { return "FACTION:" + u; }
    public static String companyKey(UUID u) { return "COMPANY:" + u; }
    public static String bandKey(String bandId) { return "BAND:" + bandId; }

    public String ownerKeyOf(NpcRecord r) {
        return switch (r.ownerType()) {
            case PLAYER -> playerKey(UUID.fromString(r.ownerId()));
            case FACTION -> factionKey(UUID.fromString(r.ownerId()));
            case COMPANY -> companyKey(UUID.fromString(r.ownerId()));
            case BAND -> bandKey(r.ownerId());
        };
    }

    public boolean ownerWithdraw(NpcRecord r, double amount) { return ownerWithdraw(r.ownerType(), r.ownerId(), amount); }

    public boolean ownerWithdraw(OwnerType type, String ownerId, double amount) {
        if (amount <= 0) return true;
        return switch (type) {
            case PLAYER -> {
                if (economy() == null) yield false;
                var op = Bukkit.getOfflinePlayer(UUID.fromString(ownerId));
                yield economy().withdrawPlayer(op, amount).transactionSuccess();
            }
            case FACTION -> factions.available() && factions.treasuryWithdraw(UUID.fromString(ownerId), amount);
            case COMPANY -> companies.available() && companies.companyTreasuryWithdraw(UUID.fromString(ownerId), amount);
            case BAND -> {
                var band = mercStore.band(ownerId);
                if (band == null || band.purse < amount) yield false;
                band.purse = Math.round((band.purse - amount) * 100.0) / 100.0;
                yield true;
            }
        };
    }

    public void ownerDeposit(OwnerType type, String ownerId, double amount) {
        if (amount <= 0) return;
        switch (type) {
            case PLAYER -> {
                if (economy() != null) economy().depositPlayer(Bukkit.getOfflinePlayer(UUID.fromString(ownerId)), amount);
            }
            case FACTION -> { if (factions.available()) factions.treasuryDeposit(UUID.fromString(ownerId), amount); }
            case COMPANY -> { if (companies.available()) companies.companyTreasuryDeposit(UUID.fromString(ownerId), amount); }
            case BAND -> {
                var band = mercStore.band(ownerId);
                if (band != null) band.purse = Math.round((band.purse + amount) * 100.0) / 100.0;
            }
        }
    }

    public double ownerBalance(OwnerType type, String ownerId) {
        return switch (type) {
            case PLAYER -> economy() == null ? 0 : economy().getBalance(Bukkit.getOfflinePlayer(UUID.fromString(ownerId)));
            case FACTION -> {
                var f = factions.available() ? factions.byId(UUID.fromString(ownerId)) : null;
                yield f == null ? 0 : f.treasuryBalance();
            }
            case COMPANY -> {
                var c = companies.available() ? companies.byId(UUID.fromString(ownerId)) : null;
                yield c == null ? 0 : c.treasury();
            }
            case BAND -> {
                var band = mercStore.band(ownerId);
                yield band == null ? 0 : band.purse;
            }
        };
    }

    /** Faction context for an NPC: its owner faction, else the faction owning its anchor claim. */
    public FactionsHook.FactionInfo factionContext(NpcRecord r) {
        if (!factions.available()) return null;
        if (r.ownerType() == OwnerType.FACTION) return factions.byId(UUID.fromString(r.ownerId()));
        Location anchor = BuildEngine.parseLoc(r.anchorRef());
        return anchor == null ? null : factions.claimOwnerAt(anchor);
    }

    /** Theater/gazette event post (bridge + town log via NpcEvents sink). */
    /** Events of record also enter the ANNALS (Core's append-only chronicle) when Core is present. */
    private static final java.util.Set<String> ANNALS_TYPES = java.util.Set.of(
            "MARRIAGE", "DISSOLUTION", "TRANSFER", "EXPELLED", "FOSTERED", "HOSTAGE", "FOSTER_RETURN", "HEIR",
            "MERC_EPITHET", "MERC_CONTRACT", "MERC_CAPTAINCY", "MERC_DESTRUCTION", "MERC_FOUNDED",
            "RELEASED");

    public void postEvent(String type, String detail) {
        com.argutus.npcs.hook.NpcEvents.emit(plugin, type.toLowerCase(), "-", "-", detail);
        fileAnnals(type, detail);
    }

    /**
     * §41 (1.5.6): file an event of record into the ANNALS (Core's
     * append-only chronicle) when its type is chronicle-worthy. Split
     * out of postEvent so paths that emit their own structured
     * NPC_EVENT (the §38 release fires NpcEvents.released with the
     * real npc/actor fields) can chronicle WITHOUT double-posting
     * the gazette line. Best-effort, exactly as postEvent's was.
     */
    private void fileAnnals(String type, String detail) {
        if (!ANNALS_TYPES.contains(type)) return;
        try {
            var core = plugin.getServer().getPluginManager().getPlugin("ArgutusCore");
            if (core != null) core.getClass().getMethod("annals", String.class, String.class).invoke(core, type, detail);
        } catch (Exception ignored) { /* the chronicle is best-effort; the gazette already fired */ }
    }

    public ModifierStack.Result modifiersFor(NpcRecord r) {
        var f = factionContext(r);
        List<Modifiers> layers = new ArrayList<>();
        java.util.List<String> traditionIds = java.util.List.of();
        if (f != null) {
            layers.add(GovNpcModifiers.forGovernment(f.governmentId()));
            layers.add(GovNpcModifiers.forDoctrine(f.doctrineId()));
            // Tradition layer (Factions traditions addendum, channel 2; audit E-2):
            // slotted between doctrine and company, fed by the citizen's faction
            // traditions via the Factions hook. Inert until a faction holds one.
            traditionIds = factions.traditionIdsOf(f.id());
            layers.add(com.argutus.npcs.logic.TraditionModifiers.layerFor(traditionIds,
                    plugin.getConfig().getDouble("traditions.bountiful-harvest-food-draw-mult", 0.9),
                    plugin.getConfig().getDouble("traditions.hall-of-the-dead-strike-speed-mult", 0.9)));
        }
        if (r.ownerType() == OwnerType.COMPANY && companies.available()) {
            var co = companies.byId(UUID.fromString(r.ownerId()));
            if (co != null) {
                String roleIndustry = industryOfRole(r.role());
                layers.add(CompanyNpcModifiers.forIndustryMatch(roleIndustry != null && roleIndustry.equals(co.industry())));
                // Tier approximated from the company's treasury standing in 1.0.0 (Companies
                // exposes no public tier/climate getter to addons — named API gap).
                int tier = co.treasury() >= 5000 ? 3 : co.treasury() >= 2000 ? 2 : co.treasury() >= 500 ? 1 : 0;
                layers.add(CompanyNpcModifiers.forTier(tier));
            }
        }
        double baseRate = plugin.getConfig().getDouble("workers.rate-fraction-of-player", 0.28);
        double baseWage = r.kind() == NpcKind.WORKER
                ? plugin.getConfig().getDouble("workers.base-wage-per-day", 25)
                : plugin.getConfig().getDouble("citizens.daily-wage", 10);
        var res = ModifierStack.resolve(baseRate, baseWage, Traits.byName(r.trait()), r.role().name(), layers);
        // Level bonus: up to +25% rate at the perk cap (config), applied inside the 50% ceiling.
        int perkCap = Math.max(1, plugin.getConfig().getInt("workers.level-perk-cap", 10));
        double levelBonus = Math.min(1.0, (double) LevelCurve.effectiveLevel(r.level(), perkCap) / perkCap)
                * plugin.getConfig().getDouble("workers.level-max-rate-bonus-percent", 25) / 100.0;
        // Dread (fear tactics): rate bonus + strike-speed shift for the owner's NPCs.
        int stacks = dreadStacks(ownerKeyOf(r));
        String gov = f == null ? null : f.governmentId();
        int effThreshold = DreadMath.effectiveThreshold(plugin.getConfig().getInt("dread.threshold", 3), gov);
        double rate = Math.min(0.50, res.rateFraction() * (1.0 + levelBonus) * (1.0 + DreadMath.rateBonus(stacks)));
        double strike = Math.max(0.25, Math.min(2.0, res.strikeSpeedMult() * DreadMath.strikeMult(stacks, effThreshold)));
        double hireFee = res.hireFeeMult() * DreadMath.hireFeeMult(stacks, effThreshold);
        // Outlaw owners: their own people fear them — strikes move 1.5x faster.
        if (r.ownerType() == OwnerType.PLAYER && isOutlaw(UUID.fromString(r.ownerId()))) {
            strike = Math.min(2.0, strike * plugin.getConfig().getDouble("atrocity.outlaw-own-npc-strike-mult", 1.5));
        }
        // v1.1 Education: moves a worker WITHIN the cap, never through it.
        rate = Math.max(0.0, Math.min(0.50, rate * (1.0 + EducationMath.rateBonus(r.education(),
                plugin.getConfig().getDouble("education.rate-bonus-per-tier", 0.03)))));
        // v1.1 Health: through the same capped stack (HealthMath clamps its own band).
        rate = Math.max(0.0, Math.min(0.50, rate * (1.0 + HealthMath.workRateModifier(r.health()))));
        // v1.1 Seasons: winter field farming nearly stops (flag off -> multiplier is exactly 1.0).
        if (r.role() == NpcRole.FARMER) {
            rate = Math.max(0.0, Math.min(0.50, rate
                    * SeasonMath.farmingMultiplier(currentSeason(), seasonsEnabled())));
        }
        // v1.1 Veterans: a veteran in the same household gives a small training aura (cap +10%).
        // Hall of the Dead (traditions addendum): the aura's STRENGTH is +25% for its factions.
        double auraPercent = plugin.getConfig().getDouble("veterans.aura-percent", 5)
                * com.argutus.npcs.logic.TraditionModifiers.veteranAuraMult(traditionIds,
                        plugin.getConfig().getDouble("traditions.hall-of-the-dead-aura-mult", 1.25));
        if (r.ageDays() < plugin.getConfig().getInt("veterans.aura-min-age-days", 45)) {
            for (NpcRecord o : records.values()) {
                if (o != r && o.ownerType() == r.ownerType() && o.ownerId().equals(r.ownerId())
                        && o.ageDays() >= plugin.getConfig().getInt("veterans.aura-min-age-days", 45)
                        && o.state() != NpcState.DEAD && o.state() != NpcState.QUIT) {
                    rate = Math.min(0.50, rate * (1.0 + Math.min(0.10, auraPercent / 100.0)));
                    break;
                }
            }
        }
        return new ModifierStack.Result(rate, res.dailyWage(), res.foodMult(), res.taxMult(), strike, hireFee, res.xpMult(), res.workerCapBonus());
    }

    // ------------------------------------------------------------ atrocity & dread state

    public int dreadStacks(String ownerKey) { return town.dread.getOrDefault(ownerKey, 0); }

    public boolean ownerIsTyrant(String ownerKey, String governmentId) {
        return DreadMath.isTyrant(dreadStacks(ownerKey),
                DreadMath.effectiveTyrantAt(plugin.getConfig().getInt("dread.tyrant-at", 6), governmentId));
    }

    public Map<String, Object> atrocityRecord(UUID player) {
        return town.atrocity.computeIfAbsent(player.toString(), k -> {
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("player", k);
            a.put("infamy", 0);
            a.put("lastDecay", System.currentTimeMillis());
            a.put("outlawUntil", 0L);
            a.put("debt", 0.0);
            a.put("debtOwnerType", "");
            a.put("debtOwnerId", "");
            a.put("killLog", "");
            return a;
        });
    }

    public int infamyOf(UUID player) {
        var a = town.atrocity.get(player.toString());
        if (a == null) return 0;
        int infamy = ((Number) a.getOrDefault("infamy", 0)).intValue();
        long lastDecay = ((Number) a.getOrDefault("lastDecay", System.currentTimeMillis())).longValue();
        return AtrocityMath.decayedInfamy(infamy, lastDecay, System.currentTimeMillis(),
                plugin.getConfig().getInt("atrocity.infamy-decay-days", 7));
    }

    public boolean isOutlaw(UUID player) {
        var a = town.atrocity.get(player.toString());
        if (a == null) return false;
        long until = ((Number) a.getOrDefault("outlawUntil", 0)).longValue();
        return AtrocityMath.outlawActive(until, System.currentTimeMillis()) || infamyOf(player) >= plugin.getConfig().getInt("atrocity.outlaw-infamy", 3);
    }

    /** Record an atrocity: reparation (or debt), infamy, grievance, theater, outlaw escalation. */
    private void recordAtrocity(Player killer, NpcRecord victim) {
        long now = System.currentTimeMillis();
        var a = atrocityRecord(killer.getUniqueId());
        // Halving window: count this killer's kills of the same owner inside the window.
        String ownerKey = victim.ownerType() + ":" + victim.ownerId();
        long windowMs = plugin.getConfig().getLong("atrocity.reparation-window-hours", 1) * 3_600_000L;
        String log = String.valueOf(a.getOrDefault("killLog", ""));
        int prior = 0;
        List<String> kept = new ArrayList<>();
        for (String entry : log.split(";")) {
            if (entry.isBlank()) continue;
            String[] parts = entry.split("@");
            if (parts.length == 2) {
                long t = Long.parseLong(parts[1]);
                if (now - t <= windowMs) {
                    kept.add(entry);
                    if (parts[0].equals(ownerKey)) prior++;
                }
            }
        }
        kept.add(ownerKey + "@" + now);
        a.put("killLog", String.join(";", kept));
        double base = plugin.getConfig().getDouble("atrocity.reparation", 250);
        double due = AtrocityMath.reparation(base, prior);
        boolean paidFull = false;
        if (economy() != null && due > 0) {
            paidFull = economy().withdrawPlayer(killer, due).transactionSuccess();
            if (paidFull) ownerDeposit(victim.ownerType(), victim.ownerId(), due);
        }
        if (!paidFull && due > 0) {
            // Unpaid reparation becomes recorded debt — collected daily, never forgiven.
            double existing = ((Number) a.getOrDefault("debt", 0.0)).doubleValue();
            if (existing <= 0) {
                a.put("debtOwnerType", victim.ownerType().name());
                a.put("debtOwnerId", victim.ownerId());
            }
            a.put("debt", existing + due);
        }
        int infamy = infamyOf(killer.getUniqueId()) + 1;
        a.put("infamy", infamy);
        a.put("lastDecay", now);
        // Grievance: victim faction gains a standing flag against the killer's faction.
        var victimFaction = factionContext(victim);
        var killerFaction = factions.available() ? factions.factionOf(killer.getUniqueId()) : null;
        if (victimFaction != null && killerFaction != null && !victimFaction.id().equals(killerFaction.id())) {
            town.grievances.add(victimFaction.id() + "|" + killerFaction.id() + "|" + now);
        }
        String killerSide = killerFaction == null ? "no faction" : killerFaction.name();
        String victimSide = victimFaction == null ? victim.ownerType().name().toLowerCase() : victimFaction.name();
        NpcEvents.emit(plugin, "died", victim.name(), killer.getName(),
                "ATROCITY: " + killer.getName() + " (" + killerSide + ") murdered civilian " + victim.name()
                        + " of " + victimSide + " — reparation " + (long) due + (paidFull ? " paid" : " owed as debt")
                        + ", infamy " + infamy);
        // Outlaw escalation: fund the bounty from seized debt first (never spawned money).
        if (AtrocityMath.isOutlaw(infamy, plugin.getConfig().getInt("atrocity.outlaw-infamy", 3))) {
            long until = AtrocityMath.outlawUntil(now, plugin.getConfig().getInt("atrocity.outlaw-days", 3));
            a.put("outlawUntil", until);
            double debt = ((Number) a.getOrDefault("debt", 0.0)).doubleValue();
            double bountyAmount = plugin.getConfig().getDouble("atrocity.bounty", 500);
            if (debt >= bountyAmount && !town.bounties.containsKey(killer.getUniqueId().toString())) {
                a.put("debt", debt - bountyAmount);
                town.bounties.put(killer.getUniqueId().toString(), bountyAmount);
                plugin.getLogger().warning(killer.getName() + " is OUTLAW (infamy " + infamy + "); bounty "
                        + (long) bountyAmount + " funded from seized reparation debt.");
            } else {
                plugin.getLogger().warning(killer.getName() + " is OUTLAW (infamy " + infamy + ") for "
                        + plugin.getConfig().getInt("atrocity.outlaw-days", 3) + " days.");
            }
            killer.sendMessage("§cYou are OUTLAW for civilian murders. Desks refuse you, guards hunt you in claims, your own people fear you.");
        }
        save();
    }

    /** Record Dread for an own-civilian kill (fear tactics track). */
    private void recordDread(NpcRecord victim) {
        String key = ownerKeyOf(victim);
        int stacks = dreadStacks(key) + 1;
        town.dread.put(key, stacks);
        var f = factionContext(victim);
        boolean tyrant = ownerIsTyrant(key, f == null ? null : f.governmentId());
        NpcEvents.emit(plugin, "died", victim.name(), "-",
                "PURGE: " + victim.name() + " was executed by their own " + (f == null ? "household" : f.name())
                        + " — Dread now " + stacks + (tyrant ? " (TYRANT)" : ""));
        if (tyrant && victim.ownerType() == OwnerType.FACTION) {
            // Fear is visible across borders: every other faction gains a grievance flag.
            Set<UUID> others = new HashSet<>();
            for (NpcRecord r : records.values()) if (r.ownerType() == OwnerType.FACTION) others.add(UUID.fromString(r.ownerId()));
            others.remove(UUID.fromString(victim.ownerId()));
            for (UUID other : others) {
                town.grievances.add(other + "|" + victim.ownerId() + "|" + System.currentTimeMillis());
            }
        }
        save();
    }

    static String industryOfRole(NpcRole role) {
        return switch (role) {
            case MINER -> "miner";
            case WOODCUTTER -> "woodcutter";
            case DIGGER -> "digger";
            case FARMER -> "farmer";
            case BAKER -> "bakery";
            case FISHER -> "fisher";
            case GUARD -> "hunter";
            default -> null;
        };
    }

    static NpcRole roleOfIndustry(String industry) {
        return switch (industry == null ? "" : industry) {
            case "miner" -> NpcRole.MINER;
            case "woodcutter" -> NpcRole.WOODCUTTER;
            case "digger" -> NpcRole.DIGGER;
            case "farmer" -> NpcRole.FARMER;
            // §40 (1.5.5): "bakery" staffs a BAKER — pre-1.5.5 it fell through
            // to the FARMER default, so a bakery company/town silently got a
            // second farmer and its wheat was never baked.
            case "bakery" -> NpcRole.BAKER;
            case "fisher" -> NpcRole.FISHER;
            case "hunter" -> NpcRole.GUARD;
            default -> NpcRole.FARMER;
        };
    }

    // ------------------------------------------------------------ hiring / firing

    public String hire(Player player, NpcKind kind, NpcRole role) {
        boolean citizensOn = plugin.getConfig().getBoolean("modules.citizens.enabled", false);
        boolean workersOn = plugin.getConfig().getBoolean("modules.workers.enabled", false);
        if (kind == NpcKind.CITIZEN && !citizensOn) return "Citizens module is disabled in config.";
        if (kind == NpcKind.WORKER && !workersOn) return "Workers module is disabled in config.";
        if (isOutlaw(player.getUniqueId())) return "Outlaws cannot hire NPCs until their infamy clears.";
        // Owner: citizens join the player's faction when they have one; workers belong to the player.
        OwnerType ownerType = OwnerType.PLAYER;
        String ownerId = player.getUniqueId().toString();
        FactionsHook.FactionInfo f = factions.available() ? factions.factionOf(player.getUniqueId()) : null;
        if (kind == NpcKind.CITIZEN && f != null) { ownerType = OwnerType.FACTION; ownerId = f.id().toString(); }
        // Caps
        int playerWorkers = 0, factionWorkers = 0, companyWorkers = 0;
        for (NpcRecord r : records.values()) {
            if (r.state() == NpcState.QUIT || r.state() == NpcState.DEAD) continue;
            if (r.ownerType() == OwnerType.PLAYER && r.ownerId().equals(player.getUniqueId().toString()) && r.kind() == NpcKind.WORKER) playerWorkers++;
            if (f != null && r.ownerType() == OwnerType.FACTION && r.ownerId().equals(f.id().toString())) factionWorkers++;
        }
        CapChecks.Caps caps = new CapChecks.Caps(
                plugin.getConfig().getInt("caps.workers-per-player", 3),
                plugin.getConfig().getInt("caps.workers-per-company", 10),
                plugin.getConfig().getInt("caps.workers-per-faction", 10),
                plugin.getConfig().getInt("caps.npcs-per-server", 80));
        if (kind == NpcKind.WORKER) {
            String err = CapChecks.checkWorker(playerWorkers, companyWorkers, factionWorkers, records.size(), caps, "PLAYER");
            if (err != null) return err;
        } else {
            int ownerCitizens = 0;
            for (NpcRecord r : records.values()) if (r.ownerType() == ownerType && r.ownerId().equals(ownerId) && r.kind() == NpcKind.CITIZEN) ownerCitizens++;
            int cap = ownerType == OwnerType.FACTION
                    ? plugin.getConfig().getInt("caps.citizens-per-faction", 20)
                    : plugin.getConfig().getInt("caps.citizens-per-company", 10);
            String err = CapChecks.checkCitizen(ownerCitizens, records.size(), cap, caps.perServer());
            if (err != null) return err;
        }
        // §36: per-town citizen cap on top of the faction/server caps — a faction hire joins the town
        // nearest the hiring player (see townForHire); the cap applies to every town, capital included.
        com.argutus.npcs.model.Town hireTown = null;
        if (kind == NpcKind.CITIZEN && ownerType == OwnerType.FACTION && towns.enabled() && f != null) {
            hireTown = towns.townForHire(f, player.getLocation());
            int townCap = plugin.getConfig().getInt("towns.citizens-per-town", 20);
            if (towns.citizensOfTown(hireTown).size() >= townCap)
                return hireTown.name + " is at its citizen cap (" + townCap + ") — found or grow another town.";
        }
        double fee = kind == NpcKind.WORKER
                ? plugin.getConfig().getDouble("workers.hire-fee", 100)
                : plugin.getConfig().getDouble("citizens.hire-fee", 50);
        // Hazard pay: excess Dread makes people charge more to work for you.
        {
            String hireOwnerKey = ownerType == OwnerType.FACTION ? factionKey(UUID.fromString(ownerId)) : playerKey(player.getUniqueId());
            int effThr = DreadMath.effectiveThreshold(plugin.getConfig().getInt("dread.threshold", 3),
                    f == null ? null : f.governmentId());
            fee = Math.round(fee * DreadMath.hireFeeMult(dreadStacks(hireOwnerKey), effThr) * 100.0) / 100.0;
        }
        if (economy() == null || !economy().withdrawPlayer(player, fee).transactionSuccess()) {
            return "Hiring costs " + fee + " - you cannot afford it (the fee is burned).";
        }
        long seed = random.nextLong();
        String race = Names.pickRace(seed);
        int startAge = 20 + random.nextInt(15);
        NpcRecord r = new NpcRecord(UUID.randomUUID(), kind, role, ownerType, ownerId, Names.pickName(race, seed));
        r.setRace(race);
        r.setAgeDays(startAge);
        r.setCreatedDay(town.dayIndex);
        r.setTrait(Names.pickTrait(seed).name());
        Location loc = player.getLocation();
        r.setAnchorRef(BuildEngine.locRef(loc));
        r.setZoneRef(BuildEngine.locRef(loc));
        r.setWage(kind == NpcKind.WORKER
                ? plugin.getConfig().getDouble("workers.base-wage-per-day", 25)
                : plugin.getConfig().getDouble("citizens.daily-wage", 10));
        if (hireTown != null) r.setTownId(hireTown.capital ? "" : hireTown.id); // §36 town assignment
        records.put(r.id(), r);
        spawn(r);
        save();
        String detail = r.name() + " the " + race + " " + role.name().toLowerCase() + " joined "
                + (ownerType == OwnerType.FACTION && f != null ? f.name() : "your household");
        if (kind == NpcKind.CITIZEN) NpcEvents.citizenJoined(plugin, r.name(), player.getName(), detail);
        else NpcEvents.hired(plugin, r.name(), player.getName(), detail);
        // "As soon as possible": a fresh citizen can tip a faction to Town tier and trigger founding.
        if (f != null) { recalcTier(f); checkNpcCompanies(f); if (towns.capitalAiEnabled(f.id())) autoStartFor(f); }
        return null;
    }

    public void fire(Player actor, NpcRecord r) {
        despawn(r);
        r.setState(NpcState.QUIT);
        records.remove(r.id());
        NpcEvents.fired(plugin, r.name(), actor == null ? "-" : actor.getName(), r.name() + " was dismissed.");
        save();
    }

    // ------------------------------------------------------------ §38 release to the town

    /**
     * §38 (1.5.3) RELEASE TO THE TOWN — the gate check, shared by the
     * command's confirm step, the hub button's arm step and the
     * conversion itself (which re-checks: state may have changed
     * between the two clicks). Returns a player-facing refusal, or
     * null when the release may proceed. Facts are judged by
     * ReleaseMath; the caps count citizens EXACTLY as hire() counts
     * them, so a release is refused at the same numbers a hire is.
     */
    public String releaseCheck(Player player, NpcRecord r) {
        FactionsHook.FactionInfo f = factions.available() ? factions.factionOf(player.getUniqueId()) : null;
        var prisonerEntry = town.prisoners.get(r.id().toString());
        boolean thrall = prisonerEntry != null && Boolean.TRUE.equals(prisonerEntry.get("thrall"));
        int factionCitizens = 0;
        if (f != null) {
            for (NpcRecord o : records.values())
                if (o.ownerType() == OwnerType.FACTION && o.ownerId().equals(f.id().toString()) && o.kind() == NpcKind.CITIZEN) factionCitizens++;
        }
        com.argutus.npcs.model.Town dest = releaseTown(player, r, f);
        int townCitizens = dest != null ? towns.citizensOfTown(dest).size() : 0;
        String code = ReleaseMath.check(
                plugin.getConfig().getBoolean("modules.citizens.enabled", false),
                r.ownerType().name(),
                r.ownerType() == OwnerType.PLAYER && r.ownerId().equals(player.getUniqueId().toString()),
                r.kind().name(), r.state().name(), thrall, isChild(r), r.isAgent(),
                f != null, factionCitizens, plugin.getConfig().getInt("caps.citizens-per-faction", 20),
                towns.enabled(), townCitizens, plugin.getConfig().getInt("towns.citizens-per-town", 20));
        if (code == null) return null;
        return switch (code) {
            case "module-off" -> "The citizens module is disabled — there is no town to release anyone to.";
            case "not-household" -> "Only your own household workers can be released to the town.";
            case "not-owner" -> r.name() + " is not your worker.";
            case "not-a-worker" -> r.name() + " is not a worker — release moves household WORKERS into the town.";
            case "gone" -> r.name() + " is gone (dead, quit or disabled) — the gone keep no allegiance to change.";
            case "prisoner" -> r.name() + " is a prisoner — prisoners are ransomed, freed or executed, never released to a town.";
            case "thrall" -> r.name() + " is a thrall — thralls belong to the warband until freed or escaped.";
            case "child" -> r.name() + " is a child — children stay with their household until they come of age.";
            case "agent" -> r.name() + " is on a posting — recall them through the espionage panel first.";
            case "no-faction" -> "You are not in a faction — a town needs a faction to belong to. Join one first.";
            case "faction-cap" -> (f == null ? "Your faction" : f.name()) + " is at its citizen cap ("
                    + plugin.getConfig().getInt("caps.citizens-per-faction", 20) + ") — a release would push it over.";
            case "town-cap" -> (dest == null ? "The destination town" : dest.name) + " is at its citizen cap ("
                    + plugin.getConfig().getInt("towns.citizens-per-town", 20) + ") — found or grow another town first.";
            default -> "Release refused (" + code + ").";
        };
    }

    /** §38: the town a release lands in — nearest the NPC's anchor (§36 hire rule), capital fallback; null when towns are off. */
    private com.argutus.npcs.model.Town releaseTown(Player player, NpcRecord r, FactionsHook.FactionInfo f) {
        if (f == null || !towns.enabled()) return null;
        Location anchor = BuildEngine.parseLoc(r.anchorRef());
        return towns.townForHire(f, anchor != null ? anchor : player.getLocation());
    }

    /**
     * §38 (1.5.3) RELEASE TO THE TOWN: a member gifts their personal
     * worker to their faction as a citizen — PERMANENTLY (v1 is
     * one-way; both surfaces say so before the confirming click).
     * The record keeps name, race, subrace, trait, level, XP, purse,
     * anchor, zone, personal chest, bed and ROLE — the role becomes
     * its town job (the Director's assignment pass only re-roles
     * RESIDENT citizens, so a released farmer stays a farmer). Pay
     * needs no parallel rule: the daily pass derives the wage base,
     * food draw and admin fee from KIND and draws the money through
     * ownerWithdraw by OWNER — flipping kind + owner lands the
     * record on the faction's rails exactly as a born citizen's,
     * and the stored wage field is reset to the citizen rate to
     * stay truthful for its other readers (prisoners, mercenaries).
     * A released BUILDER works projects at once: the build step and
     * the §37 remote pass both key off ownerType FACTION + role,
     * never off kind. §41 (1.5.6) adds the honour layer on this
     * success path ONLY: the citizen's provenance (gifted-by) is
     * stamped, the receiving faction's donor ledger increments,
     * and the gift enters the Annals — recognition for the donor.
     * Returns an error string, or null on success.
     */
    public String releaseToTown(Player player, NpcRecord r) {
        String err = releaseCheck(player, r);
        if (err != null) return err;
        FactionsHook.FactionInfo f = factions.available() ? factions.factionOf(player.getUniqueId()) : null;
        if (f == null) return "You are not in a faction — a town needs a faction to belong to. Join one first.";
        com.argutus.npcs.model.Town dest = releaseTown(player, r, f);
        r.setOwnerType(OwnerType.FACTION);
        r.setOwnerId(f.id().toString());
        r.setKind(NpcKind.CITIZEN);
        r.setWage(plugin.getConfig().getDouble("citizens.daily-wage", 10));
        if (dest != null) r.setTownId(dest.capital ? "" : dest.id); // capital reads blank, the §36 hire shape
        // §41 (1.5.6): the gift is attributed FOREVER — provenance rides the record itself.
        r.setGiftedBy(player.getUniqueId().toString());
        r.setGiftedByName(player.getName());
        String townName = dest != null ? dest.name : f.name();
        String detail = r.name() + " released to the town by " + player.getName() + " — now a citizen of " + townName + ".";
        String eventDetail = r.name() + " was released to the town by " + player.getName()
                + " — now a citizen of " + townName + " (" + f.name() + ").";
        NpcEvents.released(plugin, r.name(), player.getName(), eventDetail);
        fileAnnals("RELEASED", eventDetail); // §41: a gift of population is an event of record
        var entry = phase9().directorFor(f.id().toString());
        // §41: the DONOR LEDGER increments HERE and nowhere else — a completed release,
        // never an attempt, an arm-click or a refusal (releaseCheck already returned above).
        entry.donors = com.argutus.npcs.logic.DonorMath.recordGift(entry.donors,
                player.getUniqueId().toString(), player.getName());
        NpcFactionStore.logActivity(entry, town.dayIndex, "RELEASED", 0, detail, "", "");
        var npcEntry = phase9().npcFaction(f.id().toString());
        if (npcEntry != null) NpcFactionStore.logFaction(npcEntry, town.dayIndex, detail);
        // Mirror the citizen-hire wake-up: a fresh citizen can tip a tier or complete an industry.
        recalcTier(f);
        checkNpcCompanies(f);
        if (towns.capitalAiEnabled(f.id())) autoStartFor(f);
        save();
        return null;
    }

    /**
     * §41 (1.5.6): a faction's Roll of Honour as formatted lines
     * ("<Title> <name> — <n> gifted", honour order — see DonorMath),
     * read from the faction's Director book. Empty when nobody has
     * gifted this faction a citizen yet. The one formatting source
     * for every surface: Director briefing, TownHub, /town info.
     */
    public List<String> donorRollLines(UUID factionId) {
        var e = phase9().directorIfPresent(factionId.toString());
        if (e == null) return List.of();
        return com.argutus.npcs.logic.DonorMath.rollLines(e.donors);
    }

    // ------------------------------------------------------------ §71 company donations (1.5.34)

    /**
     * §71: a government's donation law — DonationPolicyMath's table
     * is the fallback; every value is overridden key-by-key from
     * config (director.donation-policy.&lt;gov&gt;.posture|
     * assess-pct|floor|cap-pct|landing|credit), the §53 shape.
     */
    private com.argutus.npcs.logic.DonationPolicyMath.Policy donationPolicyOf(String governmentId) {
        String g = governmentId == null ? "" : governmentId.toLowerCase(Locale.ROOT);
        var def = com.argutus.npcs.logic.DonationPolicyMath.defaultPolicy(g);
        String base = "director.donation-policy." + g + ".";
        var posture = def.posture();
        String ps = plugin.getConfig().getString(base + "posture", def.posture().name());
        try { posture = com.argutus.npcs.logic.DonationPolicyMath.Posture.valueOf(ps.trim().toUpperCase(Locale.ROOT)); } catch (RuntimeException ignored) {}
        var landing = def.landing();
        String ls = plugin.getConfig().getString(base + "landing", def.landing().name());
        try { landing = com.argutus.npcs.logic.DonationPolicyMath.Landing.valueOf(ls.trim().toUpperCase(Locale.ROOT)); } catch (RuntimeException ignored) {}
        var credit = def.credit();
        String cs = plugin.getConfig().getString(base + "credit", def.credit().name());
        try { credit = com.argutus.npcs.logic.DonationPolicyMath.Credit.valueOf(cs.trim().toUpperCase(Locale.ROOT)); } catch (RuntimeException ignored) {}
        return new com.argutus.npcs.logic.DonationPolicyMath.Policy(posture,
                plugin.getConfig().getDouble(base + "assess-pct", def.assessPct()),
                plugin.getConfig().getDouble(base + "floor", def.floor()),
                plugin.getConfig().getDouble(base + "cap-pct", def.capPct()),
                landing, credit, def.autoDebit(), def.faithTithe());
    }

    /**
     * §71.3: the government of a company's HOME — the faction
     * owning its HQ claim (Companies' hqClaimKey via the hook,
     * resolved through the Factions claim index). Null HQ key or
     * an unowned claim ⇒ HOMELESS: voluntary rows only, no
     * assessment can reach a company with no seat.
     */
    public String companyHomeGovernment(CompaniesHook.CompanyInfo company) {
        if (company == null) return null;
        String key = company.hqClaimKey() != null ? company.hqClaimKey() : companies.companyHqClaimKey(company.id());
        if (key == null || key.isBlank()) return null;
        UUID owner = factions.factionIdAtClaimKey(key);
        if (owner == null) return null;
        var f = factions.byId(owner);
        return f == null ? null : f.governmentId();
    }

    /** §71.3: the faction owning a company's HQ claim (its home faction), or null when homeless. */
    public UUID companyHomeFaction(CompaniesHook.CompanyInfo company) {
        if (company == null) return null;
        String key = company.hqClaimKey() != null ? company.hqClaimKey() : companies.companyHqClaimKey(company.id());
        if (key == null || key.isBlank()) return null;
        return factions.factionIdAtClaimKey(key);
    }

    /** Land a landed gift per the RECEIVING row: the §52 town pool, or the faction treasury. */
    private boolean landCompanyGift(Town target, UUID factionId, double amount,
                                      com.argutus.npcs.logic.DonationPolicyMath.Policy receiverPolicy) {
        if (receiverPolicy.landing() == com.argutus.npcs.logic.DonationPolicyMath.Landing.POOL) {
            var pool = com.argutus.npcs.store.IndustryData.poolEntry(town.townPools, townKeyOf(target), factionId.toString(), true);
            com.argutus.npcs.store.IndustryData.poolCredit(pool, amount);
            return true;
        }
        return factions.treasuryDeposit(factionId, amount);
    }

    /** Book a completed gift into the receiving faction's company-donor ledger + activity book. */
    private void bookCompanyGift(NpcFactionStore.DirectorEntry entry, CompaniesHook.CompanyInfo company,
                                 double amount, String form, String standing) {
        String ceoName = "";
        if (company.ceo() != null) {
            var ceoPlayer = org.bukkit.Bukkit.getOfflinePlayer(company.ceo());
            ceoName = ceoPlayer.getName() == null ? "" : ceoPlayer.getName();
            if (ceoName.isBlank()) {
                var rec = records.get(company.ceo());
                if (rec != null) ceoName = rec.name();
            }
        }
        entry.companyDonors = com.argutus.npcs.logic.CompanyDonorMath.recordGift(entry.companyDonors,
                company.id().toString(), company.name(), amount, ceoName, standing);
        NpcFactionStore.logActivity(entry, town.dayIndex, "COMPANY_GIFT", amount,
                company.name() + " gave " + com.argutus.npcs.logic.CompanyDonorMath.fmt(amount) + " (" + form + ")", "", "");
    }

    /**
     * §71: the coin verb — a company's CEO gives treasury coin to
     * a TOWN. One manager path for the text (/donate) and GUI
     * (HousingBoard Give) legs. Refusal voice mirrors §56.5's
     * investCompany. A gift forms NO escrow, NO position and NO
     * refund right (§71.7) — the money is the faction's from the
     * moment it lands. Free villages are refused as targets.
     * Paying into a faction the company owes donation arrears to
     * cures those arrears (the assessment-payment path is this
     * same verb, §71.9).
     */
    public String donateCompany(Player p, CompaniesHook.CompanyInfo company, Town t, double amount) {
        if (amount < 1) return "A gift must be worth something — at least 1.";
        if (!companies.available()) return "Companies are not live — company donations are paused.";
        var live = companies.byId(company.id());
        if (live == null) return "That company is gone.";
        if (!p.getUniqueId().equals(live.ceo())) return "Only the leader of " + live.name() + " can commit its treasury.";
        if (t == null || t.dissolved) return "That town is gone.";
        if (t.village || t.factionId == null || t.factionId.isBlank())
            return t.name + " is a free village — companies cannot give to a village. Its leaning is earned by a faction leader's own hand (§64).";
        UUID fid;
        try { fid = UUID.fromString(t.factionId); } catch (IllegalArgumentException e) { return "That town has no faction to receive a gift."; }
        var receiverPolicy = donationPolicyOf(govOf(t));
        if (live.treasury() < amount) return live.name() + "'s treasury cannot cover " + (long) Math.ceil(amount) + ".";
        if (!companies.companyTreasuryWithdraw(live.id(), amount)) return "Payment failed — nothing was given.";
        if (!landCompanyGift(t, fid, amount, receiverPolicy)) {
            companies.companyTreasuryDeposit(live.id(), amount); // landing failed: the gift un-happens whole
            return "The gift could not land — the treasury was refunded and nothing was booked.";
        }
        var entry = phase9().directorFor(fid.toString());
        String standing = receiverPolicy.credit() == com.argutus.npcs.logic.DonationPolicyMath.Credit.TEMPLE
                ? (ceoAdheresToStateFaith(p.getUniqueId(), fid) ? "faithful" : "alms") : null;
        bookCompanyGift(entry, live, amount, com.argutus.npcs.logic.DonationPolicyMath.FORM_COIN, standing);
        double cured = com.argutus.npcs.logic.DonationPolicyMath.arrearsTotal(entry.donationArrears, live.id().toString());
        if (cured > 0 && amount >= cured) entry.donationArrears.removeIf(e ->
                live.id().toString().equals(com.argutus.npcs.logic.DonationPolicyMath.arrearsCompany(e)));
        save();
        String where = receiverPolicy.landing() == com.argutus.npcs.logic.DonationPolicyMath.Landing.POOL
                ? t.name + "'s commons pool" : t.name + "'s faction treasury";
        return "Gave " + (long) Math.ceil(amount) + " from " + live.name() + "'s treasury to " + where
                + ". A gift comes back never — no escrow, no position, no refund."
                + (cured > 0 && amount >= cured ? " Its donation arrears stand cured." : "");
    }

    /**
     * §71.6 THE RECORD SEAM — the exact public signature
     * ArgutusCompanies 1.3.14 resolves reflectively on this manager
     * (CompanyManager.bookCompanyGift → NpcsHook.recordCompanyGift →
     * getMethod("recordCompanyGift", UUID, UUID, double, String)).
     * Companies calls it AFTER its own act completes (a loan
     * write-off's debt has died, a waiver's escrow has refunded):
     * the money already moved on Companies' rails, so this books
     * HONOUR ONLY — the receiving faction's company-donor ledger.
     * Forms are Companies' DonationMath strings: "COIN",
     * "WRITE_OFF", "WAIVER" — anything else (raw goods included)
     * books nothing. Returns false when the booking was refused.
     */
    public boolean recordCompanyGift(UUID factionId, UUID companyId, double amount, String form) {
        if (factionId == null || companyId == null) return false;
        if (!com.argutus.npcs.logic.DonationPolicyMath.countsAsGift(form, amount)) return false;
        var company = companies.available() ? companies.byId(companyId) : null;
        String name = company != null ? company.name() : "A dissolved company";
        var entry = phase9().directorFor(factionId.toString());
        var stub = company != null ? company
                : new CompaniesHook.CompanyInfo(companyId, name, null, "", 0, 0);
        bookCompanyGift(entry, stub, amount, form.trim().toUpperCase(Locale.ROOT), null);
        save();
        return true;
    }

    /** Whether a CEO adheres to a faction's state faith (the Theocracy tithe read). */
    private boolean ceoAdheresToStateFaith(UUID ceo, UUID factionId) {
        if (ceo == null || factionId == null) return false;
        String stateFaith = faith != null && faith.available() ? faith.stateFaithOf(factionId) : null;
        if (stateFaith == null || stateFaith.isBlank()) return false;
        // NPC CEOs read off the Faith npc seam; player CEOs adhere when their own
        // faction IS the receiving faction (their state faith is its faith).
        String npcFaith = faith.faithOfNpc(ceo, null);
        if (npcFaith != null) return stateFaith.equalsIgnoreCase(npcFaith);
        var own = factions.factionOf(ceo);
        return own != null && factionId.equals(own.id());
    }

    /**
     * §71.5: a faction's company roll as formatted lines, framed by
     * the RECEIVING faction's credit row (the provider applies the
     * framing so the text and GUI legs cannot drift). A dissolved
     * company's line persists with a "(dissolved)" marker.
     * Anarchist receivers keep NO roll (activity-log entry only);
     * Collective receivers thank THE COLLECTIVE, not companies.
     */
    public List<String> companyDonorRollLines(UUID factionId) {
        var e = phase9().directorIfPresent(factionId.toString());
        if (e == null || e.companyDonors.isEmpty()) return List.of();
        var f = factions.byId(factionId);
        String gov = f == null || f.governmentId() == null ? "" : f.governmentId();
        var policy = donationPolicyOf(gov);
        if (policy.credit() == com.argutus.npcs.logic.DonationPolicyMath.Credit.NONE) return List.of();
        var roll = com.argutus.npcs.logic.CompanyDonorMath.roll(e.companyDonors);
        if (roll.isEmpty()) return List.of();
        if (policy.credit() == com.argutus.npcs.logic.DonationPolicyMath.Credit.COLLECTIVE) {
            return List.of("The Collective — " + com.argutus.npcs.logic.CompanyDonorMath.fmt(
                    com.argutus.npcs.logic.CompanyDonorMath.rollTotal(e.companyDonors)) + " given to the commons");
        }
        List<String> out = new ArrayList<>();
        for (var g : roll) {
            String line = com.argutus.npcs.logic.CompanyDonorMath.rollEntry(g);
            boolean dissolved = companies.available() && companies.byId(UUID.fromString(g.company())) == null;
            if (dissolved) line += " (dissolved)";
            line = switch (policy.credit()) {
                case STATE_ABSORBED -> line + " — by direction of the State";
                case PERSONAL -> line + (g.ceoName().isBlank() ? "" : " · led by " + g.ceoName()) + " — by royal notice";
                case LOYALTY -> line + (g.ceoName().isBlank() ? "" : " · led by " + g.ceoName()) + " — in loyalty to the liege";
                case TEMPLE -> line + (g.standing().isBlank() ? "" : " · tithe-standing: " + g.standing()) + " — the Temple gives thanks";
                case ANNOUNCED -> line + " — counted a friend of the band";
                case RANKED -> line; // ranked by coin: the roll's own order IS the framing
                default -> line;
            };
            if (com.argutus.npcs.logic.DonationPolicyMath.rollShame(gov)
                    && com.argutus.npcs.logic.DonationPolicyMath.arrearsTotal(e.donationArrears, g.company()) > 0)
                line += " · IN ARREARS";
            out.add(line);
        }
        return out;
    }

    /** §71: a faction's open donation arrears as briefing lines ("<Company> owes <n> in assessed giving"). */
    public List<String> companyDonationArrearsLines(UUID factionId) {
        var e = phase9().directorIfPresent(factionId.toString());
        if (e == null || e.donationArrears.isEmpty()) return List.of();
        Map<String, Double> byCompany = new LinkedHashMap<>();
        for (String a : e.donationArrears)
            byCompany.merge(com.argutus.npcs.logic.DonationPolicyMath.arrearsCompany(a),
                    com.argutus.npcs.logic.DonationPolicyMath.arrearsAmount(a), Double::sum);
        List<String> out = new ArrayList<>();
        for (var en : byCompany.entrySet()) {
            var co = companies.available() ? companies.byId(UUID.fromString(en.getKey())) : null;
            out.add((co != null ? co.name() : "A dissolved company") + " owes "
                    + com.argutus.npcs.logic.CompanyDonorMath.fmt(en.getValue()) + " in assessed giving (arrears)");
        }
        return out;
    }

    // ------------------------------------------------------------ §72 contribution log + loyalty bonuses (1.5.34)

    /**
     * §72.7: a government's loyalty law — LoyaltyBonusMath's table
     * is the fallback; every value is overridden key-by-key from
     * config (director.loyalty-bonus.&lt;gov&gt;.rate|eligibility|
     * destination|adherent-split), the §53/§71 shape. The rate is
     * FLAT 10% (Tyler's settled Q2); the bend is eligibility,
     * destination and the Theocracy adherent split.
     */
    private com.argutus.npcs.logic.LoyaltyBonusMath.Policy loyaltyPolicyOf(String governmentId) {
        String g = governmentId == null ? "" : governmentId.toLowerCase(Locale.ROOT);
        var def = com.argutus.npcs.logic.LoyaltyBonusMath.defaultPolicy(g);
        String base = "director.loyalty-bonus." + g + ".";
        var eligibility = def.eligibility();
        String es = plugin.getConfig().getString(base + "eligibility", def.eligibility().name());
        try { eligibility = com.argutus.npcs.logic.LoyaltyBonusMath.Eligibility.valueOf(es.trim().toUpperCase(Locale.ROOT)); } catch (RuntimeException ignored) {}
        var destination = def.destination();
        String ds = plugin.getConfig().getString(base + "destination", def.destination().name());
        try { destination = com.argutus.npcs.logic.LoyaltyBonusMath.Destination.valueOf(ds.trim().toUpperCase(Locale.ROOT)); } catch (RuntimeException ignored) {}
        return new com.argutus.npcs.logic.LoyaltyBonusMath.Policy(
                plugin.getConfig().getDouble(base + "rate", def.ratePct()),
                eligibility, destination,
                plugin.getConfig().getBoolean(base + "adherent-split", def.adherentSplit()),
                def.framing());
    }

    /**
     * §72.2: the merged Contributions reading — §72 player
     * contributors and §71 company donors in ONE value ordering
     * under the Roll of Honour, each line carrying its species in
     * its verb ("contributed" / "given"). One provider for every
     * surface (TownHub town detail, /town info, Director
     * briefing) so the legs cannot drift (§67 law). Under an
     * Anarchist receiving government no contributor standing is
     * kept, so the player half reads empty by construction; the
     * §71 company half keeps §71's own NONE-credit rule.
     */
    public List<String> contributionRollLines(UUID factionId) {
        var e = phase9().directorIfPresent(factionId.toString());
        if (e == null) return List.of();
        var f = factions.byId(factionId);
        String gov = f == null || f.governmentId() == null ? "" : f.governmentId();
        if (!com.argutus.npcs.logic.LoyaltyBonusMath.keepsStanding(loyaltyPolicyOf(gov))) {
            // Anarchist: no player standing — the merged reading is the §71 half alone,
            // which companyDonorRollLines already suppresses under its NONE credit.
            return List.of();
        }
        return com.argutus.npcs.logic.ContributorMath.mergedLines(e.contributors, e.companyDonors);
    }

    /** §72.6: a ladder crossing is marked where it happens — milestone activity entry + a Director briefing line. Honour at the crossing, coin on the cadence. */
    private void markContributionMilestone(NpcFactionStore.DirectorEntry entry, String playerName, Town t,
                                           double valueBefore, double valueAfter) {
        String before = com.argutus.npcs.logic.ContributorMath.titleFor(valueBefore);
        String after = com.argutus.npcs.logic.ContributorMath.titleFor(valueAfter);
        if (after.isBlank() || after.equals(before)) return;
        String line = "the town marks " + playerName + "'s rise to " + after + " (" + t.name + ")";
        NpcFactionStore.logActivity(entry, town.dayIndex, "CONTRIBUTION_MILESTONE", 0, line, "", "");
        entry.briefing.add("Contribution: " + line + ".");
    }

    /**
     * §72.9 THE PLAYER COIN DOOR — one manager path for the text
     * (/town donate) and GUI (TownHub Donate) legs. Vault-withdraw
     * the player (real money moves or nothing does — §64's law),
     * treasuryDeposit the town's faction, book into contributors
     * at full face value. Minimum 1. Deliberately NOT §71's
     * /donate: that verb acts for the caller's COMPANY, and a CEO
     * giving personally must never blur the species (§71.7).
     * Under an Anarchist receiver the gift lands and is chronicled
     * but NO standing is kept (§72.9's total exception).
     */
    public String donatePlayer(Player p, Town t, double amount) {
        if (t == null || t.dissolved) return "That town is gone.";
        if (amount < 1) return "A gift must be worth something — at least 1.";
        if (t.village || t.factionId == null || t.factionId.isBlank())
            return t.name + " is a free village — a citizen's gift needs a faction town. Its leaning is earned by a faction leader's own hand (§64).";
        UUID fid;
        try { fid = UUID.fromString(t.factionId); } catch (IllegalArgumentException e) { return "That town has no faction to receive a gift."; }
        if (economy() == null) return "No economy is live — player donations are paused.";
        if (economy().getBalance(p) < amount)
            return "Your purse cannot cover " + (long) Math.ceil(amount) + " — nothing was given.";
        var wr = economy().withdrawPlayer(p, amount);
        if (wr == null || !wr.transactionSuccess()) return "Payment failed — nothing was given.";
        if (!factions.treasuryDeposit(fid, amount)) {
            economy().depositPlayer(p, amount); // landing failed: the gift un-happens whole
            return "The gift could not land — your purse was refunded and nothing was booked.";
        }
        var entry = phase9().directorFor(fid.toString());
        boolean keeps = com.argutus.npcs.logic.LoyaltyBonusMath.keepsStanding(loyaltyPolicyOf(govOf(t)));
        if (keeps) {
            double before = com.argutus.npcs.logic.ContributorMath.valueOf(entry.contributors, p.getUniqueId().toString());
            entry.contributors = com.argutus.npcs.logic.ContributorMath.recordCoin(entry.contributors,
                    p.getUniqueId().toString(), p.getName(), amount);
            markContributionMilestone(entry, p.getName(), t, before,
                    com.argutus.npcs.logic.ContributorMath.valueOf(entry.contributors, p.getUniqueId().toString()));
        }
        NpcFactionStore.logActivity(entry, town.dayIndex, "CONTRIBUTION", amount,
                p.getName() + " gave " + com.argutus.npcs.logic.ContributorMath.fmt(amount) + " coin to " + t.name, "", "");
        save();
        return "Gave " + (long) Math.ceil(amount) + " to " + t.name + "'s faction treasury. "
                + (keeps ? "Your standing: " + com.argutus.npcs.logic.ContributorMath.fmt(
                        com.argutus.npcs.logic.ContributorMath.valueOf(entry.contributors, p.getUniqueId().toString())) + " contributed."
                        : "Under anarchy the gift is mutual aid — no standing is kept.");
    }

    // ---- §72.3/§72.5: the goods rail (called by ContributionChestListener — a player's hand only)

    /** Aggregated deposit feedback (§72.10): one chat line per (player, town) per 10-second window. */
    private static final class ContributionFeedback {
        final Map<String, Integer> items = new LinkedHashMap<>();
        double credited;
        boolean unpriced;
        boolean windowOpen;
        String townName = "";
        String factionId = "";
    }
    private final Map<String, ContributionFeedback> contributionFeedback = new HashMap<>();

    private void queueContributionFeedback(Player p, Town t, String material, int count, double credited, boolean priced) {
        String key = p.getUniqueId() + "|" + t.id;
        var acc = contributionFeedback.computeIfAbsent(key, k -> new ContributionFeedback());
        acc.items.merge(material, count, Integer::sum);
        acc.credited += credited;
        if (!priced) acc.unpriced = true;
        acc.townName = t.name;
        acc.factionId = t.factionId;
        if (!acc.windowOpen) {
            acc.windowOpen = true;
            plugin.getServer().getScheduler().runTaskLater(plugin,
                    () -> flushContributionFeedback(p.getUniqueId(), key), 200L); // 10 s
        }
    }

    private void flushContributionFeedback(UUID playerId, String key) {
        var acc = contributionFeedback.remove(key);
        if (acc == null) return;
        Player p = Bukkit.getPlayer(playerId);
        if (p == null) return; // offline: the book already remembers; chat kindness is for the present
        var entry = acc.factionId == null || acc.factionId.isBlank() ? null : phase9().directorIfPresent(acc.factionId);
        double standing = entry == null ? 0
                : com.argutus.npcs.logic.ContributorMath.valueOf(entry.contributors, playerId.toString());
        List<String> parts = new ArrayList<>();
        acc.items.forEach((m, c) -> parts.add(c + "× " + m));
        String line = "§e" + acc.townName + " records your gift: " + String.join(", ", parts)
                + " — worth " + com.argutus.npcs.logic.ContributorMath.fmt(acc.credited)
                + ". §7Your standing: " + com.argutus.npcs.logic.ContributorMath.fmt(standing) + " contributed.";
        if (acc.unpriced) line += " §7(Some of it the market prices at nothing — the town logs it anyway.)";
        p.sendMessage(line);
    }

    /**
     * §72.3–§72.5: book one player deposit of goods into a town's
     * designated store. Valued at DEPOSIT-TIME market value
     * through the §50 layer (live → snapshot shadow → unpriced
     * books 0 and still logs), credited at full reference (NOT
     * the 0.5 export rate), netted by the high-water rule and
     * capped per day. The activity entry books per EVENT; the
     * chat feedback aggregates (§72.10). Under an Anarchist
     * receiver the goods land and feed the town but no record
     * is kept — the chronicle is the only memory.
     */
    public void recordGoodsDeposit(Player p, Town t, String material, int count) {
        if (p == null || t == null || material == null || count <= 0 || t.factionId == null || t.factionId.isBlank()) return;
        UUID fid;
        try { fid = UUID.fromString(t.factionId); } catch (IllegalArgumentException e) { return; }
        var entry = phase9().directorFor(fid.toString());
        String canon = com.argutus.npcs.hook.MarketPriceHook.canonical(material);
        Double ref = marketReference(canon);
        boolean keeps = com.argutus.npcs.logic.LoyaltyBonusMath.keepsStanding(loyaltyPolicyOf(govOf(t)));
        if (!keeps) {
            NpcFactionStore.logActivity(entry, town.dayIndex, "CONTRIBUTION", 0,
                    p.getName() + " stocked " + count + "× " + canon + " into " + t.name + " (mutual aid — no standing kept)", "", "");
            save();
            return;
        }
        String uuid = p.getUniqueId().toString();
        double cap = plugin.getConfig().getDouble("director.contribution.daily-value-cap",
                com.argutus.npcs.logic.ContributorMath.DEFAULT_DAILY_VALUE_CAP);
        double capLeft = com.argutus.npcs.logic.ContributorMath.capRemaining(entry.contributors, uuid, town.dayIndex, cap);
        double prevCapUsed = com.argutus.npcs.logic.ContributorMath.capUsedOn(entry.contributors, uuid, town.dayIndex);
        var net = com.argutus.npcs.logic.ContributorMath.netOf(entry.contributors, uuid, canon);
        var priced = com.argutus.npcs.logic.ContributorMath.depositCredit(net, count, ref == null ? 0 : ref, capLeft);
        double before = com.argutus.npcs.logic.ContributorMath.valueOf(entry.contributors, uuid);
        entry.contributors = com.argutus.npcs.logic.ContributorMath.recordGoods(entry.contributors,
                uuid, p.getName(), canon, priced.net(), priced.creditedValue(), town.dayIndex);
        double after = com.argutus.npcs.logic.ContributorMath.valueOf(entry.contributors, uuid);
        NpcFactionStore.logActivity(entry, town.dayIndex, "CONTRIBUTION", priced.creditedValue(),
                p.getName() + " gave " + count + "× " + canon + " to " + t.name
                        + (ref == null ? " (unpriced — booked at 0)" : " — worth " + com.argutus.npcs.logic.ContributorMath.fmt(priced.creditedValue())), "", "");
        markContributionMilestone(entry, p.getName(), t, before, after);
        // §72.10 notable days: a giver crossing 100 credited in a day earns a briefing line.
        double newCapUsed = com.argutus.npcs.logic.ContributorMath.capUsedOn(entry.contributors, uuid, town.dayIndex);
        if (prevCapUsed < 100 && newCapUsed >= 100)
            entry.briefing.add("Contribution: " + p.getName() + " has given " + com.argutus.npcs.logic.ContributorMath.fmt(newCapUsed)
                    + " in goods today (" + t.name + ").");
        save();
        queueContributionFeedback(p, t, canon, count, priced.creditedValue(), ref != null);
    }

    /**
     * §72.5: book one player withdrawal from a town store into
     * the giver's netting — it NEVER un-books credited value, but
     * the same goods can never earn twice. A withdrawal dropping
     * the net position below its highwater logs a RECLAIMED
     * entry: the book remembers both directions.
     */
    public void recordGoodsWithdrawal(Player p, Town t, String material, int count) {
        if (p == null || t == null || material == null || count <= 0 || t.factionId == null || t.factionId.isBlank()) return;
        UUID fid;
        try { fid = UUID.fromString(t.factionId); } catch (IllegalArgumentException e) { return; }
        var entry = phase9().directorIfPresent(fid.toString());
        if (entry == null) return;
        String canon = com.argutus.npcs.hook.MarketPriceHook.canonical(material);
        String uuid = p.getUniqueId().toString();
        var net = com.argutus.npcs.logic.ContributorMath.netOf(entry.contributors, uuid, canon);
        var res = com.argutus.npcs.logic.ContributorMath.applyWithdrawal(net, count);
        entry.contributors = com.argutus.npcs.logic.ContributorMath.recordWithdrawal(entry.contributors, uuid, canon, res.net());
        if (res.reclaimed())
            NpcFactionStore.logActivity(entry, town.dayIndex, "RECLAIMED", 0,
                    p.getName() + " took " + count + "× " + canon + " back from " + t.name
                            + " — the gift stands on the roll; the same goods cannot be given twice", "", "");
        save();
    }

    /**
     * §72.6–§72.8 THE BONUS BEAT — weekly (dayIndex % 7 == 0),
     * beside the §71 assessment beat in the daily cycle. For each
     * faction book: the receiving government's row governs
     * eligibility + destination; the pool is capped at
     * pool-cap-pct of (treasury − reserve floor); over the pool,
     * ALL payments defer whole; a short §65.5 runway suspends the
     * beat entirely; no payment breaches the reserve floor. The
     * accumulator zeroes ONLY on a successful payment (a failed
     * deposit retries next beat, never double-pays). The
     * Collective row pays the §52 town pool of the capital town
     * and no purse. Companies are NEVER in this population —
     * the engine reads §72's contributors only (§71's wall).
     */
    public void loyaltyBonusDaily() {
        if (!factions.available()) return;
        if (!com.argutus.npcs.logic.LoyaltyBonusMath.bonusWeek(town.dayIndex)) return;
        int runwayThreshold = plugin.getConfig().getInt("director.sustainability-runway-days", 30);
        double poolCapPct = plugin.getConfig().getDouble("director.loyalty-bonus.pool-cap-pct",
                com.argutus.npcs.logic.LoyaltyBonusMath.DEFAULT_POOL_CAP_PCT);
        for (var entry : new ArrayList<>(phase9().directors.values())) {
            if (entry.contributors.isEmpty()) continue;
            UUID fid;
            try { fid = UUID.fromString(entry.factionId); } catch (IllegalArgumentException e) { continue; }
            var f = factions.byId(fid);
            if (f == null) continue;
            var policy = loyaltyPolicyOf(f.governmentId());
            if (!com.argutus.npcs.logic.LoyaltyBonusMath.keepsStanding(policy)) continue; // anarchist: no beat runs
            var dash = dashboardFor(f, phase9().isNpcFaction(entry.factionId));
            if (com.argutus.npcs.logic.LoyaltyBonusMath.suspended(dash.runwayDays(), runwayThreshold)) continue;
            // Judge the whole beat first: totals decide deferral before a single coin moves.
            Map<String, Double> due = new LinkedHashMap<>();
            Map<String, Double> unbonusedAt = new LinkedHashMap<>();
            for (var s : com.argutus.npcs.logic.ContributorMath.roll(entry.contributors)) {
                UUID who;
                try { who = UUID.fromString(s.player()); } catch (IllegalArgumentException e) { continue; }
                var own = factions.factionOf(who);
                boolean member = own != null && fid.equals(own.id());
                if (!com.argutus.npcs.logic.LoyaltyBonusMath.eligible(policy, member)) continue;
                boolean adherent = ceoAdheresToStateFaith(who, fid);
                double bonus = com.argutus.npcs.logic.LoyaltyBonusMath.bonusFor(s.unbonused(), policy, adherent);
                if (bonus > 0) { due.put(s.player(), bonus); unbonusedAt.put(s.player(), s.unbonused()); }
            }
            if (due.isEmpty()) continue;
            double totalDue = due.values().stream().mapToDouble(Double::doubleValue).sum();
            double capPool = com.argutus.npcs.logic.LoyaltyBonusMath.poolCap(dash.treasury(), dash.reserveFloor(), poolCapPct);
            if (!com.argutus.npcs.logic.LoyaltyBonusMath.paysWhole(totalDue, capPool)) continue; // defer ALL, zero NOTHING
            if (com.argutus.npcs.logic.LoyaltyBonusMath.breachesFloor(dash.treasury(), totalDue, dash.reserveFloor())) continue;
            if (policy.destination() == com.argutus.npcs.logic.LoyaltyBonusMath.Destination.POOL) {
                Town capital = town.capitalOf(fid.toString());
                if (capital == null) continue; // nowhere for the commons' thanks to land: defer whole
                var pool = com.argutus.npcs.store.IndustryData.poolEntry(town.townPools, townKeyOf(capital), fid.toString(), true);
                // §72.6 (audit fix, 1.5.34 wave): the pool is paid FROM the faction
                // treasury, exactly like the coin branch below — one withdraw of the
                // whole total BEFORE any credit. A failed withdraw moves nothing:
                // no pool credit, and no contributor's accumulator is zeroed, so
                // the beat retries whole next week (LoyaltyBonusMath.settlePool).
                boolean withdrawn = factions.treasuryWithdraw(fid, totalDue);
                var settlement = com.argutus.npcs.logic.LoyaltyBonusMath.settlePool(dash.treasury(),
                        com.argutus.npcs.store.IndustryData.poolBalance(pool), totalDue, withdrawn);
                if (!settlement.paid()) continue; // cannot pay: stays unbonused, retries next beat
                com.argutus.npcs.store.IndustryData.poolCredit(pool, totalDue);
                for (var en : due.entrySet()) {
                    entry.contributors = com.argutus.npcs.logic.ContributorMath.clearUnbonused(entry.contributors, en.getKey());
                    String name = nameOfContributor(entry, en.getKey());
                    NpcFactionStore.logActivity(entry, town.dayIndex, "CONTRIBUTION_BONUS", en.getValue(),
                            name + "'s loyalty bonus of " + com.argutus.npcs.logic.ContributorMath.fmt(en.getValue())
                                    + " went to " + capital.name + "'s town pool — " + policy.framing(), "", "");
                    tellContributor(en.getKey(), "§e" + capital.name + " thanks you: your loyalty bonus of "
                            + com.argutus.npcs.logic.ContributorMath.fmt(en.getValue()) + " went to the town pool — " + policy.framing() + ".");
                }
                continue;
            }
            // Coin rows: treasury out through the shipped offline-deposit seam (§51's shape).
            for (var en : due.entrySet()) {
                UUID who = UUID.fromString(en.getKey());
                double bonus = en.getValue();
                if (!factions.treasuryWithdraw(fid, bonus)) continue; // cannot pay: stays unbonused, retries next beat
                var res = economy() == null ? null : economy().depositPlayer(Bukkit.getOfflinePlayer(who), bonus);
                if (res == null || !res.transactionSuccess()) {
                    factions.treasuryDeposit(fid, bonus); // the thanks un-happens whole; nothing zeroed
                    continue;
                }
                entry.contributors = com.argutus.npcs.logic.ContributorMath.clearUnbonused(entry.contributors, en.getKey());
                String name = nameOfContributor(entry, en.getKey());
                String detail = name + " received a loyalty bonus of " + com.argutus.npcs.logic.ContributorMath.fmt(bonus)
                        + " — " + policy.framing();
                if ("technocracy".equalsIgnoreCase(f.governmentId())) // §72.7 DATA row: the line prints the formula's inputs
                    detail += " [unbonused " + com.argutus.npcs.logic.ContributorMath.fmt(unbonusedAt.get(en.getKey()))
                            + " × " + com.argutus.npcs.logic.ContributorMath.fmt(
                                    com.argutus.npcs.logic.LoyaltyBonusMath.effectiveRatePct(policy,
                                            ceoAdheresToStateFaith(who, fid))) + "% = "
                            + com.argutus.npcs.logic.ContributorMath.fmt(bonus) + "; pool cap "
                            + com.argutus.npcs.logic.ContributorMath.fmt(capPool) + "]";
                NpcFactionStore.logActivity(entry, town.dayIndex, "CONTRIBUTION_BONUS", bonus, detail, "", "");
                tellContributor(en.getKey(), "§e" + f.name() + " thanks your loyalty: " + com.argutus.npcs.logic.ContributorMath.fmt(bonus)
                        + " — " + policy.framing() + ".");
            }
        }
        save();
    }

    private String nameOfContributor(NpcFactionStore.DirectorEntry entry, String playerUuid) {
        for (var s : com.argutus.npcs.logic.ContributorMath.roll(entry.contributors))
            if (s.player().equals(playerUuid)) return s.name();
        var op = Bukkit.getOfflinePlayer(UUID.fromString(playerUuid));
        return op.getName() == null ? "A contributor" : op.getName();
    }

    /** §72.10: a payment tells the receiver when online; offline, the deposit lands silently and the book entry waits (§51 precedent). */
    private void tellContributor(String playerUuid, String line) {
        Player p = Bukkit.getPlayer(UUID.fromString(playerUuid));
        if (p != null) p.sendMessage(line);
    }

    /**
     * §71.4: the weekly assessment beat — runs inside the daily
     * cycle beside townPoolDaily, judged only on assessment weeks
     * (dayIndex % 7 == 0). Posture reads the company's HOME
     * government; the obligation lands in the home faction's book.
     * Auto-debit rows (collective sweep, technocracy formula) move
     * through Companies' stateLevy seam and book as gifts at once;
     * issued rows (fascist, junta, theocracy tithe) book ARREARS —
     * +5 seizure-risk in this book per missed week (Companies
     * 1.3.14 exposes no seizure-risk write seam; the index lives
     * here until one ships — see SPEC §71) — never a board
     * exclusion. Homeless companies and NPC state companies are
     * never assessed (the rail is player-CEO-shaped, §71.7).
     */
    public void donationAssessmentDaily() {
        if (!companies.available() || !factions.available()) return;
        if (!com.argutus.npcs.logic.DonationPolicyMath.assessmentWeek(town.dayIndex)) return;
        for (var company : companies.allCompanies()) {
            if (company.ceo() == null || records.containsKey(company.ceo())) continue; // NPC state companies do not donate in v1
            String homeGov = companyHomeGovernment(company);
            if (homeGov == null) continue; // homeless: voluntary rows only
            var policy = donationPolicyOf(homeGov);
            if (!com.argutus.npcs.logic.DonationPolicyMath.assessed(policy)) continue;
            UUID homeFaction = companyHomeFaction(company);
            if (homeFaction == null) continue;
            boolean adherent = !policy.faithTithe() || ceoAdheresToStateFaith(company.ceo(), homeFaction);
            double due = com.argutus.npcs.logic.DonationPolicyMath.assessmentAmount(company.treasury(), policy, adherent);
            if (due <= 0) continue;
            var entry = phase9().directorFor(homeFaction.toString());
            if (policy.autoDebit() && com.argutus.npcs.logic.DonationPolicyMath.autoDebitAllowed(homeGov)) {
                if (companies.stateLevy(company.id(), homeGov, due)) {
                    Town cap = town.capitalOf(homeFaction.toString());
                    boolean landed = cap != null && landCompanyGift(cap, homeFaction, due, policy);
                    if (!landed) factions.treasuryDeposit(homeFaction, due); // pool needs a capital town; treasury is the honest fallback
                    bookCompanyGift(entry, company, due, com.argutus.npcs.logic.DonationPolicyMath.FORM_COIN, null);
                    continue;
                }
                // levy refused (old jar / uncovered): fall through to arrears — assessed, not taken.
            }
            if (!com.argutus.npcs.logic.DonationPolicyMath.arrearsBookedOn(entry.donationArrears, company.id().toString(), town.dayIndex)) {
                entry.donationArrears.add(com.argutus.npcs.logic.DonationPolicyMath.arrearsEntry(
                        company.id().toString(), due, town.dayIndex));
                entry.donationRisk.merge(company.id().toString(),
                        com.argutus.npcs.logic.DonationPolicyMath.SEIZURE_RISK_PER_MISS, Integer::sum);
                NpcFactionStore.logActivity(entry, town.dayIndex, "DONATION_ARREARS", due,
                        company.name() + " missed its assessed giving of "
                                + com.argutus.npcs.logic.CompanyDonorMath.fmt(due) + " (" + homeGov + ")", "", "");
            }
        }
        save();
    }

    /** §38: resolve a name for /npc release — the releaser's own household first, then any record (the gate explains the rest). */
    public NpcRecord findForRelease(Player player, String name) {
        NpcRecord any = null;
        for (NpcRecord r : records.values()) {
            if (!r.name().equalsIgnoreCase(name)) continue;
            if (r.ownerType() == OwnerType.PLAYER && r.ownerId().equals(player.getUniqueId().toString())) return r;
            if (any == null) any = r;
        }
        return any;
    }

    // ------------------------------------------------------------ §76 player companies employ NPCs

    /**
     * §76 (1.5.38) THE PLAYER-COMPANY DOOR — the gate check, shared by
     * the command's confirm step, the hub button's arm step and the
     * hire itself (which re-checks: state may have changed between
     * the two clicks). Returns a player-facing refusal, or null when
     * the hire may proceed. Facts are judged by CompanyEmploymentMath;
     * the door company is the player's OWN company, judged through
     * the Companies hook exactly as the rest of the plugin judges
     * companies (companyOf + ceo), with the NPC-company and
     * state-company books excluded by name — those companies hire
     * through their own directors, never through this door.
     */
    /**
     * §84 (1.5.46): the CEO cap exemption — a player whose UUID is
     * listed in caps.unlimited-ceos hires without the
     * caps.workers-per-company cap binding their company, through
     * the §76 door and the §78 Director alike. The list is the
     * whole law: empty (the default) exempts nobody.
     */
    private boolean capExemptCeo(UUID playerId) {
        if (playerId == null) return false;
        for (String s : plugin.getConfig().getStringList("caps.unlimited-ceos")) {
            if (s != null && s.trim().equalsIgnoreCase(playerId.toString())) return true;
        }
        return false;
    }

    public String companyHireCheck(Player player, NpcRecord r) {
        var co = companies.available() ? companies.companyOf(player.getUniqueId()) : null;
        boolean isCeo = co != null && player.getUniqueId().equals(co.ceo());
        var f = factions.available() ? factions.factionOf(player.getUniqueId()) : null;
        String code = com.argutus.npcs.logic.CompanyEmploymentMath.hireCheck(
                companies.available(), isCeo,
                co != null && town.npcCompanies.containsKey(co.id().toString()),
                co != null && phase9.stateCompanies.stream().anyMatch(c -> co.id().toString().equals(String.valueOf(c.get("company-id")))),
                r.ownerType().name(),
                r.ownerType() == OwnerType.PLAYER && r.ownerId().equals(player.getUniqueId().toString()),
                f != null && r.ownerType() == OwnerType.FACTION && r.ownerId().equals(f.id().toString()),
                r.kind().name(), r.role().name(), r.state().name(),
                co == null ? 0 : companyWorkerCount(co.id()),
                plugin.getConfig().getInt("caps.workers-per-company", 10),
                isCeo && capExemptCeo(player.getUniqueId()));
        if (code == null) return null;
        return switch (code) {
            case "companies-off" -> "ArgutusCompanies is not available — company employment is off.";
            case "not-ceo" -> "You are not the CEO of a company — only a company CEO hires through this door.";
            case "npc-company" -> co.name() + " is an NPC company — its own director does its hiring.";
            case "state-company" -> co.name() + " is a state company — its own director does its hiring.";
            case "not-owner" -> r.name() + " is not your worker.";
            case "not-your-faction" -> r.name() + " is not a citizen of your faction.";
            case "not-eligible" -> r.name() + " cannot be hired this way — the door takes your own household WORKERS and your faction's RESIDENT citizens.";
            case "not-active" -> r.name() + " is not active (" + r.state().name().toLowerCase().replace('_', ' ') + ") — only active NPCs can be hired.";
            case "company-cap" -> co.name() + " is at its worker cap (" + plugin.getConfig().getInt("caps.workers-per-company", 10) + ") — release someone first.";
            default -> "Hire refused (" + code + ").";
        };
    }

    /**
     * §76 (1.5.38): hire an NPC into the player's own company. The
     * flip is the NPC-company HIRE's flip — ownerType COMPANY, owner
     * id the company, the Companies-side roster entry added — with
     * ONE named difference: the record KEEPS its role and kind. An
     * NPC company's director hires a resident and re-roles them to
     * the company's industry; a player CEO hires a person — a farmer
     * stays a farmer, a household miner stays a miner. Wages and
     * work need no parallel rule: the daily pass derives the wage
     * from kind and draws it through ownerWithdraw by OWNER, and
     * produce feeds company storage by owner — flipping the owner
     * lands the record on the company's rails exactly as a director
     * hire does. Returns an error string, or null on success.
     */
    public String companyHire(Player player, NpcRecord r) {
        String err = companyHireCheck(player, r);
        if (err != null) return err;
        var co = companies.companyOf(player.getUniqueId());
        hireIntoCompany(r, co.id());
        save();
        return null;
    }

    /** §76/§78: the hire flip itself — owner COMPANY, roster entry added, role and kind untouched. Shared by the manual door and the §78 Director. */
    private void hireIntoCompany(NpcRecord r, UUID companyId) {
        r.setOwnerType(OwnerType.COMPANY);
        r.setOwnerId(companyId.toString());
        companies.addEmployee(companyId, r.id());
        refreshOwnerName(r);
    }

    /** §76: the fire-side gate check — the mirror of {@link #companyHireCheck} for a release. */
    public String companyFireCheck(Player player, NpcRecord r) {
        var co = companies.available() && r.ownerType() == OwnerType.COMPANY
                ? companies.byId(UUID.fromString(r.ownerId())) : null;
        var actorCo = companies.available() ? companies.companyOf(player.getUniqueId()) : null;
        boolean isCeo = co != null && player.getUniqueId().equals(co.ceo());
        var f = factions.available() ? factions.factionOf(player.getUniqueId()) : null;
        String code = com.argutus.npcs.logic.CompanyEmploymentMath.fireCheck(
                companies.available(), isCeo,
                co != null && town.npcCompanies.containsKey(co.id().toString()),
                co != null && phase9.stateCompanies.stream().anyMatch(c -> co.id().toString().equals(String.valueOf(c.get("company-id")))),
                r.ownerType().name(),
                actorCo != null && r.ownerType() == OwnerType.COMPANY && actorCo.id().toString().equals(r.ownerId()),
                f != null, r.state().name());
        if (code == null) return null;
        return switch (code) {
            case "companies-off" -> "ArgutusCompanies is not available — company employment is off.";
            case "not-employed" -> r.name() + " is not a company employee.";
            case "not-your-company" -> r.name() + " does not work for your company.";
            case "not-ceo" -> "Only the company's CEO releases its employees.";
            case "npc-company" -> (co == null ? "That company" : co.name()) + " is an NPC company — its own director does its releasing.";
            case "state-company" -> (co == null ? "That company" : co.name()) + " is a state company — its own director does its releasing.";
            case "gone" -> r.name() + " is gone (dead or quit) — the gone keep no allegiance to change.";
            case "no-faction" -> "You are not in a faction — a released employee becomes a citizen of your faction. Join one first.";
            default -> "Release refused (" + code + ").";
        };
    }

    /**
     * §76 (1.5.38): release an employee of the player's own company
     * back to the player's faction — the NPC-company FIRE / wind-down
     * flip, verbatim in shape: ownerType FACTION, owner id the
     * faction, role RESIDENT when the record was a worker (a citizen
     * hired out of the resident pool is already RESIDENT and keeps
     * everything). The Companies-side roster entry is removed
     * through the mirror seam (CompaniesHook.removeEmployee) — the
     * one place this door is tidier than the director's FIRE, which
     * predates the seam. Returns an error string, or null on success.
     */
    public String companyFire(Player player, NpcRecord r) {
        String err = companyFireCheck(player, r);
        if (err != null) return err;
        var f = factions.factionOf(player.getUniqueId());
        if (f == null) return "You are not in a faction — a released employee becomes a citizen of your faction. Join one first.";
        UUID companyId = UUID.fromString(r.ownerId());
        releaseFromCompany(r, companyId, f.id());
        save();
        return null;
    }

    /** §76/§78: the release flip itself — owner FACTION, RESIDENT when a worker, roster entry removed. Shared by the manual door and the §78 Director's shed. */
    private void releaseFromCompany(NpcRecord r, UUID companyId, UUID factionId) {
        r.setOwnerType(OwnerType.FACTION);
        r.setOwnerId(factionId.toString());
        companies.removeEmployee(companyId, r.id());
        refreshOwnerName(r);
    }

    /** §76: COMPANY-owned record count of one company — the cap's counting, hire-side. */
    public int companyWorkerCount(UUID companyId) {
        int n = 0;
        for (NpcRecord o : records.values())
            if (o.ownerType() == OwnerType.COMPANY && o.ownerId().equals(companyId.toString())) n++;
        return n;
    }

    /**
     * §76: the company the hub's employment buttons speak for — the
     * viewer's own player-founded company when they are its CEO, or
     * null (no company, not CEO, an NPC/state book, or the hook is
     * down). Button visibility only; the hire/fire gates above judge
     * every act for real.
     */
    public CompaniesHook.CompanyInfo playerCompanyCeoOf(Player player) {
        if (!companies.available()) return null;
        var co = companies.companyOf(player.getUniqueId());
        if (co == null || !player.getUniqueId().equals(co.ceo())) return null;
        if (town.npcCompanies.containsKey(co.id().toString())) return null;
        if (phase9.stateCompanies.stream().anyMatch(c -> co.id().toString().equals(String.valueOf(c.get("company-id"))))) return null;
        return co;
    }

    /**
     * §86 (1.5.47): EVERY player-founded company the viewer personally
     * CEOs — the §76 exclusions above (NPC/state books are never a
     * player's staff window) applied over the hook's full company
     * list, so a CEO of several companies gets them all. Empty when
     * the hook is down or the viewer CEOs nothing. The Company Staff
     * window's membership and the hub door's visibility both read this.
     */
    public List<CompaniesHook.CompanyInfo> playerCompaniesCeoOf(Player player) {
        List<CompaniesHook.CompanyInfo> out = new ArrayList<>();
        if (!companies.available()) return out;
        for (var co : companies.allCompanies()) {
            if (!player.getUniqueId().equals(co.ceo())) continue;
            if (town.npcCompanies.containsKey(co.id().toString())) continue;
            if (phase9.stateCompanies.stream().anyMatch(c -> co.id().toString().equals(String.valueOf(c.get("company-id"))))) continue;
            out.add(co);
        }
        return out;
    }

    /**
     * §85 (1.5.47): the display name of a record's owner — the company
     * name or the faction name when the owning hook can resolve it,
     * else null. Callers (the roster's owner line, the /npc list
     * owner segment) render their class fallback on null: a down
     * hook or an unresolvable id degrades the label, never the row.
     */
    public String ownerDisplayName(NpcRecord r) {
        if (r == null) return null;
        try {
            if (r.ownerType() == OwnerType.COMPANY && companies.available()) {
                var co = companies.byId(UUID.fromString(r.ownerId()));
                return co == null ? null : co.name();
            }
            if (r.ownerType() == OwnerType.FACTION && factions.available()) {
                var f = factions.byId(UUID.fromString(r.ownerId()));
                return f == null ? null : f.name();
            }
        } catch (RuntimeException ignored) {}
        return null;
    }

    /** §76: re-apply the entity's display name after an ownership flip that keeps the role (the name carries the owner suffix). */
    private void refreshOwnerName(NpcRecord r) {
        Entity e = entityOf(r);
        if (e instanceof Villager v) v.setCustomName("§e" + r.name() + " §7— " + nameplateRole(r) + ownerSuffix(r));
    }

    /** §76: resolve a name for /npc company — the CEO's own pools first (household, faction citizens, his company's employees), then any record (the gates explain the rest). */
    public NpcRecord findForCompany(Player player, String name) {
        var f = factions.available() ? factions.factionOf(player.getUniqueId()) : null;
        var co = companies.available() ? companies.companyOf(player.getUniqueId()) : null;
        NpcRecord any = null;
        for (NpcRecord r : records.values()) {
            if (!r.name().equalsIgnoreCase(name)) continue;
            if (r.ownerType() == OwnerType.PLAYER && r.ownerId().equals(player.getUniqueId().toString())) return r;
            if (f != null && r.ownerType() == OwnerType.FACTION && r.ownerId().equals(f.id().toString())) return r;
            if (co != null && r.ownerType() == OwnerType.COMPANY && r.ownerId().equals(co.id().toString())) return r;
            if (any == null) any = r;
        }
        return any;
    }

    public Set<String> industriesOfFaction(UUID factionId) {
        Set<String> out = new HashSet<>();
        for (NpcRecord r : records.values()) {
            if (r.ownerType() == OwnerType.FACTION && r.ownerId().equals(factionId.toString())) {
                String ind = industryOfRole(r.role());
                if (ind != null) out.add(ind);
            }
        }
        if (companies.available()) {
            for (var co : companies.allCompanies()) {
                // industries present if any faction citizen works for a company of that industry — approximated
                // by NPC companies headquartered in this faction (bookkeeping).
            }
        }
        for (Map<String, Object> c : town.npcCompanies.values()) {
            if (factionId.toString().equals(String.valueOf(c.get("faction-id")))) out.add(String.valueOf(c.get("industry")));
        }
        return out;
    }

    // ------------------------------------------------------------ entities

    private void adopt(Entity e) {
        if (pdcKey == null) return;
        String id = e.getPersistentDataContainer().get(pdcKey, PersistentDataType.STRING);
        if (id == null) return;
        try {
            UUID rid = UUID.fromString(id);
            if (records.containsKey(rid)) entityToRecord.put(e.getUniqueId(), rid);
        } catch (IllegalArgumentException ignored) {}
    }

    @EventHandler
    public void onChunkLoad(org.bukkit.event.world.ChunkLoadEvent e) {
        for (Entity ent : e.getChunk().getEntities()) adopt(ent);
        // §51.10 (1.5.45): reconcile every record this chunk touches —
        // a body in it carrying their identity, or their anchor in it —
        // BEFORE the respawn pass below judges anyone missing. A record
        // whose body stands in this chunk (or any loaded chunk of this
        // world) is not missing, however it got there.
        {
            java.util.Set<UUID> touched = new java.util.HashSet<>();
            for (Entity ent : e.getChunk().getEntities()) {
                if (!(ent instanceof Villager) && !(ent instanceof org.bukkit.entity.ZombieVillager)) continue;
                UUID rid = entityToRecord.get(ent.getUniqueId());
                if (rid == null) rid = recordIdOfEntity(ent);
                if (rid == null) { NpcRecord byName = nameLinkedRecord(ent); if (byName != null) rid = byName.id(); }
                if (rid != null) touched.add(rid);
            }
            for (NpcRecord r : records.values()) {
                Location anchor = BuildEngine.parseLoc(r.anchorRef());
                if (anchor != null && anchor.getWorld() != null && anchor.getWorld().equals(e.getWorld())
                        && (anchor.getBlockX() >> 4) == e.getChunk().getX() && (anchor.getBlockZ() >> 4) == e.getChunk().getZ()) {
                    touched.add(r.id());
                }
            }
            for (UUID rid : touched) {
                NpcRecord r = records.get(rid);
                if (r != null) reconcileBodies(r, e.getWorld().getEntities());
            }
        }
        // Respawn records anchored in this chunk whose entity is missing.
        for (NpcRecord r : records.values()) {
            if (r.state() == NpcState.QUIT || r.state() == NpcState.DEAD || r.state() == NpcState.DISABLED) continue;
            if (r.touring()) continue; // §63 (1.5.21): away on a tourism trip — the road holds them until they return
            Location anchor = BuildEngine.parseLoc(r.anchorRef());
            if (anchor != null && anchor.getWorld().equals(e.getWorld())
                    && (anchor.getBlockX() >> 4) == e.getChunk().getX() && (anchor.getBlockZ() >> 4) == e.getChunk().getZ()
                    && !entityToRecord.containsValue(r.id())) {
                spawn(r);
            }
        }
    }

    public Entity entityOf(NpcRecord r) {
        for (var e : entityToRecord.entrySet()) {
            if (e.getValue().equals(r.id())) {
                Entity ent = Bukkit.getEntity(e.getKey());
                if (ent != null && !ent.isDead()) return ent;
            }
        }
        return null;
    }

    public void spawn(NpcRecord r) {
        // §83 (1.5.46): a zombie existence is NEVER re-bodied as a
        // living villager by any spawn road (chunk-load respawn,
        // recall, relocation). Its zombie body is its body; the
        // only road back to a villager is the deliberate cure.
        if (r.zombie()) return;
        Location loc = BuildEngine.parseLoc(r.anchorRef());
        if (loc == null || loc.getWorld() == null) return;
        if (entityOf(r) != null) return;
        // §51.10 (1.5.45): NEVER mint a second body. The entity map only
        // indexes loaded, linked bodies — a record whose body stands in a
        // loaded chunk without linkage (a pre-§77 orphan, a body the map
        // lost) is invisible to entityOf, and the old guard happily spawned
        // over it. The identity scan sees every loaded body in the anchor's
        // world on any identity road (UUID or display name); any match
        // blocks the spawn and hands the record to reconciliation instead
        // (which links a villager — or, §83, marks a zombie-only match as
        // a zombie existence whose zombie body stands as linked).
        if (com.argutus.npcs.logic.BodyReconcileMath.spawnBlocked(
                bodyFacts(r, identityBodies(r, loc.getWorld().getEntities())))) {
            reconcileBodies(r, loc.getWorld().getEntities());
            return;
        }
        // §36.7 (1.5.1): EVERY NPC materialises through here (hire, chunk-load respawn,
        // migration/exploration arrival, births, seeding, recall, capture/release, band
        // musters, town relocation) — resolve a safe standing cell first, never a wall.
        loc = SpawnLocator.resolveSafe(loc, spawnSafetyRadius());
        Villager v = (Villager) loc.getWorld().spawnEntity(loc, EntityType.VILLAGER);
        v.setPersistent(true);
        v.setRemoveWhenFarAway(false);
        if (isChild(r)) v.setBaby(); else v.setAdult();
        v.setProfession(professionFor(r.role()));
        String title = FestivalCalendar.veteranTitle(Math.max(0, r.ageDays()),
                plugin.getConfig().getInt("generations.elder-days", 60),
                plugin.getConfig().getInt("veterans.ancient-at-days", 120));
        v.setCustomName("§e" + r.name() + (title.isBlank() ? "" : " §6" + title) + " §7— " + nameplateRole(r) + ownerSuffix(r));
        v.setCustomNameVisible(true);
        v.getPersistentDataContainer().set(pdcKey, PersistentDataType.STRING, r.id().toString());
        ItemStack tool = toolFor(r.role());
        if (tool != null) v.getEquipment().setItemInMainHand(tool);
        entityToRecord.put(v.getUniqueId(), r.id());
        r.setEntityRef(v.getUniqueId().toString());
        if (spawnGraceSeconds() > 0) spawnGrace.put(r.id(), System.currentTimeMillis());
    }

    public void despawn(NpcRecord r) {
        spawnGrace.remove(r.id());
        Entity e = entityOf(r);
        if (e != null) { entityToRecord.remove(e.getUniqueId()); e.remove(); }
        r.setEntityRef("");
    }

    // ------------------------------------------------------------ §77 zombie immunity & cure (1.5.38)

    /**
     * §77 (1.5.38) ZOMBIE IMMUNITY: a managed NPC's villager body can
     * never be infected into a zombie villager. Vanilla conversion
     * runs through EntityTransformEvent; the verdict (ZombieGuardMath)
     * cancels any transform whose result is a zombie villager when the
     * source entity is linked to a record — by the entity map, or by
     * the record id stamped in the entity's persistent data (the stamp
     * is the linkage that survives everything else). Unlinked villagers
     * are vanilla's business and transform freely. The record side
     * holds by construction: a conversion is not a death — onDeath
     * keys off EntityDeathEvent, which a transform never fires — so
     * no record is ever marked DEAD for turning.
     */
    @EventHandler
    public void onInfectionTransform(org.bukkit.event.entity.EntityTransformEvent e) {
        if (!(e.getEntity() instanceof Villager)) return;
        // §51.10 (1.5.45): the name road joins the map and the PDC stamp —
        // a body whose only surviving identity is its display name is a
        // managed NPC here too, and the match re-links it on the spot.
        boolean linked = identityLinked(e.getEntity());
        if (com.argutus.npcs.logic.ZombieGuardMath.blocksTransform(linked, e.getTransformedEntity().getType().name())) {
            e.setCancelled(true);
        }
    }

    /**
     * §77 addendum (Tyler, 2026-12-06): a turned body must not burn in
     * sunlight while it awaits its cure. Only the PLAIN combust event is
     * judged — that is the sunlight ignition; the ByBlock / ByEntity
     * subclasses (lava, fire, flaming attacks) are separate event classes
     * and burn exactly as vanilla intends.
     */
    @EventHandler
    public void onSunCombustion(org.bukkit.event.entity.EntityCombustEvent e) {
        if (e.getClass() != org.bukkit.event.entity.EntityCombustEvent.class) return;
        if (!(e.getEntity() instanceof org.bukkit.entity.ZombieVillager)) return;
        // §51.10 (1.5.45): name road included — a pre-§77 orphan zombie
        // whose linkage is only its name is sun-shielded like any turned
        // body, never treated as a wild zombie villager again.
        // §83 (1.5.46): a zombie EXISTENCE stands under the same shield —
        // Tyler's standing ruling is that the turned do not burn; flesh
        // governs the starvation counter, never the sunlight.
        boolean linked = identityLinked(e.getEntity());
        if (com.argutus.npcs.logic.ZombieGuardMath.blocksSunCombustion(linked, true, true)) {
            e.setCancelled(true);
        }
    }

    /** §83 (1.5.46): the record an entity belongs to, on any identity road — null for wild mobs and players. */
    private NpcRecord recordOfEntity(Entity e) {
        UUID rid = entityToRecord.get(e.getUniqueId());
        if (rid == null) rid = recordIdOfEntity(e);
        if (rid != null) {
            NpcRecord r = records.get(rid);
            if (r != null) return r;
        }
        for (NpcRecord r : records.values()) {
            if (!r.entityRef().isBlank() && r.entityRef().equals(e.getUniqueId().toString())) return r;
        }
        return nameLinkedRecord(e);
    }

    /**
     * §83 (1.5.46, Tyler's ruling 2026-12-06: zombie NPCs "shouldnt
     * attack their fellow npcs"): mutual non-aggression between
     * record-linked bodies. A record-linked zombie villager never
     * targets a fellow NPC record's body, and no record-linked NPC
     * ever targets a record-linked zombie — ZombieGuardMath judges
     * the pair, this handler only gathers the facts (either side
     * unlinked = vanilla behaviour, untouched).
     */
    @org.bukkit.event.EventHandler
    public void onNpcTargeting(org.bukkit.event.entity.EntityTargetLivingEntityEvent e) {
        Entity attacker = e.getEntity();
        Entity target = e.getTarget();
        if (target == null) return;
        if (!(attacker instanceof Villager) && !(attacker instanceof org.bukkit.entity.ZombieVillager)) return;
        if (!(target instanceof Villager) && !(target instanceof org.bukkit.entity.ZombieVillager)) return;
        NpcRecord attackerRec = recordOfEntity(attacker);
        NpcRecord targetRec = recordOfEntity(target);
        if (com.argutus.npcs.logic.ZombieGuardMath.blocksTargeting(
                attackerRec != null, attacker instanceof org.bukkit.entity.ZombieVillager,
                targetRec != null, target instanceof org.bukkit.entity.ZombieVillager)) {
            e.setCancelled(true);
            e.setTarget(null);
        }
    }

    /**
     * §83 (1.5.46): the zombie existence's daily beat — flesh, or
     * the count toward a true death. One rotten flesh from the
     * owner's food stores resets the counter; each fleshless day
     * advances it; at zombie.starve-days (default 3) consecutive
     * fleshless days the existence ends in a TRUE death through
     * the ordinary settlement (dieNaturally: memorial + estate
     * waterfall), never a silent removal.
     */
    private void zombieDailyBeat(NpcRecord r) {
        boolean fed = drawRottenFlesh(r);
        int days = com.argutus.npcs.logic.ZombieGuardMath.fleshlessDaysAfter(fed, r.zombieFleshlessDays());
        r.setZombieFleshlessDays(days);
        int starveDays = Math.max(1, plugin.getConfig().getInt("zombie.starve-days", 3));
        if (com.argutus.npcs.logic.ZombieGuardMath.starved(days, starveDays)) {
            r.setZombie(false);
            r.setZombieFleshlessDays(0);
            plugin.getLogger().info("ArgutusNpcs: " + r.name() + "'s zombie existence starved — "
                    + days + " days without rotten flesh. True death follows (§83).");
            dieNaturally(r, "starved — a zombie existence that found no flesh");
        }
    }

    /**
     * §51.10 (1.5.45): is this entity a managed NPC on ANY identity road —
     * the entity map, the PDC stamp, or the display name? A name-road
     * match also RE-LINKS the entity into the map on the spot (self-healing
     * linkage: the next check, cure or sweep finds it by UUID again).
     */
    private boolean identityLinked(Entity e) {
        boolean mapHit = entityToRecord.containsKey(e.getUniqueId());
        boolean pdcHit = recordIdOfEntity(e) != null;
        NpcRecord byName = (mapHit || pdcHit) ? null : nameLinkedRecord(e);
        if (byName != null) entityToRecord.put(e.getUniqueId(), byName.id());
        return com.argutus.npcs.logic.BodyReconcileMath.identityLinked(mapHit, pdcHit, byName != null);
    }

    /** §51.10: the record whose display name an entity carries (the name road), or null. Only villager-kind bodies are judged — the plugin's name format is a villager's. */
    private NpcRecord nameLinkedRecord(Entity e) {
        if (!(e instanceof Villager) && !(e instanceof org.bukkit.entity.ZombieVillager)) return null;
        String cn = e.getCustomName();
        if (cn == null) return null;
        String stripped = org.bukkit.ChatColor.stripColor(cn);
        for (NpcRecord r : records.values()) {
            if (com.argutus.npcs.logic.BodyReconcileMath.nameMatches(stripped, r.name())) return r;
        }
        return null;
    }

    /** §77: the record id an entity carries in its persistent data, or null — the PDC linkage, read the way adopt() reads it. */
    private UUID recordIdOfEntity(Entity e) {
        if (pdcKey == null) return null;
        String id = e.getPersistentDataContainer().get(pdcKey, PersistentDataType.STRING);
        if (id == null) return null;
        try {
            UUID rid = UUID.fromString(id);
            return records.containsKey(rid) ? rid : null;
        } catch (IllegalArgumentException ignored) { return null; }
    }

    /**
     * §77: find the zombie-villager body carrying a record's identity,
     * or null. Three roads, in order: the record's currently linked
     * entity (the adoption sweep maps a turned body on chunk load —
     * vanilla conversion copies the entity's data, PDC included, into
     * the zombie villager), the record's stored entity ref, and a scan
     * of loaded zombie villagers by PDC stamp, falling back to the
     * display name (conversion keeps the custom name). A zombie in an
     * UNLOADED chunk is not findable — the same limit the whole entity
     * model lives under (adoption happens on chunk load); the cure's
     * refusal says so instead of pretending otherwise.
     */
    private Entity findZombieBody(NpcRecord r) {
        Entity linked = entityOf(r);
        if (linked instanceof org.bukkit.entity.ZombieVillager) return linked;
        if (!r.entityRef().isBlank()) {
            try {
                Entity e = Bukkit.getEntity(UUID.fromString(r.entityRef()));
                if (e instanceof org.bukkit.entity.ZombieVillager) return e;
            } catch (IllegalArgumentException ignored) {}
        }
        for (org.bukkit.World w : Bukkit.getWorlds()) {
            for (Entity e : w.getEntities()) {
                if (!(e instanceof org.bukkit.entity.ZombieVillager)) continue;
                if (r.id().equals(recordIdOfEntity(e))) return e;
                String cn = e.getCustomName();
                if (cn != null) {
                    String head = org.bukkit.ChatColor.stripColor(cn).split(" — ")[0].trim();
                    if (head.equals(r.name()) || head.startsWith(r.name() + " ")) return e;
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------ §51.10 identity reconciliation (1.5.45)

    /** §51.10: the UUID roads — entity map, PDC stamp, the record's stored entity ref. */
    private boolean uuidLinked(Entity e, NpcRecord r) {
        if (r.id().equals(entityToRecord.get(e.getUniqueId()))) return true;
        if (r.id().equals(recordIdOfEntity(e))) return true;
        return !r.entityRef().isBlank() && r.entityRef().equals(e.getUniqueId().toString());
    }

    /** §51.10: any identity road — the UUID roads, or the display name (the name road, BodyReconcileMath's strict format rule). */
    private boolean carriesIdentity(Entity e, NpcRecord r) {
        if (uuidLinked(e, r)) return true;
        String cn = e.getCustomName();
        return cn != null && com.argutus.npcs.logic.BodyReconcileMath.nameMatches(
                org.bukkit.ChatColor.stripColor(cn), r.name());
    }

    /**
     * §51.10: every body in scope carrying the record's identity, in the
     * plan's preference order (villagers before zombies, UUID-linked
     * before name-only, then UUID order for determinism).
     */
    private List<Entity> identityBodies(NpcRecord r, java.util.Collection<Entity> scope) {
        List<Entity> out = new ArrayList<>();
        for (Entity e : scope) {
            if (!(e instanceof Villager) && !(e instanceof org.bukkit.entity.ZombieVillager)) continue;
            if (carriesIdentity(e, r)) out.add(e);
        }
        out.sort((a, b) -> {
            int ka = a instanceof Villager ? 0 : 1, kb = b instanceof Villager ? 0 : 1;
            if (ka != kb) return Integer.compare(ka, kb);
            boolean la = uuidLinked(a, r), lb = uuidLinked(b, r);
            if (la != lb) return la ? -1 : 1;
            return a.getUniqueId().toString().compareTo(b.getUniqueId().toString());
        });
        return out;
    }

    /** §51.10: the manager's gathered bodies as the math's pure facts (kind + whether a UUID road linked them). */
    private List<com.argutus.npcs.logic.BodyReconcileMath.Body> bodyFacts(NpcRecord r, List<Entity> bodies) {
        List<com.argutus.npcs.logic.BodyReconcileMath.Body> facts = new ArrayList<>();
        for (Entity e : bodies) {
            facts.add(new com.argutus.npcs.logic.BodyReconcileMath.Body(e.getUniqueId(),
                    e instanceof Villager ? com.argutus.npcs.logic.BodyReconcileMath.BodyKind.VILLAGER
                            : com.argutus.npcs.logic.BodyReconcileMath.BodyKind.ZOMBIE_VILLAGER,
                    uuidLinked(e, r)));
        }
        return facts;
    }

    /**
     * §51.10: remove a body WITHOUT death semantics. Entity.remove()
     * fires no EntityDeathEvent, so the death pipeline never sees it:
     * no memorial, no estate waterfall, no drops, no NPC_EVENT died
     * line. One INFO line per removal is the whole paper trail.
     */
    private void removeBodySilently(NpcRecord r, Entity e, com.argutus.npcs.logic.BodyReconcileMath.RemovalReason reason) {
        entityToRecord.remove(e.getUniqueId());
        plugin.getLogger().info("ArgutusNpcs body reconciliation: removed " + e.getType().name() + " "
                + e.getUniqueId() + " carrying " + r.name() + "'s identity — reason "
                + (reason == com.argutus.npcs.logic.BodyReconcileMath.RemovalReason.ORPHAN_ZOMBIE ? "orphan-zombie" : "duplicate")
                + " (no death settled).");
        e.remove();
    }

    /**
     * §51.10: reconcile ONE record against the bodies in scope. Exactly
     * one body survives (BodyReconcileMath.plan): the healthy villager
     * when one stands. §83 (1.5.46, Tyler's ruling 2026-12-06): a
     * zombie-only record is NO LONGER auto-cured — the zombie villager
     * stands as the record's body in a zombie existence (the record's
     * zombie flag is set; §83's beat, targeting and cure rules apply).
     * A DEAD record's bodies are duplicate-bug residue: all removed
     * silently, the death (and its memorial) stands — the sweep never
     * resurrects on its own; §83's cure remains the deliberate road
     * back. QUIT / DISABLED records are left entirely alone.
     */
    private void reconcileBodies(NpcRecord r, java.util.Collection<Entity> scope) {
        if (r.state() == NpcState.QUIT || r.state() == NpcState.DISABLED) return;
        List<Entity> bodies = identityBodies(r, scope);
        if (bodies.isEmpty()) return;
        if (r.state() == NpcState.DEAD) {
            for (Entity e : bodies) {
                removeBodySilently(r, e, e instanceof org.bukkit.entity.ZombieVillager
                        ? com.argutus.npcs.logic.BodyReconcileMath.RemovalReason.ORPHAN_ZOMBIE
                        : com.argutus.npcs.logic.BodyReconcileMath.RemovalReason.DUPLICATE);
            }
            r.setEntityRef("");
            return;
        }
        List<com.argutus.npcs.logic.BodyReconcileMath.Body> facts = bodyFacts(r, bodies);
        java.util.Map<UUID, Entity> byId = new java.util.HashMap<>();
        for (Entity e : bodies) byId.put(e.getUniqueId(), e);
        com.argutus.npcs.logic.BodyReconcileMath.Plan plan = com.argutus.npcs.logic.BodyReconcileMath.plan(facts);
        for (com.argutus.npcs.logic.BodyReconcileMath.Removal rem : plan.removals()) {
            Entity e = byId.get(rem.entityId());
            if (e != null) removeBodySilently(r, e, rem.reason());
        }
        if (plan.zombieStands()) {
            // §83 (1.5.46): the zombie body IS the record's body now —
            // linked like any survivor, and the record's zombie flag
            // marks the existence. No cure, no respawn: the existence
            // persists until a deliberate /npc cure or starvation.
            Entity s = plan.survivor() != null ? byId.get(plan.survivor()) : null;
            if (s != null) {
                entityToRecord.put(s.getUniqueId(), r.id());
                r.setEntityRef(s.getUniqueId().toString());
            }
            if (!r.zombie()) {
                r.setZombie(true);
                r.setZombieFleshlessDays(0);
                plugin.getLogger().info("ArgutusNpcs body reconciliation: " + r.name()
                        + "'s only body is a turned zombie villager — it stands as a zombie existence (§83):"
                        + " it will eat rotten flesh, keep out of the sun's harm, and answer only to a cure.");
                save();
            }
        } else if (plan.survivor() != null) {
            Entity s = byId.get(plan.survivor());
            if (s != null) {
                entityToRecord.put(s.getUniqueId(), r.id());
                r.setEntityRef(s.getUniqueId().toString());
            }
            // A living body stands: any zombie flag is stale residue.
            if (r.zombie()) { r.setZombie(false); r.setZombieFleshlessDays(0); }
        }
    }

    /**
     * §51.10: the full sweep — every loaded body in every world is
     * identity-resolved ONCE (map, PDC, stored ref, name — in that
     * order), grouped by record, and each touched record reconciled.
     * Runs at enable, and on the minute beat. Idempotent: a second
     * run over a reconciled world removes nothing.
     */
    private void reconcileAllBodies() {
        List<Entity> all = new ArrayList<>();
        for (org.bukkit.World w : Bukkit.getWorlds()) all.addAll(w.getEntities());
        java.util.Map<UUID, List<Entity>> byRecord = new java.util.HashMap<>();
        for (Entity e : all) {
            if (!(e instanceof Villager) && !(e instanceof org.bukkit.entity.ZombieVillager)) continue;
            UUID rid = entityToRecord.get(e.getUniqueId());
            if (rid == null) rid = recordIdOfEntity(e);
            if (rid == null) {
                for (NpcRecord r : records.values()) {
                    if (!r.entityRef().isBlank() && r.entityRef().equals(e.getUniqueId().toString())) { rid = r.id(); break; }
                }
            }
            if (rid == null) { NpcRecord byName = nameLinkedRecord(e); if (byName != null) rid = byName.id(); }
            if (rid != null && records.containsKey(rid)) byRecord.computeIfAbsent(rid, k -> new ArrayList<>()).add(e);
        }
        for (var entry : byRecord.entrySet()) {
            NpcRecord r = records.get(entry.getKey());
            if (r != null) reconcileBodies(r, entry.getValue());
        }
    }

    /** §77 + §51.10: the cure's standing gate alone (admin, the NPC's owner, their faction's leader, their company's CEO), or null. */
    private String cureStanding(Player p, NpcRecord r) {
        boolean standing = p.hasPermission("argutusnpcs.admin")
                || (r.ownerType() == OwnerType.PLAYER && r.ownerId().equals(p.getUniqueId().toString()))
                || (r.ownerType() == OwnerType.COMPANY && companies.available() && companies.byId(UUID.fromString(r.ownerId())) != null
                        && p.getUniqueId().equals(companies.byId(UUID.fromString(r.ownerId())).ceo()))
                || (r.ownerType() == OwnerType.FACTION && factions.available()
                        && "LEADER".equals(factions.rankOf(UUID.fromString(r.ownerId()), p.getUniqueId())));
        return standing ? null : "Only an admin, " + r.name() + "'s owner, their faction's leader or their company's CEO can cure them.";
    }

    /** §77: the cure gate — standing (admin, the NPC's owner, their faction's leader, their company's CEO) plus the body verdict. */
    public String cureCheck(Player p, NpcRecord r) {
        String standingErr = cureStanding(p, r);
        if (standingErr != null) return standingErr;
        String code = com.argutus.npcs.logic.ZombieGuardMath.cureCheck(r.state().name(), findZombieBody(r) != null);
        if (code == null) return null;
        return switch (code) {
            case "gone" -> r.name() + " is gone — no zombie villager carries their name. One whose turned body was destroyed cannot be cured.";
            case "not-found" -> "No zombie villager carrying " + r.name() + "'s identity is loaded. If they turned, the zombie stands in an unloaded chunk — go to where they were last seen and try again.";
            default -> "Cure refused (" + code + ").";
        };
    }

    /**
     * §77 (1.5.38): cure a turned NPC. The zombie body is removed and
     * the person is respawned through the ordinary spawn path — the
     * record never stopped holding their role, owner, level, XP and
     * purse, so the fresh villager materialises at their anchor
     * exactly as they were, relinked (PDC stamp, entity map, entity
     * ref) by spawn() itself. The record is restored to ACTIVE.
     * Returns an error string, or null on success.
     */
    public String cureZombie(Player p, NpcRecord r) {
        String standingErr = cureStanding(p, r);
        if (standingErr != null) return standingErr;
        // §51.10 (1.5.45): gather EVERY loaded body carrying the record's
        // identity first — the cure's shape depends on the whole set.
        List<Entity> zombies = new ArrayList<>();
        Entity living = null;
        for (org.bukkit.World w : Bukkit.getWorlds()) {
            for (Entity e : identityBodies(r, w.getEntities())) {
                if (e instanceof org.bukkit.entity.ZombieVillager) zombies.add(e);
                else if (living == null) living = e;
            }
        }
        if (com.argutus.npcs.logic.BodyReconcileMath.cureIsOrphanRemoval(living != null, !zombies.isEmpty())) {
            // §51.10: the person is alive and well in their villager body —
            // the turned body is a duplicate ORPHAN. Remove every orphan
            // silently. The living body is NOT unlinked and nobody
            // respawns (the pre-1.5.45 cure unlinked the living body and
            // minted yet another one — a duplicate generator of its own).
            for (Entity z : zombies) {
                removeBodySilently(r, z, com.argutus.npcs.logic.BodyReconcileMath.RemovalReason.ORPHAN_ZOMBIE);
            }
            save();
            return null;
        }
        if (zombies.isEmpty()) {
            // §83 (1.5.46): a zombie EXISTENCE whose body is gone
            // entirely (killed by hand, lost to a cleanup) is still
            // curable — the cure clears the mark and re-bodies the
            // record as the living villager it was.
            if (r.zombie() && living == null) {
                r.setZombie(false);
                r.setZombieFleshlessDays(0);
                r.setState(NpcState.ACTIVE);
                spawn(r);
                save();
                return null;
            }
            String code = com.argutus.npcs.logic.ZombieGuardMath.cureCheck(r.state().name(), false);
            return switch (code) {
                case "gone" -> r.name() + " is gone — no zombie villager carries their name. One whose turned body was destroyed cannot be cured.";
                case "not-found" -> "No zombie villager carrying " + r.name() + "'s identity is loaded. If they turned, the zombie stands in an unloaded chunk — go to where they were last seen and try again.";
                default -> "Cure refused (" + code + ").";
            };
        }
        // The ordinary §77 road: every turned body is removed and the
        // person respawns through the ordinary spawn path. §83: the
        // existence's mark is cleared FIRST — spawn() refuses a
        // zombie-flagged record by design.
        for (Entity z : zombies) entityToRecord.remove(z.getUniqueId());
        entityToRecord.values().removeIf(rid -> rid.equals(r.id()));
        for (Entity z : zombies) z.remove();
        r.setZombie(false);
        r.setZombieFleshlessDays(0);
        r.setState(NpcState.ACTIVE);
        spawn(r);
        save();
        return null;
    }

    /** §77: resolve any record by name (the cure judges standing itself, so no pool preference). */
    public NpcRecord findByName(String name) {
        for (NpcRecord r : records.values()) if (r.name().equalsIgnoreCase(name)) return r;
        return null;
    }

    // ------------------------------------------------------------ spawn safety (§36.7, 1.5.1)

    private int spawnSafetyRadius() {
        return Math.max(0, plugin.getConfig().getInt("spawn.safety-radius", 5));
    }

    private int spawnGraceSeconds() {
        return Math.max(0, plugin.getConfig().getInt("spawn.grace-seconds", 10));
    }

    /** A return-home target made safe: the resolved standing cell (the target itself when already safe). */
    private Location safeReturn(Location target) {
        return target == null ? null : SpawnLocator.resolveSafe(target, spawnSafetyRadius());
    }

    /**
     * Post-spawn grace sweep, piggybacked on the 1-second tick (no new scheduler): terrain can
     * shift after a clean resolve, so an NPC still embedded in solid blocks during its grace
     * window is nudged to the nearest safe cell instead of suffocating in place.
     */
    private void graceSweep(long now) {
        if (spawnGrace.isEmpty()) return;
        int graceSeconds = spawnGraceSeconds();
        for (var e : new ArrayList<>(spawnGrace.entrySet())) {
            if (!SpawnSafety.inGrace(e.getValue(), now, graceSeconds)) { spawnGrace.remove(e.getKey()); continue; }
            NpcRecord r = records.get(e.getKey());
            Entity ent = r == null ? null : entityOf(r);
            if (ent == null) { spawnGrace.remove(e.getKey()); continue; }
            if (SpawnLocator.embedded(ent.getLocation())) {
                ent.teleport(SpawnLocator.resolveSafe(ent.getLocation(), spawnSafetyRadius()));
            }
        }
    }

    /** During the grace window a managed NPC cannot suffocate — the exact death §36.7 exists to prevent. */
    @EventHandler
    public void onSpawnSuffocation(EntityDamageEvent e) {
        if (e.getCause() != EntityDamageEvent.DamageCause.SUFFOCATION) return;
        UUID rid = entityToRecord.get(e.getEntity().getUniqueId());
        if (rid == null) return;
        Long spawnedAt = spawnGrace.get(rid);
        if (spawnedAt != null && SpawnSafety.inGrace(spawnedAt, System.currentTimeMillis(), spawnGraceSeconds())) {
            e.setCancelled(true);
        }
    }

    static String prettyRole(NpcRecord r) {
        if (r.kind() == NpcKind.CITIZEN) {
            return switch (r.role()) {
                case BANKER -> "Banker";
                case BROKER -> "Broker";
                case SHOPKEEPER -> "Shopkeeper";
                case HEALER -> "Healer";
                case PRIEST -> "Priest";
                default -> "Citizen";
            };
        }
        return r.role().name().charAt(0) + r.role().name().substring(1).toLowerCase();
    }

    /** §18.4 naming (1.5.50): a company CEO's nameplate says CEO, not resident. */
    private String nameplateRole(NpcRecord r) {
        if (r.ownerType() == OwnerType.COMPANY && companies.available()) {
            try {
                var co = companies.byId(UUID.fromString(r.ownerId()));
                if (co != null && r.id().equals(co.ceo())) return "CEO";
            } catch (RuntimeException ignored) {}
        }
        return prettyRole(r);
    }

    private String ownerSuffix(NpcRecord r) {
        return switch (r.ownerType()) {
            case FACTION -> {
                var f = factions.byId(UUID.fromString(r.ownerId()));
                yield f == null ? "" : " §8· " + f.name();
            }
            case COMPANY -> {
                var c = companies.byId(UUID.fromString(r.ownerId()));
                yield c == null ? "" : " §8· " + c.name();
            }
            case BAND -> {
                var b = mercStore.band(r.ownerId());
                yield b == null ? "" : " §8· " + b.name;
            }
            case PLAYER -> "";
        };
    }

    static Villager.Profession professionFor(NpcRole role) {
        return switch (role) {
            // §40: no vanilla baker profession exists; the FARMER villager is the
            // honest read (straw hat, and his own trades already sell bread).
            case FARMER, BAKER -> Villager.Profession.FARMER;
            case FISHER -> Villager.Profession.FISHERMAN;
            case WOODCUTTER -> Villager.Profession.FLETCHER;
            case MINER, DIGGER -> Villager.Profession.MASON;
            case GUARD -> Villager.Profession.WEAPONSMITH;
            case BANKER, BROKER -> Villager.Profession.LIBRARIAN;
            case HEALER, PRIEST -> Villager.Profession.CLERIC;
            case SHOPKEEPER, HAULER -> Villager.Profession.BUTCHER;
            case BUILDER -> Villager.Profession.TOOLSMITH;
            default -> Villager.Profession.NONE;
        };
    }

    static ItemStack toolFor(NpcRole role) {
        return switch (role) {
            case FARMER -> new ItemStack(Material.IRON_HOE);
            case FISHER -> new ItemStack(Material.FISHING_ROD);
            case WOODCUTTER -> new ItemStack(Material.IRON_AXE);
            case MINER, DIGGER -> new ItemStack(Material.IRON_PICKAXE);
            case GUARD -> new ItemStack(Material.IRON_SWORD);
            case BUILDER -> new ItemStack(Material.IRON_SHOVEL);
            case HAULER -> new ItemStack(Material.CHEST);
            default -> null;
        };
    }

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        UUID rid = entityToRecord.get(e.getEntity().getUniqueId());
        if (rid == null) return;
        NpcRecord r = records.get(rid);
        entityToRecord.remove(e.getEntity().getUniqueId());
        // 1.5.39 hotfix (2026-12-06): an already-DEAD record settles NOTHING twice.
        // Duplicate bodies of one record existed in the world on 2026-12-06 (three
        // distinct Faelar entities) and each body death re-ran the waterfall —
        // one person, three funerals, three estate burns. The first death is the
        // death; a later duplicate body is just removed from the map above.
        if (r != null && r.state() != NpcState.QUIT && r.state() != NpcState.DEAD) {
            r.setState(NpcState.DEAD);
            e.getDrops().clear(); // no loot, ever: no purse/item farming incentive (Q3 addendum)
            Player killer = e.getEntity().getKiller();
            boolean civilian = r.role() != NpcRole.GUARD; // guards are combatants
            boolean ownKill = false;
            if (killer != null && civilian) {
                if (r.ownerType() == OwnerType.PLAYER && r.ownerId().equals(killer.getUniqueId().toString())) ownKill = true;
                if (r.ownerType() == OwnerType.FACTION && factions.available()) {
                    var kf = factions.factionOf(killer.getUniqueId());
                    if (kf != null && kf.id().toString().equals(r.ownerId())) ownKill = true;
                }
                if (r.ownerType() == OwnerType.COMPANY && companies.available()) {
                    var co = companies.byId(UUID.fromString(r.ownerId()));
                    if (co != null && co.ceo().equals(killer.getUniqueId())) ownKill = true;
                }
            }
            // Death-purse waterfall runs for EVERY death (killer gets nothing from the purse).
            runDeathWaterfall(r, ownKill);
            // §25.6 insider Dread: a MEMBER of an NPC faction who kills its own citizens accrues
            // insider Dread on their membership book — at the config threshold the citizens may
            // call an expulsion ballot (membershipDaily). The graduated leader is exempt here:
            // their own-kills run the faction Dread track, not the member track.
            if (killer != null && civilian && r.ownerType() == OwnerType.FACTION && phase9.isNpcFaction(r.ownerId())) {
                var kf2 = factions.available() ? factions.factionOf(killer.getUniqueId()) : null;
                var entry2 = phase9.npcFaction(r.ownerId());
                if (kf2 != null && kf2.id().toString().equals(r.ownerId()) && entry2 != null
                        && !entry2.leaderPlayer.equals(killer.getUniqueId().toString())) {
                    var me2 = phase9.member(r.ownerId(), killer.getUniqueId().toString());
                    me2.insiderDread++;
                    NpcFactionStore.logFaction(entry2, town.dayIndex, "Insider Dread: " + killer.getName()
                            + " killed a citizen of their own faction (" + r.name() + ") — insider Dread now " + me2.insiderDread + ".");
                }
            }
            // v1.1 Faith interlock (FAITH-SPEC §F11): killing a civilian of your own faction's
            // state faith is the worst ledger class — always an atrocity (war exemption does
            // not apply) and it feeds ArgutusFaith's persecution ledger toward a religious CB.
            boolean faithHandled = false;
            if (killer != null && civilian && !ownKill) {
                String victimFaith = faith.available() ? faith.faithOfNpc(r.id(), r.faith()) : r.faith();
                var kf = factions.available() ? factions.factionOf(killer.getUniqueId()) : null;
                if (victimFaith != null && !victimFaith.isBlank() && kf != null && faith.available()) {
                    String killerStateFaith = faith.stateFaithOf(kf.id());
                    if (!killerStateFaith.isBlank() && killerStateFaith.equals(victimFaith)) {
                        recordAtrocity(killer, r);
                        faith.recordPersecution(victimFaith, kf.id(), 2.0);
                        faithHandled = true;
                    }
                }
            }
            if (faithHandled) {
                // recordAtrocity already emitted the theater line.
            } else if (killer != null && civilian) {
                if (ownKill) {
                    recordDread(r);
                } else {
                    var victimFaction = factionContext(r);
                    var killerFaction = factions.available() ? factions.factionOf(killer.getUniqueId()) : null;
                    boolean atWar = victimFaction != null && killerFaction != null
                            && factions.atWarBetween(victimFaction.id(), killerFaction.id());
                    boolean ownerOutlaw = r.ownerType() == OwnerType.PLAYER && isOutlaw(UUID.fromString(r.ownerId()));
                    boolean sameOwner = killerFaction != null && victimFaction != null && killerFaction.id().equals(victimFaction.id());
                    if (AtrocityMath.isAtrocity(false, sameOwner, ownerOutlaw,
                            plugin.getConfig().getBoolean("atrocity.war-exemption", false), atWar)) {
                        recordAtrocity(killer, r);
                        String vf = faith.available() ? faith.faithOfNpc(r.id(), r.faith()) : r.faith();
                        if (vf != null && !vf.isBlank() && killerFaction != null) {
                            faith.recordPersecution(vf, killerFaction.id(), 1.0);
                        }
                    } else {
                        NpcEvents.emit(plugin, "died", r.name(), killer.getName(),
                                r.name() + " was killed by " + killer.getName() + ". Estate settled by the death waterfall.");
                    }
                }
            } else {
                NpcEvents.died(plugin, r.name(), r.name() + " died. Estate settled by the death waterfall (see /npc memorials).");
            }
            save();
        }
    }

    /** Death-purse waterfall (SPEC §5/§16): funeral burn, estate share, household split, memorial ledger. */
    private void runDeathWaterfall(NpcRecord r, boolean dreadKill) {
        double purse = r.purseBalance();
        var f = factionContext(r);
        List<String> crew = new ArrayList<>();
        if (r.ownerType() == OwnerType.COMPANY || r.ownerType() == OwnerType.BAND) {
            // §29.1: for a band soldier, the BAND is the crew in the death-purse waterfall.
            for (NpcRecord o : records.values()) {
                if (o != r && o.ownerType() == r.ownerType() && o.ownerId().equals(r.ownerId())
                        && o.state() != NpcState.DEAD && o.state() != NpcState.QUIT) crew.add("NPC:" + o.id());
            }
        }
        List<String> citizens = new ArrayList<>();
        if (f != null) {
            for (NpcRecord o : records.values()) {
                if (o != r && o.ownerType() == OwnerType.FACTION && o.ownerId().equals(f.id().toString())
                        && o.kind() == NpcKind.CITIZEN && o.state() != NpcState.DEAD && o.state() != NpcState.QUIT) citizens.add("NPC:" + o.id());
            }
        }
        String ownerKey = switch (r.ownerType()) {
            case PLAYER -> "PLAYER:" + r.ownerId();
            case FACTION -> "FACTION:" + r.ownerId();
            case COMPANY -> null; // a company with no crew left has no household fallback here
            case BAND -> "BAND:" + r.ownerId();
        };
        // v1.1 Generations: living children are the FIRST heirs (SPEC §28.1).
        List<String> children = new ArrayList<>();
        for (NpcRecord o : records.values()) {
            if (o != r && (r.id().toString().equals(o.parentA()) || r.id().toString().equals(o.parentB()))
                    && o.state() != NpcState.DEAD && o.state() != NpcState.QUIT) children.add("NPC:" + o.id());
        }
        var result = DeathPurse.distribute(purse, f == null ? null : f.governmentId(), f != null,
                plugin.getConfig().getDouble("death.funeral-cost", 10), dreadKill,
                plugin.getConfig().getDouble("death.dread-funeral-multiplier", 2.0),
                children, crew, citizens, ownerKey);
        if (result.estate() > 0 && f != null) factions.treasuryDeposit(f.id(), result.estate());
        StringBuilder ledger = new StringBuilder();
        for (var share : result.household()) {
            String key = share.recipientKey();
            if (key.startsWith("NPC:")) {
                NpcRecord recip = records.get(UUID.fromString(key.substring(4)));
                if (recip != null) recip.setPurseBalance(recip.purseBalance() + share.amount());
                ledger.append(key).append('=').append(share.amount()).append(';');
            } else if (key.startsWith("PLAYER:")) {
                if (economy() != null) economy().depositPlayer(Bukkit.getOfflinePlayer(UUID.fromString(key.substring(7))), share.amount());
                ledger.append(key).append('=').append(share.amount()).append(';');
            } else if (key.startsWith("FACTION:")) {
                factions.treasuryDeposit(UUID.fromString(key.substring(8)), share.amount());
                ledger.append(key).append('=').append(share.amount()).append(';');
            }
        }
        Map<String, Object> memorial = new LinkedHashMap<>();
        memorial.put("npc", r.id().toString());
        memorial.put("name", r.name());
        memorial.put("race", r.race());
        memorial.put("role", r.role().name());
        memorial.put("owner", ownerKeyOf(r));
        memorial.put("purse", purse);
        memorial.put("funeral", result.funeralBurn());
        memorial.put("estate", result.estate());
        memorial.put("household", ledger.toString());
        memorial.put("burned", result.burnedRemainder());
        memorial.put("dreadKill", dreadKill);
        memorial.put("diedAt", System.currentTimeMillis());
        town.memorials.add(memorial);
        r.setPurseBalance(0);
        if (result.estate() > 0) {
            plugin.getLogger().info("Death waterfall: " + r.name() + " purse " + (long) purse + " -> funeral "
                    + (long) result.funeralBurn() + ", estate " + (long) result.estate() + " to "
                    + (f == null ? "-" : f.name()) + ", household " + ledger);
        }
    }

    /** Bounty payout: killing an outlaw player pays the funded pool (seized debt money only). */
    @EventHandler
    public void onPlayerDeath(org.bukkit.event.entity.PlayerDeathEvent e) {
        Player dead = e.getEntity();
        Double pool = town.bounties.get(dead.getUniqueId().toString());
        Player killer = dead.getKiller();
        if (pool == null || pool <= 0 || killer == null || killer.equals(dead) || economy() == null) return;
        town.bounties.remove(dead.getUniqueId().toString());
        economy().depositPlayer(killer, pool);
        NpcEvents.emit(plugin, "died", dead.getName(), killer.getName(),
                "BOUNTY: " + killer.getName() + " killed outlaw " + dead.getName() + " and claimed " + (long) (double) pool + ".");
        save();
    }

    @EventHandler
    public void onInteract(PlayerInteractEntityEvent e) {
        UUID rid = entityToRecord.get(e.getRightClicked().getUniqueId());
        if (rid == null) return;
        NpcRecord r = records.get(rid);
        if (r == null) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        // Outlaws are refused at every service desk (atrocity escalation).
        boolean desk = r.role() == NpcRole.BANKER || r.role() == NpcRole.BROKER || r.role() == NpcRole.SHOPKEEPER
                || r.role() == NpcRole.PRIEST;
        if (desk && isOutlaw(p.getUniqueId())) {
            p.sendMessage("§c" + r.name() + " refuses to serve an outlaw. (Infamy " + infamyOf(p.getUniqueId()) + ")");
            return;
        }
        // Service desks open the EXISTING plugins' GUIs by dispatching the player's own command.
        switch (r.role()) {
            case BANKER -> {
                p.sendMessage("§e" + r.name() + " §7the Banker opens the faction treasury for you.");
                Bukkit.dispatchCommand(p, "f");
            }
            case BROKER -> {
                p.sendMessage("§e" + r.name() + " §7the Broker opens the contracts board for you.");
                Bukkit.dispatchCommand(p, "company");
            }
            case SHOPKEEPER -> {
                p.sendMessage("§e" + r.name() + " §7the Shopkeeper opens the market for you.");
                Bukkit.dispatchCommand(p, "market");
            }
            case PRIEST -> {
                if (faith.available()) {
                    p.sendMessage("§e" + r.name() + " §7the Priest opens the faith panel for you.");
                    Bukkit.dispatchCommand(p, "faith");
                } else {
                    p.sendMessage("§e" + r.name() + " §7the Priest tends the altar. (ArgutusFaith is not installed - the desk keeps the rites.)");
                }
            }
            case HEALER -> {
                int sick = 0;
                for (NpcRecord o : records.values()) if (o.sick() && o.state() != NpcState.DEAD && o.state() != NpcState.QUIT) sick++;
                p.sendMessage("§e" + r.name() + " §7the Healer reports: " + sick + " sick in the area. "
                        + "Health and plague are managed in /npc (Health & Plague).");
            }
            default -> p.sendMessage("§e" + r.name() + " §7(" + r.race() + ", " + r.trait() + ", level " + r.level()
                    + ") — " + r.kind().name().toLowerCase() + ", purse " + (long) r.purseBalance()
                    + ", state " + r.state().name() + ". Manage NPCs with /npc.");
        }
    }

    // ------------------------------------------------------------ tick / work

    private void tick() {
        long now = System.currentTimeMillis();
        graceSweep(now); // §36.7 (1.5.1): post-spawn suffocation backstop, on this existing 1s task
        // 1.5.33 (code-quality pass): player locations are snapshotted once
        // per world per tick (playerLocationsOf). The tick runs on the main
        // thread, so no player moves while it executes — the snapshot answers
        // every proximity check below identically to the pre-1.5.33 per-record
        // live reads, without re-reading (and re-allocating) a Location per
        // record per player. Each entity's own location is likewise read once
        // per record and refreshed only after a teleport moves that entity.
        Map<World, List<Location>> playerLocations = new HashMap<>();
        for (NpcRecord r : new ArrayList<>(records.values())) {
            if (r.state() == NpcState.DEAD || r.state() == NpcState.QUIT || r.state() == NpcState.DISABLED) continue;
            Entity ent = entityOf(r);
            if (ent == null) continue;
            Location anchor = BuildEngine.parseLoc(r.anchorRef());
            if (anchor == null) continue;
            Location entLoc = ent.getLocation();
            // Inactive radius: no player near -> no AI work (performance budget).
            boolean playerNear = anyPlayerNear(playerLocations, ent.getWorld(), entLoc);
            // Leash home if dragged/wandered too far.
            if (entLoc.distanceSquared(anchor) > 40.0 * 40.0) {
                ent.teleport(safeReturn(anchor));
                entLoc = ent.getLocation();
            }
            if (!playerNear) continue;
            boolean night = ent.getWorld().getTime() >= 13000 && ent.getWorld().getTime() <= 23000;
            if (night) {
                Location bed = BuildEngine.parseLoc(r.bedRef());
                Location home = bed != null ? bed : anchor;
                if (entLoc.distanceSquared(home) > 9) ent.teleport(safeReturn(home));
                continue;
            }
            if (!StrikeMath.willWork(r.state())) continue;
            // Build projects claim builder attention first.
            if (r.role() == NpcRole.BUILDER) {
                stepBuildFor(r, ent);
                continue;
            }
            if (r.kind() != NpcKind.WORKER) continue;
            if (now < nextActionAt.getOrDefault(r.id(), 0L)) continue;
            var mods = modifiersFor(r);
            double frac = Math.max(0.05, mods.rateFraction());
            nextActionAt.put(r.id(), now + WorkMath.actionCooldownTicks(frac) * 50L);
            doWork(r, ent, anchor);
        }
        // Projects can also advance when a faction member (not just a builder NPC) is near the site.
        // 1.5.33 (code-quality pass): the factions with a present, working
        // builder are computed in ONE pass over the records. Pre-1.5.33 this
        // loop re-scanned every record — each scan itself a linear entityOf
        // walk — once per ACTIVE project, every tick: O(projects × records
        // × entities). The predicate below is the old anyMatch verbatim, and
        // its inputs (role, owner, work state, embodiment) cannot change
        // during this loop — BuildEngine steps touch blocks and project
        // maps, never records or entities — so the set answers identically
        // for every project.
        Set<String> builderFactions = new HashSet<>();
        for (NpcRecord r : records.values()) {
            if (r.role() == NpcRole.BUILDER && r.ownerType() == OwnerType.FACTION
                    && StrikeMath.willWork(r.state()) && entityOf(r) != null) {
                builderFactions.add(r.ownerId());
            }
        }
        for (Map<String, Object> p : new ArrayList<>(town.projects)) {
            if (!"ACTIVE".equals(p.get("state"))) continue;
            UUID fid = UUID.fromString(String.valueOf(p.get("faction-id")));
            boolean builderPresent = builderFactions.contains(fid.toString());
            if (!builderPresent) {
                Location origin = BuildEngine.parseLoc(String.valueOf(p.get("origin")));
                if (origin != null) builderPresent = anyPlayerNear(playerLocations, origin.getWorld(), origin);
            }
            if (builderPresent && build.stepProject(p, true, 1.0)) liveSteppedProjects.add(String.valueOf(p.get("id"))); // §37: live-stepped projects are never remote-stepped the same cycle
        }
    }

    /**
     * 1.5.33: is any player within 48 blocks of {@code loc}? Answered from
     * the tick's per-world player-location snapshot, built lazily on first
     * use per world (see tick()). The distance test is the long-standing
     * 48-block inactive radius, unchanged.
     */
    private boolean anyPlayerNear(Map<World, List<Location>> playerLocations, World world, Location loc) {
        List<Location> players = playerLocations.computeIfAbsent(world, w -> {
            List<Location> out = new ArrayList<>();
            for (Player p : w.getPlayers()) out.add(p.getLocation());
            return out;
        });
        for (Location pl : players) if (pl.distanceSquared(loc) < 48.0 * 48.0) return true;
        return false;
    }

    private void stepBuildFor(NpcRecord r, Entity ent) {
        if (r.ownerType() != OwnerType.FACTION) return;
        Map<String, Object> p = build.activeProject(UUID.fromString(r.ownerId()));
        if (p == null) return;
        Location origin = BuildEngine.parseLoc(String.valueOf(p.get("origin")));
        if (origin != null && ent.getLocation().distanceSquared(origin) > 100) ent.teleport(safeReturn(origin.clone().add(1, 1, 1)));
        if (build.stepProject(p, true, modifiersFor(r).rateFraction() / plugin.getConfig().getDouble("workers.rate-fraction-of-player", 0.28))) {
            // §37: a placed block is live work — the record and the project both leave the away-work pool.
            r.setLiveWorked(true);
            liveSteppedProjects.add(String.valueOf(p.get("id")));
        }
    }

    private Inventory outputChest(NpcRecord r) {
        Inventory inv = BuildEngine.chestInventoryAt(r.chestRef());
        if (inv != null) return inv;
        Map<String, String> store = town.storeFor(ownerKeyOf(r));
        inv = BuildEngine.chestInventoryAt(store.getOrDefault("material", ""));
        if (inv != null) return inv;
        return BuildEngine.chestInventoryAt(store.getOrDefault("food", ""));
    }

    private void deposit(NpcRecord r, ItemStack item) {
        Inventory inv = outputChest(r);
        if (inv == null || item == null || item.getAmount() <= 0) return;
        var leftover = inv.addItem(item);
        // Company-owned workers also feed the abstract company storage the director trades from.
        if (r.ownerType() == OwnerType.COMPANY) {
            town.companyStorage.computeIfAbsent(r.ownerId(), k -> new LinkedHashMap<>())
                    .merge(item.getType().name(), item.getAmount(), Integer::sum);
        }
        for (ItemStack left : leftover.values()) {
            // chest full: goods are lost to the ground at the NPC's feet rather than duplicated later
            Entity e = entityOf(r);
            if (e != null) e.getWorld().dropItemNaturally(e.getLocation(), left);
        }
        r.setXp(r.xp() + 1);
        int lvl = LevelCurve.levelFromXp(r.xp());
        if (lvl > r.level()) r.setLevel(lvl);
    }

    // ------------------------------------------------------------ §40 the baker

    /**
     * §40 (1.5.5) THE BAKER: the ordered wheat-source inventories for one
     * baker, per BakerMath.searchOrder (his auto-find toggle). Slots map to:
     * his assigned chest, his owner's material/food stores, and — for a
     * faction baker in a non-capital §36 town — that town's own stores when
     * they differ from the owner's. MATERIAL_FALLBACK (the OFF plan's tail)
     * resolves only when no personal chest did. Duplicates and unloaded /
     * undesignated chests drop out; withdrawal walks the list in order.
     */
    private List<Inventory> bakerSources(NpcRecord r) {
        List<Inventory> out = new ArrayList<>();
        Map<String, String> ownerStore = town.storeFor(ownerKeyOf(r));
        Map<String, String> townStore = null;
        if (r.ownerType() == OwnerType.FACTION) {
            var t = towns.townById(TownManager.effectiveTownId(r));
            if (t != null) townStore = towns.storeFor(t);
        }
        Inventory personal = BuildEngine.chestInventoryAt(r.chestRef());
        for (BakerMath.Slot slot : BakerMath.searchOrder(r.bakerAutoFind())) {
            Inventory inv = switch (slot) {
                case PERSONAL -> personal;
                case MATERIAL -> BuildEngine.chestInventoryAt(ownerStore.getOrDefault("material", ""));
                case FOOD -> BuildEngine.chestInventoryAt(ownerStore.getOrDefault("food", ""));
                case TOWN_MATERIAL -> townStore == null ? null : BuildEngine.chestInventoryAt(townStore.getOrDefault("material", ""));
                case TOWN_FOOD -> townStore == null ? null : BuildEngine.chestInventoryAt(townStore.getOrDefault("food", ""));
                case MATERIAL_FALLBACK -> personal == null
                        ? BuildEngine.chestInventoryAt(ownerStore.getOrDefault("material", "")) : null;
            };
            if (inv != null && !out.contains(inv)) out.add(inv);
        }
        return out;
    }

    /**
     * §40: where the bread goes — the FOOD chest, specifically (bread in the
     * material chest feeds nobody: drawFood and foodUnitsOf both read the
     * food store). The owner's food store first, then his town's. Null when
     * neither resolves; callers fall back per their own rules.
     */
    private Inventory bakerFoodChest(NpcRecord r) {
        Map<String, String> ownerStore = town.storeFor(ownerKeyOf(r));
        Inventory inv = BuildEngine.chestInventoryAt(ownerStore.getOrDefault("food", ""));
        if (inv != null) return inv;
        if (r.ownerType() == OwnerType.FACTION) {
            var t = towns.townById(TownManager.effectiveTownId(r));
            if (t != null) return BuildEngine.chestInventoryAt(towns.storeFor(t).getOrDefault("food", ""));
        }
        return null;
    }

    /** Count of one material across inventories (read-only). */
    private static int countIn(List<Inventory> invs, Material mat) {
        int n = 0;
        for (Inventory inv : invs) for (ItemStack it : inv.getContents())
            if (it != null && it.getType() == mat) n += it.getAmount();
        return n;
    }

    /** Take up to n of a material, walking the inventories in order. Returns what was taken. */
    private static int takeFrom(List<Inventory> invs, Material mat, int n) {
        int taken = 0;
        for (Inventory inv : invs) {
            for (int i = 0; i < inv.getSize() && taken < n; i++) {
                ItemStack it = inv.getItem(i);
                if (it == null || it.getType() != mat) continue;
                int take = Math.min(n - taken, it.getAmount());
                it.setAmount(it.getAmount() - take);
                if (it.getAmount() <= 0) inv.setItem(i, null);
                taken += take;
            }
            if (taken >= n) break;
        }
        return taken;
    }

    /** How many of a material an inventory could still accept (empty slots + partial stacks). */
    private static int fittableIn(Inventory inv, Material mat) {
        if (inv == null) return 0;
        int room = 0, max = mat.getMaxStackSize();
        for (ItemStack it : inv.getContents()) {
            if (it == null) room += max;
            else if (it.getType() == mat) room += Math.max(0, max - it.getAmount());
        }
        return room;
    }

    /** §40: +1 XP per conversion, the deposit() precedent (live and simulated alike). */
    private void bakerXp(NpcRecord r) {
        r.setXp(r.xp() + 1);
        int lvl = LevelCurve.levelFromXp(r.xp());
        if (lvl > r.level()) r.setLevel(lvl);
    }

    /**
     * §40: one live conversion. Wheat is only touched when the bread has
     * somewhere to land: the destination is checked FIRST, and when it
     * cannot take a loaf the baker holds off entirely (no wheat withdrawn,
     * no bread dropped at his feet — a full food chest is a logistics
     * problem, not litter). Destination: the food chest; when no food
     * chest resolves, the standard outputChest routing is the fallback.
     */
    private void bakerConvertLive(NpcRecord r) {
        Inventory dest = bakerFoodChest(r);
        if (dest == null) dest = outputChest(r);
        if (dest == null) return;
        if (fittableIn(dest, Material.BREAD) < 1) return;
        List<Inventory> sources = bakerSources(r);
        if (countIn(sources, Material.WHEAT) < BakerMath.WHEAT_PER_BREAD) return;
        if (takeFrom(sources, Material.WHEAT, BakerMath.WHEAT_PER_BREAD) < BakerMath.WHEAT_PER_BREAD) return;
        dest.addItem(new ItemStack(Material.BREAD, 1));
        bakerXp(r);
    }

    /** §40 surface gate: who may direct a baker's auto-find toggle. Null = allowed. */
    public String bakerDirectCheck(Player p, NpcRecord r) {
        if (r == null || r.role() != NpcRole.BAKER) return "That NPC is not a baker.";
        if (r.ownerType() == OwnerType.PLAYER)
            return r.ownerId().equals(p.getUniqueId().toString()) ? null : "That baker is not yours to direct.";
        if (r.ownerType() == OwnerType.FACTION) {
            var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
            return f != null && f.id().toString().equals(r.ownerId()) ? null : "That baker belongs to another faction.";
        }
        return "That baker is not yours to direct.";
    }

    /** §40: find a baker by name for /npc baker — the player's own household first, then their faction's. */
    public NpcRecord findBakerFor(Player p, String name) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        NpcRecord factionMatch = null;
        for (NpcRecord r : records.values()) {
            if (r.role() != NpcRole.BAKER || !r.name().equalsIgnoreCase(name)) continue;
            if (r.ownerType() == OwnerType.PLAYER && r.ownerId().equals(p.getUniqueId().toString())) return r;
            if (factionMatch == null && f != null && r.ownerType() == OwnerType.FACTION
                    && r.ownerId().equals(f.id().toString())) factionMatch = r;
        }
        return factionMatch;
    }

    private void doWork(NpcRecord r, Entity ent, Location anchor) {
        r.setLiveWorked(true); // §37: any live work action takes this NPC out of today's away-work pool
        int radius = plugin.getConfig().getInt("workers.work-radius-blocks", 24);
        Location zone = BuildEngine.parseLoc(r.zoneRef());
        Location center = zone != null ? zone : anchor;
        switch (r.role()) {
            case FARMER -> {
                outer:
                for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++) for (int y = -3; y <= 3; y++) {
                    Block b = center.clone().add(x, y, z).getBlock();
                    if (b.getBlockData() instanceof Ageable age && age.getAge() >= age.getMaximumAge()
                            && b.getType() != Material.SUGAR_CANE && b.getType() != Material.BAMBOO) {
                        var drops = b.getDrops(toolFor(NpcRole.FARMER));
                        age.setAge(0);
                        b.setBlockData(age);
                        drops.forEach(d -> deposit(r, d));
                        break outer;
                    }
                }
            }
            case WOODCUTTER -> {
                outer:
                for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++) for (int y = 0; y <= 8; y++) {
                    Block b = center.clone().add(x, y, z).getBlock();
                    if (b.getType().name().endsWith("_LOG")) {
                        var drops = b.getDrops(toolFor(NpcRole.WOODCUTTER));
                        b.setType(Material.AIR);
                        drops.forEach(d -> deposit(r, d));
                        break outer;
                    }
                }
            }
            case FISHER -> {
                double frac = modifiersFor(r).rateFraction();
                if (random.nextDouble() < WorkMath.fisherCatchChance(frac)) {
                    deposit(r, new ItemStack(random.nextBoolean() ? Material.COD : Material.SALMON, 1));
                }
            }
            case MINER, DIGGER -> {
                Set<String> targets = r.role() == NpcRole.MINER
                        ? Set.of("STONE", "DEEPSLATE", "COAL_ORE", "IRON_ORE", "GOLD_ORE", "DIAMOND_ORE",
                                 "DEEPSLATE_COAL_ORE", "DEEPSLATE_IRON_ORE", "DEEPSLATE_GOLD_ORE", "DEEPSLATE_DIAMOND_ORE", "ANDESITE", "DIORITE", "GRANITE", "TUFF")
                        : Set.of("DIRT", "GRASS_BLOCK", "GRAVEL", "SAND", "RED_SAND", "CLAY", "SOUL_SAND", "SOUL_SOIL", "COARSE_DIRT");
                outer:
                for (int x = -Math.min(radius, 8); x <= Math.min(radius, 8); x++)
                    for (int z = -Math.min(radius, 8); z <= Math.min(radius, 8); z++)
                        for (int y = 0; y >= -8; y--) {
                            Block b = center.clone().add(x, y, z).getBlock();
                            if (targets.contains(b.getType().name())) {
                                var drops = b.getDrops(toolFor(NpcRole.MINER));
                                b.setType(Material.AIR);
                                drops.forEach(d -> deposit(r, d));
                                break outer;
                            }
                        }
            }
            case GUARD -> {
                int leash = plugin.getConfig().getInt("guards.leash-radius-blocks", 32);
                // Tyrant's guards refuse posting orders: they stay home (SPEC dread addendum).
                var gf = factionContext(r);
                if (ownerIsTyrant(ownerKeyOf(r), gf == null ? null : gf.governmentId())) return;
                ent.getWorld().getNearbyEntities(ent.getLocation(), leash, 8, leash).stream()
                        .filter(e -> e instanceof Monster)
                        .map(e -> (Monster) e)
                        .min(Comparator.comparingDouble(m -> m.getLocation().distanceSquared(ent.getLocation())))
                        .ifPresent(m -> {
                            if (m.getLocation().distanceSquared(anchor) <= (double) leash * leash) m.damage(4.0, ent);
                        });
                // Player targets (Q3 resolution): ONLY inside our own claim, defensive,
                // 32-block leash from the anchor, never pursuing out — and only when
                // (a) a DECLARED WAR exists with the target's faction, or
                // (b) the target is an OUTLAW (any faction's guards hunt outlaws in claims).
                if (gf == null || !factions.available()) return;
                var claimHere = factions.claimOwnerAt(ent.getLocation());
                if (claimHere == null || !claimHere.id().equals(gf.id())) return;
                for (Player target : ent.getWorld().getPlayers()) {
                    if (target.getLocation().distanceSquared(anchor) > (double) leash * leash) continue;
                    if (target.getLocation().distanceSquared(ent.getLocation()) > 25.0) continue; // melee reach only
                    boolean hunt = isOutlaw(target.getUniqueId());
                    if (!hunt) {
                        var tf = factions.factionOf(target.getUniqueId());
                        hunt = tf != null && factions.atWarBetween(gf.id(), tf.id());
                    }
                    if (hunt) {
                        target.damage(4.0, ent);
                        break;
                    }
                }
            }
            case BAKER -> {
                // §40: conversion only — 3 wheat in, 1 bread out, real stock both
                // ways (BakerMath). One conversion per work action, like the
                // miner's one block; the live-worked flag is already set above.
                bakerConvertLive(r);
            }
            case HAULER -> {
                Inventory src = BuildEngine.chestInventoryAt(r.chestRef());
                Map<String, String> store = town.storeFor(ownerKeyOf(r));
                Inventory dst = BuildEngine.chestInventoryAt(store.getOrDefault("material", ""));
                if (src != null && dst != null && src != dst) {
                    for (int i = 0; i < src.getSize(); i++) {
                        ItemStack it = src.getItem(i);
                        if (it == null) continue;
                        ItemStack move = it.clone();
                        move.setAmount(Math.min(8, it.getAmount()));
                        var left = dst.addItem(move);
                        int moved = move.getAmount() - left.values().stream().mapToInt(ItemStack::getAmount).sum();
                        if (moved > 0) {
                            it.setAmount(it.getAmount() - moved);
                            if (it.getAmount() <= 0) src.setItem(i, null);
                            r.setXp(r.xp() + 1);
                        }
                        break;
                    }
                }
            }
            default -> { }
        }
    }

    // ------------------------------------------------------------ daily processing

    private void minuteTick() {
        // §51.10 (1.5.45): the slow identity-reconciliation beat — any
        // duplicate body or orphan zombie that came into loaded chunks
        // since the last pass is reconciled within the minute. Guarded
        // so a sweep failure can never take the daily cycle down with it.
        try {
            reconcileAllBodies();
        } catch (RuntimeException e) {
            plugin.getLogger().log(java.util.logging.Level.WARNING,
                    "ArgutusNpcs body reconciliation sweep failed; will retry next minute.", e);
        }
        ZoneId tz = ZoneId.of(plugin.getConfig().getString("timezone", "America/Detroit"));
        ZonedDateTime now = ZonedDateTime.now(tz);
        String today = LocalDate.now(tz).toString();
        boolean ranDailyThisTick = false;
        if (now.getHour() >= 4 && !today.equals(town.lastDailyDate)) {
            // §39 (1.5.4, audit MED-7): stamp AFTER the body succeeds.
            // Pre-1.5.4 the watermark was set before runDaily with no
            // guard, so an exception mid-cycle silently skipped the
            // rest of that day, already marked done. On failure the
            // day stays unstamped and the next minute tick re-runs
            // the cycle (the house stamp-after-success pattern).
            try {
                runDaily(today);
                town.lastDailyDate = today;
                ranDailyThisTick = true;
            } catch (RuntimeException e) {
                plugin.getLogger().log(java.util.logging.Level.SEVERE,
                        "ArgutusNpcs daily cycle failed for " + today
                                + " - day NOT marked done; will retry next tick.", e);
            }
        }
        // §46 (1.5.11) → §55 (1.5.17): the decisions-only Director
        // passes — player factions only, DECISIONS ONLY
        // (DecisionCadenceMath is the contract: no economy beat, no
        // life-cycle beat is reachable from directorDecisionsPass).
        // §46 ran ONE extra slot (16:00, watermarked by
        // lastDecisionsDate); §55 — Tyler's ruling 2026-11-29 12:34
        // EST, "Decisions every 6 hours" — generalizes it to the
        // configured slot list (director.decision-pass-hours),
        // whose default §59 (Tyler 2026-11-29 13:10: "let the npc
        // director make more decisions more often") widened to
        // HOURLY — every hour except 4 — each slot guarded by its own stamp in
        // town.decisionSlotsFired under town.decisionSlotsDate. The
        // per-slot semantics are the 16:00 slot's own, unchanged:
        // hour arrived → fires ONCE on the next tick (a missed slot
        // catches up, never skips, never doubles), decisions never
        // precede the day's full cycle, one pass per tick (multiple
        // due slots drain earliest-first over consecutive ticks).
        // Same stamp-after-success discipline as the full cycle
        // (§39): on failure the slot stays unstamped and the next
        // minute tick retries it.
        if (!today.equals(town.decisionSlotsDate)) {
            town.decisionSlotsDate = today;
            town.decisionSlotsFired.clear();
        }
        int dueSlot = DecisionCadenceMath.nextDueSlot(now.getHour(),
                DecisionCadenceMath.decisionPassHours(plugin.getConfig().getIntegerList("director.decision-pass-hours")),
                new java.util.HashSet<>(town.decisionSlotsFired),
                today.equals(town.lastDailyDate), ranDailyThisTick);
        if (dueSlot >= 0) {
            try {
                directorDecisionsPass(dueSlot);
                town.decisionSlotsFired.add(dueSlot);
                town.lastDecisionsDate = today; // the §46 watermark, kept: today has had a scheduled decisions pass
            } catch (RuntimeException e) {
                plugin.getLogger().log(java.util.logging.Level.SEVERE,
                        "ArgutusNpcs decisions pass failed for " + today + " slot " + dueSlot
                                + " - slot NOT marked done; will retry next tick.", e);
            }
        }
        settleBackupMarket(); // §51 (1.5.15): no-ops unless an outage's ledger awaits a recovered market
        villages.discoverAllPlayers(); // §64.10 (1.5.37): the discovery backstop sweep — watermark-free, throttled per player/chunk/day (VillageDiscoveryMath); the arrival events below are the primary trigger
        maybeBark();
    }

    // ------------------------------------------------------------ barks (SPEC §24.2)

    private final Map<UUID, Integer> barkCounts = new HashMap<>();
    private String barkDay = "";

    /**
     * Barks: IN-GAME LOCAL flavor speech. Delivered as direct messages
     * to players within earshot only — never broadcast, never written
     * to the server log, never in any bridge-parsed format. The MC
     * Bridge therefore structurally cannot relay them.
     */
    private void maybeBark() {
        if (!plugin.getConfig().getBoolean("barks.enabled", true)) return;
        String today = LocalDate.now(ZoneId.of(plugin.getConfig().getString("timezone", "America/Detroit"))).toString();
        if (!today.equals(barkDay)) { barkDay = today; barkCounts.clear(); }
        int cap = plugin.getConfig().getInt("barks.max-per-npc-per-day", 3);
        double chance = plugin.getConfig().getDouble("barks.chance-per-minute", 0.10);
        double radius = plugin.getConfig().getDouble("barks.radius-blocks", 24);
        for (NpcRecord r : records.values()) {
            if (r.state() != NpcState.ACTIVE && r.state() != NpcState.UNPAID_WARNING) continue;
            if (barkCounts.getOrDefault(r.id(), 0) >= cap) continue;
            if (random.nextDouble() > chance) continue;
            Entity ent = entityOf(r);
            if (ent == null) continue;
            List<Player> hearers = new ArrayList<>();
            for (Entity near : ent.getNearbyEntities(radius, 6, radius)) if (near instanceof Player pl) hearers.add(pl);
            if (hearers.isEmpty()) continue;
            String line = barkLine(r);
            if (line == null) continue;
            barkCounts.merge(r.id(), 1, Integer::sum);
            for (Player pl : hearers) pl.sendMessage("§7<" + r.name() + "> §f" + line);
        }
    }

    private String barkLine(NpcRecord r) {
        var f = factionContext(r);
        // Unpaid muttering — keyed to real state.
        if (r.unpaidDays() >= 1) {
            return random.nextBoolean()
                    ? "Wages are " + r.unpaidDays() + " day(s) late. Again."
                    : "I work, I eat — that's the deal. So where's the pay?";
        }
        // §63 (1.5.21): the trip report — fresh for a few days after a return,
        // it outranks generic flavor: they went somewhere and it MATTERED.
        if (!r.tourReport().isBlank() && town.dayIndex <= r.tourReportUntil()) {
            return r.tourReport();
        }
        // Dread fear lines.
        if (dreadStacks(ownerKeyOf(r)) >= 2) {
            return random.nextBoolean()
                    ? "Keep your head down and your work quick. That's all I'll say."
                    : "We don't talk about the ones who are gone. We just work.";
        }
        // Migration gossip — names a real recent migrant from this faction.
        if (f != null) {
            for (int i = town.departures.size() - 1; i >= 0; i--) {
                String[] parts = town.departures.get(i).split("\\|");
                if (parts.length >= 5 && parts[0].equals(f.id().toString())) {
                    return "Did you hear? " + parts[1] + " left for " + parts[2] + ". " + parts[3] + ", they said.";
                }
            }
            // Guard resolve after a recent atrocity against this faction.
            if (r.role() == NpcRole.GUARD) {
                long now = System.currentTimeMillis();
                for (String g : town.grievances) {
                    String[] parts = g.split("\\|");
                    if (parts.length == 3 && parts[0].equals(f.id().toString())
                            && now - Long.parseLong(parts[2]) < 3 * 86_400_000L) {
                        return "We hold this claim. Nobody else dies on my watch.";
                    }
                }
            }
        }
        // Role flavor.
        return switch (r.role()) {
            case FARMER -> "Crops don't care about politics. They just need hands.";
            case BAKER -> "Three wheat, one loaf, no shortcuts. That's the whole religion.";
            case FISHER -> "The big ones are always just past the reeds.";
            case WOODCUTTER -> "Mind the fall line. Timber's honest work.";
            case MINER -> "Deeper's where the good stone sleeps.";
            case GUARD -> "All quiet on my post. Let's keep it that way.";
            case BANKER -> "Every coin counted twice. That's the job.";
            case SHOPKEEPER -> "Fresh stock when the haulers come through.";
            case BUILDER -> "One block at a time and a town stands up.";
            default -> random.nextBoolean() ? "Fine day for it, whatever 'it' is." : "This town's growing on me.";
        };
    }

    /** Gazette lines for a faction (or the whole server for ops), newest first. */
    public List<String> gazetteLines(FactionsHook.FactionInfo f, boolean serverWide) {
        List<String> out = new ArrayList<>();
        for (int i = town.events.size() - 1; i >= 0; i--) {
            String[] parts = town.events.get(i).split("\\|", 5);
            if (parts.length < 5) continue;
            String line = "[" + parts[1] + "] " + parts[4];
            if (serverWide || f == null || parts[4].contains(f.name())) out.add(line);
        }
        return out;
    }

    /** Test/admin entry point (also used by /npc admin daily). */
    /** Citizen investing pass (Companies SPEC 19.15): savers above the purse
     *  threshold buy listed shares at the close price. Called from runDaily. */
    public void citizenInvestingDaily() {
        if (citizenInvestor == null) citizenInvestor = new CitizenInvestor(this);
        citizenInvestor.dailyPass();
    }

    public void runDaily(String today) {
        playerCoupleBirths();
        fosterDaily();
        plugin.getLogger().info("ArgutusNpcs daily processing for " + today);
        town.dayIndex++;
        int arrivals = arrivalsToday;
        arrivalsToday = 0;
        dailyStandingMaintenance();
        processMigrationArrivals();
        // §82 (1.5.46): the Director's food-security step runs BEFORE
        // the wage loop (its contract money is judged like everyone
        // else's, in the open, before wages), and the whole wage day
        // is JUDGED before a single coin moves — WageDayMath settles
        // the roster on paper against the fresh shared treasuries
        // and the real chests, and the loop below executes the plan.
        directorFoodPrePass();
        var wageDay = judgeWageDay();
        Map<UUID, double[]> factionQualifying = new HashMap<>(); // factionId -> [weighted qualifying citizens]
        // 1) Wages, food, spending per NPC.
        for (NpcRecord r : new ArrayList<>(records.values())) {
            if (r.state() == NpcState.DEAD || r.state() == NpcState.QUIT || r.state() == NpcState.DISABLED) continue;
            // Band soldiers run on the mercenary cycle (§29): the band is their employer and paymaster.
            if (r.ownerType() == OwnerType.BAND) continue;
            // §83 (1.5.46): a zombie existence runs the flesh beat — no
            // wage, no bread, no aging, no strikes. It eats, or it counts.
            if (r.zombie()) { zombieDailyBeat(r); continue; }
            var mods = modifiersFor(r);
            // v1.1 aging: everyone ages a day; past life expectancy the reaper rolls daily.
            r.setAgeDays(r.ageDays() + 1);
            if (r.ageDays() > GenerationMath.lifeExpectancyDays(
                    plugin.getConfig().getDouble("generations.life-expectancy-days", 90), r.health())
                    && random.nextDouble() < 0.25) {
                dieNaturally(r, "died of old age at " + r.ageDays() + " days");
                continue;
            }
            // Prisoners draw no wages and strike nothing; the prisoner pass owns them.
            if (r.state() == NpcState.PRISONER) continue;
            // Children: fed from the stores at a fraction, no wage, no admin fee, no strikes.
            if (isChild(r)) {
                drawFood(r, mods);
                if (r.ownerType() == OwnerType.FACTION) {
                    factionQualifying.computeIfAbsent(UUID.fromString(r.ownerId()), k -> new double[1])[0]
                            += PopulationTiers.qualifyingWeight(
                                    tierCandidate(r, UUID.fromString(r.ownerId()), false), childTierWeight());
                }
                continue;
            }
            // Elders retire: pension transfer instead of a wage; no strike track.
            if (isElder(r)) {
                if (r.role() != NpcRole.RESIDENT) setRoleInternal(r, NpcRole.RESIDENT);
                double pension = GenerationMath.pensionAmount(mods.dailyWage(),
                        plugin.getConfig().getDouble("generations.pension-fraction-of-wage", 0.4));
                if (ownerWithdraw(r, pension)) r.setPurseBalance(r.purseBalance() + pension);
                drawFood(r, mods);
                if (r.ownerType() == OwnerType.FACTION) {
                    factionQualifying.computeIfAbsent(UUID.fromString(r.ownerId()), k -> new double[1])[0]
                            += PopulationTiers.qualifyingWeight(
                                    tierCandidate(r, UUID.fromString(r.ownerId()), false), childTierWeight());
                }
                continue;
            }
            // §66 (1.5.24): an INJURED citizen (Tyler 2026-11-29 15:33–15:34).
            // THE SICK-PAY RULE, named: the injured EAT as usual (food draw is
            // unchanged — a body mending needs feeding); their WAGE pauses and a
            // half-wage SICK STIPEND (§57's strike-stipend precedent) is paid by
            // their usual payer while they recover. Injury days are EXCUSED:
            // they never accrue unpaid days, never progress a strike, never
            // risk a quit — no one is punished for being hurt. They are home,
            // so the §16 spending beat runs (with the §66.10 tavern channel),
            // and a fed, bedded, stipended citizen still counts toward the tier.
            if (r.injured()) {
                double stipend = Math.round(mods.dailyWage()
                        * plugin.getConfig().getDouble("injury.stipend-fraction", 0.5) * 100.0) / 100.0;
                boolean stipended = stipend > 0 && ownerWithdraw(r, stipend);
                if (stipended) r.setPurseBalance(r.purseBalance() + stipend);
                boolean fed = drawFood(r, mods);
                if (stipended) {
                    double ispend = PurseMath.dailySpend(r.purseBalance(), stipend,
                            com.argutus.npcs.logic.TavernMath.spendFraction(
                                    plugin.getConfig().getDouble("purse.spend-fraction-of-income", 0.80),
                                    plugin.getConfig().getDouble("tavern.spend-fraction-bonus", 0.10),
                                    healing.tavernOpenFor(r)));
                    var isplit = PurseMath.allocate(ispend,
                            plugin.getConfig().getDouble("purse.spend-food-percent", 40),
                            plugin.getConfig().getDouble("purse.spend-goods-percent", 35),
                            plugin.getConfig().getDouble("purse.spend-services-percent", 25));
                    r.setPurseBalance(Math.max(0, r.purseBalance() - ispend));
                    var ispendFaction = factionContext(r);
                    var iroute = PurseMath.route(isplit, ispendFaction != null);
                    double iownerRails = iroute.toOwnerRails();
                    if (iroute.servicesToOwner() > 0 && healing.tavernServicesSpend(r, iroute.servicesToOwner())) {
                        iownerRails = Math.max(0, iownerRails - iroute.servicesToOwner());
                    }
                    ownerDeposit(r.ownerType(), r.ownerId(), iownerRails);
                    if (iroute.goodsToFactionTreasury() > 0) factions.treasuryDeposit(ispendFaction.id(), iroute.goodsToFactionTreasury());
                }
                // §82: the admin fee rides a PAID day only — an unstipended injury day pays no fee.
                if (r.kind() == NpcKind.CITIZEN && stipended) {
                    ownerWithdraw(r, plugin.getConfig().getDouble("citizens.admin-fee-per-day", 1));
                }
                if (r.ownerType() == OwnerType.FACTION) {
                    factionQualifying.computeIfAbsent(UUID.fromString(r.ownerId()), k -> new double[1])[0]
                            += PopulationTiers.qualifyingWeight(
                                    tierCandidate(r, UUID.fromString(r.ownerId()), fed && stipended), childTierWeight());
                }
                continue;
            }
            // §63 (1.5.21): a citizen away on a tourism trip. The wage itself is
            // UNCHANGED (same amount, same payer — the beat has no absence rule for
            // ACTIVE citizens; only PRISONER and migration-transit DISABLED records
            // leave the payroll). What pauses is everything HOME-shaped: no food
            // drawn from the home stores and no home §16 spending — the trip's
            // daily spend at the destination replaces both. No tier credit (they
            // are not home to be counted), and no strike progression while away:
            // a failed wage waits for their return like any other day.
            if (r.touring()) {
                double twage = Math.round(mods.dailyWage() * 100.0) / 100.0;
                twage = unionWageFloor(r, twage);
                boolean tPaid = ownerWithdraw(r, twage);
                if (tPaid) {
                    r.setPurseBalance(r.purseBalance() + twage);
                    r.setUnpaidDays(0);
                    unionWageBeat(r, twage, true);
                    if (r.state() == NpcState.ON_STRIKE || r.state() == NpcState.UNPAID_WARNING) r.setState(NpcState.ACTIVE);
                } else {
                    unionWageBeat(r, twage, false);
                }
                // §82: the admin fee rides a PAID day only.
                if (r.kind() == NpcKind.CITIZEN && tPaid) {
                    ownerWithdraw(r, plugin.getConfig().getDouble("citizens.admin-fee-per-day", 1));
                }
                continue;
            }
            double wage = Math.round(mods.dailyWage() * 100.0) / 100.0;
            wage = unionWageFloor(r, wage); // §57 (1.5.18): the fascist syndicate's standing wage floor (base × 1.10, no local)
            // §82 (1.5.46): ATOMIC SETTLEMENT under the morning's
            // judgement. A SHORT verdict touches nothing — no wage
            // withdrawn, no food eaten, no fee taken. A SETTLED
            // verdict withdraws and draws as one act; a draw that
            // still fails refunds the wage on the spot (settleWage).
            // The pre-1.5.46 beat withdrew first and judged after,
            // and a paid-but-unfed wage simply vanished.
            boolean settled = wageDay.verdict(r.id().toString()) == com.argutus.npcs.logic.WageDayMath.Verdict.SETTLED
                    && settleWage(r, wage, mods);
            boolean paid = settled;
            boolean fed = settled;
            if (paid && fed) {
                r.setPurseBalance(r.purseBalance() + wage);
                r.setUnpaidDays(0);
                unionWageBeat(r, wage, true); // §56/§57: industry wage accounting + union dues/premium, before the spending beat reads the purse
                if (r.state() == NpcState.ON_STRIKE || r.state() == NpcState.UNPAID_WARNING) r.setState(NpcState.ACTIVE);
                // Spending (audit A-4): EVERY share circulates — services to the owner,
                // food to the owner's food-storage operator/treasury, goods to the
                // faction treasury as market purchases (owner fallback when the
                // citizen has no faction market). Fractions/splits unchanged.
                double spend = PurseMath.dailySpend(r.purseBalance(), wage,
                        com.argutus.npcs.logic.TavernMath.spendFraction(
                                plugin.getConfig().getDouble("purse.spend-fraction-of-income", 0.80),
                                plugin.getConfig().getDouble("tavern.spend-fraction-bonus", 0.10),
                                healing.tavernOpenFor(r))); // §66.10 (1.5.24): an open tavern speeds the town's money round
                var split = PurseMath.allocate(spend,
                        plugin.getConfig().getDouble("purse.spend-food-percent", 40),
                        plugin.getConfig().getDouble("purse.spend-goods-percent", 35),
                        plugin.getConfig().getDouble("purse.spend-services-percent", 25));
                r.setPurseBalance(Math.max(0, r.purseBalance() - spend));
                var spendFaction = factionContext(r);
                var route = PurseMath.route(split, spendFaction != null);
                double ownerRails = route.toOwnerRails();
                // §66.10: in a tavern town the services share lands in the tavern
                // till (a real transfer to its operator) instead of the generic
                // services channel — the route total is unchanged, only its address.
                if (route.servicesToOwner() > 0 && healing.tavernServicesSpend(r, route.servicesToOwner())) {
                    ownerRails = Math.max(0, ownerRails - route.servicesToOwner());
                }
                ownerDeposit(r.ownerType(), r.ownerId(), ownerRails);
                if (route.goodsToFactionTreasury() > 0) factions.treasuryDeposit(spendFaction.id(), route.goodsToFactionTreasury());
                if (r.ownerType() == OwnerType.FACTION) {
                    factionQualifying.computeIfAbsent(UUID.fromString(r.ownerId()), k -> new double[1])[0]
                            += PopulationTiers.qualifyingWeight(
                                    tierCandidate(r, UUID.fromString(r.ownerId()), true), childTierWeight());
                }
            } else {
                unionWageBeat(r, wage, false); // §57: the premium is still attempted — an unpaid premium is arrears, whatever the wage did
                int unpaid = r.unpaidDays() + 1;
                r.setUnpaidDays(unpaid);
                NpcState st = StrikeMath.stateForUnpaidDays(unpaid,
                        plugin.getConfig().getInt("workers.unpaid-warning-days", 1),
                        plugin.getConfig().getInt("workers.unpaid-strike-days", 2),
                        plugin.getConfig().getInt("workers.unpaid-quit-days", 3),
                        Traits.byName(r.trait()));
                r.setState(st);
                if (st == NpcState.ON_STRIKE) NpcEvents.strike(plugin, r.name(), r.name() + " is on strike (unpaid " + unpaid + " days).");
                if (st == NpcState.QUIT) {
                    // Migration is what QUIT becomes when there's somewhere better to go (SPEC §21).
                    if (!tryMigrate(r, "unpaid wages x" + unpaid + (fed ? "" : ", unfed"))) {
                        despawn(r);
                        NpcEvents.quit(plugin, r.name(), r.name() + " quit after " + unpaid + " unpaid days and left the area.");
                    }
                }
            }
            // Admin fee sink for citizens (money loop's standing sink).
            // §82 (1.5.46): the fee was judged inside the morning's
            // precompute and is taken ONLY on a settled day — a
            // failed-wage day pays no fee (pre-1.5.46 it was drawn
            // unconditionally, its result ignored, win or lose).
            if (r.kind() == NpcKind.CITIZEN && settled) {
                ownerWithdraw(r, plugin.getConfig().getDouble("citizens.admin-fee-per-day", 1));
            }
        }
        // 1b) Dread fallout: excess-Dread quit rolls (LOYAL first — they feel betrayed),
        // Tyrant general strike, and migration rolls for citizens living under a Tyrant
        // or in a claim where civilians were recently killed.
        dreadAndMigrationPass(today);
        // 2) Weekly purse tax (Mondays, Detroit).
        ZoneId tz = ZoneId.of(plugin.getConfig().getString("timezone", "America/Detroit"));
        LocalDate date = LocalDate.parse(today);
        if (date.getDayOfWeek().getValue() == 1 && !today.equals(town.lastWeeklyTaxDate)) {
            town.lastWeeklyTaxDate = today;
            for (NpcRecord r : records.values()) {
                if (r.state() == NpcState.DEAD || r.state() == NpcState.QUIT) continue;
                if (r.zombie()) continue; // §83: a zombie existence's purse sits untouched — no tax on the dead-walking
                var f = factionContext(r);
                if (f == null) continue;
                var mods = modifiersFor(r);
                double tax = PurseMath.weeklyTax(r.purseBalance(),
                        plugin.getConfig().getDouble("purse.tax-floor", 250),
                        plugin.getConfig().getDouble("purse.tax-percent-weekly", 10), mods.taxMult());
                if (tax > 0) {
                    r.setPurseBalance(r.purseBalance() - tax);
                    factions.treasuryDeposit(f.id(), tax);
                }
            }
        }
        // 3) Tiers, labor fees, flavor contracts, companies, towns, roads.
        if (factions.available()) {
            Set<UUID> factionIds = new HashSet<>();
            for (NpcRecord r : records.values()) if (r.ownerType() == OwnerType.FACTION) factionIds.add(UUID.fromString(r.ownerId()));
            for (UUID fid : factionIds) {
                var f = factions.byId(fid);
                if (f == null) continue;
                int qualifying = (int) Math.floor(factionQualifying.getOrDefault(fid, new double[1])[0]);
                PopulationTiers.Tier tier = PopulationTiers.tierFor(qualifying,
                        plugin.getConfig().getInt("population.hamlet-at", 5),
                        plugin.getConfig().getInt("population.town-at", 10),
                        plugin.getConfig().getInt("population.city-at", 20));
                // Tyrant: population tiers freeze — no gains, benefits suspended (SPEC dread addendum).
                if (ownerIsTyrant(factionKey(fid), f.governmentId())) {
                    factionTiers.put(fid, PopulationTiers.Tier.NONE);
                    continue;
                }
                factionTiers.put(fid, tier);
                postFlavorContracts(f, tier);
                checkNpcCompanies(f);
                if (towns.capitalAiEnabled(fid)) autoStartFor(f);
            }
        }
        runNpcCompanyDirectors();
        runPlayerCompanyDirectors();
        companyInfluenceDaily(); // §89 (1.5.51)
        build.dailyRoads();
        build.dailyRoutes();
        // v1.1 passes (SPEC §28): families, health & plague, prisoners, crime,
        // requests & shadow board, festivals, caravans.
        generationsPass();
        healthAndPlaguePass(arrivals);
        prisonerDaily();
        crimeDaily();
        requestsDaily();
        festivalsDaily(today);
        caravansDaily();
        priceBackupDaily(); // §50 (1.5.15): the daily DivinityEconomy snapshot, beside the Director beat it feeds
        // §82: the food-security step already ran this morning (the
        // pre-pass before the wage loop) — the full Director cycle
        // below does not post a second food contract for the day.
        suppressDirectorFoodStep = true;
        try { directorDaily(); } finally { suppressDirectorFoodStep = false; }
        propertyDaily(); // §52 (1.5.15): listings, rent, position payouts, dissolution sweep
        industryDaily(); // §56/§57 (1.5.18): unions, industry production + feeding, revenue/dividend settlement
        towns.dailyTowns(); // §36: town seats, elections, exploration arrivals, town builds, NPC-faction founding
        tourism.dailyTourism(); // §63 (1.5.21): tourism trips progress + depart (day-watermarked; also called from the decisions pass)
        villages.dailyVillages(); // §64 (1.5.22): free-village beat (day-watermarked)
        healing.dailyHealing(); // §66 (1.5.24): recovery ticks, tavern stock, the day's injuries (day-watermarked)
        awayWorkDaily(); // §37: self-running NPCs — simulated labor for everyone nobody watched work today
        espionageDaily();
        projectsDaily();
        traditionProducersDaily();
        mercenary.mercenaryDaily();
        citizenInvestingDaily();
        save();
    }

    // ------------------------------------------------------------ §82 wage day (1.5.46)

    /**
     * §82 (1.5.46): judge the wage day BEFORE any money moves. The
     * roster is every record the wage loop's main path will settle
     * (the same classification the loop applies: no dead/quit/
     * disabled, no bands, no prisoners, no children, elders,
     * injured or touring citizens — those paths keep their own
     * rules — and no §83 zombie existences). Each due carries the
     * wage the loop will compute (same modifiers, same union
     * floor), the citizens' admin fee, and the food draw in items.
     * Owners are judged against the FRESH shared treasury
     * (FactionsHook.treasuryBalanceFresh for factions) and the
     * edible count of the owner's food chest. The judgement is
     * logged where it bites: an owner whose chest cannot feed its
     * roster gets a line NAMING the citizens who will go unfed —
     * the morning the shortfall starts, not three days later.
     */
    private com.argutus.npcs.logic.WageDayMath.Judgement judgeWageDay() {
        List<com.argutus.npcs.logic.WageDayMath.Due> dues = new ArrayList<>();
        Map<String, Double> treasury = new LinkedHashMap<>();
        Map<String, Integer> food = new LinkedHashMap<>();
        double adminFee = plugin.getConfig().getDouble("citizens.admin-fee-per-day", 1);
        for (NpcRecord r : records.values()) {
            if (r.state() == NpcState.DEAD || r.state() == NpcState.QUIT || r.state() == NpcState.DISABLED) continue;
            if (r.ownerType() == OwnerType.BAND) continue;
            if (r.zombie()) continue;
            if (r.state() == NpcState.PRISONER) continue;
            if (isChild(r) || isElder(r) || r.injured() || r.touring()) continue;
            var mods = modifiersFor(r);
            double wage = Math.round(mods.dailyWage() * 100.0) / 100.0;
            wage = unionWageFloor(r, wage);
            String key = ownerKeyOf(r);
            dues.add(new com.argutus.npcs.logic.WageDayMath.Due(r.id().toString(), r.name(), key, wage,
                    r.kind() == NpcKind.CITIZEN ? adminFee : 0, foodItemsFor(r, mods)));
            treasury.computeIfAbsent(key, k -> judgeBalanceOf(r));
            food.computeIfAbsent(key, k -> {
                Map<String, String> store = town.storeFor(k);
                return countEdible(BuildEngine.chestInventoryAt(store.getOrDefault("food", "")));
            });
        }
        var judgement = com.argutus.npcs.logic.WageDayMath.judge(dues, treasury, food);
        // The shortfall lines: who goes unfed (the chest), who goes
        // unpaid (the treasury) — named, the morning it starts.
        Map<String, List<String>> unpaidByOwner = new LinkedHashMap<>();
        for (var d : dues) {
            if (judgement.verdict(d.recordId()) == com.argutus.npcs.logic.WageDayMath.Verdict.SHORT
                    && !judgement.unfed(d.ownerKey()).contains(d.name())) {
                unpaidByOwner.computeIfAbsent(d.ownerKey(), k -> new ArrayList<>()).add(d.name());
            }
        }
        for (var e : judgement.unfedByOwner().entrySet()) {
            plugin.getLogger().info("ArgutusNpcs wage day: the food chest of " + e.getKey()
                    + " cannot feed its whole roster today — " + String.join(", ", e.getValue())
                    + " will go unfed (atomic settlement: their wages are NOT withdrawn — §82).");
        }
        for (var e : unpaidByOwner.entrySet()) {
            plugin.getLogger().info("ArgutusNpcs wage day: the treasury of " + e.getKey()
                    + " cannot cover today's payroll — " + String.join(", ", e.getValue())
                    + " go unpaid today (nothing withdrawn — §82).");
        }
        return judgement;
    }

    /** §82: the balance the wage day judges an owner by — the FRESH shared balance for factions, the standing read for everyone else. */
    private double judgeBalanceOf(NpcRecord r) {
        if (r.ownerType() == OwnerType.FACTION && factions.available()) {
            try { return factions.treasuryBalanceFresh(UUID.fromString(r.ownerId())); }
            catch (IllegalArgumentException ignored) { return 0; }
        }
        return ownerBalance(r.ownerType(), r.ownerId());
    }

    /**
     * §82: execute one SETTLED verdict as a single act — withdraw,
     * then draw. A draw that fails against the judged chest
     * refunds the wage in full on the spot: under no path does a
     * paid-but-unfed wage disappear.
     */
    private boolean settleWage(NpcRecord r, double wage, ModifierStack.Result mods) {
        if (!ownerWithdraw(r, wage)) return false;
        if (drawFood(r, mods)) return true;
        ownerDeposit(r.ownerType(), r.ownerId(), wage);
        plugin.getLogger().warning("ArgutusNpcs wage day: " + r.name()
                + " was judged settled but the food draw failed — the wage was refunded in full (§82).");
        return false;
    }

    /**
     * §82 (1.5.46): the Director's food-security step, run BEFORE
     * the wage loop. Exactly the SECURE_FOOD step of the two
     * Director runners — same dashboards, same reserve targets,
     * same capital-AI and mandate gates — evaluated at the top of
     * runDaily, so a food contract's money leaves the treasury
     * BEFORE the wage day is judged (the diagnosis found the old
     * order twice-cursed: the contract withdrew invisibly from a
     * stale local ledger AFTER wages, and a short chest was
     * discovered by the tail of the roster going hungry). The
     * full Director cycle later in runDaily runs with the step
     * suppressed (suppressDirectorFoodStep) — one food contract
     * per faction per day from this beat; the §55 decision passes
     * are untouched and judge the step as they always have.
     */
    private void directorFoodPrePass() {
        if (!factions.available()) return;
        // NPC factions (full-auto directors).
        for (var entry : new ArrayList<>(phase9.npcFactions.values())) {
            UUID fid;
            try { fid = UUID.fromString(entry.factionId); } catch (IllegalArgumentException e) { continue; }
            var f = factions.byId(fid);
            if (f == null) continue;
            if (entry.spentDay != town.dayIndex) { entry.spentDay = town.dayIndex; entry.spentToday = 0; }
            var dash = dashboardFor(f, true);
            int reserveDays = plugin.getConfig().getInt("npc-faction.food-reserve-days", 5);
            boolean capitalAi = FactionDirectorMath.aiDecides(towns.capitalAiEnabled(f.id()), FactionDirectorMath.Mandate.VICEROY);
            if (capitalAi && dash.foodDays() < reserveDays) directorSecureFood(f, dash, null, entry);
        }
        // Player factions with a mandate (the mirror).
        for (var f : factions.allFactions()) {
            if (phase9.isNpcFaction(f.id().toString())) continue;
            var entry = phase9.directorIfPresent(f.id().toString());
            if (entry == null || entry.mandate == FactionDirectorMath.Mandate.OFF) continue;
            if (!npcsEnabled(factionKey(f.id()))) continue;
            if (entry.spentDay != town.dayIndex) { entry.spentDay = town.dayIndex; entry.spentToday = 0; }
            var mandate = FactionDirectorMath.Mandate.valueOf(entry.mandate.name());
            if (mandate.ordinal() > FactionDirectorMath.mandateCap(f.governmentId()).ordinal()) mandate = FactionDirectorMath.mandateCap(f.governmentId());
            var dash = dashboardFor(f, false);
            int reserveDays = plugin.getConfig().getInt("director.food-reserve-days", 5);
            boolean capitalAi = FactionDirectorMath.aiDecides(towns.capitalAiEnabled(f.id()), mandate);
            if (capitalAi && mandate != FactionDirectorMath.Mandate.ADVISOR && dash.foodDays() < reserveDays) {
                directorSecureFood(f, dash, entry, null);
            }
        }
    }

    // ------------------------------------------------------------ §37 away-work (self-running NPCs)

    /** Per-(faction, town) accumulator for the daily away-work Director log line. */
    private static final class AwayLog {
        final UUID factionId; final String townName; int simulated = 0; final List<String> parts = new ArrayList<>();
        AwayLog(UUID factionId, String townName) { this.factionId = factionId; this.townName = townName; }
    }

    /** §37: the owning faction's Director away-work switch (absent book = ON, the §35 terraform precedent). */
    private boolean awayWorkAllowedForFaction(UUID factionId) {
        var e = phase9.directorIfPresent(factionId.toString());
        return e == null || e.awayWork;
    }

    /** §37: the Director switch governing one record — its own faction's book, or its anchor claim's faction. */
    private boolean awayWorkAllowed(NpcRecord r) {
        if (r.ownerType() == OwnerType.FACTION) {
            try { return awayWorkAllowedForFaction(UUID.fromString(r.ownerId())); }
            catch (IllegalArgumentException ex) { return true; }
        }
        var f = factionContext(r);
        return f == null || awayWorkAllowedForFaction(f.id());
    }

    /** §37: yield table for a role — config override (workers.away-work.yield-<role>) or the built-in table. */
    private Map<String, Integer> yieldTableFor(NpcRole role) {
        String spec = plugin.getConfig().getString("workers.away-work.yield-" + role.name().toLowerCase(), "");
        Map<String, Integer> parsed = AwayWorkMath.parseYieldTable(spec);
        return parsed.isEmpty() ? AwayWorkMath.defaultYieldTable(role.name()) : parsed;
    }

    /** §37: the faction a record's away-work line is logged under (null = factionless household). */
    private UUID awayLogFaction(NpcRecord r) {
        if (r.ownerType() == OwnerType.FACTION) {
            try { return UUID.fromString(r.ownerId()); } catch (IllegalArgumentException ex) { return null; }
        }
        var f = factionContext(r);
        return f == null ? null : f.id();
    }

    /** §37: the town a record's away-work line is filed under (its own town, else its log faction's capital). */
    private String awayLogTownName(NpcRecord r, UUID logFid) {
        if (r.ownerType() == OwnerType.FACTION) {
            var t = towns.townById(TownManager.effectiveTownId(r));
            if (t != null) return t.name;
        }
        if (logFid != null) {
            var cap = towns.townById(logFid.toString()); // the capital town's id IS the faction id
            if (cap != null) return cap.name;
            var f = factions.byId(logFid);
            if (f != null) return f.name();
        }
        return "household";
    }

    /**
     * §37: deposit() mirrored for simulated yield — same output-chest routing
     * (personal → owner store material → owner store food), same company-storage
     * merge, same +1 XP per deposit (no double grant: the sim path never calls
     * deposit()). Two deliberate differences: overflow is LOST (a simulated NPC
     * has no feet to drop at — it may not even be spawned), and the resolved
     * slot is reported so the Director log can name the destination. Returns
     * the slot name, or null when no chest resolves (yield lost; caller logs).
     */
    private String simulateDeposit(NpcRecord r, ItemStack item) {
        if (item == null || item.getAmount() <= 0) return null;
        Inventory inv = BuildEngine.chestInventoryAt(r.chestRef());
        String slot = "personal";
        if (inv == null) {
            Map<String, String> store = town.storeFor(ownerKeyOf(r));
            inv = BuildEngine.chestInventoryAt(store.getOrDefault("material", ""));
            slot = "material";
        }
        if (inv == null) {
            Map<String, String> store = town.storeFor(ownerKeyOf(r));
            inv = BuildEngine.chestInventoryAt(store.getOrDefault("food", ""));
            slot = "food";
        }
        if (inv == null) return null;
        inv.addItem(item);
        if (r.ownerType() == OwnerType.COMPANY) {
            town.companyStorage.computeIfAbsent(r.ownerId(), k -> new LinkedHashMap<>())
                    .merge(item.getType().name(), item.getAmount(), Integer::sum);
        }
        r.setXp(r.xp() + 1);
        int lvl = LevelCurve.levelFromXp(r.xp());
        if (lvl > r.level()) r.setLevel(lvl);
        return slot;
    }

    /**
     * §37 (1.5.2) SELF-RUNNING NPCs: simulated labor at the daily cycle for
     * everyone nobody watched work today. Production roles yield into their
     * output chest; faction builders advance ACTIVE projects remotely under
     * a strict per-project budget. The no-double-dipping rule is absolute:
     * live-worked records and live-stepped projects are skipped, and every
     * flag clears when the pass ends. Runs after the wage pass (strikers
     * decided) and after towns.dailyTowns() (today's projects exist).
     */
    private void awayWorkDaily() {
        // In transit: exploration-party members + guards. (Migration transit
        // rides state DISABLED and is excluded by the matrix itself.)
        Set<String> inTransit = new HashSet<>();
        for (Map<String, Object> party : town.parties) {
            for (String key : List.of("members", "guards")) {
                if (party.get(key) instanceof List<?> l) for (Object o : l) inTransit.add(String.valueOf(o));
            }
        }
        // §63 (1.5.21): citizens away on tourism trips are in transit too — no simulated labor from the road.
        for (NpcRecord r : records.values()) if (r.touring()) inTransit.add(r.id().toString());
        // §66 (1.5.24): the injured do no simulated labor either — they are abed, wherever their care is.
        for (NpcRecord r : records.values()) if (r.injured()) inTransit.add(r.id().toString());
        for (NpcRecord r : records.values()) if (r.zombie()) inTransit.add(r.id().toString()); // §83: a zombie existence does no away work
        boolean masterOn = plugin.getConfig().getBoolean("workers.away-work.enabled", true);
        Map<String, AwayLog> logs = new LinkedHashMap<>();
        List<NpcRecord> starvedBakers = new ArrayList<>(); // §40: eligible bakers who found no wheat in a foodless town
        if (masterOn) {
            double efficiency = plugin.getConfig().getDouble("workers.away-work.efficiency", 0.5);
            // §80 (1.5.39): the company site gate — a COMPANY-owned worker's
            // simulated yield is scaled by whether the company's industry
            // site stands (config percentages; the yield math itself is
            // AwayWorkMath's, untouched). Judged once per company per day.
            int siteWithPct = plugin.getConfig().getInt("director.industry-site-output-with-site-pct", 100);
            int siteWithoutPct = plugin.getConfig().getInt("director.industry-site-output-without-site-pct", 50);
            Map<UUID, Double> siteFactors = new HashMap<>();
            int perkCap = Math.max(1, plugin.getConfig().getInt("workers.level-perk-cap", 10));
            double levelBonusPct = plugin.getConfig().getDouble("workers.level-max-rate-bonus-percent", 25);
            // --- production roles: simulated daily yield into the output chest ---
            for (NpcRecord r : new ArrayList<>(records.values())) {
                if (AwayWorkMath.kindForRole(r.role().name()) != AwayWorkMath.SimKind.PRODUCTION) continue;
                boolean moduleOn = r.kind() == NpcKind.WORKER
                        ? plugin.getConfig().getBoolean("modules.workers.enabled", false)
                        : plugin.getConfig().getBoolean("modules.citizens.enabled", false);
                if (AwayWorkMath.exclusion(masterOn, moduleOn, awayWorkAllowed(r), r.state().name(), r.role().name(),
                        r.ownerType().name(), r.liveWorked(), isChild(r),
                        inTransit.contains(r.id().toString()), r.isAgent()) != AwayWorkMath.Exclusion.NONE) continue;
                double lvlMult = AwayWorkMath.levelMult(r.level(), perkCap, levelBonusPct);
                double traitMult = Traits.byName(r.trait()).rateMult;
                double siteFactor = r.ownerType() == OwnerType.COMPANY
                        ? siteFactors.computeIfAbsent(UUID.fromString(r.ownerId()), cid -> IndustryMath.siteFactor(
                                companySiteStands(cid), siteWithPct, siteWithoutPct))
                        : 1.0;
                List<String> parts = new ArrayList<>();
                for (var e : yieldTableFor(r.role()).entrySet()) {
                    int amt = IndustryMath.gatedYield(AwayWorkMath.yieldAmount(e.getValue(), efficiency, lvlMult, traitMult), siteFactor);
                    if (amt <= 0) continue;
                    Material mat = Material.matchMaterial(e.getKey());
                    if (mat == null) continue;
                    String slot = simulateDeposit(r, new ItemStack(mat, amt));
                    parts.add(slot == null ? "+" + amt + " " + e.getKey() + " LOST (no output chest)"
                            : "+" + amt + " " + e.getKey() + " → " + slot + " chest");
                }
                if (!parts.isEmpty()) {
                    UUID logFid = awayLogFaction(r);
                    String logTown = awayLogTownName(r, logFid);
                    AwayLog log = logs.computeIfAbsent((logFid == null ? "none" : logFid.toString()) + "|" + logTown,
                            k -> new AwayLog(logFid, logTown));
                    log.simulated++;
                    log.parts.add(r.role().name().toLowerCase() + " " + String.join(", ", parts));
                }
            }
            // --- §40 bakers: simulated CONVERSION — real wheat stock in, real bread out ---
            int bakerBaseCap = plugin.getConfig().getInt("workers.away-work.baker-bread-per-day", 16);
            for (NpcRecord r : new ArrayList<>(records.values())) {
                if (AwayWorkMath.kindForRole(r.role().name()) != AwayWorkMath.SimKind.CONVERSION) continue;
                boolean moduleOn = r.kind() == NpcKind.WORKER
                        ? plugin.getConfig().getBoolean("modules.workers.enabled", false)
                        : plugin.getConfig().getBoolean("modules.citizens.enabled", false);
                if (AwayWorkMath.exclusion(masterOn, moduleOn, awayWorkAllowed(r), r.state().name(), r.role().name(),
                        r.ownerType().name(), r.liveWorked(), isChild(r),
                        inTransit.contains(r.id().toString()), r.isAgent()) != AwayWorkMath.Exclusion.NONE) continue;
                double lvlMult = AwayWorkMath.levelMult(r.level(), perkCap, levelBonusPct);
                int cap = BakerMath.dailyCap(bakerBaseCap, efficiency, lvlMult);
                if (r.ownerType() == OwnerType.COMPANY) {
                    // §80 (1.5.39): a company baker's conversion is company
                    // staffed output - the site gate rides it too (and reads
                    // 1.0 for industries with no site, bakery included).
                    double f = siteFactors.computeIfAbsent(UUID.fromString(r.ownerId()), cid -> IndustryMath.siteFactor(
                            companySiteStands(cid), siteWithPct, siteWithoutPct));
                    cap = IndustryMath.gatedYield(cap, f);
                }
                List<Inventory> sources = bakerSources(r);
                int wheat = countIn(sources, Material.WHEAT);
                Inventory food = bakerFoodChest(r);
                UUID logFid = awayLogFaction(r);
                String logTown = awayLogTownName(r, logFid);
                AwayLog log = logs.computeIfAbsent((logFid == null ? "none" : logFid.toString()) + "|" + logTown,
                        k -> new AwayLog(logFid, logTown));
                if (food == null) {
                    // No food chest: the conversion does not happen (bread has
                    // nowhere to go) — and the log says so, per §40.
                    log.simulated++;
                    log.parts.add("baker baked nothing — no food chest designated");
                    continue;
                }
                int bread = BakerMath.conversions(wheat, cap, fittableIn(food, Material.BREAD));
                if (bread <= 0) {
                    // Eligible but idle. When the town is ALSO out of food, that is
                    // a starving town with a idle baker — the Director hears about it.
                    if (wheat < BakerMath.WHEAT_PER_BREAD && r.ownerType() == OwnerType.FACTION && logFid != null
                            && foodUnitsOf(logFid) <= 0) starvedBakers.add(r);
                    continue;
                }
                int need = bread * BakerMath.WHEAT_PER_BREAD;
                if (takeFrom(sources, Material.WHEAT, need) < need) continue; // stock moved mid-pass — bake nothing rather than conjure
                food.addItem(new ItemStack(Material.BREAD, bread));
                bakerXp(r);
                log.simulated++;
                log.parts.add("baker +" + bread + " BREAD → food chest (" + need + " wheat)");
            }
            // --- builder remote build pass: ACTIVE projects whose builders were all unattended ---
            if (factions.available()) {
                int budgetCfg = plugin.getConfig().getInt("workers.away-work.builder-blocks-per-day", 200);
                for (Map<String, Object> p : new ArrayList<>(town.projects)) {
                    if (!"ACTIVE".equals(p.get("state"))) continue;
                    if (liveSteppedProjects.contains(String.valueOf(p.get("id")))) continue;
                    UUID parsedFid = null;
                    try { parsedFid = UUID.fromString(String.valueOf(p.get("faction-id"))); } catch (IllegalArgumentException ignored) { }
                    if (parsedFid == null) continue;
                    final UUID fid = parsedFid;
                    var f = factions.byId(fid);
                    if (f == null || !awayWorkAllowedForFaction(fid)) continue;
                    int eligibleBuilders = 0;
                    boolean anyLive = false;
                    for (NpcRecord r : records.values()) {
                        if (r.role() != NpcRole.BUILDER || r.ownerType() != OwnerType.FACTION || !r.ownerId().equals(fid.toString())) continue;
                        if (!StrikeMath.willWork(r.state()) || isChild(r)) continue;
                        eligibleBuilders++;
                        if (r.liveWorked()) anyLive = true;
                    }
                    if (eligibleBuilders == 0 || anyLive) continue;
                    boolean npcFaction = phase9.isNpcFaction(fid.toString());
                    int budget = AwayWorkMath.builderBudget(budgetCfg, npcFaction ? handicap().buildCadenceMult() : 1.0);
                    int placed = 0;
                    try { placed = build.remoteStepProject(p, budget); }
                    catch (Exception ex) { placed = 0; } // site inaccessible today — skip silently, retry next cycle
                    if (placed > 0) {
                        String townId = String.valueOf(p.getOrDefault("town-id", fid.toString()));
                        var t = towns.townById(townId);
                        AwayLog log = logs.computeIfAbsent(fid + "|" + townId,
                                k -> new AwayLog(fid, t != null ? t.name : f.name()));
                        log.simulated += eligibleBuilders;
                        log.parts.add("builder placed " + placed + "/" + budget + " blocks on " + String.valueOf(p.get("template")));
                    }
                }
            }
        }
        // --- one Director log line per (faction, town) ---
        for (AwayLog log : logs.values()) {
            String line = "Away-work: " + log.simulated + " simulated (" + String.join("; ", log.parts) + ")";
            if (log.factionId == null) {
                plugin.getLogger().info(line + " [" + log.townName + "]");
                continue;
            }
            var entry = phase9.directorFor(log.factionId.toString());
            NpcFactionStore.logActivity(entry, town.dayIndex, "AWAY_WORK", 0, log.townName + " — " + line, "", "");
            var npcEntry = phase9.npcFaction(log.factionId.toString());
            if (npcEntry != null) NpcFactionStore.logFaction(npcEntry, town.dayIndex, log.townName + " — " + line);
        }
        // --- §40: a starved baker in a foodless town gets a Director log note ---
        for (NpcRecord r : starvedBakers) {
            UUID fid = awayLogFaction(r);
            if (fid == null) continue;
            var entry = phase9.directorFor(fid.toString());
            NpcFactionStore.logActivity(entry, town.dayIndex, "BAKER_IDLE", 0,
                    r.name() + " the baker baked nothing — no wheat found (auto-find " + (r.bakerAutoFind() ? "ON" : "OFF")
                            + ") while the town has no food.", "", "");
        }
        // --- the flags reset: tomorrow's pool starts empty ---
        for (NpcRecord r : records.values()) r.setLiveWorked(false);
        liveSteppedProjects.clear();
    }

    /** §82 (1.5.46): the food draw of one record, in items — the same figure drawFood takes and the wage day's precompute judges. */
    private int foodItemsFor(NpcRecord r, ModifierStack.Result mods) {
        double units = (r.kind() == NpcKind.WORKER
                ? plugin.getConfig().getDouble("workers.food-units-per-day", 2)
                : plugin.getConfig().getDouble("citizens.food-units-per-day", 2)) * mods.foodMult();
        if (isChild(r)) units *= plugin.getConfig().getDouble("generations.child-food-fraction", 0.5);
        return (int) Math.ceil(units);
    }

    /** §82: the chest a record eats from — its owner's store food chest, else its own assigned chest. */
    private Inventory foodInventoryFor(NpcRecord r) {
        Map<String, String> store = town.storeFor(ownerKeyOf(r));
        Inventory inv = BuildEngine.chestInventoryAt(store.getOrDefault("food", ""));
        if (inv == null) inv = BuildEngine.chestInventoryAt(r.chestRef());
        return inv;
    }

    /** §82: edible items in a chest, counted without touching a single stack (the foodUnitsOf accounting). */
    private static int countEdible(Inventory inv) {
        if (inv == null) return 0;
        int units = 0;
        for (ItemStack it : inv.getContents()) if (it != null && it.getType().isEdible()) units += it.getAmount();
        return units;
    }

    /**
     * §82 (1.5.46): the food draw is now COUNT-THEN-TAKE. The old
     * draw ate slot by slot and reported failure only after the
     * partial meal was already gone — a failed draw destroyed
     * food exactly as a paid-but-unfed wage destroyed money. Now
     * the chest is counted first: short means NOTHING is taken.
     */
    private boolean drawFood(NpcRecord r, ModifierStack.Result mods) {
        int items = foodItemsFor(r, mods);
        Inventory inv = foodInventoryFor(r);
        if (inv == null || countEdible(inv) < items) return false;
        int found = 0;
        for (int i = 0; i < inv.getSize() && found < items; i++) {
            ItemStack it = inv.getItem(i);
            if (it == null || !it.getType().isEdible()) continue;
            int take = Math.min(items - found, it.getAmount());
            it.setAmount(it.getAmount() - take);
            if (it.getAmount() <= 0) inv.setItem(i, null);
            found += take;
        }
        return found >= items;
    }

    /**
     * §83 (1.5.46): a zombie existence eats ROTTEN FLESH — one
     * piece a day from the same chest its living self ate bread
     * from (the owner's store food chest, else its own). Flesh is
     * not food for the living count: drawFood never takes it
     * preferentially and countEdible counts it as the edible it
     * is — the zombie simply eats first what the living leave.
     */
    private boolean drawRottenFlesh(NpcRecord r) {
        Inventory inv = foodInventoryFor(r);
        if (inv == null) return false;
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack it = inv.getItem(i);
            if (it == null || it.getType() != Material.ROTTEN_FLESH || it.getAmount() <= 0) continue;
            it.setAmount(it.getAmount() - 1);
            if (it.getAmount() <= 0) inv.setItem(i, null);
            return true;
        }
        return false;
    }

    /** Daily standing upkeep: infamy decay watermarks, reparation-debt collection, Dread decay (-1 stack/day). */
    private void dailyStandingMaintenance() {
        long now = System.currentTimeMillis();
        int decayDays = plugin.getConfig().getInt("atrocity.infamy-decay-days", 7);
        for (var e : town.atrocity.entrySet()) {
            Map<String, Object> a = e.getValue();
            int infamy = ((Number) a.getOrDefault("infamy", 0)).intValue();
            long lastDecay = ((Number) a.getOrDefault("lastDecay", now)).longValue();
            int decayed = AtrocityMath.decayedInfamy(infamy, lastDecay, now, decayDays);
            if (decayed != infamy) {
                a.put("infamy", decayed);
                a.put("lastDecay", lastDecay + AtrocityMath.decayPeriodsConsumed(infamy, decayed, lastDecay, now, decayDays));
            }
            double debt = ((Number) a.getOrDefault("debt", 0.0)).doubleValue();
            if (debt > 0 && economy() != null) {
                UUID debtor = UUID.fromString(e.getKey());
                var op = Bukkit.getOfflinePlayer(debtor);
                double canPay = Math.min(debt, Math.max(0, economy().getBalance(op)));
                if (canPay > 0 && economy().withdrawPlayer(op, canPay).transactionSuccess()) {
                    String dt = String.valueOf(a.getOrDefault("debtOwnerType", ""));
                    String di = String.valueOf(a.getOrDefault("debtOwnerId", ""));
                    if (!dt.isBlank() && !di.isBlank()) {
                        try { ownerDeposit(OwnerType.valueOf(dt), di, canPay); } catch (IllegalArgumentException ignored) {}
                    }
                    a.put("debt", debt - canPay);
                    plugin.getLogger().info("Collected " + (long) canPay + " reparation debt from " + op.getName());
                }
            }
        }
        for (String key : new ArrayList<>(town.dread.keySet())) {
            int stacks = DreadMath.decayed(town.dread.get(key));
            if (stacks <= 0) town.dread.remove(key); else town.dread.put(key, stacks);
        }
    }

    private void dreadAndMigrationPass(String today) {
        // Group living NPCs by owner key.
        Map<String, List<NpcRecord>> byOwner = new HashMap<>();
        for (NpcRecord r : records.values()) {
            if (r.state() == NpcState.DEAD || r.state() == NpcState.QUIT || r.state() == NpcState.DISABLED) continue;
            if (r.zombie()) continue; // §83: a zombie existence feels no dread and never migrates — it stands where it turned
            byOwner.computeIfAbsent(ownerKeyOf(r), k -> new ArrayList<>()).add(r);
        }
        for (var e : byOwner.entrySet()) {
            String key = e.getKey();
            int stacks = dreadStacks(key);
            if (stacks <= 0) continue;
            var anyF = factionContext(e.getValue().get(0));
            String gov = anyF == null ? null : anyF.governmentId();
            int effThr = DreadMath.effectiveThreshold(plugin.getConfig().getInt("dread.threshold", 3), gov);
            boolean tyrant = ownerIsTyrant(key, gov);
            double quitChance = DreadMath.dailyQuitChance(stacks, effThr,
                    plugin.getConfig().getDouble("dread.quit-chance-per-excess-stack", 0.05));
            // LOYAL NPCs roll first — betrayal hits them hardest.
            List<NpcRecord> ordered = new ArrayList<>(e.getValue());
            ordered.sort(Comparator.comparingInt(r -> "LOYAL".equalsIgnoreCase(r.trait()) ? 0 : 1));
            for (NpcRecord r : ordered) {
                if (tyrant) {
                    // General strike: everyone stops until Dread decays below the Tyrant line.
                    if (r.state() == NpcState.ACTIVE) r.setState(NpcState.ON_STRIKE);
                }
                if (quitChance > 0 && random.nextDouble() < quitChance) {
                    if (!tryMigrate(r, "Dread " + stacks + " under " + (anyF == null ? "their household" : anyF.name()))) {
                        r.setState(NpcState.QUIT);
                        despawn(r);
                        NpcEvents.quit(plugin, r.name(), r.name() + " fled in fear (Dread " + stacks + ").");
                    }
                } else if (tyrant && r.kind() == NpcKind.CITIZEN && random.nextDouble() < 0.25) {
                    tryMigrate(r, "TYRANT rule");
                }
            }
            // CEO resign risk under excess Dread: NPC companies based here may wind down.
            if (quitChance > 0 && key.startsWith("FACTION:")) {
                for (Map<String, Object> book : new ArrayList<>(town.npcCompanies.values())) {
                    if ("ACTIVE".equals(book.get("state")) && key.equals("FACTION:" + book.get("faction-id"))
                            && random.nextDouble() < quitChance) {
                        windDownCompany(book, "CEO resigned under Dread");
                    }
                }
            }
        }
        // Atrocity-zone migration: citizens of a faction with a fresh grievance (civilian
        // killed recently) roll to leave even when paid and fed.
        long now = System.currentTimeMillis();
        long windowMs = plugin.getConfig().getLong("migration.atrocity-window-days", 3) * 86_400_000L;
        Set<UUID> hotFactions = new HashSet<>();
        for (String g : town.grievances) {
            String[] parts = g.split("\\|");
            if (parts.length == 3) {
                try { if (now - Long.parseLong(parts[2]) <= windowMs) hotFactions.add(UUID.fromString(parts[0])); }
                catch (NumberFormatException ignored) {}
            }
        }
        for (NpcRecord r : new ArrayList<>(records.values())) {
            if (r.ownerType() == OwnerType.FACTION && hotFactions.contains(UUID.fromString(r.ownerId()))
                    && r.state() == NpcState.ACTIVE && random.nextDouble() < 0.15) {
                tryMigrate(r, "civilian killings nearby");
            }
        }
    }

    /** Wind down an NPC company: people return to the host faction, company disbands via Companies. */
    public void windDownCompany(Map<String, Object> book, String reason) {
        UUID companyId = UUID.fromString(String.valueOf(book.get("company-id")));
        String factionId = String.valueOf(book.get("faction-id"));
        for (NpcRecord r : new ArrayList<>(records.values())) {
            if (r.ownerType() == OwnerType.COMPANY && r.ownerId().equals(companyId.toString())) {
                r.setOwnerType(OwnerType.FACTION);
                r.setOwnerId(factionId);
                if (r.kind() == NpcKind.WORKER) setRoleInternal(r, NpcRole.RESIDENT);
            }
        }
        if (companies.available()) companies.disband(companyId, reason);
        book.put("state", "WOUND_DOWN");
        plugin.getLogger().warning("NPC company wound down: " + reason);
    }

    // ------------------------------------------------------------ migration

    /** Pull score of a faction as a migration destination (also shown in the Standing panel). */
    public double pullScore(FactionsHook.FactionInfo dest, FactionsHook.FactionInfo origin) {
        int unpaidAvg = 0;
        int count = 0;
        for (NpcRecord r : records.values()) {
            if (r.ownerType() == OwnerType.FACTION && r.ownerId().equals(dest.id().toString())) { unpaidAvg += r.unpaidDays(); count++; }
        }
        double payRel = count == 0 ? 0.8 : Math.max(0, 1.0 - (unpaidAvg / (double) Math.max(1, count)) / 3.0);
        Map<String, String> store = town.storeFor(factionKey(dest.id()));
        Inventory food = BuildEngine.chestInventoryAt(store.getOrDefault("food", ""));
        double foodSec = food == null ? 0.2 : Math.min(1.0, BuildEngine.chestTotals(food).values().stream().mapToInt(Integer::intValue).sum() / 40.0);
        double dist = 0;
        if (origin != null && origin.hasHome() && dest.hasHome() && origin.homeWorld().equals(dest.homeWorld())) {
            dist = Math.hypot(origin.homeX() - dest.homeX(), origin.homeZ() - dest.homeZ());
        }
        boolean oligarchy = (origin != null && "oligarchy".equalsIgnoreCase(origin.governmentId()))
                || "oligarchy".equalsIgnoreCase(dest.governmentId());
        double score = MigrationMath.destinationScore(new MigrationMath.DestFacts(payRel, foodSec,
                dreadStacks(factionKey(dest.id())), tierOf(dest.id()).ordinal(), dist, 0), oligarchy);
        // Persona steering (§25.9, wave 2): a POPULIST/MERCHANT-led town pulls harder; a MISER's barely pulls.
        var destEntry = phase9.npcFaction(dest.id().toString());
        if (destEntry != null && !destEntry.persona.isBlank()) {
            try { score *= PoliticsMath.personaEffects(PoliticsMath.Persona.valueOf(destEntry.persona)).migrationOpennessMult(); }
            catch (IllegalArgumentException ignored) {}
        }
        return score;
    }

    /**
     * Attempt to migrate an NPC to a better-scoring faction instead of
     * vanishing. Level, trait, role and PURSE travel. Returns true when
     * the NPC departed (record now in transit or re-homed).
     */
    public boolean tryMigrate(NpcRecord r, String reasons) {
        if (!factions.available()) return false;
        if (r.state() == NpcState.DEAD || r.state() == NpcState.QUIT) return false;
        var origin = factionContext(r);
        String originGov = origin == null ? null : origin.governmentId();
        if (!MigrationMath.mayMigrate(originGov, plugin.getConfig().getBoolean("migration.thralls-can-flee", false))) return false;
        long now = System.currentTimeMillis();
        var mig = town.migrations.get(r.id().toString());
        if (mig != null && MigrationMath.cooldownActive(((Number) mig.getOrDefault("last-migration", 0L)).longValue(), now,
                plugin.getConfig().getInt("migration.settle-cooldown-days", 7))) return false;
        double chance = MigrationMath.migrateChance(plugin.getConfig().getDouble("migration.base-chance", 0.5),
                originGov, origin != null && origin.cursed(), r.trait());
        if (random.nextDouble() > chance) return false;
        // Flow cap: at most N departures per origin faction per day.
        String todayStr = LocalDate.now(ZoneId.of(plugin.getConfig().getString("timezone", "America/Detroit"))).toString();
        UUID originId = origin == null ? null : origin.id();
        long todays = town.departures.stream().filter(d -> d.endsWith("|" + todayStr)
                && (originId == null ? d.startsWith("NONE|") : d.startsWith(originId + "|"))).count();
        if (todays >= plugin.getConfig().getInt("migration.max-per-faction-per-day", 2)) return false;
        // Score destinations.
        FactionsHook.FactionInfo best = null;
        double bestScore = 0;
        for (var cand : factions.allFactions()) {
            if (origin != null && cand.id().equals(origin.id())) continue;
            if (!cand.hasHome()) continue;
            int destCitizens = 0;
            for (NpcRecord o : records.values()) {
                if (o.ownerType() == OwnerType.FACTION && o.ownerId().equals(cand.id().toString()) && o.kind() == NpcKind.CITIZEN) destCitizens++;
            }
            boolean room = destCitizens < plugin.getConfig().getInt("caps.citizens-per-faction", 20);
            boolean war = origin != null && factions.atWarBetween(origin.id(), cand.id());
            if (!MigrationMath.accepts(cand.ethnostate(), MigrationMath.effectiveRaceTag(r.race(), r.subrace()), cand.compositionRace(), war, room)) continue;
            double score = pullScore(cand, origin);
            if (score > bestScore) { bestScore = score; best = cand; }
        }
        if (best == null) return false; // nowhere better: wilderness fallback is the normal quit path
        // Depart.
        despawn(r);
        String originName = origin == null ? "a household" : origin.name();
        town.departures.add((originId == null ? "NONE" : originId.toString()) + "|" + r.name() + "|" + best.name() + "|" + reasons + "|" + todayStr);
        long todaysAfter = town.departures.stream().filter(d -> d.endsWith("|" + todayStr)
                && (originId == null ? d.startsWith("NONE|") : d.startsWith(originId + "|"))).count();
        if (todaysAfter >= 3) {
            NpcEvents.emit(plugin, "quit", r.name(), "-", "MIGRATION WAVE: " + todaysAfter + " people left " + originName + " today (" + reasons + ").");
        } else {
            NpcEvents.quit(plugin, r.name(), r.name() + " migrated from " + originName + " to " + best.name() + " (" + reasons + "). Level, trait and purse travel with them.");
        }
        // Re-home: citizens/workers become the destination faction's people; company employees resign first.
        if (r.ownerType() == OwnerType.COMPANY && companies.available()) {
            // leaving the workforce: Companies keeps its own roster; the record simply changes owner here
        }
        r.setOwnerType(OwnerType.FACTION);
        r.setOwnerId(best.id().toString());
        if (towns.enabled()) r.setTownId(towns.pickMigrationTown(best.id())); // §36: land in a town of the destination
        r.setBedRef("");
        r.setUnpaidDays(0);
        Location home = new Location(Bukkit.getWorld(best.homeWorld()), best.homeX(), best.homeY(), best.homeZ());
        r.setAnchorRef(BuildEngine.locRef(home));
        r.setZoneRef(BuildEngine.locRef(home));
        // One day IN TRANSIT (record DISABLED = not working, not counted), then arrival.
        r.setState(NpcState.DISABLED);
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("npc", r.id().toString());
        entry.put("arrival", now + plugin.getConfig().getLong("migration.transit-days", 1) * 86_400_000L);
        entry.put("dest-faction", best.id().toString());
        entry.put("last-migration", now);
        town.migrations.put(r.id().toString(), entry);
        Player leader = Bukkit.getPlayer(best.leader());
        if (leader != null) leader.sendMessage("§e" + r.name() + " §7is migrating to " + best.name() + " and arrives tomorrow.");
        save();
        return true;
    }

    private void processMigrationArrivals() {
        long now = System.currentTimeMillis();
        for (var e : new ArrayList<>(town.migrations.entrySet())) {
            long arrival = ((Number) e.getValue().getOrDefault("arrival", 0L)).longValue();
            if (arrival == 0 || arrival > now) continue;
            NpcRecord r = records.get(UUID.fromString(e.getKey()));
            town.migrations.remove(e.getKey());
            if (r == null || r.state() == NpcState.DEAD || r.state() == NpcState.QUIT) continue;
            r.setState(NpcState.ACTIVE);
            arrivalsToday++;
            spawn(r);
            var dest = factions.byId(UUID.fromString(String.valueOf(e.getValue().get("dest-faction"))));
            NpcEvents.citizenJoined(plugin, r.name(), "-", r.name() + " arrived in " + (dest == null ? "their new home" : dest.name()) + " (migrant).");
            if (dest != null) {
                Player leader = Bukkit.getPlayer(dest.leader());
                if (leader != null) leader.sendMessage("§e" + r.name() + " §7has arrived in " + dest.name() + " — assign them a bed from /npc.");
            }
        }
    }

    private void postFlavorContracts(FactionsHook.FactionInfo f, PopulationTiers.Tier tier) {
        if (!companies.available()) return;
        int count = PopulationTiers.flavorContractsPerDay(tier);
        for (int i = 0; i < count; i++) {
            var gen = ContractGen.generate(random.nextLong(), f.treasuryBalance(),
                    plugin.getConfig().getDouble("citizens.flavor-contract-min-reward", 20),
                    plugin.getConfig().getDouble("citizens.flavor-contract-max-reward", 120),
                    plugin.getConfig().getDouble("citizens.flavor-contract-treasury-cap-percent", 5));
            if (gen == null || !ContractGen.treasuryCanFund(f.treasuryBalance(), gen.reward())) continue;
            if (!factions.treasuryWithdraw(f.id(), gen.reward())) continue;
            UUID ct = companies.postDeliveryContract("FACTION", f.id(), f.name(), f.governmentId(),
                    gen.item(), gen.quantity(), "Citizen request from " + f.name(), gen.reward(), 72);
            if (ct == null) factions.treasuryDeposit(f.id(), gen.reward());
            else stampDirectorContract(ct, f, flavorStoreEntry(gen.item()));
        }
    }

    // ------------------------------------------------------------ NPC companies

    /**
     * Build the tier candidate for one record (1.5.52: the ONE qualifying
     * definition, PopulationTiers.qualifyingWeight — daily beat passes the
     * day's actual settled fact, recalcTier passes the unpaidDays==0 proxy).
     */
    private PopulationTiers.TierCandidate tierCandidate(NpcRecord r, UUID factionId, boolean settledToday) {
        return new PopulationTiers.TierCandidate(
                r.ownerType() == OwnerType.FACTION && r.ownerId().equals(factionId.toString()),
                !r.bedRef().isBlank(),
                r.state() == NpcState.DEAD || r.state() == NpcState.QUIT
                        || r.state() == NpcState.DISABLED || r.state() == NpcState.PRISONER,
                r.zombie(), isChild(r), isElder(r), r.injured(), r.touring(), settledToday);
    }

    private double childTierWeight() {
        return plugin.getConfig().getDouble("generations.child-tier-weight", 0.5);
    }

    /**
     * Recalculate and cache a faction's population tier. Same qualifying
     * definition as the daily beat (1.5.52 — housed faction records of ANY
     * kind; the old CITIZEN-kind-only count read NONE for a town of housed
     * workers and blocked company founding/re-charter off the daily path).
     * Fed/paid is not observable outside the daily run, so settled is the
     * unpaidDays==0 proxy. Tyrant freeze matches the daily beat.
     */
    public void recalcTier(FactionsHook.FactionInfo f) {
        if (ownerIsTyrant(factionKey(f.id()), f.governmentId())) {
            factionTiers.put(f.id(), PopulationTiers.Tier.NONE);
            return;
        }
        double qw = 0;
        for (NpcRecord r : records.values()) {
            qw += PopulationTiers.qualifyingWeight(
                    tierCandidate(r, f.id(), r.unpaidDays() == 0), childTierWeight());
        }
        int q = (int) Math.floor(qw);
        factionTiers.put(f.id(), PopulationTiers.tierFor(q,
                plugin.getConfig().getInt("population.hamlet-at", 5),
                plugin.getConfig().getInt("population.town-at", 10),
                plugin.getConfig().getInt("population.city-at", 20)));
    }

    public boolean isPendingApproval(UUID factionId, String industry) {
        return town.npcCompanies.containsKey("pending:" + factionId + ":" + industry);
    }

    public List<String> pendingApprovals(UUID factionId) {
        List<String> out = new ArrayList<>();
        for (String k : town.npcCompanies.keySet()) if (k.startsWith("pending:" + factionId + ":")) out.add(k.substring(("pending:" + factionId + ":").length()));
        return out;
    }

    /** §18.4 naming (1.5.50): "Company — CEO Name" for an NPC-company book, resolving any missing half live. */
    public String npcCompanyDisplay(Map<String, Object> book) {
        String name = book.get("name") == null ? null : String.valueOf(book.get("name"));
        if ((name == null || name.isBlank()) && companies.available()) {
            try {
                var co = companies.byId(UUID.fromString(String.valueOf(book.get("company-id"))));
                if (co != null) name = co.name();
            } catch (RuntimeException ignored) {}
        }
        String ceoName = book.get("ceo-name") == null ? null : String.valueOf(book.get("ceo-name"));
        if (ceoName == null || ceoName.isBlank()) {
            try {
                NpcRecord ceo = records.get(UUID.fromString(String.valueOf(book.get("ceo"))));
                if (ceo != null) ceoName = ceo.name();
            } catch (RuntimeException ignored) {}
        }
        return com.argutus.npcs.logic.CompanyNaming.display(name, ceoName);
    }

    /** §18.4 naming (1.5.50): this faction's NPC companies as display lines — the GUI panel and /npc town print the same lines. */
    public List<String> npcCompanyLines(UUID factionId) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> book : town.npcCompanies.values()) {
            if (!factionId.toString().equals(String.valueOf(book.get("faction-id")))) continue;
            out.add(npcCompanyDisplay(book) + " · " + book.get("industry") + " · " + book.get("state"));
        }
        out.sort(String::compareTo);
        return out;
    }

    /** §18.4 naming (1.5.50): additive backfill — older books gain name/ceo-name from the live records. */
    private void backfillCompanyNames(FactionsHook.FactionInfo f) {
        boolean dirty = false;
        for (Map<String, Object> book : town.npcCompanies.values()) {
            if (!f.id().toString().equals(String.valueOf(book.get("faction-id")))) continue;
            if (book.get("name") == null || String.valueOf(book.get("name")).isBlank()) {
                try {
                    var co = companies.byId(UUID.fromString(String.valueOf(book.get("company-id"))));
                    if (co != null && co.name() != null && !co.name().isBlank()) { book.put("name", co.name()); dirty = true; }
                } catch (RuntimeException ignored) {}
            }
            if (book.get("ceo-name") == null || String.valueOf(book.get("ceo-name")).isBlank()) {
                try {
                    NpcRecord ceo = records.get(UUID.fromString(String.valueOf(book.get("ceo"))));
                    if (ceo != null) { book.put("ceo-name", ceo.name()); dirty = true; }
                } catch (RuntimeException ignored) {}
            }
        }
        if (dirty) save();
    }

    /** Autonomous founding check — runs on the daily cycle and whenever a citizen joins. */
    public void checkNpcCompanies(FactionsHook.FactionInfo f) {
        if (!companies.available() || f == null) return;
        backfillCompanyNames(f);
        // §44 (1.5.9): NPC-company formation is a Director decision seated at the capital —
        // inert while the capital town's AI is OFF.
        if (!towns.capitalAiEnabled(f.id())) return;
        PopulationTiers.Tier tier = tierOf(f.id());
        if (!PopulationTiers.npcCompanyEligible(tier)) return;
        // §18.4 (1.5.50): open competition — a company the old rival rule
        // killed re-charters here; insolvency books never do.
        recharterRivalKilled(f);
        int maxServer = plugin.getConfig().getInt("npc-companies.max-server", 6);
        long liveCount = town.npcCompanies.keySet().stream().filter(k -> !k.startsWith("pending:")).count();
        for (String industry : INDUSTRIES) {
            if (liveCount >= maxServer) return;
            boolean exists = town.npcCompanies.values().stream().anyMatch(c ->
                    f.id().toString().equals(String.valueOf(c.get("faction-id"))) && industry.equals(String.valueOf(c.get("industry"))));
            if (exists) continue;
            // §18.4 (1.5.50): a player company in this industry does NOT block
            // founding — NPC and player companies compete openly.
            String gov = f.governmentId() == null ? "" : f.governmentId().toLowerCase();
            if ("anarchist".equals(gov)) continue; // no state to charter one
            if (!AUTO_APPROVE_GOVS.contains(gov) && !plugin.getConfig().getBoolean("npc-companies.auto-approve-all", false)) {
                String key = "pending:" + f.id() + ":" + industry;
                if (!town.npcCompanies.containsKey(key)) {
                    Map<String, Object> pending = new LinkedHashMap<>();
                    pending.put("company-id", key);
                    pending.put("faction-id", f.id().toString());
                    pending.put("industry", industry);
                    pending.put("state", "PENDING");
                    town.npcCompanies.put(key, pending);
                    plugin.getLogger().info("NPC company pending leader approval: " + industry + " in " + f.name());
                }
                continue;
            }
            if (foundNpcCompany(f, industry)) liveCount++;
        }
    }

    /** Leader approval from the GUI for governments without an auto-rule. */
    public boolean approveNpcCompany(Player leader, String industry) {
        var f = factions.factionOf(leader.getUniqueId());
        if (f == null || !f.leader().equals(leader.getUniqueId())) return false;
        String key = "pending:" + f.id() + ":" + industry;
        if (town.npcCompanies.remove(key) == null) return false;
        return foundNpcCompany(f, industry);
    }

    /**
     * §18.4 (1.5.50) RE-CHARTER: a WOUND_DOWN book carrying rivalSince was
     * killed by the repealed player-supremacy rival rule, not by the market —
     * it re-charters under its own CEO (revived if QUIT) with the founding
     * loan from the faction treasury as debt, exactly as a fresh founding.
     * Insolvency books (no rivalSince) never auto-recharter: a company the
     * market killed stays dead. Same gates as founding (capital AI and tier
     * already judged by the caller; government auto-approve judged here).
     */
    private void recharterRivalKilled(FactionsHook.FactionInfo f) {
        String gov = f.governmentId() == null ? "" : f.governmentId().toLowerCase();
        if ("anarchist".equals(gov)) return; // no state to charter one
        if (!AUTO_APPROVE_GOVS.contains(gov) && !plugin.getConfig().getBoolean("npc-companies.auto-approve-all", false)) return;
        for (Map.Entry<String, Map<String, Object>> e : new ArrayList<>(town.npcCompanies.entrySet())) {
            Map<String, Object> book = e.getValue();
            if (!f.id().toString().equals(String.valueOf(book.get("faction-id")))) continue;
            if (!NpcCompanyDirector.recharterEligible(String.valueOf(book.get("state")), book.containsKey("rivalSince"))) continue;
            String industry = String.valueOf(book.get("industry"));
            UUID ceoId;
            try { ceoId = UUID.fromString(String.valueOf(book.get("ceo"))); } catch (IllegalArgumentException ex) { continue; }
            NpcRecord ceo = records.get(ceoId);
            if (ceo == null || ceo.state() == NpcState.DEAD) continue;
            if (companies.companyOf(ceoId) != null) continue; // already back in business
            double loan = plugin.getConfig().getDouble("npc-companies.founding-loan", 1000);
            if (!factions.treasuryWithdraw(f.id(), loan)) continue;
            Object bookName = book.get("name");
            String name = bookName != null && !String.valueOf(bookName).isBlank()
                    ? String.valueOf(bookName) : Names.companyName(ceo.name(), industry, random.nextLong());
            String err = companies.foundNpcCompany(ceo.id(), name, industry,
                    f.hasHome() ? f.homeWorld() : "", f.homeX(), f.homeY(), f.homeZ());
            if (err != null) {
                factions.treasuryDeposit(f.id(), loan);
                plugin.getLogger().warning("NPC company re-charter failed in " + f.name() + ": " + err);
                continue;
            }
            var co = companies.companyOf(ceo.id());
            if (co == null) { factions.treasuryDeposit(f.id(), loan); continue; }
            companies.companyTreasuryDeposit(co.id(), loan);
            // The CEO returns: a QUIT record revives ACTIVE with a clean unpaid ledger.
            ceo.setState(NpcState.ACTIVE);
            ceo.setUnpaidDays(0);
            ceo.setOwnerType(OwnerType.COMPANY);
            ceo.setOwnerId(co.id().toString());
            spawn(ceo);
            int hired = 0;
            for (NpcRecord r : new ArrayList<>(records.values())) {
                if (hired >= 3) break;
                if (r.ownerType() == OwnerType.FACTION && r.ownerId().equals(f.id().toString())
                        && r.kind() == NpcKind.CITIZEN && r.role() == NpcRole.RESIDENT && r.state() == NpcState.ACTIVE) {
                    r.setOwnerType(OwnerType.COMPANY);
                    r.setOwnerId(co.id().toString());
                    setRoleInternal(r, roleOfIndustry(industry));
                    companies.addEmployee(co.id(), r.id());
                    hired++;
                }
            }
            town.npcCompanies.remove(e.getKey());
            book.put("company-id", co.id().toString());
            book.put("faction-name", f.name());
            book.put("name", name);
            book.put("ceo-name", ceo.name());
            book.put("debt-days", 0);
            book.put("below-days", 0);
            book.put("state", "ACTIVE");
            book.remove("rivalSince");
            town.npcCompanies.put(co.id().toString(), book);
            NpcEvents.emit(plugin, "company_rechartered", ceo.name(), "-",
                    name + " re-chartered in " + f.name() + " (" + industry + ", CEO " + ceo.name()
                            + ") — the rival wind-down is repealed; NPC and player companies compete openly.");
            save();
        }
    }

    public boolean foundNpcCompany(FactionsHook.FactionInfo f, String industry) {
        // Pick the highest-level resident citizen as CEO.
        NpcRecord ceo = null;
        for (NpcRecord r : records.values()) {
            if (r.ownerType() == OwnerType.FACTION && r.ownerId().equals(f.id().toString())
                    && r.kind() == NpcKind.CITIZEN && r.role() == NpcRole.RESIDENT
                    && r.state() == NpcState.ACTIVE && companies.companyOf(r.id()) == null) {
                if (ceo == null || r.level() > ceo.level()) ceo = r;
            }
        }
        if (ceo == null) return false;
        double loan = plugin.getConfig().getDouble("npc-companies.founding-loan", 1000);
        if (!factions.treasuryWithdraw(f.id(), loan)) return false;
        String name = Names.companyName(ceo.name(), industry, random.nextLong());
        String err = companies.foundNpcCompany(ceo.id(), name, industry,
                f.hasHome() ? f.homeWorld() : "", f.homeX(), f.homeY(), f.homeZ());
        if (err != null) {
            factions.treasuryDeposit(f.id(), loan);
            plugin.getLogger().warning("NPC company founding failed in " + f.name() + ": " + err);
            return false;
        }
        var co = companies.companyOf(ceo.id());
        if (co == null) { factions.treasuryDeposit(f.id(), loan); return false; }
        companies.companyTreasuryDeposit(co.id(), loan);
        // CEO record now belongs to the company; hire up to 3 resident citizens as workers.
        ceo.setOwnerType(OwnerType.COMPANY);
        ceo.setOwnerId(co.id().toString());
        int hired = 0;
        for (NpcRecord r : new ArrayList<>(records.values())) {
            if (hired >= 3) break;
            if (r.ownerType() == OwnerType.FACTION && r.ownerId().equals(f.id().toString())
                    && r.kind() == NpcKind.CITIZEN && r.role() == NpcRole.RESIDENT && r.state() == NpcState.ACTIVE) {
                r.setOwnerType(OwnerType.COMPANY);
                r.setOwnerId(co.id().toString());
                setRoleInternal(r, roleOfIndustry(industry));
                companies.addEmployee(co.id(), r.id());
                hired++;
            }
        }
        Map<String, Object> book = new LinkedHashMap<>();
        book.put("company-id", co.id().toString());
        book.put("faction-id", f.id().toString());
        book.put("faction-name", f.name());
        book.put("industry", industry);
        book.put("name", name);
        book.put("ceo", ceo.id().toString());
        book.put("ceo-name", ceo.name());
        book.put("debt-days", 0);
        book.put("below-days", 0);
        book.put("state", "ACTIVE");
        town.npcCompanies.put(co.id().toString(), book);
        NpcEvents.companyFounded(plugin, ceo.name(), name + " founded in " + f.name() + " (" + industry + ", CEO " + ceo.name() + ")");
        save();
        return true;
    }

    private void setRoleInternal(NpcRecord r, NpcRole role) {
        r.setRole(role);
        r.setKind(role.isWorkerRole() ? NpcKind.WORKER : NpcKind.CITIZEN);
        Entity e = entityOf(r);
        if (e instanceof Villager v) {
            v.setProfession(professionFor(role));
            v.setCustomName("§e" + r.name() + " §7— " + nameplateRole(r) + ownerSuffix(r));
            ItemStack tool = toolFor(role);
            if (tool != null) v.getEquipment().setItemInMainHand(tool);
        }
    }

    private void runNpcCompanyDirectors() {
        if (!companies.available()) return;
        for (Map<String, Object> book : new ArrayList<>(town.npcCompanies.values())) {
            if (!"ACTIVE".equals(book.get("state"))) continue;
            UUID companyId = UUID.fromString(String.valueOf(book.get("company-id")));
            var co = companies.byId(companyId);
            if (co == null) { book.put("state", "GONE"); continue; }
            UUID factionId = UUID.fromString(String.valueOf(book.get("faction-id")));
            // Relocation (SPEC §21): a deteriorating host can lose the company's tenancy.
            // Debt stays on the company's own books — relocation is not debt evasion.
            {
                var host = factions.byId(factionId);
                int belowDays = ((Number) book.getOrDefault("below-days", 0)).intValue();
                boolean hostTyrant = host != null && ownerIsTyrant(factionKey(factionId), host.governmentId());
                boolean hostBankrupt = host != null && host.treasuryBalance() <= 0 && belowDays >= plugin.getConfig().getInt("npc-companies.debt-threshold-days", 3);
                if (MigrationMath.companyRelocationEligible(hostTyrant, hostBankrupt, belowDays,
                        plugin.getConfig().getInt("migration.company-relocation-distress-days", 3), false, false)) {
                    FactionsHook.FactionInfo bestDest = null;
                    double bestScore = 0;
                    for (var cand : factions.allFactions()) {
                        if (cand.id().equals(factionId) || !cand.hasHome()) continue;
                        if (!AUTO_APPROVE_GOVS.contains(cand.governmentId() == null ? "" : cand.governmentId().toLowerCase())) continue;
                        double s = pullScore(cand, host);
                        if (s > bestScore) { bestScore = s; bestDest = cand; }
                    }
                    if (bestDest != null) {
                        book.put("faction-id", bestDest.id().toString());
                        book.put("faction-name", bestDest.name());
                        Location hq = new Location(Bukkit.getWorld(bestDest.homeWorld()), bestDest.homeX(), bestDest.homeY(), bestDest.homeZ());
                        for (NpcRecord r : records.values()) {
                            if (r.ownerType() == OwnerType.COMPANY && r.ownerId().equals(companyId.toString())) {
                                r.setAnchorRef(BuildEngine.locRef(hq));
                                r.setZoneRef(BuildEngine.locRef(hq));
                            }
                        }
                        NpcEvents.emit(plugin, "company_founded", String.valueOf(book.getOrDefault("ceo-name", co.name())), "-",
                                npcCompanyDisplay(book) + " RELOCATED tenancy from " + (host == null ? "its old host" : host.name())
                                        + " to " + bestDest.name() + " (host deterioration; its debt stays on its own books).");
                        save();
                        continue;
                    }
                }
            }
            // Labor fees: workers above the free base pay the host faction.
            List<NpcRecord> workers = new ArrayList<>();
            for (NpcRecord r : records.values()) {
                if (r.ownerType() == OwnerType.COMPANY && r.ownerId().equals(companyId.toString()) && r.kind() == NpcKind.WORKER) workers.add(r);
            }
            int free = plugin.getConfig().getInt("labor-pool.company-free-workers", 3);
            double feePer = plugin.getConfig().getDouble("labor-pool.tenancy-fee-per-worker-per-day", 5);
            if (workers.size() > free) {
                double fee = (workers.size() - free) * feePer;
                if (companies.companyTreasuryWithdraw(companyId, fee)) factions.treasuryDeposit(factionId, fee);
            }
            double dailyCost = workers.stream().mapToDouble(r -> modifiersFor(r).dailyWage()).sum()
                    + plugin.getConfig().getDouble("citizens.admin-fee-per-day", 1) * (workers.size() + 1);
            Map<String, Integer> storage = town.companyStorage.getOrDefault(companyId.toString(), Map.of());
            int storageTotal = storage.values().stream().mapToInt(Integer::intValue).sum();
            // Open board (§18.4, 1.5.50): any unaccepted contract this company
            // can fulfil from storage is contestable immediately — no window.
            CompaniesHook.ContractInfo deliverable = null;
            for (var ct : companies.openContracts()) {
                if (!"DELIVERY".equals(ct.kind()) || ct.acceptorCompany() != null) continue;
                if (companyId.equals(ct.posterId())) continue;
                if (storage.getOrDefault(ct.item(), 0) >= ct.amount()) { deliverable = ct; break; }
            }
            int below = ((Number) book.getOrDefault("below-days", 0)).intValue();
            double threshold = Math.max(dailyCost * 3, 100);
            below = co.treasury() < threshold ? below + 1 : 0;
            book.put("below-days", below);
            var snap = new NpcCompanyDirector.Snapshot(co.treasury(), Math.max(dailyCost, 1), threshold,
                    below, plugin.getConfig().getInt("npc-companies.debt-threshold-days", 3),
                    workers.size(), plugin.getConfig().getInt("caps.workers-per-company", 10),
                    storageTotal < 20, deliverable != null,
                    false, plugin.getConfig().getInt("npc-companies.hire-reserve-days", 7),
                    plugin.getConfig().getInt("npc-companies.expand-reserve-days", 14));
            List<NpcCompanyDirector.Action> actions = NpcCompanyDirector.decide(snap);
            for (var action : actions) {
                switch (action) {
                    case POST_BUY_CONTRACT -> {
                        double reward = 60;
                        if (companies.companyTreasuryWithdraw(companyId, reward)) {
                            // §18.4 naming: the board names the rival — company AND its CEO.
                            UUID ct = companies.postDeliveryContract("COMPANY", companyId, npcCompanyDisplay(book), null,
                                    "BREAD", 16, "Provisions for " + co.name(), reward, 72);
                            if (ct == null) companies.companyTreasuryDeposit(companyId, reward);
                        }
                    }
                    case ACCEPT_CONTRACT, DELIVER -> {
                        if (deliverable != null && companies.npcAcceptContract(deliverable.id(), companyId)) {
                            storage = new LinkedHashMap<>(storage);
                            storage.merge(deliverable.item(), -deliverable.amount(), Integer::sum);
                            town.companyStorage.put(companyId.toString(), storage);
                            companies.npcCompleteDelivery(deliverable.id(), companyId, deliverable.amount(), deliverable.reward());
                            deliverable = null;
                        }
                    }
                    case HIRE -> {
                        var f = factions.byId(factionId);
                        if (f != null) {
                            for (NpcRecord r : records.values()) {
                                if (r.ownerType() == OwnerType.FACTION && r.ownerId().equals(factionId.toString())
                                        && r.kind() == NpcKind.CITIZEN && r.role() == NpcRole.RESIDENT && r.state() == NpcState.ACTIVE) {
                                    r.setOwnerType(OwnerType.COMPANY);
                                    r.setOwnerId(companyId.toString());
                                    setRoleInternal(r, roleOfIndustry(String.valueOf(book.get("industry"))));
                                    companies.addEmployee(companyId, r.id());
                                    break;
                                }
                            }
                        }
                    }
                    case FIRE -> {
                        if (!workers.isEmpty()) {
                            NpcRecord w = workers.get(workers.size() - 1);
                            w.setOwnerType(OwnerType.FACTION);
                            w.setOwnerId(factionId.toString());
                            setRoleInternal(w, NpcRole.RESIDENT);
                        }
                    }
                    case ENTER_DEBT -> {
                        plugin.getLogger().warning("NPC company " + npcCompanyDisplay(book) + " entered debt flow (treasury " + (long) co.treasury() + ").");
                        NpcEvents.emit(plugin, "company_debt", String.valueOf(book.getOrDefault("ceo-name", "-")), "-",
                                npcCompanyDisplay(book) + " entered debt flow (treasury " + (long) co.treasury() + ").");
                    }
                    case WIND_DOWN -> {
                        for (NpcRecord r : new ArrayList<>(records.values())) {
                            if (r.ownerType() == OwnerType.COMPANY && r.ownerId().equals(companyId.toString())) {
                                r.setOwnerType(OwnerType.FACTION);
                                r.setOwnerId(factionId.toString());
                                if (r.kind() == NpcKind.WORKER) setRoleInternal(r, NpcRole.RESIDENT);
                            }
                        }
                        companies.disband(companyId, "NPC company wound down (insolvent)");
                        book.put("state", "WOUND_DOWN");
                        NpcEvents.emit(plugin, "dissolved", String.valueOf(book.getOrDefault("ceo-name", co.name())), "-",
                                npcCompanyDisplay(book) + " wound down in " + book.get("faction-name") + " (insolvent).");
                    }
                    default -> { }
                }
            }
            // §80 (1.5.39): the industry site — an NPC company with an HQ
            // (its home-faction anchor) and no site yet queues its works
            // ONCE; the stamp means a cancelled site is never silently
            // re-queued (re-ordering is a CEO/Director decision).
            if (plugin.getConfig().getBoolean("director.industry-sites-enabled", true)
                    && !book.containsKey("site-project-id")) {
                var host = factions.byId(factionId);
                if (host != null && host.hasHome() && TownPlanner.siteTemplateFor(co.industry()) != null) {
                    Location origin = new Location(Bukkit.getWorld(host.homeWorld()),
                            host.homeX(), host.homeY(), host.homeZ());
                    String err = startCompanySite(co, host, origin);
                    if (err == null) {
                        for (Map<String, Object> p : town.projects) {
                            if (co.id().toString().equals(String.valueOf(p.get("company-id")))
                                    && "ACTIVE".equals(p.get("state"))) {
                                book.put("site-project-id", String.valueOf(p.get("id")));
                                break;
                            }
                        }
                        save();
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------ §78 player-company Director (1.5.38)

    /** §78: the opt-in read — is this company's player-company Director on? */
    public boolean playerCompanyDirectorOn(UUID companyId) {
        var book = town.playerCompanyDirectors.get(companyId.toString());
        return book != null && Boolean.TRUE.equals(book.get("enabled"));
    }

    /**
     * §78 (1.5.38): the CEO's toggle for the player-company Director.
     * CEO-only, player-founded companies only (the §76 door company —
     * NPC and state companies run their own directors and are refused
     * by the same gate). Default OFF: no book, no direction. The book
     * lives in the town store beside the NPC-company books, keyed by
     * company id, and persists across restarts; it governs THIS
     * server's NPC employees of the company, because NPC records are
     * per-server even though the company is not.
     */
    public String setPlayerCompanyDirector(Player p, boolean on) {
        if (!companies.available()) return "ArgutusCompanies is not available — the company Director is off.";
        var co = playerCompanyCeoOf(p);
        if (co == null) return "You are not the CEO of a player-founded company — only its CEO directs it. (NPC and state companies run their own directors.)";
        var book = town.playerCompanyDirectors.computeIfAbsent(co.id().toString(), k -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("company-id", k);
            return m;
        });
        book.put("enabled", on);
        save();
        NpcEvents.emit(plugin, "company_director", co.name(), p.getName(),
                "Company Director turned " + (on ? "ON" : "OFF") + " for " + co.name() + " by its CEO.");
        return null;
    }

    /**
     * §78 (1.5.38) THE PLAYER-COMPANY DIRECTOR'S DAILY BEAT — the
     * NPC-company director's discipline on the §76 rails, for every
     * opted-in player company: shed back to the payroll reserve
     * (most-recently-hired first, by the Companies roster's hire
     * stamps), post the provisions contract when stores run low,
     * deliver from the open board, and hire from the
     * §76 pool (the CEO's household workers first, then his faction's
     * resident citizens) while the reserve covers the would-be
     * roster. Verdicts are PlayerCompanyDirectorMath's; every act is
     * logged through NpcEvents, the channel the NPC-company
     * director's own consequential acts use. The fences are
     * structural: nothing here touches player members, claims,
     * diplomacy, prices, or the CEO's faction Director — and with
     * the Companies hook down the beat does not run at all.
     */
    private void runPlayerCompanyDirectors() {
        if (!companies.available()) return;
        int cap = plugin.getConfig().getInt("caps.workers-per-company", 10);
        int reserveDays = plugin.getConfig().getInt("npc-companies.hire-reserve-days", 7);
        double adminFee = plugin.getConfig().getDouble("citizens.admin-fee-per-day", 1);
        boolean dirty = false;
        for (Map<String, Object> book : new ArrayList<>(town.playerCompanyDirectors.values())) {
            if (!Boolean.TRUE.equals(book.get("enabled"))) continue;
            UUID companyId = UUID.fromString(String.valueOf(book.get("company-id")));
            var co = companies.byId(companyId);
            if (co == null) {
                book.put("enabled", false);
                dirty = true;
                NpcEvents.emit(plugin, "company_director", String.valueOf(book.get("company-id")), "-",
                        "Company Director stood down — the company no longer exists.");
                continue;
            }
            // Defensive: a book on an NPC/state company is not this Director's company (the toggle refuses them).
            if (town.npcCompanies.containsKey(companyId.toString())) continue;
            if (phase9.stateCompanies.stream().anyMatch(c -> companyId.toString().equals(String.valueOf(c.get("company-id"))))) continue;
            UUID ceoId = co.ceo();
            // §84 (1.5.46): a listed CEO's company is cap-exempt — the
            // effective cap feeds both the Director's hiring judgement
            // and its shed-to-cap loop (the reserve judgement inside
            // shedNeeded is untouched: an exempt company still sheds
            // when it cannot afford its roster).
            int coCap = com.argutus.npcs.logic.PlayerCompanyDirectorMath.effectiveCap(cap, capExemptCeo(ceoId));
            var ceoFaction = factions.available() ? factions.factionOf(ceoId) : null;
            List<NpcRecord> employees = new ArrayList<>();
            for (NpcRecord r : records.values()) {
                if (r.ownerType() == OwnerType.COMPANY && r.ownerId().equals(companyId.toString())) employees.add(r);
            }
            double rosterCost = employees.stream().mapToDouble(r -> modifiersFor(r).dailyWage() + adminFee).sum();
            // The §76 pool, in the door's order: the CEO's household workers, then his faction's own people
            // (kind CITIZEN or WORKER, any role — the working crew; working states ACTIVE/UNPAID_WARNING).
            List<NpcRecord> pool = new ArrayList<>();
            for (NpcRecord r : records.values()) {
                if (r.ownerType() == OwnerType.PLAYER && r.ownerId().equals(ceoId.toString())
                        && r.kind() == NpcKind.WORKER
                        && (r.state() == NpcState.ACTIVE || r.state() == NpcState.UNPAID_WARNING)) pool.add(r);
            }
            if (ceoFaction != null) {
                for (NpcRecord r : records.values()) {
                    if (r.ownerType() == OwnerType.FACTION && r.ownerId().equals(ceoFaction.id().toString())
                            && (r.kind() == NpcKind.CITIZEN || r.kind() == NpcKind.WORKER)
                            && (r.state() == NpcState.ACTIVE || r.state() == NpcState.UNPAID_WARNING)) pool.add(r);
                }
            }
            double candidateCost = pool.stream().mapToDouble(r -> modifiersFor(r).dailyWage() + adminFee).min().orElse(0);
            Map<String, Integer> storage = town.companyStorage.getOrDefault(companyId.toString(), Map.of());
            int storageTotal = storage.values().stream().mapToInt(Integer::intValue).sum();
            // Open board (§18.4, 1.5.50): contestable immediately, same as NPC companies.
            CompaniesHook.ContractInfo deliverable = null;
            for (var ct : companies.openContracts()) {
                if (!"DELIVERY".equals(ct.kind()) || ct.acceptorCompany() != null) continue;
                if (companyId.equals(ct.posterId())) continue;
                if (storage.getOrDefault(ct.item(), 0) >= ct.amount()) { deliverable = ct; break; }
            }
            var snap = new com.argutus.npcs.logic.PlayerCompanyDirectorMath.Snapshot(co.treasury(), rosterCost, candidateCost,
                    employees.size(), coCap, pool.size(), reserveDays, storageTotal < 20, deliverable != null);
            for (var action : com.argutus.npcs.logic.PlayerCompanyDirectorMath.decide(snap)) {
                switch (action) {
                    case SHED -> {
                        if (ceoFaction == null) {
                            NpcEvents.emit(plugin, "company_director", co.name(), "-",
                                    co.name() + "'s Director would shed employees back to the reserve, but its CEO has no faction for them to land in — nobody was shed.");
                            break;
                        }
                        // Most-recently-hired first: the roster's hire stamps, newest first (unstamped = longest-serving, shed last).
                        List<NpcRecord> shedOrder = new ArrayList<>(employees);
                        shedOrder.sort(java.util.Comparator.comparingLong((NpcRecord r) -> companies.employeeHiredAt(companyId, r.id())).reversed());
                        for (NpcRecord w : shedOrder) {
                            double costNow = employees.stream().mapToDouble(r -> modifiersFor(r).dailyWage() + adminFee).sum();
                            if (employees.size() <= coCap && !com.argutus.npcs.logic.PlayerCompanyDirectorMath.shedNeeded(co.treasury(), costNow, employees.size(), reserveDays)) break;
                            releaseFromCompany(w, companyId, ceoFaction.id());
                            employees.remove(w);
                            dirty = true;
                            NpcEvents.fired(plugin, w.name(), co.name(),
                                    co.name() + "'s Director released " + w.name() + " back to " + ceoFaction.name() + " (payroll reserve).");
                        }
                    }
                    case POST_BUY_CONTRACT -> {
                        double reward = 60;
                        if (companies.companyTreasuryWithdraw(companyId, reward)) {
                            String ceoPlayer = Bukkit.getOfflinePlayer(ceoId).getName();
                            UUID ct = companies.postDeliveryContract("COMPANY", companyId,
                                    com.argutus.npcs.logic.CompanyNaming.display(co.name(), ceoPlayer), null,
                                    "BREAD", 16, "Provisions for " + co.name(), reward, 72);
                            if (ct == null) companies.companyTreasuryDeposit(companyId, reward);
                            else {
                                dirty = true;
                                NpcEvents.emit(plugin, "company_director", co.name(), "-",
                                        co.name() + "'s Director posted a provisions contract: 16 BREAD for " + (long) reward + " (company treasury).");
                            }
                        }
                    }
                    case DELIVER -> {
                        if (deliverable != null && companies.npcAcceptContract(deliverable.id(), companyId)) {
                            Map<String, Integer> st = new LinkedHashMap<>(town.companyStorage.getOrDefault(companyId.toString(), Map.of()));
                            st.merge(deliverable.item(), -deliverable.amount(), Integer::sum);
                            town.companyStorage.put(companyId.toString(), st);
                            companies.npcCompleteDelivery(deliverable.id(), companyId, deliverable.amount(), deliverable.reward());
                            dirty = true;
                            NpcEvents.emit(plugin, "company_director", co.name(), "-",
                                    co.name() + "'s Director delivered " + deliverable.amount() + " " + deliverable.item() + " on a board contract for " + (long) deliverable.reward() + ".");
                            deliverable = null;
                        }
                    }
                    case HIRE -> {
                        if (!pool.isEmpty()) {
                            NpcRecord hire = pool.get(0);
                            String source = hire.ownerType() == OwnerType.PLAYER ? "household" : "faction";
                            hireIntoCompany(hire, companyId);
                            employees.add(hire);
                            pool.remove(0);
                            dirty = true;
                            NpcEvents.hired(plugin, hire.name(), co.name(),
                                    co.name() + "'s Director hired " + hire.name() + " (" + hire.role().name().toLowerCase() + ") from the CEO's " + source + ".");
                        }
                    }
                }
            }
        }
        if (dirty) save();
    }

    // ------------------------------------------------------------ §89 company influence (1.5.51)

    private double infCfg(String key, double def) { return plugin.getConfig().getDouble("influence." + key, def); }

    private Map<String, Object> influenceBook(UUID companyId) {
        return town.companyInfluence.computeIfAbsent(companyId.toString(), k -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("company-id", k); m.put("opt-in", false); m.put("target", "");
            m.put("contributed", 0.0); m.put("last-spend", 0.0); m.put("seizure-risk", 0.0);
            m.put("scandals", 0); m.put("coup-opt-in", false);
            return m;
        });
    }

    private Map<String, Object> policyBook(UUID factionId) {
        return town.republicPolicy.computeIfAbsent(factionId.toString(), k -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("faction-id", k); m.put("barred", false);
            m.put("last-ballot-day", -999L); m.put("last-referendum-day", -999L);
            return m;
        });
    }

    private Map<String, Object> govToolBook(UUID factionId) {
        return town.govToolState.computeIfAbsent(factionId.toString(), k -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("faction-id", k); m.put("last-act-day", -999L);
            m.put("banned", ""); m.put("capped", ""); m.put("subsidized", "");
            m.put("movers", new ArrayList<String>());
            return m;
        });
    }

    private static boolean csvContains(Object csv, String id) {
        return csv != null && List.of(String.valueOf(csv).split(",")).contains(id);
    }

    private static String csvToggle(Object csv, String id, boolean add) {
        List<String> l = new ArrayList<>();
        if (csv != null && !String.valueOf(csv).isBlank()) l.addAll(List.of(String.valueOf(csv).split(",")));
        if (add && !l.contains(id)) l.add(id);
        if (!add) l.remove(id);
        return String.join(",", l);
    }

    /** File a legitimacy delta through Crown's sized door; record the mover for the politics panel. */
    public void fileLegitimacy(UUID factionId, double delta, String label) {
        if (delta == 0) return;
        var book = govToolBook(factionId);
        @SuppressWarnings("unchecked")
        List<String> movers = book.get("movers") instanceof List<?> l ? (List<String>) l : new ArrayList<>();
        movers.add(label + " (" + (delta > 0 ? "+" : "") + Math.round(delta * 10.0) / 10.0 + ")");
        while (movers.size() > 8) movers.remove(0);
        book.put("movers", movers);
        try {
            var crownPlugin = plugin.getServer().getPluginManager().getPlugin("ArgutusCrown");
            if (crownPlugin != null) {
                com.argutus.npcs.hook.CrownTriumphFiler.file(crownPlugin, factionId, (int) Math.round(delta), label);
            }
        } catch (RuntimeException ignored) {}
    }

    private String ceoDisplayName(CompaniesHook.CompanyInfo co, Map<String, Object> npcBook) {
        if (npcBook != null && npcBook.get("ceo-name") != null) return String.valueOf(npcBook.get("ceo-name"));
        NpcRecord r = records.get(co.ceo());
        if (r != null) return r.name();
        String p = Bukkit.getOfflinePlayer(co.ceo()).getName();
        return p == null ? co.ceo().toString().substring(0, 8) : p;
    }

    /**
     * §89 THE COMPANY-INFLUENCE DAILY BEAT: every company (NPC automatic,
     * player opt-in) lobbies for its climate-preferred government or
     * supports the incumbent, through the IdeologyPressure sympathy book,
     * aggregate-capped at 40% of the day's movement. Named CEOs on every
     * act. Then: coup funding, bribe discovery, private-official bribe
     * attempts, NPC government tools, non-profits + church charity arms.
     */
    private void companyInfluenceDaily() {
        if (!companies.available() || !factions.available()) return;
        if (!plugin.getConfig().getBoolean("influence.enabled", true)) return;
        // Gather per-faction wanted deltas first (aggregate cap needs the whole picture).
        record Act(CompaniesHook.CompanyInfo co, Map<String, Object> npcBook, FactionsHook.FactionInfo host,
                   String target, double spend, double points, boolean supporter, boolean playerCompany) {}
        Map<UUID, List<Act>> byFaction = new LinkedHashMap<>();
        for (var co : companies.allCompanies()) {
            Map<String, Object> npcBook = town.npcCompanies.get(co.id().toString());
            boolean npcCompany = npcBook != null && "ACTIVE".equals(npcBook.get("state"));
            Map<String, Object> book = influenceBook(co.id());
            if (!npcCompany && !Boolean.TRUE.equals(book.get("opt-in"))) continue;
            FactionsHook.FactionInfo host = null;
            if (npcCompany) {
                try { host = factions.byId(UUID.fromString(String.valueOf(npcBook.get("faction-id")))); }
                catch (RuntimeException ignored) {}
            } else {
                host = factions.factionOf(co.ceo());
            }
            if (host == null || host.governmentId() == null) continue;
            String gov = host.governmentId().toLowerCase();
            if (gov.equals("anarchist")) continue; // no state to influence
            boolean barred = gov.equals("republic") && Boolean.TRUE.equals(policyBook(host.id()).get("barred"));
            if (barred) continue; // §89.8: spend refused at the rail, not confiscated
            var tools = govToolBook(host.id());
            if (csvContains(tools.get("banned"), co.id().toString())) continue;
            String target = book.get("target") != null && !String.valueOf(book.get("target")).isBlank()
                    ? String.valueOf(book.get("target")).toLowerCase()
                    : com.argutus.npcs.logic.CompanyInfluenceMath.preferredGovernment(
                            liveClimates(), co.industry(),
                            infCfg("seizure-aversion", 0.5));
            boolean supporter = target.equals(gov);
            double reserve = infCfg("reserve-floor", 1000);
            double spend = com.argutus.npcs.logic.CompanyInfluenceMath.dailySpend(
                    co.treasury(), reserve, infCfg("spend-percent-cap", 0.05), infCfg("spend-flat-cap", 500));
            if (csvContains(tools.get("capped"), co.id().toString())) spend *= 0.5;
            if (spend <= 0) continue;
            NpcRecord ceoRec = records.get(co.ceo());
            double mod = com.argutus.npcs.logic.CompanyInfluenceMath.govModifier(gov, target,
                    ceoRec == null ? 1 : ceoRec.level(), supporter);
            double legitimacy = crown.available() ? crown.legitimacy(host.id()) : 50;
            double points = com.argutus.npcs.logic.CompanyInfluenceMath.sympathyFromSpend(
                    spend, infCfg("points-per-sqrt-coin", 0.08), infCfg("per-company-daily-cap", 1.5))
                    * mod * com.argutus.npcs.logic.CompanyInfluenceMath.legitimacySympathyFactor(legitimacy, !supporter);
            if (gov.equals("collective")) points = Math.max(points, infCfg("collective-floor-voice", 0.05));
            byFaction.computeIfAbsent(host.id(), k -> new ArrayList<>())
                    .add(new Act(co, npcBook, host, target, spend, points, supporter, !npcCompany));
        }
        for (var e : byFaction.entrySet()) {
            var host = e.getValue().get(0).host();
            boolean playerFaction = !phase9.isNpcFaction(host.id().toString());
            var entry = sympathyEntry(host, playerFaction);
            double wanted = e.getValue().stream().mapToDouble(Act::points).sum();
            double allowance = com.argutus.npcs.logic.CompanyInfluenceMath.aggregateAllowance(
                    infCfg("citizen-delta-baseline", 6.0), infCfg("aggregate-share-cap", 0.40),
                    infCfg("aggregate-floor-points", 0.6));
            double scale = com.argutus.npcs.logic.CompanyInfluenceMath.scaleToAllowance(wanted, allowance);
            for (Act a : e.getValue()) {
                if (!companies.companyTreasuryWithdraw(a.co().id(), a.spend())) continue;
                double pts = a.points() * scale * pressFactor(host, a.co().id().toString()); // §90.1
                // §90.3 lobbying may target a party: cheaper, leader may pocket a slice.
                String targetParty = String.valueOf(influenceBook(a.co().id()).getOrDefault("target-party", ""));
                if (!targetParty.isBlank()) {
                    for (var party : partiesOf(host.id())) {
                        if (!targetParty.equalsIgnoreCase(strOf(party, "name")) || !"ACTIVE".equals(party.get("state"))) continue;
                        double[] split = PartyMath.lobbyToParty(a.spend(),
                                BribeMath.susceptibility(strOf(party, "leader-trait")),
                                instCfg("party-lobby-pocket-cap", 0.4));
                        party.put("treasury", numOf(party, "treasury") + split[0]);
                        NpcRecord pleader = null;
                        try { pleader = records.get(UUID.fromString(strOf(party, "leader-id"))); }
                        catch (RuntimeException ignored) {}
                        if (pleader != null) pleader.setPurseBalance(pleader.purseBalance() + split[1]);
                        else party.put("treasury", numOf(party, "treasury") + split[1]);
                        if (split[1] > 0 && random.nextDouble() < instCfg("party-pocket-expose-chance", 0.1)) {
                            party.put("scandals", ((Number) party.getOrDefault("scandals", 0)).intValue() + 1);
                            postEvent("scandal", strOf(party, "leader-name") + " of " + party.get("name")
                                    + " pocketed lobbying coin in " + host.name() + " — exposed.");
                        }
                        pts *= PartyMath.lobbyToPartyMultiplier() * (a.spend() <= 0 ? 1 : split[0] / a.spend());
                        postEvent("party", CompanyNaming.display(a.co().name(), ceoDisplayName(a.co(), a.npcBook()))
                                + " lobbies through " + party.get("name") + " (leader " + party.get("leader-name") + ") in " + host.name() + ".");
                        break;
                    }
                }
                String display = com.argutus.npcs.logic.CompanyNaming.display(a.co().name(), ceoDisplayName(a.co(), a.npcBook()));
                Map<String, Object> book = influenceBook(a.co().id());
                book.put("last-spend", a.spend());
                book.put("contributed", ((Number) book.getOrDefault("contributed", 0)).doubleValue() + pts);
                if (a.supporter()) {
                    factions.treasuryDeposit(host.id(), a.spend()); // §71 donation rail
                    entry.sympathy = IdeologyPressure.applyDrift(entry.sympathy, a.target(), pts * 0.5);
                    fileLegitimacy(host.id(), Math.min(0.5, pts * 0.2) * pressFactor(host, a.co().id().toString()), display + " supports the regime in " + host.name());
                    postEvent("company_influence", display + " backs the " + host.governmentId() + " government of "
                            + host.name() + " (" + com.argutus.npcs.logic.CompanyInfluenceMath.spendTier(a.spend()) + " support).");
                } else {
                    entry.sympathy = IdeologyPressure.applyDrift(entry.sympathy, a.target(), pts);
                    double risk = com.argutus.npcs.logic.CompanyInfluenceMath.seizureRiskGain(
                            host.governmentId(), a.target(), a.spend());
                    if (risk > 0) book.put("seizure-risk",
                            ((Number) book.getOrDefault("seizure-risk", 0)).doubleValue() + risk);
                    postEvent("company_influence", display + " lobbies for " + a.target() + " in " + host.name()
                            + " (" + com.argutus.npcs.logic.CompanyInfluenceMath.spendTier(a.spend()) + " spend).");
                }
                maybeForceReferendum(a.co(), a.npcBook(), host, entry, a.target(), a.playerCompany(), playerFaction);
                maybeCoupFund(a.co(), a.npcBook(), host, entry, a.target(), a.supporter());
            }
        }
        bribeDiscoveryDaily();
        privateOfficialBribesDaily();
        npcGovToolsDaily();
        nonprofitsDaily();
        institutionsDaily(); // §90 (1.5.53)
        save();
    }

    private void maybeForceReferendum(CompaniesHook.CompanyInfo co, Map<String, Object> npcBook,
                                      FactionsHook.FactionInfo host, NpcFactionStore.FactionEntry entry,
                                      String target, boolean playerCompany, boolean playerFaction) {
        if (target.equalsIgnoreCase(host.governmentId())) return;
        double share = IdeologyPressure.shareOf(entry.sympathy, target);
        Map<String, Object> book = influenceBook(co.id());
        double contributed = ((Number) book.getOrDefault("contributed", 0)).doubleValue();
        double shareOfMovement = share <= 0 ? 0 : Math.min(1.0, contributed / share);
        var policy = policyBook(host.id());
        long lastRef = ((Number) policy.getOrDefault("last-referendum-day", -999L)).longValue();
        boolean barred = Boolean.TRUE.equals(policy.get("barred"));
        if (!com.argutus.npcs.logic.CompanyInfluenceMath.referendumEligible(share, shareOfMovement,
                playerCompany, playerFaction, host.governmentId(),
                town.dayIndex - lastRef, (long) infCfg("referendum-cooldown-days", 14), barred)) return;
        if (phase9.openBallots(entry.factionId).stream().anyMatch(b -> "REFERENDUM".equals(b.kind))) return;
        List<String> opts = List.of(target, host.governmentId().toLowerCase());
        int citizens = Math.max(1, citizensOf(host.id()).size());
        openBallot(entry, host, "REFERENDUM",
                "Referendum (forced by " + com.argutus.npcs.logic.CompanyNaming.display(co.name(), ceoDisplayName(co, npcBook))
                        + "): should " + host.name() + " adopt " + target + " as its government?",
                opts, "company:" + co.id(), blocsForOptions(opts, citizens, share / 100.0, entry));
        policy.put("last-referendum-day", town.dayIndex);
    }

    private void maybeCoupFund(CompaniesHook.CompanyInfo co, Map<String, Object> npcBook,
                               FactionsHook.FactionInfo host, NpcFactionStore.FactionEntry entry,
                               String target, boolean supporter) {
        if (supporter) return;
        if (co.treasury() < infCfg("coup-funding-treasury-threshold", 20000)) return;
        Map<String, Object> book = influenceBook(co.id());
        boolean npcCompany = npcBook != null;
        boolean allowed = npcCompany
                ? plugin.getConfig().getBoolean("influence.coup-funding-npc-default", true)
                : Boolean.TRUE.equals(book.get("coup-opt-in"));
        if (!allowed) return;
        double amount = Math.min(infCfg("coup-funding-daily-cap", 1000), co.treasury() * 0.02);
        if (amount <= 0 || !companies.companyTreasuryWithdraw(co.id(), amount)) return;
        entry.supportFunding += amount;
        entry.supportFunder = com.argutus.npcs.logic.CompanyNaming.display(co.name(), ceoDisplayName(co, npcBook));
    }

    /** §89.8: leader proposes the Republic corporate-involvement ballot (never decrees it). */
    public String proposePolicyBallot(Player p) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) return "You are in no faction.";
        if (!"republic".equalsIgnoreCase(f.governmentId())) return "Only a Republic chooses its corporate-involvement policy.";
        if (!f.leader().equals(p.getUniqueId())) return "Only the leader may propose the policy ballot.";
        var policy = policyBook(f.id());
        long last = ((Number) policy.getOrDefault("last-ballot-day", -999L)).longValue();
        if (town.dayIndex - last < (long) infCfg("policy-ballot-cooldown-days", 30))
            return "Policy ballot cooldown: " + ((long) infCfg("policy-ballot-cooldown-days", 30) - (town.dayIndex - last)) + " day(s) left.";
        boolean playerFaction = !phase9.isNpcFaction(f.id().toString());
        var entry = sympathyEntry(f, playerFaction);
        boolean barred = Boolean.TRUE.equals(policy.get("barred"));
        List<String> opts = barred ? List.of("ALLOW", "KEEP-BARRED") : List.of("BAR", "KEEP-ALLOWED");
        int citizens = Math.max(1, citizensOf(f.id()).size());
        openBallot(entry, f, "POLICY",
                "Corporate involvement in " + f.name() + ": " + (barred ? "allow companies back into government?" : "bar companies from government?"),
                opts, "policy", blocsForOptions(opts, citizens, 0.5, entry));
        policy.put("last-ballot-day", town.dayIndex);
        save();
        return null;
    }

    /** §89.7 leader government tools (player factions; NPC factions act via persona in the daily beat). */
    public String govTool(Player p, String tool, String companyName) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) return "You are in no faction.";
        if (!f.leader().equals(p.getUniqueId())) return "Only the faction leader wields government tools.";
        CompaniesHook.CompanyInfo co = null;
        for (var c : companies.allCompanies()) if (c.name().equalsIgnoreCase(companyName)) co = c;
        if (co == null) return "No company named " + companyName + ".";
        return applyGovTool(f, tool.toLowerCase(), co, p.getName());
    }

    private String applyGovTool(FactionsHook.FactionInfo f, String tool, CompaniesHook.CompanyInfo co, String actorName) {
        String gov = f.governmentId() == null ? "" : f.governmentId().toLowerCase();
        if (gov.equals("anarchist")) return "An Anarchist state has no tools — rivals, citizens, and exit limit companies here.";
        var tools = govToolBook(f.id());
        long last = ((Number) tools.getOrDefault("last-act-day", -999L)).longValue();
        if (town.dayIndex - last < (long) infCfg("gov-tool-cooldown-days", 7))
            return "Government-tool cooldown: " + ((long) infCfg("gov-tool-cooldown-days", 7) - (town.dayIndex - last)) + " day(s) left.";
        Map<String, Object> npcBook = town.npcCompanies.get(co.id().toString());
        String display = com.argutus.npcs.logic.CompanyNaming.display(co.name(), ceoDisplayName(co, npcBook));
        String result = switch (tool) {
            case "ban-lobbying" -> {
                if (!(gov.equals("fascist") || gov.equals("junta") || gov.equals("theocracy")))
                    yield "Only Fascist/Junta/Theocracy governments ban lobbying outright.";
                tools.put("banned", csvToggle(tools.get("banned"), co.id().toString(), true));
                fileLegitimacy(f.id(), -1.5, f.name() + " bans " + display + " from lobbying");
                yield display + " is banned from lobbying in " + f.name() + ".";
            }
            case "unban-lobbying" -> {
                tools.put("banned", csvToggle(tools.get("banned"), co.id().toString(), false));
                yield display + " may lobby in " + f.name() + " again.";
            }
            case "cap" -> {
                tools.put("capped", csvToggle(tools.get("capped"), co.id().toString(), true));
                if (!gov.equals("republic")) fileLegitimacy(f.id(), -1.0, f.name() + " caps " + display);
                yield display + " is capped in " + f.name() + " (influence spend halved).";
            }
            case "uncap" -> {
                tools.put("capped", csvToggle(tools.get("capped"), co.id().toString(), false));
                yield display + " is uncapped in " + f.name() + ".";
            }
            case "subsidize", "patronage", "charter" -> {
                double amount = infCfg("gov-subsidy-amount", 500);
                if (!factions.treasuryWithdraw(f.id(), amount)) yield f.name() + " treasury cannot fund the subsidy.";
                companies.companyTreasuryDeposit(co.id(), amount);
                tools.put("subsidized", csvToggle(tools.get("subsidized"), co.id().toString(), true));
                yield f.name() + " subsidizes " + display + " (" + (long) amount + " coin patronage).";
            }
            case "tithe", "tribute", "ceiling" -> {
                double amount = Math.min(co.treasury() * infCfg("gov-levy-percent", 0.05), infCfg("gov-levy-cap", 1000));
                if (amount <= 0 || !companies.companyTreasuryWithdraw(co.id(), amount))
                    yield display + " has nothing to levy.";
                factions.treasuryDeposit(f.id(), amount);
                yield f.name() + " levies " + (long) amount + " coin from " + display + ".";
            }
            case "audit" -> {
                Map<String, Object> book = influenceBook(co.id());
                int scandals = ((Number) book.getOrDefault("scandals", 0)).intValue();
                if (scandals > 0) {
                    double fine = Math.min(co.treasury() * 0.1, 250.0 * scandals);
                    if (fine > 0 && companies.companyTreasuryWithdraw(co.id(), fine)) factions.treasuryDeposit(f.id(), fine);
                    yield "Audit of " + display + ": " + scandals + " scandal(s) on record — fined " + (long) fine + ".";
                }
                fileLegitimacy(f.id(), com.argutus.npcs.logic.BribeMath.cleanActGain("clean-audit"),
                        display + " passes a clean audit in " + f.name());
                yield "Audit of " + display + ": clean. Certified.";
            }
            default -> "Tools: ban-lobbying | unban-lobbying | cap | uncap | subsidize | tithe | audit";
        };
        if (result.startsWith("Only") || result.startsWith("Tools:") || result.contains("cannot fund")) return result;
        tools.put("last-act-day", town.dayIndex);
        postEvent("gov_tool", result + " (ordered by " + actorName + ")");
        save();
        return null;
    }

    /** §89.7 NPC governments act on over-powerful companies via persona, on cooldown. */
    private void npcGovToolsDaily() {
        for (var f : factions.allFactions()) {
            if (!phase9.isNpcFaction(f.id().toString())) continue;
            var tools = govToolBook(f.id());
            long last = ((Number) tools.getOrDefault("last-act-day", -999L)).longValue();
            if (town.dayIndex - last < (long) infCfg("gov-tool-cooldown-days", 7)) continue;
            for (var co : companies.allCompanies()) {
                Map<String, Object> npcBook = town.npcCompanies.get(co.id().toString());
                boolean hosted = npcBook != null && f.id().toString().equals(String.valueOf(npcBook.get("faction-id")));
                if (!hosted) {
                    var cf = factions.factionOf(co.ceo());
                    hosted = cf != null && cf.id().equals(f.id());
                }
                if (!hosted) continue;
                double power = com.argutus.npcs.logic.CompanyInfluenceMath.power(co.treasury(), co.memberCount(), 0, 0);
                int band = com.argutus.npcs.logic.CompanyInfluenceMath.powerBand(power, f.treasuryBalance());
                if (band < 2) continue;
                String gov = f.governmentId() == null ? "" : f.governmentId().toLowerCase();
                String tool = switch (gov) {
                    case "fascist", "junta" -> "ban-lobbying";
                    case "collective", "theocracy", "warband" -> "tithe";
                    case "technocracy" -> "audit";
                    case "oligarchy", "monarchy", "feudal" -> "subsidize";
                    default -> "cap";
                };
                applyGovTool(f, tool, co, f.name() + " government");
                break;
            }
        }
    }

    // ------------------------------------------------------------ §89.9 bribes

    /** Named officials a briber can approach in a faction: leader + seated NPC officials. */
    public List<String[]> bribeOfficials(FactionsHook.FactionInfo f) {
        List<String[]> out = new ArrayList<>();
        String leaderName = Bukkit.getOfflinePlayer(f.leader()).getName();
        var entry = phase9.npcFaction(f.id().toString());
        String persona = entry == null ? "" : entry.persona;
        out.add(new String[]{f.leader().toString(),
                leaderName == null ? (entry == null ? "Leader" : entry.leaderName) : leaderName,
                "faction leader", persona});
        for (NpcRecord r : records.values()) {
            if (r.state() != NpcState.ACTIVE) continue;
            boolean seated = r.role() == NpcRole.PRIEST || r.role() == NpcRole.BANKER
                    || r.role() == NpcRole.SHOPKEEPER || r.role() == NpcRole.HEALER;
            if (!seated) continue;
            if (r.ownerType() == OwnerType.FACTION && r.ownerId().equals(f.id().toString()))
                out.add(new String[]{r.id().toString(), r.name(), r.role().name().toLowerCase(), r.trait()});
        }
        // §90: editors, union leaders, party leaders are private officials (§9 rails).
        for (var o : outletsOf(f.id()))
            out.add(new String[]{strOf(o, "editor-id").isBlank() ? strOf(o, "id") : strOf(o, "editor-id"),
                    strOf(o, "editor-name"), "editor of " + o.get("name"), strOf(o, "editor-trait")});
        for (var local : IndustryData.localsOfFaction(town.unionLocals, f.id().toString()))
            if (!strOf(local, "leader-name").isBlank())
                out.add(new String[]{strOf(local, "leader-id"), strOf(local, "leader-name"),
                        local.get("industry") + " union leader", strOf(local, "leader-trait")});
        for (var party : partiesOf(f.id()))
            if ("ACTIVE".equals(party.get("state")))
                out.add(new String[]{strOf(party, "leader-id"), strOf(party, "leader-name"),
                        "leader of " + party.get("name"), strOf(party, "leader-trait")});
        return out;
    }

    /** Offer a bribe from the caller's company. Returns error or null; confirmation handled by caller surface. */
    public String offerBribe(Player p, String officialName, String favour, double offered) {
        var co = companies.available() ? companies.companyOf(p.getUniqueId()) : null;
        if (co == null) return "You do not run a company — bribes are paid from a company treasury.";
        if (!com.argutus.npcs.logic.BribeMath.knownFavour(favour)) return "Unknown favour. /bribe favours lists them.";
        var f = factions.factionOf(p.getUniqueId());
        if (f == null) return "You are in no faction.";
        String[] official = null;
        for (String[] o : bribeOfficials(f)) if (o[1].equalsIgnoreCase(officialName)) official = o;
        if (official == null) return "No official named " + officialName + " here. /bribe officials lists them.";
        double power = com.argutus.npcs.logic.CompanyInfluenceMath.power(co.treasury(), co.memberCount(), 0, 0);
        double sus = com.argutus.npcs.logic.BribeMath.susceptibility(official[3]);
        double legitimacy = crown.available() ? crown.legitimacy(f.id()) : 50;
        double asking = com.argutus.npcs.logic.BribeMath.askingPrice(favour, power, sus, legitimacy);
        double amount = offered > 0 ? offered : asking;
        if (!companies.companyTreasuryWithdraw(co.id(), amount)) return co.name() + " treasury cannot cover " + (long) amount + ".";
        Map<String, Object> b = new LinkedHashMap<>();
        String id = UUID.randomUUID().toString().substring(0, 8);
        b.put("id", id); b.put("company-id", co.id().toString()); b.put("company", co.name());
        b.put("ceo", p.getName()); b.put("official-id", official[0]); b.put("official", official[1]);
        b.put("favour", favour.toLowerCase()); b.put("amount", amount); b.put("asking", asking);
        b.put("state", "OFFERED"); b.put("day", town.dayIndex); b.put("faction-id", f.id().toString());
        b.put("payer-type", "COMPANY");
        town.bribes.add(b);
        // NPC officials decide at once; player officials answer via /bribe offers.
        if (Bukkit.getPlayer(UUID.fromString(official[0])) == null) resolveNpcOfficialBribe(b, sus, f);
        save();
        return null;
    }

    private void resolveNpcOfficialBribe(Map<String, Object> b, double sus, FactionsHook.FactionInfo f) {
        double amount = ((Number) b.get("amount")).doubleValue();
        double asking = ((Number) b.getOrDefault("asking", amount)).doubleValue();
        double roll = random.nextDouble();
        if (roll < com.argutus.npcs.logic.BribeMath.acceptChance(amount, asking, sus)) {
            b.put("state", "ACTIVE");
            payOfficial(b, amount);
            applyFavour(b, f);
        } else if (random.nextDouble() < com.argutus.npcs.logic.BribeMath.reportChance(amount, asking, sus)) {
            b.put("state", "REPORTED");
            refundBribe(b);
            exposeBribe(b, f, true);
        } else {
            b.put("state", "DECLINED");
            refundBribe(b);
        }
    }

    private void payOfficial(Map<String, Object> b, double amount) {
        try {
            NpcRecord r = records.get(UUID.fromString(String.valueOf(b.get("official-id"))));
            if (r != null) { r.setPurseBalance(r.purseBalance() + amount); return; }
        } catch (RuntimeException ignored) {}
        // Player official: Vault deposit through the economy hook when present.
        try {
            var econ = plugin.getServer().getServicesManager().getRegistration(net.milkbowl.vault.economy.Economy.class);
            if (econ != null) econ.getProvider().depositPlayer(
                    Bukkit.getOfflinePlayer(UUID.fromString(String.valueOf(b.get("official-id")))), amount);
        } catch (RuntimeException ignored) {}
    }

    private void refundBribe(Map<String, Object> b) {
        double amount = ((Number) b.get("amount")).doubleValue();
        if ("COMPANY".equals(b.get("payer-type")) && b.get("company-id") != null)
            companies.companyTreasuryDeposit(UUID.fromString(String.valueOf(b.get("company-id"))), amount);
        else if (b.get("payer-id") != null) {
            NpcRecord r = records.get(UUID.fromString(String.valueOf(b.get("payer-id"))));
            if (r != null) r.setPurseBalance(r.purseBalance() + amount);
        }
    }

    /** Favours are real but bounded: they move flags/coin inside existing systems, never government type. */
    private void applyFavour(Map<String, Object> b, FactionsHook.FactionInfo f) {
        String favour = String.valueOf(b.get("favour"));
        String companyId = String.valueOf(b.getOrDefault("company-id", ""));
        var tools = govToolBook(f.id());
        switch (favour) {
            case "cap-exemption" -> tools.put("capped", csvToggle(tools.get("capped"), companyId, false));
            case "seizure-called-off", "nationalization-delayed" -> {
                if (!companyId.isBlank()) influenceBook(UUID.fromString(companyId)).put("seizure-risk", 0.0);
                tools.put("banned", csvToggle(tools.get("banned"), companyId, false));
            }
            case "arrears-forgiven", "tax-softened" -> {
                double amount = ((Number) b.get("amount")).doubleValue();
                if (!companyId.isBlank()) companies.companyTreasuryDeposit(UUID.fromString(companyId), amount * 0.5);
            }
            case "policy-ballot" -> {
                var policy = policyBook(f.id());
                policy.put("last-ballot-day", -999L); // the ballot may be proposed now
            }
            case "stop-lobbying" -> tools.put("banned", csvToggle(tools.get("banned"), companyId, true));
            case "press-burial" -> { // §90.1 editor buries a story; burial counter is the evidence
                for (var o : outletsOf(f.id()))
                    if (String.valueOf(b.get("official")).equals(strOf(o, "editor-name")))
                        o.put("buried", ((Number) o.getOrDefault("buried", 0)).intValue() + 1);
            }
            case "union-stand-down" -> { // §90.2 leader calls off a strike
                for (var local : IndustryData.localsOfFaction(town.unionLocals, f.id().toString()))
                    if (String.valueOf(b.get("official")).equals(strOf(local, "leader-name"))
                            && "STRIKING".equals(IndustryData.localState(local))) {
                        IndustryData.setLocalState(local, "SETTLED");
                        postEvent("union", "The " + local.get("industry") + " local (leader "
                                + local.get("leader-name") + ") stands down in " + f.name() + ".");
                    }
            }
            case "party-endorsement" -> { // §90.3 party endorses the payer's preferred government
                for (var party : partiesOf(f.id()))
                    if (String.valueOf(b.get("official")).equals(strOf(party, "leader-name"))) {
                        boolean pf = !phase9.isNpcFaction(f.id().toString());
                        var entry = sympathyEntry(f, pf);
                        entry.sympathy = IdeologyPressure.applyDrift(entry.sympathy,
                                strOf(party, "platform-gov"), 0.5);
                    }
            }
            default -> { /* charter/contract/audit/timing/rival/relocate: ledger favour, systems read the book */ }
        }
    }

    /** Player official answers an offer: accept | decline | report. */
    public String answerBribe(Player p, String id, String answer) {
        Map<String, Object> b = null;
        for (var x : town.bribes) if (id.equals(x.get("id"))) b = x;
        if (b == null) return "No bribe offer " + id + ".";
        if (!p.getUniqueId().toString().equals(String.valueOf(b.get("official-id"))))
            return "That offer was not made to you.";
        if (!"OFFERED".equals(b.get("state"))) return "That offer is already " + b.get("state") + ".";
        var f = factions.byId(UUID.fromString(String.valueOf(b.get("faction-id"))));
        switch (answer.toLowerCase()) {
            case "accept" -> {
                b.put("state", "ACTIVE");
                payOfficial(b, ((Number) b.get("amount")).doubleValue());
                if (f != null) applyFavour(b, f);
            }
            case "decline" -> { b.put("state", "DECLINED"); refundBribe(b); }
            case "report" -> {
                b.put("state", "REPORTED");
                refundBribe(b);
                if (f != null) {
                    exposeBribe(b, f, true);
                    fileLegitimacy(f.id(), com.argutus.npcs.logic.BribeMath.cleanActGain("report-bribe"),
                            p.getName() + " reports a bribe in " + f.name());
                }
            }
            default -> { return "Usage: /bribe accept|decline|report <id>"; }
        }
        save();
        return null;
    }

    private void exposeBribe(Map<String, Object> b, FactionsHook.FactionInfo f, boolean reported) {
        String display = b.get("company") + " (CEO " + b.get("ceo") + ")";
        postEvent("scandal", display + " bribed " + b.get("official") + " for " + b.get("favour")
                + " in " + f.name() + " — " + (reported ? "reported" : "exposed") + ".");
        boolean barred = Boolean.TRUE.equals(policyBook(f.id()).get("barred"));
        double cost = com.argutus.npcs.logic.BribeMath.scandalLegitimacyCost(
                ((Number) b.get("amount")).doubleValue(), 1, f.governmentId(), barred)
                * pressFactor(f, String.valueOf(b.getOrDefault("company-id", ""))); // §90.1
        fileLegitimacy(f.id(), -cost, "Bribery scandal in " + f.name() + ": " + display);
        if (b.get("company-id") != null && !String.valueOf(b.get("company-id")).isBlank()) {
            Map<String, Object> book = influenceBook(UUID.fromString(String.valueOf(b.get("company-id"))));
            book.put("scandals", ((Number) book.getOrDefault("scandals", 0)).intValue() + 1);
            book.put("seizure-risk", ((Number) book.getOrDefault("seizure-risk", 0)).doubleValue() + 2.0);
        }
        if (justice.available()) {
            justice.recordOffense(f.id(), String.valueOf(b.get("official-id")), String.valueOf(b.get("official")), "bribery");
        }
    }

    private void bribeDiscoveryDaily() {
        for (var b : new ArrayList<>(town.bribes)) {
            if (!"ACTIVE".equals(b.get("state"))) continue;
            var f = factions.byId(UUID.fromString(String.valueOf(b.get("faction-id"))));
            if (f == null) continue;
            int prior = 0;
            if (b.get("company-id") != null && !String.valueOf(b.get("company-id")).isBlank())
                prior = ((Number) influenceBook(UUID.fromString(String.valueOf(b.get("company-id"))))
                        .getOrDefault("scandals", 0)).intValue();
            double legitimacy = crown.available() ? crown.legitimacy(f.id()) : 50;
            boolean espAttention = records.values().stream().anyMatch(r -> r.isAgent()
                    && f.id().toString().equals(r.coverTarget())); // §90 espionage adjacency
            double chance = com.argutus.npcs.logic.BribeMath.discoveryChance(
                    ((Number) b.get("amount")).doubleValue(), prior, espAttention, f.governmentId(), legitimacy);
            if (random.nextDouble() < chance) {
                b.put("state", "EXPOSED");
                exposeBribe(b, f, false);
            } else if (town.dayIndex - ((Number) b.getOrDefault("day", town.dayIndex)).longValue()
                    > (long) infCfg("bribe-favour-days", 14)) {
                b.put("state", "EXPIRED");
            }
        }
    }

    /** §89.9 private officials initiate bribes from their own purse, capped frequency. */
    private void privateOfficialBribesDaily() {
        if (random.nextDouble() > infCfg("private-bribe-daily-chance", 0.25)) return;
        List<NpcRecord> candidates = new ArrayList<>();
        for (NpcRecord r : records.values()) {
            if (r.state() != NpcState.ACTIVE || r.purseBalance() < 300) continue;
            if (r.role() == NpcRole.PRIEST || r.role() == NpcRole.BANKER || r.role() == NpcRole.SHOPKEEPER)
                candidates.add(r);
        }
        if (candidates.isEmpty()) return;
        NpcRecord payer = candidates.get(random.nextInt(candidates.size()));
        UUID factionId = null;
        if (payer.ownerType() == OwnerType.FACTION) {
            try { factionId = UUID.fromString(payer.ownerId()); } catch (RuntimeException ignored) {}
        }
        if (factionId == null) return;
        var f = factions.byId(factionId);
        if (f == null) return;
        List<String> favourIds = new ArrayList<>(com.argutus.npcs.logic.BribeMath.favours().keySet());
        String favour = favourIds.get(random.nextInt(favourIds.size()));
        double amount = Math.min(payer.purseBalance() * 0.5,
                com.argutus.npcs.logic.BribeMath.askingPrice(favour, 0, 0.5, 50));
        if (amount < 50) return;
        payer.setPurseBalance(payer.purseBalance() - amount);
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("id", UUID.randomUUID().toString().substring(0, 8));
        b.put("company-id", ""); b.put("company", payer.name() + " (private)");
        b.put("ceo", payer.name()); b.put("payer-type", "PRIVATE"); b.put("payer-id", payer.id().toString());
        b.put("official-id", f.leader().toString());
        String leaderName = Bukkit.getOfflinePlayer(f.leader()).getName();
        b.put("official", leaderName == null ? "Leader" : leaderName);
        b.put("favour", favour); b.put("amount", amount); b.put("asking", amount);
        b.put("state", "OFFERED"); b.put("day", town.dayIndex); b.put("faction-id", f.id().toString());
        town.bribes.add(b);
        if (Bukkit.getPlayer(f.leader()) == null) resolveNpcOfficialBribe(b, 0.45, f);
    }

    // ------------------------------------------------------------ §89.11/12 non-profits + church charity arms

    private Map<String, Object> nonprofitBook(String id) {
        for (var n : town.nonprofits) if (id.equals(n.get("id"))) return n;
        return null;
    }

    /** Player founding: /npc nonprofit found <mission> <name...> — director is the founder. */
    public String foundNonprofit(Player p, String mission, String name) {
        if (!com.argutus.npcs.logic.NonprofitMath.knownMission(mission))
            return "Missions: " + String.join(", ", com.argutus.npcs.logic.NonprofitMath.MISSIONS);
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) return "You are in no faction.";
        long inFaction = town.nonprofits.stream()
                .filter(n -> f.id().toString().equals(n.get("faction-id")) && !"church".equals(n.get("kind"))
                        && "ACTIVE".equals(n.get("state"))).count();
        if (inFaction >= (long) infCfg("nonprofit-max-per-faction", 3))
            return f.name() + " already charters " + inFaction + " non-profits (cap).";
        Map<String, Object> n = new LinkedHashMap<>();
        n.put("id", UUID.randomUUID().toString().substring(0, 8));
        n.put("name", name); n.put("mission", mission.toLowerCase()); n.put("kind", "player");
        n.put("faction-id", f.id().toString()); n.put("director-id", p.getUniqueId().toString());
        n.put("director-name", p.getName()); n.put("treasury", 0.0);
        n.put("mission-total", 0.0); n.put("overhead-total", 0.0);
        n.put("state", "ACTIVE"); n.put("founded-day", town.dayIndex); n.put("scandals", 0);
        town.nonprofits.add(n);
        postEvent("nonprofit", name + " (" + com.argutus.npcs.logic.NonprofitMath.missionName(mission)
                + ", director " + p.getName() + ") chartered in " + f.name() + ".");
        save();
        return null;
    }

    public String donateNonprofit(Player p, String name, double amount) {
        Map<String, Object> n = null;
        for (var x : town.nonprofits) if (String.valueOf(x.get("name")).equalsIgnoreCase(name)) n = x;
        if (n == null) return "No non-profit named " + name + ".";
        if (amount <= 0) return "Amount must be positive.";
        var econ = plugin.getServer().getServicesManager().getRegistration(net.milkbowl.vault.economy.Economy.class);
        if (econ == null || !econ.getProvider().withdrawPlayer(p, amount).transactionSuccess())
            return "You cannot cover " + (long) amount + " coin.";
        n.put("treasury", ((Number) n.getOrDefault("treasury", 0)).doubleValue() + amount);
        postEvent("nonprofit", p.getName() + " donates " + (long) amount + " to " + n.get("name")
                + " (director " + n.get("director-name") + ").");
        save();
        return null;
    }

    public List<String> nonprofitLines(UUID factionId) {
        List<String> out = new ArrayList<>();
        for (var n : town.nonprofits) {
            if (factionId != null && !factionId.toString().equals(n.get("faction-id"))) continue;
            double ratio = com.argutus.npcs.logic.NonprofitMath.missionRatio(
                    ((Number) n.getOrDefault("mission-total", 0)).doubleValue(),
                    ((Number) n.getOrDefault("overhead-total", 0)).doubleValue());
            out.add(n.get("name") + " — " + com.argutus.npcs.logic.NonprofitMath.missionName(String.valueOf(n.get("mission")))
                    + ", director " + n.get("director-name") + " · treasury " + (long) ((Number) n.getOrDefault("treasury", 0)).doubleValue()
                    + " · mission ratio " + Math.round(ratio * 100) + "% · " + n.get("state"));
        }
        return out;
    }

    private void nonprofitsDaily() {
        churchCharityBackfill();
        npcNonprofitFounding();
        for (var n : new ArrayList<>(town.nonprofits)) {
            if (!"ACTIVE".equals(n.get("state"))) continue;
            var f = factions.byId(UUID.fromString(String.valueOf(n.get("faction-id"))));
            if (f == null) continue;
            double treasury = ((Number) n.getOrDefault("treasury", 0)).doubleValue();
            // Church charity arms draw the tithe slice from the host faction treasury (§89.12).
            if ("church".equals(n.get("kind"))) {
                double tithe = Math.min(infCfg("church-tithe-cap", 100),
                        f.treasuryBalance() * infCfg("church-tithe-percent", 0.01));
                if (tithe > 0 && factions.treasuryWithdraw(f.id(), tithe)) treasury += tithe;
            }
            double spend = com.argutus.npcs.logic.NonprofitMath.dailyMissionSpend(treasury,
                    infCfg("nonprofit-spend-percent", 0.10), infCfg("nonprofit-spend-cap", 300),
                    infCfg("nonprofit-surplus-ceiling", 5000));
            if (spend > 0) {
                treasury -= spend;
                n.put("mission-total", ((Number) n.getOrDefault("mission-total", 0)).doubleValue() + spend);
                double mod = com.argutus.npcs.logic.NonprofitMath.govModifier(f.governmentId(), String.valueOf(n.get("mission")));
                double gain = com.argutus.npcs.logic.NonprofitMath.legitimacyFromOutput(
                        spend, infCfg("nonprofit-legitimacy-per-sqrt", 0.05), infCfg("nonprofit-legitimacy-cap", 2.0)) * mod;
                fileLegitimacy(f.id(), gain * pressFactor(f, strOf(n, "id")), n.get("name") + " feeds " + f.name()); // §90.1
                boolean playerFaction = !phase9.isNpcFaction(f.id().toString());
                var entry = sympathyEntry(f, playerFaction);
                entry.sympathy = IdeologyPressure.applyDrift(entry.sympathy, f.governmentId().toLowerCase(),
                        Math.min(0.3, spend / 1000.0) * mod);
                if (spend >= 100) postEvent("nonprofit", n.get("name") + " (director " + n.get("director-name")
                        + ") runs its " + com.argutus.npcs.logic.NonprofitMath.missionName(String.valueOf(n.get("mission")))
                        + " in " + f.name() + " — the soup is real.");
            }
            n.put("treasury", treasury);
            // Ratio audit / fraud rail.
            double ratio = com.argutus.npcs.logic.NonprofitMath.missionRatio(
                    ((Number) n.getOrDefault("mission-total", 0)).doubleValue(),
                    ((Number) n.getOrDefault("overhead-total", 0)).doubleValue());
            int band = com.argutus.npcs.logic.NonprofitMath.ratioBand(ratio,
                    infCfg("nonprofit-ratio-healthy", 0.7), infCfg("nonprofit-ratio-review", 0.5));
            if (band < 2 && random.nextDouble() < com.argutus.npcs.logic.NonprofitMath.fraudDiscoveryChance(band, f.governmentId(), false)) {
                n.put("scandals", ((Number) n.getOrDefault("scandals", 0)).intValue() + 1);
                postEvent("scandal", n.get("name") + " (director " + n.get("director-name")
                        + ") fails its mission-ratio audit in " + f.name() + " — extraction suspected.");
                fileLegitimacy(f.id(), -3.0, "Non-profit fraud scandal: " + n.get("name"));
                if (band == 0) n.put("state", "REVOKED");
            }
        }
    }

    /** NPC citizens found a non-profit when the town suffers (hungry/unpaid share high), capped. */
    private void npcNonprofitFounding() {
        for (var f : factions.allFactions()) {
            long inFaction = town.nonprofits.stream()
                    .filter(n -> f.id().toString().equals(n.get("faction-id")) && !"church".equals(n.get("kind"))
                            && "ACTIVE".equals(n.get("state"))).count();
            if (inFaction >= (long) infCfg("nonprofit-max-per-faction", 3)) continue;
            List<NpcRecord> citizens = citizensOf(f.id());
            if (citizens.size() < 5) continue;
            long suffering = citizens.stream().filter(r -> r.unpaidDays() > 0).count();
            if ((double) suffering / citizens.size() < infCfg("nonprofit-suffering-share", 0.3)) continue;
            if (random.nextDouble() > 0.3) continue;
            NpcRecord director = citizens.stream().filter(r -> r.state() == NpcState.ACTIVE)
                    .max(java.util.Comparator.comparingInt(NpcRecord::level)).orElse(null);
            if (director == null) continue;
            String mission = com.argutus.npcs.logic.NonprofitMath.MISSIONS.get(
                    random.nextInt(com.argutus.npcs.logic.NonprofitMath.MISSIONS.size()));
            Map<String, Object> n = new LinkedHashMap<>();
            n.put("id", UUID.randomUUID().toString().substring(0, 8));
            n.put("name", f.name() + " " + com.argutus.npcs.logic.NonprofitMath.missionName(mission));
            n.put("mission", mission); n.put("kind", "npc");
            n.put("faction-id", f.id().toString()); n.put("director-id", director.id().toString());
            n.put("director-name", director.name()); n.put("treasury", 200.0);
            n.put("mission-total", 0.0); n.put("overhead-total", 0.0);
            n.put("state", "ACTIVE"); n.put("founded-day", town.dayIndex); n.put("scandals", 0);
            town.nonprofits.add(n);
            postEvent("nonprofit", n.get("name") + " founded in suffering " + f.name()
                    + " — director " + director.name() + ".");
        }
    }

    /** §89.12: every held temple auto-charters its charity arm (backfill + lifecycle), reflective Faith read. */
    private void churchCharityBackfill() {
        try {
            var faithPlugin = plugin.getServer().getPluginManager().getPlugin("ArgutusFaith");
            if (faithPlugin == null || !faithPlugin.isEnabled()) return;
            Object manager = faithPlugin.getClass().getMethod("manager").invoke(faithPlugin);
            if (manager == null) return;
            Object temples = manager.getClass().getMethod("temples").invoke(manager);
            if (!(temples instanceof List<?> list)) return;
            java.util.Set<String> liveTemples = new java.util.HashSet<>();
            for (Object t : list) {
                String templeId = String.valueOf(t.getClass().getMethod("id").invoke(t));
                String religionId = String.valueOf(t.getClass().getMethod("religionId").invoke(t));
                Object factionId = t.getClass().getMethod("factionId").invoke(t);
                liveTemples.add(templeId);
                boolean exists = town.nonprofits.stream().anyMatch(n -> templeId.equals(n.get("temple-id")));
                if (exists || factionId == null) continue;
                String religionName = religionId;
                try {
                    Object rn = manager.getClass().getMethod("religionName", String.class).invoke(manager, religionId);
                    if (rn != null && !String.valueOf(rn).isBlank()) religionName = String.valueOf(rn);
                } catch (ReflectiveOperationException ignored) {}
                var f = factions.byId((UUID) factionId);
                String directorName = "lay director";
                String directorId = "";
                for (NpcRecord r : records.values()) {
                    if (r.role() == NpcRole.PRIEST && r.state() == NpcState.ACTIVE
                            && r.ownerType() == OwnerType.FACTION && r.ownerId().equals(factionId.toString())) {
                        directorName = r.name(); directorId = r.id().toString(); break;
                    }
                }
                Map<String, Object> n = new LinkedHashMap<>();
                n.put("id", UUID.randomUUID().toString().substring(0, 8));
                n.put("name", religionName + " Relief");
                n.put("mission", "temple-charity"); n.put("kind", "church");
                n.put("temple-id", templeId); n.put("religion-id", religionId);
                n.put("faction-id", factionId.toString());
                n.put("director-id", directorId); n.put("director-name", directorName);
                n.put("treasury", 0.0); n.put("mission-total", 0.0); n.put("overhead-total", 0.0);
                n.put("state", "ACTIVE"); n.put("founded-day", town.dayIndex); n.put("scandals", 0);
                town.nonprofits.add(n);
                postEvent("nonprofit", religionName + " Relief chartered as the charity arm of the temple in "
                        + (f == null ? "its town" : f.name()) + " — director " + directorName + ".");
            }
            // Temple fell: charity arm dissolves, treasury to mission output (never the priest's purse).
            for (var n : town.nonprofits) {
                if ("church".equals(n.get("kind")) && "ACTIVE".equals(n.get("state"))
                        && !liveTemples.contains(String.valueOf(n.get("temple-id")))) {
                    n.put("state", "DISSOLVED");
                    n.put("mission-total", ((Number) n.getOrDefault("mission-total", 0)).doubleValue()
                            + ((Number) n.getOrDefault("treasury", 0)).doubleValue());
                    n.put("treasury", 0.0);
                    postEvent("nonprofit", n.get("name") + " dissolves with its temple — remaining coin to mission output.");
                }
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {}
    }

    /** §89 politics lines: company influence + legitimacy movers + non-profits for a faction. */
    public List<String> influenceLines(FactionsHook.FactionInfo f) {
        List<String> out = new ArrayList<>();
        out.add("— Company influence (§89) —");
        boolean any = false;
        for (var co : companies.allCompanies()) {
            Map<String, Object> npcBook = town.npcCompanies.get(co.id().toString());
            boolean hosted = npcBook != null && f.id().toString().equals(String.valueOf(npcBook.get("faction-id")));
            if (!hosted) {
                var cf = factions.factionOf(co.ceo());
                hosted = cf != null && cf.id().equals(f.id());
            }
            if (!hosted) continue;
            any = true;
            Map<String, Object> book = influenceBook(co.id());
            String target = book.get("target") != null && !String.valueOf(book.get("target")).isBlank()
                    ? String.valueOf(book.get("target"))
                    : com.argutus.npcs.logic.CompanyInfluenceMath.preferredGovernment(
                            liveClimates(), co.industry(), infCfg("seizure-aversion", 0.5));
            double power = com.argutus.npcs.logic.CompanyInfluenceMath.power(co.treasury(), co.memberCount(), 0, 0);
            out.add(com.argutus.npcs.logic.CompanyNaming.display(co.name(), ceoDisplayName(co, npcBook))
                    + " · prefers " + target + " · power band "
                    + com.argutus.npcs.logic.CompanyInfluenceMath.powerBand(power, f.treasuryBalance())
                    + " · last spend " + com.argutus.npcs.logic.CompanyInfluenceMath.spendTier(
                            ((Number) book.getOrDefault("last-spend", 0)).doubleValue())
                    + (((Number) book.getOrDefault("scandals", 0)).intValue() > 0
                            ? " · scandals " + book.get("scandals") : ""));
        }
        if (!any) out.add("No companies hosted here.");
        if ("republic".equalsIgnoreCase(f.governmentId()))
            out.add("Corporate involvement: " + (Boolean.TRUE.equals(policyBook(f.id()).get("barred")) ? "BARRED by ballot" : "allowed"));
        var tools = govToolBook(f.id());
        @SuppressWarnings("unchecked")
        List<String> movers = tools.get("movers") instanceof List<?> l ? (List<String>) l : List.of();
        if (!movers.isEmpty()) {
            out.add("Legitimacy movers:");
            for (String m : movers) out.add("  · " + m);
        }
        List<String> nps = nonprofitLines(f.id());
        if (!nps.isEmpty()) {
            out.add("— Non-profits —");
            out.addAll(nps);
        }
        out.addAll(pressLines(f));   // §90.1
        out.addAll(unionLeaderLines(f)); // §90.2
        out.addAll(partyLines(f));   // §90.3
        return out;
    }


    /** §89 player-company influence controls: opt-in / target <gov|auto> / coup on|off. */
    public String influenceToggle(Player p, String what, String value) {
        var co = companies.available() ? companies.companyOf(p.getUniqueId()) : null;
        if (co == null) return "You do not run a company.";
        Map<String, Object> book = influenceBook(co.id());
        switch (what.toLowerCase()) {
            case "on" -> book.put("opt-in", true);
            case "off" -> book.put("opt-in", false);
            case "target" -> book.put("target", value == null || value.equalsIgnoreCase("auto") ? "" : value.toLowerCase());
            case "coup" -> book.put("coup-opt-in", "on".equalsIgnoreCase(value));
            case "party" -> book.put("target-party", value == null || value.equalsIgnoreCase("none") ? "" : value);
            default -> { return "Usage: /npc influence on|off|target <gov|auto>|coup on|off|party <name|none>"; }
        }
        save();
        return null;
    }

    public List<String> bribeOfferLines(Player p) {
        List<String> out = new ArrayList<>();
        for (var b : town.bribes) {
            if (!"OFFERED".equals(b.get("state"))) continue;
            if (!p.getUniqueId().toString().equals(String.valueOf(b.get("official-id")))) continue;
            out.add("[" + b.get("id") + "] " + b.get("company") + " (CEO " + b.get("ceo") + ") offers "
                    + (long) ((Number) b.get("amount")).doubleValue() + " coin for: " + b.get("favour")
                    + " — /bribe accept|decline|report " + b.get("id"));
        }
        if (out.isEmpty()) out.add("No bribe offers await you.");
        return out;
    }

    public List<String> bribeLedgerLines(Player p) {
        List<String> out = new ArrayList<>();
        var co = companies.available() ? companies.companyOf(p.getUniqueId()) : null;
        for (var b : town.bribes) {
            boolean mine = co != null && co.id().toString().equals(String.valueOf(b.get("company-id")));
            boolean toMe = p.getUniqueId().toString().equals(String.valueOf(b.get("official-id")));
            if (!mine && !toMe) continue;
            out.add("[" + b.get("id") + "] " + b.get("company") + " (CEO " + b.get("ceo") + ") -> " + b.get("official")
                    + ": " + b.get("favour") + " for " + (long) ((Number) b.get("amount")).doubleValue()
                    + " coin — " + b.get("state"));
        }
        if (out.isEmpty()) out.add("Your bribe ledger is clean.");
        return out;
    }

    // ------------------------------------------------------------ §90 institutions wave 1 (1.5.53): press §13, unions/guilds §14, parties §15

    private double instCfg(String key, double def) { return plugin.getConfig().getDouble("institutions." + key, def); }
    private static double numOf(Map<String, Object> m, String k) { return m.get(k) instanceof Number n ? n.doubleValue() : 0; }
    private static String strOf(Map<String, Object> m, String k) { return String.valueOf(m.getOrDefault(k, "")); }

    /** Live Companies climate overrides, read reflectively from its config (climate.<gov>.<key>); SPEC defaults otherwise. */
    public Map<String, CompanyInfluenceMath.Climate> liveClimates() {
        Map<String, CompanyInfluenceMath.Climate> m = CompanyInfluenceMath.defaultClimates();
        try {
            var coPlugin = plugin.getServer().getPluginManager().getPlugin("ArgutusCompanies");
            if (coPlugin == null) return m;
            var cfg = coPlugin.getConfig();
            if (!cfg.isConfigurationSection("climate")) return m;
            for (String gov : CompanyInfluenceMath.GOVERNMENTS) {
                String p = "climate." + gov + ".";
                if (!cfg.isConfigurationSection("climate." + gov)) continue;
                var b = m.get(gov);
                m.put(gov, new CompanyInfluenceMath.Climate(
                        cfg.getBoolean(p + "charter-required", b.charterRequired()),
                        cfg.getDouble(p + "tax-rate", b.taxRate()),
                        cfg.getDouble(p + "upkeep-subsidy", b.upkeepSubsidy()),
                        cfg.getDouble(p + "contract-rate", b.contractRate()),
                        cfg.getDouble(p + "tribute-per-claim", b.tributePerClaim()),
                        cfg.getDouble(p + "claim-cost-factor", b.claimCostFactor()),
                        cfg.getDouble(p + "faith-premium", b.faithPremium()),
                        cfg.getDouble(p + "crew-amp", b.crewAmp()),
                        cfg.getBoolean(p + "seizures-allowed", b.seizuresAllowed())));
            }
        } catch (RuntimeException ignored) {}
        return m;
    }

    private NpcRecord namedCitizen(FactionsHook.FactionInfo f, java.util.Set<String> excludeIds) {
        NpcRecord best = null;
        for (NpcRecord r : citizensOf(f.id())) {
            if (r.state() != NpcState.ACTIVE || isChild(r)) continue;
            if (excludeIds != null && excludeIds.contains(r.id().toString())) continue;
            if (best == null || r.level() > best.level()) best = r;
        }
        return best;
    }

    private List<Map<String, Object>> outletsOf(UUID factionId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (var o : town.pressOutlets)
            if (factionId.toString().equals(o.get("faction-id")) && !"CLOSED".equals(o.get("state"))) out.add(o);
        return out;
    }

    private List<Map<String, Object>> partiesOf(UUID factionId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (var p : town.politicalParties) if (factionId.toString().equals(p.get("faction-id"))) out.add(p);
        return out;
    }

    private Map<String, Object> foundOutlet(FactionsHook.FactionInfo f, String kind, String name,
                                            String ownerId, String ownerName, NpcRecord editor) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("id", UUID.randomUUID().toString().substring(0, 8));
        o.put("name", name); o.put("kind", kind);
        o.put("faction-id", f.id().toString());
        o.put("owner-id", ownerId == null ? "" : ownerId);
        o.put("owner-name", ownerName == null ? "" : ownerName);
        o.put("editor-id", editor == null ? "" : editor.id().toString());
        o.put("editor-name", editor == null ? Names.pickName("HUMAN", name.hashCode()) : editor.name());
        o.put("editor-trait", editor == null ? "PRAGMATIST" : editor.trait());
        o.put("reach", PressMath.baseReach(kind, citizensOf(f.id()).size()));
        o.put("credibility", "underground".equals(kind) ? 0.65 : 0.55);
        o.put("treasury", 200.0); o.put("state", "ACTIVE");
        o.put("censored", false); o.put("buried", 0); o.put("founded-day", town.dayIndex);
        town.pressOutlets.add(o);
        postEvent("press", name + " (" + kind + ", editor " + o.get("editor-name") + ") begins publishing in " + f.name() + ".");
        return o;
    }

    /**
     * §90.1 amplification: reach x credibility of the faction's outlets
     * scales a published effect. Subject's own paper buries (counter
     * rises — espionage can prove it), rival-owned papers hit twice.
     */
    public double pressFactor(FactionsHook.FactionInfo f, String subjectOwnerId) {
        if (!plugin.getConfig().getBoolean("institutions.enabled", true)) return 1.0;
        double independent = 0, own = 0, rival = 0;
        Map<String, Object> ownOutlet = null;
        for (var o : outletsOf(f.id())) {
            double w = PressMath.weight(numOf(o, "reach"), numOf(o, "credibility"));
            if (Boolean.TRUE.equals(o.get("censored"))) w *= 0.2;
            String owner = strOf(o, "owner-id");
            if (subjectOwnerId != null && !subjectOwnerId.isBlank() && owner.equals(subjectOwnerId)) {
                own += w; ownOutlet = o;
            } else if (!owner.isBlank() && ("company".equals(o.get("kind")) || "party".equals(o.get("kind")))) rival += w;
            else independent += w;
        }
        double factor = PressMath.amplificationFactor(independent, own, rival,
                instCfg("press-max-boost", 1.0), instCfg("press-rival-factor", 2.0), instCfg("press-burial-factor", 1.0));
        if (ownOutlet != null && factor < 1.0)
            ownOutlet.put("buried", ((Number) ownOutlet.getOrDefault("buried", 0)).intValue() + 1);
        return factor;
    }

    public List<String> pressLines(FactionsHook.FactionInfo f) {
        List<String> out = new ArrayList<>();
        out.add("— Press (§90.1) —");
        var outlets = outletsOf(f.id());
        if (outlets.isEmpty()) out.add("No outlets publish in " + f.name() + " yet.");
        for (var o : outlets)
            out.add(o.get("name") + " (" + o.get("kind") + ", editor " + o.get("editor-name")
                    + (strOf(o, "owner-name").isBlank() ? "" : ", owner " + o.get("owner-name")) + ")"
                    + " · reach " + Math.round(numOf(o, "reach") * 100) + "% · credibility "
                    + Math.round(numOf(o, "credibility") * 100) + "%"
                    + (Boolean.TRUE.equals(o.get("censored")) ? " · CENSORED" : ""));
        return out;
    }

    public List<String> partyLines(FactionsHook.FactionInfo f) {
        List<String> out = new ArrayList<>();
        out.add("— Political parties (§90.3) —");
        var parties = partiesOf(f.id());
        if (parties.isEmpty()) out.add("No party has formalized in " + f.name() + " yet.");
        for (var p : parties)
            out.add(p.get("name") + " — platform " + p.get("platform-gov") + ", leader " + p.get("leader-name")
                    + " · members " + (long) numOf(p, "membership") + " · treasury " + (long) numOf(p, "treasury")
                    + " · " + p.get("state")
                    + (strOf(p, "candidate").isBlank() ? "" : " · candidate " + p.get("candidate")));
        return out;
    }

    public List<String> unionLeaderLines(FactionsHook.FactionInfo f) {
        List<String> out = new ArrayList<>();
        out.add("— Unions & guilds (§90.2; treatment: " + UnionGuildMath.treatment(f.governmentId()) + ") —");
        boolean any = false;
        for (var local : IndustryData.localsOfFaction(town.unionLocals, f.id().toString())) {
            if ("SUPPRESSED".equals(IndustryData.localState(local)) && !Boolean.TRUE.equals(local.get("underground"))) continue;
            any = true;
            out.add(local.getOrDefault("industry", "?") + " local — leader "
                    + local.getOrDefault("leader-name", "(none yet)") + " · " + IndustryData.localState(local)
                    + " · members " + IndustryData.members(local).size()
                    + " · fund " + (long) Math.ceil(IndustryData.fund(local))
                    + " · wage floor " + (long) numOf(local, "wage-floor-pct") + "%"
                    + (Boolean.TRUE.equals(local.get("quality-mark")) ? " · quality mark" : "")
                    + (Boolean.TRUE.equals(local.get("underground")) ? " · UNDERGROUND" : "")
                    + (strOf(local, "endorsement").isBlank() ? "" : " · endorses " + local.get("endorsement")));
        }
        if (!any) out.add("No union locals in " + f.name() + ".");
        return out;
    }

    // ---- §90 player acts (text + GUI share these calls) ----

    public String pressFound(Player p, String kind, String name) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) return "You are in no faction.";
        String k = kind == null ? "" : kind.toLowerCase();
        if (!PressMath.KINDS.contains(k) || k.equals("state") || k.equals("workers"))
            return "Kinds you can found: company | church | underground | party (state/workers papers are chartered by the government).";
        double cost = instCfg("press-found-cost", 500);
        var co = companies.available() ? companies.companyOf(p.getUniqueId()) : null;
        String ownerId = "", ownerName = p.getName();
        if (k.equals("company")) {
            if (co == null) return "A company paper needs your company.";
            boolean barred = "republic".equalsIgnoreCase(f.governmentId())
                    && Boolean.TRUE.equals(policyBook(f.id()).get("barred"));
            if (barred) return "Barred-involvement Republic: a company-owned paper IS corporate involvement (§89.8).";
            if (!companies.companyTreasuryWithdraw(co.id(), cost)) return co.name() + " treasury cannot cover " + (long) cost + ".";
            ownerId = co.id().toString(); ownerName = co.name();
        } else {
            var econ = plugin.getServer().getServicesManager().getRegistration(net.milkbowl.vault.economy.Economy.class);
            if (econ == null || !econ.getProvider().withdrawPlayer(p, cost).transactionSuccess())
                return "You cannot cover " + (long) cost + " coin.";
            ownerId = p.getUniqueId().toString();
        }
        foundOutlet(f, k, name, ownerId, ownerName, namedCitizen(f, null));
        save();
        return null;
    }

    private Map<String, Object> outletByName(FactionsHook.FactionInfo f, String name) {
        for (var o : outletsOf(f.id())) if (strOf(o, "name").equalsIgnoreCase(name)) return o;
        return null;
    }

    public String pressBuy(Player p, String outletName) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) return "You are in no faction.";
        var o = outletByName(f, outletName);
        if (o == null) return "No outlet named " + outletName + " here. /npc press lists them.";
        if ("state".equals(o.get("kind")) || "workers".equals(o.get("kind")))
            return o.get("name") + " is a public organ — not for sale.";
        var co = companies.available() ? companies.companyOf(p.getUniqueId()) : null;
        if (co == null) return "Outlets are bought by companies (editor retained, §90.1).";
        double price = PressMath.buyPrice(numOf(o, "reach"), numOf(o, "credibility"), numOf(o, "treasury"));
        if (!companies.companyTreasuryWithdraw(co.id(), price))
            return co.name() + " treasury cannot cover " + (long) price + ".";
        o.put("treasury", numOf(o, "treasury") + price);
        o.put("owner-id", co.id().toString()); o.put("owner-name", co.name()); o.put("kind", "company");
        o.put("credibility", PressMath.credibilityAfter(numOf(o, "credibility"), "bought-editor", 0));
        postEvent("press", co.name() + " buys " + o.get("name") + " (editor " + o.get("editor-name") + " retained) in " + f.name() + ".");
        save();
        return null;
    }

    public String pressAdvertise(Player p, double amount, String outletName) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) return "You are in no faction.";
        var o = outletByName(f, outletName);
        if (o == null) return "No outlet named " + outletName + " here.";
        var co = companies.available() ? companies.companyOf(p.getUniqueId()) : null;
        if (co == null) return "Advertising is a company spend.";
        if (amount <= 0 || !companies.companyTreasuryWithdraw(co.id(), amount))
            return co.name() + " treasury cannot cover " + (long) amount + ".";
        o.put("treasury", numOf(o, "treasury") + amount);
        o.put("credibility", PressMath.credibilityAfter(numOf(o, "credibility"), "advertising", 0));
        String target = influenceBook(co.id()).get("target") != null
                && !String.valueOf(influenceBook(co.id()).get("target")).isBlank()
                ? String.valueOf(influenceBook(co.id()).get("target"))
                : CompanyInfluenceMath.preferredGovernment(liveClimates(), co.industry(), infCfg("seizure-aversion", 0.5));
        boolean playerFaction = !phase9.isNpcFaction(f.id().toString());
        var entry = sympathyEntry(f, playerFaction);
        entry.sympathy = IdeologyPressure.applyDrift(entry.sympathy, target,
                PressMath.advertisingEffect(amount, numOf(o, "reach"), numOf(o, "credibility"),
                        instCfg("press-advertising-cap", 0.5)));
        postEvent("press", co.name() + " advertises in " + o.get("name") + " (editor " + o.get("editor-name") + ").");
        save();
        return null;
    }

    public String pressCensor(Player p, String outletName, boolean censor) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) return "You are in no faction.";
        if (!f.leader().equals(p.getUniqueId())) return "Only the faction leader censors the press.";
        var o = outletByName(f, outletName);
        if (o == null) return "No outlet named " + outletName + " here.";
        if (censor && !PressMath.canCensor(f.governmentId(), strOf(o, "kind")))
            return f.governmentId() + " government cannot censor a " + o.get("kind") + " outlet"
                    + ("republic".equalsIgnoreCase(f.governmentId()) ? " — press freedom is the law here." : ".");
        o.put("censored", censor);
        if (censor) {
            double cost = PressMath.censorshipLegitimacyCost(f.governmentId(),
                    PressMath.weight(numOf(o, "reach"), numOf(o, "credibility"))) * pressFactor(f, f.id().toString());
            fileLegitimacy(f.id(), -cost, f.name() + " censors " + o.get("name"));
            for (var u : outletsOf(f.id())) if ("underground".equals(u.get("kind")))
                u.put("credibility", PressMath.credibilityAfter(numOf(u, "credibility"), "censored", 0));
            postEvent("press", f.name() + " CENSORS " + o.get("name") + " (editor " + o.get("editor-name") + ") — underground pamphlets gain credibility.");
        } else postEvent("press", f.name() + " lifts censorship on " + o.get("name") + ".");
        save();
        return null;
    }

    private Map<String, Object> partyByName(FactionsHook.FactionInfo f, String name) {
        for (var p : partiesOf(f.id())) if (strOf(p, "name").equalsIgnoreCase(name)) return p;
        return null;
    }

    private Map<String, Object> foundParty(FactionsHook.FactionInfo f, String platformGov, String name,
                                           String leaderId, String leaderName, String leaderTrait, double treasury) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", UUID.randomUUID().toString().substring(0, 8));
        p.put("name", name); p.put("faction-id", f.id().toString());
        p.put("platform-gov", platformGov.toLowerCase());
        p.put("leader-id", leaderId); p.put("leader-name", leaderName); p.put("leader-trait", leaderTrait);
        p.put("treasury", treasury);
        boolean playerFaction = !phase9.isNpcFaction(f.id().toString());
        var entry = sympathyEntry(f, playerFaction);
        double share = IdeologyPressure.shareOf(entry.sympathy, platformGov);
        p.put("membership", PartyMath.membershipFromShare(citizensOf(f.id()).size(), Math.max(share, 5)));
        p.put("state", PartyMath.initialState(f.governmentId(), platformGov));
        p.put("founded-day", town.dayIndex); p.put("candidate", leaderName);
        p.put("donations", 0.0); p.put("scandals", 0);
        town.politicalParties.add(p);
        postEvent("party", name + " formalizes in " + f.name() + " — platform " + platformGov
                + ", leader " + leaderName + " (" + p.get("state") + ").");
        return p;
    }

    public String partyFound(Player p, String platformGov, String name) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) return "You are in no faction.";
        if (!CompanyInfluenceMath.GOVERNMENTS.contains(platformGov.toLowerCase()))
            return "Platform governments: " + String.join(", ", CompanyInfluenceMath.GOVERNMENTS);
        for (var x : partiesOf(f.id()))
            if (platformGov.equalsIgnoreCase(strOf(x, "platform-gov")) && !"DISSOLVED".equals(x.get("state")))
                return x.get("name") + " already carries the " + platformGov + " platform here.";
        double cost = instCfg("party-found-cost", 300);
        var econ = plugin.getServer().getServicesManager().getRegistration(net.milkbowl.vault.economy.Economy.class);
        if (econ == null || !econ.getProvider().withdrawPlayer(p, cost).transactionSuccess())
            return "You cannot cover " + (long) cost + " coin.";
        foundParty(f, platformGov, name, p.getUniqueId().toString(), p.getName(), "PRAGMATIST", cost);
        save();
        return null;
    }

    public String partyDonate(Player p, double amount, String partyName, boolean fromCompany) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) return "You are in no faction.";
        var party = partyByName(f, partyName);
        if (party == null) return "No party named " + partyName + " here. /npc party lists them.";
        if (amount <= 0) return "Amount must be positive.";
        String donor;
        if (fromCompany) {
            var co = companies.available() ? companies.companyOf(p.getUniqueId()) : null;
            if (co == null) return "You do not run a company.";
            if (!companies.companyTreasuryWithdraw(co.id(), amount)) return co.name() + " treasury cannot cover " + (long) amount + ".";
            donor = CompanyNaming.display(co.name(), p.getName());
        } else {
            var econ = plugin.getServer().getServicesManager().getRegistration(net.milkbowl.vault.economy.Economy.class);
            if (econ == null || !econ.getProvider().withdrawPlayer(p, amount).transactionSuccess())
                return "You cannot cover " + (long) amount + " coin.";
            donor = p.getName();
        }
        party.put("treasury", numOf(party, "treasury") + amount);
        party.put("donations", numOf(party, "donations") + amount);
        double honour = PartyMath.donationHonour(amount, f.governmentId(), strOf(party, "state"))
                * pressFactor(f, strOf(party, "id"));
        fileLegitimacy(f.id(), honour, donor + " donates to " + party.get("name"));
        postEvent("party", donor + " donates " + (long) amount + " to " + party.get("name")
                + " (leader " + party.get("leader-name") + ")" + ("BANNED".equals(party.get("state")) ? " — a banned party; the gift is a scandal." : "."));
        if ("BANNED".equals(party.get("state")))
            party.put("scandals", ((Number) party.getOrDefault("scandals", 0)).intValue() + 1);
        save();
        return null;
    }

    /** Leader acts on a party: ban | absorb | buy | campaign (party's own spend). */
    public String partyAct(Player p, String act, String partyName) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) return "You are in no faction.";
        var party = partyByName(f, partyName);
        if (party == null) return "No party named " + partyName + " here.";
        switch (act.toLowerCase()) {
            case "ban" -> {
                if (!f.leader().equals(p.getUniqueId())) return "Only the faction leader bans parties.";
                if (!PartyMath.banEligible(f.governmentId()))
                    return f.governmentId() + " government cannot ban parties by decree.";
                party.put("state", "BANNED");
                fileLegitimacy(f.id(), -2.0 * pressFactor(f, f.id().toString()), f.name() + " bans " + party.get("name"));
                postEvent("party", f.name() + " BANS " + party.get("name") + " (leader " + party.get("leader-name") + ").");
            }
            case "absorb" -> {
                if (!f.leader().equals(p.getUniqueId())) return "Only the faction leader absorbs parties.";
                if (!PartyMath.absorbEligible(f.governmentId())) return "Only a Collective absorbs parties into the state.";
                party.put("state", "ABSORBED");
                factions.treasuryDeposit(f.id(), numOf(party, "treasury"));
                party.put("treasury", 0.0);
                postEvent("party", f.name() + " absorbs " + party.get("name") + " — its treasury joins the pool.");
            }
            case "buy" -> {
                var co = companies.available() ? companies.companyOf(p.getUniqueId()) : null;
                if (co == null) return "Parties are bought by companies (Oligarchy is the market).";
                boolean playerFaction = !phase9.isNpcFaction(f.id().toString());
                double share = IdeologyPressure.shareOf(sympathyEntry(f, playerFaction).sympathy, strOf(party, "platform-gov"));
                double price = PartyMath.buyPrice(numOf(party, "treasury"), (int) numOf(party, "membership"), share);
                if (!companies.companyTreasuryWithdraw(co.id(), price))
                    return co.name() + " treasury cannot cover " + (long) price + ".";
                party.put("treasury", numOf(party, "treasury") + price);
                party.put("owner-id", co.id().toString()); party.put("owner-name", co.name());
                party.put("scandals", ((Number) party.getOrDefault("scandals", 0)).intValue() + 1);
                postEvent("party", co.name() + " BUYS " + party.get("name") + " (leader " + party.get("leader-name") + " retained).");
            }
            case "campaign" -> {
                if (!p.getUniqueId().toString().equals(strOf(party, "leader-id"))
                        && !f.leader().equals(p.getUniqueId()))
                    return "Only the party leader (or faction leader) orders its campaign.";
                double spend = PartyMath.campaignSpend(numOf(party, "treasury"),
                        instCfg("party-reserve", 200), instCfg("party-campaign-percent", 0.10),
                        instCfg("party-campaign-cap", 500));
                if (spend <= 0) return party.get("name") + " treasury is at its reserve — no campaign today.";
                party.put("treasury", numOf(party, "treasury") - spend);
                boolean playerFaction = !phase9.isNpcFaction(f.id().toString());
                var entry = sympathyEntry(f, playerFaction);
                double pts = PartyMath.campaignPoints(spend, 0, instCfg("party-campaign-points", 0.08),
                        instCfg("party-campaign-points-cap", 1.5)) * pressFactor(f, strOf(party, "id"));
                entry.sympathy = IdeologyPressure.applyDrift(entry.sympathy, strOf(party, "platform-gov"), pts);
                postEvent("party", party.get("name") + " (leader " + party.get("leader-name") + ") campaigns for "
                        + party.get("platform-gov") + " in " + f.name() + ".");
            }
            default -> { return "Acts: ban | absorb | buy | campaign"; }
        }
        save();
        return null;
    }

    private Map<String, Object> localByIndustry(FactionsHook.FactionInfo f, String industry) {
        for (var local : IndustryData.localsOfFaction(town.unionLocals, f.id().toString()))
            if (industry.equalsIgnoreCase(strOf(local, "industry"))) return local;
        return null;
    }

    /** §90.2 player acts: bargain | endorse <gov> | lockout | guild-entry. */
    public String unionAct(Player p, String act, String industry, String arg) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) return "You are in no faction.";
        var local = localByIndustry(f, industry);
        if (local == null) return "No " + industry + " local in " + f.name() + ". /union leaders lists them.";
        String leader = strOf(local, "leader-name");
        if (leader.isBlank()) leader = "(leaderless)";
        switch (act.toLowerCase()) {
            case "bargain" -> {
                if (!f.leader().equals(p.getUniqueId())) return "Only the faction leader bargains for the employer side.";
                return bargainLocal(f, local) ? null : "The " + industry + " local (leader " + leader + ") refuses — demand stands, arrears/strike theater follows.";
            }
            case "endorse" -> {
                if (arg == null || !CompanyInfluenceMath.GOVERNMENTS.contains(arg.toLowerCase()))
                    return "Endorse a government: " + String.join(", ", CompanyInfluenceMath.GOVERNMENTS);
                local.put("endorsement", arg.toLowerCase());
                boolean playerFaction = !phase9.isNpcFaction(f.id().toString());
                var entry = sympathyEntry(f, playerFaction);
                entry.sympathy = IdeologyPressure.applyDrift(entry.sympathy, arg.toLowerCase(),
                        UnionGuildMath.endorsementEffect(IndustryData.members(local).size(), citizensOf(f.id()).size(),
                                IndustryData.fund(local), instCfg("union-endorsement-cap", 1.0)));
                postEvent("union", "The " + industry + " local (leader " + leader + ") endorses " + arg + " in " + f.name() + ".");
            }
            case "lockout" -> {
                if (!f.leader().equals(p.getUniqueId())) return "Only the faction leader orders a lockout.";
                local.put("lockout-until", town.dayIndex + (long) instCfg("union-lockout-days", 3));
                IndustryData.setLocalState(local, "LOCKED");
                double grievance = UnionGuildMath.lockoutGrievance(IndustryData.members(local).size(),
                        (int) instCfg("union-lockout-days", 3));
                boolean playerFaction = !phase9.isNpcFaction(f.id().toString());
                var entry = sympathyEntry(f, playerFaction);
                String challenger = IdeologyPressure.leadingChallenger(entry.sympathy, f.governmentId());
                if (!challenger.isBlank())
                    entry.sympathy = IdeologyPressure.applyDrift(entry.sympathy, challenger, grievance);
                postEvent("union", f.name() + " LOCKS OUT the " + industry + " local (leader " + leader + ") — production stops, grievance grows.");
            }
            case "guild-entry" -> {
                double fee = UnionGuildMath.guildEntryFee(instCfg("guild-entry-fee", 100),
                        Boolean.TRUE.equals(local.get("quality-mark")));
                var econ = plugin.getServer().getServicesManager().getRegistration(net.milkbowl.vault.economy.Economy.class);
                if (econ == null || !econ.getProvider().withdrawPlayer(p, fee).transactionSuccess())
                    return "Guild entry costs " + (long) fee + " coin — you cannot cover it.";
                IndustryData.addFund(local, fee);
                postEvent("union", p.getName() + " pays the " + industry + " guild entry fee (" + (long) fee + ") to leader " + leader + ".");
            }
            default -> { return "Acts: bargain | endorse <gov> | lockout | guild-entry"; }
        }
        save();
        return null;
    }

    /** One bargaining round; true when a floor was agreed. */
    private boolean bargainLocal(FactionsHook.FactionInfo f, Map<String, Object> local) {
        double current = numOf(local, "wage-floor-pct");
        double demand = UnionGuildMath.bargainingDemandPct(current, IndustryData.arrearsDays(local),
                IndustryData.contentDays(local), IndustryData.members(local).size(),
                instCfg("union-wage-floor-cap", 40));
        double wageBill = Math.max(1, IndustryData.members(local).size()) * instCfg("union-wage-bill-per-member", 10);
        boolean strikeCredible = LaborUnionMath.canStrike(unionPolicyOf(f.governmentId()))
                && IndustryData.fund(local) > wageBill;
        boolean accepts = UnionGuildMath.employerAccepts(demand, current, f.treasuryBalance(), wageBill, strikeCredible);
        String leader = strOf(local, "leader-name");
        if (accepts && demand > current) {
            local.put("wage-floor-pct", demand);
            postEvent("union", "The " + local.get("industry") + " local (leader " + leader + ") bargains a "
                    + (long) demand + "% wage floor in " + f.name() + ".");
            return true;
        }
        if (accepts) return true;
        postEvent("union", "Bargaining fails in " + f.name() + ": the " + local.get("industry")
                + " local (leader " + leader + ") demands " + (long) demand + "% — the employer refuses.");
        return false;
    }

    // ---- §90 daily beat ----

    private void institutionsDaily() {
        if (!plugin.getConfig().getBoolean("institutions.enabled", true)) return;
        if (!factions.available()) return;
        pressDaily();
        unionsGuildsDaily();
        partiesDaily();
    }

    private void pressDaily() {
        for (var f : factions.allFactions()) {
            String gov = f.governmentId() == null ? "" : f.governmentId().toLowerCase();
            int citizens = citizensOf(f.id()).size();
            var outlets = outletsOf(f.id());
            // Native organ: state gazette / workers' paper / approved bulletin.
            String nativeKind = PressMath.nativeOutletKind(gov);
            if (!nativeKind.isBlank() && citizens >= instCfg("press-min-citizens", 5)
                    && outlets.stream().noneMatch(o -> nativeKind.equals(o.get("kind")))) {
                String name = f.name() + switch (nativeKind) {
                    case "workers" -> " Workers' Paper";
                    case "church" -> " Approved Bulletin";
                    default -> " Gazette";
                };
                foundOutlet(f, nativeKind, name, f.id().toString(), f.name() + " government", namedCitizen(f, null));
            }
            // Church bulletin per church charity arm.
            for (var n : town.nonprofits) {
                if (!"church".equals(n.get("kind")) || !"ACTIVE".equals(n.get("state"))) continue;
                if (!f.id().toString().equals(n.get("faction-id"))) continue;
                String name = strOf(n, "name").replace(" Relief", "") + " Bulletin";
                if (outlets.stream().noneMatch(o -> name.equals(o.get("name")))) {
                    NpcRecord priest = null;
                    try { priest = records.get(UUID.fromString(strOf(n, "director-id"))); }
                    catch (RuntimeException ignored) {}
                    foundOutlet(f, "church", name, strOf(n, "id"), strOf(n, "name"), priest);
                }
            }
            // Company papers for rich hosted companies; advertising by the rest.
            boolean barred = gov.equals("republic") && Boolean.TRUE.equals(policyBook(f.id()).get("barred"));
            if (companies.available()) for (var co : companies.allCompanies()) {
                Map<String, Object> npcBook = town.npcCompanies.get(co.id().toString());
                boolean hosted = npcBook != null && f.id().toString().equals(String.valueOf(npcBook.get("faction-id")));
                if (!hosted) { var cf = factions.factionOf(co.ceo()); hosted = cf != null && cf.id().equals(f.id()); }
                if (!hosted) continue;
                boolean hasPaper = outlets.stream().anyMatch(o -> co.id().toString().equals(o.get("owner-id")));
                if (!hasPaper && PressMath.companyPaperEligible(co.treasury(),
                        instCfg("press-company-paper-threshold", 10000), gov, barred)
                        && companies.companyTreasuryWithdraw(co.id(), instCfg("press-found-cost", 500))) {
                    foundOutlet(f, "company", co.name() + " Herald", co.id().toString(), co.name(),
                            namedCitizen(f, null));
                } else if (!outlets.isEmpty() && co.treasury() > instCfg("press-advertising-threshold", 5000)
                        && random.nextDouble() < instCfg("press-advertising-chance", 0.3)) {
                    var o = outlets.get(random.nextInt(outlets.size()));
                    double amount = instCfg("press-advertising-amount", 100);
                    if (companies.companyTreasuryWithdraw(co.id(), amount)) {
                        o.put("treasury", numOf(o, "treasury") + amount);
                        postEvent("press", CompanyNaming.display(co.name(), ceoDisplayName(co, npcBook))
                                + " advertises in " + o.get("name") + " (editor " + o.get("editor-name") + ").");
                    }
                }
            }
            // Underground pamphlets where censorship lives (or pamphlet wars).
            boolean censorship = outlets.stream().anyMatch(o -> Boolean.TRUE.equals(o.get("censored")));
            if (PressMath.undergroundEligible(gov, censorship, citizens, (int) instCfg("press-underground-min-citizens", 8))
                    && outlets.stream().noneMatch(o -> "underground".equals(o.get("kind")))) {
                foundOutlet(f, "underground", "The " + f.name() + " Pamphlet", "", "anonymous printers",
                        namedCitizen(f, null));
            }
            // NPC censorship + Oligarchy editor-buying.
            if (phase9.isNpcFaction(f.id().toString())) {
                for (var o : outletsOf(f.id())) {
                    if (!Boolean.TRUE.equals(o.get("censored")) && PressMath.canCensor(gov, strOf(o, "kind"))
                            && random.nextDouble() < instCfg("press-censorship-chance", 0.2)) {
                        o.put("censored", true);
                        fileLegitimacy(f.id(), -PressMath.censorshipLegitimacyCost(gov,
                                PressMath.weight(numOf(o, "reach"), numOf(o, "credibility"))),
                                f.name() + " censors " + o.get("name"));
                        postEvent("press", f.name() + " CENSORS " + o.get("name") + " (editor " + o.get("editor-name") + ").");
                    }
                    if (gov.equals("oligarchy") && "company".equals(o.get("kind"))
                            && random.nextDouble() < instCfg("press-editor-buy-chance", 0.1)) {
                        o.put("credibility", PressMath.credibilityAfter(numOf(o, "credibility"), "bought-editor", 0));
                        postEvent("press", "Word travels: the editor of " + o.get("name") + " (" + o.get("editor-name")
                                + ") has been bought in " + f.name() + ".");
                    }
                }
            }
            // Upkeep, reach/credibility drift.
            for (var o : outletsOf(f.id())) {
                double upkeep = PressMath.dailyUpkeep(strOf(o, "kind"), numOf(o, "reach"));
                double treasury = numOf(o, "treasury");
                if (treasury >= upkeep) o.put("treasury", treasury - upkeep);
                else {
                    boolean paid = switch (strOf(o, "kind")) {
                        case "state", "workers", "church" -> factions.treasuryWithdraw(f.id(), upkeep);
                        case "company" -> companies.available() && !strOf(o, "owner-id").isBlank()
                                && companies.companyTreasuryWithdraw(UUID.fromString(strOf(o, "owner-id")), upkeep);
                        default -> false;
                    };
                    if (!paid) o.put("credibility", PressMath.credibilityAfter(numOf(o, "credibility"), "advertising", 0.02));
                }
                o.put("reach", PressMath.reachAfter(numOf(o, "reach"), strOf(o, "kind"), citizens,
                        instCfg("press-reach-drift", 0.1)));
                o.put("credibility", PressMath.credibilityAfter(numOf(o, "credibility"), null,
                        instCfg("press-credibility-decay", 0.02)));
            }
        }
    }

    private void unionsGuildsDaily() {
        // Named leaders backfill + guild standing + apprenticeship.
        for (var local : town.unionLocals) {
            String fid = strOf(local, "factionId");
            var f = fid.isBlank() ? null : factions.byId(UUID.fromString(fid));
            if (f == null) continue;
            if (strOf(local, "leader-name").isBlank()) {
                NpcRecord leader = null;
                for (String mid : IndustryData.members(local)) {
                    try {
                        NpcRecord r = records.get(UUID.fromString(mid));
                        if (r != null && r.state() == NpcState.ACTIVE && (leader == null || r.level() > leader.level())) leader = r;
                    } catch (RuntimeException ignored) {}
                }
                if (leader == null) leader = namedCitizen(f, null);
                if (leader != null) {
                    local.put("leader-id", leader.id().toString());
                    local.put("leader-name", leader.name());
                    local.put("leader-trait", leader.trait());
                    if (!"SUPPRESSED".equals(IndustryData.localState(local)))
                        postEvent("union", leader.name() + " leads the " + local.get("industry") + " local in " + f.name() + ".");
                }
            }
            var pol = unionPolicyOf(f.governmentId());
            boolean guild = pol.mode() == LaborUnionMath.Mode.GUILD || pol.mode() == LaborUnionMath.Mode.CHARTERED;
            if (guild) {
                boolean mark = UnionGuildMath.qualityMarkEligible(IndustryData.contentDays(local),
                        IndustryData.arrearsAmount(local), IndustryData.members(local).size(),
                        (int) instCfg("guild-quality-min-members", 3));
                if (mark && !Boolean.TRUE.equals(local.get("quality-mark")))
                    postEvent("union", "The " + local.get("industry") + " guild of " + f.name()
                            + " (master " + local.get("leader-name") + ") earns its quality mark — contract preference follows.");
                local.put("quality-mark", mark);
                double gain = UnionGuildMath.apprenticeshipGain(IndustryData.members(local).size(), mark);
                for (String mid : IndustryData.members(local)) {
                    try {
                        NpcRecord r = records.get(UUID.fromString(mid));
                        if (r != null && r.state() == NpcState.ACTIVE) r.setEducation(Math.min(10, r.education() + gain));
                    } catch (RuntimeException ignored) {}
                }
            }
            // Underground organizing under ban/syndicate.
            if (UnionGuildMath.undergroundOrganizing(f.governmentId())
                    && "SUPPRESSED".equals(IndustryData.localState(local))
                    && !Boolean.TRUE.equals(local.get("underground"))) {
                local.put("underground", true);
                postEvent("union", "Underground organizing: the banned " + local.get("industry")
                        + " workers of " + f.name() + " meet in secret under " + local.get("leader-name") + ".");
            }
            // Lockout expiry.
            if ("LOCKED".equals(IndustryData.localState(local))
                    && town.dayIndex >= ((Number) local.getOrDefault("lockout-until", 0L)).longValue()) {
                IndustryData.setLocalState(local, "ACTIVE");
                postEvent("union", "The lockout of the " + local.get("industry") + " local in " + f.name() + " ends.");
            }
        }
        // Per-faction: bargaining round, coordinated strike, endorsement.
        for (var f : factions.allFactions()) {
            var locals = IndustryData.localsOfFaction(town.unionLocals, f.id().toString()).stream()
                    .filter(l -> !"SUPPRESSED".equals(IndustryData.localState(l))).toList();
            if (locals.isEmpty()) continue;
            if (town.dayIndex % Math.max(1, (long) instCfg("union-bargain-period-days", 7)) == 0)
                for (var local : locals) if (IndustryData.arrearsDays(local) > 0
                        || numOf(local, "wage-floor-pct") < UnionGuildMath.bargainingDemandPct(
                                numOf(local, "wage-floor-pct"), 0, IndustryData.contentDays(local),
                                IndustryData.members(local).size(), instCfg("union-wage-floor-cap", 40)))
                    bargainLocal(f, local);
            long striking = locals.stream().filter(l -> "STRIKING".equals(IndustryData.localState(l))).count();
            if (UnionGuildMath.coordinatedStrike((int) striking, locals.size(),
                    instCfg("union-coordinated-strike-share", 0.5))) {
                for (var local : locals) {
                    if ("STRIKING".equals(IndustryData.localState(local)) || "LOCKED".equals(IndustryData.localState(local))) continue;
                    if (!LaborUnionMath.canStrike(unionPolicyOf(f.governmentId()))) continue;
                    IndustryData.setLocalState(local, "STRIKING");
                    postEvent("union", "COORDINATED STRIKE in " + f.name() + ": the " + local.get("industry")
                            + " local (leader " + local.get("leader-name") + ") walks out with the others.");
                }
            }
            // Endorsement follows contentment; sympathy tick when it changes.
            boolean playerFaction = !phase9.isNpcFaction(f.id().toString());
            var entry = sympathyEntry(f, playerFaction);
            String challenger = IdeologyPressure.leadingChallenger(entry.sympathy, f.governmentId());
            for (var local : locals) {
                String endorse = IndustryData.arrearsDays(local) > 0 && !challenger.isBlank()
                        ? challenger : f.governmentId().toLowerCase();
                if (!endorse.equals(strOf(local, "endorsement"))) {
                    local.put("endorsement", endorse);
                    entry.sympathy = IdeologyPressure.applyDrift(entry.sympathy, endorse,
                            UnionGuildMath.endorsementEffect(IndustryData.members(local).size(),
                                    citizensOf(f.id()).size(), IndustryData.fund(local),
                                    instCfg("union-endorsement-cap", 1.0)));
                    postEvent("union", "The " + local.get("industry") + " local (leader " + local.get("leader-name")
                            + ") endorses " + endorse + " in " + f.name() + ".");
                }
            }
        }
    }

    private void partiesDaily() {
        for (var f : factions.allFactions()) {
            boolean playerFaction = !phase9.isNpcFaction(f.id().toString());
            var entry = sympathyEntry(f, playerFaction);
            int citizens = citizensOf(f.id()).size();
            // Movement over threshold formalizes.
            String challenger = IdeologyPressure.leadingChallenger(entry.sympathy, f.governmentId());
            if (!challenger.isBlank()) {
                double share = IdeologyPressure.shareOf(entry.sympathy, challenger);
                boolean exists = partiesOf(f.id()).stream().anyMatch(p ->
                        challenger.equalsIgnoreCase(strOf(p, "platform-gov")) && !"DISSOLVED".equals(p.get("state")));
                if (PartyMath.formationEligible(share, instCfg("party-formation-threshold", 25), exists,
                        citizens, (int) instCfg("party-min-citizens", 8))) {
                    NpcRecord leader = namedCitizen(f, null);
                    if (leader != null) foundParty(f, challenger,
                            IdeologyPressure.movementName(challenger), leader.id().toString(),
                            leader.name(), leader.trait(), instCfg("party-founding-treasury", 300));
                }
            }
            double opposing = 0;
            for (var p : partiesOf(f.id()))
                if ("ACTIVE".equals(p.get("state")) && strOf(p, "platform-gov").equalsIgnoreCase(f.governmentId()))
                    opposing += PartyMath.campaignSpend(numOf(p, "treasury"), instCfg("party-reserve", 200),
                            instCfg("party-campaign-percent", 0.10), instCfg("party-campaign-cap", 500));
            for (var p : new ArrayList<>(partiesOf(f.id()))) {
                if (!"ACTIVE".equals(p.get("state"))) continue;
                double share = IdeologyPressure.shareOf(entry.sympathy, strOf(p, "platform-gov"));
                p.put("membership", PartyMath.membershipFromShare(citizens, Math.max(share, 2)));
                if (strOf(p, "candidate").isBlank()) p.put("candidate", strOf(p, "leader-name"));
                // Campaign spend vs spend, published through the press.
                double spend = PartyMath.campaignSpend(numOf(p, "treasury"), instCfg("party-reserve", 200),
                        instCfg("party-campaign-percent", 0.10), instCfg("party-campaign-cap", 500));
                if (spend > 0) {
                    p.put("treasury", numOf(p, "treasury") - spend);
                    double pts = PartyMath.campaignPoints(spend,
                            strOf(p, "platform-gov").equalsIgnoreCase(f.governmentId()) ? 0 : opposing,
                            instCfg("party-campaign-points", 0.08), instCfg("party-campaign-points-cap", 1.5))
                            * pressFactor(f, strOf(p, "id"));
                    entry.sympathy = IdeologyPressure.applyDrift(entry.sympathy, strOf(p, "platform-gov"), pts);
                }
                // Party paper once it can afford one.
                boolean hasPaper = outletsOf(f.id()).stream().anyMatch(o -> strOf(p, "id").equals(o.get("owner-id")));
                if (!hasPaper && numOf(p, "treasury") > instCfg("party-paper-threshold", 2000)) {
                    p.put("treasury", numOf(p, "treasury") - instCfg("press-found-cost", 500));
                    NpcRecord editor = null;
                    try { editor = records.get(UUID.fromString(strOf(p, "leader-id"))); }
                    catch (RuntimeException ignored) {}
                    foundOutlet(f, "party", strOf(p, "name") + " Voice", strOf(p, "id"), strOf(p, "name"), editor);
                }
                // Split on scandal.
                int scandals = ((Number) p.getOrDefault("scandals", 0)).intValue();
                if (PartyMath.splitDue(scandals, (int) instCfg("party-split-scandals", 3),
                        random.nextDouble(), instCfg("party-split-chance", 0.5))) {
                    double shareSplit = PartyMath.splitShare(scandals,
                            BribeMath.susceptibility(strOf(p, "leader-trait")));
                    double splinterTreasury = numOf(p, "treasury") * shareSplit;
                    p.put("treasury", numOf(p, "treasury") - splinterTreasury);
                    p.put("scandals", 0);
                    NpcRecord leader = namedCitizen(f, java.util.Set.of(strOf(p, "leader-id")));
                    postEvent("party", strOf(p, "name") + " SPLITS on scandal in " + f.name()
                            + " — a splinter walks out under " + (leader == null ? "a new leader" : leader.name()) + ".");
                    if (leader != null) {
                        var splinter = foundParty(f, strOf(p, "platform-gov"),
                                strOf(p, "name") + " (True)", leader.id().toString(), leader.name(),
                                leader.trait(), splinterTreasury);
                        splinter.put("state", "ACTIVE");
                    }
                }
            }
            // NPC government acts: ban / absorb opposition parties.
            if (phase9.isNpcFaction(f.id().toString())) {
                for (var p : partiesOf(f.id())) {
                    if (!"ACTIVE".equals(p.get("state"))) continue;
                    if (strOf(p, "platform-gov").equalsIgnoreCase(f.governmentId())) continue;
                    if (PartyMath.banEligible(f.governmentId())
                            && random.nextDouble() < instCfg("party-ban-chance", 0.15)) {
                        p.put("state", "BANNED");
                        fileLegitimacy(f.id(), -2.0 * pressFactor(f, f.id().toString()),
                                f.name() + " bans " + p.get("name"));
                        postEvent("party", f.name() + " BANS " + p.get("name") + " (leader " + p.get("leader-name") + ").");
                    } else if (PartyMath.absorbEligible(f.governmentId())
                            && random.nextDouble() < instCfg("party-absorb-chance", 0.15)) {
                        p.put("state", "ABSORBED");
                        factions.treasuryDeposit(f.id(), numOf(p, "treasury"));
                        p.put("treasury", 0.0);
                        postEvent("party", f.name() + " absorbs " + p.get("name") + " into the collective.");
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------ §80 industry sites + corporate offices (1.5.39)

    /**
     * §80: does this company's industry site STAND (a COMPLETE project
     * stamped with its id under its current industry's site template)?
     * Companies that cannot be read, and industries with no site
     * template, read as standing - the output gate never punishes a
     * company for a site its industry does not have.
     */
    public boolean companySiteStands(UUID companyId) {
        if (companyId == null) return true;
        var co = companies.byId(companyId);
        if (co == null) return true;
        String template = TownPlanner.siteTemplateFor(co.industry());
        if (template == null) return true;
        for (Map<String, Object> p : town.projects) {
            if ("COMPLETE".equals(p.get("state")) && template.equals(p.get("template"))
                    && companyId.toString().equals(String.valueOf(p.get("company-id")))) return true;
        }
        return false;
    }

    /** §80: the company's ACTIVE site project, if one is being built. */
    public Map<String, Object> companySiteProject(UUID companyId) {
        for (Map<String, Object> p : town.projects) {
            if ("ACTIVE".equals(p.get("state"))
                    && companyId.toString().equals(String.valueOf(p.get("company-id")))) return p;
        }
        return null;
    }

    /**
     * §80: start a company's industry site (or its CORPORATE_OFFICE when
     * the template argument names it) under a host faction's builders.
     * The project is a normal §19 build - real materials drawn from the
     * COMPANY's own material store, stepped by the host faction's
     * builders live and in the away-work pass - stamped with the
     * company id so completion is the company's asset. The HQ law gate
     * (Companies §21) judges the company's current HQ first: no lawful
     * HQ, no site. Returns an error string, or null on a started build.
     */
    public String startCompanySite(CompaniesHook.CompanyInfo co, FactionsHook.FactionInfo host, Location hqOrigin) {
        String template = TownPlanner.siteTemplateFor(co.industry());
        if (template == null) return co.name() + "'s industry (" + co.industry() + ") has no industry site.";
        if (companySiteStands(co.id())) return co.name() + "'s " + template.replace('_', ' ') + " already stands.";
        if (companySiteProject(co.id()) != null) return co.name() + "'s industry site is already being built.";
        String hqRefusal = companies.hqLawVerdict(co.id());
        if (hqRefusal != null) return hqRefusal;
        int[] fp = Templates.footprint(template);
        Location origin = hqOrigin.clone().add(fp[0] + 3, 0, 0);
        Map<String, Object> p = build.startProject(host, template, origin, "stay", companyKey(co.id()), null);
        if (p == null) return "The builders refused the " + template.replace('_', ' ') + " site here.";
        p.put("company-id", co.id().toString());
        p.put("company-name", co.name());
        save();
        return null;
    }

    /**
     * §80: the CORPORATE_OFFICE build - the physical HQ a company raises
     * on its HQ claim once the office template is ordered. Same rails
     * as the industry site (company store materials, host builders,
     * §21 HQ law gate), tracked as the company's office project.
     */
    public String startCompanyOffice(CompaniesHook.CompanyInfo co, FactionsHook.FactionInfo host, Location hqOrigin) {
        for (Map<String, Object> p : town.projects) {
            if ("CORPORATE_OFFICE".equals(p.get("template"))
                    && co.id().toString().equals(String.valueOf(p.get("company-id")))
                    && ("ACTIVE".equals(p.get("state")) || "COMPLETE".equals(p.get("state")))) {
                return co.name() + "'s corporate office " + ("ACTIVE".equals(p.get("state")) ? "is already being built." : "already stands.");
            }
        }
        String hqRefusal = companies.hqLawVerdict(co.id());
        if (hqRefusal != null) return hqRefusal;
        int[] fp = Templates.footprint("CORPORATE_OFFICE");
        Location origin = hqOrigin.clone().add(fp[0] + 3, 0, 0);
        Map<String, Object> p = build.startProject(host, "CORPORATE_OFFICE", origin, "stay", companyKey(co.id()), null);
        if (p == null) return "The builders refused the corporate office site here.";
        p.put("company-id", co.id().toString());
        p.put("company-name", co.name());
        save();
        return null;
    }

    /** §80: where a company's HQ sits, as a location - its HQ claim centre, or null when it has no HQ claim. */
    public Location companyHqLocation(CompaniesHook.CompanyInfo co) {
        String key = companies.companyHqClaimKey(co.id());
        if (key == null) return null;
        String[] parts = key.split(":");
        if (parts.length != 3) return null;
        World world = Bukkit.getWorld(parts[0]);
        if (world == null) return null;
        try {
            int cx = Integer.parseInt(parts[1]) * 16 + 8;
            int cz = Integer.parseInt(parts[2]) * 16 + 8;
            return new Location(world, cx, world.getHighestBlockYAt(cx, cz) + 1, cz);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * §80: the player door - a company CEO orders the company's industry
     * site (or, with "office", its CORPORATE_OFFICE). The host faction
     * is the HQ territory's owner, falling back to the CEO's own
     * faction; its builders raise the build from the company's store.
     */
    public String orderCompanyBuild(Player actor, boolean office) {
        if (!companies.available()) return "ArgutusCompanies is not available.";
        var co = companies.companyOf(actor.getUniqueId());
        if (co == null) return "You don't belong to a company.";
        if (!co.ceo().equals(actor.getUniqueId())) return "Only the company's CEO can order company builds.";
        Location hq = companyHqLocation(co);
        FactionsHook.FactionInfo host = null;
        if (hq != null && factions.available()) host = factions.claimOwnerAt(hq);
        if (host == null && factions.available()) host = factions.factionOf(actor.getUniqueId());
        if (host == null) return "No host faction for the build - the HQ must sit in a faction's territory (or you must belong to one).";
        if (hq == null) {
            if (!host.hasHome()) return host.name() + " has no home anchor to build beside.";
            hq = new Location(Bukkit.getWorld(host.homeWorld()), host.homeX(), host.homeY(), host.homeZ());
        }
        return office ? startCompanyOffice(co, host, hq) : startCompanySite(co, host, hq);
    }

    // ============================================================ v1.1 (SPEC §28)

    // ------------------------------------------------------------ seasons

    public boolean seasonsEnabled() {
        return plugin.getConfig().getBoolean("seasons.enabled", false);
    }

    public SeasonMath.Season currentSeason() {
        return SeasonMath.seasonForDay(town.dayIndex,
                plugin.getConfig().getInt("seasons.days-per-season", 7));
    }

    // ------------------------------------------------------------ education + shocks (Tyler 2026-11-27; passes removed 1.5.33 — see below)

    // 1.5.33 (code-quality pass): schoolingDaily() and shocksDaily() were
    // REMOVED from here as dead code. Both were complete daily passes that
    // no caller ever invoked — grep proof: the only occurrences of either
    // name in main+test were the declarations themselves (schoolingDaily is
    // mentioned once in TraditionModifiers' javadoc). Their pure logic
    // (EducationMath, ShockMath) and its tests remain. If Tyler wants
    // schooling or shocks LIVE, that is a behaviour change: wire the pass
    // into runDaily under a new SPEC entry — do not resurrect silently.

    // ------------------------------------------------------------ player-designated buildings (Tyler 2026-11-27)

    /** Set a functional point (cells/guard/classroom/altar/dock/...) at the player's feet for designation checks. */
    public void setPoint(Player actor, String name) {
        var f = factions.factionOf(actor.getUniqueId());
        String key = f != null ? factionKey(f.id()) : playerKey(actor.getUniqueId());
        var store = town.storeFor(key);
        store.put("point:" + name.toLowerCase(), BuildEngine.locRef(actor.getLocation()));
        save();
    }

    /**
     * Designate the player's own hand-built structure as a building type.
     * Validation is functional only (BuildingValidator); on a pass the
     * building enters service exactly like a catalog building (a COMPLETE
     * project record with designated=true + builder credit on the plaque).
     */
    public String designateBuilding(Player actor, String type) {
        type = type.toUpperCase();
        var f = factions.factionOf(actor.getUniqueId());
        if (f == null) return "Designation is for faction buildings.";
        // FactionsHook exposes the leader only (officer list is a named API gap,
        // same class as the Companies tier gap in 1.0.0) — designation is leader-gated for now.
        if (!BuildingValidator.mayDesignate(f.leader().equals(actor.getUniqueId()), false, false))
            return "Faction leader rights required to designate (members: ask your leader).";
        var owner = factions.claimOwnerAt(actor.getLocation());
        boolean inOwn = owner != null && owner.id().equals(f.id());
        int[] fp = com.argutus.npcs.logic.Templates.footprint(type);
        int area = fp[0] * fp[1];
        String key = factionKey(f.id());
        var store = town.storeFor(key);
        java.util.Set<String> points = new java.util.HashSet<>();
        Map<String, Integer> counts = new java.util.HashMap<>();
        var world = actor.getWorld();
        var origin = actor.getLocation();
        // Scan the footprint box: functional points inside + capacity blocks.
        for (var e : store.entrySet()) {
            if (!e.getKey().startsWith("point:")) continue;
            var loc = BuildEngine.parseLoc(e.getValue());
            if (loc != null && loc.getWorld() == world
                    && Math.abs(loc.getBlockX() - origin.getBlockX()) <= fp[0]
                    && Math.abs(loc.getBlockZ() - origin.getBlockZ()) <= fp[1]
                    && Math.abs(loc.getBlockY() - origin.getBlockY()) <= 12)
                points.add(e.getKey().substring("point:".length()));
        }
        int beds = 0, bars = 0, desks = 0;
        for (int dx = -fp[0] / 2; dx <= fp[0] / 2; dx++)
            for (int dz = -fp[1] / 2; dz <= fp[1] / 2; dz++)
                for (int dy = -2; dy <= fp[2] + 4; dy++) {
                    var b = world.getBlockAt(origin.getBlockX() + dx, origin.getBlockY() + dy, origin.getBlockZ() + dz);
                    String bn = b.getType().name();
                    if (bn.endsWith("_BED")) beds++;
                    else if (bn.equals("IRON_BARS")) bars++;
                    else if (bn.equals("LECTERN")) desks++;
                }
        counts.put("beds", beds);
        counts.put("cells", bars / 6);
        counts.put("desks", desks);
        counts.put("seats", desks);
        var check = BuildingValidator.validate(type, area, points, inOwn);
        if (!check.pass()) return "Checklist not green: " + String.join("; ", check.failures());
        // §68 (1.5.34, S9): the §68 templates carry a unit-count truth —
        // an apartment designation must hold its 6 units, a seat its
        // residence bed (BuildingValidator.designationUnitsError).
        String unitsError = BuildingValidator.designationUnitsError(type, counts);
        if (unitsError != null) return "Checklist not green: " + unitsError;
        // §68 (1.5.34, S1b): the one-seat-per-town guard binds designation
        // exactly as it binds the queue — the same sentence on both legs.
        // Judged for the DESIGNATING faction's own capital town, where a
        // designated seat lives (audit fix: the shipped call judged global
        // capital scope, so any faction's seat blocked every designation).
        if (type.equals("RULERS_SEAT") && build.seatStanding(null, f.id().toString()))
            return "This town already has a ruler's seat — one per town.";
        int capacity = BuildingValidator.capacityFrom(type, counts);
        Map<String, Object> proj = new LinkedHashMap<>();
        proj.put("faction-id", f.id().toString());
        proj.put("template", type);
        // §68 (1.5.34): a designated seat records its build government like a
        // Director-built project — PropertyData reads it to decide the
        // reserved flag (an anarchist Commons House reserves nothing), and
        // billForProject prices the unit's appraisal under it.
        if (type.equals("RULERS_SEAT")) proj.put("gov", f.governmentId());
        proj.put("state", "COMPLETE");
        proj.put("designated", true);
        proj.put("builder", actor.getName());
        proj.put("builder-id", actor.getUniqueId().toString()); // §66 (1.5.24): a designated station's operator is its designator (HealingManager reads this)
        proj.put("capacity", capacity);
        if (type.equals("PRISON") || type.equals("JAIL"))
            proj.put("security", BuildingValidator.prisonSecurity(0.7, counts.get("cells") > 1, points.contains("guard")));
        proj.put("origin", BuildEngine.locRef(origin));
        town.projects.add(proj);
        save();
        postEvent("DESIGNATED", actor.getName() + " designated a " + type + " in " + f.name()
                + " (capacity " + capacity + ") — built by " + actor.getName() + ".");
        return null;
    }

    // ------------------------------------------------------------ player-citizen marriage (Tyler 2026-11-27, SPEC 28.11)

    /** A birth for a citizen married to a PLAYER: citizen parent contributes trait/faith; player contributes race + lineage. */
    private void playerMarriageBirth(NpcRecord a) {
        boolean housed = !a.bedRef().isBlank();
        boolean fed = a.unpaidDays() == 0 && !a.sick();
        boolean stable = dreadStacks(ownerKeyOf(a)) < plugin.getConfig().getInt("dread.threshold", 3);
        if (!GenerationMath.birthChance(housed, fed, stable, true,
                plugin.getConfig().getDouble("generations.birth-chance-per-day", 0.08), random.nextDouble())) return;
        String playerUuid = a.partnerId().substring("player:".length());
        String playerRace = "";
        var fac = a.ownerType() == OwnerType.FACTION ? factions.byId(UUID.fromString(a.ownerId())) : null;
        if (fac != null && fac.compositionRace() != null) playerRace = fac.compositionRace();
        long seed = random.nextLong();
        String race = MarriageMath.childRace(playerRace, MigrationMath.effectiveRaceTag(a.race(), a.subrace()), random.nextDouble());
        NpcRecord child = new NpcRecord(UUID.randomUUID(), NpcKind.CITIZEN, NpcRole.RESIDENT,
                a.ownerType(), a.ownerId(), Names.pickName(race, seed));
        child.setRace(race);
        child.setTrait(GenerationMath.inheritTrait(Traits.byName(a.trait()), Traits.byName(a.trait()), random.nextDouble()).name());
        child.setFaith(faithOfRecord(a));
        child.setIdeology(a.ideology());
        child.setAgeDays(0);
        child.setCreatedDay(town.dayIndex);
        child.setHealth(Math.max(10, a.health()));
        child.setParentA(a.id().toString());
        child.setParentB(MarriageMath.lineageRecord(playerUuid));
        child.setPlayerLineage(true);
        child.setAnchorRef(a.anchorRef());
        child.setBedRef(a.bedRef());
        child.setChestRef(a.chestRef());
        child.setZoneRef(a.zoneRef());
        child.setWage(plugin.getConfig().getDouble("citizens.daily-wage", 10));
        records.put(child.id(), child);
        spawn(child);
        // UPBRINGING (capstone ruling): children born into a player's household roll growth on the
        // favorable side — flat for every generation: education starts ahead, health starts strong.
        child.setEducation(plugin.getConfig().getDouble("marriage.upbringing-education-start", 10));
        child.setRegisteredLineage(a.marriageRegistered());
        child.setLineId(a.marriedLineId().isBlank() ? a.lineId() : a.marriedLineId());
        postEvent("BORN", child.name() + " was born to " + a.name() + " and a player of the realm (player lineage).");
    }

    /** Propose marriage to an adult unmarried NPC. Q1 SETTLED (Tyler 2026-11-27): ANY adult NPC, any role, any faction. Returns null on success. */
    public String marry(Player actor, String citizenName) {
        NpcRecord target = null;
        for (NpcRecord r : records.values())
            if (r.name().equalsIgnoreCase(citizenName)
                    && (r.kind() == NpcKind.CITIZEN || r.kind() == NpcKind.WORKER)) { target = r; break; }
        if (target == null) return "No citizen or worker named " + citizenName + ".";
        return marryTo(actor, target);
    }

    /** §67 addendum 5 (1.5.30, GUI-flow S-5): marry THIS record — the GUI
     *  picker resolves by the id stamped in the row's lore, so a same-named
     *  citizen can never be married by mistake. Same rule, same body. */
    public String marryById(Player actor, UUID id) {
        NpcRecord target = id == null ? null : records.get(id);
        if (target == null) return "That citizen is gone.";
        return marryTo(actor, target);
    }

    private String marryTo(Player actor, NpcRecord target) {
        if (!plugin.getConfig().getBoolean("marriage.enabled", true)) return "Marriage is disabled on this server.";
        int childDays = plugin.getConfig().getInt("generations.child-days", 6);
        int elderDays = plugin.getConfig().getInt("generations.elder-days", 60);
        boolean adult = GenerationMath.stageFor(target.ageDays(), childDays, elderDays) == GenerationMath.LifeStage.ADULT;
        if (!MarriageMath.eligible(adult, target.partnerId().isBlank(),
                target.state() != NpcState.DEAD && target.state() != NpcState.QUIT, true))
            return target.name() + " is not eligible (adult, unmarried citizens only).";
        var pf = factions.factionOf(actor.getUniqueId());
        boolean sameFaction = pf != null && pf.id().toString().equals(target.ownerId());
        // Q4 SETTLED: spouse cap = faith doctrine x civil ceiling (MarriageMath.spouseCap).
        // At the registered cap, a further marriage is FAITH-ONLY (unregistered): recorded, but
        // its children hold dormant claims instead of registered line places.
        int spouses = 0, registeredSpouses = 0;
        for (NpcRecord r : records.values())
            if (("player:" + actor.getUniqueId()).equals(r.partnerId())) { spouses++; if (r.marriageRegistered()) registeredSpouses++; }
        int cap = spouseCapFor(actor, pf);
        int hardCap = Math.max(cap, faithPluralFor(pf) ? plugin.getConfig().getInt("marriage.plural-cap", 4) : 1);
        if (spouses >= hardCap) return "Your marriages have reached the limit your faith permits (" + hardCap + ").";
        boolean registered = registeredSpouses < cap;
        double chance = MarriageMath.acceptChance(plugin.getConfig().getDouble("marriage.base-acceptance", 0.55),
                target.unpaidDays(), target.health(), dreadStacks(ownerKeyOf(target)), sameFaction);
        if (!MarriageMath.accepted(chance, random.nextDouble()))
            return target.name() + " declined your proposal (acceptance was " + Math.round(chance * 100) + "%). Content, paid, healthy citizens say yes more often.";
        target.setPartnerId(MarriageMath.lineageRecord(actor.getUniqueId().toString()));
        target.setMarriageRegistered(registered);
        // THE LINE is founded/joined (SPEC §28.13): the spouse marries INTO the player's line
        // (loyalty/grievance membership while married); born children are full members by birth.
        String lineId = DynastyMath.lineIdFor(actor.getUniqueId().toString());
        town.lines.computeIfAbsent(lineId, k -> { Map<String, Object> lm = new LinkedHashMap<>();
            lm.put("founder", actor.getName()); lm.put("house", DynastyMath.houseName(actor.getName()));
            lm.put("founded", System.currentTimeMillis()); lm.put("prestige", 0.0);
            lm.put("arms", com.argutus.npcs.logic.HeraldryMath.defaultArms(actor.getName())); return lm; });
        target.setMarriedLineId(lineId);
        // Q2 SETTLED + CORRECTED (Tyler 2026-11-27): the spouse KEEPS their job, GAINS Ambassador —
        // and a FOREIGN spouse SWITCHES factions with the receiving leader's permission, accredited
        // BACK to their homeland (they are your faction's person of that people — the bridge).
        String note = "";
        if (!sameFaction && pf != null) {
            String birthFaction = target.ownerId();
            boolean leaderApproves = pf.leader() != null && pf.leader().equals(actor.getUniqueId());
            if (leaderApproves) {
                target.setOwnerType(OwnerType.FACTION);
                target.setOwnerId(pf.id().toString());
                target.setAmbassadorTo(birthFaction);
                note = "; " + target.name() + " joined your faction and serves as ambassador to their homeland.";
            } else {
                target.setAmbassadorTo(pf.id().toString());
                town.marriageTransfers.put(target.id().toString(), actor.getUniqueId().toString());
                note = "; married abroad — " + target.name() + " remains foreign until your faction leader approves the transfer (/npc transfers).";
            }
        }
        save();
        postEvent("MARRIAGE", actor.getName() + " married " + target.name() + " — a new household of the realm"
                + (registered ? "." : " (faith ceremony; unregistered by civil law).") + note);
        return null;
    }

    /** Designate one of your citizen children as your heir (read by succession/Crown layers). */
    public String designateHeir(Player actor, String citizenName) {
        for (NpcRecord r : records.values()) {
            if (!r.name().equalsIgnoreCase(citizenName)) continue;
            boolean mine = r.parentB().equals(MarriageMath.lineageRecord(actor.getUniqueId().toString()))
                    || town.heirs.getOrDefault(actor.getUniqueId().toString(), "").equals(r.id().toString());
            if (!mine && !r.playerLineage()) return citizenName + " is not of your lineage.";
            if (!r.playerLineage()) return citizenName + " is not of your lineage.";
            town.heirs.put(actor.getUniqueId().toString(), r.id().toString());
            save();
            postEvent("HEIR", actor.getName() + " designated " + r.name() + " as heir.");
            return null;
        }
        return "No citizen named " + citizenName + ".";
    }

    public NpcRecord recordById(String id) { try { return records.get(UUID.fromString(id)); } catch (Exception e) { return null; } }

    /** The designated heir record for a player (succession/Crown read API; null when none). */
    public NpcRecord designatedHeirOf(UUID player) {
        String id = town.heirs.get(player.toString());
        if (id == null) return null;
        try { return records.get(UUID.fromString(id)); } catch (IllegalArgumentException e) { return null; }
    }

    /** The citizen spouse of a player, if any. */
    public NpcRecord spouseOf(UUID player) {
        for (NpcRecord r : records.values())
            if (("player:" + player).equals(r.partnerId())) return r;
        return null;
    }

    // ------------------------------------------------------------ ambassadors, dynasty, player marriage (Tyler 2026-11-27)

    /** Diplomatic immunity read (SPEC §28.12): an accredited ambassador cannot be jailed, sentenced, or captured. */
    public boolean isAmbassador(NpcRecord r) { return r != null && !r.ambassadorTo().isBlank(); }

    private boolean faithPluralFor(FactionsHook.FactionInfo pf) {
        if (pf == null || faith == null) return false;
        String sf = faith.stateFaithOf(pf.id());
        return !sf.isBlank() && faith.marriageDoctrinePlural(sf);
    }

    /** The player's registered spouse cap: faith doctrine x civil ceiling (SPEC §28.11 Q4). */
    public int spouseCapFor(Player actor, FactionsHook.FactionInfo pf) {
        if (pf == null) pf = factions.factionOf(actor.getUniqueId());
        return MarriageMath.spouseCap(faithPluralFor(pf), plugin.getConfig().getInt("marriage.plural-cap", 4),
                pf == null ? "" : pf.governmentId());
    }

    /** Appoint any eligible citizen as ambassador to a target faction (role stacks; day job unchanged). */
    public String appointAmbassador(Player actor, String citizenName, String targetFactionName) {
        var pf = factions.factionOf(actor.getUniqueId());
        if (pf == null) return "You are not in a faction.";
        FactionsHook.FactionInfo target = null;
        for (var f : factions.allFactions()) if (f.name().equalsIgnoreCase(targetFactionName)) target = f;
        if (target == null) return "No faction named " + targetFactionName + ".";
        int existing = 0, postings = 0;
        for (NpcRecord r : records.values()) if (pf.id().toString().equals(r.ownerId()) && !r.ambassadorTo().isBlank()) {
            postings++; if (r.ambassadorTo().equals(target.id().toString())) existing++;
        }
        if (!AmbassadorMath.postingAllowed(existing, plugin.getConfig().getInt("ambassadors.per-pair-cap", 1)))
            return "An ambassador is already accredited to " + target.name() + " (one per faction-pair per side).";
        boolean ministry = false;
        for (Map<String, Object> pr : town.projects)
            if ("EMBASSY".equals(pr.get("template")) && "COMPLETE".equals(pr.get("state"))
                    && pf.id().toString().equals(String.valueOf(pr.get("faction-id")))) ministry = true;
        if (!AmbassadorMath.postingsWithinLimit(postings + 1, ministry,
                plugin.getConfig().getInt("ambassadors.free-postings", 1),
                plugin.getConfig().getInt("ambassadors.ministry-cap", 6)))
            return "Too many simultaneous postings — a home ministry (EMBASSY building in your town) raises the cap.";
        for (NpcRecord r : records.values())
            if (pf.id().toString().equals(r.ownerId()) && r.state() == NpcState.ACTIVE && r.name().equalsIgnoreCase(citizenName)) {
                r.setAmbassadorTo(target.id().toString()); save();
                return null;
            }
        return "No active citizen of your faction named " + citizenName + ".";
    }

    /** The host's remedy: expel an accredited foreign ambassador (persona non grata). */
    public String expelAmbassador(Player actor, String citizenName) {
        var pf = factions.factionOf(actor.getUniqueId());
        if (pf == null) return "You are not in a faction.";
        for (NpcRecord r : records.values())
            if (r.ambassadorTo().equals(pf.id().toString()) && r.name().equalsIgnoreCase(citizenName)) {
                r.setAmbassadorTo(""); save();
                postEvent("EXPELLED", r.name() + " was declared persona non grata by " + pf.name() + " and travels home under protection.");
                return null;
            }
        return "No ambassador accredited to your faction named " + citizenName + ".";
    }

    /** The pairing rule, live (SPEC §28.12): building + person = the instrument. */
    public double embassyChannel(String fromFactionId, String toFactionId) {
        boolean posted = false;
        for (NpcRecord r : records.values())
            if (fromFactionId.equals(r.ownerId()) && toFactionId.equals(r.ambassadorTo()) && r.state() == NpcState.ACTIVE) posted = true;
        boolean embassy = false;
        for (Map<String, Object> pr : town.projects)
            if ("EMBASSY".equals(pr.get("template")) && "COMPLETE".equals(pr.get("state"))
                    && fromFactionId.equals(String.valueOf(pr.get("faction-id")))) embassy = true;
        return AmbassadorMath.channelStrength(posted, embassy, posted && embassy);
    }

    /** Leader permission for a foreign spouse's faction switch (SPEC §28.11 Q2). */
    public String approveTransfer(Player actor, String citizenName) {
        var pf = factions.factionOf(actor.getUniqueId());
        if (pf == null) return "You are not in a faction.";
        if (pf.leader() == null || !pf.leader().equals(actor.getUniqueId()))
            return "Only the faction leader grants marriage-transfer permission.";
        for (NpcRecord r : records.values()) {
            if (!r.name().equalsIgnoreCase(citizenName)) continue;
            String requester = town.marriageTransfers.get(r.id().toString());
            if (requester == null) return r.name() + " has no pending marriage transfer.";
            String birth = r.ownerId();
            r.setOwnerType(OwnerType.FACTION);
            r.setOwnerId(pf.id().toString());
            r.setAmbassadorTo(birth); // accredited BACK to the homeland — the bridge
            town.marriageTransfers.remove(r.id().toString());
            save();
            postEvent("TRANSFER", r.name() + " joined " + pf.name() + " by marriage and serves as ambassador to their homeland.");
            return null;
        }
        return "No citizen named " + citizenName + ".";
    }

    /** The faction succession line (leader's house + officers) under the CURRENT government — recomputed live. */
    public java.util.List<String> dynastyLine(String factionId) {
        var fi = factions.byId(UUID.fromString(factionId));
        if (fi == null) return java.util.List.of();
        return lineFor(fi, fi.leader());
    }

    /** A player's OWN house order (any member — the bloodline is rank-free, Tyler 2026-11-27). */
    public java.util.List<String> dynastyLineForPlayer(Player actor) {
        var fi = factions.factionOf(actor.getUniqueId());
        if (fi == null) return java.util.List.of();
        return lineFor(fi, actor.getUniqueId());
    }

    private java.util.List<String> lineFor(FactionsHook.FactionInfo fi, UUID houseHead) {
        java.util.List<DynastyMath.Candidate> cands = new java.util.ArrayList<>();
        Set<String> heirIds = new java.util.HashSet<>();
        String designated = houseHead == null ? null : town.heirs.get(houseHead.toString());
        int birth = 0;
        for (NpcRecord r : records.values()) {
            if (!fi.id().toString().equals(r.ownerId()) || r.state() == NpcState.DEAD) continue;
            boolean kin = r.playerLineage() && r.registeredLineage()
                    && (r.parentB().equals("player:" + houseHead) || r.parentA().equals("player:" + houseHead));
            if (r.id().toString().equals(designated)) heirIds.add(r.id().toString());
            if (kin || r.role() == NpcRole.GUARD) cands.add(new DynastyMath.Candidate(r.id().toString(), kin, birth++,
                    r.role() == NpcRole.GUARD ? 2 : 0, !r.faith().isBlank(), 0, r.level()));
        }
        return DynastyMath.lineOrder(fi.governmentId(), cands, designated,
                plugin.getConfig().getDouble("dynasty.kin-bonus", 0.15),
                plugin.getConfig().getDouble("dynasty.heir-bonus", 0.25), heirIds);
    }

    // ---- player-player marriage (Tyler 2026-11-27) ----

    public String proposePlayer(Player actor, Player target) {
        if (target == null) return "That player is not online.";
        if (target.getUniqueId().equals(actor.getUniqueId())) return "You cannot marry yourself.";
        if (town.playerMarriages.containsKey(actor.getUniqueId().toString())) return "You are already married.";
        if (town.playerMarriages.containsKey(target.getUniqueId().toString())) return target.getName() + " is already married.";
        town.pendingProposals.put(target.getUniqueId().toString(), actor.getUniqueId().toString());
        save();
        target.sendMessage("§e" + actor.getName() + " proposes marriage! §7Type /npc accept to accept (household faction: the proposer's), or ignore to decline.");
        return null;
    }

    public String acceptProposal(Player actor) {
        String proposerId = town.pendingProposals.remove(actor.getUniqueId().toString());
        if (proposerId == null) return "You have no pending proposal.";
        var pf = factions.factionOf(UUID.fromString(proposerId));
        String household = pf == null ? "" : pf.id().toString();
        town.playerMarriages.put(actor.getUniqueId().toString(), proposerId);
        town.playerMarriages.put(proposerId, actor.getUniqueId().toString());
        if (!household.isBlank()) {
            town.householdFactions.put(actor.getUniqueId().toString(), household);
            town.householdFactions.put(proposerId, household);
        }
        // Both players' lines record the marriage-in (loyalty membership while married).
        save();
        postEvent("MARRIAGE", actor.getName() + " and their spouse are wed — a joint household"
                + (household.isBlank() ? "." : " under one faction's roof (a dynastic alliance if their factions differ)."));
        return null;
    }

    /** Dissolution: either spouse may file. Children's dynasty flags are PERMANENT — you cannot un-birth a lineage. */
    public String divorcePlayer(Player actor) {
        String spouse = town.playerMarriages.remove(actor.getUniqueId().toString());
        if (spouse == null) return "You are not married to a player.";
        town.playerMarriages.remove(spouse);
        town.householdFactions.remove(actor.getUniqueId().toString());
        town.householdFactions.remove(spouse);
        save();
        postEvent("DISSOLUTION", actor.getName() + "'s marriage is dissolved. The children of the house keep their line and standing — permanently.");
        return null;
    }

    public String playerSpouseName(UUID player) {
        String s = town.playerMarriages.get(player.toString());
        if (s == null) return "";
        var op = plugin.getServer().getOfflinePlayer(UUID.fromString(s));
        return op.getName() == null ? "" : op.getName();
    }

    // ---- fostering & hostages (SPEC §28.14) ----

    private boolean isAdult(NpcRecord r) {
        return GenerationMath.stageFor(r.ageDays(), plugin.getConfig().getInt("generations.child-days", 6),
                plugin.getConfig().getInt("generations.elder-days", 60)) != GenerationMath.LifeStage.CHILD;
    }


    /** Offer a minor child of your line to a host faction's court (host leader accepts). */
    public String fosterChild(Player actor, String childName, String hostFactionName) {
        var host = (FactionsHook.FactionInfo) null;
        for (var f : factions.allFactions()) if (f.name().equalsIgnoreCase(hostFactionName)) host = f;
        if (host == null) return "No faction named " + hostFactionName + ".";
        for (NpcRecord r : records.values()) {
            if (!r.name().equalsIgnoreCase(childName)) continue;
            boolean mine = r.parentA().equals("player:" + actor.getUniqueId()) || r.parentB().equals("player:" + actor.getUniqueId());
            if (!mine) return childName + " is not your child.";
            if (isAdult(r)) return childName + " is an adult — fosterage is for minor children.";
            if (!r.fosterHost().isBlank()) return childName + " is already fostered.";
            town.fosterRequests.put(r.id().toString(), host.id().toString());
            save();
            return null;
        }
        return "No citizen named " + childName + ".";
    }

    /** Host leader accepts a fosterage: the child becomes an honored guest — and a living peace guarantee. */
    public String approveFoster(Player actor, String childName) {
        var pf = factions.factionOf(actor.getUniqueId());
        if (pf == null || pf.leader() == null || !pf.leader().equals(actor.getUniqueId()))
            return "Only the host faction's leader accepts a fosterage.";
        for (NpcRecord r : records.values()) {
            if (!r.name().equalsIgnoreCase(childName)) continue;
            String host = town.fosterRequests.get(r.id().toString());
            if (host == null || !host.equals(pf.id().toString())) return childName + " has no fosterage request to your court.";
            town.fosterRequests.remove(r.id().toString());
            r.setFosterHost(pf.id().toString());
            r.setFosterStatus(com.argutus.npcs.logic.FosterMath.FOSTERED);
            save();
            postEvent("FOSTERED", r.name() + " is fostered at the court of " + pf.name() + " — an honored guest, and a living peace guarantee.");
            return null;
        }
        return "No citizen named " + childName + ".";
    }

    /** Daily: war converts wards to HOSTAGE (protected); adulthood returns them home. */
    private void fosterDaily() {
        for (NpcRecord r : records.values()) {
            if (r.fosterHost().isBlank() || r.state() == NpcState.DEAD) continue;
            boolean war0 = false;
            try { war0 = factions.atWarBetween(UUID.fromString(r.ownerId()), UUID.fromString(r.fosterHost())); }
            catch (Exception ignored) {}
            if (isAdult(r) && !war0) {
                r.setFosterHost(""); r.setFosterStatus("");
                postEvent("FOSTER_RETURN", r.name() + " came of age and returned home from fosterage.");
                continue;
            }
            boolean war = war0;
            String next = com.argutus.npcs.logic.FosterMath.statusFor(true, war);
            if (!next.equals(r.fosterStatus())) {
                r.setFosterStatus(next);
                if (com.argutus.npcs.logic.FosterMath.PRIVILEGED_HOSTAGE.equals(next))
                    postEvent("HOSTAGE", r.name() + " — fostered abroad — is now a PRIVILEGED HOSTAGE: life at court unchanged, freedom held by honor; harming them is the worst ledger entry the system has.");
                else postEvent("FOSTERED", r.name() + " is a fostered guest again — peace restored.");
            }
        }
    }

    /** The arms of a player's line (heraldry — identity only, no mechanics read them). */
    @SuppressWarnings("unchecked")
    public java.util.List<String> armsOf(Player actor) {
        var lm = town.lines.get(DynastyMath.lineIdFor(actor.getUniqueId().toString()));
        if (lm == null) return java.util.List.of();
        Object a = lm.get("arms");
        return a instanceof java.util.List ? (java.util.List<String>) a : java.util.List.of();
    }

    /**
     * §67 (1.5.25, V-19): paint the player's line arms onto a shield
     * and hand it over — the ONE implementation behind both
     * /npc heraldry shield and the Family panel's Claim shield
     * button. Returns an error string, or null on success.
     */
    public String paintArmsShield(Player actor) {
        var arms = armsOf(actor);
        if (arms.isEmpty()) return "Your line has no arms yet — marry or have a child to found the line.";
        try {
            var shield = new org.bukkit.inventory.ItemStack(org.bukkit.Material.SHIELD);
            var meta = (org.bukkit.inventory.meta.BlockStateMeta) shield.getItemMeta();
            var banner = (org.bukkit.block.Banner) meta.getBlockState();
            banner.setBaseColor(org.bukkit.DyeColor.valueOf(arms.get(0)));
            for (int i = 1; i < arms.size(); i++) {
                String[] parts = arms.get(i).split(":");
                banner.addPattern(new org.bukkit.block.banner.Pattern(
                        org.bukkit.DyeColor.valueOf(parts[0]),
                        org.bukkit.block.banner.PatternType.valueOf(parts[1])));
            }
            banner.update(true);
            meta.setBlockState(banner);
            meta.setDisplayName("§eShield of the Line");
            shield.setItemMeta(meta);
            actor.getInventory().addItem(shield);
            return null;
        } catch (Exception e) { return "Could not paint the shield: " + e.getMessage(); }
    }

    /** Births for player couples: NPC citizens of the HOUSEHOLD faction, dual-lineage, upbringing-boosted. */
    private void playerCoupleBirths() {
        Set<String> seen = new java.util.HashSet<>();
        for (var e : town.playerMarriages.entrySet()) {
            String a = e.getKey(), b = e.getValue();
            String pair = a.compareTo(b) < 0 ? a + "|" + b : b + "|" + a;
            if (!seen.add(pair)) continue;
            String household = town.householdFactions.getOrDefault(a, "");
            if (household.isBlank()) continue;
            NpcRecord anchor = null;
            for (NpcRecord r : records.values())
                if (household.equals(r.ownerId()) && r.state() == NpcState.ACTIVE && !r.bedRef().isBlank()) { anchor = r; break; }
            if (anchor == null) continue; // no housed household in that faction yet
            boolean stable = dreadStacks(ownerKeyOf(anchor)) < plugin.getConfig().getInt("dread.threshold", 3);
            if (!GenerationMath.birthChance(true, anchor.unpaidDays() == 0, stable, true,
                    plugin.getConfig().getDouble("generations.birth-chance-per-day", 0.08), random.nextDouble())) continue;
            var fa = factions.factionOf(UUID.fromString(a));
            var fb = factions.factionOf(UUID.fromString(b));
            String race = MarriageMath.childRace(fa == null || fa.compositionRace() == null ? "" : fa.compositionRace(),
                    fb == null || fb.compositionRace() == null ? "" : fb.compositionRace(), random.nextDouble());
            if (race.isBlank()) race = anchor.race();
            NpcRecord child = new NpcRecord(UUID.randomUUID(), NpcKind.CITIZEN, NpcRole.RESIDENT,
                    OwnerType.FACTION, household, Names.pickName(race, random.nextLong()));
            child.setRace(race);
            child.setParentA("player:" + a);
            child.setParentB("player:" + b);
            child.setPlayerLineage(true);
            child.setLineId(DynastyMath.lineIdFor(a));
            child.setAnchorRef(anchor.anchorRef());
            child.setBedRef(anchor.bedRef());
            child.setChestRef(anchor.chestRef());
            child.setZoneRef(anchor.zoneRef());
            child.setWage(plugin.getConfig().getDouble("citizens.daily-wage", 10));
            child.setEducation(plugin.getConfig().getDouble("marriage.upbringing-education-start", 10));
            child.setHealth(80);
            records.put(child.id(), child);
            spawn(child);
            postEvent("BORN", child.name() + " was born to two players of the realm — of both their lines (dual dynasty).");
        }
    }

    // ------------------------------------------------------------ Phase 9: NPC factions + the Faction Director (SPEC §25)

    /** The NPC handicap block, from config npc-faction.* (locked spec numbers are the defaults). */
    public FactionDirectorMath.Handicap handicap() {
        var c = plugin.getConfig();
        return new FactionDirectorMath.Handicap(
                c.getDouble("npc-faction.claim-cap-fraction", 1.0 / 3.0),
                c.getInt("npc-faction.citizen-cap", 15),
                c.getDouble("npc-faction.build-cadence-mult", 0.7),
                c.getDouble("npc-faction.bid-penalty-extra", 0.10),
                c.getInt("npc-faction.expansion-interval-days", 3),
                c.getDouble("npc-faction.reserve-ratio", 0.35));
    }

    public List<NpcRecord> citizensOf(UUID factionId) {
        List<NpcRecord> out = new ArrayList<>();
        for (NpcRecord r : records.values()) {
            if (r.ownerType() == OwnerType.FACTION && r.ownerId().equals(factionId.toString())
                    && r.state() != NpcState.DEAD && r.state() != NpcState.QUIT) out.add(r);
        }
        return out;
    }

    private int foodUnitsOf(UUID factionId) {
        return foodUnitsOfStore(town.storeFor(factionKey(factionId)));
    }

    /** Edible units in one store's food chest — the foodUnitsOf accounting (raw wheat is not edible and counts as zero), addressed by store so a §36 town reads its OWN food chest. The capital's store IS the faction store, so the capital reads exactly what foodUnitsOf reads. */
    private int foodUnitsOfStore(Map<String, String> store) {
        Inventory inv = BuildEngine.chestInventoryAt(store.getOrDefault("food", ""));
        if (inv == null) return 0;
        int units = 0;
        for (ItemStack it : inv.getContents()) if (it != null && it.getType().isEdible()) units += it.getAmount();
        return units;
    }

    /** Days of food on hand: stock / (citizens × units-per-day). No citizens = no drain = MAX. */
    public int foodDaysOf(UUID factionId, int citizens) {
        if (citizens <= 0) return Integer.MAX_VALUE;
        double perDay = citizens * plugin.getConfig().getDouble("citizens.food-units-per-day", 2);
        return FoodMath.daysOfFood(foodUnitsOf(factionId), perDay);
    }

    // ------------------------------------------------------------ §45 (1.5.10): Town Needs rollup — READ-ONLY

    /**
     * The Town Needs report for one town (SPEC §45): materials, food
     * and money, computed from the same live stores the Director
     * already uses — the town's own chests, its planner queue, the
     * faction treasury, the Director's claim queue and contract
     * prices. READ-ONLY by construction: it opens chest inventories
     * to count them and reads stores through their non-creating
     * lookups (directorIfPresent, never directorFor); it posts no
     * contract, buys no claim, moves no item, writes no record.
     */
    public NeedsMath.Report townNeedsReport(Town t) {
        UUID fid = UUID.fromString(t.factionId);
        FactionsHook.FactionInfo f = factions.available() ? factions.byId(fid) : null;
        Map<String, String> store = towns.storeFor(t);
        Map<String, Integer> townChestTotals = BuildEngine.chestTotals(
                BuildEngine.chestInventoryAt(store.getOrDefault("material", "")));

        // ---- MATERIALS: active projects draw their remaining bill; queued projects are the town plan.
        List<NeedsMath.ProjectNeed> active = new ArrayList<>();
        List<NeedsMath.ProjectNeed> queued = new ArrayList<>();
        String activeTemplate = null;
        for (Map<String, Object> p : town.projects) {
            if (!"ACTIVE".equals(p.get("state"))) continue;
            Object stamped = p.get("town-id");
            boolean mine = t.id.equals(String.valueOf(stamped))
                    || (t.capital && (stamped == null || String.valueOf(stamped).isBlank())
                        && fid.toString().equals(String.valueOf(p.get("faction-id")))); // pre-§36 projects are the capital's
            if (!mine) continue;
            String[] entries = String.valueOf(p.getOrDefault("blocks", "")).split(" ");
            int placed = p.get("placed") instanceof Number n ? n.intValue() : 0;
            // §70 (1.5.34): bill-aware needs — cursor-remaining PLUS the
            // construction bill (deduped by entry), and held entries named.
            List<String> pendingBill = com.argutus.npcs.logic.BuildMath.parseBill(
                    String.valueOf(p.getOrDefault("pending-blocks", "")));
            Map<String, Integer> remaining = NeedsMath.remainingBill(entries, placed, pendingBill);
            Map<String, Integer> have = BuildEngine.chestTotals(BuildEngine.chestInventoryAt(
                    build.storeForProject(p, fid).getOrDefault("material", "")));
            Map<String, String> heldMap = com.argutus.npcs.logic.BuildMath.parseHeld(
                    String.valueOf(p.getOrDefault("held-entries", "")));
            List<String> heldLines = new ArrayList<>();
            for (String e : pendingBill) {
                String standing = heldMap.get(com.argutus.npcs.logic.BuildMath.billKey(e));
                if (standing != null) heldLines.add(com.argutus.npcs.logic.BuildMath.heldLine(e, standing));
            }
            String template = String.valueOf(p.getOrDefault("template", "?"));
            // §68 (1.5.34, S7): a seat project is named by its derived seat
            // name in the plan readout, like on every other surface.
            String label = ("RULERS_SEAT".equals(template)
                    ? com.argutus.npcs.logic.SeatNames.seatName(String.valueOf(p.getOrDefault("gov", "")))
                    : template) + (p.get("kind") != null && !"BUILDING".equals(String.valueOf(p.get("kind")))
                    ? " (" + String.valueOf(p.get("kind")).toLowerCase() + ")" : "");
            active.add(new NeedsMath.ProjectNeed(label, "ACTIVE", NeedsMath.itemNeeds(remaining, have), heldLines));
            if ("BUILDING".equals(String.valueOf(p.getOrDefault("kind", "BUILDING")))) activeTemplate = template;
        }
        if (f != null) {
            var queue = TownPlanner.buildQueue(towns.townTier(t), f.governmentId(), f.doctrineId(),
                    towns.industriesOfTown(t), townChestTotals,
                    towns.citizensOfTown(t).size(), townHoused(t));
            Map<String, Integer> doneCounts = new HashMap<>();
            boolean activeSkipped = false;
            for (TownPlanner.Project qp : queue) {
                // The project already underway is reported as ACTIVE — never again as queued.
                if (!activeSkipped && activeTemplate != null && qp.template().equals(activeTemplate)) { activeSkipped = true; continue; }
                int done = doneCounts.computeIfAbsent(qp.template(), x -> completedCountForNeeds(t, fid, x));
                if (done > 0) { doneCounts.put(qp.template(), done - 1); continue; } // multiset subtraction, as checkAutoStartScoped
                queued.add(new NeedsMath.ProjectNeed(
                        // §68 (1.5.34, S7): the queued seat reads by its derived name too.
                        "RULERS_SEAT".equals(qp.template())
                                ? com.argutus.npcs.logic.SeatNames.seatName(f.governmentId()) : qp.template(),
                        "QUEUED", NeedsMath.itemNeeds(qp.bill(), townChestTotals)));
            }
        }

        // ---- FOOD: the town's own food chest, its own mouths, the Director's open food contracts.
        int stock = foodUnitsOfStore(store);
        int citizens = towns.citizensOfTown(t).size();
        int workers = towns.recordsOfTown(t, NpcKind.WORKER).size();
        double consumption = citizens * plugin.getConfig().getDouble("citizens.food-units-per-day", 2)
                + workers * plugin.getConfig().getDouble("workers.food-units-per-day", 2);
        List<NeedsMath.ContractLine> contracts = new ArrayList<>();
        if (companies.available()) {
            for (CompaniesHook.ContractInfo ct : companies.openContracts()) {
                if (!"FACTION".equals(ct.posterType()) || !fid.equals(ct.posterId())) continue;
                if (!"DELIVERY".equals(ct.kind())) continue;
                Material m = Material.matchMaterial(ct.item());
                if (m == null || !m.isEdible()) continue; // food-reserve contracts are for food; material contracts are not
                contracts.add(new NeedsMath.ContractLine(ct.item(), ct.amount(), ct.delivered(), ct.reward()));
            }
        }
        NeedsMath.FoodNeed food = new NeedsMath.FoodNeed(stock, consumption,
                NeedsMath.reserveDays(stock, consumption), contracts);

        // ---- MONEY: the shared faction treasury vs this town's bills + everything the Director has queued.
        List<NeedsMath.Obligation> obligations = new ArrayList<>();
        double wageBill = 0;
        for (NpcRecord r : towns.recordsOfTown(t, null)) {
            if (r.state() == NpcState.PRISONER || r.state() == NpcState.DISABLED) continue; // the daily pay loop skips both
            if (isChild(r)) continue; // children draw food, never a wage
            var mods = modifiersFor(r);
            if (isElder(r)) wageBill += GenerationMath.pensionAmount(mods.dailyWage(),
                    plugin.getConfig().getDouble("generations.pension-fraction-of-wage", 0.4));
            else wageBill += Math.round(mods.dailyWage() * 100.0) / 100.0;
        }
        if (wageBill > 0) obligations.add(new NeedsMath.Obligation(
                "Next daily wage bill — " + t.name + "'s roster", wageBill));
        var entry = phase9.directorIfPresent(fid.toString()); // non-creating: a report must not mint a Director book
        int queuedClaims = entry == null ? 0 : entry.claimQueue.size();
        if (queuedClaims > 0) obligations.add(new NeedsMath.Obligation(
                "Queued claim buys — faction queue (" + queuedClaims + " claim" + (queuedClaims == 1 ? "" : "s") + ")",
                NeedsMath.claimQueueCost(queuedClaims, plugin.getConfig().getDouble("npc-faction.claim-cost", 50))));
        double matCap = plugin.getConfig().getDouble("director.material-contract-cap", 200);
        for (NeedsMath.ProjectNeed qp : queued) {
            double price = NeedsMath.priceShortfall(qp.shortfall(), 2.0, matCap);
            if (price > 0) obligations.add(new NeedsMath.Obligation(
                    "Materials contract — " + qp.template().replace('_', ' ') + " (Director's price)", price));
        }
        NeedsMath.MoneyNeed money = new NeedsMath.MoneyNeed(f != null,
                f != null ? f.treasuryBalance() : 0, obligations);

        // ---- CARE (§66, 1.5.24): healing capacity + the tavern, reported like
        // every other need — and, per the settled recovery law, REPORTED only:
        // a town with no hospital is slower and more fragile, never non-viable,
        // so care never gates the report's allMet verdict.
        NeedsMath.CareNeed care = healing.careSummary(t);

        // ---- LODGING (§69, 1.5.34): hotel + B&Bs + tonight's occupancy,
        // reported like care — never gated (a lodging-less town's visitors
        // sleep informal; the allMet verdict ignores this section).
        var ls = healing.lodgingSummary(t);
        NeedsMath.LodgingNeed lodging = new NeedsMath.LodgingNeed(ls.hotelStanding(), ls.hotelRooms(),
                ls.hotelOperator(), ls.bnbCount(), ls.bnbOpen(), ls.bnbKeepers(),
                ls.capacity(), ls.lodgedTonight(), ls.guestNights());

        return new NeedsMath.Report(t.name, f != null ? f.name() : t.factionId, active, queued, food, money, care, lodging);
    }

    /** Completed builds of one template in one town's own history — town-stamped completions, plus the capital's pre-§36 unstamped ones. */
    private int completedCountForNeeds(Town t, UUID fid, String template) {
        int n = build.completedCountForTown(t.id, template);
        if (t.capital) {
            for (Map<String, Object> p : town.projects) {
                Object stamped = p.get("town-id");
                if ((stamped == null || String.valueOf(stamped).isBlank())
                        && fid.toString().equals(String.valueOf(p.get("faction-id")))
                        && template.equals(p.get("template")) && "COMPLETE".equals(p.get("state"))) n++;
            }
        }
        return n;
    }

    private int unemployedOf(List<NpcRecord> citizens) {
        int n = 0;
        for (NpcRecord r : citizens) if (!isChild(r) && !isElder(r) && r.role() == NpcRole.RESIDENT) n++;
        return n;
    }

    /** Bed capacity: housed citizens + slack from completed houses (2 per house beyond its occupants). */
    public int bedCapacityOf(UUID factionId, List<NpcRecord> citizens) {
        int bedded = 0;
        for (NpcRecord r : citizens) if (!r.bedRef().isBlank()) bedded++;
        int cap = bedded + 2 * build.completedCount(factionId, "CITIZEN_HOUSE") + 2 * build.completedCount(factionId, "HUT")
                // §68 (1.5.34, A1): +6 per completed apartment block — the same
                // count PropertyMath.unitsForTemplate mints as §52 units.
                + 6 * build.completedCount(factionId, "APARTMENT_BLOCK");
        // §64 (1.5.22): standing village beds are real capacity — the FREE ones
        // (beds already counted through a citizen's bedRef are not double-counted).
        for (Town t : towns.townsOf(factionId)) {
            if (!VillageManager.villageScope(t) || t.villageBeds <= 0) continue;
            cap += com.argutus.npcs.logic.VillageMath.freeVillageBeds(t.villageBeds, villages.beddedInVillage(t, citizens));
        }
        return cap;
    }

    /** §62 (1.5.20): the housed count — citizens already holding a bed assignment. The planner's founding bootstrap nets against this (NOT bedCapacityOf: its +2 per completed house is netted a second time by the queue's own completed-template subtraction). */
    public int housedOf(List<NpcRecord> citizens) {
        int n = 0;
        for (NpcRecord r : citizens) if (!r.bedRef().isBlank()) n++;
        return n;
    }

    /** §62: a town's housed count — bedded among its own citizens (the town-scope twin of housedOf). */
    public int townHoused(Town t) {
        int n = 0;
        for (NpcRecord r : towns.citizensOfTown(t)) if (!r.bedRef().isBlank()) n++;
        return n;
    }

    /** §62: the population-aware faction auto-start — citizens + housed counts threaded into the planner, so a tier-NONE founding capital sees its bootstrap houses. */
    private void autoStartFor(FactionsHook.FactionInfo f) {
        var citizens = citizensOf(f.id());
        build.checkAutoStart(f, tierOf(f.id()), industriesOfFaction(f.id()), citizens.size(), housedOf(citizens));
        // §68 (1.5.34, A4b): the capital's Director densification — the
        // town-scoped twin runs in TownManager.townBuildPass; here the
        // capital upgrades a house only when spare beds cover the dip
        // and no project is underway (directorAutoUpgrade judges both).
        Town capital = towns.capitalOf(f.id());
        if (capital != null && build.activeProject(f.id()) == null) directorAutoUpgrade(capital, f);
    }

    public GrowthLoopMath.Dashboard dashboardFor(FactionsHook.FactionInfo f, boolean npcFaction) {
        List<NpcRecord> citizens = citizensOf(f.id());
        int beds;
        var entry = phase9.npcFaction(f.id().toString());
        if (npcFaction && entry != null) {
            entry.beds = Math.max(entry.beds, bedCapacityOf(f.id(), citizens));
            beds = entry.beds;
        } else beds = bedCapacityOf(f.id(), citizens);
        double ratio = npcFaction ? handicap().reserveRatio()
                : plugin.getConfig().getDouble("director.reserve-ratio", 0.25);
        // Persona steering (§25.9, wave 2): the leader persona moves the reserve target every cycle.
        if (npcFaction && entry != null && !entry.persona.isBlank()) {
            try {
                ratio = Math.max(0.05, Math.min(0.9, ratio
                        + PoliticsMath.personaEffects(PoliticsMath.Persona.valueOf(entry.persona)).reserveRatioDelta()));
            } catch (IllegalArgumentException ignored) {}
        }
        double floor = GrowthLoopMath.reserveFloor(f.treasuryBalance(), ratio,
                plugin.getConfig().getDouble("director.reserve-floor", 100));
        int cap;
        if (npcFaction) {
            int playerCap = factions.claimLimitOf(f.id());
            int base = playerCap > 0 ? playerCap : 30;
            if (entry != null && entry.control == ContributionMath.Control.REGENCY) {
                cap = f.claimCount(); // §25.5: regency FREEZES caps at current claims — no expansion
            } else if (entry != null && entry.graduatedDay >= 0) {
                // §25.4 graduation lift: the claim fraction rises toward 1.0 at the config rate.
                double frac = FactionDirectorMath.liftedClaimFraction(handicap().claimCapFraction(),
                        plugin.getConfig().getDouble("membership.graduation-claim-lift-per-day", 0.02),
                        (int) Math.max(0, town.dayIndex - entry.graduatedDay));
                cap = Math.max(1, (int) Math.floor(base * frac));
            } else {
                cap = FactionDirectorMath.npcClaimCap(base, handicap());
            }
        } else {
            int playerCap = factions.claimLimitOf(f.id());
            cap = playerCap > 0 ? playerCap : Integer.MAX_VALUE;
        }
        boolean deficit = !citizens.isEmpty() && foodUnitsOf(f.id()) <= 0;
        // §65 (1.5.23): the runway the Director defends — days the treasury in
        // hand covers the citizen body's net burn (unrecovered wage share +
        // admin sink, minus yesterday's measured industry income).
        double burn = SustainabilityMath.dailyNetBurn(citizens.size(),
                plugin.getConfig().getDouble("workers.base-wage-per-day", 25),
                plugin.getConfig().getDouble("purse.spend-fraction-of-income", 0.80),
                plugin.getConfig().getDouble("citizens.admin-fee-per-day", 1),
                yesterdayIndustryIncome(f.id().toString()));
        int runway = SustainabilityMath.runwayDays(f.treasuryBalance(), burn);
        return new GrowthLoopMath.Dashboard(citizens.size(), beds, foodDaysOf(f.id(), citizens.size()),
                unemployedOf(citizens), f.treasuryBalance(), floor, f.claimCount(), cap, deficit,
                build.activeProject(f.id()) != null, runway);
    }

    /** §65: yesterday's settled industry income (Divinity + contract) for one faction, from the §56 revenue books. */
    private double yesterdayIndustryIncome(String factionId) {
        double sum = 0;
        for (var e : town.industryRevenue) {
            if (!factionId.equals(String.valueOf(e.getOrDefault("factionId", "")))) continue;
            long day = e.get("day") instanceof Number n ? n.longValue() : Long.MIN_VALUE;
            if (day != town.dayIndex - 1) continue;
            sum += IndustryData.revenueField(e, "divinity") + IndustryData.revenueField(e, "contract");
        }
        return sum;
    }

    // ---------- seeding (§25.12: SEEDED SMALL, respectful distance, never force-claimed) ----------

    /** Seed the configured NPC factions. Safe to call repeatedly; no-ops only once ALL intended seeds have landed (F-42). */
    public void seedNpcFactionsIfNeeded() {
        if (phase9.seeded) return;
        if (!plugin.getConfig().getBoolean("npc-faction.enabled", true)) return;
        if (!factions.available() || !factions.systemFoundingAvailable()) {
            plugin.getLogger().info("Phase 9 seeding deferred: ArgutusFactions system-faction API unavailable.");
            return;
        }
        int want = plugin.getConfig().getInt("npc-faction.seed-count", 2);
        List<String> govs = plugin.getConfig().getStringList("npc-faction.seed-governments");
        if (govs.isEmpty()) govs = List.of("monarchy", "collective");
        int seededCount = 0;
        // Only the MISSING seeds are attempted (F-42 retry): governments rotate
        // from the already-landed count so a retry lands the intended next gov.
        int startSize = phase9.npcFactions.size();
        int missing = Math.max(0, want - startSize);
        for (int i = 0; i < missing; i++) {
            String gov = govs.get((startSize + i) % govs.size());
            if (seedOneNpcFaction(gov)) seededCount++;
        }
        // F-42: the seeded flag may ONLY be set when ALL intended seeds have
        // landed. A partial seed keeps the flag down so the daily cycle
        // retries and lands the missing faction(s) on a later pass.
        if (com.argutus.npcs.logic.SeedMath.allSeedsLanded(phase9.npcFactions.size(), want)) {
            phase9.seeded = true;
            save();
            plugin.getLogger().info("Phase 9: seeded " + seededCount + " NPC faction(s); total tracked: " + phase9.npcFactions.size() + " — seeding complete.");
        } else if (seededCount > 0 || !phase9.npcFactions.isEmpty()) {
            save();
            plugin.getLogger().warning("Phase 9: PARTIAL seed — " + phase9.npcFactions.size() + " of " + want
                    + " intended NPC factions landed. seeded flag stays DOWN; the daily cycle will retry for the rest (never force-claimed).");
        } else {
            save(); // §42: persist the advanced survey cursor even on a fruitless pass, so the walk resumes where it stopped
            plugin.getLogger().warning("Phase 9 seeding found no suitable land — will retry on the next daily cycle (never force-claimed).");
        }
    }

    /**
     * §42 (1.5.7): the capital search is the shared SITE SURVEY now
     * (build/SiteSurvey + logic/SiteSurveyMath) — a deterministic
     * spiral out from world spawn to director.seeding.site-search-
     * max-radius, resumable across daily cycles through the
     * persisted cursor, judging terrain with the relaxed §35
     * suitability (forest + levelable slopes qualify; water, lava,
     * foreign claims, spawn protection and unlevelable slopes
     * refuse) and generating ungenerated candidate chunks against
     * the per-cycle budget. There is NO distance law: the old
     * capital-min-distance-blocks (750) respectful distance from
     * spawn, faction homes and seeded capitals was REMOVED by
     * Tyler's 2026-11-28 20:32 ruling ("cities to be whatever
     * distance apart") — a capital may now be founded immediately
     * beside another faction's claims; only the claims themselves
     * refuse it. SPEC §42.5 lists every removed distance rule.
     * The pre-§42 search — 40 random annulus rolls, loaded chunks
     * only, no terrain judgement — is SPEC §42.1's audit record.
     */
    private Location findCapitalLocation() {
        World world = Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
        if (world == null) return null;
        Location spawn = world.getSpawnLocation();
        java.util.Set<String> foreign = siteSurvey.foreignClaimChunks(world.getName(), null);
        var budget = surveyBudget();
        var result = siteSurvey.surveyCapital(world, spawn.getBlockX(), spawn.getBlockZ(),
                phase9.seedSurveyCursor, budget, foreign);
        lastSurveyVillage = result.village(); // §64: a village at the chosen site rides along to the seeding union
        phase9.seedSurveyCursor = result.location() == null && result.exhausted() ? 0 : result.endCursor();
        plugin.getLogger().info("Phase 9 site survey (§42): evaluated " + result.evaluated()
                + " candidate(s), deferred " + result.deferred() + " (chunk budget), generated "
                + siteSurvey.generatedThisCycle() + " chunk(s) this cycle (budget "
                + budget.spent() + "/" + budget.cap() + "), cursor at " + result.endCursor()
                + " (~" + com.argutus.npcs.logic.SiteSurveyMath.approxRadius(result.endCursor(), siteSurvey.stepBlocks())
                + " blocks out)" + (result.location() != null ? " — site found at "
                + result.location().getBlockX() + "," + result.location().getBlockZ() + "."
                : result.exhausted() ? " — survey exhausted the max radius; cursor wraps for the next cycle."
                : " — no site this cycle; the survey resumes from the cursor next cycle."));
        return result.location();
    }

    private boolean seedOneNpcFaction(String governmentId) {
        Location capital = findCapitalLocation();
        if (capital == null) {
            plugin.getLogger().warning("Phase 9 seed: no unclaimed capital site at respectful distance for " + governmentId + " — seeding fewer.");
            return false;
        }
        int seedPop = plugin.getConfig().getInt("npc-faction.seed-population", 5);
        UUID founderId = UUID.randomUUID();
        String[] suffixes = {"Reach", "March", "Commons", "Covenant", "Hold", "Freehold"};
        String govName = governmentId.substring(0, 1).toUpperCase() + governmentId.substring(1).toLowerCase();
        String name = govName + " " + suffixes[random.nextInt(suffixes.length)] + " " + (100 + random.nextInt(900));
        var f = factions.createSystemFaction(name, governmentId, "Founder", founderId, List.of(founderId));
        if (f == null) return false;
        factions.setFactionHome(f.id(), capital);
        // Founding claim (first claim — free under Factions' founding-claim law; our hook charges nothing).
        var claim = factions.claimForFaction(f.id(), capital, Integer.MAX_VALUE);
        if (claim != FactionsHook.ClaimResult.CLAIMED && claim != FactionsHook.ClaimResult.ALREADY_OWNED) {
            plugin.getLogger().warning("Phase 9 seed: capital claim failed for " + name + " (" + claim + ") — faction founded without land; Director will queue expansion.");
        }
        // Town machinery: designate the capital plot + one (empty) town chest as food/material store.
        Map<String, String> store = town.storeFor(factionKey(f.id()));
        store.put("plot", BuildEngine.locRef(capital));
        try {
            Location chestLoc = capital.clone().add(1, 0, 0);
            if (chestLoc.getBlock().getType() == Material.AIR) chestLoc.getBlock().setType(Material.CHEST);
            String ref = BuildEngine.locRef(chestLoc);
            store.put("food", ref);
            store.put("material", ref);
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Phase 9 seed: town chest placement failed for " + name + ": " + e.getMessage());
        }
        // Founding population: founder + seedPop citizens, real NpcRecords homed at the capital.
        var entry = new NpcFactionStore.FactionEntry();
        entry.factionId = f.id().toString();
        entry.name = name;
        entry.governmentId = governmentId;
        entry.control = ContributionMath.Control.DIRECTOR;
        entry.origin = "SEEDED";
        entry.foundedDay = town.dayIndex;
        entry.capitalRef = BuildEngine.locRef(capital);
        entry.founderNpcId = founderId.toString();
        entry.stage = GrowthLoopMath.Stage.SEEDLING;
        for (int i = 0; i <= seedPop; i++) {
            long seed = random.nextLong();
            String race = Names.pickRace(seed);
            NpcRecord r = new NpcRecord(i == 0 ? founderId : UUID.randomUUID(), NpcKind.CITIZEN,
                    i == 0 ? NpcRole.RESIDENT : (i == 1 ? NpcRole.FARMER : NpcRole.RESIDENT),
                    OwnerType.FACTION, f.id().toString(), Names.pickName(race, seed));
            r.setRace(race);
            r.setTrait(Names.pickTrait(seed).name());
            r.setAgeDays(22 + random.nextInt(12));
            r.setCreatedDay(town.dayIndex);
            r.setAnchorRef(BuildEngine.locRef(capital));
            r.setZoneRef(BuildEngine.locRef(capital));
            r.setBedRef(BuildEngine.locRef(capital));
            r.setWage(plugin.getConfig().getDouble("citizens.daily-wage", 10));
            records.put(r.id(), r);
            if (capital.getWorld().isChunkLoaded(capital.getBlockX() >> 4, capital.getBlockZ() >> 4)) spawn(r);
        }
        entry.beds = seedPop + 1;
        phase9.npcFactions.put(entry.factionId, entry);
        // §64 (1.5.22): founded AT a villager village — the founding union: the
        // village's stock, census and church ride onto the capital record; the
        // village is born a town of this faction (no leaning required).
        if (lastSurveyVillage != null) {
            villages.applyFoundingUnion(towns.capitalOf(f.id()), f, lastSurveyVillage, capital);
            lastSurveyVillage = null;
        }
        NpcFactionStore.logFaction(entry, town.dayIndex, "Seeded as a Seedling town: founder + " + seedPop
                + " citizens, " + governmentId + " government, capital claimed at respectful distance from player capitals.");
        postEvent("founded", name + " founded (" + governmentId + ") — a new Seedling town rises in the wilds.");
        plugin.getLogger().info("Phase 9 seed: " + name + " (" + governmentId + ") at "
                + capital.getBlockX() + "," + capital.getBlockZ() + " with " + (seedPop + 1) + " citizens.");
        return true;
    }

    // ---------- the daily Director cycle ----------

    /** Phase 9 daily pass: seed retry, NPC-faction loops, player-faction mandates. Called from runDaily. */
    public void directorDaily() {
        if (!factions.available()) return;
        currentSlotHour = 4; // §56: the 04:00 full cycle is slot 4 for warband burst pacing
        if (!phase9.seeded) seedNpcFactionsIfNeeded();
        // NPC factions (full-auto under the handicap block).
        for (var entry : new ArrayList<>(phase9.npcFactions.values())) {
            UUID fid;
            try { fid = UUID.fromString(entry.factionId); } catch (IllegalArgumentException e) { continue; }
            var f = factions.byId(fid);
            if (f == null) continue;
            if (entry.spentDay != town.dayIndex) { entry.spentDay = town.dayIndex; entry.spentToday = 0; }
            runNpcFactionDirector(entry, f);
        }
        // Player factions with a mandate (the MIRROR — same loop, leader's law).
        for (var f : factions.allFactions()) {
            if (phase9.isNpcFaction(f.id().toString())) continue;
            var entry = phase9.directorIfPresent(f.id().toString());
            if (entry == null || entry.mandate == FactionDirectorMath.Mandate.OFF) continue;
            if (!npcsEnabled(factionKey(f.id()))) {
                entry.briefing = List.of("NPCs are OFF for this faction — no growth engine runs (§28 toggle).");
                continue;
            }
            if (entry.spentDay != town.dayIndex) { entry.spentDay = town.dayIndex; entry.spentToday = 0; }
            runPlayerDirector(entry, f);
        }
        // Phase 9 wave 2: membership, politics, suffrage, ideology — same daily cycle, no new clock.
        politicsDaily();
    }

    /**
     * §46 (1.5.11) SECOND DAILY DECISION PASS — 16:00 Detroit, PLAYER
     * factions only. Tyler's ruling was "speed up the decision making
     * process SLIGHTLY": this is a second look, not a second day.
     *
     * DECISIONS ONLY, structurally: the body below reaches exactly one
     * piece of machinery — runPlayerDirector, the same entry the 04:00
     * Director pass uses, with the same gates (mandate, §44 per-town AI
     * switches, §28 faction toggle, budget caps). Nothing in runDaily's
     * economy or life-cycle is called from here: no wages, no pensions,
     * no food consumption, no taxes, no aging/births/deaths, no
     * away-work, no politics wave, no seeding. DecisionCadenceMath's
     * beat table is the tested contract for that boundary.
     *
     * SHARED DAILY BUDGETS: the spent-ledger reset below is the same
     * line the 04:00 pass runs — and at 16:00 it is a NO-OP, because
     * town.dayIndex has not moved since 04:00 (DecisionCadenceMath.
     * shouldResetSpent). Pass 1's spentToday therefore stands, and the
     * daily + per-action caps bind pass 2 exactly as they bound pass 1.
     * Citizen targets, claim caps and every other daily limit likewise
     * stay daily — §46 changes WHEN decisions may happen, never amounts.
     *
     * NPC EXCLUSION: the eligibility predicate is consulted per faction
     * and NPC factions are skipped outright — no second decisions, and
     * runNpcFactionDirector + the Phase 9 handicap block are untouched.
     *
     * §49 EXCEPTION (1.5.14): the annexation sweep at the end of this
     * pass is the ONE decision evaluated for NPC factions here —
     * Tyler's amendment gives the Director annexation in its decision
     * passes, and annexation reaches no economy beat (the transfer
     * moves records only). runDecisionsFor stays player-only; the
     * sweep below calls nothing but TownManager.directorAnnexPass,
     * under the §28 toggle — autonomous for a pure NPC faction,
     * proposal-only when the faction has any human member.
     *
     * §55 (1.5.17): this body is now the EVERY-SLOT decisions pass —
     * the scheduler fires it at each configured slot
     * (director.decision-pass-hours, §59 default: hourly except 4) instead of
     * only 16:00. The body itself is byte-for-byte the §46/§49 one:
     * same eligibility, same runPlayerDirector, same annex sweep,
     * same save. Everything it reaches was already safe at two
     * passes a day and is safe at four for the same reasons — the
     * §50 trade inside runPlayerDirector keys both its ledgers
     * (spent, sold) to town.dayIndex, which still moves exactly
     * once, at 04:00.
     */
    public void directorDecisionsPass(int slotHour) {
        if (!factions.available()) return;
        currentSlotHour = slotHour; // §56: warband industry sells only in the 4 and 16 slots
        plugin.getLogger().info("ArgutusNpcs decisions pass (" + String.format("%02d:00", slotHour) + ", player factions, decisions only)");
        for (var f : factions.allFactions()) {
            if (decisionsEligibility(f) == DecisionCadenceMath.PassEligibility.RUN) runDecisionsFor(f);
        }
        // §49: NPC factions' annexation evaluation — decisions pass only, never the 04:00 full cycle.
        for (var f : factions.allFactions()) {
            if (!phase9.isNpcFaction(f.id().toString())) continue;
            if (!npcsEnabled(factionKey(f.id()))) continue; // §28 toggle
            towns.directorAnnexPass(f);
            villages.directorVillagePass(f); // §64 (1.5.22): village courtship under the same §49 permission law
        }
        tourism.dailyTourism(); // §63 (1.5.21): day-watermarked — a no-op unless the day rolled since the last call
        villages.dailyVillages(); // §64 (1.5.22): day-watermarked — a no-op unless the day rolled since the last call
        healing.dailyHealing(); // §66 (1.5.24): day-watermarked — a no-op unless the day rolled since the last call
        save();
    }

    /** The ONE eligibility decision for a decisions pass (§47 amendment) — scheduled and manual triggers share it. */
    private DecisionCadenceMath.PassEligibility decisionsEligibility(FactionsHook.FactionInfo f) {
        var entry = phase9.directorIfPresent(f.id().toString());
        return DecisionCadenceMath.passEligibility(phase9.isNpcFaction(f.id().toString()),
                entry != null, entry != null && entry.mandate == FactionDirectorMath.Mandate.OFF,
                npcsEnabled(factionKey(f.id()))); // §28 toggle — the 04:00 briefing already says so
    }

    /** Run the decisions-only machinery for one eligible faction, on the SHARED daily spent ledger (§46). */
    private void runDecisionsFor(FactionsHook.FactionInfo f) {
        var entry = phase9.directorIfPresent(f.id().toString());
        if (entry == null) return;
        if (DecisionCadenceMath.shouldResetSpent(entry.spentDay, town.dayIndex)) {
            entry.spentDay = town.dayIndex; entry.spentToday = 0;
        }
        runPlayerDirector(entry, f);
        // §49 (1.5.14): annexation is evaluated in decision passes — this
        // one and the manual runpass, both of which arrive here. For a
        // faction with any human member this only FILES proposals (the
        // briefing built by the pass above names them from the next
        // pass; the Director panel + activity log show them at once).
        towns.directorAnnexPass(f);
        villages.directorVillagePass(f); // §64 (1.5.22)
    }

    /**
     * §47 amendment (Tyler order 2026-11-29 08:10 EST: "Run the
     * decision now"): MANUAL decisions pass, fired on demand by
     * /npc director runpass (admin; console-safe). Reaches the SAME
     * decisions-only entry as the scheduled passes — the
     * eligibility decision and runDecisionsFor are shared, so no
     * economy beat is reachable and every gate (mandate, §44 town
     * switches inside runPlayerDirector, the shared daily budget
     * ledger) binds identically. WATERMARK POLICY
     * (DecisionCadenceMath.manualRunStampsWatermark): a manual run
     * stamps NOTHING — lastDecisionsDate belongs to the scheduled
     * pass, which still fires at its slots the same day. The trigger
     * and each faction's outcome are logged to the server log and
     * to the faction's Director log (MANUAL_PASS). Returns the
     * per-faction outcome lines for the caller.
     */
    public List<String> runManualDecisionsPass(String factionName, String actor) {
        List<String> out = new ArrayList<>();
        if (!factions.available()) { out.add("Factions hook unavailable — no decisions pass run."); return out; }
        // §56: a manual pass sells in the CURRENT Detroit hour's slot (a warband's burst pacing still binds).
        currentSlotHour = ZonedDateTime.now(ZoneId.of(plugin.getConfig().getString("timezone", "America/Detroit"))).getHour();
        List<FactionsHook.FactionInfo> targets = new ArrayList<>();
        boolean named = factionName != null && !factionName.isBlank();
        if (!named) targets.addAll(factions.allFactions());
        else {
            for (var f : factions.allFactions())
                if (f.name() != null && f.name().equalsIgnoreCase(factionName.trim())) { targets.add(f); break; }
            if (targets.isEmpty()) { out.add("No faction named '" + factionName.trim() + "'."); return out; }
        }
        plugin.getLogger().info("ArgutusNpcs manual decisions pass triggered by " + actor + " ("
                + (named ? "faction: " + targets.get(0).name() : "all player factions")
                + ") — decisions only; scheduled passes unaffected (slot stamps untouched)");
        for (var f : targets) {
            var elig = decisionsEligibility(f);
            String outcome = switch (elig) {
                case RUN -> "decisions pass run";
                case SKIP_NPC_FACTION -> "skipped — NPC faction (this pass serves player factions only)";
                case SKIP_NO_DIRECTOR -> "skipped — no Director book";
                case SKIP_MANDATE_OFF -> "skipped — mandate OFF (the Director does nothing)";
                case SKIP_MODULE_OFF -> "skipped — NPC module off for this faction (§28)";
            };
            var entry = phase9.directorIfPresent(f.id().toString());
            if (entry != null) NpcFactionStore.logActivity(entry, town.dayIndex, "MANUAL_PASS", 0,
                    "Manual decisions pass by " + actor + ": " + outcome
                            + " (decisions only — no economy beats; the scheduled passes still run)", "-", "-");
            if (elig == DecisionCadenceMath.PassEligibility.RUN) runDecisionsFor(f);
            plugin.getLogger().info("ArgutusNpcs manual decisions pass — " + f.name() + ": " + outcome);
            out.add(f.name() + ": " + outcome);
        }
        save();
        return out;
    }

    private void runNpcFactionDirector(NpcFactionStore.FactionEntry entry, FactionsHook.FactionInfo f) {
        // Regency freezes expansion (politics wave owns transitions; storage honors them here).
        boolean regency = entry.control == ContributionMath.Control.REGENCY;
        var dash = dashboardFor(f, true);
        var h = handicap();
        boolean expansionDay = !regency && FactionDirectorMath.expansionDay(
                (int) Math.max(0, town.dayIndex - entry.foundedDay), h) && entry.lastExpansionDay != town.dayIndex;
        int reserveDays = plugin.getConfig().getInt("npc-faction.food-reserve-days", 5);
        double claimCost = plugin.getConfig().getDouble("npc-faction.claim-cost", 50);
        var plan = GrowthLoopMath.decide(dash, true, FactionDirectorMath.Mandate.VICEROY,
                GrowthLoopMath.Posture.GROW, handicap().citizenCap(), reserveDays, expansionDay, claimCost,
                plugin.getConfig().getInt("director.sustainability-runway-days", 30));
        String gov = f.governmentId() == null ? "" : f.governmentId().toLowerCase();
        // Persona steering (§25.9, wave 2): the Director reads the leader persona EVERY cycle.
        double personaBuild = 1.0, personaCompany = 1.0;
        if (!entry.persona.isBlank()) {
            try {
                var fx = PoliticsMath.personaEffects(PoliticsMath.Persona.valueOf(entry.persona));
                personaBuild = fx.buildCadenceMult(); personaCompany = fx.companyAppetiteMult();
            } catch (IllegalArgumentException ignored) {}
        }
        final double pBuild = personaBuild, pCompany = personaCompany;
        // §44 (1.5.9): the CAPITAL town's AI switch gates every capital-seated step below
        // (food/housing stores, growth hires landing in the capital, state companies, claim
        // buying — its anchor is unattributable to a town, so the capital's flag rules it).
        // ASSIGN_JOBS is NOT wrapped: it filters per citizen by their own town's switch.
        boolean capitalAi = FactionDirectorMath.aiDecides(towns.capitalAiEnabled(f.id()), FactionDirectorMath.Mandate.VICEROY);
        // Government flavor (light touches, honestly scoped): Collective equalizes first —
        // it runs the jobs step before any founding; Warband keeps a guard share posted.
        for (GrowthLoopMath.Step step : plan.steps()) {
            switch (step) {
                case SECURE_FOOD -> { if (capitalAi && !suppressDirectorFoodStep) directorSecureFood(f, dash, null, entry); }
                case SECURE_HOUSING -> { if (capitalAi) directorSecureHousing(f, dash, null, entry, true); }
                case GROW_POPULATION -> {
                    if (capitalAi && dash.citizens() < h.citizenCap() && random.nextDouble() < h.buildCadenceMult() * pBuild) {
                        if (hireCitizenForFaction(f)) NpcFactionStore.logFaction(entry, town.dayIndex,
                                "Recruited a citizen from the unaligned pool (handicapped cadence; cap " + h.citizenCap() + ").");
                    }
                }
                case ASSIGN_JOBS -> directorAssignJobs(f, dash, gov.equals("warband"));
                case FOUND_STATE_COMPANY -> {
                    if (!capitalAi) break;
                    if (random.nextDouble() > pCompany) { NpcFactionStore.logFaction(entry, town.dayIndex, "Persona " + entry.persona + " has little appetite for a new state company today — founding deferred."); break; }
                    int max = plugin.getConfig().getInt("npc-faction.state-company-max", 2);
                    double cap = plugin.getConfig().getDouble("director.state-company-budget-cap", 1000);
                    String done = foundStateCompany(f, max, cap, List.of(), form ->
                            NpcFactionStore.logFaction(entry, town.dayIndex, form));
                    if (done != null) NpcFactionStore.logFaction(entry, town.dayIndex, "Founded state company: " + done);
                }
                case EXPAND_TERRITORY -> {
                    if (capitalAi && directorBuyClaim(f, dash, claimCost)) {
                        entry.lastExpansionDay = town.dayIndex;
                        NpcFactionStore.logFaction(entry, town.dayIndex, "Claimed a chunk (treasury held claim cost + reserve floor).");
                    }
                }
                case QUEUE_INSTITUTION -> { if (capitalAi) directorInstitutions(f, null, entry, true); }
                default -> { }
            }
        }
        // §50 (1.5.15): Director trade — deadline imports + surplus sales, under the same
        // capital-AI gate as the material-contract posting it extends (NPC directors run
        // VICEROY-equivalent; their budget law is the reserve floor, as with their contracts).
        if (capitalAi) directorTrade(f, null, entry);
        // §56 (1.5.18): industry sales — union arrears settle first, then stock sells in
        // tranches under the §56.3 guardrails, under the same capital-AI gate as §50 trade.
        if (capitalAi) industrySalesPass(f);
        // §58 (1.5.18): inter-town requisition — sister towns pull from each other, compensated.
        if (capitalAi) townRequisitionPass(f);
        // §60 (1.5.19): citizen maintenance — completed buildings checked against their recorded
        // block maps; each town's own crew repairs real damage from the town material chest.
        if (capitalAi) townMaintenancePass(f);
        // §M/IA-2 (1.5.36, N-1): NPC factions post needs-driven quests under
        // the capital-AI gate, their budget law the reserve floor (as contracts).
        if (capitalAi) directorQuestPass(f, null, entry);
        // Feudal flavor (light touch): note fief pressure in the log when claims outgrow the capital.
        if (gov.equals("feudal") && f.claimCount() >= 6) {
            NpcFactionStore.logFaction(entry, town.dayIndex, "Feudal note: outlying claims are held as fiefs of the capital (flavor bookkeeping; full fief splintering is a later wave).");
        }
        if (gov.equals("theocracy")) {
            var faiths = new HashSet<String>();
            for (NpcRecord r : citizensOf(f.id())) if (!r.faith().isBlank()) faiths.add(r.faith());
            if (!faiths.isEmpty()) NpcFactionStore.logFaction(entry, town.dayIndex,
                    "Theocracy note: the town follows its faith (" + String.join(", ", faiths) + "); growth follows faith spread.");
        }
        // Stage tracking + gazette tier-ups.
        var stage = GrowthLoopMath.stageFor(dash.citizens(), plugin.getConfig().getInt("population.hamlet-at", 5),
                plugin.getConfig().getInt("population.town-at", 10), plugin.getConfig().getInt("population.city-at", 20));
        if (stage != entry.stage) {
            entry.stage = stage;
            postEvent("tier", f.name() + " grew to " + stage.name() + " (" + dash.citizens() + " citizens).");
            NpcFactionStore.logFaction(entry, town.dayIndex, "Stage: " + stage.name());
        }
        for (String pause : plan.pauseReasons()) NpcFactionStore.logFaction(entry, town.dayIndex, "Paused: " + pause);
    }

    private void runPlayerDirector(NpcFactionStore.DirectorEntry entry, FactionsHook.FactionInfo f) {
        // Anarchist cap: mandate above STEWARD is clamped to STEWARD (§25.8).
        var mandate = FactionDirectorMath.Mandate.valueOf(entry.mandate.name());
        if (mandate.ordinal() > FactionDirectorMath.mandateCap(f.governmentId()).ordinal()) mandate = FactionDirectorMath.mandateCap(f.governmentId());
        var dash = dashboardFor(f, false);
        int reserveDays = plugin.getConfig().getInt("director.food-reserve-days", 5);
        double claimCost = plugin.getConfig().getDouble("npc-faction.claim-cost", 50);
        var plan = GrowthLoopMath.decide(dash, false, mandate, entry.posture,
                entry.populationTarget, reserveDays, true, claimCost,
                plugin.getConfig().getInt("director.sustainability-runway-days", 30));
        entry.briefing = buildBriefing(f, dash, plan, mandate);
        entry.lastPauseReason = plan.pauseReasons().isEmpty() ? "" : plan.pauseReasons().get(0);
        boolean leaderOnline = f.leader() != null && Bukkit.getPlayer(f.leader()) != null;
        double pauseThreshold = plugin.getConfig().getDouble("director.online-pause-threshold", 100);
        // §44 (1.5.9): the CAPITAL town's AI switch gates every capital-seated step below
        // (food/housing stores, growth hires landing in the capital, state companies, claim
        // queueing — the expansion anchor is unattributable to a town, so the capital rules
        // it) and the standing orders. ASSIGN_JOBS filters per citizen by their own town.
        boolean capitalAi = FactionDirectorMath.aiDecides(towns.capitalAiEnabled(f.id()), mandate);
        for (GrowthLoopMath.Step step : plan.steps()) {
            switch (step) {
                case SECURE_FOOD -> { if (capitalAi && mandate != FactionDirectorMath.Mandate.ADVISOR && !suppressDirectorFoodStep) directorSecureFood(f, dash, entry, null); }
                case SECURE_HOUSING -> { if (capitalAi && mandate != FactionDirectorMath.Mandate.ADVISOR) directorSecureHousing(f, dash, entry, null, false); }
                case GROW_POPULATION -> {
                    if (!capitalAi) break;
                    // VICEROY only (decide() already gates); online-pause applies to the hire fee.
                    double fee = plugin.getConfig().getDouble("citizens.hire-fee", 50);
                    if (leaderOnline && fee > pauseThreshold) {
                        NpcFactionStore.logActivity(entry, town.dayIndex, "PAUSED", 0,
                                "Leader online — recruitment above the online-pause threshold waits for the night shift", "-", "-");
                    } else if (directorCanSpend(entry, fee) && hireCitizenForFaction(f)) {
                        entry.spentToday += fee;
                        NpcFactionStore.logActivity(entry, town.dayIndex, "HIRE_CITIZENS", fee,
                                "Recruited toward target " + entry.populationTarget, "-", "-");
                        // §66.10 (1.5.24): the tavern's arrivals pull — a living town
                        // fills faster. One bonus hire per pass, same fee, same gates:
                        // the tavern buys speed, never people.
                        if (capitalTavernOpen(f) && directorCanSpend(entry, fee) && hireCitizenForFaction(f)) {
                            entry.spentToday += fee;
                            NpcFactionStore.logActivity(entry, town.dayIndex, "HIRE_CITIZENS", fee,
                                    "Recruited toward target " + entry.populationTarget + " (tavern pull — the word is out)", "-", "-");
                        }
                    }
                }
                case ASSIGN_JOBS -> directorAssignJobs(f, dash, false);
                case FOUND_STATE_COMPANY -> {
                    if (capitalAi && mandate == FactionDirectorMath.Mandate.VICEROY) {
                        String done = foundStateCompany(f, entry.stateCompanyMax, entry.stateCompanyBudgetCap,
                                entry.industryWhitelist, null);
                        if (done != null) NpcFactionStore.logActivity(entry, town.dayIndex, "FOUND_COMPANY", 0, done, "-", "-");
                    }
                }
                case QUEUE_CLAIM -> {
                    // §54 (1.5.16): VICEROY buys the expansion target outright (Tyler's ruling);
                    // every other mandate keeps the leader-approval queue.
                    if (capitalAi && ClaimPurchaseMath.verdict(mandate) == ClaimPurchaseMath.Verdict.BUY) {
                        directorViceroyBuyClaim(entry, f, dash);
                    } else {
                        queueClaimForApproval(entry, f, capitalAi);
                    }
                }
                case QUEUE_INSTITUTION -> { if (capitalAi && mandate != FactionDirectorMath.Mandate.ADVISOR) directorInstitutions(f, entry, null, false); }
                default -> { }
            }
        }
        // §46 (1.5.11) CHAIN COMPRESSION: the plan above was decided from a
        // pre-pass snapshot — a citizen recruited by GROW_POPULATION lands
        // unemployed, but ASSIGN_JOBS was never in that plan, so the chain
        // used to stall a full day between links. Re-evaluate the chain on
        // fresh facts, bounded, before the standing orders read the state.
        advanceGrowthChain(entry, f, mandate, capitalAi, leaderOnline, pauseThreshold, reserveDays, claimCost);
        // §50 (1.5.15): Director trade — deadline imports + surplus sales, under the SAME
        // gates as the material-contract posting it extends (capital AI switch, mandate above
        // ADVISOR). Runs after the growth steps so a contract posted this very pass is age 0
        // and a build started this pass already counts in the surplus reserve.
        if (capitalAi && mandate != FactionDirectorMath.Mandate.ADVISOR) directorTrade(f, entry, null);
        // §56 (1.5.18): industry sales — union arrears settle first, then stock sells in
        // tranches under the §56.3 guardrails, under the same gates as §50 trade. This is
        // the decisions-pass surface: it runs at 04:00 (inside directorDaily) and at every
        // §59 decisions slot, on the shared day state.
        if (capitalAi && mandate != FactionDirectorMath.Mandate.ADVISOR) industrySalesPass(f);
        // §58 (1.5.18): inter-town requisition — sister towns pull from each other, compensated.
        if (capitalAi && mandate != FactionDirectorMath.Mandate.ADVISOR) townRequisitionPass(f);
        // §60 (1.5.19): citizen maintenance — completed buildings checked against their recorded
        // block maps; each town's own crew repairs real damage from the town material chest.
        if (capitalAi && mandate != FactionDirectorMath.Mandate.ADVISOR) townMaintenancePass(f);
        // §M/IA-2 (1.5.36, N-1): the Director quest pass — needs-driven quest
        // posting on the SAME gates as its material contracts (capital AI,
        // mandate above ADVISOR, directorCanSpend inside the pass).
        if (capitalAi && mandate != FactionDirectorMath.Mandate.ADVISOR) directorQuestPass(f, entry, null);
        // STEWARD standing orders: wage-shortfall alert + request auto-approve under the value cap.
        if (capitalAi && (mandate == FactionDirectorMath.Mandate.STEWARD || mandate == FactionDirectorMath.Mandate.VICEROY)) {
            long unpaid = citizensOf(f.id()).stream().filter(r -> r.unpaidDays() > 0).count();
            if (unpaid > 0) NpcFactionStore.logActivity(entry, town.dayIndex, "ALERT", 0,
                    "Wage shortfall: " + unpaid + " citizen(s) unpaid — payroll health in the briefing", "-", "-");
            for (Map<String, Object> q : town.infRequests) {
                if (!"PENDING".equals(q.get("state"))) continue;
                if (!f.id().toString().equals(String.valueOf(q.get("target")))) continue;
                double offer = q.get("offer") instanceof Number n ? n.doubleValue() : 0;
                if (offer <= entry.requestAutoApproveCap) {
                    q.put("state", "APPROVED");
                    NpcFactionStore.logActivity(entry, town.dayIndex, "APPROVE_REQUEST", 0,
                            "Auto-approved infrastructure request (offer " + (long) offer + " ≤ cap " + (long) entry.requestAutoApproveCap + ")", "-", "-");
                }
            }
            // Road maintenance queue: note worn roads for the leader (execution rides BuildEngine.dailyRoads).
            long worn = town.roads.stream().filter(r -> f.id().toString().equals(String.valueOf(r.get("faction-id")))
                    && !"GOOD".equals(String.valueOf(r.getOrDefault("grade", "GOOD")))).count();
            if (worn > 0) NpcFactionStore.logActivity(entry, town.dayIndex, "MAINTAIN_ROADS", 0,
                    worn + " road segment(s) below grade — maintenance runs on the daily roads pass", "-", "-");
        }
    }

    /**
     * §46 (1.5.11) CHAIN COMPRESSION — bounded re-evaluation of the growth
     * chain (housing → recruit → assign) within ONE decision pass. Each
     * round re-decides from a FRESH dashboard through the same pure core
     * (GrowthLoopMath.decide) and the same gates as the main pass —
     * mandate, §44 capital AI switch, online-pause, directorCanSpend
     * against the SHARED daily ledger — and executes only the chain
     * steps (GROW_POPULATION, ASSIGN_JOBS).
     *
     * NO FABRICATION: decide() offers GROW_POPULATION only when real
     * free beds exceed citizens (bedCapacityOf counts completed houses
     * only — a house under construction contributes zero beds and is
     * never consulted here), and ASSIGN_JOBS only for citizens who
     * actually exist and are actually unemployed. Build progress is
     * not touched: no project is started, stepped or completed by
     * this loop beyond what the main pass's own steps already did.
     *
     * BOUND: DecisionCadenceMath.MAX_CHAIN_ROUNDS total chain
     * evaluations per pass, counting the caller's plan as round 1,
     * with the growth loop's own discipline as the exit — a round
     * that lands no hire and assigns no job ends the chain.
     */
    /** §66.10 (1.5.24): is the faction capital's tavern open today? (The arrivals pull reads the capital.) */
    private boolean capitalTavernOpen(FactionsHook.FactionInfo f) {
        if (f == null) return false;
        for (Town t : town.towns) {
            if (t.capital && f.id().toString().equals(t.factionId) && !t.dissolved) return healing.tavernOpen(t);
        }
        return false;
    }

    private void advanceGrowthChain(NpcFactionStore.DirectorEntry entry, FactionsHook.FactionInfo f,
                                    FactionDirectorMath.Mandate mandate, boolean capitalAi,
                                    boolean leaderOnline, double pauseThreshold,
                                    int reserveDays, double claimCost) {
        int rounds = 1; // the caller's plan execution was round 1
        boolean progressed = true; // the first re-evaluation IS the compression check
        // §66.10 (1.5.24): an open tavern in the capital buys the chain one extra
        // round per pass (TavernMath.chainRounds over the §46 bound) — arrivals
        // fill faster in a town that feels alive. Same fees, same gates.
        int maxRounds = com.argutus.npcs.logic.TavernMath.chainRounds(
                DecisionCadenceMath.MAX_CHAIN_ROUNDS, capitalTavernOpen(f));
        while (progressed && rounds < maxRounds) {
            var dash = dashboardFor(f, false);
            var plan = GrowthLoopMath.decide(dash, false, mandate, entry.posture,
                    entry.populationTarget, reserveDays, true, claimCost);
            boolean grow = plan.steps().contains(GrowthLoopMath.Step.GROW_POPULATION);
            boolean assign = plan.steps().contains(GrowthLoopMath.Step.ASSIGN_JOBS);
            if (!grow && !assign) return; // chain cannot advance — nothing is queued behind
            progressed = false;
            // Plan order: recruit first, then assign — a citizen recruited in
            // this very round is unemployed by the time the assign step reads
            // the roster, so both links can land in the same round.
            if (grow && capitalAi) {
                double fee = plugin.getConfig().getDouble("citizens.hire-fee", 50);
                // Online-pause: no log here — GROW reaches a compression round
                // only if round 1's plan already held it (mid-pass changes can
                // shrink free beds / grow citizens, never flip the GROW gates
                // on), so the pause was already logged by the main pass.
                if (leaderOnline && fee > pauseThreshold) {
                    // paused — same law as the main pass; progressed stays false
                } else if (directorCanSpend(entry, fee) && hireCitizenForFaction(f)) {
                    entry.spentToday += fee;
                    NpcFactionStore.logActivity(entry, town.dayIndex, "HIRE_CITIZENS", fee,
                            "Recruited toward target " + entry.populationTarget + " (same-pass chain)", "-", "-");
                    progressed = true;
                }
            }
            if (assign) {
                int before = unemployedOf(citizensOf(f.id()));
                directorAssignJobs(f, dash, false);
                if (unemployedOf(citizensOf(f.id())) < before) progressed = true;
            }
            rounds++;
        }
    }

    private List<String> buildBriefing(FactionsHook.FactionInfo f, GrowthLoopMath.Dashboard dash,
                                       GrowthLoopMath.Plan plan, FactionDirectorMath.Mandate mandate) {
        List<String> b = new ArrayList<>();
        List<NpcRecord> citizens = citizensOf(f.id());
        long unpaid = citizens.stream().filter(r -> r.unpaidDays() > 0).count();
        b.add("Payroll: " + (unpaid == 0 ? "healthy — every citizen paid" : unpaid + " citizen(s) UNPAID"));
        b.add("Food: " + (dash.foodDays() == Integer.MAX_VALUE ? "no mouths to feed" : dash.foodDays() + " day(s) on hand")
                + " · Beds: " + dash.beds() + " for " + dash.citizens() + " citizens (" + dash.freeBeds() + " free)");
        b.add("Jobs: " + dash.unemployed() + " unemployed · Treasury: " + (long) dash.treasury()
                + " (reserve floor " + (long) dash.reserveFloor() + (dash.belowReserveFloor() ? " — BELOW FLOOR" : " — held") + ")");
        // §44 (1.5.9): the briefing lists each town with its AI state — a silenced town is named, never a mystery.
        if (!towns.townsOf(f.id()).isEmpty()) b.add("Faction AI by town: " + townAiSummary(f.id()));
        long arrivals = town.migrations.values().stream()
                .filter(m -> f.id().toString().equals(String.valueOf(m.get("dest-faction")))).count();
        b.add("Migration: " + arrivals + " tracked arrival(s) · pull score " + (f == null ? 0 : (long) pullScore(f, null)));
        // §41 (1.5.6): the Roll of Honour rides the briefing — the town's benefactors, named daily.
        List<String> roll = donorRollLines(f.id());
        if (!roll.isEmpty()) {
            String line = "Benefactors: " + String.join(" · ", roll.subList(0, Math.min(5, roll.size())));
            if (roll.size() > 5) line += " · (+" + (roll.size() - 5) + " more)";
            b.add(line);
        }
        // §71 (1.5.34): the company roll + donation arrears ride the briefing beside the §41 roll.
        List<String> companyRoll = companyDonorRollLines(f.id());
        if (!companyRoll.isEmpty()) {
            String line = "Company benefactors: " + String.join(" · ", companyRoll.subList(0, Math.min(5, companyRoll.size())));
            if (companyRoll.size() > 5) line += " · (+" + (companyRoll.size() - 5) + " more)";
            b.add(line);
        }
        for (String arrears : companyDonationArrearsLines(f.id())) b.add("Donation arrears: " + arrears);
        // §72 (1.5.34): the merged Contributions reading rides the briefing under the rolls.
        List<String> contributions = contributionRollLines(f.id());
        if (!contributions.isEmpty()) {
            String line = "Contributions: " + String.join(" · ", contributions.subList(0, Math.min(5, contributions.size())));
            if (contributions.size() > 5) line += " · (+" + (contributions.size() - 5) + " more)";
            b.add(line);
        }
        // §49 (1.5.14): pending annex proposals ride the briefing — a proposal never executes on its own.
        var directorEntry = phase9.directorIfPresent(f.id().toString());
        if (directorEntry != null && !directorEntry.annexQueue.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (var t : towns.annexProposals(directorEntry)) if (t != null) names.add(t.name);
            if (!names.isEmpty()) b.add("Annexation proposed: " + String.join(", ", names)
                    + " — the ground under their centers is yours; approve with /npc director approveannex (every gate is re-checked on approval).");
        }
        var active = build.activeProject(f.id());
        b.add("Projects: " + (active == null ? "none active" : "building " + active.get("template") + " (" + active.get("state") + ")"));
        for (String pause : plan.pauseReasons()) b.add("Paused: " + pause);
        if (mandate == FactionDirectorMath.Mandate.ADVISOR || mandate == FactionDirectorMath.Mandate.STEWARD) {
            if (GrowthLoopMath.stateCompanyForm(f.governmentId()) != null) {
                b.add("Suggested: found a state " + GrowthLoopMath.stateCompanyForm(f.governmentId())
                        + " — one-click approve with /npc director statecompany <industry> (VICEROY founds directly).");
            } else if (f.governmentId() != null && (f.governmentId().equalsIgnoreCase("republic") || f.governmentId().equalsIgnoreCase("oligarchy"))) {
                b.add("Charters: Republic/Oligarchy directors do not found state companies — contract priorities and charters are managed instead (briefing-only this wave).");
            }
            if (dash.foodDays() < plugin.getConfig().getInt("director.food-reserve-days", 5)) b.add("Suggested: approve a food buy contract (STEWARD+ posts it automatically within budget).");
            if (dash.freeBeds() <= 0) b.add("Suggested: queue housing — beds do not exceed citizens.");
        }
        if (!plan.steps().isEmpty()) b.add("Today's plan: " + plan.steps());
        return b;
    }

    private boolean directorCanSpend(NpcFactionStore.DirectorEntry entry, double cost) {
        return FactionDirectorMath.withinBudget(cost, entry.spentToday, entry.actionCap, entry.dailyBudgetCap);
    }

    /** (1) Food security: buy contract on shortfall, paid from the treasury — never spawned food. */
    /**
     * §67 (1.5.25) — the NPCs half of Companies 1.3.4's delivery rail:
     * stamp a Director-posted contract with its origin town (the
     * capital Town record) and the delivery point from that town's
     * store ("world;x;y;z", passed through as-is). Companies parses
     * it for display and arms the deposit-only guard at that chest.
     * Old Companies jars: the hook no-ops the stamp silently.
     */
    private void stampDirectorContract(UUID contractId, FactionsHook.FactionInfo f, String storeEntry) {
        if (contractId == null) return;
        Town cap = towns.capitalOf(f.id());
        Map<String, String> store = cap != null ? towns.storeFor(cap) : town.storeFor(factionKey(f.id()));
        companies.stampDelivery(contractId, cap != null ? cap.name : f.name(), store.getOrDefault(storeEntry, ""));
    }

    /** Flavor contracts (§ citizens' requests): food items deliver to the food chest, everything else to material. */
    private static String flavorStoreEntry(String item) {
        var m = org.bukkit.Material.matchMaterial(item);
        return m != null && m.isEdible() ? "food" : "material";
    }

    private void directorSecureFood(FactionsHook.FactionInfo f, GrowthLoopMath.Dashboard dash,
                                      NpcFactionStore.DirectorEntry entry, NpcFactionStore.FactionEntry npcEntry) {
        if (!companies.available()) return;
        int reserveDays = plugin.getConfig().getInt(entry != null ? "director.food-reserve-days" : "npc-faction.food-reserve-days", 5);
        int target = GrowthLoopMath.foodReserveUnits(Math.max(1, dash.citizens()),
                plugin.getConfig().getDouble("citizens.food-units-per-day", 2), reserveDays);
        int shortfall = target - foodUnitsOf(f.id());
        if (shortfall <= 0) return;
        double price = plugin.getConfig().getDouble("director.food-unit-price", 2);
        double reward = Math.ceil(shortfall * price);
        if (entry != null) {
            if (!directorCanSpend(entry, reward)) {
                NpcFactionStore.logActivity(entry, town.dayIndex, "PAUSED", 0, "Food contract " + (long) reward + " exceeds the Director budget caps", "-", "-");
                return;
            }
        } else if (dash.treasury() - reward < dash.reserveFloor()) return; // NPC directors defend the reserve floor
        if (!factions.treasuryWithdraw(f.id(), reward)) return;
        UUID ct = companies.postDeliveryContract("FACTION", f.id(), f.name(), f.governmentId(),
                "BREAD", shortfall, "Director food reserve for " + f.name(), reward, 72);
        if (ct == null) { factions.treasuryDeposit(f.id(), reward); return; }
        stampDirectorContract(ct, f, "food");
        if (entry != null) {
            entry.spentToday += reward;
            NpcFactionStore.logActivity(entry, town.dayIndex, "POST_BUY_CONTRACT", reward,
                    "Food reserve: " + shortfall + " BREAD", "CONTRACT", ct.toString());
        } else if (npcEntry != null) {
            NpcFactionStore.logFaction(npcEntry, town.dayIndex, "Posted a food buy contract: " + shortfall + " BREAD for " + (long) reward + " (treasury-funded, no spawned food).");
        }
    }

    /** (2) Housing: start the planner's next project (houses first) + material contract on shortfall. */
    private void directorSecureHousing(FactionsHook.FactionInfo f, GrowthLoopMath.Dashboard dash,
                                         NpcFactionStore.DirectorEntry entry, NpcFactionStore.FactionEntry npcEntry, boolean npc) {
        if (npc && random.nextDouble() > handicap().buildCadenceMult()) return; // ×0.7 build cadence
        autoStartFor(f);
        // §62 (1.5.20): houses that completed since the last pass mint untenanted
        // TOWN units — the Director houses its unhoused citizens in them itself.
        directorAssignBeds(f, entry, npcEntry);
        // Material shortfall for the next queued project → buy contract (same machinery as food).
        if (!companies.available()) return;
        Map<String, String> store = town.storeFor(factionKey(f.id()));
        Inventory inv = BuildEngine.chestInventoryAt(store.getOrDefault("material", ""));
        var queue = TownPlanner.buildQueue(tierOf(f.id()), build.queueGovFor(f, null), f.doctrineId(),
                industriesOfFaction(f.id()), BuildEngine.chestTotals(inv),
                dash.citizens(), housedOf(citizensOf(f.id())));
        build.vernacularizeQueue(f, null, queue); // §64: a blank-village capital contracts in palette
        for (var proj : queue) {
            if (proj.shortfall().isEmpty()) continue;
            var first = proj.shortfall().entrySet().iterator().next();
            // §50 hotfix (1.5.35): resolve the raw bill key through the ONE shared
            // resolver BEFORE any money moves — a variant-FAMILY key (WOOL, which
            // is not a Material in either target API) posts one contract per
            // concrete layout variant with the plan's counts; an unresolvable key
            // posts NOTHING for the entry and logs SEVERE naming template + key.
            var plan = com.argutus.npcs.logic.MaterialVariants.planEntry(proj.template(),
                    build.queueGovFor(f, null), first.getKey(), first.getValue());
            if (!plan.severes().isEmpty()) {
                for (String sev : plan.severes()) plugin.getLogger().severe(sev);
                return;
            }
            if (plan.posts().isEmpty()) return;
            double reward = Math.min(plugin.getConfig().getDouble("director.material-contract-cap", 200), first.getValue() * 2.0);
            // §52 (1.5.15): the project's player escrow spends FIRST — budget gates and the
            // treasury only ever see the unfunded remainder; a failed post refunds both sides.
            var escrow = PropertyData.escrowFor(town.propertyEscrows, "", proj.template(), f.id().toString(), false);
            double drawn = escrow == null ? 0 : PropertyData.escrowDraw(escrow, reward);
            double treasuryDue = reward - drawn;
            if (entry != null && treasuryDue > 0 && !directorCanSpend(entry, treasuryDue)) {
                if (escrow != null) PropertyData.escrowRefundDraw(escrow, drawn);
                return;
            }
            if (entry == null && dash.treasury() - treasuryDue < dash.reserveFloor()) {
                if (escrow != null) PropertyData.escrowRefundDraw(escrow, drawn);
                return;
            }
            if (treasuryDue > 0 && !factions.treasuryWithdraw(f.id(), treasuryDue)) {
                if (escrow != null) PropertyData.escrowRefundDraw(escrow, drawn);
                return;
            }
            // One contract per resolved concrete line; the total reward splits
            // across the lines by quantity, and a failed line refunds exactly
            // its own treasury/escrow shares (a total failure refunds all,
            // exactly as the single-contract path did).
            var shares = com.argutus.npcs.logic.MaterialVariants.splitReward(reward, plan.posts());
            double refunded = 0;
            int postedCount = 0;
            for (int i = 0; i < plan.posts().size(); i++) {
                var line = plan.posts().get(i);
                double lineReward = shares.get(i);
                UUID ct = companies.postDeliveryContract("FACTION", f.id(), f.name(), f.governmentId(),
                        line.item(), line.qty(), "Director materials for " + proj.template() + " in " + f.name(), lineReward, 72);
                if (ct == null) { refunded += lineReward; continue; }
                stampDirectorContract(ct, f, "material");
                postedCount++;
                if (entry != null) {
                    NpcFactionStore.logActivity(entry, town.dayIndex, "POST_BUY_CONTRACT", lineReward,
                            "Materials for " + proj.template() + ": " + line.qty() + " " + line.item(), "CONTRACT", ct.toString());
                } else if (npcEntry != null) {
                    NpcFactionStore.logFaction(npcEntry, town.dayIndex, "Posted a materials contract for " + proj.template() + " (" + line.qty() + " " + line.item() + ").");
                }
            }
            if (postedCount == 0) {
                if (treasuryDue > 0) factions.treasuryDeposit(f.id(), treasuryDue);
                if (escrow != null) PropertyData.escrowRefundDraw(escrow, drawn);
                return;
            }
            double spent = treasuryDue;
            if (refunded > 0 && reward > 0) {
                double tShare = treasuryDue * refunded / reward;
                double eShare = drawn * refunded / reward;
                if (tShare > 0) factions.treasuryDeposit(f.id(), tShare);
                if (escrow != null && eShare > 0) PropertyData.escrowRefundDraw(escrow, eShare);
                spent = treasuryDue - tShare;
            }
            if (entry != null) entry.spentToday += spent;
            return;
        }
    }

    /**
     * §62 (1.5.20) DIRECTOR HOUSING ASSIGNMENT: a completed house mints
     * TOWN-owned units (PropertyData.createUnits on completion), but
     * until now the only hands that ever gave a citizen a bed were a
     * player's (the /npc hub "Assign bed"), the Phase-9 seeder's, and
     * the hire path's — a Director town's FOUNDING citizens kept blank
     * bedRefs forever, so their qualifying count (housed+fed+paid)
     * never moved and the tier ladder stayed locked at NONE no matter
     * how many houses stood empty. The Director now makes the
     * assignment itself, on the same surfaces SECURE_HOUSING runs:
     * untenanted TOWN units of the faction are matched to unhoused
     * citizens of the same town (a unit's blank town-id is the
     * capital, whose citizens are the ones with the faction as their
     * effective town), the citizen's bedRef lands on the unit's
     * project origin, and propertyOnBedAssigned applies §52's
     * tenancy + ownership grant exactly as it does for a fresh hire.
     * §44 discipline: citizens of an AI-OFF town are never assigned.
     */
    private void directorAssignBeds(FactionsHook.FactionInfo f, NpcFactionStore.DirectorEntry entry,
                                    NpcFactionStore.FactionEntry npcEntry) {
        List<NpcRecord> unhoused = new ArrayList<>();
        for (NpcRecord r : citizensOf(f.id())) {
            if (r.kind() != NpcKind.CITIZEN || !r.bedRef().isBlank()) continue;
            if (r.state() == NpcState.DEAD || r.state() == NpcState.QUIT || r.state() == NpcState.DISABLED
                    || r.state() == NpcState.PRISONER) continue;
            if (!towns.citizenTownAiEnabled(r)) continue;
            unhoused.add(r);
        }
        if (unhoused.isEmpty()) return;
        int housed = 0;
        for (Map<String, Object> u : town.propertyUnits) {
            if (unhoused.isEmpty()) break;
            if (!"TOWN".equals(String.valueOf(u.getOrDefault("ownerType", "")))) continue;
            if (!String.valueOf(u.getOrDefault("tenant", "")).isBlank()) continue;
            if (!f.id().toString().equals(String.valueOf(u.getOrDefault("factionId", "")))) continue;
            String unitTown = String.valueOf(u.getOrDefault("townId", ""));
            String scope = unitTown.isBlank() ? f.id().toString() : unitTown;
            NpcRecord match = null;
            for (NpcRecord r : unhoused) {
                if (TownManager.effectiveTownId(r).equals(scope)) { match = r; break; }
            }
            if (match == null) continue;
            var project = projectById(String.valueOf(u.getOrDefault("projectId", "")));
            String origin = project == null ? "" : String.valueOf(project.getOrDefault("origin", ""));
            match.setBedRef(!origin.isBlank() ? origin : match.anchorRef());
            propertyOnBedAssigned(match);
            unhoused.remove(match);
            housed++;
        }
        // §64 (1.5.22): village beds — a town that began as a village hands its
        // standing beds to its still-unhoused citizens directly (no §52 unit, no
        // tenancy change: a bedRef is a bedRef, and the ladder counts it the same).
        if (!unhoused.isEmpty()) {
            for (Town t : towns.townsOf(f.id())) {
                if (unhoused.isEmpty()) break;
                if (!VillageManager.villageScope(t) || t.villageBedRefs.isEmpty()) continue;
                if (!towns.townAiEnabled(t)) continue;
                java.util.Set<String> taken = new java.util.HashSet<>();
                for (NpcRecord r : citizensOf(f.id())) if (!r.bedRef().isBlank()) taken.add(r.bedRef());
                for (String bedRef : t.villageBedRefs) {
                    if (unhoused.isEmpty()) break;
                    if (taken.contains(bedRef)) continue;
                    NpcRecord match = null;
                    for (NpcRecord r : unhoused) if (TownManager.effectiveTownId(r).equals(t.id)) { match = r; break; }
                    if (match == null) break;
                    match.setBedRef(bedRef);
                    taken.add(bedRef);
                    unhoused.remove(match);
                    housed++;
                }
            }
        }
        if (housed > 0) {
            String line = "Director housed " + housed + " citizen" + (housed == 1 ? "" : "s") + " in completed town homes";
            if (entry != null) NpcFactionStore.logActivity(entry, town.dayIndex, "HOUSE_CITIZENS", 0, line, "-", "-");
            else if (npcEntry != null) NpcFactionStore.logFaction(npcEntry, town.dayIndex, line + ".");
        }
    }

    // ------------------------------------------------------------ §50 Director trade (1.5.15)

    /** The flat per-unit reference basis (the Director's §21 contract rate) — the last-resort price when neither the live market nor the backup knows an item. */
    private static final double FLAT_REFERENCE = 2.0;
    /** NPC factions' daily sell cap: they carry no mandate budget cap, so the shared scale is the DirectorEntry default (500). */
    private static final double NPC_SELL_CAP = 500;

    /**
     * §50: the daily price snapshot beat — runs in the 04:00 full
     * cycle beside directorDaily (Tyler's order 2026-11-29 11:47
     * EST: "Keep a daily backup of prices just in case divinity
     * market goes down ever"). Day-guarded, so it lands once per
     * cycle day. A cycle where DivinityEconomy is unreachable
     * keeps the previous snapshot (logged, never fatal — §50's
     * fallback keeps pricing from it, shadow and all).
     */
    private void priceBackupDaily() {
        refreshReferenceBasis(); // §51.7 (1.5.38): config edits to the reference basis land on the daily pass, no restart
        var latest = priceBackup.latest();
        if (latest != null && latest.day() == town.dayIndex) return;
        var live = marketPrices.entries();
        if (live.isEmpty()) {
            plugin.getLogger().info("ArgutusNpcs price backup: DivinityEconomy unreachable this cycle — keeping the previous snapshot"
                    + (latest == null ? " (none exists yet; §50 pricing falls back to the flat basis)" : " (day " + latest.day() + ")") + ".");
            return;
        }
        Map<String, PriceBackupStore.PricePoint> pts = new LinkedHashMap<>();
        live.forEach((k, v) -> pts.put(k, new PriceBackupStore.PricePoint(v.price(), v.quantity(), v.elasticity())));
        priceBackup.recordSnapshot(town.dayIndex, pts,
                plugin.getConfig().getInt("director.price-backup-days", 7));
        plugin.getLogger().info("ArgutusNpcs price backup: snapshotted " + pts.size()
                + " DivinityEconomy prices for day " + town.dayIndex + " (shadow reseeded).");
    }

    /** §50/§51 price resolution for one item, Tyler's fallback order: live market → backup shadow → null (the caller then uses the flat basis). */
    private Double marketReference(String item) {
        String key = com.argutus.npcs.logic.ItemKeys.keyOf(item);
        // §51.7 (1.5.38): the order gains the reference tier for items Divinity never
        // prices. For vanilla items referencePrice(key) is null and mimicPrice(key) is
        // the snapshot quote — this call is then exactly the two-tier order above.
        return PriceMath.selectReference(marketPrices.priceFor(key), priceBackup.mimicPrice(key), priceBackup.referencePrice(key));
    }

    /**
     * §51.7 (1.5.38): inject the modded-item reference basis from config into the
     * price backup — price-backup.reference-prices (registry key → price) and
     * price-backup.default-reference-price (the scrap default for unlisted modded
     * items, 1.0). Called after the store loads and on the daily snapshot pass,
     * so a config edit lands without a restart; the store persists the basis
     * with the rest of the backup book.
     */
    private void refreshReferenceBasis() {
        Map<String, Double> table = new LinkedHashMap<>();
        var sec = plugin.getConfig().getConfigurationSection("price-backup.reference-prices");
        if (sec != null) {
            for (String k : sec.getKeys(false)) {
                double v = sec.getDouble(k);
                if (v > 0) table.put(k, v);
            }
        }
        priceBackup.setReferenceBasis(table,
                plugin.getConfig().getDouble("price-backup.default-reference-price", 1.0));
    }

    /** True when an item's reference came from the backup — trades priced off the shadow move the shadow. */
    private boolean pricedByBackup(String item) {
        String canon = com.argutus.npcs.hook.MarketPriceHook.canonical(item);
        return marketPrices.priceFor(canon) == null && priceBackup.mimicPrice(canon) != null;
    }

    /**
     * §50 DIRECTOR TRADE (Tyler's order 2026-11-29 11:40 EST:
     * "Build both: deadline imports + surplus sales") — the
     * priced, deadline-gated, logged amendment to the 2026-11-28
     * rule "no material spawning (shortfalls = buy contracts)".
     * Called from both Director paths under the SAME gates as the
     * material-contract posting it extends (the call sites carry
     * the mandate / capital-AI gates). The sell ledger's daily
     * reset rides this method — every road into a Director pass
     * (04:00, 16:00, manual) funnels through here, on the same
     * day index the spent ledger keys on.
     */
    private void directorTrade(FactionsHook.FactionInfo f, NpcFactionStore.DirectorEntry entry,
                               NpcFactionStore.FactionEntry npcEntry) {
        if (entry != null && entry.soldDay != town.dayIndex) { entry.soldDay = town.dayIndex; entry.soldToday = 0; }
        if (npcEntry != null && npcEntry.soldDay != town.dayIndex) { npcEntry.soldDay = town.dayIndex; npcEntry.soldToday = 0; }
        var dash = dashboardFor(f, npcEntry != null);
        directorDeadlineImports(f, entry, npcEntry, dash);
        directorSurplusSales(f, entry, npcEntry);
    }

    /**
     * §50 BUY SIDE — deadline imports. A Director material buy
     * contract (Director-posted or BuildEngine-posted; the two
     * description prefixes are the whole Director family — food
     * and citizen-flavor contracts never match) that stands
     * UNFILLED past director.procure-after-days on its own wall
     * clock is imported: the treasury pays the import price
     * (TradeMath's floor rule over the market reference), the
     * money is BURNED (withdraw, no counterparty), the goods land
     * in the chest contract deliveries feed, and the contract is
     * cancelled so it can never also be filled (no double-buy;
     * its escrow refunds on the cancel, per CompaniesHook's
     * caller-refunds contract). A partial slice under the caps
     * cancels the contract too — the unfilled remainder re-enters
     * the normal contract flow next pass (the housing step /
     * engine stall path re-posts it), it is never stranded.
     * ACCEPTED contracts are never cancelled by this pass:
     * Companies' cancel rail is OPEN-only and Republic law
     * forbids a poster cancelling an accepted contract.
     *
     * §70 GAP-1 (1.5.34): a PARTIALLY delivered unaccepted
     * contract is no longer import-proof — the deadline verdict
     * (TradeMath.deadlineImportable) covers its REMAINDER, which
     * imports exactly like a whole contract. An ACCEPTED contract
     * past its deadline is briefing-logged instead: its effective
     * deadline extends to its own 72-hour expiry, where §70
     * GAP-2's flag hygiene lets the engine re-post and a fresh
     * contract runs its own clock — bounded, never forever.
     */
    private void directorDeadlineImports(FactionsHook.FactionInfo f, NpcFactionStore.DirectorEntry entry,
                                         NpcFactionStore.FactionEntry npcEntry, GrowthLoopMath.Dashboard dash) {
        if (!companies.available()) return;
        int afterDays = plugin.getConfig().getInt("director.procure-after-days", 2);
        double mult = plugin.getConfig().getDouble("director.import-price-mult", 1.5);
        long now = System.currentTimeMillis();
        List<CompaniesHook.ContractInfo> mine = new ArrayList<>();
        for (var ct : companies.openContracts()) {
            if (!"FACTION".equals(ct.posterType()) || !f.id().equals(ct.posterId())) continue;
            if (!"DELIVERY".equals(ct.kind()) || ct.amount() <= 0) continue;
            String d = ct.description() == null ? "" : ct.description();
            if (!d.startsWith("Director materials for ") && !d.startsWith("Town project supply: ")) continue;
            if (TradeMath.deadlineImportable(ct.state(), ct.acceptorCompany() != null,
                    ct.createdAt(), now, afterDays, ct.amount(), ct.delivered())) {
                mine.add(ct);
            } else if (TradeMath.acceptedPastDeadline(ct.state(), ct.acceptorCompany() != null,
                    ct.createdAt(), now, afterDays, ct.amount(), ct.delivered())) {
                // GAP-1: never cancelled (Republic law) — the deadline's arrival is on the record.
                String line = "Contract for " + TradeMath.remaining(ct.amount(), ct.delivered()) + "× " + ct.item()
                        + " is past its import deadline but ACCEPTED — it cannot be cancelled; its deadline extends to its own expiry.";
                if (entry != null) {
                    NpcFactionStore.logActivity(entry, town.dayIndex, "IMPORT_WAIT", 0, line, "CONTRACT", ct.id().toString());
                    entry.briefing.add(line);
                } else if (npcEntry != null) {
                    NpcFactionStore.logFaction(npcEntry, town.dayIndex, line);
                }
            }
        }
        mine.sort(Comparator.comparingLong(CompaniesHook.ContractInfo::createdAt));
        for (var ct : mine) {
            int remaining = TradeMath.remaining(ct.amount(), ct.delivered());
            double contractUnit = ct.reward() / ct.amount();
            Double ref = marketReference(ct.item());
            boolean fromBackup = pricedByBackup(ct.item());
            double spendable, actionCap;
            if (entry != null) {
                // Player Directors: the same law as their contract posting — daily + action caps — with the reserve floor binding the slice.
                spendable = Math.min(entry.dailyBudgetCap - entry.spentToday, dash.treasury() - dash.reserveFloor());
                actionCap = entry.actionCap;
            } else {
                // NPC Directors: the reserve floor is their whole budget law, as with their contract posting.
                spendable = dash.treasury() - dash.reserveFloor();
                actionCap = Double.MAX_VALUE;
            }
            var quote = TradeMath.importQuote(contractUnit, mult, ref, remaining, spendable, actionCap);
            if (quote.qty() <= 0) continue; // caps bind: the contract stands for a later pass
            Material mat = Material.matchMaterial(ct.item());
            if (mat == null) continue;      // not a placeable Bukkit material (e.g. a literal the engine can't stock)
            Inventory inv = importChestFor(f, ct);
            if (inv == null) continue;      // no chest reachable this pass (unloaded / undesignated)
            int placeable = Math.min(quote.qty(), chestCapacityFor(inv, mat));
            if (placeable <= 0) continue;
            double cost = placeable * quote.unitPrice();
            if (entry != null && !directorCanSpend(entry, cost)) continue;
            if (!factions.treasuryWithdraw(f.id(), cost)) continue;   // the burn: paid to no one
            if (!companies.cancelOpenContract(ct.id())) {             // close it so it can't also be filled
                factions.treasuryDeposit(f.id(), cost);
                continue;
            }
            factions.treasuryDeposit(f.id(), ct.reward());            // escrow refund — cancelOpenContract leaves it to the caller
            var leftover = inv.addItem(new ItemStack(mat, placeable));
            int placed = placeable - leftover.values().stream().mapToInt(ItemStack::getAmount).sum();
            if (placed < placeable) factions.treasuryDeposit(f.id(), (placeable - placed) * quote.unitPrice());
            if (placed <= 0) continue;
            cost = placed * quote.unitPrice();
            if (entry != null) entry.spentToday += cost;
            if (fromBackup) priceBackup.shadowImport(com.argutus.npcs.hook.MarketPriceHook.canonical(ct.item()), placed);
            clearEngineContractFlag(f, ct);
            long age = TradeMath.ageDays(ct.createdAt(), now);
            String line = "Imported " + placed + "× " + ct.item() + " at " + (long) Math.ceil(quote.unitPrice())
                    + " ea (contract unfilled " + age + " days) — " + (long) Math.ceil(cost) + " from treasury";
            if (entry != null) {
                NpcFactionStore.logActivity(entry, town.dayIndex, "IMPORT", cost, line, "CONTRACT", ct.id().toString());
                entry.briefing.add(line + ".");
            } else if (npcEntry != null) {
                NpcFactionStore.logFaction(npcEntry, town.dayIndex, line + ".");
            }
        }
    }

    /**
     * §70 GAP-3 (1.5.34): the ACTIVE project an engine contract
     * belongs to. Two same-template projects in one faction (two
     * CITIZEN_HOUSEs in two towns) used to resolve by template
     * name alone — the first match's chest ate the import and
     * both flags cleared. Now the project whose store chest
     * equals the contract's §67-stamped delivery point wins;
     * template match remains the fallback when no stamp resolves.
     */
    private Map<String, Object> engineProjectFor(FactionsHook.FactionInfo f, CompaniesHook.ContractInfo ct) {
        String d = ct.description() == null ? "" : ct.description();
        if (!d.startsWith("Town project supply: ")) return null;
        String template = d.substring("Town project supply: ".length());
        List<Map<String, Object>> candidates = new ArrayList<>();
        List<String> chestRefs = new ArrayList<>();
        for (Map<String, Object> p : town.projects) {
            if (!"ACTIVE".equals(p.get("state"))) continue;
            if (!f.id().toString().equals(String.valueOf(p.get("faction-id")))) continue;
            if (!template.equals(String.valueOf(p.get("template")))) continue;
            candidates.add(p);
            chestRefs.add(build.storeForProject(p, f.id()).getOrDefault("material", ""));
        }
        if (candidates.isEmpty()) return null;
        int pick = com.argutus.npcs.logic.BuildMath.preferByDeliveryPoint(chestRefs, ct.deliveryPoint());
        return candidates.get(pick >= 0 ? pick : 0);
    }

    /** The chest an import lands in: an engine contract feeds its own project's store; a Director contract the faction material store — the same chests contract deliveries and the BuildEngine consume from. */
    private Inventory importChestFor(FactionsHook.FactionInfo f, CompaniesHook.ContractInfo ct) {
        String d = ct.description() == null ? "" : ct.description();
        if (d.startsWith("Town project supply: ")) {
            Map<String, Object> p = engineProjectFor(f, ct);
            if (p != null) {
                Inventory inv = BuildEngine.chestInventoryAt(build.storeForProject(p, f.id()).getOrDefault("material", ""));
                if (inv != null) return inv;
            }
            // The preferred project's chest is unreachable this pass: the shipped first-reachable scan.
            String template = d.substring("Town project supply: ".length());
            for (Map<String, Object> q : town.projects) {
                if (!"ACTIVE".equals(q.get("state"))) continue;
                if (!f.id().toString().equals(String.valueOf(q.get("faction-id")))) continue;
                if (!template.equals(String.valueOf(q.get("template")))) continue;
                Inventory inv = BuildEngine.chestInventoryAt(build.storeForProject(q, f.id()).getOrDefault("material", ""));
                if (inv != null) return inv;
            }
        }
        Map<String, String> store = town.storeFor(factionKey(f.id()));
        return BuildEngine.chestInventoryAt(store.getOrDefault("material", ""));
    }

    /**
     * After an engine contract is imported away, clear the
     * project's posted-flag so its stall path can re-post the
     * remainder next pass. §70: the flag is a SET (§70.6) — only
     * the imported material leaves it, and only on the §70 GAP-3
     * chest-matching project.
     */
    private void clearEngineContractFlag(FactionsHook.FactionInfo f, CompaniesHook.ContractInfo ct) {
        String d = ct.description() == null ? "" : ct.description();
        if (!d.startsWith("Town project supply: ")) return;
        Map<String, Object> p = engineProjectFor(f, ct);
        if (p == null) return;
        var posted = com.argutus.npcs.logic.BuildMath.parsePostedSet(String.valueOf(p.getOrDefault("contractPostedFor", "")));
        if (posted.remove(ct.item())) p.put("contractPostedFor", com.argutus.npcs.logic.BuildMath.encodePostedSet(posted));
    }

    /** Whole units of one material a chest can still take. */
    private static int chestCapacityFor(Inventory inv, Material mat) {
        int cap = 0;
        int max = mat.getMaxStackSize();
        for (ItemStack it : inv.getContents()) {
            if (it == null) cap += max;
            else if (it.getType() == mat) cap += Math.max(0, max - it.getAmount());
        }
        return cap;
    }

    /**
     * §50 SELL SIDE — surplus sales. Per town of the faction
     * (its own §44 AI switch rules it), per item in the town's
     * MATERIAL chest only — the food chest is never read here:
     * surplus = stock − the reserved bills of the town's queued +
     * active projects (§45's report, ItemNeed.need() is the full
     * remaining bill) − the buffer over the reserve. §61 (1.5.20)
     * adds the NEXT planned project's full bill to that reserve
     * (TownPlanner.plannedReserve) — stock gathered for the town's
     * next build is not surplus. Rule 3(a)'s
     * sell-into-open-contracts rail DOES NOT EXIST in Companies'
     * public rails (a contract's acceptor is a company or a
     * player; there is no faction-shaped accept/deliver path, and
     * Companies is not ours to modify in this build), so the whole
     * surplus goes to the system EXPORT: goods consumed from the
     * chest, treasury deposited at the export price. The faction's
     * daily sell ledger caps the day's total at the daily budget
     * cap (NPC factions: the 500 analogue).
     */
    private void directorSurplusSales(FactionsHook.FactionInfo f, NpcFactionStore.DirectorEntry entry,
                                      NpcFactionStore.FactionEntry npcEntry) {
        int bufferPct = plugin.getConfig().getInt("director.surplus-buffer-pct", 25);
        double mult = plugin.getConfig().getDouble("director.export-price-mult", 0.5);
        double capLeft = (entry != null ? entry.dailyBudgetCap : NPC_SELL_CAP)
                - (entry != null ? entry.soldToday : npcEntry.soldToday);
        if (capLeft <= 0) return;
        double factionSold = 0;
        for (Town t : towns.townsOf(f.id())) {
            if (!towns.townAiEnabled(t)) continue;
            Map<String, String> store = towns.storeFor(t);
            Inventory inv = BuildEngine.chestInventoryAt(store.getOrDefault("material", ""));
            if (inv == null) continue;
            Map<String, Integer> totals = BuildEngine.chestTotals(inv);
            if (totals.isEmpty()) continue;
            Map<String, Integer> reserved = new HashMap<>();
            for (var pn : townNeedsReport(t).allProjects())
                for (var in : pn.items()) reserved.merge(in.item(), in.need(), Integer::sum);
            // §61 (1.5.20): reserve the NEXT planned project's FULL bill too — the
            // planner head checkAutoStartScoped would start, fed the same inputs
            // (town tier, faction government/doctrine, the town's industries, this
            // chest's totals) and the same completed-count source — so stock a
            // player gathers for the town's next build is never exported as
            // surplus before the project even queues. Empty queue / anarchist ⇒
            // no planned reserve, exactly the pre-§61 behaviour; §62: at NONE
            // the threaded citizen/housed counts put the founding bootstrap
            // house's bill under the same protection.
            var reserveQueue = TownPlanner.buildQueue(towns.townTier(t), build.queueGovFor(f, t.id), f.doctrineId(),
                    towns.industriesOfTown(t), totals,
                    towns.citizensOfTown(t).size(), townHoused(t));
            build.vernacularizeQueue(f, t.id, reserveQueue); // §64: the reserve protects what the build consumes
            TownPlanner.plannedReserve(
                    reserveQueue,
                    template -> build.completedCountForTown(t.id, template))
                    .forEach((item, qty) -> reserved.merge(item, qty, Integer::sum));
            List<String> items = new ArrayList<>(totals.keySet());
            Collections.sort(items);
            double townSold = 0;
            List<String> parts = new ArrayList<>();
            for (String item : items) {
                if (capLeft <= 0) break;
                int surplus = TradeMath.surplusQty(totals.get(item), reserved.getOrDefault(item, 0), bufferPct);
                if (surplus <= 0) continue; // the reserved part NEVER sells
                Material mat = Material.matchMaterial(item);
                if (mat == null) continue;
                double unit = TradeMath.exportUnitPrice(FLAT_REFERENCE, mult, marketReference(item));
                if (unit <= 0) continue;
                int qty = TradeMath.sellSlice(surplus, unit, capLeft);
                if (qty <= 0) continue;
                if (!BuildEngine.consume(inv, mat, qty)) continue;
                double value = TradeMath.saleValue(qty, unit);
                factions.treasuryDeposit(f.id(), value);
                if (pricedByBackup(item)) priceBackup.shadowExport(com.argutus.npcs.hook.MarketPriceHook.canonical(item), qty);
                capLeft -= value;
                townSold += value;
                parts.add(qty + "× " + item);
            }
            if (townSold > 0) {
                factionSold += townSold;
                String line = "Sold surplus " + String.join(", ", parts) + " from " + t.name
                        + " — +" + (long) Math.ceil(townSold) + " treasury";
                if (entry != null) {
                    NpcFactionStore.logActivity(entry, town.dayIndex, "SURPLUS_SALE", townSold, line, "-", "-");
                    entry.briefing.add(line + ".");
                } else if (npcEntry != null) {
                    NpcFactionStore.logFaction(npcEntry, town.dayIndex, line + ".");
                }
            }
        }
        if (factionSold > 0) {
            if (entry != null) entry.soldToday += factionSold;
            else npcEntry.soldToday += factionSold;
        }
    }

    /**
     * §51 SETTLEMENT SWEEP — runs on the minute tick and on every
     * join; no-ops unless an outage's ledger awaits a recovered
     * market. When DivinityEconomy is back, each positive
     * unsettled ledger balance deposits into the player's REAL
     * Vault balance exactly once per outage period, through the
     * existing Vault seam's OFFLINE deposit (offline players
     * settle without joining; DivinityEconomy is the provider
     * again by the time this runs). A failed deposit stays
     * unsettled and retries on the next sweep — never double-paid,
     * because markSettled only follows a successful deposit.
     * Every settlement is logged to the server log and the
     * persisted trade log. Real balances are never touched while
     * Divinity is down.
     */
    public void settleBackupMarket() {
        if (!priceBackup.outageActive() || !marketPrices.marketLive()) return;
        var eco = economy();
        if (eco == null) return;
        boolean changed = false;
        for (var e : priceBackup.unsettledBalances().entrySet()) {
            double due = BackupMarketMath.settlementDue(e.getValue(), priceBackup.isSettled(e.getKey()));
            if (due <= 0) continue;
            var res = eco.depositPlayer(Bukkit.getOfflinePlayer(e.getKey()), due);
            if (res == null || !res.transactionSuccess()) continue; // stays unsettled; next sweep retries
            priceBackup.markSettled(e.getKey());
            String name = Bukkit.getOfflinePlayer(e.getKey()).getName();
            plugin.getLogger().info("ArgutusNpcs backup market settlement: " + (name == null ? e.getKey() : name)
                    + " +" + due + " deposited to their real balance (outage period " + priceBackup.outagePeriod() + ").");
            priceBackup.logTrade(new PriceBackupStore.TradeLogEntry(town.dayIndex,
                    name == null ? "?" : name, e.getKey().toString(), "SETTLEMENT", 0, 0, -due, 0));
            changed = true;
        }
        priceBackup.endOutageIfSettled();
        if (changed) priceBackup.save();
    }

    // ------------------------------------------------------------ §52 property & investment (1.5.15)

    /** Templates with no revenue line — excluded from investment in v1 (the QUEUE_INSTITUTION family + market/dock). */
    private static final Set<String> INSTITUTION_TEMPLATES = Set.of(
            "SCHOOL", "PRISON", "JAIL", "TEMPLE", "SHRINE", "CATHEDRAL", "PORT", "WAREHOUSE", "MARKET", "DOCK",
            // §68 (1.5.34, S5): the ruler's seat takes NO §52 investment — its
            // only unit is reserved at zero rent, so it has no rent pool and a
            // position in it could never retire. It funds on treasury/storage
            // rails; a player who wants to fund it donates materials.
            "RULERS_SEAT");

    /** Price a material bill through the §50 layer, per item: live market → snapshot shadow → flat reference. */
    public double priceBill(Map<String, Integer> bill) {
        double total = 0;
        for (var e : bill.entrySet()) {
            Double ref = marketReference(e.getKey());
            total += Math.max(0, e.getValue()) * (ref != null ? ref : FLAT_REFERENCE);
        }
        return total;
    }

    private Map<String, Double> priceMap(Map<String, Integer> bill) {
        Map<String, Double> out = new HashMap<>();
        for (String item : bill.keySet()) {
            Double ref = marketReference(item);
            out.put(item, ref != null ? ref : FLAT_REFERENCE);
        }
        return out;
    }

    private Map<String, Object> projectById(String projectId) {
        for (Map<String, Object> p : town.projects)
            if (projectId.equals(String.valueOf(p.get("id")))) return p;
        return null;
    }

    /** The §50-priced appraisal of one unit (0 when its project is gone). */
    public double appraisalOf(Map<String, Object> unit) {
        var p = projectById(String.valueOf(unit.get("projectId")));
        if (p == null) return 0;
        String template = String.valueOf(p.getOrDefault("template", ""));
        var bill = BuildEngine.billForProject(p, template);
        return PropertyMath.appraisal(bill, priceMap(bill), PropertyMath.unitsForTemplate(template));
    }

    /** Where a unit physically is: its project's origin (the bed-spawn seam). */
    public Location unitLocation(Map<String, Object> unit) {
        var p = projectById(String.valueOf(unit.get("projectId")));
        return p == null ? null : BuildEngine.parseLoc(String.valueOf(p.getOrDefault("origin", "")));
    }

    /**
     * §52 BACKFILL (enable-time): pre-existing completed houses
     * mint their units on first load (createUnits is idempotent),
     * and tenants are matched from citizens' bedRefs where
     * possible — a completed house with citizens in beds yields
     * citizen-tenant units, TOWN-owned until a Director assignment
     * grants ownership (propertyOnBedAssigned).
     */
    public void propertyBackfill() {
        for (Map<String, Object> p : town.projects)
            if ("COMPLETE".equals(p.get("state"))) PropertyData.createUnits(town.propertyUnits, p);
        Map<String, List<NpcRecord>> housed = new HashMap<>();
        for (NpcRecord r : records.values()) {
            if (r.ownerType() != OwnerType.FACTION || r.bedRef() == null || r.bedRef().isBlank()) continue;
            if (r.state() == NpcState.DEAD || r.state() == NpcState.QUIT) continue;
            housed.computeIfAbsent(r.ownerId() + "|" + r.townId(), k -> new ArrayList<>()).add(r);
        }
        for (Map<String, Object> u : town.propertyUnits) {
            if (PropertyData.isReserved(u)) continue; // §68: backfill never tenants the ruler's residence
            if (!String.valueOf(u.getOrDefault("tenant", "")).isBlank()) continue;
            var pool = housed.get(String.valueOf(u.getOrDefault("factionId", ""))
                    + "|" + String.valueOf(u.getOrDefault("townId", "")));
            if (pool == null || pool.isEmpty()) continue;
            u.put("tenant", pool.remove(0).id().toString());
        }
    }

    /**
     * §52 OWNERSHIP GRANT: when the Director assigns a citizen a
     * bed and a TOWN-owned unit in their town stands untenanted,
     * the citizen is assigned that unit — and ownership grants to
     * them on assignment (Tyler's rule). Unassigned units stay
     * TOWN-owned (and on the board).
     */
    public void propertyOnBedAssigned(NpcRecord r) {
        if (r.ownerType() != OwnerType.FACTION || r.bedRef() == null || r.bedRef().isBlank()) return;
        for (Map<String, Object> u : town.propertyUnits) {
            // §68 (1.5.34, S4): the seat's RESERVED unit is never granted —
            // its tenancy is the seat pass's, and it stays TOWN-owned forever.
            if (PropertyData.isReserved(u)) continue;
            if (!"TOWN".equals(u.get("ownerType"))) continue;
            if (!String.valueOf(u.getOrDefault("tenant", "")).isBlank()) continue;
            if (!r.ownerId().equals(String.valueOf(u.getOrDefault("factionId", "")))) continue;
            if (!r.townId().equals(String.valueOf(u.getOrDefault("townId", "")))) continue;
            u.put("tenant", r.id().toString());
            u.put("ownerType", "CITIZEN");
            u.put("ownerId", r.id().toString());
            u.remove("listedPrice");
            return;
        }
    }

    // ------------------------------------------------------------ §53 (1.5.16) government rent policy

    /**
     * The landlord law of a government: Tyler's table
     * (RentPolicyMath.defaultPolicy) is the fallback; every value
     * is overridden key-by-key from config
     * (director.rent-policy.&lt;gov&gt;.mode|cap|tax-percent) so
     * the regime can be retuned without a rebuild.
     */
    private RentPolicyMath.Policy rentPolicyOf(String governmentId) {
        String g = governmentId == null ? "" : governmentId.toLowerCase(Locale.ROOT);
        RentPolicyMath.Policy def = RentPolicyMath.defaultPolicy(g);
        String base = "director.rent-policy." + g + ".";
        RentPolicyMath.Mode mode = def.mode();
        String m = plugin.getConfig().getString(base + "mode", def.mode().name());
        try { mode = RentPolicyMath.Mode.valueOf(m.trim().toUpperCase(Locale.ROOT)); } catch (RuntimeException ignored) {}
        double cap = plugin.getConfig().getDouble(base + "cap", Double.isInfinite(def.cap()) ? 1_000_000 : def.cap());
        double tax = plugin.getConfig().getDouble(base + "tax-percent", def.taxPercent());
        return new RentPolicyMath.Policy(mode, cap, tax);
    }

    /** The government governing a unit: its faction's government id ("" when the faction is gone), cached per pass. */
    private String governmentOfUnit(Map<String, Object> unit, Map<String, String> cache) {
        String fid = String.valueOf(unit.getOrDefault("factionId", ""));
        return cache.computeIfAbsent(fid, k -> {
            try {
                var f = factions.byId(UUID.fromString(k));
                return f == null || f.governmentId() == null ? "" : f.governmentId();
            } catch (IllegalArgumentException e) { return ""; }
        });
    }

    /** The rent a unit charges this cycle under its town's government policy (§53). */
    public double effectiveRentOf(Map<String, Object> unit) {
        RentPolicyMath.Policy policy = rentPolicyOf(governmentOfUnit(unit, new HashMap<>()));
        return RentPolicyMath.effectiveRent(policy, PropertyData.ownerRent(unit),
                plugin.getConfig().getDouble("director.rent-per-day", 2),
                appraisalOf(unit), plugin.getConfig().getDouble("director.rent-formula-rate", 0.02));
    }

    /** §52 daily property pass — runs in the 04:00 full cycle after directorDaily. */
    public void propertyDaily() {
        if (!factions.available()) return;
        for (Map<String, Object> p : town.projects)
            if ("COMPLETE".equals(p.get("state"))) PropertyData.createUnits(town.propertyUnits, p);
        propertyFormPositions();
        propertySeatTenancy(); // §68 (1.5.34, S4): the seat's reserved unit follows the mayor rail
        propertyListings();
        propertyRent();
        propertyRehome();
        propertyDissolutionSweep();
    }

    /**
     * §68 (1.5.34, S4) THE SEAT'S TENANCY: a completed RULERS_SEAT's
     * RESERVED unit is the ruler's residence for its town — the local
     * mayor's seat day-to-day, AND the faction ruler's residence and
     * office when visiting or ruling from that town (Tyler's 17:01
     * amendment). The tenancy rides the town's mayor rail exactly:
     * an NPC mayor-citizen is the unit's tenant at zero rent (rent
     * skips reserved units entirely); a PLAYER or LEADER mayor leaves
     * the unit reserved and untenanted — players hold no bed
     * assignment anywhere in this system and the seat invents none.
     * On a mayor change the tenancy follows whoever the rail names
     * next; the outgoing mayor-citizen returns to the general housing
     * pool through the ordinary passes (no eviction protection is
     * invented for ex-rulers). Anarchist seats have no reserved unit
     * (their unit is ordinary) and never reach this pass.
     */
    private void propertySeatTenancy() {
        for (Map<String, Object> u : town.propertyUnits) {
            if (!PropertyData.isReserved(u)) continue;
            Town t = towns.townById(String.valueOf(u.getOrDefault("townId", "")));
            if (t == null) {
                // An unstamped (designated / pre-§36) seat unit belongs to the capital.
                try { t = towns.capitalOf(UUID.fromString(String.valueOf(u.getOrDefault("factionId", "")))); }
                catch (IllegalArgumentException ignored) {}
            }
            if (t == null) continue;
            String want = "";
            if ("NPC".equals(t.mayorKind) && t.mayorId != null && !t.mayorId.isBlank()) {
                NpcRecord mayor = null;
                try { mayor = records.get(UUID.fromString(t.mayorId)); } catch (IllegalArgumentException ignored) {}
                if (mayor != null && mayor.state() != NpcState.DEAD && mayor.state() != NpcState.QUIT) want = t.mayorId;
            }
            if (!want.equals(String.valueOf(u.getOrDefault("tenant", "")))) {
                u.put("tenant", want);
                PropertyData.setRentMissCycles(u, 0);
            }
        }
    }

    // ------------------------------------------------------------ §68 apartment upgrade (A4b)

    /** A completed citizen-house project in one town's scope (its own stamped builds, plus the capital's unstamped ones). */
    private Map<String, Object> completedHouseOf(Town t) {
        for (Map<String, Object> p : town.projects) {
            if (!"CITIZEN_HOUSE".equals(String.valueOf(p.getOrDefault("template", "")))) continue;
            if (!"COMPLETE".equals(String.valueOf(p.getOrDefault("state", "")))) continue;
            Object stamped = p.get("town-id");
            if (t.id.equals(String.valueOf(stamped))) return p;
            if (t.capital && (stamped == null || String.valueOf(stamped).isBlank())
                    && t.factionId.equals(String.valueOf(p.getOrDefault("faction-id", "")))) return p;
        }
        return null;
    }

    /**
     * §68 (1.5.34, A4b) THE IN-PLACE UPGRADE, shared core: a completed
     * house plot becomes an APARTMENT_BLOCK project on the SAME plot.
     * At start the house decommissions (state UPGRADED — it stops
     * counting toward beds, units and completion tallies), its tenants
     * rehome into free TOWN units in the same town on the §53 rail
     * (tenancy moves; no ownership is granted by a rehome, per §53),
     * and its §52 units are removed; at completion the apartment mints
     * its 6 units and +6 beds through the ordinary seams. Bed capacity
     * dips by 2 for the build and lands at +4 net (SeatMath).
     * §52 positions on the old house are NOT settled by an upgrade —
     * the project leaves the rent books with its units (named in §68;
     * no settlement rail was invented for it).
     * Returns an error line, or null on success.
     */
    private String doUpgradeToApartment(Town t, FactionsHook.FactionInfo f) {
        var tier = towns.townTier(t);
        if (tier != PopulationTiers.Tier.TOWN && tier != PopulationTiers.Tier.CITY)
            return "Apartment blocks arrive at TOWN tier — " + t.name + " is " + tier + ".";
        if (build.activeProjectForTown(t.id) != null
                || (t.capital && build.activeProject(f.id()) != null))
            return t.name + " already has a project underway — the upgrade waits for the builders.";
        Map<String, Object> house = completedHouseOf(t);
        if (house == null) return t.name + " has no completed citizen house to upgrade.";
        Location origin = BuildEngine.parseLoc(String.valueOf(house.getOrDefault("origin", "")));
        if (origin == null) return "That house's plot is unmarked — its upgrade cannot be sited.";
        var store = towns.storeFor(t);
        Map<String, Object> proj = build.startProject(f, "APARTMENT_BLOCK", origin,
                store.getOrDefault("cancelMode", "stay"), TownManager.storeKey(t), t.id);
        if (proj == null) return "The apartment project would not start in " + t.name + ".";
        proj.put("upgradeOf", String.valueOf(house.get("id")));
        // Decommission the house: tenants rehome first (§53 rail), then its units leave the books.
        String houseId = String.valueOf(house.get("id"));
        List<Map<String, Object>> houseUnits = new ArrayList<>();
        for (Map<String, Object> u : town.propertyUnits)
            if (houseId.equals(String.valueOf(u.getOrDefault("projectId", "")))) houseUnits.add(u);
        for (Map<String, Object> u : houseUnits) {
            String tenantId = String.valueOf(u.getOrDefault("tenant", ""));
            if (tenantId.isBlank()) continue;
            for (Map<String, Object> cand : town.propertyUnits) {
                if (houseUnits.contains(cand) || PropertyData.isReserved(cand)) continue;
                if (!"TOWN".equals(String.valueOf(cand.getOrDefault("ownerType", "TOWN")))) continue;
                if (!String.valueOf(cand.getOrDefault("tenant", "")).isBlank()) continue;
                if (!String.valueOf(u.getOrDefault("townId", "")).equals(String.valueOf(cand.getOrDefault("townId", "")))) continue;
                if (!String.valueOf(u.getOrDefault("factionId", "")).equals(String.valueOf(cand.getOrDefault("factionId", "")))) continue;
                cand.put("tenant", tenantId);
                PropertyData.setRentMissCycles(cand, 0);
                break;
            }
            u.put("tenant", "");
        }
        town.propertyUnits.removeAll(houseUnits);
        house.put("state", "UPGRADED");
        save();
        return null;
    }

    /**
     * §68 (1.5.34, A4b) the PLAYER-ordered upgrade — one manager call
     * behind both legs (TownHub town-detail button ↔ /town
     * upgradeapartment); both legs print SeatMath.UPGRADE_WARNING and
     * arm a confirm before calling. A player may force the upgrade
     * past the Director's spare-bed guard, warned — the guard is the
     * Director's scheduling rule, not an access gate.
     */
    public String upgradeToApartment(Player actor, Town t, FactionsHook.FactionInfo f) {
        if (!towns.canManage(t, f, actor.getUniqueId()))
            return "Only the faction leader or " + t.name + "'s mayor orders its upgrades.";
        return doUpgradeToApartment(t, f);
    }

    /**
     * §68 (1.5.34, A4b) the DIRECTOR's auto-upgrade: fires only when
     * spare capacity covers the −2 dip (SeatMath.directorUpgradeAllowed)
     * — called from the town build pass, under its mandate/AI gates.
     */
    public boolean directorAutoUpgrade(Town t, FactionsHook.FactionInfo f) {
        int capacity = 2 * build.completedCountForTown(t.id, "CITIZEN_HOUSE")
                + 6 * build.completedCountForTown(t.id, "APARTMENT_BLOCK");
        if (!com.argutus.npcs.logic.SeatMath.directorUpgradeAllowed(capacity, towns.citizensOfTown(t).size())) return false;
        return doUpgradeToApartment(t, f) == null;
    }

    /**
     * §68 (1.5.34, §3) THE SEAT READOUT: "Seat: &lt;derived name&gt; —
     * &lt;resident line&gt;" for a town holding a completed ruler's seat,
     * or null when it holds none. One data source (the mayor rail + the
     * seat unit's reservation) read by /town info and the TownHub town
     * detail alike.
     */
    public String seatLine(Town t, FactionsHook.FactionInfo f) {
        if (t == null) return null;
        boolean standing = false;
        for (Map<String, Object> p : town.projects) {
            if (!"RULERS_SEAT".equals(String.valueOf(p.getOrDefault("template", "")))) continue;
            if (!"COMPLETE".equals(String.valueOf(p.getOrDefault("state", "")))) continue;
            Object stamped = p.get("town-id");
            if (t.id.equals(String.valueOf(stamped))
                    || (t.capital && (stamped == null || String.valueOf(stamped).isBlank())
                        && t.factionId.equals(String.valueOf(p.getOrDefault("faction-id", ""))))) { standing = true; break; }
        }
        if (!standing) return null;
        String gov = f != null ? f.governmentId() : "";
        return "Seat: " + com.argutus.npcs.logic.SeatNames.seatName(gov) + " ("
                + com.argutus.npcs.logic.SeatNames.officeName(gov) + ") — "
                + com.argutus.npcs.logic.SeatMath.residentLine(t.mayorKind, t.mayorName, gov);
    }

    /** Escrowed projects that completed form their investor positions, targets priced through the §50 layer. */
    private void propertyFormPositions() {
        for (Map<String, Object> p : town.projects) {
            if (!"COMPLETE".equals(p.get("state"))) continue;
            String template = String.valueOf(p.getOrDefault("template", ""));
            var escrow = PropertyData.escrowFor(town.propertyEscrows,
                    String.valueOf(p.getOrDefault("town-id", "")), template,
                    String.valueOf(p.getOrDefault("faction-id", "")), false);
            if (escrow == null || PropertyData.escrowTotal(escrow) <= 0) continue;
            var bill = BuildEngine.billForProject(p, template);
            PropertyData.formPositions(town.propertyPositions, escrow, String.valueOf(p.get("id")), priceBill(bill));
        }
    }

    /**
     * The housing board's daily pricing: TOWN units list at
     * appraisal; CITIZEN units list while their owner is a willing
     * seller (purse below the threshold, or spare beds + the seeded
     * daily chance) at appraisal × the citizen premium, and clear
     * when the condition lapses. PLAYER listings are the player's own.
     */
    private void propertyListings() {
        double threshold = plugin.getConfig().getDouble("director.citizen-sell-purse-threshold", 20);
        double premium = plugin.getConfig().getDouble("director.citizen-sell-premium", 1.25);
        double chance = plugin.getConfig().getDouble("director.citizen-sell-chance", 0.05);
        Map<String, Boolean> spareCache = new HashMap<>();
        for (Map<String, Object> u : town.propertyUnits) {
            // §68 (1.5.34, S4): the seat's RESERVED unit is never listed.
            if (PropertyData.isReserved(u)) { u.remove("listedPrice"); continue; }
            String type = String.valueOf(u.getOrDefault("ownerType", "TOWN"));
            if ("TOWN".equals(type)) {
                double a = appraisalOf(u);
                if (a > 0) u.put("listedPrice", a); else u.remove("listedPrice");
            } else if ("CITIZEN".equals(type)) {
                NpcRecord owner = null;
                try { owner = records.get(UUID.fromString(String.valueOf(u.get("ownerId")))); }
                catch (IllegalArgumentException ignored) {}
                if (owner == null) { u.remove("listedPrice"); continue; }
                String fid = String.valueOf(u.getOrDefault("factionId", ""));
                boolean spare = spareCache.computeIfAbsent(fid, k -> {
                    var f = factions.byId(UUID.fromString(k));
                    return f != null && dashboardFor(f, phase9.isNpcFaction(k)).freeBeds() > 0;
                });
                boolean willing = PropertyMath.willingSeller(owner.purseBalance(), threshold, spare,
                        PropertyMath.seededRoll(String.valueOf(u.get("ownerId")) + "|" + town.dayIndex), chance);
                double a = appraisalOf(u);
                if (willing && a > 0) u.put("listedPrice", a * premium); else u.remove("listedPrice");
            }
        }
    }

    /**
     * §52 RENT as amended by §53 (1.5.16) — the deliberate change
     * to free town housing under Tyler's orders: an occupied
     * unit's tenant pays the daily rent from their purse, capped
     * at what the purse holds (partial payment, no debt). §53
     * makes the amount OWNER-SET under the landlord law of the
     * town's government (RentPolicyMath): FREE/CAPPED owners name
     * their rent up to the cap (unset = the §52 flat default),
     * SOCIALIZED towns charge a fixed rent routed ENTIRELY to the
     * asset pool (the owner receives 0), UNENFORCEABLE towns
     * collect nothing, FORMULA towns derive rent from the unit's
     * appraisal each cycle. PLAYER landlords pay the policy tax
     * skimmed to the town treasury; CITIZEN landlords are exempt
     * in v1; the TOWN asset-pool route is never taxed (its
     * remainder already lands in the treasury). PLAYER-owned →
     * the player (Vault offline deposit; not collected at all
     * while no economy is live — rent is never collected into
     * limbo, and misses do not accrue while the rail is down).
     * Consecutive ZERO-payment cycles are counted on the unit —
     * propertyRehome gives them teeth.
     */
    private void propertyRent() {
        double defaultRent = plugin.getConfig().getDouble("director.rent-per-day", 2);
        double formulaRate = plugin.getConfig().getDouble("director.rent-formula-rate", 0.02);
        double maxShare = plugin.getConfig().getDouble("director.invest-max-share", 0.49);
        double roiMult = plugin.getConfig().getDouble("director.invest-roi-cap-mult", 1.5);
        var eco = economy();
        Map<String, String> govCache = new HashMap<>();
        Map<String, RentPolicyMath.Policy> policyCache = new HashMap<>();
        Map<String, Double> pools = new HashMap<>();
        for (Map<String, Object> u : town.propertyUnits) {
            // §68 (1.5.34, S4): the seat's RESERVED unit is zero-rent by law —
            // no collection, no miss cycles, ever.
            if (PropertyData.isReserved(u)) { PropertyData.setRentMissCycles(u, 0); continue; }
            String tenantId = String.valueOf(u.getOrDefault("tenant", ""));
            if (tenantId.isBlank()) continue;
            NpcRecord tenant = null;
            try { tenant = records.get(UUID.fromString(tenantId)); } catch (IllegalArgumentException ignored) {}
            if (tenant == null || tenant.state() == NpcState.DEAD || tenant.state() == NpcState.QUIT
                    || tenant.state() == NpcState.DISABLED) {
                u.put("tenant", ""); // the tenant is gone; the unit stands empty (ownership untouched)
                PropertyData.setRentMissCycles(u, 0);
                continue;
            }
            String type = String.valueOf(u.getOrDefault("ownerType", "TOWN"));
            String ownerId = String.valueOf(u.getOrDefault("ownerId", ""));
            if ("CITIZEN".equals(type) && tenantId.equals(ownerId)) { PropertyData.setRentMissCycles(u, 0); continue; } // owner-occupier pays no rent
            String fid = String.valueOf(u.getOrDefault("factionId", ""));
            RentPolicyMath.Policy policy = policyCache.computeIfAbsent(fid, k -> rentPolicyOf(governmentOfUnit(u, govCache)));
            boolean socialized = policy.mode() == RentPolicyMath.Mode.SOCIALIZED;
            // §65 (1.5.23): a TOWN-owned unit whose town Director is running is
            // priced by that Director at its government's lawful cap when no
            // rent was ever set (RentPolicyMath.townRent) — the town acting as
            // landlord under its own law. Any other unit resolves as before.
            boolean directorPriced = false;
            if ("TOWN".equals(type)) {
                Town unitTown = towns.townById(String.valueOf(u.getOrDefault("townId", "")));
                directorPriced = unitTown != null && towns.townAiEnabled(unitTown);
            }
            double effective = RentPolicyMath.townRent(policy, PropertyData.ownerRent(u), defaultRent,
                    appraisalOf(u), formulaRate, directorPriced);
            if (effective <= 0) { PropertyData.setRentMissCycles(u, 0); continue; } // nothing is owed (anarchist regime / owner set 0): no collection, no miss
            if ("PLAYER".equals(type) && eco == null && !socialized) continue; // §52: never into limbo — and no miss accrues while the rail is down
            double due = PropertyMath.rentDue(tenant.purseBalance(), effective);
            PropertyData.setRentMissCycles(u, RentPolicyMath.nextMissCycles(PropertyData.rentMissCycles(u), due > 0));
            if (due <= 0) continue;
            tenant.setPurseBalance(tenant.purseBalance() - due);
            if (socialized) { pools.merge(String.valueOf(u.get("projectId")), due, Double::sum); continue; }
            switch (type) {
                case "PLAYER" -> {
                    var split = RentPolicyMath.split(due, policy.taxPercent(), true);
                    var res = eco.depositPlayer(Bukkit.getOfflinePlayer(UUID.fromString(ownerId)), split.ownerNet());
                    if (res == null || !res.transactionSuccess()) {
                        tenant.setPurseBalance(tenant.purseBalance() + due); // uncollectable today — refunded in full, no tax skimmed, no debt
                        PropertyData.setRentMissCycles(u, 0); // the tenant paid; the rail failed — not a non-payment
                    } else if (split.tax() > 0) {
                        boolean taxed = false;
                        try { taxed = factions.treasuryDeposit(UUID.fromString(fid), split.tax()); } catch (IllegalArgumentException ignored) {}
                        if (!taxed) tenant.setPurseBalance(tenant.purseBalance() + split.tax()); // tax rail down: the tenant keeps the skim — nothing invented, nothing burned
                    }
                }
                case "CITIZEN" -> {
                    NpcRecord owner = null;
                    try { owner = records.get(UUID.fromString(ownerId)); } catch (IllegalArgumentException ignored) {}
                    if (owner != null) owner.setPurseBalance(owner.purseBalance() + due);
                    else pools.merge(String.valueOf(u.get("projectId")), due, Double::sum);
                }
                default -> pools.merge(String.valueOf(u.get("projectId")), due, Double::sum);
            }
        }
        for (var e : pools.entrySet()) {
            String projectId = e.getKey();
            double pool = e.getValue();
            var project = projectById(projectId);
            String factionId = project == null ? "" : String.valueOf(project.getOrDefault("faction-id", ""));
            double paid = 0;
            var positions = PropertyData.positionsOfProject(town.propertyPositions, projectId);
            if (!positions.isEmpty() && (eco != null || companies.available())) { // §56: COMPANY positions pay via the Companies rail, not Vault
                double total = PropertyData.posDouble(positions.get(0), "totalContributed");
                double target = PropertyData.posDouble(positions.get(0), "target");
                double shareTotal = PropertyMath.incomeShareTotal(total, target, maxShare);
                int n = positions.size();
                double[] shares = new double[n], principals = new double[n], returned = new double[n];
                for (int i = 0; i < n; i++) {
                    principals[i] = PropertyData.posDouble(positions.get(i), "principal");
                    returned[i] = PropertyData.posDouble(positions.get(i), "returned");
                    shares[i] = PropertyMath.positionShare(principals[i], total, shareTotal);
                }
                double[] payouts = PropertyMath.rentPayouts(pool, shares, principals, returned, roiMult);
                for (int i = 0; i < n; i++) {
                    if (payouts[i] <= 0) continue;
                    var pos = positions.get(i);
                    if (!payPosition(pos, payouts[i])) continue; // unpaid: stays in the pool for the treasury line below
                    double nowReturned = returned[i] + payouts[i];
                    pos.put("returned", nowReturned);
                    paid += payouts[i];
                    if (PropertyMath.retired(principals[i], nowReturned, roiMult)) {
                        pos.put("retired", true);
                        plugin.getLogger().info("ArgutusNpcs §52: investment position retired — investor "
                                + PropertyData.investorId(pos) + " reached the " + roiMult + "× ROI cap on project " + projectId + ".");
                    }
                }
            }
            double rest = pool - paid;
            if (rest > 0 && !factionId.isBlank()) {
                try { factions.treasuryDeposit(UUID.fromString(factionId), rest); } catch (IllegalArgumentException ignored) {}
            }
        }
    }

    /**
     * §53 (1.5.16) NON-PAYMENT TEETH: a tenancy at
     * director.rent-eviction-cycles CONSECUTIVE zero-payment
     * cycles is REHOMED by the Director into a free TOWN-owned
     * unit in the same town, when one exists — the tenancy moves
     * (the citizen's bedRef is a town-level anchor and does not
     * change inside their own town), the vacated unit's tenant
     * clears, and both units' miss counters restart. The move is
     * TENANCY ONLY: unlike a fresh Director bed assignment
     * (propertyOnBedAssigned), rehoming never GRANTS ownership —
     * the town does not gift a house for non-payment, and the
     * rehomed tenant keeps paying rent (to the pool) in public
     * housing. No free town unit → nothing happens: there is no
     * homelessness cascade. Logged to the Director book (player
     * factions) / faction book (NPC factions) as REHOMED.
     */
    private void propertyRehome() {
        int cycles = plugin.getConfig().getInt("director.rent-eviction-cycles", 3);
        if (cycles <= 0) return;
        for (Map<String, Object> u : town.propertyUnits) {
            // §68 (1.5.34, S4): the seat's RESERVED unit is exempt from the
            // §53 eviction-rehome machinery — as a source and as a target.
            if (PropertyData.isReserved(u)) continue;
            if (!RentPolicyMath.evictionDue(PropertyData.rentMissCycles(u), cycles)) continue;
            String tenantId = String.valueOf(u.getOrDefault("tenant", ""));
            if (tenantId.isBlank()) continue;
            String townId = String.valueOf(u.getOrDefault("townId", ""));
            String fid = String.valueOf(u.getOrDefault("factionId", ""));
            Map<String, Object> free = null;
            for (Map<String, Object> cand : town.propertyUnits) {
                if (cand == u) continue;
                if (PropertyData.isReserved(cand)) continue;
                if (!"TOWN".equals(String.valueOf(cand.getOrDefault("ownerType", "TOWN")))) continue;
                if (!String.valueOf(cand.getOrDefault("tenant", "")).isBlank()) continue;
                if (!townId.equals(String.valueOf(cand.getOrDefault("townId", "")))) continue;
                if (!fid.equals(String.valueOf(cand.getOrDefault("factionId", "")))) continue;
                free = cand;
                break;
            }
            if (free == null) continue; // no public housing free — the tenancy stands
            free.put("tenant", tenantId);
            PropertyData.setRentMissCycles(free, 0);
            u.put("tenant", "");
            PropertyData.setRentMissCycles(u, 0);
            NpcRecord tenant = null;
            try { tenant = records.get(UUID.fromString(tenantId)); } catch (IllegalArgumentException ignored) {}
            String who = tenant != null ? tenant.name() : tenantId;
            var de = phase9.directorIfPresent(fid);
            var ne = phase9.npcFaction(fid);
            if (de != null) NpcFactionStore.logActivity(de, town.dayIndex, "REHOMED", 0,
                    "Tenant " + who + " rehomed into a town unit after " + cycles + " consecutive rent cycles unpaid (unit "
                            + PropertyData.unitId(u) + " vacated)", "-", "-");
            else if (ne != null) NpcFactionStore.logFaction(ne, town.dayIndex,
                    "Rehomed tenant " + who + " into a town unit after " + cycles + " consecutive rent cycles unpaid.");
            else plugin.getLogger().info("ArgutusNpcs §53: tenant " + who + " rehomed in faction " + fid
                    + " after " + cycles + " consecutive unpaid rent cycles.");
        }
    }

    /** §49 annexation: the property books keyed to the absorbed town follow it (new id for an annexed capital, new faction always). */
    public void propertyOnAnnex(String oldTownId, String newTownId, String newFactionId) {
        PropertyData.remapTown(town.propertyUnits, town.propertyEscrows, town.propertyPositions,
                oldTownId, newTownId, newFactionId);
        // §56/§57/§58 (1.5.18): the industry, revenue, union and pool books follow the town too.
        IndustryData.remapTown(town.industryStock, town.industryRevenue, town.unionLocals, town.townPools,
                oldTownId, newTownId, newFactionId);
    }

    /** §52 dissolution, at the seam: escrow refunds + position settlement + unit removal. Economy-down pieces defer to the daily sweep. */
    public void propertyOnDissolve(Town t) {
        refundDeadTownEscrows(t.id);
        settleDeadTownPositions(t.id, t.factionId);
        town.propertyUnits.removeIf(u -> t.id.equals(String.valueOf(u.getOrDefault("townId", "")))
                && t.factionId.equals(String.valueOf(u.getOrDefault("factionId", ""))));
        // §56/§57/§58 (1.5.18): the dead town's industry books close with it.
        IndustryData.removeTown(town.industryStock, town.industryRevenue, town.unionLocals, town.townPools,
                townKeyOf(t), t.factionId);
    }

    /** Refund one dead town's escrow balances pro-rata (Vault for players, the Companies rail for §56 company escrows); failures re-credit the balance for the next attempt. */
    private void refundDeadTownEscrows(String townId) {
        var eco = economy();
        if (eco == null && !companies.available()) return;
        for (Map<String, Object> escrow : town.propertyEscrows) {
            if (!townId.equals(String.valueOf(escrow.getOrDefault("townId", "")))) continue;
            if (PropertyData.escrowBalance(escrow) <= 0) continue;
            var refunds = PropertyData.escrowDissolveRefunds(escrow);
            refunds.forEach((pid, amt) -> {
                boolean ok;
                if (pid.startsWith(PropertyData.COMPANY_KEY_PREFIX)) {
                    ok = false;
                    try {
                        ok = companies.available() && companies.companyTreasuryDeposit(
                                UUID.fromString(pid.substring(PropertyData.COMPANY_KEY_PREFIX.length())), amt);
                    } catch (IllegalArgumentException ignored) {}
                } else if (eco != null) {
                    var res = eco.depositPlayer(Bukkit.getOfflinePlayer(UUID.fromString(pid)), amt);
                    ok = res != null && res.transactionSuccess();
                } else ok = false;
                if (!ok) PropertyData.escrowRefundDraw(escrow, amt);
            });
        }
    }

    /** Void a dead town's positions: unreturned principal refunds pro-rata as far as the treasury covers, then the positions are removed. */
    private void settleDeadTownPositions(String townId, String factionId) {
        var eco = economy();
        if (eco == null && !companies.available()) return; // deferred — the daily sweep retries while the positions stand
        List<Map<String, Object>> positions = new ArrayList<>();
        for (Map<String, Object> pos : town.propertyPositions) {
            if (townId.equals(String.valueOf(pos.getOrDefault("townId", "")))
                    && !Boolean.TRUE.equals(pos.get("retired"))) positions.add(pos);
        }
        if (positions.isEmpty()) return;
        double[] weights = new double[positions.size()];
        double totalUnreturned = 0;
        for (int i = 0; i < positions.size(); i++) {
            weights[i] = Math.max(0, PropertyData.posDouble(positions.get(i), "principal")
                    - PropertyData.posDouble(positions.get(i), "returned"));
            totalUnreturned += weights[i];
        }
        UUID fid = null;
        try { fid = UUID.fromString(factionId); } catch (IllegalArgumentException ignored) {}
        var f = fid == null ? null : factions.byId(fid);
        double pot = f == null ? 0 : Math.min(Math.max(0, f.treasuryBalance()), totalUnreturned);
        double[] pays = PropertyMath.prorata(pot, weights);
        if (pot > 0 && !factions.treasuryWithdraw(fid, pot)) return; // treasury refused: retry on the sweep
        double paidOut = 0;
        List<Map<String, Object>> remove = new ArrayList<>();
        for (int i = 0; i < positions.size(); i++) {
            if (pays[i] > 0) {
                if (!payPosition(positions.get(i), pays[i])) continue; // stays for the sweep
                paidOut += pays[i];
            }
            remove.add(positions.get(i));
        }
        town.propertyPositions.removeAll(remove);
        double unspent = pot - paidOut;
        if (unspent > 0 && fid != null) factions.treasuryDeposit(fid, unspent);
        if (!remove.isEmpty()) plugin.getLogger().info("ArgutusNpcs §52: dissolved town " + townId
                + " — " + remove.size() + " investment position(s) voided, unreturned principal refunded pro-rata ("
                + paidOut + " of " + totalUnreturned + " covered by the treasury).");
    }

    /** The daily sweep's half of dissolution: escrows + positions of towns that no longer exist, retried until the economy can pay. */
    private void propertyDissolutionSweep() {
        Set<String> live = new HashSet<>();
        Map<String, String> factionOf = new HashMap<>();
        for (Town t : town.towns) if (!t.dissolved) { live.add(t.id); factionOf.put(t.id, t.factionId); }
        for (Map<String, Object> escrow : town.propertyEscrows) {
            String tid = String.valueOf(escrow.getOrDefault("townId", ""));
            if (tid.isBlank() || live.contains(tid)) continue; // capital escrows (townId "") ride the faction, out of v1's sweep
            refundDeadTownEscrows(tid);
        }
        Set<String> posTowns = new HashSet<>();
        for (Map<String, Object> pos : town.propertyPositions) {
            String tid = String.valueOf(pos.getOrDefault("townId", ""));
            if (!tid.isBlank() && !live.contains(tid)) posTowns.add(tid);
        }
        for (String tid : posTowns) {
            String fid = null;
            for (Map<String, Object> pos : town.propertyPositions)
                if (tid.equals(String.valueOf(pos.getOrDefault("townId", "")))) { fid = String.valueOf(pos.getOrDefault("factionId", "")); break; }
            if (fid != null) settleDeadTownPositions(tid, fid);
        }
    }

    // ------------------------------------------------------------ §56/§57/§58 industry, unions, requisition (1.5.18)

    /** Industries whose output is food-side: production feeds the town's FOOD chest (the baker chain reads it there). */
    private static final Set<String> FOOD_INDUSTRIES = Set.of("farmer", "bakery", "fisher", "hunter");

    /** §56.5: the §52 asset (shop project template) an industry's revenue pays positions on — TownPlanner's shop map, plus the baker, whose asset is the BAKERY itself. */
    private static String assetTemplateOf(String industry) {
        return switch (industry) {
            case "miner" -> "SMITHY";
            case "farmer", "bakery" -> "BAKERY";
            case "fisher" -> "TACKLE_SHOP";
            case "woodcutter" -> "LUMBER_YARD";
            case "digger" -> "WAREHOUSE";
            case "hunter" -> "GUARD_POST";
            default -> null;
        };
    }

    /** The §56 output item for an industry: config director.industry-output.<industry>, else the built-in table. */
    private String industryOutputItem(String industry) {
        String configured = plugin.getConfig().getString("director.industry-output." + industry, "");
        if (configured != null && !configured.isBlank()) return configured.toUpperCase(Locale.ROOT);
        return switch (industry) {
            case "farmer" -> "WHEAT";       // the baker chain's input — lands in the food chest where §40 conversion reads it
            case "bakery" -> "BREAD";
            case "fisher" -> "COD";
            case "hunter" -> "BEEF";
            case "miner" -> "COBBLESTONE";  // bills consume it (feudal primary); Divinity prices it
            case "woodcutter" -> "OAK_LOG"; // CITIZEN_HOUSE bill + collective/anarchist/warband primary
            case "digger" -> "GRAVEL";
            default -> "";
        };
    }

    /** §56.3 policy for a government: config director.market-policy.<gov> over MarketPolicyMath's table (dynamicCap/perTownCap are structural, from the table). */
    private MarketPolicyMath.Policy marketPolicyOf(String gov) {
        MarketPolicyMath.Policy d = MarketPolicyMath.defaultPolicy(gov);
        var sec = plugin.getConfig().getConfigurationSection("director.market-policy." + gov.toLowerCase(Locale.ROOT));
        if (sec == null) return d;
        return new MarketPolicyMath.Policy(sec.getInt("floor-pct", d.floorPct()),
                sec.getInt("cap-pct", d.capPct()), d.dynamicCap(), d.perTownCap());
    }

    /** §57 policy for a government: config director.union-policy.<gov> over LaborUnionMath's matrix. */
    private LaborUnionMath.Policy unionPolicyOf(String gov) {
        LaborUnionMath.Policy d = LaborUnionMath.defaultPolicy(gov);
        var sec = plugin.getConfig().getConfigurationSection("director.union-policy." + gov.toLowerCase(Locale.ROOT));
        if (sec == null) return d;
        LaborUnionMath.Mode mode = d.mode();
        String m = sec.getString("mode", "");
        if (m != null && !m.isBlank()) {
            try { mode = LaborUnionMath.Mode.valueOf(m.toUpperCase(Locale.ROOT)); } catch (IllegalArgumentException ignored) {}
        }
        return new LaborUnionMath.Policy(mode, sec.getInt("premium-pct", d.premiumPct()));
    }

    /** §58 policy for a government: config director.requisition-policy.<gov> over RequisitionMath's table. */
    private RequisitionMath.Policy requisitionPolicyOf(String gov) {
        RequisitionMath.Policy d = RequisitionMath.defaultPolicy(gov);
        var sec = plugin.getConfig().getConfigurationSection("director.requisition-policy." + gov.toLowerCase(Locale.ROOT));
        if (sec == null) return d;
        RequisitionMath.Mode mode = d.mode();
        String m = sec.getString("mode", "");
        if (m != null && !m.isBlank()) {
            try { mode = RequisitionMath.Mode.valueOf(m.toUpperCase(Locale.ROOT)); } catch (IllegalArgumentException ignored) {}
        }
        return new RequisitionMath.Policy(mode, sec.getInt("comp-pct", d.compPct()),
                sec.getInt("buffer-pct", d.bufferPct()), d.dynamicBuffer());
    }

    /** The §52 town key of a town: "" for a capital (its factionId separates it), the town id otherwise. */
    private static String townKeyOf(Town t) { return t.capital ? "" : t.id; }

    private String localKey(String townKey, String factionId, String industry) {
        return factionId + "|" + townKey + "|" + industry;
    }

    /** The town a citizen belongs to: their §36 assignment, else their faction's capital. */
    private Town townOfCitizen(NpcRecord r) {
        String tid = TownManager.effectiveTownId(r);
        if (tid != null && !tid.isBlank()) {
            Town t = towns.townById(tid);
            if (t != null) return t;
        }
        return r.ownerType() == OwnerType.FACTION ? town.capitalOf(r.ownerId()) : null;
    }

    private String govOf(Town t) {
        try {
            var f = factions.byId(UUID.fromString(t.factionId));
            return f == null || f.governmentId() == null ? "" : f.governmentId().toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) { return ""; }
    }

    private String townNameOf(String townKey, String factionId) {
        for (Town t : town.towns)
            if (townKeyOf(t).equals(townKey) && t.factionId.equals(factionId)) return t.name;
        return townKey.isBlank() ? "the capital" : townKey;
    }

    /** Book routing for §56/§57/§58 lines: the Director book for player factions, the faction book for NPC factions. */
    private void industryLog(String factionId, String verb, String text) {
        var de = phase9.directorIfPresent(factionId);
        var ne = phase9.npcFaction(factionId);
        if (de != null) NpcFactionStore.logActivity(de, town.dayIndex, verb, 0, text, "-", "-");
        else if (ne != null) NpcFactionStore.logFaction(ne, town.dayIndex, text);
        else plugin.getLogger().info("ArgutusNpcs §56-58 [" + verb + "] " + text);
    }

    /** Citizens staffing one industry in one town right now: ACTIVE, adult, role-mapped. The production + union roster. */
    private List<NpcRecord> staffedCitizens(Town t, String industry) {
        List<NpcRecord> out = new ArrayList<>();
        for (NpcRecord r : towns.citizensOfTown(t)) {
            if (r.state() != NpcState.ACTIVE || isChild(r)) continue;
            if (r.injured()) continue; // §66 (1.5.24): the injured staff nothing — they are recovering
            if (industry.equals(industryOfRole(r.role()))) out.add(r);
        }
        return out;
    }

    private long industryTransientDay = Long.MIN_VALUE;

    /** The §56/§57 day transients belong to exactly one day index; the first touch of a new day clears them. */
    private void resetTransientsIfNewDay() {
        if (industryTransientDay == town.dayIndex) return;
        industryTransientDay = town.dayIndex;
        industryWagesToday.clear();
        unionPremiumMissedToday.clear();
        councilPremiumCache.clear();
    }

    // ------------------------------------------------------------ §57 wage-beat seams (called from runDaily's wage loop)

    /**
     * §57 SYNDICATE wage floor: in a fascist town, staffed industry
     * wages pay base × 1.10 by law — no local, no fund, no strike,
     * just the floor. Every other government returns the wage
     * untouched (base wage amounts are never retuned).
     */
    private double unionWageFloor(NpcRecord r, double wage) {
        if (r.kind() != NpcKind.CITIZEN || r.ownerType() != OwnerType.FACTION || !factions.available()) return wage;
        if (industryOfRole(r.role()) == null) return wage;
        try {
            var f = factions.byId(UUID.fromString(r.ownerId()));
            if (f == null || !"fascist".equalsIgnoreCase(f.governmentId())) return wage;
        } catch (IllegalArgumentException e) { return wage; }
        return Math.round(wage * LaborUnionMath.SYNDICATE_WAGE_MULT * 100.0) / 100.0;
    }

    /**
     * §56/§57 per-citizen wage beat, called from runDaily's wage
     * loop (paid branch: after the purse credit, before the
     * spending beat; unpaid branch: first thing). Accumulates the
     * industry wages line for the revenue ledger (paid wages only),
     * splits union dues off a member's wage into the local's fund,
     * and attempts the employer's daily premium — an unpaid
     * premium is ARREARS on the local, whatever the wage itself
     * did. Collective STATE premiums split half to the member's
     * purse, half retained by the treasury (the town pool's home —
     * §52 pool remainders land there too).
     */
    private void unionWageBeat(NpcRecord r, double wage, boolean wagePaid) {
        resetTransientsIfNewDay();
        if (r.kind() != NpcKind.CITIZEN || r.ownerType() != OwnerType.FACTION) return;
        String industry = industryOfRole(r.role());
        if (industry == null) return;
        Town t = townOfCitizen(r);
        if (t == null) return;
        String tKey = townKeyOf(t);
        if (wagePaid) industryWagesToday.merge(localKey(tKey, t.factionId, industry), wage, Double::sum);
        var local = IndustryData.local(town.unionLocals, tKey, t.factionId, industry, false);
        if (local == null || "SUPPRESSED".equals(IndustryData.localState(local))) return;
        if (!IndustryData.members(local).contains(r.id().toString())) return;
        LaborUnionMath.Policy pol = unionPolicyOf(govOf(t));
        if (wagePaid) {
            double dues = Math.min(LaborUnionMath.duesOf(wage,
                    plugin.getConfig().getInt("director.union-dues-pct", 5)), r.purseBalance());
            if (dues > 0) {
                r.setPurseBalance(r.purseBalance() - dues);
                IndustryData.addFund(local, dues);
            }
        }
        if (pol.mode() == LaborUnionMath.Mode.SYNDICATE || pol.mode() == LaborUnionMath.Mode.BANNED
                || pol.mode() == LaborUnionMath.Mode.NONE) return; // no local should exist — belt and braces
        int pct = Math.max(premiumPctFor(t, tKey, industry, pol), (int) Math.round(numOf(local, "wage-floor-pct"))); // §90.2 bargained floor
        double premium = LaborUnionMath.premiumOf(wage, pct);
        if (premium <= 0) return;
        double owed;
        boolean ok;
        if (pol.mode() == LaborUnionMath.Mode.STATE) {
            owed = LaborUnionMath.collectiveSplit(premium).toWages();
            ok = ownerWithdraw(OwnerType.FACTION, t.factionId, owed);
            if (ok) r.setPurseBalance(r.purseBalance() + owed);
        } else {
            owed = premium;
            ok = ownerWithdraw(OwnerType.FACTION, t.factionId, owed);
            if (ok) r.setPurseBalance(r.purseBalance() + owed);
        }
        if (!ok) {
            unionPremiumMissedToday.add(localKey(tKey, t.factionId, industry));
            IndustryData.addArrears(local, owed);
        }
    }

    /** The premium % a local charges today: fixed by law, except technocracy COUNCILs, which float with the industry's profitable days (cached per day). */
    private int premiumPctFor(Town t, String tKey, String industry, LaborUnionMath.Policy pol) {
        if (pol.mode() != LaborUnionMath.Mode.COUNCIL) return Math.max(0, pol.premiumPct());
        String key = localKey(tKey, t.factionId, industry);
        return councilPremiumCache.computeIfAbsent(key, k -> {
            int profitable = IndustryData.profitableDays(town.industryRevenue, tKey, t.factionId, industry,
                    town.dayIndex - 6, town.dayIndex - 1);
            return LaborUnionMath.councilPremiumPct(profitable / 7.0);
        });
    }

    // ------------------------------------------------------------ §56/§57 daily beat (04:00 full cycle, after propertyDaily)

    /** The §56/§57 daily beat: unions first (their state drives production), then production + feeding, then the revenue/dividend settlement and the §58 town-pool drain. */
    public void industryDaily() {
        if (!factions.available()) return;
        resetTransientsIfNewDay();
        unionDaily();
        industryProduction();
        industryWagesToday.forEach((key, amt) -> {
            String[] parts = key.split("\\|", 3);
            if (parts.length < 3) return;
            var e = IndustryData.revenueEntry(town.industryRevenue, parts[1], parts[0], parts[2], town.dayIndex, true);
            IndustryData.revenueAdd(e, "wages", amt);
        });
        industryDividendSettlement();
        townPoolDaily();
        donationAssessmentDaily(); // §71 (1.5.34): the weekly company-donation assessment beat
        loyaltyBonusDaily(); // §72 (1.5.34): the weekly contributor loyalty-bonus beat
    }

    /** §57 daily union beat: membership refresh, arrears/contentment tracks, strike transitions, stipends, guild tithes, formation. */
    private void unionDaily() {
        int minWorkers = plugin.getConfig().getInt("director.union-min-workers", 3);
        double purseThreshold = plugin.getConfig().getDouble("director.union-purse-threshold", 15);
        double formChance = plugin.getConfig().getDouble("director.union-form-chance", 0.1);
        int strikeDays = plugin.getConfig().getInt("director.union-strike-days", 2);
        List<String> industries = new ArrayList<>(INDUSTRIES);
        industries.add("bakery");
        for (Town t : new ArrayList<>(town.towns)) {
            if (t.dissolved || !towns.townAiEnabled(t)) continue;
            var f = factions.byId(UUID.fromString(t.factionId));
            if (f == null) continue;
            String gov = govOf(t);
            LaborUnionMath.Policy pol = unionPolicyOf(gov);
            String tKey = townKeyOf(t);
            for (String industry : industries) {
                List<NpcRecord> staffed = staffedCitizens(t, industry);
                var found = IndustryData.local(town.unionLocals, tKey, t.factionId, industry, false);
                boolean marker = found != null && "SUPPRESSED".equals(IndustryData.localState(found));
                var local = marker ? null : found;
                if (local != null) {
                    // Membership follows employment: joiners join, leavers leave.
                    IndustryData.setMembers(local, staffed.stream().map(r -> r.id().toString()).toList());
                    if ("SETTLED".equals(IndustryData.localState(local))) IndustryData.setLocalState(local, "ACTIVE");
                    boolean missed = unionPremiumMissedToday.contains(localKey(tKey, t.factionId, industry));
                    boolean striking = "STRIKING".equals(IndustryData.localState(local));
                    IndustryData.setArrearsDays(local, LaborUnionMath.nextArrearsDays(IndustryData.arrearsDays(local), !missed));
                    IndustryData.setContentDays(local, LaborUnionMath.nextContentDays(IndustryData.contentDays(local), !missed, striking));
                    if (!striking && LaborUnionMath.strikeDue(IndustryData.arrearsDays(local), strikeDays, pol)) {
                        IndustryData.setLocalState(local, "STRIKING");
                        IndustryData.setContentDays(local, 0);
                        industryLog(t.factionId, "UNION_STRIKE",
                                "The " + industry + " workers of " + t.name + " are ON STRIKE — premium arrears reached "
                                        + IndustryData.arrearsDays(local) + " consecutive days (" + (long) Math.ceil(IndustryData.arrearsAmount(local))
                                        + " owed). " + industry + " production is halted until the arrears settle.");
                        if (!phase9.isNpcFaction(t.factionId)) NpcEvents.emit(plugin, "union_strike", t.name, f.name(),
                                "The " + industry + " union of " + t.name + " is on strike over unpaid premiums.");
                    } else if (pol.mode() == LaborUnionMath.Mode.GUILD && missed) {
                        // Guilds never strike: arrears flag the employer for Director-priority payment (the auto-settle at the next decisions pass is that priority made real).
                        industryLog(t.factionId, "UNION_ARREARS",
                                "Guild arrears in " + t.name + " (" + industry + "): the premium missed today — the employer is flagged for Director-priority payment.");
                    }
                    if ("STRIKING".equals(IndustryData.localState(local))) payStrikeStipends(local, staffed);
                    if (pol.mode() == LaborUnionMath.Mode.GUILD) guildTithe(t, f, local);
                    continue;
                }
                // ---- formation (no live local for this town industry)
                if (staffed.size() < minWorkers) continue;
                if (pol.mode() == LaborUnionMath.Mode.SYNDICATE || pol.mode() == LaborUnionMath.Mode.NONE) continue;
                if (pol.mode() == LaborUnionMath.Mode.BANNED) {
                    if (unionFormationTriggered(staffed, purseThreshold, formChance, tKey, industry)) {
                        var m = IndustryData.local(town.unionLocals, tKey, t.factionId, industry, true);
                        if (town.dayIndex - IndustryData.lastSuppressedDay(m) >= 7) {
                            m.put("lastSuppressedDay", town.dayIndex);
                            IndustryData.setLocalState(m, "SUPPRESSED");
                            industryLog(t.factionId, "UNION_SUPPRESSED",
                                    "Union formation among the " + industry + " workers of " + t.name + " was SUPPRESSED — unions are banned under the junta.");
                        }
                    }
                    continue;
                }
                if (!LaborUnionMath.formationAllowed(pol)) continue;
                boolean feudalCharter = pol.mode() == LaborUnionMath.Mode.CHARTERED && "feudal".equals(gov);
                int needed = feudalCharter ? Math.max(minWorkers, plugin.getConfig().getInt("director.union-charter-min-workers", 5)) : minWorkers;
                if (staffed.size() < needed) continue;
                if (!unionFormationTriggered(staffed, purseThreshold, formChance, tKey, industry)) continue;
                if (feudalCharter) {
                    double fee = plugin.getConfig().getDouble("director.union-charter-fee", 50);
                    double[] purses = staffed.stream().mapToDouble(NpcRecord::purseBalance).toArray();
                    var split = LaborUnionMath.charterCharges(purses, fee);
                    if (!split.affordable()) continue; // the charter waits until the members can pay it
                    for (int i = 0; i < staffed.size(); i++)
                        staffed.get(i).setPurseBalance(staffed.get(i).purseBalance() - split.charges()[i]);
                    factions.treasuryDeposit(f.id(), fee);
                }
                var nl = IndustryData.local(town.unionLocals, tKey, t.factionId, industry, true);
                IndustryData.setLocalState(nl, "ACTIVE");
                IndustryData.setMembers(nl, staffed.stream().map(r -> r.id().toString()).toList());
                nl.put("formedDay", town.dayIndex);
                industryLog(t.factionId, "UNION_FORMED",
                        "A union local formed in " + t.name + ": the " + industry + " workers organised under " + gov
                                + " law (" + pol.mode() + ", premium " + premiumPctFor(t, tKey, industry, pol) + "%), "
                                + staffed.size() + " founding members.");
                if (!phase9.isNpcFaction(t.factionId)) NpcEvents.emit(plugin, "union_formed", t.name, f.name(),
                        "A " + industry + " union local formed in " + t.name + ".");
            }
        }
    }

    /** The §57 dissatisfaction trigger over one town industry's staff: arrears last cycle, thin purses, or the seeded chance. */
    private boolean unionFormationTriggered(List<NpcRecord> staffed, double purseThreshold, double formChance,
                                            String tKey, String industry) {
        boolean anyArrears = staffed.stream().anyMatch(r -> r.unpaidDays() >= 1);
        double avgPurse = staffed.stream().mapToDouble(NpcRecord::purseBalance).average().orElse(0);
        double roll = LaborUnionMath.seededRoll(tKey + "|" + industry + "|" + town.dayIndex);
        return LaborUnionMath.formationTriggered(anyArrears, avgPurse, purseThreshold, roll, formChance);
    }

    /** Strike stipends: half a member's base wage per strike day, drawn from the local's fund while it lasts. */
    private void payStrikeStipends(Map<String, Object> local, List<NpcRecord> staffed) {
        for (NpcRecord r : staffed) {
            double stipend = Math.min(LaborUnionMath.stipendOf(modifiersFor(r).dailyWage()), IndustryData.fund(local));
            if (stipend <= 0) continue;
            IndustryData.addFund(local, -stipend);
            r.setPurseBalance(r.purseBalance() + stipend);
        }
    }

    /** Theocracy GUILD tithe: 1/day from the town's faction treasury into the local's fund, when the treasury can spare it above the reserve floor. */
    private void guildTithe(Town t, FactionsHook.FactionInfo f, Map<String, Object> local) {
        var dash = dashboardFor(f, phase9.isNpcFaction(t.factionId));
        if (dash.treasury() - 1 < dash.reserveFloor()) return;
        if (factions.treasuryWithdraw(f.id(), 1)) IndustryData.addFund(local, 1);
    }

    // ------------------------------------------------------------ §56 production + feeding

    /**
     * §56.1 PRODUCTION: each staffed town industry produces
     * per-worker output into its stock ledger, then the stock
     * FEEDS the town's existing flows — food industries into the
     * food chest in full (food reserve accounting is exactly the
     * chest count, as today), material industries into the
     * material chest only up to the town's reserved-bills +
     * buffer band, so §50's surplus export can never reach
     * industry goods through the chest. Overflow stays in the
     * ledger. Every produced unit is accounted exactly once:
     * qty + fed + sold == produced (IndustryData.stockConserves).
     */
    private void industryProduction() {
        int perWorker = plugin.getConfig().getInt("director.industry-output-per-worker", 8);
        List<String> industries = new ArrayList<>(INDUSTRIES);
        industries.add("bakery");
        for (Town t : new ArrayList<>(town.towns)) {
            if (t.dissolved || !towns.townAiEnabled(t)) continue;
            if (factions.byId(UUID.fromString(t.factionId)) == null) continue;
            String tKey = townKeyOf(t);
            for (String industry : industries) {
                List<NpcRecord> staffed = staffedCitizens(t, industry);
                if (staffed.isEmpty()) continue;
                var local = IndustryData.local(town.unionLocals, tKey, t.factionId, industry, false);
                boolean striking = local != null && ("STRIKING".equals(IndustryData.localState(local)) || "LOCKED".equals(IndustryData.localState(local))); // §90.2 lockout
                int content = local == null ? 0 : IndustryData.contentDays(local);
                // §65 (1.5.23): the government's production character rides the
                // same multiplier seam as the union state (discipline/efficiency
                // produce more per worker; see SustainabilityMath.govOutputMult).
                int units = IndustryMath.productionUnits(staffed.size(), perWorker,
                        LaborUnionMath.productionMultiplier(striking, content)
                                * SustainabilityMath.govOutputMult(govOf(t)));
                if (units <= 0) continue;
                String item = industryOutputItem(industry);
                if (item.isBlank()) continue;
                var e = IndustryData.stockEntry(town.industryStock, tKey, t.factionId, industry, true);
                if (!item.equals(IndustryData.stockItem(e))) IndustryData.setStockItem(e, item);
                IndustryData.produce(e, units);
            }
            feedTownStock(t);
        }
    }

    /** Move one town's stock into its chests under the feeding rules (see industryProduction). */
    private void feedTownStock(Town t) {
        Map<String, String> store = towns.storeFor(t);
        int bufferPct = plugin.getConfig().getInt("director.surplus-buffer-pct", 25);
        for (var e : IndustryData.stockOfTown(town.industryStock, townKeyOf(t), t.factionId)) {
            int qty = IndustryData.stockQty(e);
            if (qty <= 0) continue;
            String item = IndustryData.stockItem(e);
            Material mat = Material.matchMaterial(item);
            if (mat == null) continue;
            String industry = String.valueOf(e.getOrDefault("industry", ""));
            if (FOOD_INDUSTRIES.contains(industry)) {
                Inventory inv = BuildEngine.chestInventoryAt(store.getOrDefault("food", ""));
                IndustryData.feed(e, depositInto(inv, mat, qty));
            } else {
                Inventory inv = BuildEngine.chestInventoryAt(store.getOrDefault("material", ""));
                if (inv == null) continue;
                int reserved = reservedForItem(t, item);
                int band = reserved + (int) Math.ceil(reserved * bufferPct / 100.0);
                int current = BuildEngine.chestTotals(inv).getOrDefault(item, 0);
                int room = Math.max(0, band - current);
                IndustryData.feed(e, depositInto(inv, mat, Math.min(qty, room)));
            }
        }
    }

    /** Deposit up to qty of a material into a real chest; returns what actually landed (0 when the chest doesn't resolve). */
    private int depositInto(Inventory inv, Material mat, int qty) {
        if (inv == null || qty <= 0) return 0;
        int want = Math.min(qty, fittableIn(inv, mat));
        if (want <= 0) return 0;
        var leftover = inv.addItem(new ItemStack(mat, want));
        int left = leftover.values().stream().mapToInt(ItemStack::getAmount).sum();
        return want - left;
    }

    /** The §45 reserved-bills total for one item in one town (queued + active projects) — the same report §50 protects. */
    private int reservedForItem(Town t, String item) {
        int reserved = 0;
        for (var pn : townNeedsReport(t).allProjects())
            for (var in : pn.items()) if (item.equals(in.item())) reserved += in.need();
        return reserved;
    }

    // ------------------------------------------------------------ §56.4 revenue settlement + §58 pool drain

    /**
     * §56.4 DIVIDENDS (the unblocking of §52.4(5)): yesterday's
     * revenue entries settle. A positive day's net, plus any
     * arrears carried in, is the gross pool due; the §52 share
     * machinery (49% collective cap, pro-rata, 1.5× ROI
     * retirement) prices each position of the industry's asset
     * projects in that town; the faction treasury pays, limited
     * to spendable-above-reserve-floor. What the share machinery
     * awarded but the treasury could not cover carries as
     * arrears into the asset's next entry. The revenue itself was
     * credited to the treasury at sale time — this beat only pays
     * investors out of it.
     */
    private void industryDividendSettlement() {
        double maxShare = plugin.getConfig().getDouble("director.invest-max-share", 0.49);
        double roiMult = plugin.getConfig().getDouble("director.invest-roi-cap-mult", 1.5);
        for (var e : new ArrayList<>(town.industryRevenue)) {
            if (IndustryData.revenueSettled(e)) continue;
            long day = e.get("day") instanceof Number n ? n.longValue() : town.dayIndex;
            if (day >= town.dayIndex) continue; // only past days settle
            IndustryData.setRevenueSettled(e);
            String tKey = String.valueOf(e.getOrDefault("townId", ""));
            String fid = String.valueOf(e.getOrDefault("factionId", ""));
            String industry = String.valueOf(e.getOrDefault("industry", ""));
            double contract = IndustryData.revenueField(e, "contract");
            double divinity = IndustryData.revenueField(e, "divinity");
            double wages = IndustryData.revenueField(e, "wages");
            double net = IndustryMath.revenueNet(contract, divinity, wages);
            if (contract + divinity > 0) {
                industryLog(fid, "INDUSTRY", townNameOf(tKey, fid) + " " + industry + " revenue, day " + day
                        + ": contracts " + (long) Math.ceil(contract) + ", Divinity " + (long) Math.ceil(divinity)
                        + ", wages " + (long) Math.ceil(wages) + " — net " + (long) Math.ceil(net) + ".");
            }
            String template = assetTemplateOf(industry);
            double poolDue = IndustryMath.poolDue(IndustryData.revenueArrears(e), net);
            if (poolDue <= 0 || template == null) continue;
            List<Map<String, Object>> projects = new ArrayList<>();
            for (Map<String, Object> p : town.projects) {
                if (!"COMPLETE".equals(p.get("state"))) continue;
                if (!template.equals(String.valueOf(p.getOrDefault("template", "")))) continue;
                if (!tKey.equals(String.valueOf(p.getOrDefault("town-id", "")))) continue;
                if (!fid.equals(String.valueOf(p.getOrDefault("faction-id", "")))) continue;
                projects.add(p);
            }
            if (projects.isEmpty()) continue; // no asset projects: no positions exist to owe — the treasury simply keeps its revenue
            FactionsHook.FactionInfo f = null;
            try { f = factions.byId(UUID.fromString(fid)); } catch (IllegalArgumentException ignored) {}
            if (f == null) continue;
            // Price every position's award first (pure), then move money exactly once.
            record Award(Map<String, Object> pos, double amount) {}
            List<Award> awards = new ArrayList<>();
            double totalTarget = 0;
            Map<String, Double> targetOf = new HashMap<>();
            for (var p : projects) {
                var positions = PropertyData.positionsOfProject(town.propertyPositions, String.valueOf(p.get("id")));
                if (positions.isEmpty()) continue;
                double target = PropertyData.posDouble(positions.get(0), "target");
                targetOf.put(String.valueOf(p.get("id")), target);
                totalTarget += target;
            }
            if (totalTarget <= 0) continue;
            double attempted = 0;
            for (var p : projects) {
                var positions = PropertyData.positionsOfProject(town.propertyPositions, String.valueOf(p.get("id")));
                if (positions.isEmpty()) continue;
                double target = targetOf.getOrDefault(String.valueOf(p.get("id")), 0.0);
                double total = PropertyData.posDouble(positions.get(0), "totalContributed");
                double projectPool = poolDue * target / totalTarget;
                double shareTotal = PropertyMath.incomeShareTotal(total, target, maxShare);
                int n = positions.size();
                double[] shares = new double[n], principals = new double[n], returned = new double[n];
                for (int i = 0; i < n; i++) {
                    principals[i] = PropertyData.posDouble(positions.get(i), "principal");
                    returned[i] = PropertyData.posDouble(positions.get(i), "returned");
                    shares[i] = PropertyMath.positionShare(principals[i], total, shareTotal);
                }
                double[] payouts = PropertyMath.rentPayouts(projectPool, shares, principals, returned, roiMult);
                for (int i = 0; i < n; i++) {
                    if (payouts[i] <= 0) continue;
                    awards.add(new Award(positions.get(i), payouts[i]));
                    attempted += payouts[i];
                }
            }
            if (attempted <= 0) continue;
            var dash = dashboardFor(f, phase9.isNpcFaction(fid));
            double draw = Math.min(attempted, Math.max(0, dash.treasury() - dash.reserveFloor()));
            double paid = 0;
            if (draw > 0 && factions.treasuryWithdraw(f.id(), draw)) {
                for (Award a : awards) {
                    if (paid >= draw) break;
                    double pay = Math.min(a.amount(), draw - paid);
                    if (!payPosition(a.pos(), pay)) continue;
                    paid += pay;
                    double nowReturned = PropertyData.posDouble(a.pos(), "returned") + pay;
                    a.pos().put("returned", nowReturned);
                    if (PropertyMath.retired(PropertyData.posDouble(a.pos(), "principal"), nowReturned, roiMult)) {
                        a.pos().put("retired", true);
                        plugin.getLogger().info("ArgutusNpcs §56: industry position retired — investor "
                                + PropertyData.investorId(a.pos()) + " reached the " + roiMult + "× ROI cap.");
                    }
                }
                double unspent = draw - paid;
                if (unspent > 0) factions.treasuryDeposit(f.id(), unspent); // failed rails hand the money back
            }
            double arrearsOut = IndustryMath.dividendArrears(attempted, paid);
            if (paid > 0) industryLog(fid, "DIVIDEND", "Industry dividends (" + townNameOf(tKey, fid) + " " + industry
                    + "): paid " + (long) Math.ceil(paid) + " of " + (long) Math.ceil(attempted) + " due"
                    + (arrearsOut > 0 ? " — " + (long) Math.ceil(arrearsOut) + " carries as arrears." : "."));
            if (arrearsOut > 0) {
                var today = IndustryData.revenueEntry(town.industryRevenue, tKey, fid, industry, town.dayIndex, true);
                IndustryData.setRevenueArrears(today, IndustryData.revenueArrears(today) + arrearsOut);
            }
        }
    }

    /**
     * §58 pool drain: a town's §52 asset-pool account (credited by
     * requisition compensation) pays out through the §52 pool
     * protocol — the town's project positions take their shares
     * (49% cap, pro-rata, ROI retirement, exactly like a rent
     * pool), the remainder lands in the faction treasury.
     */
    private void townPoolDaily() {
        double maxShare = plugin.getConfig().getDouble("director.invest-max-share", 0.49);
        double roiMult = plugin.getConfig().getDouble("director.invest-roi-cap-mult", 1.5);
        for (var p : new ArrayList<>(town.townPools)) {
            double balance = IndustryData.poolBalance(p);
            if (balance <= 0) continue;
            String tKey = String.valueOf(p.getOrDefault("townId", ""));
            String fid = String.valueOf(p.getOrDefault("factionId", ""));
            FactionsHook.FactionInfo f = null;
            try { f = factions.byId(UUID.fromString(fid)); } catch (IllegalArgumentException ignored) {}
            if (f == null) continue;
            double totalTarget = 0;
            Map<String, Double> targetOf = new HashMap<>();
            List<Map<String, Object>> projects = new ArrayList<>();
            for (Map<String, Object> pr : town.projects) {
                if (!tKey.equals(String.valueOf(pr.getOrDefault("town-id", "")))) continue;
                if (!fid.equals(String.valueOf(pr.getOrDefault("faction-id", "")))) continue;
                var positions = PropertyData.positionsOfProject(town.propertyPositions, String.valueOf(pr.get("id")));
                if (positions.isEmpty()) continue;
                targetOf.put(String.valueOf(pr.get("id")), PropertyData.posDouble(positions.get(0), "target"));
                totalTarget += targetOf.get(String.valueOf(pr.get("id")));
                projects.add(pr);
            }
            double paid = 0;
            if (totalTarget > 0) {
                for (var pr : projects) {
                    var positions = PropertyData.positionsOfProject(town.propertyPositions, String.valueOf(pr.get("id")));
                    double target = targetOf.getOrDefault(String.valueOf(pr.get("id")), 0.0);
                    double total = PropertyData.posDouble(positions.get(0), "totalContributed");
                    double projectPool = balance * target / totalTarget;
                    double shareTotal = PropertyMath.incomeShareTotal(total, target, maxShare);
                    int n = positions.size();
                    double[] shares = new double[n], principals = new double[n], returned = new double[n];
                    for (int i = 0; i < n; i++) {
                        principals[i] = PropertyData.posDouble(positions.get(i), "principal");
                        returned[i] = PropertyData.posDouble(positions.get(i), "returned");
                        shares[i] = PropertyMath.positionShare(principals[i], total, shareTotal);
                    }
                    double[] payouts = PropertyMath.rentPayouts(projectPool, shares, principals, returned, roiMult);
                    for (int i = 0; i < n; i++) {
                        if (payouts[i] <= 0) continue;
                        if (!payPosition(positions.get(i), payouts[i])) continue;
                        paid += payouts[i];
                        double nowReturned = returned[i] + payouts[i];
                        positions.get(i).put("returned", nowReturned);
                        if (PropertyMath.retired(principals[i], nowReturned, roiMult)) positions.get(i).put("retired", true);
                    }
                }
            }
            IndustryData.poolDraw(p, balance);
            double remainder = balance - paid;
            if (remainder > 0) factions.treasuryDeposit(f.id(), remainder);
        }
    }

    /** §52/§56 position payout rail: PLAYER positions pay through Vault; COMPANY positions (§56.5) deposit into the company treasury. */
    private boolean payPosition(Map<String, Object> pos, double amount) {
        if (amount <= 0) return false;
        try {
            if ("COMPANY".equals(PropertyData.investorType(pos))) {
                return companies.available() && companies.companyTreasuryDeposit(UUID.fromString(PropertyData.investorId(pos)), amount);
            }
            var eco = economy();
            if (eco == null) return false;
            var res = eco.depositPlayer(Bukkit.getOfflinePlayer(UUID.fromString(PropertyData.investorId(pos))), amount);
            return res != null && res.transactionSuccess();
        } catch (IllegalArgumentException e) { return false; }
    }

    // ------------------------------------------------------------ §56 sales + §57 settle (Director decisions passes)

    /**
     * The §56 SALES beat — runs inside the Director passes (04:00
     * via directorDaily, every §59 decisions slot, manual passes),
     * under the same gates as §50 trade. Union arrears settle
     * first (the Director employer pays its locals before it
     * sells), then each town industry's stock sells in tranches:
     * (a) CONTRACTS — §50's finding stands: Companies exposes no
     * faction-shaped accept/deliver rail (a contract's acceptor is
     * a company or a player; npcCompleteDelivery pays the acceptor
     * COMPANY's treasury from company storage), so a faction's
     * stock cannot deliver into contracts from the NPCs side and
     * contractIncome stays 0 in v1 — documented, not faked;
     * (b) DIVINITY — the live sale through DivinityTradeHook at
     * Divinity's own valuation, quantity registered so the real
     * market adjusts; (c) Divinity DOWN — the §51 shadow export at
     * the mimic price × the §50 export multiplier. Every tranche
     * obeys MarketPolicyMath: the government's floor/cap, the
     * global ceiling, warband burst pacing, ≤25% of the remaining
     * cap per pass. §50's chest surplus export never touches this
     * ledger — industry stock is §56's alone.
     */
    private void industrySalesPass(FactionsHook.FactionInfo f) {
        unionAutoSettle(f);
        String gov = f.governmentId() == null ? "" : f.governmentId().toLowerCase(Locale.ROOT);
        if (!MarketPolicyMath.slotAllowed(gov, currentSlotHour)) return; // warband burst pacing
        MarketPolicyMath.Policy policy = marketPolicyOf(gov);
        int globalPct = plugin.getConfig().getInt("director.market-global-cap-pct", 15);
        double exportMult = plugin.getConfig().getDouble("director.export-price-mult", 0.5);
        String fid = f.id().toString();
        for (Town t : towns.townsOf(f.id())) {
            if (t.dissolved || !towns.townAiEnabled(t)) continue;
            String tKey = townKeyOf(t);
            for (var e : IndustryData.stockOfTown(town.industryStock, tKey, fid)) {
                int onHand = IndustryData.stockQty(e);
                if (onHand <= 0) continue;
                String item = IndustryData.stockItem(e);
                if (item.isBlank()) continue;
                String canon = com.argutus.npcs.hook.MarketPriceHook.canonical(item);
                var ms = ensureMarketDay(canon);
                int soldScope = policy.perTownCap()
                        ? IndustryData.marketSoldByTown(ms, fid, tKey)
                        : IndustryData.marketSoldByFaction(ms, fid);
                int allowed = MarketPolicyMath.allowedQty(policy, onHand, IndustryData.marketStartQty(ms),
                        soldScope, IndustryData.marketSoldTotal(ms), globalPct,
                        IndustryData.marketStartPrice(ms), IndustryData.marketElasticity(ms));
                if (allowed <= 0) continue;
                int capLeft = MarketPolicyMath.capUnits(policy, IndustryData.marketStartQty(ms),
                        IndustryData.marketElasticity(ms)) - soldScope;
                int qtySell = Math.min(allowed, IndustryMath.trancheSize(onHand, capLeft));
                if (qtySell <= 0) continue;
                var sale = divinityTrade.sell(canon, qtySell);
                double proceeds = -1;
                switch (sale.status()) {
                    case SOLD -> proceeds = sale.proceeds();
                    case DOWN -> {
                        Double mp = priceBackup.mimicPrice(canon);
                        if (mp != null && mp > 0) {
                            proceeds = qtySell * mp * exportMult;
                            priceBackup.shadowExport(canon, qtySell);
                        }
                    }
                    default -> { /* NOT_ALLOWED / FAILED: the stock holds */ }
                }
                if (proceeds < 0) continue;
                factions.treasuryDeposit(f.id(), proceeds);
                IndustryData.sell(e, qtySell);
                IndustryData.marketRegisterSale(ms, fid, tKey, qtySell);
                var rev = IndustryData.revenueEntry(town.industryRevenue, tKey, fid,
                        String.valueOf(e.getOrDefault("industry", "")), town.dayIndex, true);
                IndustryData.revenueAdd(rev, "divinity", proceeds);
            }
        }
    }

    /**
     * The §56.3 day anchor for one item: the FIRST capture of the
     * day wins (the 04:00 passes anchor on the live token; later
     * passes reuse the anchor). Divinity down at first capture →
     * the shadow anchors instead (snapshot price/quantity/
     * elasticity), and the day trades against the shadow anchor.
     */
    private Map<String, Object> ensureMarketDay(String canon) {
        var ms = IndustryData.marketState(town.marketDay, canon, true);
        if (IndustryData.marketDay(ms) == town.dayIndex) return ms;
        var q = divinityTrade.quote(canon);
        if (q != null) {
            IndustryData.anchorMarketDay(ms, town.dayIndex, q.price(), q.quantity(), q.elasticity());
        } else {
            Double mp = priceBackup.mimicPrice(canon);
            double elasticity = 1.0;
            var snap = priceBackup.latest();
            if (snap != null && snap.entries().get(canon) != null) elasticity = snap.entries().get(canon).elasticity();
            IndustryData.anchorMarketDay(ms, town.dayIndex, mp != null ? mp : 0,
                    (int) priceBackup.shadowQty(canon), elasticity);
        }
        return ms;
    }

    /** Director employers auto-settle union arrears at each decisions pass, treasury permitting above the reserve floor. */
    private void unionAutoSettle(FactionsHook.FactionInfo f) {
        for (var local : IndustryData.localsOfFaction(town.unionLocals, f.id().toString())) {
            if (IndustryData.arrearsAmount(local) > 0) settleLocal(f, local);
        }
    }

    /**
     * Pay one local's arrears IN FULL from the faction treasury —
     * never below the reserve floor, never partial (a partial
     * payment is not a settlement). The money splits equally
     * across the local's current members (the last member absorbs
     * rounding). A striking local stands down to SETTLED; the
     * daily beat returns it to ACTIVE. Returns what was paid.
     */
    private double settleLocal(FactionsHook.FactionInfo f, Map<String, Object> local) {
        double owed = IndustryData.arrearsAmount(local);
        if (owed <= 0) return 0;
        var dash = dashboardFor(f, phase9.isNpcFaction(f.id().toString()));
        if (dash.treasury() - owed < dash.reserveFloor()) return 0;
        List<NpcRecord> payees = new ArrayList<>();
        for (String mid : IndustryData.members(local)) {
            try {
                NpcRecord r = records.get(UUID.fromString(mid));
                if (r != null && r.state() != NpcState.DEAD && r.state() != NpcState.QUIT) payees.add(r);
            } catch (IllegalArgumentException ignored) {}
        }
        if (payees.isEmpty()) return 0;
        if (!factions.treasuryWithdraw(f.id(), owed)) return 0;
        double share = Math.floor(owed / payees.size() * 100.0) / 100.0;
        double paidOut = 0;
        for (int i = 0; i < payees.size(); i++) {
            double amt = i == payees.size() - 1 ? owed - paidOut : share;
            payees.get(i).setPurseBalance(payees.get(i).purseBalance() + amt);
            paidOut += amt;
        }
        boolean wasStriking = "STRIKING".equals(IndustryData.localState(local));
        String industry = String.valueOf(local.getOrDefault("industry", ""));
        String tKey = String.valueOf(local.getOrDefault("townId", ""));
        IndustryData.clearArrears(local);
        if (wasStriking) {
            IndustryData.setLocalState(local, "SETTLED");
            IndustryData.setContentDays(local, 0);
        }
        industryLog(f.id().toString(), "UNION_SETTLED", "Union arrears settled for the " + industry + " workers of "
                + townNameOf(tKey, f.id().toString()) + ": " + (long) Math.ceil(owed) + " paid in full"
                + (wasStriking ? " — the strike ends." : "."));
        return owed;
    }

    /**
     * /union settle — the faction LEADER settles their own
     * faction's union arrears by hand (the manual counterpart of
     * the Director's auto-settle, under the same reserve-floor
     * law). Company owners are told the v1 truth: citizens are
     * never company-employed, so no union local has a company
     * employer to settle.
     */
    public List<String> unionSettleFor(Player p) {
        List<String> out = new ArrayList<>();
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) {
            out.add("You are not in a faction — union arrears belong to faction employers.");
        } else if (!p.getUniqueId().equals(f.leader())) {
            out.add("Only the faction leader can settle union arrears for " + f.name() + ".");
        } else {
            double paid = 0;
            int settled = 0;
            for (var local : IndustryData.localsOfFaction(town.unionLocals, f.id().toString())) {
                double amt = settleLocal(f, local);
                if (amt > 0) { paid += amt; settled++; }
            }
            out.add(settled == 0
                    ? "No union arrears could be settled (none owed, or the treasury cannot cover them above its reserve floor)."
                    : "Settled " + settled + " union local(s) — " + (long) Math.ceil(paid) + " paid from the " + f.name() + " treasury.");
        }
        if (companies.available()) {
            boolean owns = companies.allCompanies().stream().anyMatch(c -> p.getUniqueId().equals(c.ceo()));
            if (owns) out.add("Your companies employ no citizens — no union local has a company employer in this version, so there is nothing company-side to settle.");
        }
        if (!out.isEmpty()) save();
        return out;
    }

    // ------------------------------------------------------------ §58 inter-town requisition (Director decisions passes + daily)

    /**
     * §58 REQUISITION — Tyler's ruling (2026-11-29 13:06): "they
     * can pull from the other cities if needed and the cities get
     * compensated." Runs in the Director passes beside §56 sales,
     * under the same gates. A town whose own stores AND the
     * faction store leave a need unmet — (a) a queued/active
     * project's bill shortfall, (b) food-days below
     * director.requisition-food-days — pulls REAL goods
     * chest-to-chest from the sister town of the same faction
     * with the largest surplus over its own protected buffer
     * (its bills + the regime's buffer %). Terms are the
     * government's (RequisitionMath): the treasury compensates
     * the supplier town's §52 asset pool at the §50 price layer ×
     * comp %; budget caps (the shared spentToday ledger) and the
     * reserve floor bind any payment, and when comp > 0 the
     * treasury moves only what it can pay for. Zero-comp regimes
     * transfer without payment. Anarchist factions never
     * requisition at all. Both ends' chests must resolve — no
     * resolution, no movement, no fiction. The §40 baker wheat
     * search is untouched: it is a search order, not a transfer.
     */
    private void townRequisitionPass(FactionsHook.FactionInfo f) {
        if (!plugin.getConfig().getBoolean("director.requisition-enabled", true)) return;
        String gov = f.governmentId() == null ? "" : f.governmentId().toLowerCase(Locale.ROOT);
        RequisitionMath.Policy pol = requisitionPolicyOf(gov);
        if (!RequisitionMath.requisitionAllowed(pol)) return; // anarchist: towns are sovereign — no transfers, no logs
        int bufferPct = RequisitionMath.effectiveBufferPct(pol);
        int foodDays = plugin.getConfig().getInt("director.requisition-food-days", 3);
        String fid = f.id().toString();
        var entry = phase9.directorIfPresent(fid);
        List<Town> myTowns = new ArrayList<>();
        for (Town t : towns.townsOf(f.id())) if (!t.dissolved && towns.townAiEnabled(t)) myTowns.add(t);
        if (myTowns.size() < 2) return;
        Map<String, String> factionStore = town.storeFor(factionKey(f.id()));
        Inventory fMat = BuildEngine.chestInventoryAt(factionStore.getOrDefault("material", ""));
        Inventory fFood = BuildEngine.chestInventoryAt(factionStore.getOrDefault("food", ""));
        Map<String, Integer> fMatTotals = fMat == null ? Map.of() : BuildEngine.chestTotals(fMat);
        int fFoodUnits = fFood == null ? 0 : edibleCount(fFood);
        for (Town t : myTowns) {
            Map<String, String> store = towns.storeFor(t);
            // (a) build materials: bill shortfall after the town's own chest + the faction store
            Inventory matInv = BuildEngine.chestInventoryAt(store.getOrDefault("material", ""));
            if (matInv != null) {
                Map<String, Integer> totals = BuildEngine.chestTotals(matInv);
                Map<String, Integer> needs = new TreeMap<>();
                for (var pn : townNeedsReport(t).allProjects())
                    for (var in : pn.items()) needs.merge(in.item(), in.need(), Integer::sum);
                for (var need : needs.entrySet()) {
                    int have = totals.getOrDefault(need.getKey(), 0) + fMatTotals.getOrDefault(need.getKey(), 0);
                    int shortfall = need.getValue() - have;
                    if (shortfall <= 0) continue;
                    requisitionMove(f, pol, bufferPct, foodDays, entry, t, need.getKey(), shortfall, matInv, false);
                }
            }
            // (b) food: days on hand below the threshold, after the town's food chest + the faction store
            Inventory foodInv = BuildEngine.chestInventoryAt(store.getOrDefault("food", ""));
            if (foodInv != null) {
                int citizens = towns.citizensOfTown(t).size();
                if (citizens <= 0) continue;
                int have = edibleCount(foodInv) + fFoodUnits;
                int shortfall = RequisitionMath.foodShortfall(citizens, foodDays, have);
                if (shortfall <= 0) continue;
                // Pull the sisters' edible surpluses in deterministic item order until the threshold is met.
                Set<String> items = new TreeSet<>();
                for (Town s : myTowns) {
                    if (s == t) continue;
                    Inventory sInv = BuildEngine.chestInventoryAt(towns.storeFor(s).getOrDefault("food", ""));
                    if (sInv == null) continue;
                    for (var e2 : BuildEngine.chestTotals(sInv).entrySet()) {
                        Material m = Material.matchMaterial(e2.getKey());
                        if (m != null && m.isEdible() && e2.getValue() > 0) items.add(e2.getKey());
                    }
                }
                for (String item : items) {
                    if (shortfall <= 0) break;
                    shortfall -= requisitionMove(f, pol, bufferPct, foodDays, entry, t, item, shortfall, foodInv, true);
                }
            }
        }
    }

    /**
     * Move up to {@code needed} units of one item from the best
     * sister towns into the receiver's chest, compensating each
     * supplier's town pool. Returns the units actually moved.
     */
    private int requisitionMove(FactionsHook.FactionInfo f, RequisitionMath.Policy pol, int bufferPct, int foodDays,
                                NpcFactionStore.DirectorEntry entry, Town receiver, String item, int needed,
                                Inventory receiverInv, boolean food) {
        Material mat = Material.matchMaterial(item);
        if (mat == null || needed <= 0) return 0;
        String fid = f.id().toString();
        record Source(Town town, Inventory inv, int surplus) {}
        List<Source> sources = new ArrayList<>();
        for (Town s : towns.townsOf(f.id())) {
            if (s == receiver || s.dissolved || !towns.townAiEnabled(s)) continue;
            Inventory sInv = BuildEngine.chestInventoryAt(towns.storeFor(s).getOrDefault(food ? "food" : "material", ""));
            if (sInv == null) continue;
            int total = BuildEngine.chestTotals(sInv).getOrDefault(item, 0);
            if (total <= 0) continue;
            int surplus = food
                    ? RequisitionMath.foodSurplus(total, towns.citizensOfTown(s).size(), foodDays)
                    : RequisitionMath.surplusAfterBuffer(total, reservedForItem(s, item), bufferPct);
            if (surplus > 0) sources.add(new Source(s, sInv, surplus));
        }
        sources.sort((a, b) -> RequisitionMath.SUPPLIER_ORDER.compare(
                new RequisitionMath.Supplier(townKeyOf(a.town()), a.surplus()),
                new RequisitionMath.Supplier(townKeyOf(b.town()), b.surplus())));
        double unit = priceLayerUnit(item);
        double compUnit = RequisitionMath.unitComp(unit, pol);
        int movedTotal = 0;
        for (Source src : sources) {
            if (needed <= 0) break;
            int want = Math.min(Math.min(needed, src.surplus()), fittableIn(receiverInv, mat));
            if (want <= 0) continue;
            int qty = want;
            double cost = 0;
            if (compUnit > 0) {
                var dash = dashboardFor(f, phase9.isNpcFaction(fid));
                double spendable = dash.treasury() - dash.reserveFloor();
                if (entry != null) spendable = Math.min(spendable, Math.max(0, entry.dailyBudgetCap - entry.spentToday));
                qty = RequisitionMath.payableQty(want, src.surplus(), spendable, compUnit);
                if (qty <= 0) continue;
                cost = qty * compUnit;
            }
            if (!BuildEngine.consume(src.inv(), mat, qty)) continue;
            int dep = depositInto(receiverInv, mat, qty);
            if (dep < qty) { // the receiver filled mid-move: the remainder goes straight back — goods are never invented or lost
                depositInto(src.inv(), mat, qty - dep);
                qty = dep;
                cost = qty * compUnit;
                if (qty <= 0) continue;
            }
            if (cost > 0) {
                if (!factions.treasuryWithdraw(f.id(), cost)) { // cannot happen after payableQty — but never move goods unpaid
                    depositInto(src.inv(), mat, qty);
                    continue;
                }
                IndustryData.poolCredit(IndustryData.poolEntry(town.townPools, townKeyOf(src.town()), fid, true), cost);
                if (entry != null) entry.spentToday += cost;
            }
            movedTotal += qty;
            needed -= qty;
            String compText = cost > 0 ? " — compensated " + (long) Math.ceil(cost) + " to " + src.town().name + "'s asset pool"
                    : " — no compensation under " + (f.governmentId() == null ? "its" : f.governmentId().toLowerCase(Locale.ROOT)) + " law";
            industryLog(fid, "REQUISITION_OUT", "Requisitioned " + qty + "× " + item + " from " + src.town().name
                    + " to " + receiver.name + compText + ".");
            industryLog(fid, "REQUISITION_IN", receiver.name + " received " + qty + "× " + item
                    + " by requisition from " + src.town().name + compText + ".");
        }
        if (movedTotal > 0 && !phase9.isNpcFaction(fid)) {
            NpcEvents.emit(plugin, "requisition", receiver.name, f.name(),
                    receiver.name + " received " + movedTotal + "× " + item + " by requisition from a sister town.");
        }
        return movedTotal;
    }

    /** Edible units in an inventory — the food-chest count the daily food beats have always used. */
    private static int edibleCount(Inventory inv) {
        int n = 0;
        for (ItemStack it : inv.getContents()) if (it != null && it.getType().isEdible()) n += it.getAmount();
        return n;
    }

    /** The §50 price layer for one unit: live Divinity price → snapshot shadow mimic → the flat reference. */
    private double priceLayerUnit(String item) {
        Double ref = marketReference(item);
        return ref != null && ref > 0 ? ref : FLAT_REFERENCE;
    }

    // ------------------------------------------------------------ §60 citizen maintenance (Director decisions passes + daily)

    /**
     * §60 CITIZEN MAINTENANCE — Tyler's orders 2026-11-29
     * 13:14–13:16 EST: "will the npcs maintain the claimed
     * chunks" → citizens do the work, for citizen towns and
     * player-led faction towns alike → "go" (deploy held for
     * the one big deploy). Land upkeep and road maintenance
     * already existed; BUILDING repair did not — this is it.
     *
     * Runs beside §58 on both Director surfaces (the daily
     * cycle for every Director faction, and every §59
     * decisions slot for player factions), under the same
     * gates. Scope: COMPLETE TownStore BUILDING projects —
     * the kinds whose placed blocks the build system persists
     * (planner houses/huts, institutions, industry buildings,
     * in capitals and §36 towns alike) — in towns of a faction
     * that has citizens. §30 Great Projects persist no block
     * map (abstract stage builds) and player-designated
     * buildings record none either, so both are out of scope
     * by construction; roads already have §20.3.
     *
     * Detection is honest: only loaded chunks are observed,
     * no chunk is ever loaded by a scan, and the away-work
     * simulation is NOT extended to repairs — unverifiable
     * world edits are never faked. Repair restores ONLY
     * recorded blocks, only into air/vegetation, from the
     * town's material chest, at build pace, by the town's own
     * crew (BUILDER first, else any employed citizen). A town
     * with no crew keeps its bill and waits — no citizens,
     * no maintenance crew; that arithmetic is Tyler's.
     */
    private void townMaintenancePass(FactionsHook.FactionInfo f) {
        if (!plugin.getConfig().getBoolean("director.maintenance-enabled", true)) return;
        if (citizensOf(f.id()).isEmpty()) return; // §60 scope gate: a faction with no citizens has no crew anywhere
        int scanCap = Math.max(1, plugin.getConfig().getInt("director.maintenance-scan-cap", 2048));
        int budget = Math.max(1, plugin.getConfig().getInt("building.blocks-per-hour", 120));
        String fid = f.id().toString();
        for (Town t : towns.townsOf(f.id())) {
            if (!towns.townAiEnabled(t)) continue; // §44: a silenced town's Director decides nothing here either
            NpcRecord crew = maintenanceCrewFor(t);
            for (Map<String, Object> p : new ArrayList<>(town.projects)) {
                // §70.5 (1.5.34): ACTIVE buildings get the same scan on the same
                // surfaces — visited-prefix damage folds into the CONSTRUCTION
                // bill (the plan outranks the edit while the build is young).
                if ("BUILDING".equals(p.get("kind")) && "ACTIVE".equals(p.get("state"))
                        && fid.equals(String.valueOf(p.get("faction-id")))) {
                    String pTownA = String.valueOf(p.getOrDefault("town-id", ""));
                    if (pTownA.equals(t.id) || (pTownA.isBlank() && t.capital)) build.constructionPass(p, scanCap);
                    continue;
                }
                if (!"BUILDING".equals(p.get("kind")) || !"COMPLETE".equals(p.get("state"))) continue;
                if (!fid.equals(String.valueOf(p.get("faction-id")))) continue;
                String pTown = String.valueOf(p.getOrDefault("town-id", ""));
                if (!(pTown.equals(t.id) || (pTown.isBlank() && t.capital))) continue;
                Object blocks = p.get("blocks");
                if (blocks == null || String.valueOf(blocks).isBlank()) continue; // no recorded block map: out of scope, untouched
                maintenanceProject(f, t, p, crew, scanCap, budget);
            }
        }
    }

    /** The town's maintenance crew: a working BUILDER citizen of the town first, else any employed (worker-role) citizen of it. Null = no crew. */
    private NpcRecord maintenanceCrewFor(Town t) {
        NpcRecord employed = null;
        for (NpcRecord r : towns.citizensOfTown(t)) {
            if (!StrikeMath.willWork(r.state()) || isChild(r)) continue;
            if (r.role() == NpcRole.BUILDER) return r;
            if (employed == null && r.role() != null && r.role().isWorkerRole()) employed = r;
        }
        return employed;
    }

    /** One building's §60 beat: fold the latest scan into its repair bill, then let the crew work the bill down. */
    private void maintenanceProject(FactionsHook.FactionInfo f, Town t, Map<String, Object> p, NpcRecord crew,
                                    int scanCap, int budget) {
        String fid = f.id().toString();
        String template = String.valueOf(p.getOrDefault("template", "building")).replace('_', ' ');
        // 1) DETECTION — recorded map vs the live world (loaded chunks only), folded into the bill:
        //    newly missing entries join it; entries observed intact or altered leave it (altered is
        //    never restored — a different solid stands there, and hands stay off it).
        MaintenanceMath.Diff diff = build.scanProjectDamage(p, scanCap);
        Map<String, String> byKey = new LinkedHashMap<>();
        Object rb = p.get("repair-blocks");
        if (rb != null && !String.valueOf(rb).isBlank())
            for (String e : String.valueOf(rb).split(" ")) MaintenanceMath.parseEntry(e).ifPresent(en -> byKey.put(en.key(), en.encode()));
        boolean hadBill = !byKey.isEmpty();
        for (String k : diff.intactKeys()) byKey.remove(k);
        for (String k : diff.alteredKeys()) byKey.remove(k);
        for (MaintenanceMath.BlockEntry e : diff.missing()) byKey.put(e.key(), e.encode());
        List<String> bill = new ArrayList<>(byKey.values());
        if (bill.isEmpty()) p.remove("repair-blocks"); else p.put("repair-blocks", String.join(" ", bill));
        if (!hadBill && !bill.isEmpty()) {
            industryLog(fid, "MAINTENANCE", t.name + " — " + template + ": " + bill.size()
                    + " recorded block(s) damaged or missing; repair bill raised ("
                    + billLine(MaintenanceMath.billOf(diff.missing())) + ").");
        }
        if (bill.isEmpty() || crew == null) return; // no damage, or no crew: the bill waits for hands
        // 2) REPAIR — the crew restores at build pace, materials from the project's town chest.
        BuildEngine.RepairOutcome out = build.repairStepProject(p, bill, budget);
        if (out.remainingBill().isEmpty()) p.remove("repair-blocks");
        else p.put("repair-blocks", String.join(" ", out.remainingBill()));
        if (out.restored() > 0) {
            p.remove("repair-stall-mat");
            boolean complete = out.remainingBill().isEmpty();
            industryLog(fid, "MAINTENANCE", t.name + " — " + template + ": restored " + out.restored()
                    + " block(s) (" + billLine(out.materials()) + ") — crew: " + crew.name() + "."
                    + (complete ? " Repair complete." : ""));
            if (complete && !phase9.isNpcFaction(fid)) {
                NpcEvents.emit(plugin, "maintenance", t.name, f.name(),
                        f.name() + " — the maintenance crew completed repairs on " + template + " in " + t.name + ".");
            }
        }
        if (out.stalledMaterial() != null) {
            String stallMat = out.stalledMaterial();
            // One book entry per stall episode: a fresh contract posting, or a newly-stalling material.
            if (out.contractPosted() || !stallMat.equals(String.valueOf(p.getOrDefault("repair-stall-mat", "")))) {
                p.put("repair-stall-mat", stallMat);
                industryLog(fid, "MAINTENANCE_STALLED", t.name + " — " + template + ": repair stalled — short "
                        + out.stalledShortfall() + "× " + stallMat + " in the town material chest"
                        + (out.contractPosted() ? " (supply contract posted)" : "")
                        + "; " + out.remainingBill().size() + " block(s) still outstanding.");
            }
        }
    }

    /** "OAK_LOG×12, GLASS×3" — a bill/materials map as one log-ready line (deterministic order). */
    private static String billLine(Map<String, Integer> bill) {
        List<String> parts = new ArrayList<>();
        for (var e : new TreeMap<>(bill).entrySet()) parts.add(e.getKey() + "×" + e.getValue());
        return String.join(", ", parts);
    }

    // ------------------------------------------------------------ §56.5 company investment

    /**
     * §56.5(a): a COMPANY funds a town project through the §52
     * escrow flow with its treasury. The contribution lands under
     * a "COMPANY:<uuid>" key, so completion forms a COMPANY
     * position (§52's formPositions) whose rent/dividend payouts
     * and dissolution refunds route back to the company treasury
     * through payPosition / the refund branches. Only the
     * company's CEO (its CompaniesHook owner) can commit its
     * treasury.
     */
    public String investCompany(Player p, CompaniesHook.CompanyInfo company, Town t, String template, double amount) {
        String tpl = template.toUpperCase(Locale.ROOT);
        if (INSTITUTION_TEMPLATES.contains(tpl))
            return tpl + " is an institution — institutions carry no revenue line and take no investment in v1.";
        if (amount <= 0) return "Amount must be positive.";
        if (!companies.available()) return "Companies are not live — company investment is paused.";
        var live = companies.byId(company.id());
        if (live == null) return "That company is gone.";
        if (!p.getUniqueId().equals(live.ceo())) return "Only the leader of " + live.name() + " can commit its treasury.";
        Map<String, Integer> bill = queuedBill(t, tpl);
        if (bill == null && !projectActive(t, tpl))
            return "No queued or active " + tpl + " project in " + t.name + " to fund.";
        if (live.treasury() < amount) return live.name() + "'s treasury cannot cover " + (long) Math.ceil(amount) + ".";
        if (!companies.companyTreasuryWithdraw(live.id(), amount)) return "Payment failed — nothing was escrowed.";
        var escrow = PropertyData.escrowFor(town.propertyEscrows, townKeyOf(t), tpl, t.factionId, true);
        PropertyData.escrowContribute(escrow, PropertyData.companyKey(live.id().toString()), amount);
        save();
        double target = bill == null ? 0 : priceBill(bill);
        return "Escrowed " + (long) Math.ceil(amount) + " from " + live.name() + "'s treasury into " + t.name + "'s " + tpl
                + (target > 0 ? " (funded " + (long) Math.ceil(PropertyData.escrowTotal(escrow)) + " of " + (long) Math.ceil(target) + ")" : "")
                + ". Company investments carry the same town risk as personal ones: dissolution refunds are pro-rata to the company treasury.";
    }

    /** The build-queue bill for one template in one town, or null when the template is not queued there (shared by invest / investCompany). */
    private Map<String, Integer> queuedBill(Town t, String tpl) {
        var tf = factions.byId(UUID.fromString(t.factionId));
        var queue = TownPlanner.buildQueue(towns.townTier(t), tf == null ? "" : tf.governmentId(),
                tf == null ? "" : tf.doctrineId(),
                towns.industriesOfTown(t), BuildEngine.chestTotals(BuildEngine.chestInventoryAt(towns.storeFor(t).getOrDefault("material", ""))),
                towns.citizensOfTown(t).size(), townHoused(t));
        for (var qp : queue) if (qp.template().equals(tpl)) return qp.bill();
        return null;
    }

    /** Whether a project of this template is ACTIVE in this town (shared by invest / investCompany). */
    private boolean projectActive(Town t, String tpl) {
        for (Map<String, Object> pr : town.projects) {
            if (!"ACTIVE".equals(pr.get("state")) || !tpl.equals(String.valueOf(pr.get("template")))) continue;
            String ptid = String.valueOf(pr.getOrDefault("town-id", ""));
            if (ptid.equals(townKeyOf(t)) && t.factionId.equals(String.valueOf(pr.get("faction-id")))) return true;
        }
        return false;
    }

    // ------------------------------------------------------------ §52 player transactions (commands + board share these)

    /** Buy a listed unit. Atomic: payee resolved first, payment failure = no transfer, transfer failure = refund. */
    public String propertyBuy(Player buyer, String unitId) {
        var unit = PropertyData.findUnit(town.propertyUnits, unitId);
        if (unit == null) return "No such unit: " + unitId;
        // §68 (1.5.34, S4): the ruler's residence is never sold — the refusal
        // names why, on both the board and the text door (one manager call).
        if (PropertyData.isReserved(unit)) return "That unit is the ruler's residence — it is never listed, sold or rented.";
        Double price = PropertyData.listedPrice(unit);
        if (price == null) return "That unit is not for sale.";
        String type = String.valueOf(unit.getOrDefault("ownerType", "TOWN"));
        String ownerId = String.valueOf(unit.getOrDefault("ownerId", ""));
        if ("PLAYER".equals(type) && buyer.getUniqueId().toString().equals(ownerId)) return "You already own that unit.";
        var eco = economy();
        if (eco == null) return "No economy is live — property sales are paused.";
        if (eco.getBalance(buyer) < price) return "You cannot afford that unit (" + (long) Math.ceil(price) + ").";
        NpcRecord citizenPayee = null;
        if ("CITIZEN".equals(type)) {
            try { citizenPayee = records.get(UUID.fromString(ownerId)); } catch (IllegalArgumentException ignored) {}
            if (citizenPayee == null) return "The citizen selling that unit is gone — the sale cannot settle.";
        }
        var wr = eco.withdrawPlayer(buyer, price);
        if (wr == null || !wr.transactionSuccess()) return "Payment failed — no transfer made.";
        boolean paid = switch (type) {
            case "TOWN" -> {
                boolean ok = false;
                try { ok = factions.treasuryDeposit(UUID.fromString(String.valueOf(unit.get("factionId"))), price); }
                catch (IllegalArgumentException ignored) {}
                yield ok;
            }
            case "CITIZEN" -> { citizenPayee.setPurseBalance(citizenPayee.purseBalance() + price); yield true; }
            case "PLAYER" -> {
                var res = eco.depositPlayer(Bukkit.getOfflinePlayer(UUID.fromString(ownerId)), price);
                yield res != null && res.transactionSuccess();
            }
            default -> false;
        };
        if (!paid) {
            eco.depositPlayer(buyer, price); // refund — transfer failure means the buyer keeps their money
            return "The sale could not settle — you have been refunded in full.";
        }
        // The previous owner's bed spawn at this unit clears (when they're online to clear it).
        if ("PLAYER".equals(type)) {
            Player seller = Bukkit.getPlayer(UUID.fromString(ownerId));
            Location loc = unitLocation(unit);
            if (seller != null && loc != null && loc.equals(seller.getBedSpawnLocation())) seller.setBedSpawnLocation(null, true);
        }
        unit.put("ownerType", "PLAYER");
        unit.put("ownerId", buyer.getUniqueId().toString());
        unit.remove("listedPrice");
        Location loc = unitLocation(unit);
        if (loc != null) buyer.setBedSpawnLocation(loc, true); // your home is your spawn
        save();
        return "Bought " + unitId + " for " + (long) Math.ceil(price) + ". Your bed spawn is set to your new home.";
    }

    /** List (price > 0) or delist (price ≤ 0) a unit the player owns, at a self-set price. */
    public String propertySetListing(Player seller, String unitId, double price) {
        var unit = PropertyData.findUnit(town.propertyUnits, unitId);
        if (unit == null) return "No such unit: " + unitId;
        if (PropertyData.isReserved(unit)) return "That unit is the ruler's residence — it is never listed, sold or rented.";
        if (!"PLAYER".equals(unit.get("ownerType")) || !seller.getUniqueId().toString().equals(String.valueOf(unit.get("ownerId"))))
            return "You can only list units you own.";
        if (price > 0) unit.put("listedPrice", price); else unit.remove("listedPrice");
        save();
        return price > 0 ? "Listed " + unitId + " at " + (long) Math.ceil(price) + "." : "Delisted " + unitId + ".";
    }

    /**
     * §69 (1.5.34, L4/Q1 settled): flag or unflag a §52 unit as a B&B —
     * the ONE manager call behind the HousingBoard row action and
     * /property bnb (interface parity: same data, same rules, same
     * refusal sentences). Eligibility is LodgingMath's: the unit must
     * be CITIZEN- or PLAYER-owned (never TOWN, never the reserved
     * seat unit), and a citizen B&B's tenant must be its owning
     * citizen. Who may flip the flag: the player owner of a
     * PLAYER unit; for a CITIZEN unit, the leader of the unit's
     * faction (the householder is a citizen — they have no hands to
     * click with; the leader designates on the household's behalf,
     * the designate-family precedent). A B&B takes NO §52 investment:
     * there is no project to escrow into, and none is offered.
     */
    public String propertySetBnb(Player actor, String unitId, boolean on) {
        var unit = PropertyData.findUnit(town.propertyUnits, unitId);
        if (unit == null) return "No such unit: " + unitId;
        if (!on) {
            if (PropertyData.isBnb(unit)) {
                // Unflagging is the owner's stop, judged by the same rights as flagging.
                String err = bnbRightsError(actor, unit);
                if (err != null) return err;
                PropertyData.setBnb(unit, false);
                save();
                return "Unit " + unitId + " no longer runs as a B&B — its spare rooms are its own again.";
            }
            return "Unit " + unitId + " is not running as a B&B.";
        }
        String refusal = com.argutus.npcs.logic.LodgingMath.bnbFlagError(
                String.valueOf(unit.getOrDefault("ownerType", "")),
                String.valueOf(unit.getOrDefault("ownerId", "")),
                String.valueOf(unit.getOrDefault("tenant", "")),
                PropertyData.isReserved(unit));
        if (refusal != null) return refusal;
        String err = bnbRightsError(actor, unit);
        if (err != null) return err;
        PropertyData.setBnb(unit, true);
        save();
        return "Unit " + unitId + " now runs as a B&B — 2 guest rooms, let by its householder at the nightly B&B rate.";
    }

    /** Who may flip a unit's §69 B&B flag (see propertySetBnb). Null = allowed. */
    private String bnbRightsError(Player actor, Map<String, Object> unit) {
        String type = String.valueOf(unit.getOrDefault("ownerType", ""));
        String ownerId = String.valueOf(unit.getOrDefault("ownerId", ""));
        if ("PLAYER".equals(type))
            return actor.getUniqueId().toString().equals(ownerId) ? null
                    : "You can only run a B&B in a unit you own.";
        if ("CITIZEN".equals(type)) {
            var f = factions.factionOf(actor.getUniqueId());
            boolean leaderOfUnitFaction = f != null && f.leader() != null
                    && f.leader().equals(actor.getUniqueId())
                    && f.id().toString().equals(String.valueOf(unit.getOrDefault("factionId", "")));
            return leaderOfUnitFaction ? null
                    : "A citizen's B&B is flagged by their faction leader, on the householder's behalf.";
        }
        return "That unit cannot run as a B&B.";
    }

    /**
     * §53 (1.5.16): set (amount != null) or clear (amount == null)
     * the owner-set rent on a PLAYER-owned unit, under the
     * landlord law of the unit's town government. FREE/CAPPED
     * towns accept the number, clamped to the cap with the clamp
     * explained (naming the government); SOCIALIZED / FORMULA /
     * UNENFORCEABLE towns refuse the number and explain the
     * regime instead. Citizen and town owners never pass through
     * here — citizen landlords ride the policy default, and town
     * units rent to the asset pool at the resolved policy rent.
     */
    public String propertySetRent(Player owner, String unitId, Double amount) {
        var unit = PropertyData.findUnit(town.propertyUnits, unitId);
        if (unit == null) return "No such unit: " + unitId;
        if (!"PLAYER".equals(unit.get("ownerType")) || !owner.getUniqueId().toString().equals(String.valueOf(unit.get("ownerId"))))
            return "You can only set rent on units you own.";
        String gov = governmentOfUnit(unit, new HashMap<>());
        RentPolicyMath.Policy policy = rentPolicyOf(gov);
        String govName = gov.isBlank() ? "this town's government" : gov;
        switch (policy.mode()) {
            case UNENFORCEABLE -> { return "That unit stands under an anarchist regime (" + govName + ") — rent cannot be enforced there. Ownership still trades, but no rent is ever collected."; }
            case SOCIALIZED -> { return "That unit stands under a collective regime (" + govName + ") — rent is socialized: a fixed "
                    + (long) RentPolicyMath.SOCIALIZED_RENT + "/day routes to the town, and owners cannot set rent."; }
            case FORMULA -> { return "That unit stands under a technocracy regime (" + govName + ") — rent follows the formula (appraisal × "
                    + plugin.getConfig().getDouble("director.rent-formula-rate", 0.02) + "), currently "
                    + (long) Math.ceil(effectiveRentOf(unit)) + "/day. Owners cannot set it."; }
            default -> {}
        }
        if (amount == null) {
            unit.remove("rentPerDay");
            save();
            return "Rent on " + unitId + " cleared — the default " + (long) Math.ceil(plugin.getConfig().getDouble("director.rent-per-day", 2))
                    + "/day applies (the " + govName + " cap is " + (long) Math.ceil(policy.cap()) + ").";
        }
        if (amount < 0) return "Rent cannot be negative.";
        double stored = RentPolicyMath.clampForSetting(policy, amount);
        unit.put("rentPerDay", stored);
        save();
        String taxNote = policy.taxPercent() > 0
                ? " The town treasury taxes player rents at " + (long) policy.taxPercent() + "% here." : "";
        if (stored < amount) return "Rent on " + unitId + " set to " + (long) Math.ceil(stored) + "/day — the " + govName
                + " cap is " + (long) Math.ceil(policy.cap()) + "/day, so your ask of " + (long) Math.ceil(amount) + " was clamped." + taxNote;
        return "Rent on " + unitId + " set to " + (long) Math.ceil(stored) + "/day." + taxNote;
    }

    /** §53 GUI parity: the HousingBoard's right-click cycles the owner-set rent through the policy ladder (unset → cap → half cap → 1 → 0 → unset). */
    public String propertyCycleRent(Player owner, String unitId) {
        var unit = PropertyData.findUnit(town.propertyUnits, unitId);
        if (unit == null) return "No such unit: " + unitId;
        if (!"PLAYER".equals(unit.get("ownerType")) || !owner.getUniqueId().toString().equals(String.valueOf(unit.get("ownerId"))))
            return "You can only set rent on units you own.";
        RentPolicyMath.Policy policy = rentPolicyOf(governmentOfUnit(unit, new HashMap<>()));
        if (!RentPolicyMath.ownerSettable(policy)) return propertySetRent(owner, unitId, 0.0); // refuses with the regime explanation
        return propertySetRent(owner, unitId, RentPolicyMath.nextRentStep(PropertyData.ownerRent(unit), policy));
    }

    /** Town buyback of a player unit at appraisal × 0.8 — refused cleanly when the treasury cannot cover it. */
    public String propertyBuyback(Player seller, String unitId) {
        var unit = PropertyData.findUnit(town.propertyUnits, unitId);
        if (unit == null) return "No such unit: " + unitId;
        if (!"PLAYER".equals(unit.get("ownerType")) || !seller.getUniqueId().toString().equals(String.valueOf(unit.get("ownerId"))))
            return "You can only sell back units you own.";
        double price = appraisalOf(unit) * 0.8;
        if (price <= 0) return "That unit has no appraisal — the town cannot price a buyback.";
        UUID fid;
        try { fid = UUID.fromString(String.valueOf(unit.get("factionId"))); } catch (IllegalArgumentException e) { return "That unit's town is gone."; }
        var f = factions.byId(fid);
        if (f == null || f.treasuryBalance() < price) return "The town treasury cannot cover the buyback (" + (long) Math.ceil(price) + ") right now.";
        var eco = economy();
        if (eco == null) return "No economy is live — buybacks are paused.";
        if (!factions.treasuryWithdraw(fid, price)) return "The town treasury cannot cover the buyback right now.";
        var res = eco.depositPlayer(seller, price);
        if (res == null || !res.transactionSuccess()) {
            factions.treasuryDeposit(fid, price);
            return "Payment failed — the buyback was rolled back.";
        }
        Location loc = unitLocation(unit);
        if (loc != null && loc.equals(seller.getBedSpawnLocation())) seller.setBedSpawnLocation(null, true);
        unit.put("ownerType", "TOWN");
        unit.put("ownerId", "");
        unit.remove("listedPrice"); // the daily pass re-lists it at appraisal
        save();
        return "Sold " + unitId + " back to the town for " + (long) Math.ceil(price) + ".";
    }

    /**
     * Escrow a development contribution into a town's queued (or
     * active) project. Money leaves the player into the persisted
     * escrow — it is spent on that project's material contracts
     * before any treasury money, and it is the player's position
     * principal when the project completes.
     */
    public String invest(Player p, Town t, String template, double amount) {
        String tpl = template.toUpperCase(Locale.ROOT);
        if (INSTITUTION_TEMPLATES.contains(tpl))
            return tpl + " is an institution — institutions carry no revenue line and take no investment in v1.";
        if (amount <= 0) return "Amount must be positive.";
        Map<String, Integer> bill = queuedBill(t, tpl);
        if (bill == null && !projectActive(t, tpl)) return "No queued or active " + tpl + " project in " + t.name + " to fund.";
        var eco = economy();
        if (eco == null) return "No economy is live — investment is paused.";
        if (eco.getBalance(p) < amount) return "You cannot afford " + (long) Math.ceil(amount) + ".";
        var wr = eco.withdrawPlayer(p, amount);
        if (wr == null || !wr.transactionSuccess()) return "Payment failed — nothing was escrowed.";
        var escrow = PropertyData.escrowFor(town.propertyEscrows, t.capital ? "" : t.id, tpl, t.factionId, true);
        PropertyData.escrowContribute(escrow, p.getUniqueId().toString(), amount);
        save();
        double target = bill == null ? 0 : priceBill(bill);
        return "Escrowed " + (long) Math.ceil(amount) + " into " + t.name + "'s " + tpl
                + (target > 0 ? " (funded " + (long) Math.ceil(PropertyData.escrowTotal(escrow)) + " of " + (long) Math.ceil(target) + ")" : "")
                + ". Investments carry town risk: if the town falls or dissolves, escrow refunds are pro-rata and position principal is only as safe as the town treasury.";
    }

    /** (4) Jobs: residents take the missing industry posts (farmer first when food is short; Warband keeps guards). */
    private void directorAssignJobs(FactionsHook.FactionInfo f, GrowthLoopMath.Dashboard dash, boolean warband) {
        List<NpcRecord> citizens = citizensOf(f.id());
        Set<String> have = industriesOfFaction(f.id());
        List<String> want = new ArrayList<>();
        if (dash.foodDays() < plugin.getConfig().getInt("director.food-reserve-days", 5)) { want.add("farmer"); want.add("fisher"); }
        // §62 (1.5.20): a faction with building to do and no builder can never
        // advance a project — live stepping and the §37 away-work pass both run
        // through BUILDER hands, and no Director path ever created one, so a
        // founding faction without a born builder stalled with its first house
        // ACTIVE forever (its only fixes were a player hiring/releasing a
        // builder, or standing at the site). While a project stands active or
        // housing is short, the Director keeps a builder on the roster — behind
        // food security, ahead of the general industries.
        boolean hasBuilder = citizens.stream().anyMatch(r -> r.role() == NpcRole.BUILDER
                && r.state() == NpcState.ACTIVE && !isChild(r));
        if (!hasBuilder && (build.activeProject(f.id()) != null || dash.freeBeds() <= 0)) want.add("builder");
        for (String ind : INDUSTRIES) if (!have.contains(ind)) want.add(ind);
        // §40: a farm without a baker grows wheat nobody eats — once the faction
        // runs a farmer and has no baker, the bakery is wanted (staffed by the
        // same RESIDENT re-role discipline as every other industry below).
        if (have.contains("farmer") && !have.contains("bakery")) want.add("bakery");
        if (warband) want.add(0, "hunter"); // Warband guard-post flavor: hunters hold the posts (raids stay within war law — no offensive war vs players, ever)
        for (NpcRecord r : citizens) {
            if (want.isEmpty()) return;
            if (isChild(r) || isElder(r) || r.role() != NpcRole.RESIDENT || r.state() != NpcState.ACTIVE) continue;
            // §44 (1.5.9): job assignment is decided per citizen BY THEIR TOWN — a citizen of an
            // AI-OFF town is never re-roled by the Director (and consumes no want doing it).
            if (!towns.citizenTownAiEnabled(r)) continue;
            String ind = want.remove(0);
            setRoleInternal(r, "builder".equals(ind) ? NpcRole.BUILDER : roleOfIndustry(ind));
        }
    }

    /**
     * Queue the Director's expansion target for leader approval —
     * the standing path for non-VICEROY mandates, and the VICEROY
     * fallback when an outright purchase is refused on budget or
     * reserve-floor grounds (the expansion is not lost; the
     * leader's signature can still buy it).
     */
    private void queueClaimForApproval(NpcFactionStore.DirectorEntry entry, FactionsHook.FactionInfo f, boolean capitalAi) {
        Location loc = capitalAi ? factions.nextExpansionLocation(f.id(),
                f.hasHome() ? Bukkit.getWorld(f.homeWorld()) : (Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0))) : null;
        if (loc != null && entry.claimQueue.size() < 5) {
            String q = loc.getWorld().getName() + "," + loc.getBlockX() + "," + loc.getBlockZ() + "," + town.dayIndex;
            if (entry.claimQueue.stream().noneMatch(s -> s.startsWith(loc.getWorld().getName() + "," + loc.getBlockX() + "," + loc.getBlockZ()))) {
                entry.claimQueue.add(q);
                NpcFactionStore.logActivity(entry, town.dayIndex, "QUEUE_CLAIM", 0,
                        "Claim queued for leader approval at " + loc.getBlockX() + "," + loc.getBlockZ() + " (leader approval buys it)", "QUEUE", q);
            }
        }
    }

    /**
     * §54 (1.5.16) VICEROY OUTRIGHT PURCHASE — Tyler's ruling
     * (2026-11-29 12:12: "Make VICEROY buy claims outright")
     * reverses the QUEUE_CLAIM step's standing "NEVER a purchase"
     * law for the VICEROY mandate ONLY. The Director buys the
     * SAME target the queue would have proposed
     * (nextExpansionLocation — no second expansion strategy)
     * through the claimForFaction rails, under every hand-claim
     * gate in order: ClaimVeto (read first, through the hook) →
     * ownership → claim cap (the last two inside claimForFaction's
     * gate, the cap being Factions' own claimLimit). The price is
     * Factions' TIERED claim cost read live from Factions' config
     * via the hook — never a second price table — and the spend
     * obeys §50's mandate gating exactly (directorCanSpend's
     * budget caps + the reserve floor binding the slice, via
     * ClaimPurchaseMath.canAfford). Refusals land in the book as
     * PAUSED with the reason, like every other Director refusal;
     * budget/floor refusals additionally fall back to the approval
     * queue, while veto and claim-gate refusals do not queue (a
     * later pass re-offers the target once the veto window lapses).
     */
    private void directorViceroyBuyClaim(NpcFactionStore.DirectorEntry entry, FactionsHook.FactionInfo f,
                                         GrowthLoopMath.Dashboard dash) {
        World world = f.hasHome() ? Bukkit.getWorld(f.homeWorld()) : (Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0));
        if (world == null) return;
        Location loc = factions.nextExpansionLocation(f.id(), world);
        if (loc == null) return;
        // 1.5.36 seam (b) — Director claim-first (§U1 §10): judge the faction's shared
        // state fresh and claim this act in the shared record BEFORE any claim action.
        // Seam absent/down = the Director does not claim (refuse-don't-guess).
        var claimGate = com.argutus.npcs.logic.DirectorClaimGate.judge(factions.directorJudge(), f.id(),
                "claim:" + loc.getWorld().getName() + ":" + (loc.getBlockX() >> 4) + ":" + (loc.getBlockZ() >> 4),
                String.valueOf(town.dayIndex));
        if (claimGate != com.argutus.npcs.logic.DirectorClaimGate.Verdict.PROCEED) {
            NpcFactionStore.logActivity(entry, town.dayIndex, "PAUSED", 0,
                    "VICEROY claim purchase skipped — the Director claim-first gate refused (" + claimGate
                            + "): the faction's shared state could not be judged fresh, so the Director does not claim on a guess", "-", "-");
            return;
        }
        double cost = factions.claimCostFor(f.id());
        if (cost < 0) {
            NpcFactionStore.logActivity(entry, town.dayIndex, "PAUSED", 0,
                    "VICEROY claim purchase skipped — the tiered claim cost could not be read from ArgutusFactions", "-", "-");
            return;
        }
        if (factions.claimVetoed(f.id(), f.leader(), loc)) {
            NpcFactionStore.logActivity(entry, town.dayIndex, "PAUSED", 0,
                    "VICEROY claim purchase at " + loc.getBlockX() + "," + loc.getBlockZ()
                            + " refused by a charter first-refusal veto (ClaimVeto gate)", "-", "-");
            return;
        }
        if (!ClaimPurchaseMath.canAfford(cost, entry.spentToday, entry.actionCap, entry.dailyBudgetCap,
                dash.treasury(), dash.reserveFloor())) {
            NpcFactionStore.logActivity(entry, town.dayIndex, "PAUSED", 0,
                    "VICEROY claim purchase of " + (long) cost + " " + ClaimPurchaseMath.refusalReason(cost, entry.spentToday,
                            entry.actionCap, entry.dailyBudgetCap, dash.treasury(), dash.reserveFloor())
                            + " — queued for leader approval instead", "-", "-");
            queueClaimForApproval(entry, f, true);
            return;
        }
        if (cost > 0 && !factions.treasuryWithdraw(f.id(), cost)) {
            NpcFactionStore.logActivity(entry, town.dayIndex, "PAUSED", 0,
                    "VICEROY claim purchase of " + (long) cost + " refused — the treasury could not pay", "-", "-");
            return;
        }
        int cap = factions.claimLimitOf(f.id());
        var res = factions.claimForFaction(f.id(), loc, cap < 0 ? Integer.MAX_VALUE : cap);
        if (res != FactionsHook.ClaimResult.CLAIMED) {
            if (cost > 0) factions.treasuryDeposit(f.id(), cost);
            NpcFactionStore.logActivity(entry, town.dayIndex, "PAUSED", 0,
                    "VICEROY claim purchase at " + loc.getBlockX() + "," + loc.getBlockZ()
                            + " refused at the claim gate: " + res + " (cost refunded)", "-", "-");
            return;
        }
        entry.spentToday += cost;
        var now = factions.byId(f.id());
        int claims = now != null ? now.claimCount() : dash.claims() + 1;
        NpcFactionStore.logActivity(entry, town.dayIndex, "CLAIM_PURCHASED", cost,
                "VICEROY outright claim purchase at " + loc.getBlockX() + "," + loc.getBlockZ() + " in " + loc.getWorld().getName()
                        + " — tiered cost " + (long) cost + ", claims now " + claims, "-", "-");
    }

    /** (5) NPC territory: one claim at the nearest unclaimed chunk (§43 — enclaves allowed), cost + reserve floor held, cap enforced. Returns true on a claim. */
    private boolean directorBuyClaim(FactionsHook.FactionInfo f, GrowthLoopMath.Dashboard dash, double claimCost) {
        World world = f.hasHome() ? Bukkit.getWorld(f.homeWorld()) : (Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0));
        if (world == null) return false;
        Location loc = factions.nextExpansionLocation(f.id(), world);
        if (loc == null) return false;
        // 1.5.36 seam (b) — Director claim-first (§U1 §10): judge fresh + claim the act
        // in the shared record first; seam absent/down = no claim (refuse-don't-guess).
        var claimGate = com.argutus.npcs.logic.DirectorClaimGate.judge(factions.directorJudge(), f.id(),
                "claim:" + loc.getWorld().getName() + ":" + (loc.getBlockX() >> 4) + ":" + (loc.getBlockZ() >> 4),
                String.valueOf(town.dayIndex));
        if (claimGate != com.argutus.npcs.logic.DirectorClaimGate.Verdict.PROCEED) return false;
        if (claimCost > 0 && !factions.treasuryWithdraw(f.id(), claimCost)) return false;
        var res = factions.claimForFaction(f.id(), loc, dash.claimCap());
        if (res != FactionsHook.ClaimResult.CLAIMED) {
            if (claimCost > 0) factions.treasuryDeposit(f.id(), claimCost);
            return false;
        }
        return true;
    }

    /**
     * §25.7 amendment (Tyler ruling 2026-11-28): AUTO-PLOT survey,
     * RELAXED by §47 (Tyler orders 2026-11-29 08:06 EST: "Have it
     * find one even if it has trees, outside my wall" / "Have the
     * director claim if need be"). When a VICEROY player faction
     * with the leader's autoplot opt-in has no designated plot:
     *
     *   PHASE A — survey candidate origins derived from ALL of the
     *   faction's owned claims in the HQ world (the pre-§47 survey
     *   only walked a 66-block square around HQ, so claims beyond
     *   it — including ground outside the leader's wall — were
     *   never seen). Candidates are judged on GROUND facts
     *   (SiteSurvey.samplePlot: canopy excluded), so trees pass —
     *   SitePrep (§35) fells them at project start. Only plots in
     *   already-generated chunks are sampled (the §42 discipline);
     *   ungenerated ones defer to a later pass.
     *   PHASE B — CLAIM-FOR-PLOT FALLBACK: if no in-claim plot
     *   passes, survey unclaimed land around HQ with the §42
     *   machinery (spiral + shared generation budget) and claim
     *   the winning plot's footprint through the existing claim
     *   rails, under PlotClaimMath's pre-flight plan (mandate
     *   table + atomic cap checks). This is a scoped exception to
     *   the §25.7 "auto-plot never claims" law, carved by Tyler's
     *   2026-11-29 order for build plots only.
     *
     * On success the designation is stored like a hand-marked plot
     * and logged with the previous designation as the undo ref.
     */
    private Location ensureDirectorPlot(FactionsHook.FactionInfo f, NpcFactionStore.DirectorEntry entry,
                                          FactionDirectorMath.Mandate effectiveMandate) {
        Map<String, String> store = town.storeFor(factionKey(f.id()));
        Location existing = BuildEngine.parseLoc(store.getOrDefault("plot", ""));
        if (existing != null) return existing;
        if (!FactionDirectorMath.autoPlotAllowed(effectiveMandate, entry.autoPlot, 0,
                entry.spentToday, entry.actionCap, entry.dailyBudgetCap)) return null;
        if (!f.hasHome()) return null;
        World world = Bukkit.getWorld(f.homeWorld());
        if (world == null) return null;
        int hqX = (int) f.homeX(), hqZ = (int) f.homeZ();
        int terraformCap = siteSurvey.terraformCap();

        // PHASE A — the in-claim survey over the full claim set.
        var inClaim = surveyInClaimPlot(f, world, hqX, hqZ, terraformCap);
        if (inClaim.candidate() != null) {
            var chosen = inClaim.candidate();
            Location plot = new Location(world, chosen.x(), inClaim.groundY(), chosen.z());
            String prev = store.getOrDefault("plot", "");
            store.put("plot", BuildEngine.locRef(plot));
            NpcFactionStore.logActivity(entry, town.dayIndex, "AUTO_PLOT", 0,
                    "Auto-selected build plot at " + chosen.x() + "," + chosen.z() + " inside owned claims (relaxed ground survey"
                            + (chosen.vegetated() ? "; trees on the plot will be felled by site prep" : "")
                            + "; no new land claimed)",
                    "PLOT", prev == null || prev.isBlank() ? "-" : prev);
            return plot;
        }

        // PHASE B — claim-for-plot fallback ("claim if need be").
        String fallbackNote;
        if (plugin.getConfig().getBoolean("director.autoplot-claim-fallback", true)) {
            var fb = claimFallbackPlot(f, entry, effectiveMandate, world, hqX, hqZ, terraformCap, store);
            if (fb.plot() != null) return fb.plot();
            fallbackNote = fb.note();
        } else fallbackNote = "claim fallback disabled by config (director.autoplot-claim-fallback)";
        NpcFactionStore.logActivity(entry, town.dayIndex, "PAUSED", 0,
                "Auto-plot: no plot inside owned claims passed the relaxed checks (" + inClaim.summary() + "); " + fallbackNote,
                "-", "-");
        return null;
    }

    /** Phase A result: the winning candidate (null when none passed) + survey counts for the brake line. */
    private record InClaimResult(com.argutus.npcs.logic.AutoPlotMath.Candidate candidate, int groundY,
                                 int evaluated, int deferred, Map<String, Integer> tally) {
        String summary() {
            String top = "-";
            int topN = 0;
            for (var e : tally.entrySet()) if (e.getValue() > topN) { topN = e.getValue(); top = e.getKey(); }
            return "evaluated " + evaluated + ", skipped " + deferred + " in ungenerated chunks"
                    + (tally.isEmpty() ? "" : ", top brake " + top + " ×" + topN);
        }
    }

    /**
     * PHASE A (§47): candidate origins from EVERY owned claim chunk
     * in the world (origins at chunk offsets 0 and 5, so footprints
     * may straddle into a neighbouring owned chunk — the 9-point
     * ownership sample decides), nearest-to-HQ first (the sort key
     * is exactly AutoPlotMath.selectNearest's ordering, so the
     * first passing candidate IS the nearest valid one), bounded by
     * director.autoplot-max-candidates.
     */
    private InClaimResult surveyInClaimPlot(FactionsHook.FactionInfo f, World world, int hqX, int hqZ, int terraformCap) {
        List<int[]> origins = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String key : factions.claimKeys(f.id())) {
            String[] p = key.split(":");
            if (p.length != 3 || !p[0].equals(world.getName())) continue;
            int cx, cz;
            try { cx = Integer.parseInt(p[1]); cz = Integer.parseInt(p[2]); }
            catch (NumberFormatException ignored) { continue; }
            for (int o : new int[]{0, 5}) for (int o2 : new int[]{0, 5}) {
                int ox = cx * 16 + o, oz = cz * 16 + o2;
                if (seen.add(ox + "," + oz)) origins.add(new int[]{ox, oz});
            }
        }
        origins.sort((a, b) -> {
            long da = ((long) a[0] - hqX) * ((long) a[0] - hqX) + ((long) a[1] - hqZ) * ((long) a[1] - hqZ);
            long db = ((long) b[0] - hqX) * ((long) b[0] - hqX) + ((long) b[1] - hqZ) * ((long) b[1] - hqZ);
            if (da != db) return Long.compare(da, db);
            if (a[0] != b[0]) return Integer.compare(a[0], b[0]);
            return Integer.compare(a[1], b[1]);
        });
        int maxCandidates = Math.max(1, plugin.getConfig().getInt("director.autoplot-max-candidates", 600));
        int evaluated = 0, deferred = 0;
        Map<String, Integer> tally = new HashMap<>();
        for (int[] o : origins) {
            if (evaluated + deferred >= maxCandidates) break;
            int ox = o[0], oz = o[1];
            boolean generated = true;
            for (int[] ch : com.argutus.npcs.logic.PlotClaimMath.footprintChunks(ox, oz))
                if (!chunkGeneratedSafe(world, ch[0], ch[1])) { generated = false; break; }
            if (!generated) { deferred++; continue; }
            evaluated++;
            // Ownership: the footprint's 9 sample points must ALL be the faction's (a plot sits inside owned claims).
            int[][] pts = {{ox, oz}, {ox + 10, oz}, {ox, oz + 10}, {ox + 10, oz + 10}, {ox + 5, oz + 5},
                    {ox + 5, oz}, {ox + 5, oz + 10}, {ox, oz + 5}, {ox + 10, oz + 5}};
            boolean inClaim = true;
            for (int[] pt : pts) {
                var owner = factions.claimOwnerAt(new Location(world, pt[0], 0, pt[1]));
                if (owner == null || !owner.id().equals(f.id())) { inClaim = false; break; }
            }
            if (!inClaim) { tally.merge("OUTSIDE_OWNED_CLAIMS", 1, Integer::sum); continue; }
            com.argutus.npcs.build.SiteSurvey.PlotSample s;
            try { s = siteSurvey.samplePlot(world, ox, oz); }
            catch (RuntimeException e) { tally.merge("SAMPLE_FAILED", 1, Integer::sum); continue; }
            var c = new com.argutus.npcs.logic.AutoPlotMath.Candidate(ox, oz, true, false,
                    s.liquidPresent(), s.occupied(), s.treesPresent(),
                    s.groundSamples() == 0 ? 0 : s.groundMaxY() - s.groundMinY(), overlapsProject(f, ox, oz));
            String reason = com.argutus.npcs.logic.AutoPlotMath.rejectionReason(c, terraformCap);
            if (reason == null) return new InClaimResult(c, siteSurvey.groundY(world, ox, oz), evaluated, deferred, tally);
            tally.merge(reason, 1, Integer::sum);
        }
        return new InClaimResult(null, 0, evaluated, deferred, tally);
    }

    /** Phase B result: the designated plot (null when the fallback could not land one) + the brake/outcome note. */
    private record FallbackResult(Location plot, String note) {}

    /**
     * PHASE B (§47): CLAIM-FOR-PLOT. Survey unclaimed land around
     * HQ with the §42 machinery — SiteSurveyMath's spiral over plot
     * centers (step/radius from the seeding config), generated-first
     * ordering, the shared per-day chunk-generation budget — judge
     * each footprint with the relaxed fallback judge, and for the
     * first winner run PlotClaimMath's pre-flight plan:
     *   BUY   — buy each unowned footprint chunk through the
     *           existing rails (treasuryWithdraw → claimForFaction
     *           → refund on refusal, the directorBuyClaim pattern),
     *           charging the shared daily ledger per chunk; then
     *           designate. A mid-sequence failure stops the
     *           sequence: chunks already bought stay the faction's
     *           (ordinary claims, not a partial plot), the plot is
     *           NOT designated, and the fallback retries next pass.
     *   QUEUE — (ADVISOR discipline) queue one QUEUE_CLAIM proposal
     *           per unowned chunk and spend nothing.
     *   BLOCKED — a cap refused the whole footprint in pre-flight;
     *           nothing is claimed.
     */
    private FallbackResult claimFallbackPlot(FactionsHook.FactionInfo f, NpcFactionStore.DirectorEntry entry,
                                             FactionDirectorMath.Mandate effectiveMandate, World world,
                                             int hqX, int hqZ, int terraformCap, Map<String, String> store) {
        Set<String> foreign = siteSurvey.foreignClaimChunks(world.getName(), f.id());
        var budget = surveyBudget();
        int step = siteSurvey.stepBlocks();
        long total = com.argutus.npcs.logic.SiteSurveyMath.cellsWithin(siteSurvey.maxRadius(), step);
        int window = (int) Math.min(total, siteSurvey.candidatesPerCycle());
        boolean[] gen = new boolean[window];
        for (int i = 0; i < window; i++) {
            int[] off = com.argutus.npcs.logic.SiteSurveyMath.spiralOffset(i);
            gen[i] = chunkGeneratedSafe(world, (hqX + off[0] * step) >> 4, (hqZ + off[1] * step) >> 4);
        }
        int evaluated = 0, deferred = 0;
        for (int idx : com.argutus.npcs.logic.SiteSurveyMath.evaluationOrder(gen)) {
            int[] off = com.argutus.npcs.logic.SiteSurveyMath.spiralOffset(idx);
            int cx = hqX + off[0] * step, cz = hqZ + off[1] * step;
            int ox = cx - 5, oz = cz - 5;   // the 11×11 footprint centered on the surveyed site
            if (siteSurvey.insideSpawnProtection(world, cx, cz)) continue;
            List<int[]> chunks = com.argutus.npcs.logic.PlotClaimMath.footprintChunks(ox, oz);
            boolean foreignTouch = false;
            for (int[] ch : chunks) if (foreign.contains(ch[0] + "," + ch[1])) { foreignTouch = true; break; }
            if (foreignTouch || overlapsProject(f, ox, oz)) continue;
            if (!siteSurvey.ensurePlotChunks(world, cx, cz, budget)) { deferred++; continue; }
            com.argutus.npcs.build.SiteSurvey.PlotSample s;
            try { s = siteSurvey.samplePlot(world, ox, oz); }
            catch (RuntimeException e) { continue; }   // one bad candidate never kills the survey (§42 discipline)
            evaluated++;
            // Authoritative per-chunk ownership: foreign-owned anywhere in the footprint refuses the site.
            List<int[]> unowned = new ArrayList<>();
            boolean foreignOwned = false;
            for (int[] ch : chunks) {
                var owner = factions.claimOwnerAt(new Location(world, ch[0] * 16 + 8, 0, ch[1] * 16 + 8));
                if (owner == null) unowned.add(ch);
                else if (!owner.id().equals(f.id())) { foreignOwned = true; break; }
            }
            if (foreignOwned) continue;
            var c = new com.argutus.npcs.logic.AutoPlotMath.Candidate(ox, oz, false, false,
                    s.liquidPresent(), s.occupied(), s.treesPresent(),
                    s.groundSamples() == 0 ? 0 : s.groundMaxY() - s.groundMinY(), false);
            if (com.argutus.npcs.logic.AutoPlotMath.fallbackRejectionReason(c, terraformCap) != null) continue;

            // A winner. Pre-flight the claim buy — atomic on the caps (PlotClaimMath).
            double claimCost = plugin.getConfig().getDouble("npc-faction.claim-cost", 50);
            int claimCap = factions.claimLimitOf(f.id());
            var plan = com.argutus.npcs.logic.PlotClaimMath.plan(effectiveMandate, unowned.size(), claimCost,
                    entry.spentToday, entry.actionCap, entry.dailyBudgetCap,
                    factions.claimKeys(f.id()).size(), claimCap);
            switch (plan.mode()) {
                case BLOCKED -> {
                    return new FallbackResult(null, "claim fallback found a plot at " + ox + "," + oz
                            + " but the claim buy is blocked in pre-flight: " + plan.brake()
                            + " (footprint needs " + plan.chunksToBuy() + " chunk(s), cost " + (long) plan.totalCost()
                            + ") — nothing claimed, nothing forced");
                }
                case QUEUE -> {
                    int queued = queuePlotClaims(entry, world, unowned);
                    return new FallbackResult(null, "claim fallback queued " + queued
                            + " claim proposal(s) for a build plot at " + ox + "," + oz
                            + " — ADVISOR proposes and never spends; the plot designates once the land is owned");
                }
                case BUY -> {
                    int capArg = claimCap < 0 ? Integer.MAX_VALUE : claimCap;
                    double spent = 0;
                    int bought = 0;
                    String fail = null;
                    for (int[] ch : unowned) {
                        int bx = ch[0] * 16 + 8, bz = ch[1] * 16 + 8;
                        Location cl = new Location(world, bx, world.getHighestBlockYAt(bx, bz) + 1, bz);
                        if (claimCost > 0 && !factions.treasuryWithdraw(f.id(), claimCost)) { fail = "the treasury cannot cover the claim cost"; break; }
                        var res = factions.claimForFaction(f.id(), cl, capArg);
                        if (res != FactionsHook.ClaimResult.CLAIMED && res != FactionsHook.ClaimResult.ALREADY_OWNED) {
                            if (claimCost > 0) factions.treasuryDeposit(f.id(), claimCost);
                            fail = "the claim was refused at chunk " + ch[0] + "," + ch[1] + " (" + res + ")";
                            break;
                        }
                        if (res == FactionsHook.ClaimResult.CLAIMED) { entry.spentToday += claimCost; spent += claimCost; bought++; }
                    }
                    if (fail != null) return new FallbackResult(null, "claim fallback found a plot at " + ox + "," + oz
                            + " but stopped mid-claim: " + fail + " (" + bought
                            + " chunk(s) already claimed stay the faction's; the plot was NOT designated — it retries next pass)");
                    Location plot = new Location(world, ox, siteSurvey.groundY(world, ox, oz), oz);
                    String prev = store.getOrDefault("plot", "");
                    store.put("plot", BuildEngine.locRef(plot));
                    NpcFactionStore.logActivity(entry, town.dayIndex, "AUTO_PLOT", spent,
                            "Claimed " + bought + " chunk(s) (cost " + (long) spent + ") to found a build plot at " + ox + "," + oz
                                    + " — no plot inside owned claims passed; plot designated on the new land"
                                    + (s.treesPresent() ? "; trees on the plot will be felled by site prep" : ""),
                            "PLOT", prev == null || prev.isBlank() ? "-" : prev);
                    return new FallbackResult(plot, "");
                }
            }
        }
        return new FallbackResult(null, "claim fallback found no suitable unclaimed plot within survey reach (evaluated "
                + evaluated + ", deferred " + deferred + " on the chunk-generation budget)");
    }

    /** Queue one QUEUE_CLAIM proposal per chunk (the approveclaim format), deduped, under the queue's size cap. */
    private int queuePlotClaims(NpcFactionStore.DirectorEntry entry, World world, List<int[]> unowned) {
        int queued = 0;
        String firstRef = null;
        for (int[] ch : unowned) {
            if (entry.claimQueue.size() >= 5) break;
            String prefix = world.getName() + "," + (ch[0] * 16 + 8) + "," + (ch[1] * 16 + 8);
            if (entry.claimQueue.stream().anyMatch(q -> q.startsWith(prefix))) continue;
            String q = prefix + "," + town.dayIndex;
            entry.claimQueue.add(q);
            if (firstRef == null) firstRef = q;
            queued++;
        }
        if (queued > 0) NpcFactionStore.logActivity(entry, town.dayIndex, "QUEUE_CLAIM", 0,
                "Claim queued for leader approval: " + queued + " chunk(s) for a build plot (no plot inside owned claims; §47 fallback — ADVISOR proposes, never spends)",
                "QUEUE", firstRef == null ? "-" : firstRef);
        return queued;
    }

    /** True when an ACTIVE project of this faction overlaps the 11×11 footprint at (ox, oz). */
    private boolean overlapsProject(FactionsHook.FactionInfo f, int ox, int oz) {
        for (Map<String, Object> proj : town.projects) {
            if (!f.id().toString().equals(String.valueOf(proj.get("faction-id")))) continue;
            if ("CANCELLED".equals(proj.get("state")) || "COMPLETE".equals(proj.get("state"))) continue;
            Location o = BuildEngine.parseLoc(String.valueOf(proj.get("origin")));
            if (o != null && Math.abs(o.getBlockX() - ox) < 11 && Math.abs(o.getBlockZ() - oz) < 11) return true;
        }
        return false;
    }

    /** Chunk-generated check that treats the hybrid region accessor's throw as "not generated" (the §42 caution). */
    private boolean chunkGeneratedSafe(World world, int cx, int cz) {
        try { return world.isChunkGenerated(cx, cz); }
        catch (RuntimeException e) { return false; }
    }

    /**
     * §25.7 amendment extension (Tyler ruling 2026-11-28 15:13 EST):
     * AUTO-CHEST. When a VICEROY player faction with the leader's
     * autochest opt-in has an undesignated food and/or material store,
     * survey EXISTING chests inside the faction's ALREADY-OWNED claims
     * near HQ and let AutoChestMath pick the nearest eligible one for
     * the missing slot(s) — one chest may fill both slots (the
     * NPC-faction seed precedent). NEVER overrides an existing
     * designation; NEVER places a chest block (designating existing
     * chests only — placing blocks in a player base is outside the
     * ruling); NEVER reaches outside owned claims. Only loaded chunks
     * are surveyed (the Youer region accessor throws on unloaded
     * regions, the Phase 9 seed caution), and a bad chunk never kills
     * the survey. On success the designation is stored like a
     * hand-marked store and logged with the previous designations as
     * the undo ref.
     */
    private void ensureDirectorChests(FactionsHook.FactionInfo f, NpcFactionStore.DirectorEntry entry,
                                      FactionDirectorMath.Mandate effectiveMandate) {
        Map<String, String> store = town.storeFor(factionKey(f.id()));
        String prevFood = store.getOrDefault("food", "");
        String prevMaterial = store.getOrDefault("material", "");
        if (com.argutus.npcs.logic.AutoChestMath.missingSlots(prevFood, prevMaterial).isEmpty()) return;
        if (!FactionDirectorMath.autoChestAllowed(effectiveMandate, entry.autoChest, 0,
                entry.spentToday, entry.actionCap, entry.dailyBudgetCap)) return;
        if (!f.hasHome()) return;
        World world = Bukkit.getWorld(f.homeWorld());
        if (world == null) return;
        int hqX = (int) f.homeX(), hqZ = (int) f.homeZ();
        int radius = Math.max(16, plugin.getConfig().getInt("director.autochest-search-radius-blocks", 66));
        List<com.argutus.npcs.logic.AutoChestMath.Candidate> candidates = new ArrayList<>();
        Map<String, Location> byKey = new HashMap<>();
        int minCx = (hqX - radius) >> 4, maxCx = (hqX + radius) >> 4;
        int minCz = (hqZ - radius) >> 4, maxCz = (hqZ + radius) >> 4;
        long radiusSq = (long) radius * radius;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                try {
                    if (!world.isChunkLoaded(cx, cz)) continue;
                    for (var state : world.getChunkAt(cx, cz).getTileEntities()) {
                        if (!(state instanceof Chest)) continue;
                        Location loc = state.getLocation();
                        long dx = (long) loc.getBlockX() - hqX, dz = (long) loc.getBlockZ() - hqZ;
                        if (dx * dx + dz * dz > radiusSq) continue;
                        var owner = factions.claimOwnerAt(loc);
                        boolean inClaim = owner != null && owner.id().equals(f.id());
                        candidates.add(new com.argutus.npcs.logic.AutoChestMath.Candidate(
                                loc.getBlockX(), loc.getBlockY(), loc.getBlockZ(), inClaim, true));
                        byKey.put(loc.getBlockX() + "," + loc.getBlockY() + "," + loc.getBlockZ(), loc);
                    }
                } catch (RuntimeException ignored) { /* one bad chunk never kills the survey */ }
            }
        }
        var chosen = com.argutus.npcs.logic.AutoChestMath.selectNearest(candidates, hqX, hqZ);
        var fills = com.argutus.npcs.logic.AutoChestMath.planFills(prevFood, prevMaterial, chosen);
        if (fills.isEmpty()) {
            NpcFactionStore.logActivity(entry, town.dayIndex, "PAUSED", 0,
                    "Auto-chest: no existing chest inside owned claims within " + radius + " blocks of HQ — nothing placed, nothing forced", "-", "-");
            return;
        }
        Location chest = byKey.get(chosen.x() + "," + chosen.y() + "," + chosen.z());
        String ref = BuildEngine.locRef(chest);
        for (String slot : fills) store.put(slot, ref);
        String undoRef = (prevFood == null || prevFood.isBlank() ? "-" : prevFood) + ","
                + (prevMaterial == null || prevMaterial.isBlank() ? "-" : prevMaterial);
        NpcFactionStore.logActivity(entry, town.dayIndex, "AUTO_CHEST", 0,
                "Auto-designated existing chest at " + chosen.x() + "," + chosen.y() + "," + chosen.z()
                        + " as " + String.join(" + ", fills) + " store (existing chests only; nothing placed, no designation overridden)",
                "CHEST", undoRef);
    }

    /** (6) Institutions: leader-approved plan first (player VICEROY), else auto-plan (amendment), else the TownPlanner auto-start. */
    private void directorInstitutions(FactionsHook.FactionInfo f, NpcFactionStore.DirectorEntry entry,
                                      NpcFactionStore.FactionEntry npcEntry, boolean npc) {
        // Effective mandate with the government cap applied (Anarchist clamps at STEWARD → auto actions impossible there).
        FactionDirectorMath.Mandate effective = null;
        if (entry != null) {
            effective = entry.mandate.ordinal() > FactionDirectorMath.mandateCap(f.governmentId()).ordinal()
                    ? FactionDirectorMath.mandateCap(f.governmentId()) : entry.mandate;
            // AUTO-CHEST (§25.7 amendment extension): designate existing store chests before project work needs them.
            ensureDirectorChests(f, entry, effective);
        }
        if (entry != null && build.activeProject(f.id()) == null) {
            Map<String, String> store = town.storeFor(factionKey(f.id()));
            if (!entry.approvedPlan.isEmpty()) {
                Location plot = BuildEngine.parseLoc(store.getOrDefault("plot", ""));
                if (plot == null) plot = ensureDirectorPlot(f, entry, effective);
                if (plot == null) {
                    if (!entry.autoPlot) NpcFactionStore.logActivity(entry, town.dayIndex, "PAUSED", 0,
                            "Approved plan waits: no build plot designated (any officer may mark one — a management act, not construction)", "-", "-");
                    return;
                }
                for (String template : entry.approvedPlan) {
                    if (build.completedCount(f.id(), template) > 0) continue;
                    var proj = build.startProject(f, template, plot, store.getOrDefault("cancelMode", "stay"));
                    if (proj != null) {
                        NpcFactionStore.logActivity(entry, town.dayIndex, "QUEUE_BUILDING", 0,
                                "Queued approved-plan building: " + template, "PROJECT", String.valueOf(proj.get("id")));
                        return;
                    }
                }
                return;
            }
            // AUTO-PLAN (§25.7 amendment): VICEROY + leader opt-in; STOCK government templates only —
            // custom/player-captured Core blueprints still require explicit leader/officer approval.
            if (FactionDirectorMath.autoPlanAllowed(effective, entry.autoPlan, 0,
                    entry.spentToday, entry.actionCap, entry.dailyBudgetCap)) {
                Location plot = BuildEngine.parseLoc(store.getOrDefault("plot", ""));
                if (plot == null) plot = ensureDirectorPlot(f, entry, effective);
                if (plot != null) {
                    Inventory inv = BuildEngine.chestInventoryAt(store.getOrDefault("material", ""));
                    var queue = TownPlanner.buildQueue(tierOf(f.id()), build.queueGovFor(f, null), f.doctrineId(),
                            industriesOfFaction(f.id()), BuildEngine.chestTotals(inv),
                            citizensOf(f.id()).size(), housedOf(citizensOf(f.id())));
                    build.vernacularizeQueue(f, null, queue); // §64
                    Map<String, Integer> completed = new HashMap<>();
                    List<String> order = new ArrayList<>();
                    for (var proj : queue) {
                        order.add(proj.template());
                        completed.putIfAbsent(proj.template(), build.completedCount(f.id(), proj.template()));
                    }
                    String next = com.argutus.npcs.logic.AutoPlotMath.nextStockTemplate(order, completed, Set.of());
                    if (next != null) {
                        var proj = build.startProject(f, next, plot, store.getOrDefault("cancelMode", "stay"));
                        if (proj != null) {
                            NpcFactionStore.logActivity(entry, town.dayIndex, "AUTO_PLAN", 0,
                                    "Auto-approved stock template: " + next + " (government queue order; custom blueprints still need leader approval)",
                                    "PROJECT", String.valueOf(proj.get("id")));
                            return;
                        }
                    }
                }
            }
        }
        if (npc && random.nextDouble() > handicap().buildCadenceMult()) return;
        autoStartFor(f);
    }

    /** Hire one citizen from the unaligned pool for a faction, fee burned from its treasury (no spawned money). */
    public boolean hireCitizenForFaction(FactionsHook.FactionInfo f) {
        if (records.size() >= plugin.getConfig().getInt("caps.npcs-per-server", 80)) return false;
        double fee = plugin.getConfig().getDouble("citizens.hire-fee", 50);
        if (!factions.treasuryWithdraw(f.id(), fee)) return false; // fee is BURNED, exactly like a player hire
        Location anchor = f.hasHome() ? new Location(Bukkit.getWorld(f.homeWorld()), f.homeX(), f.homeY(), f.homeZ())
                : BuildEngine.parseLoc(town.storeFor(factionKey(f.id())).getOrDefault("plot", ""));
        if (anchor == null || anchor.getWorld() == null) { factions.treasuryDeposit(f.id(), fee); return false; }
        long seed = random.nextLong();
        String race = Names.pickRace(seed);
        NpcRecord r = new NpcRecord(UUID.randomUUID(), NpcKind.CITIZEN, NpcRole.RESIDENT,
                OwnerType.FACTION, f.id().toString(), Names.pickName(race, seed));
        r.setRace(race);
        r.setTrait(Names.pickTrait(seed).name());
        r.setAgeDays(20 + random.nextInt(15));
        r.setCreatedDay(town.dayIndex);
        r.setAnchorRef(BuildEngine.locRef(anchor));
        r.setZoneRef(BuildEngine.locRef(anchor));
        if (dashboardFor(f, phase9.isNpcFaction(f.id().toString())).freeBeds() > 0) r.setBedRef(BuildEngine.locRef(anchor));
        propertyOnBedAssigned(r); // §52 (1.5.15): a Director bed assignment grants a free town unit's ownership to its tenant
        r.setWage(plugin.getConfig().getDouble("citizens.daily-wage", 10));
        records.put(r.id(), r);
        if (anchor.getWorld().isChunkLoaded(anchor.getBlockX() >> 4, anchor.getBlockZ() >> 4)) spawn(r);
        return true;
    }

    /**
     * §25.8 state companies: founds via the existing NPC-company path under
     * Companies law, government-gated, whitelist + simultaneous + budget caps.
     * Returns a description on success, null otherwise (Republic/Oligarchy
     * found NOTHING here — their directors manage charters, briefing-only).
     */
    public String foundStateCompany(FactionsHook.FactionInfo f, int maxSimultaneous, double budgetCap,
                                    List<String> whitelist, java.util.function.Consumer<String> npcLog) {
        String form = GrowthLoopMath.stateCompanyForm(f.governmentId());
        if (form == null || !FactionDirectorMath.governmentFoundsStateCompanies(f.governmentId())) return null;
        if (!companies.available()) return null;
        long existing = phase9.stateCompanies.stream()
                .filter(c -> f.id().toString().equals(String.valueOf(c.get("faction-id")))).count();
        if (existing >= Math.max(0, maxSimultaneous)) return null;
        double loan = plugin.getConfig().getDouble("npc-companies.founding-loan", 1000);
        if (loan > budgetCap) return null;
        List<String> candidates = whitelist != null && !whitelist.isEmpty() ? whitelist : INDUSTRIES;
        for (String industry : candidates) {
            boolean already = town.npcCompanies.values().stream().anyMatch(c ->
                    f.id().toString().equals(String.valueOf(c.get("faction-id")))
                            && industry.equals(String.valueOf(c.get("industry"))) && "ACTIVE".equals(c.get("state")));
            if (already) continue;
            if (!foundNpcCompany(f, industry)) continue;
            // Tag the fresh book as a STATE company.
            for (Map<String, Object> book : town.npcCompanies.values()) {
                if (f.id().toString().equals(String.valueOf(book.get("faction-id")))
                        && industry.equals(String.valueOf(book.get("industry"))) && "ACTIVE".equals(book.get("state"))) {
                    book.put("state-company", true);
                    book.put("form", form);
                    Map<String, Object> sc = new LinkedHashMap<>();
                    sc.put("company-id", book.get("company-id"));
                    sc.put("faction-id", f.id().toString());
                    sc.put("form", form);
                    sc.put("industry", industry);
                    sc.put("founded-day", town.dayIndex);
                    phase9.stateCompanies.add(sc);
                    return form + " (" + industry + ") in " + f.name();
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------ Phase 9 wave 2: membership, politics, suffrage, ideology (SPEC §25.1-25.6, §25.9, §25.10, §26)

    private ContributionMath.Weights membershipWeights() {
        var c = plugin.getConfig();
        return new ContributionMath.Weights(
                c.getDouble("membership.tenure-per-day", 2), c.getDouble("membership.tax-per-unit", 0.01),
                c.getDouble("membership.per-contract", 25), c.getDouble("membership.per-material-unit", 0.1),
                c.getDouble("membership.per-caravan-run", 15), c.getDouble("membership.per-defense-action", 20));
    }

    private double rankThreshold(String rank) {
        return switch (rank) {
            case "MEMBER" -> plugin.getConfig().getDouble("membership.member-threshold", 100);
            case "OFFICER" -> plugin.getConfig().getDouble("membership.officer-threshold", 400);
            case "LEADER" -> plugin.getConfig().getDouble("membership.leader-threshold", 1200);
            default -> Double.MAX_VALUE;
        };
    }

    private int rankMinTenure(String rank) {
        return switch (rank) {
            case "MEMBER" -> plugin.getConfig().getInt("membership.member-min-tenure-days", 3);
            case "OFFICER" -> plugin.getConfig().getInt("membership.officer-min-tenure-days", 10);
            case "LEADER" -> plugin.getConfig().getInt("membership.leader-min-tenure-days", 30);
            default -> 0;
        };
    }

    /** Full standing math for one member — the SAME numbers the panel and the command show (no hidden standing). */
    public ContributionMath.Sources sourcesOf(NpcFactionStore.MemberEntry me) {
        int tenure = (int) Math.max(0, town.dayIndex - me.joinedDay);
        return new ContributionMath.Sources(tenure, me.taxesPaid, me.contractsCompleted,
                me.materialsSupplied, me.caravanRuns, me.defenseActions);
    }

    public double contributionOf(NpcFactionStore.MemberEntry me) {
        return ContributionMath.score(sourcesOf(me), membershipWeights());
    }

    /**
     * Daily membership pass for one NPC faction: sync the membership
     * book from Factions' member map, accrue the readable sources,
     * execute promotions (points AND minimum tenure), demotions only
     * on the §25.2 warrants, graduation and regency transitions.
     * Readable sources: tenure (join day), taxes/contributions
     * (Factions MemberData.lifetimeContribution deltas). Contracts /
     * materials / caravans / defense have no per-player record in any
     * sibling plugin — those counters stay at their recorded values
     * (fed by the admin record command) and are NAMED REMAINDERS in
     * SPEC §28.17; nothing is faked.
     */
    private void membershipDaily(NpcFactionStore.FactionEntry entry, FactionsHook.FactionInfo f) {
        Map<UUID, String> live = factions.playerMembers(f.id());
        // Sync: new joiners enter the book at their Factions rank; departed players drop out (record kept if expelled).
        for (var e : live.entrySet()) {
            var me = phase9.memberIfPresent(entry.factionId, e.getKey().toString());
            if (me == null) {
                me = phase9.member(entry.factionId, e.getKey().toString());
                me.joinedDay = town.dayIndex;
                long joined = factions.joinedAt(f.id(), e.getKey());
                if (joined > 0) me.joinedDay = Math.max(0, town.dayIndex - (System.currentTimeMillis() - joined) / 86_400_000L);
                me.rank = e.getValue();
                me.lastContributionReading = factions.lifetimeContribution(f.id(), e.getKey());
                me.taxesPaid = 0;
                var p = Bukkit.getOfflinePlayer(e.getKey());
                me.playerName = p.getName() == null ? e.getKey().toString().substring(0, 8) : p.getName();
                NpcFactionStore.logFaction(entry, town.dayIndex, me.playerName + " joined " + f.name() + " as " + me.rank + " — the contribution ladder starts (tenure 2/day, full math in /npc standing).");
            }
            if (Bukkit.getPlayer(e.getKey()) != null) me.lastActiveDay = town.dayIndex;
            // Taxes/contributions: accrue only POSITIVE deltas of the Factions record.
            double reading = factions.lifetimeContribution(f.id(), e.getKey());
            if (reading > me.lastContributionReading) me.taxesPaid += reading - me.lastContributionReading;
            me.lastContributionReading = reading;
            // Insider Dread accrues at the kill site (onDeath -> membership book), not here.
        }
        // Departed: remove book entries for players no longer in the faction (unless expelled — the record is kept).
        phase9.members.values().removeIf(me -> me.factionId.equals(entry.factionId)
                && !live.containsKey(UUID.fromString(me.player)) && !me.expelled);
        // Promotions / demotions / graduation.
        for (var me : phase9.membersOf(entry.factionId)) {
            UUID pu;
            try { pu = UUID.fromString(me.player); } catch (IllegalArgumentException ex) { continue; }
            if (!live.containsKey(pu)) continue;
            double score = contributionOf(me);
            int tenure = (int) Math.max(0, town.dayIndex - me.joinedDay);
            // Demotion ONLY for atrocity/outlaw or config inactivity (§25.2) — never arbitrary.
            int inactive = (int) Math.max(0, town.dayIndex - me.lastActiveDay);
            boolean warrant = ContributionMath.demotionWarranted(isOutlaw(pu),
                    inactive, plugin.getConfig().getInt("membership.demotion-inactivity-days", 30));
            if (warrant && !"RECRUIT".equals(me.rank) && !"LEADER".equals(me.rank)) {
                String lower = "OFFICER".equals(me.rank) ? "MEMBER" : "RECRUIT";
                me.rank = lower;
                factions.setMemberRank(f.id(), pu, lower);
                postEvent("demotion", me.playerName + " was demoted to " + lower + " in " + f.name()
                        + " (" + (isOutlaw(pu) ? "outlaw status" : "inactivity " + inactive + "d") + " — the only warrants the law allows).");
                NpcFactionStore.logFaction(entry, town.dayIndex, "Demotion (warranted): " + me.playerName + " -> " + lower);
                continue;
            }
            // Insider-Dread expulsion vote (§25.6): the settlement can throw out a tyrant member — by BALLOT.
            if (ContributionMath.expulsionVoteTriggered(me.insiderDread,
                    plugin.getConfig().getInt("membership.expulsion-insider-dread", 3))
                    && phase9.openBallots(entry.factionId).stream().noneMatch(b -> "EXPULSION".equals(b.kind) && b.subject.equals(me.player))) {
                openBallot(entry, f, "EXPULSION", "Expel " + me.playerName + " from " + f.name() + " for insider Dread (atrocities against its own citizens)?",
                        List.of("EXPEL", "KEEP"), me.player, citizenBlocs(entry, citizensOf(f.id()).size(), 0.55));
            }
            // Promotion: next rank needs points AND tenure; executed by the Director at the reset, announced.
            String next = ContributionMath.nextRank(me.rank);
            if (!next.equals(me.rank) && ContributionMath.promotionEligible(score, tenure, rankThreshold(next), rankMinTenure(next))) {
                me.rank = next;
                factions.setMemberRank(f.id(), pu, next);
                postEvent("promotion", me.playerName + " was promoted to " + next + " in " + f.name()
                        + " — contribution " + (long) score + ", tenure " + tenure + "d (the full math is public in /npc standing).");
                NpcFactionStore.logFaction(entry, town.dayIndex, "Promotion: " + me.playerName + " -> " + next + " (score " + (long) score + ", tenure " + tenure + "d).");
                if ("LEADER".equals(next)) graduate(entry, f, me);
            }
        }
        // Regency / return (§25.5) for a graduated faction.
        if (entry.control == ContributionMath.Control.PLAYER_LEADER || entry.control == ContributionMath.Control.REGENCY) {
            UUID leader;
            try { leader = UUID.fromString(entry.leaderPlayer); } catch (IllegalArgumentException ex) { leader = null; }
            if (leader != null) {
                if (Bukkit.getPlayer(leader) != null) entry.leaderLastActiveDay = town.dayIndex;
                int inactiveDays = (int) Math.max(0, town.dayIndex - entry.leaderLastActiveDay);
                var want = ContributionMath.controlFor(true, entry.abdicated, inactiveDays,
                        plugin.getConfig().getInt("membership.regency-days", 14));
                if (want == ContributionMath.Control.REGENCY && entry.control != ContributionMath.Control.REGENCY) {
                    entry.control = ContributionMath.Control.REGENCY;
                    postEvent("regency", f.name() + " enters REGENCY — its graduated leader has been inactive " + inactiveDays
                            + " days. The Director rules as Regent: claims frozen at " + f.claimCount() + ", no wars, until the leader returns or abdicates.");
                    NpcFactionStore.logFaction(entry, town.dayIndex, "REGENCY began (leader inactive " + inactiveDays + "d).");
                } else if (want == ContributionMath.Control.PLAYER_LEADER && entry.control == ContributionMath.Control.REGENCY) {
                    entry.control = ContributionMath.Control.PLAYER_LEADER;
                    postEvent("regency", f.name() + "'s leader has returned — REGENCY ends, player leadership restored automatically.");
                    NpcFactionStore.logFaction(entry, town.dayIndex, "Leader returned; regency ended.");
                }
            }
        }
    }

    /** §25.4 GRADUATION: control -> PLAYER_LEADER, Director demotes to ADVISOR, founder retires with a memorial. */
    private void graduate(NpcFactionStore.FactionEntry entry, FactionsHook.FactionInfo f, NpcFactionStore.MemberEntry me) {
        entry.control = ContributionMath.Control.PLAYER_LEADER;
        entry.graduatedDay = town.dayIndex;
        entry.leaderPlayer = me.player;
        entry.leaderLastActiveDay = town.dayIndex;
        entry.abdicated = false;
        // The Director demotes itself to ADVISOR for this faction (mandate surface the leader controls).
        var dir = phase9.directorFor(entry.factionId);
        dir.mandate = FactionDirectorMath.Mandate.ADVISOR;
        dir.populationTarget = citizensOf(f.id()).size();
        // NPC founder retires to veteran citizen; the memorial record names them founder.
        NpcRecord founder = entry.founderNpcId.isBlank() ? null : records.get(UUID.fromString(entry.founderNpcId));
        String founderName = founder != null ? founder.name() : (entry.leaderName.isBlank() ? "the founder" : entry.leaderName);
        if (founder != null && founder.state() != NpcState.DEAD && founder.state() != NpcState.QUIT) {
            founder.setRole(NpcRole.RESIDENT); // a veteran citizen now, no longer the executive
        }
        entry.founderMemorial = founderName + ", founder of " + f.name() + ", retired to veteran citizen on day "
                + town.dayIndex + " when " + me.playerName + " graduated to Leader. The town remembers its founder.";
        Map<String, Object> mem = new LinkedHashMap<>();
        mem.put("npc", entry.founderNpcId); mem.put("name", founderName); mem.put("faction", entry.factionId);
        mem.put("note", entry.founderMemorial); mem.put("day", town.dayIndex); mem.put("kind", "FOUNDER_RETIREMENT");
        town.memorials.add(mem);
        postEvent("graduation", f.name() + " GRADUATES: " + me.playerName + " reached Leader by contribution and now rules it. "
                + "The handicap lifts day by day, the Director serves as ADVISOR, and founder " + founderName + " retires with honors.");
        NpcFactionStore.logFaction(entry, town.dayIndex, "GRADUATION: " + me.playerName + " is Leader; Director -> ADVISOR; founder retired (" + founderName + ").");
    }

    /** Formal abdication (§25.5): PLAYER_LEADER/REGENCY -> DIRECTOR; NPC caps re-apply to NEW claims only. */
    public String abdicate(Player p) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) return "You are in no faction.";
        var entry = phase9.npcFaction(f.id().toString());
        if (entry == null) return "Your faction is not an NPC faction (nothing to abdicate from).";
        if (!entry.leaderPlayer.equals(p.getUniqueId().toString())) return "Only the graduated player-leader can abdicate.";
        entry.abdicated = true;
        entry.control = ContributionMath.Control.DIRECTOR;
        entry.leaderPlayer = "";
        entry.graduatedDay = -1;
        var me = phase9.memberIfPresent(entry.factionId, p.getUniqueId().toString());
        if (me != null) { me.rank = "OFFICER"; factions.setMemberRank(f.id(), p.getUniqueId(), "OFFICER"); }
        postEvent("abdication", p.getName() + " formally abdicated leadership of " + f.name()
                + " — the Director resumes full control. Existing land is never stripped; NPC caps bind only NEW claims.");
        NpcFactionStore.logFaction(entry, town.dayIndex, "Abdication by " + p.getName() + " -> DIRECTOR control.");
        save();
        return null;
    }

    /** Standing lines for a player in an NPC faction — the full contribution math, nothing hidden. */
    public List<String> standingLines(Player p) {
        List<String> out = new ArrayList<>();
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) { out.add("You are in no faction."); return out; }
        var entry = phase9.npcFaction(f.id().toString());
        if (entry == null) { out.add(f.name() + " is a player faction — §25 membership applies to NPC factions."); return out; }
        var me = phase9.member(f.id().toString(), p.getUniqueId().toString());
        var w = membershipWeights();
        var s = sourcesOf(me);
        out.add("Standing in " + f.name() + " — rank " + me.rank + " · control " + entry.control
                + (entry.control == ContributionMath.Control.REGENCY ? " (claims frozen, no wars)" : ""));
        out.add("Tenure: " + s.tenureDays() + "d × " + w.tenurePerDay() + " = " + (long) (s.tenureDays() * w.tenurePerDay()));
        out.add("Taxes/contributions paid: " + (long) s.taxesPaid() + " × " + w.taxPerUnit() + " = " + Math.round(s.taxesPaid() * w.taxPerUnit() * 100.0) / 100.0);
        out.add("Contracts completed for the faction: " + s.contractsCompleted() + " × " + (long) w.perContract() + " = " + (long) (s.contractsCompleted() * w.perContract()) + " (no per-player contract record exists in Companies — admin-recorded, see SPEC §28.17)");
        out.add("Materials supplied: " + s.materialsSupplied() + " × " + w.perMaterialUnit() + " = " + Math.round(s.materialsSupplied() * w.perMaterialUnit() * 100.0) / 100.0 + " (supplier-credit record — admin-recorded, see SPEC §28.17)");
        out.add("Caravan/route runs: " + s.caravanRuns() + " × " + (long) w.perCaravanRun() + " = " + (long) (s.caravanRuns() * w.perCaravanRun()) + " (caravan logs are faction-level — admin-recorded, see SPEC §28.17)");
        out.add("Defense actions: " + s.defenseActions() + " × " + (long) w.perDefenseAction() + " = " + (long) (s.defenseActions() * w.perDefenseAction()) + " (muster answers are not exposed per-player — admin-recorded, see SPEC §28.17)");
        out.add("TOTAL contribution: " + contributionOf(me));
        String next = ContributionMath.nextRank(me.rank);
        if (!next.equals(me.rank)) {
            out.add("Next rank " + next + ": needs " + (long) rankThreshold(next) + " points AND " + rankMinTenure(next)
                    + "d tenure (you have " + s.tenureDays() + "d — points alone cannot rush it).");
        } else out.add("You hold the top rank. At LEADER the faction graduates (§25.4).");
        out.add("Insider Dread: " + me.insiderDread + " (at " + plugin.getConfig().getInt("membership.expulsion-insider-dread", 3) + " the citizens may call an expulsion ballot).");
        if (entry.control == ContributionMath.Control.PLAYER_LEADER && entry.leaderPlayer.equals(p.getUniqueId().toString()))
            out.add("You are the graduated leader: the Director serves as ADVISOR under your mandate (see /npc director); /npc politics abdicate hands the faction back.");
        return out;
    }

    /** Officer power (§25.3): approve/deny citizen + transit requests. Returns an error or null. */
    /**
     * §67 (1.5.25, V-03): the STANDING panel's data as text lines —
     * infamy / outlaw / reparation debt / bounty, the faction's
     * Dread, tier, pull score and grievances, the server outlaw
     * list and crime counts. This is what /npc standing prints;
     * the contribution math (standingLines) lives under
     * /npc politics, exactly as the GUI Politics panel shows it.
     * Same numbers the hub Standing panel renders — one source.
     */
    public List<String> standingPanelLines(Player p) {
        List<String> out = new ArrayList<>();
        int infamy = infamyOf(p.getUniqueId());
        boolean outlaw = isOutlaw(p.getUniqueId());
        var myRec = town.atrocity.get(p.getUniqueId().toString());
        double debt = myRec == null ? 0 : ((Number) myRec.getOrDefault("debt", 0.0)).doubleValue();
        Double bounty = town.bounties.get(p.getUniqueId().toString());
        out.add("§eYour standing");
        out.add("§7Infamy: §f" + infamy + (outlaw ? " §c(OUTLAW)" : ""));
        out.add("§7Reparation debt: §f" + (long) debt);
        out.add(bounty != null ? "§cBounty on you: " + (long) (double) bounty : "§7No bounty on you");
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f != null) {
            int stacks = dreadStacks(factionKey(f.id()));
            boolean tyrant = ownerIsTyrant(factionKey(f.id()), f.governmentId());
            out.add("§e" + f.name());
            out.add("§7Dread: §f" + stacks + (tyrant ? " §c(TYRANT — general strike, tiers frozen)" : ""));
            out.add("§7Population tier: §f" + tierOf(f.id()).name());
            out.add("§7Pull score (migration): §f" + (long) pullScore(f, null));
            out.add("§7Grievances held: §f" + town.grievances.stream().filter(g -> g.startsWith(f.id() + "|")).count());
        }
        for (var e : town.atrocity.entrySet()) {
            UUID who = UUID.fromString(e.getKey());
            if (!isOutlaw(who)) continue;
            out.add("§cOutlaw: " + plugin.getServer().getOfflinePlayer(who).getName()
                    + " §7· infamy " + infamyOf(who)
                    + (town.bounties.containsKey(e.getKey())
                            ? " · bounty " + (long) (double) town.bounties.get(e.getKey()) : " · no funded bounty"));
        }
        long thefts = town.crimeLog.stream().filter(l -> l.startsWith("THEFT|")).count();
        long caught = town.crimeLog.stream().filter(l -> l.startsWith("THEFT|caught")).count();
        long smuggled = town.crimeLog.stream().filter(l -> l.startsWith("SMUGGLE|")).count();
        out.add("§eCrime (server log)");
        out.add("§7Thefts: " + thefts + " (caught " + caught + ")");
        out.add("§7Smuggling incidents: " + smuggled);
        out.add("§7Shadow-board postings: " + town.shadowBoard.size());
        return out;
    }

    public String officerDecideRequest(Player p, String requestId, boolean approve) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) return "You are in no faction.";
        if (!phase9.isNpcFaction(f.id().toString())) return "Officer request powers here serve NPC factions.";
        String rank = factions.rankOf(f.id(), p.getUniqueId());
        var entry0 = phase9.npcFaction(f.id().toString());
        boolean graduatedLeader = entry0 != null && entry0.leaderPlayer.equals(p.getUniqueId().toString());
        if (!graduatedLeader && PoliticsMath.rankLevel(rank == null ? "" : rank) < 2) return "Officers and above decide requests (§25.3).";
        for (Map<String, Object> q : town.citizenRequests) {
            if (!requestId.equals(String.valueOf(q.get("id")))) continue;
            String ownerKey = String.valueOf(q.get("ownerKey"));
            if (!ownerKey.equals(factionKey(f.id()))) return "That request belongs to another owner.";
            if (!approve) {
                NpcRecord r = records.get(UUID.fromString(String.valueOf(q.get("npc"))));
                if (r != null) r.setPurseBalance(r.purseBalance() + ((Number) q.getOrDefault("reward", 0.0)).doubleValue());
                town.citizenRequests.remove(q);
                save();
                return null;
            }
            if ("PILGRIMAGE".equals(String.valueOf(q.get("kind")))) {
                // §F13.11 native kind: a GRANT is the officer act. The citizen departs via Faith's pilgrimage
                // machinery when its send seam answers; otherwise the grant is ledgered on the request itself.
                q.put("state", "GRANTED");
                boolean sent = false;
                try {
                    // Faith 1.2.0's real grant act: FaithManager#sendCitizenPilgrimage(UUID, Temple, Temple).
                    // Destination resolved from Faith's own registry (first temple of the citizen's faith held by the faction).
                    var fp = Bukkit.getPluginManager().getPlugin("ArgutusFaith");
                    if (fp != null) {
                        Object fmgr = null;
                        try { fmgr = fp.getClass().getMethod("manager").invoke(fp); }
                        catch (NoSuchMethodException e) { var fld = fp.getClass().getDeclaredField("manager"); fld.setAccessible(true); fmgr = fld.get(fp); }
                        if (fmgr != null) {
                            Object fdata = fmgr.getClass().getMethod("data").invoke(fmgr);
                            NpcRecord cr = records.get(UUID.fromString(String.valueOf(q.get("npc"))));
                            Object temples = fdata.getClass().getMethod("templesOfFactionAndFaith", UUID.class, String.class)
                                    .invoke(fdata, f.id(), faithOfRecord(cr));
                            if (temples instanceof java.util.List<?> tl && !tl.isEmpty()) {
                                Object res = fmgr.getClass().getMethod("sendCitizenPilgrimage", UUID.class,
                                        tl.get(0).getClass(), tl.get(0).getClass()).invoke(fmgr, cr.id(), tl.get(0), null);
                                sent = res != null && String.valueOf(res).startsWith("OK");
                                if (!sent) q.put("grantNote", String.valueOf(res));
                            }
                        }
                    }
                } catch (ReflectiveOperationException | RuntimeException ignored) {}
                q.put("grantAct", sent ? "FAITH_SEND" : "GRANTED-LEDGERED");
                town.citizenRequests.remove(q);
                save();
                return null;
            }
            return "Citizen requests are fulfilled by DELIVERY, not approval (see /npc requests) — an officer's lever here is DENY, which refunds the citizen's escrow and closes the want.";
        }
        for (Map<String, Object> q : town.infRequests) {
            if (!requestId.equals(String.valueOf(q.get("id")))) continue;
            if (!f.id().toString().equals(String.valueOf(q.get("target")))) return "That request targets another faction.";
            if (!"PENDING".equals(q.get("state"))) return "That request is already " + q.get("state") + ".";
            q.put("state", approve ? "APPROVED" : "DENIED");
            if (!approve) factions.treasuryDeposit(UUID.fromString(String.valueOf(q.get("requester"))),
                    ((Number) q.getOrDefault("offer", 0.0)).doubleValue());
            save();
            return null;
        }
        return "No pending request with that id for your faction.";
    }

    /** Officer power (§25.3): PROPOSE a war or alliance — a proposal feeds §25.9 diplomacy; officers cannot declare. */
    public String officerPropose(Player p, String kind, String detail) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) return "You are in no faction.";
        var entry = phase9.npcFaction(f.id().toString());
        if (entry == null) return "Proposals here serve NPC factions.";
        String rank = factions.rankOf(f.id(), p.getUniqueId());
        if (PoliticsMath.rankLevel(rank == null ? "" : rank) < 2 && !entry.leaderPlayer.equals(p.getUniqueId().toString()))
            return "Officers and above propose wars/alliances (§25.3) — proposing is all anyone but the executive can do.";
        String k = kind.toUpperCase();
        if (!k.equals("WAR") && !k.equals("ALLIANCE")) return "Proposals are WAR or ALLIANCE.";
        if (entry.control == ContributionMath.Control.REGENCY && k.equals("WAR")) return "REGENCY: no wars — the proposal is refused by law (§25.5).";
        entry.proposals.add(town.dayIndex + "|" + p.getUniqueId() + "|" + k + "|" + detail.replace("|", "/"));
        while (entry.proposals.size() > 50) entry.proposals.remove(0);
        NpcFactionStore.logFaction(entry, town.dayIndex, "Officer proposal by " + p.getName() + ": " + k + " — " + detail + " (feeds Director diplomacy; officers cannot declare).");
        postEvent("proposal", p.getName() + " proposed " + k.toLowerCase() + " for " + f.name() + ": " + detail + " — the Director weighs it in the daily diplomacy pass.");
        save();
        return null;
    }

    // ------------------------------------------------------------ §25.10 suffrage: ballots

    /** Citizen population-share blocs for a question: satisfaction-driven shares over the citizen headcount. */
    private Map<String, Integer> citizenBlocs(NpcFactionStore.FactionEntry entry, int citizens, double leanForFirst) {
        Map<String, Integer> blocs = new LinkedHashMap<>();
        // Satisfaction from readable records: unpaid share + Dread push citizens against the incumbent side.
        List<NpcRecord> cs = citizensOf(UUID.fromString(entry.factionId));
        double unpaid = cs.isEmpty() ? 0 : cs.stream().filter(r -> r.unpaidDays() > 0).count() / (double) cs.size();
        double satisfaction = Math.max(0, Math.min(1, 0.65 - unpaid * 0.5 - dreadStacks(factionKey(UUID.fromString(entry.factionId))) * 0.05));
        double share = PoliticsMath.blocDrift(leanForFirst, satisfaction - 0.5, 0, 0.2);
        int forFirst = (int) Math.round(citizens * Math.max(0.05, Math.min(0.95, share)));
        blocs.put("__FIRST__", forFirst);
        blocs.put("__REST__", Math.max(0, citizens - forFirst));
        return blocs;
    }

    /** Map the generic __FIRST__/__REST__ blocs onto a ballot's real options (first option vs the rest, split evenly). */
    private Map<String, Integer> blocsForOptions(List<String> options, int citizens, double leanForFirst, NpcFactionStore.FactionEntry entry) {
        var raw = citizenBlocs(entry, citizens, leanForFirst);
        Map<String, Integer> out = new LinkedHashMap<>();
        if (options.isEmpty()) return out;
        out.put(options.get(0), raw.getOrDefault("__FIRST__", 0));
        int rest = raw.getOrDefault("__REST__", 0);
        for (int i = 1; i < options.size(); i++) {
            int v = i == options.size() - 1 ? rest : rest / Math.max(1, options.size() - 1);
            out.put(options.get(i), v);
            rest -= v;
        }
        return out;
    }

    /**
     * Open a ballot. The Director ADMINISTERS: it sets the citizen
     * blocs from population shares, stamps the window (config hours,
     * always spanning at least one daily reset), and publishes. It
     * NEVER casts, alters or pre-fills a player ballot — playerBallots
     * starts EMPTY and only castBallot() writes it.
     */
    public NpcFactionStore.BallotEntry openBallot(NpcFactionStore.FactionEntry entry, FactionsHook.FactionInfo f,
                                                  String kind, String question, List<String> options, String subject,
                                                  Map<String, Integer> blocs) {
        var b = new NpcFactionStore.BallotEntry();
        b.id = UUID.randomUUID().toString().substring(0, 8);
        b.factionId = entry.factionId;
        b.kind = kind;
        b.question = question;
        b.options = new ArrayList<>(options);
        b.openedDay = town.dayIndex;
        long hours = plugin.getConfig().getLong("politics.player-vote-window-hours", 36);
        // Window = config hours AND must span a daily reset: never closes before tomorrow's cycle + 1h.
        long byHours = System.currentTimeMillis() + hours * 3_600_000L;
        long nextReset = System.currentTimeMillis() + 25 * 3_600_000L;
        b.closesAtMillis = Math.max(byHours, nextReset);
        b.subject = subject == null ? "" : subject;
        if (blocs != null) b.citizenBlocs.putAll(blocs);
        phase9.ballots.add(b);
        while (phase9.ballots.size() > 60) phase9.ballots.remove(0);
        postEvent("vote", f.name() + " is voting: " + question + " — ballots open in /npc vote (members only, one each, changeable until close). Abstention is the default.");
        NpcFactionStore.logFaction(entry, town.dayIndex, "Ballot opened [" + kind + "]: " + question);
        return b;
    }

    /** Cast (or change) the caller's ballot. One per player; the expulsion subject never votes on their own case. */
    public String castBallot(Player p, String ballotId, String option) {
        NpcFactionStore.BallotEntry b = null;
        for (var x : phase9.ballots) if (x.id.equals(ballotId)) b = x;
        if (b == null) return "No ballot with that id.";
        if (!b.open) return "That ballot is closed: " + b.resultLine;
        var f = factions.byId(UUID.fromString(b.factionId.replace("shadow:", "")));
        if (f == null) return "That faction is gone.";
        if (!b.factionId.replace("shadow:", "").equals(factions.factionOf(p.getUniqueId()) == null ? "" : factions.factionOf(p.getUniqueId()).id().toString()))
            return "Only members of " + f.name() + " vote in its ballots.";
        if (b.subject.equals(p.getUniqueId().toString())) return "The subject of an expulsion ballot does not vote on it (§25.10).";
        String rank = factions.rankOf(f.id(), p.getUniqueId());
        boolean ofFaith = false;
        if (faith.available()) {
            String sf = faith.stateFaithOf(f.id());
            // A player's faith is not exposed per-player by FaithHook; membership of the state faith is
            // read from the citizen-side record only for NPCs. Players: treat as of-faith only when a
            // state faith exists AND the hook cannot disprove it is NOT possible — instead, honest gate:
            // FaithHook exposes no per-player faith read, so the Theocracy gate uses the fallback below.
            ofFaith = false;
        }
        boolean faithPresent = faith.available() && !faith.stateFaithOf(f.id()).isBlank();
        String milRank = factions.militaryRank(f.id(), p.getUniqueId());
        var franchise = PoliticsMath.franchiseFor(f.governmentId(), rank == null ? "" : rank, ofFaith, faithPresent, milRank);
        if (!PoliticsMath.canVote(franchise)) {
            return "Your government's franchise gives you no ballot here (" + f.governmentId() + ", rank " + rank
                    + (f.governmentId().equalsIgnoreCase("theocracy") && faithPresent ? ", state-faith gate — per-player faith is not readable from ArgutusFaith, see SPEC §28.17" : "") + ").";
        }
        String chosen = null;
        for (String o : b.options) if (o.equalsIgnoreCase(option)) chosen = o;
        if (chosen == null) return "Options: " + String.join(" | ", b.options);
        b.playerBallots.put(p.getUniqueId().toString(), chosen); // the ONLY writer of playerBallots
        save();
        return null;
    }

    /** Close every ballot whose window has ended and apply its result. Turnout is published SPLIT (citizens vs players). */
    private void ballotsDaily() {
        long now = System.currentTimeMillis();
        for (var b : new ArrayList<>(phase9.ballots)) {
            if (!b.open || now < b.closesAtMillis) continue;
            b.open = false;
            var f = factions.byId(UUID.fromString(b.factionId.replace("shadow:", "")));
            var entry = phase9.npcFaction(b.factionId);
            if (f == null || entry == null) { b.resultLine = "Faction gone — ballot void."; continue; }
            Map<String, Integer> playerTotals = new LinkedHashMap<>();
            for (String o : b.playerBallots.values()) playerTotals.merge(o, 1, Integer::sum);
            int eligible = factions.playerMembers(f.id()).size();
            int abstentions = Math.max(0, eligible - b.playerBallots.size());
            var tally = PoliticsMath.tally(b.citizenBlocs, playerTotals, abstentions);
            String playerSplit = playerTotals.isEmpty() ? "no player ballots cast (abstention is the default)"
                    : playerTotals.entrySet().stream().map(e -> e.getValue() + " for " + e.getKey()).reduce((a, c) -> a + ", " + c).orElse("");
            b.resultLine = "Result: " + (tally.winner() == null ? "no votes" : tally.winner())
                    + " — citizens: " + tally.citizenTotals() + " (" + tally.citizenVotes() + " votes)"
                    + "; player members voted " + playerSplit
                    + "; abstentions " + tally.abstentions()
                    + (tally.citizensPrevailed() ? "; the citizen blocs outvoted the player members and the result stands — NO PLAYER PRIVILEGE (§25.10)" : "");
            postEvent("vote", f.name() + " ballot closed — " + b.question + " " + b.resultLine);
            NpcFactionStore.logFaction(entry, town.dayIndex, "Ballot closed [" + b.kind + "]: " + b.resultLine);
            applyBallotResult(entry, f, b, tally.winner());
        }
    }

    private void applyBallotResult(NpcFactionStore.FactionEntry entry, FactionsHook.FactionInfo f,
                                   NpcFactionStore.BallotEntry b, String winner) {
        if (winner == null) return;
        switch (b.kind) {
            case "EXPULSION" -> {
                if (winner.equals("EXPEL")) {
                    UUID subject;
                    try { subject = UUID.fromString(b.subject); } catch (IllegalArgumentException e) { return; }
                    var me = phase9.memberIfPresent(entry.factionId, b.subject);
                    String name = me == null ? b.subject.substring(0, 8) : me.playerName;
                    factions.removeMember(f.id(), subject);
                    if (me != null) { me.expelled = true; me.rank = "RECRUIT"; me.insiderDread = 0; }
                    postEvent("expulsion", name + " was EXPELLED from " + f.name() + " by ballot — membership and rank lost, contribution record kept; rejoining starts at Recruit. Due process was the ballot itself.");
                }
            }
            case "ELECTION" -> {
                changeLeader(entry, f, "the " + PoliticsMath.successionMechanism(f.governmentId()) + " chose a new leader");
                // The ballot's winning option IS the winning persona — the citizens' choice, not a dice roll.
                try { entry.persona = PoliticsMath.Persona.valueOf(winner).name(); } catch (IllegalArgumentException ignored) {}
            }
            case "ALLIANCE" -> {
                // winner format: "APPROVE <factionId>" / "REJECT <factionId>"
                String[] parts = winner.split(" ", 2);
                if (parts.length == 2 && parts[0].equals("APPROVE")) {
                    var other = factions.byId(UUID.fromString(parts[1]));
                    if (other != null) formAlliance(entry, f, other, false, PoliticsMath.diplomacyScore(0, 0, 0, true));
                }
            }
            case "RECOGNITION" -> entry.recognition.put(civilWarPairKey(entry.civilWarWith, entry.factionId), winner);
            case "MEDIATION" -> {
                if (winner.equals("MEDIATE")) {
                    var other = entry.civilWarWith.isBlank() ? null : phase9.npcFaction(entry.civilWarWith);
                    if (other != null) { entry.warExhaustion = Math.min(1, entry.warExhaustion + 0.15); other.warExhaustion = Math.min(1, other.warExhaustion + 0.15); }
                    postEvent("mediation", f.name() + " voted to MEDIATE its civil war — exhaustion rises on both sides, peace comes closer.");
                }
            }
            case "POLICY" -> {
                // §89.8 Republic corporate-involvement policy: the ballot decides, never a decree.
                boolean bar = winner.equals("BAR");
                boolean allow = winner.equals("ALLOW");
                if (bar || allow) {
                    policyBook(f.id()).put("barred", bar);
                    postEvent("ideology", f.name() + " voted to " + (bar ? "BAR companies from government" : "ALLOW companies in government")
                            + " — corporate involvement is now " + (bar ? "barred (lobbying refused, firms stay licensed and seizure-protected)" : "allowed") + ".");
                    fileLegitimacy(f.id(), com.argutus.npcs.logic.BribeMath.cleanActGain("honest-ballot"),
                            "Honest corporate-involvement ballot in " + f.name());
                }
            }
            case "REFERENDUM" -> {
                // winner is an ideology/government id. Ordinary referendums flip NPC factions only;
                // a COMPANY-forced referendum (§89.6, subject company:<id>) may flip an eligible
                // player faction too — Tyler's ruling, election governments only (gated at forcing).
                boolean companyForced = b.subject != null && b.subject.startsWith("company:");
                if (!winner.equalsIgnoreCase(f.governmentId())
                        && (phase9.isNpcFaction(f.id().toString()) || companyForced)) {
                    factions.setGovernment(f.id(), winner.toLowerCase());
                    entry.governmentId = winner.toLowerCase();
                    changeLeader(entry, f, "the referendum installed a " + winner + " government");
                    postEvent("ideology", f.name() + " CHANGED GOVERNMENT by referendum -> " + winner + " — the movement won at the ballot box, not the barricade.");
                }
            }
            default -> { }
        }
    }

    private static String civilWarPairKey(String a, String b) {
        return a.compareTo(b) <= 0 ? a + "|" + b : b + "|" + a;
    }

    /** Ballot lines for a player (hub page + /npc vote parity): open ballots, their own cast, closed results. */
    public List<String> ballotLines(Player p) {
        List<String> out = new ArrayList<>();
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) { out.add("You are in no faction — no ballots."); return out; }
        var open = new ArrayList<>(phase9.openBallots(f.id().toString()));
        open.addAll(phase9.openBallots("shadow:" + f.id()));
        if (!phase9.isNpcFaction(f.id().toString()) && open.isEmpty()) { out.add("§25.10 ballots belong to NPC factions; " + f.name() + " votes under its own government's Factions rules (company-forced referendums and Republic policy ballots excepted, §89)."); return out; }
        if (open.isEmpty()) out.add("No ballot is open in " + f.name() + " right now. (Fascist/Monarchy/Warband hold no ballots at all.)");
        for (var b : open) {
            out.add("[" + b.id + "] " + b.kind + ": " + b.question);
            out.add("  Options: " + String.join(" | ", b.options) + " · closes " + new java.util.Date(b.closesAtMillis)
                    + " · your ballot: " + b.playerBallots.getOrDefault(p.getUniqueId().toString(), "(abstaining — the default)"));
            out.add("  Cast/change: /npc vote cast " + b.id + " <option>");
        }
        for (var b : phase9.ballots) {
            if (!b.open && b.factionId.equals(f.id().toString()) && !b.resultLine.isBlank())
                out.add("Closed [" + b.kind + "] " + b.question + " — " + b.resultLine);
        }
        return out;
    }

    // ------------------------------------------------------------ §64.10 village discovery triggers (1.5.37)
    // Discovery is event-driven: arriving in a village registers it when the
    // player arrives (§64.3's promise), not at the daily beat's 04:00 snapshot.
    // Every handler funnels into the one throttled VillageManager.discover*
    // path; the per-minute sweep in minuteTick is the standing backstop.

    /** A player logging in already standing in a village discovers it at the door. */
    @EventHandler
    public void onJoinVillageDiscovery(org.bukkit.event.player.PlayerJoinEvent e) {
        villages.discoverForPlayer(e.getPlayer());
    }

    /** Walking in: only a chunk-boundary crossing can enter new scan ground. Judged at the DESTINATION — during the event the player still stands at the from-position. */
    @EventHandler
    public void onMoveVillageDiscovery(org.bukkit.event.player.PlayerMoveEvent e) {
        org.bukkit.Location to = e.getTo();
        if (to == null) return;
        org.bukkit.Location from = e.getFrom();
        if (!VillageDiscoveryMath.chunkChanged(from.getBlockX() >> 4, from.getBlockZ() >> 4,
                to.getBlockX() >> 4, to.getBlockZ() >> 4)) return;
        villages.discoverAt(e.getPlayer(), to);
    }

    /** Teleports (incl. portals) arrive without a move event — same discovery, judged at the destination. */
    @EventHandler
    public void onTeleportVillageDiscovery(org.bukkit.event.player.PlayerTeleportEvent e) {
        org.bukkit.Location to = e.getTo();
        if (to == null) return;
        villages.discoverAt(e.getPlayer(), to);
    }

    /** A respawn at a village bed discovers the village — judged at the respawn point, not the death point. */
    @EventHandler
    public void onRespawnVillageDiscovery(org.bukkit.event.player.PlayerRespawnEvent e) {
        villages.discoverAt(e.getPlayer(), e.getRespawnLocation());
    }

    /** Login notice: once per open ballot per member (§25.10 — one notice, no nagging). */
    @EventHandler
    public void onJoinBallotNotice(org.bukkit.event.player.PlayerJoinEvent e) {
        settleBackupMarket(); // §51 (1.5.15): a join is a settlement retry beat (offline deposits make it global, not just the joiner's)
        Player p = e.getPlayer();
        if (!factions.available()) return;
        var f = factions.factionOf(p.getUniqueId());
        if (f == null || !phase9.isNpcFaction(f.id().toString())) return;
        var entry = phase9.npcFaction(f.id().toString());
        if (entry != null && entry.leaderPlayer.equals(p.getUniqueId().toString())) entry.leaderLastActiveDay = town.dayIndex;
        for (var b : phase9.openBallots(f.id().toString())) {
            if (b.noticed.contains(p.getUniqueId().toString())) continue;
            if (b.subject.equals(p.getUniqueId().toString())) continue;
            b.noticed.add(p.getUniqueId().toString());
            p.sendMessage("§eYour faction is voting: " + b.question + " — ballot open in /npc vote (one ballot, changeable until close; abstention is the default).");
        }
        save();
    }

    // ------------------------------------------------------------ §25.9 NPC-faction politics (daily)

    /** One politics pass over every Director-run NPC faction + ballots + ideology. Called from directorDaily. */
    public void politicsDaily() {
        if (!factions.available()) return;
        ballotsDaily();
        for (var entry : new ArrayList<>(phase9.npcFactions.values())) {
            UUID fid;
            try { fid = UUID.fromString(entry.factionId); } catch (IllegalArgumentException e) { continue; }
            var f = factions.byId(fid);
            if (f == null) continue;
            entry.governmentId = f.governmentId() == null ? entry.governmentId : f.governmentId();
            if (entry.leaderNpcId.isBlank() && !entry.founderNpcId.isBlank()) {
                entry.leaderNpcId = entry.founderNpcId;
                var fr = records.get(UUID.fromString(entry.founderNpcId));
                if (fr != null) entry.leaderName = fr.name();
            }
            if (entry.persona.isBlank()) entry.persona = PoliticsMath.personaForRoll(random.nextInt(6)).name();
            if (entry.lastLeadershipDay < 0) entry.lastLeadershipDay = entry.foundedDay;
            if (entry.sympathy.isEmpty()) entry.sympathy.put(entry.governmentId.toLowerCase(), 100.0);
            membershipDaily(entry, f);
            // A graduated faction is a PLAYER faction: §25.9 internal politics and §26 flips no longer run on it.
            if (entry.control == ContributionMath.Control.PLAYER_LEADER || entry.control == ContributionMath.Control.REGENCY) {
                ideologyDaily(entry, f, true);
                continue;
            }
            leadershipDaily(entry, f);
            coupDaily(entry, f);
            civilWarDaily(entry, f);
            diplomacyDaily(entry, f);
            ideologyDaily(entry, f, false);
        }
        // Ideology for player factions too (citizen sympathy only — they can NEVER flip, §26 hard rule).
        for (var f : factions.allFactions()) {
            if (phase9.isNpcFaction(f.id().toString())) continue;
            var dir = phase9.directorIfPresent(f.id().toString());
            // Player-faction sympathy lives on a lightweight synthetic entry in the directors' briefing store:
            // tracked in the NPC faction store only for NPC factions; player factions use their DirectorEntry briefing.
            // (Sympathy state for player factions is kept in phase9 via a shadow FactionEntry below.)
            var shadow = phase9.npcFactions.get("shadow:" + f.id());
            if (shadow == null) continue; // created on first campaign/defense action against that faction
            ideologyDaily(shadow, f, true);
        }
    }

    /** Leadership change per government (§25.9): scheduled mechanisms + death/disgrace events. Persona changes with the leader. */
    private void leadershipDaily(NpcFactionStore.FactionEntry entry, FactionsHook.FactionInfo f) {
        String gov = f.governmentId() == null ? "" : f.governmentId().toLowerCase();
        // Leader death (monarchy heir / theocracy conclave / any government): succession fires.
        NpcRecord leader = entry.leaderNpcId.isBlank() ? null : records.get(UUID.fromString(entry.leaderNpcId));
        boolean leaderDead = leader != null && leader.state() == NpcState.DEAD;
        boolean disgraced = "theocracy".equals(gov) && dreadStacks(factionKey(f.id()))
                >= DreadMath.effectiveThreshold(plugin.getConfig().getInt("dread.threshold", 3), gov);
        int interval = PoliticsMath.scheduledIntervalDays(gov,
                plugin.getConfig().getInt("politics.republic-election-days", 14),
                plugin.getConfig().getInt("politics.collective-assembly-days", 14),
                plugin.getConfig().getInt("politics.junta-council-days", 7));
        boolean scheduled = interval > 0 && town.dayIndex - entry.lastLeadershipDay >= interval;
        boolean feudalMoot = "feudal".equals(gov) && dreadStacks(factionKey(f.id())) >= 4 && random.nextDouble() < 0.25;
        boolean technocracyReview = "technocracy".equals(gov) && random.nextDouble() < 0.10;
        if (leaderDead || disgraced || scheduled || feudalMoot || technocracyReview) {
            String why = leaderDead ? "leader death" : disgraced ? "the leader's disgrace (atrocity/Dread)"
                    : feudalMoot ? "a lord moot at low loyalty" : technocracyReview ? "council review — the leader was outscored"
                    : "the scheduled " + PoliticsMath.successionMechanism(gov);
            // Where the government holds a real vote, the succession runs as a BALLOT with player franchise (§25.10).
            String mech = PoliticsMath.successionMechanism(gov);
            if ((mech.equals("election") || mech.equals("assembly") || mech.equals("officer-council") || mech.equals("lord-moot") || mech.equals("conclave"))
                    && PoliticsMath.franchiseFor(gov, "MEMBER", true) != PoliticsMath.Franchise.NONE) {
                if (phase9.openBallots(entry.factionId).stream().noneMatch(b -> "ELECTION".equals(b.kind))) {
                    var citizens = citizensOf(f.id());
                    // Candidates: the incumbent persona vs a challenger persona.
                    String challenger = PoliticsMath.personaForRoll(random.nextInt(6)).name();
                    if (challenger.equals(entry.persona)) challenger = PoliticsMath.personaForRoll(random.nextInt(6)).name();
                    List<String> opts = List.of(entry.persona.isBlank() ? "INCUMBENT" : entry.persona, challenger);
                    openBallot(entry, f, "ELECTION",
                            "Leadership of " + f.name() + " (" + why + "): keep " + entry.leaderName + " (" + opts.get(0) + ") or elect a " + challenger + " council?",
                            opts, "", blocsForOptions(opts, citizens.size(), leaderDead || disgraced ? 0.3 : 0.55, entry));
                    entry.lastLeadershipDay = town.dayIndex; // the vote itself is the scheduled event; the change applies at close
                    return;
                }
                return;
            }
            changeLeader(entry, f, why);
        }
        // Warband challenge: after a lost war or high Dread, the strongest guard may challenge the chief.
        if ("warband".equals(gov)) {
            boolean lostWar = entry.civilWarWith != null && !entry.civilWarWith.isBlank();
            int dread = dreadStacks(factionKey(f.id()));
            if ((lostWar || dread >= 3) && random.nextDouble() < plugin.getConfig().getDouble("politics.warband-challenge-chance", 0.15)) {
                var guards = citizensOf(f.id()).stream().filter(r -> r.role() == NpcRole.GUARD && r.state() == NpcState.ACTIVE).toList();
                if (!guards.isEmpty()) {
                    var challenger = guards.get(random.nextInt(guards.size()));
                    double cPow = challenger.level() + random.nextDouble() * 5;
                    double chiefPow = (leader == null ? 5 : leader.level()) + random.nextDouble() * 5;
                    if (PoliticsMath.challengeSucceeds(cPow, chiefPow, random.nextDouble())) {
                        if (leader != null && random.nextBoolean()) dieNaturally(leader, "fell in a leadership challenge");
                        else if (leader != null) { tryMigrate(leader, "exiled after losing a challenge"); }
                        entry.leaderNpcId = challenger.id().toString();
                        entry.leaderName = challenger.name();
                        entry.persona = PoliticsMath.Persona.MILITANT.name();
                        entry.lastLeadershipDay = town.dayIndex;
                        postEvent("challenge", challenger.name() + " challenged and DEFEATED the chief of " + f.name() + " — a MILITANT takes the warband.");
                        NpcFactionStore.logFaction(entry, town.dayIndex, "Warband challenge: " + challenger.name() + " won; persona -> MILITANT.");
                    } else {
                        if (random.nextBoolean()) dieNaturally(challenger, "fell in a failed leadership challenge");
                        else tryMigrate(challenger, "exiled after a failed challenge");
                        postEvent("challenge", challenger.name() + " challenged the chief of " + f.name() + " and lost — the chief holds.");
                    }
                }
            }
        }
    }

    /** A leadership change: pick the senior living citizen, change the persona, gazette it (§25.9). */
    private void changeLeader(NpcFactionStore.FactionEntry entry, FactionsHook.FactionInfo f, String why) {
        var citizens = citizensOf(f.id()).stream()
                .filter(r -> r.state() == NpcState.ACTIVE && !isChild(r)).toList();
        if (citizens.isEmpty()) return;
        NpcRecord heir = citizens.stream().max(Comparator.comparingInt(r -> r.level() * 100 + (int) (town.dayIndex - r.createdDay()))).orElse(citizens.get(0));
        String oldPersona = entry.persona;
        entry.leaderNpcId = heir.id().toString();
        entry.leaderName = heir.name();
        String next = PoliticsMath.personaForRoll(random.nextInt(6)).name();
        if (next.equals(oldPersona)) next = PoliticsMath.personaForRoll(random.nextInt(6)).name();
        entry.persona = next;
        entry.lastLeadershipDay = town.dayIndex;
        postEvent("leadership", f.name() + " — leadership change (" + why + "): " + heir.name() + " leads with a " + next
                + " persona (was " + (oldPersona.isBlank() ? "none" : oldPersona) + "). The Director's settings shift with the persona.");
        NpcFactionStore.logFaction(entry, town.dayIndex, "Leadership: " + heir.name() + ", persona " + oldPersona + " -> " + next + " (" + why + ").");
    }

    /** Coups (§25.9): daily pressure -> chance -> outcome. Military weight + Crown/crisis inputs where readable. */
    private void coupDaily(NpcFactionStore.FactionEntry entry, FactionsHook.FactionInfo f) {
        var citizens = citizensOf(f.id());
        if (citizens.size() < 3) return;
        int striking = (int) citizens.stream().filter(r -> r.state() == NpcState.ON_STRIKE || r.unpaidDays() > 0).count();
        int dread = dreadStacks(factionKey(f.id()));
        boolean atrocityBacklash = dread >= plugin.getConfig().getInt("dread.threshold", 3);
        NpcRecord leader = entry.leaderNpcId.isBlank() ? null : records.get(UUID.fromString(entry.leaderNpcId));
        double leaderPurse = leader == null ? 0 : leader.purseBalance();
        if (!entry.persona.equals(PoliticsMath.Persona.MISER.name())) leaderPurse *= 0.25; // the MISER purse is the swollen one
        // Military weight: arrears among the faction's enlisted players feed pressure (MilitaryHook); officer corps size stiffens/loosens.
        double arrears = 0;
        for (UUID member : factions.playerMembers(f.id()).keySet()) arrears += factions.militaryArrears(f.id(), member);
        boolean lostWar = !entry.civilWarWith.isBlank();
        double funding = entry.supportFunding;
        double chance = PoliticsMath.coupChance(f.governmentId(), dread, striking, citizens.size(),
                lostWar, atrocityBacklash, leaderPurse, Math.max(1, f.treasuryBalance()), f.compositionStatus(), funding);
        // Crown interplay: low legitimacy + an active pretender raise the pressure; Factions crisis state has no
        // readable hook on FactionManager (evaluateCrises is internal) — NAMED REMAINDER (§28.17).
        if (crown.available()) {
            if (crown.legitimacy(f.id()) < 35) chance *= 1.3;
            if (crown.hasActivePretender(f.id())) chance *= 1.25;
        }
        if (arrears > 0) chance *= 1.0 + Math.min(0.5, arrears / 1000.0);
        chance *= plugin.getConfig().getDouble("politics.coup-chance-multiplier", 1.0);
        if (random.nextDouble() >= chance) return;
        var outcome = PoliticsMath.coupOutcome(random.nextDouble(), Math.max(0.05, chance));
        switch (outcome) {
            case SUCCESS -> {
                boolean military = factions.activeSoldiers(f.id()) > 0 || "junta".equalsIgnoreCase(f.governmentId()) || "fascist".equalsIgnoreCase(f.governmentId());
                String shifted = PoliticsMath.governmentAfterCoup(f.governmentId(), military,
                        plugin.getConfig().getBoolean("politics.coup-government-shift-allowed", true));
                if (!shifted.equalsIgnoreCase(f.governmentId())) {
                    factions.setGovernment(f.id(), shifted);
                    entry.governmentId = shifted;
                }
                changeLeader(entry, f, "a COUP" + (funding > 0 ? " (foreign-funded opposition had backing — grievance risk stands)" : ""));
                if (funding > 0 && !entry.supportFunder.isBlank()) {
                    town.grievances.add(f.id() + "|" + entry.supportFunder + "|" + System.currentTimeMillis());
                    postEvent("coup", "The coup in " + f.name() + " succeeded — and the money trail points outward. A grievance is recorded against the funder.");
                } else postEvent("coup", "COUP in " + f.name() + ": the leader is overthrown" + (shifted.equalsIgnoreCase(f.governmentId()) ? "." : "; the government becomes " + shifted + "."));
                entry.supportFunding = 0; entry.supportFunder = "";
            }
            case FAILED -> {
                // Plotters executed/exiled — REAL citizen deaths via the standard pipeline; Dread rises.
                int plotters = Math.max(1, citizens.size() / 6);
                var pool = new ArrayList<>(citizens);
                java.util.Collections.shuffle(pool, random);
                for (int i = 0; i < Math.min(plotters, pool.size()); i++) {
                    if (random.nextBoolean()) dieNaturally(pool.get(i), "was executed after a failed coup");
                    else tryMigrate(pool.get(i), "exiled after a failed coup");
                }
                town.dread.put(factionKey(f.id()), dreadStacks(factionKey(f.id())) + 1);
                postEvent("coup", "A coup in " + f.name() + " FAILED — " + plotters + " plotter(s) executed or exiled; Dread rises over the town.");
                NpcFactionStore.logFaction(entry, town.dayIndex, "Failed coup: " + plotters + " plotters removed; Dread +1.");
            }
            case CIVIL_WAR -> startCivilWar(entry, f, "a coup escalated beyond anyone's control");
        }
    }

    /** Civil war (§25.9): split meter -> SPLIT, splinter faction or rebel camp, war, peace by exhaustion. */
    private void startCivilWar(NpcFactionStore.FactionEntry entry, FactionsHook.FactionInfo f, String why) {
        if (!entry.civilWarWith.isBlank()) return;
        var citizens = citizensOf(f.id());
        if (citizens.size() < 4) return;
        double frac = plugin.getConfig().getDouble("politics.civil-war-splinter-fraction", 0.4);
        int[] shares = PoliticsMath.splitShares(citizens.size(), f.claimCount(), frac);
        String rebelGov = rebelGovernmentFor(entry, f);
        // Server NPC-faction cap: full -> rebel camp instead of a new faction.
        int cap = plugin.getConfig().getInt("politics.max-npc-factions", 6);
        long realCount = phase9.npcFactions.keySet().stream().filter(k -> !k.startsWith("shadow:")).count();
        if (realCount >= cap || !factions.systemFoundingAvailable()) {
            entry.rebelCampDays = plugin.getConfig().getInt("politics.rebel-camp-days", 10);
            entry.civilWarWith = "CAMP";
            entry.civilWarSinceDay = town.dayIndex;
            postEvent("civilwar", f.name() + " tears itself apart (" + why + ") — the rebels hold a CAMP, not a state: "
                    + plugin.getConfig().getInt("politics.rebel-camp-days", 10) + " days to win independence or dissolve (server NPC-faction cap reached).");
            NpcFactionStore.logFaction(entry, town.dayIndex, "Civil war: rebel camp formed (" + why + ").");
            return;
        }
        String name = f.name() + " " + (rebelGov.equals("theocracy") ? "Faithful" : rebelGov.equals("junta") ? "Free Army" : "Secession");
        UUID leaderId = UUID.randomUUID();
        var splinter = factions.createSystemFaction(name, rebelGov, "Rebel", leaderId, List.of(leaderId));
        if (splinter == null) { entry.rebelCampDays = 5; entry.civilWarWith = "CAMP"; entry.civilWarSinceDay = town.dayIndex; return; }
        var se = new NpcFactionStore.FactionEntry();
        se.factionId = splinter.id().toString(); se.name = name; se.governmentId = rebelGov;
        se.origin = "SPLINTER"; se.foundedDay = town.dayIndex; se.founderNpcId = leaderId.toString();
        se.persona = PoliticsMath.personaForRoll(random.nextInt(6)).name();
        se.lastLeadershipDay = town.dayIndex; se.capitalRef = entry.capitalRef;
        se.sympathy.put(rebelGov, 100.0);
        phase9.npcFactions.put(se.factionId, se);
        // Citizens move by home-cluster geography proxy: the splinter takes its share of records.
        var pool = new ArrayList<>(citizens);
        java.util.Collections.shuffle(pool, random);
        int moved = 0;
        for (NpcRecord r : pool) {
            if (moved >= shares[0]) break;
            r.setOwnerId(se.factionId);
            moved++;
        }
        se.beds = moved;
        // Edge claims transfer (the newest claims are the edge of the state).
        var keys = factions.claimKeys(f.id());
        for (int i = keys.size() - 1, n = 0; i >= 0 && n < shares[1]; i--, n++) factions.transferClaim(f.id(), splinter.id(), keys.get(i));
        if (splinter.hasHome() == false && f.hasHome()) {
            // Splinter capital = its first transferred claim area: reuse parent home as a staging point is wrong; set home at parent capital offset is not possible without a location — home stays unset until the Director's expansion finds land (named in the log).
            NpcFactionStore.logFaction(se, town.dayIndex, "Splinter founded without a set home (no location seam from the parent entry) — its Director expansion will claim from the parent's edge claims it holds.");
        }
        entry.civilWarWith = se.factionId; entry.civilWarSinceDay = town.dayIndex; entry.warExhaustion = 0;
        se.civilWarWith = entry.factionId; se.civilWarSinceDay = town.dayIndex; se.warExhaustion = 0;
        // The two go to WAR: Factions relation seam (ENEMY writes the war state via setRelation best-effort).
        boolean warSet = factions.setRelation(f.id(), splinter.id(), "ENEMY");
        postEvent("civilwar", "CIVIL WAR in " + f.name() + " (" + why + "): " + name + " secedes with " + moved
                + " citizens and " + shares[1] + " edge claims as a " + rebelGov + ". The two are at war"
                + (warSet ? "." : " (war recorded in NPCs; Factions setRelation seam unavailable — see SPEC §28.17).")
                + " Refugees will pull toward peaceful neighbors — stable factions gain.");
        NpcFactionStore.logFaction(entry, town.dayIndex, "Civil war: splinter " + name + " (" + rebelGov + "), " + moved + " citizens, " + shares[1] + " claims.");
        // Members may vote the faction's recognition stance + mediation (§25.10 ballot kinds).
        if (PoliticsMath.canVote(PoliticsMath.franchiseFor(f.governmentId(), "MEMBER", true))) {
            List<String> recOpts = List.of(entry.factionId, se.factionId);
            openBallot(entry, f, "RECOGNITION", "Civil war: which side does " + f.name() + " recognize as legitimate?",
                    recOpts, "", blocsForOptions(recOpts, citizens.size(), 0.6, entry));
            List<String> medOpts = List.of("MEDIATE", "LET_THEM_FIGHT");
            openBallot(entry, f, "MEDIATION", "Offer mediation between the two sides?", medOpts, "",
                    blocsForOptions(medOpts, citizens.size(), 0.5, entry));
        }
    }

    private String rebelGovernmentFor(NpcFactionStore.FactionEntry entry, FactionsHook.FactionInfo f) {
        // Rebels' form from the split's driver: faith split -> Theocracy, military -> Junta, ideology movement -> its ideology.
        String challenger = IdeologyPressure.leadingChallenger(entry.sympathy, f.governmentId());
        if (!challenger.isBlank() && IdeologyPressure.shareOf(entry.sympathy, challenger) >= 25) return challenger;
        if ("feudal".equalsIgnoreCase(f.governmentId())) return "monarchy"; // lord-vs-crown: the crown side secedes as a monarchy
        if ("theocracy".equalsIgnoreCase(f.governmentId())) return "theocracy";
        return "junta"; // military rebels
    }

    private void civilWarDaily(NpcFactionStore.FactionEntry entry, FactionsHook.FactionInfo f) {
        // Split meter accumulation (racial clusters / faith split from live citizen records).
        if (entry.civilWarWith.isBlank()) {
            var citizens = citizensOf(f.id());
            if (citizens.size() >= 4) {
                Map<String, Long> races = new HashMap<>(), faiths = new HashMap<>();
                for (NpcRecord r : citizens) {
                    races.merge(r.race(), 1L, Long::sum);
                    if (!r.faith().isBlank()) faiths.merge(r.faith(), 1L, Long::sum);
                }
                double cluster = races.size() <= 1 ? 0 : 1.0 - (races.values().stream().mapToLong(Long::longValue).max().orElse(0) / (double) citizens.size());
                double faithSplit = faiths.size() <= 1 ? 0 : 1.0 - (faiths.values().stream().mapToLong(Long::longValue).max().orElse(0) / (double) Math.max(1, citizens.size()));
                double lordCrown = "feudal".equalsIgnoreCase(f.governmentId()) ? Math.min(1, dreadStacks(factionKey(f.id())) / 6.0) : 0;
                entry.splitMeter = PoliticsMath.splitMeter(cluster, lordCrown, faithSplit);
                if (entry.splitMeter >= plugin.getConfig().getDouble("politics.split-meter-threshold", 0.75)
                        && random.nextDouble() < 0.2) {
                    startCivilWar(entry, f, "the internal split meter crossed the threshold");
                    return;
                }
            }
        }
        if (entry.civilWarWith.isBlank()) return;
        // Rebel camp countdown: win independence (re-run the split with a real faction) or dissolve back.
        if ("CAMP".equals(entry.civilWarWith)) {
            if (entry.rebelCampDays > 0) entry.rebelCampDays--;
            if (entry.rebelCampDays == 0) {
                entry.civilWarWith = ""; entry.rebelCampDays = -1;
                postEvent("civilwar", "The rebel camp against " + f.name() + " dissolved — its people drift home or away as migrants. The state holds, scarred.");
                NpcFactionStore.logFaction(entry, town.dayIndex, "Rebel camp dissolved (no independence won).");
            }
            return;
        }
        // Exhaustion rises; Crown exhaustion (where readable) adds to it. Peace by PoliticsMath.peaceChance.
        entry.warExhaustion = Math.min(1, entry.warExhaustion + plugin.getConfig().getDouble("politics.war-exhaustion-per-day", 0.05));
        double exhaust = entry.warExhaustion;
        if (crown.available()) exhaust = Math.max(exhaust, crown.exhaustion(f.id()) / 100.0);
        if (random.nextDouble() < PoliticsMath.peaceChance(exhaust)) {
            var other = phase9.npcFaction(entry.civilWarWith);
            String otherName = other == null ? "the splinter" : other.name;
            double roll = random.nextDouble();
            if (other != null) { other.civilWarWith = ""; other.warExhaustion = 0; }
            entry.civilWarWith = ""; entry.warExhaustion = 0; entry.splitMeter = 0;
            factions.setRelation(f.id(), UUID.fromString(other == null ? f.id().toString() : other.factionId), "NEUTRAL");
            if (roll < 0.4) postEvent("civilwar", "Peace in the " + f.name() + " civil war: REUNIFICATION under " + f.name() + "'s government and persona. " + otherName + " lays down its claim; its citizens stay where they live (no mass moves, no mass graves).");
            else if (roll < 0.8) postEvent("civilwar", "Peace in the " + f.name() + " civil war: PERMANENT SPLIT — " + otherName + " is a state of its own now. Two flags where one flew.");
            else postEvent("civilwar", "The " + f.name() + " civil war burns out: one side's cause collapses from exhaustion. Its citizens migrate or die by the normal rules — nobody is deleted.");
            NpcFactionStore.logFaction(entry, town.dayIndex, "Civil war ended (exhaustion peace).");
        }
    }

    /** Alliances (§25.9): Director diplomacy with the kinship lock absolute; full pacts gated; renunciation on persona change. */
    private void diplomacyDaily(NpcFactionStore.FactionEntry entry, FactionsHook.FactionInfo f) {
        // Renunciation: a MISER breaks expensive pacts after a leadership change (notice via theater).
        if (entry.persona.equals(PoliticsMath.Persona.MISER.name()) && !entry.alliances.isEmpty()
                && town.dayIndex - entry.lastLeadershipDay <= 1 && random.nextDouble() < 0.5) {
            String a = entry.alliances.remove(0);
            String otherId = a.split("\\|")[0];
            var other = factions.byId(UUID.fromString(otherId));
            var oe = phase9.npcFaction(otherId);
            if (oe != null) oe.alliances.removeIf(x -> x.startsWith(entry.factionId + "|"));
            if (other != null) factions.setRelation(f.id(), other.id(), "NEUTRAL");
            postEvent("alliance", f.name() + "'s new MISER leadership renounces an alliance (" + (other == null ? otherId : other.name())
                    + ") — expensive pacts are the first thing a hoarder cuts. Notice served by theater, per diplomacy custom.");
            return;
        }
        // Officer proposals feed diplomacy: an ALLIANCE proposal toward a named faction raises its score.
        // Proposal evaluation: pick the best-scoring non-hostile faction occasionally.
        if (random.nextDouble() > plugin.getConfig().getDouble("politics.diplomacy-chance-per-day", 0.10)) return;
        FactionsHook.FactionInfo best = null; double bestScore = 0;
        for (var other : factions.allFactions()) {
            if (other.id().equals(f.id())) continue;
            if (factions.atWarBetween(f.id(), other.id())) continue;
            if (entry.alliances.stream().anyMatch(a -> a.startsWith(other.id().toString() + "|"))) continue;
            // THE KINSHIP LOCK — absolute: an NPC ethnostate never allies a different-race ethnostate.
            if (PoliticsMath.kinshipLocked(f.ethnostate(), f.compositionRace(), other.ethnostate(), other.compositionRace())) continue;
            String fidS = f.id().toString(), oidS = other.id().toString();
            double trade = town.caravans.stream().filter(c -> {
                        String from = String.valueOf(c.get("from")), to = String.valueOf(c.get("to"));
                        return (fidS.equals(from) && oidS.equals(to)) || (oidS.equals(from) && fidS.equals(to));
                    })
                    .mapToDouble(c -> ((Number) c.getOrDefault("value", 0)).doubleValue()).sum();
            boolean compatible = IdeologyPressure.ideologicalDistance(f.governmentId(), other.governmentId()) <= 0.35;
            double score = PoliticsMath.diplomacyScore(trade, 0, 0, compatible);
            // Officer ALLIANCE proposals naming this faction add weight.
            for (String pr : entry.proposals) if (pr.contains("ALLIANCE") && pr.contains(other.name())) score += 10;
            if (score > bestScore) { bestScore = score; best = other; }
        }
        double threshold = plugin.getConfig().getDouble("politics.alliance-score-threshold", 30);
        if (best == null || bestScore < threshold) return;
        boolean compatible = IdeologyPressure.ideologicalDistance(f.governmentId(), best.governmentId()) <= 0.35;
        boolean fullPact = PoliticsMath.fullPactEligible(bestScore, compatible,
                plugin.getConfig().getDouble("politics.full-pact-score-threshold", 70));
        // Republic/Collective ratify alliances by ballot where player members hold the franchise (§25.10).
        if ((f.governmentId().equalsIgnoreCase("republic") || f.governmentId().equalsIgnoreCase("collective"))
                && !factions.playerMembers(f.id()).isEmpty()
                && phase9.openBallots(entry.factionId).stream().noneMatch(b -> "ALLIANCE".equals(b.kind))) {
            List<String> alOpts = List.of("APPROVE " + best.id(), "REJECT " + best.id());
            openBallot(entry, f, "ALLIANCE", "Ratify an alliance with " + best.name() + "?",
                    alOpts, "", blocsForOptions(alOpts, citizensOf(f.id()).size(), bestScore >= 50 ? 0.65 : 0.45, entry));
            postEvent("alliance", f.name() + " puts the proposed alliance with " + best.name() + " to a ratification ballot (its government requires consent).");
            return;
        }
        formAlliance(entry, f, best, fullPact, bestScore);
    }

    private void formAlliance(NpcFactionStore.FactionEntry entry, FactionsHook.FactionInfo f,
                              FactionsHook.FactionInfo other, boolean fullPact, double score) {
        String type = fullPact ? "FULL_PACT" : "STANDARD";
        entry.alliances.add(other.id() + "|" + type + "|" + town.dayIndex + "|" + (long) score);
        var oe = phase9.npcFaction(other.id().toString());
        if (oe != null) oe.alliances.add(f.id() + "|" + type + "|" + town.dayIndex + "|" + (long) score);
        boolean relSet = factions.setRelation(f.id(), other.id(), "ALLY");
        postEvent("alliance", f.name() + " and " + other.name() + " sign a " + (fullPact ? "FULL PACT" : "standard alliance")
                + " (diplomacy score " + (long) score + ") — transit, caravan priority, mutual DEFENSE"
                + (fullPact ? "; offensive participation is on the table under the pact" : "; NO offensive participation — the handicap stands")
                + (relSet ? "." : " (recorded in NPCs; Factions relation seam unavailable — SPEC §28.17)."));
        NpcFactionStore.logFaction(entry, town.dayIndex, "Alliance: " + other.name() + " [" + type + ", score " + (long) score + "].");
    }

    /** Player action: fund the opposition in an NPC faction ("support opposition" contract — record + coup modifier). */
    public String supportOpposition(Player p, String targetFactionName, double amount) {
        var funder = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (funder == null) return "You need a faction to fund foreign opposition from.";
        NpcFactionStore.FactionEntry target = null; FactionsHook.FactionInfo tf = null;
        for (var e : phase9.npcFactions.values()) if (e.name.equalsIgnoreCase(targetFactionName)) { target = e; tf = factions.byId(UUID.fromString(e.factionId)); }
        if (target == null || tf == null) return "No NPC faction named '" + targetFactionName + "'.";
        if (target.factionId.equals(funder.id().toString())) return "Fund your own faction's opposition? The Director declines the paradox.";
        if (amount <= 0) return "Name a real amount.";
        if (!factions.treasuryWithdraw(funder.id(), amount)) return "Your faction treasury cannot cover " + (long) amount + ".";
        target.supportFunding += amount;
        target.supportFunder = funder.id().toString();
        // Attribution risk: a roll against secrecy — attributed funding writes a grievance immediately.
        // §25.11 seam: a WORKER+ citizen agent inside the target launders the trail (attribution chance scaled down).
        double attributionChance = plugin.getConfig().getDouble("politics.support-attribution-chance", 0.25);
        if (EspionageMath.Access.parse(agentAccessLevel(funder.id(), tf.id())).depth() >= 2)
            attributionChance *= plugin.getConfig().getDouble("espionage.support-attribution-agent-mult", 0.5);
        boolean attributed = random.nextDouble() < attributionChance;
        if (attributed) {
            town.grievances.add(target.factionId + "|" + funder.id() + "|" + System.currentTimeMillis());
            postEvent("espionage", "Word travels: " + funder.name() + "'s money is behind the opposition in " + tf.name()
                    + " — a grievance is recorded. Deniability failed.");
        } else {
            p.sendMessage("§7The money moves quietly. " + tf.name() + "'s opposition is better funded tonight (coup pressure rises there). No names attached — this time.");
        }
        NpcFactionStore.logFaction(target, town.dayIndex, "Foreign opposition funding received: " + (long) amount + (attributed ? " (ATTRIBUTED to " + funder.name() + ")" : " (unattributed)"));
        save();
        return null;
    }

    /** Player diplomacy actions toward a civil war: recognition stance + mediation offer (recorded; mediation adds peace chance via exhaustion). */
    public String civilWarStance(Player p, String factionName, String stance) {
        var mine = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (mine == null) return "You are in no faction.";
        NpcFactionStore.FactionEntry target = null;
        for (var e : phase9.npcFactions.values()) if (e.name.equalsIgnoreCase(factionName)) target = e;
        if (target == null) return "No NPC faction named '" + factionName + "'.";
        String s = stance.toUpperCase();
        if (s.equals("MEDIATE")) {
            if (target.civilWarWith.isBlank()) return target.name + " is not at civil war.";
            target.warExhaustion = Math.min(1, target.warExhaustion + 0.10);
            var other = phase9.npcFaction(target.civilWarWith);
            if (other != null) other.warExhaustion = Math.min(1, other.warExhaustion + 0.10);
            postEvent("mediation", mine.name() + " offers mediation in " + target.name + "'s civil war — both sides tire a little faster of the killing (peace chance rises).");
            save();
            return null;
        }
        if (s.equals("RECOGNIZE")) {
            // Recognition is recorded on the ACTOR's book: which side of the target's war it treats as legitimate.
            var myEntry = phase9.npcFaction(mine.id().toString());
            if (myEntry == null) {
                // Player factions keep their stance in the Director book briefing log instead.
                var dir = phase9.directorFor(mine.id().toString());
                NpcFactionStore.logActivity(dir, town.dayIndex, "RECOGNITION", 0, mine.name() + " recognizes " + target.name + " as the legitimate side", "-", "-");
            } else myEntry.recognition.put(civilWarPairKey(target.factionId, target.civilWarWith), target.factionId);
            postEvent("diplomacy", mine.name() + " recognizes " + target.name + " as legitimate in its civil war — diplomacy follows the recognition.");
            save();
            return null;
        }
        return "Stances: recognize | mediate.";
    }

    // ------------------------------------------------------------ §26 ideology runtime

    /**
     * Shadow entry for a PLAYER faction's citizen sympathy (kept in
     * the same store under a "shadow:" key; politicsDaily skips it as
     * a faction — it exists so campaigns/defenses have somewhere to
     * live). HARD RULE: player factions stop at S3 — flipEligible is
     * never consulted for them with a true player flag.
     */
    public NpcFactionStore.FactionEntry sympathyEntry(FactionsHook.FactionInfo f, boolean playerFaction) {
        if (!playerFaction) return phase9.npcFaction(f.id().toString());
        String key = "shadow:" + f.id();
        var e = phase9.npcFactions.get(key);
        if (e == null) {
            e = new NpcFactionStore.FactionEntry();
            e.factionId = key; e.name = f.name(); e.governmentId = f.governmentId();
            e.sympathy.put(f.governmentId().toLowerCase(), 100.0);
            phase9.npcFactions.put(key, e);
        }
        return e;
    }

    /** Detect the ideology channel between two factions: border (adjacent claims) > caravan/trade link > route (tunnel/subway) > espionage. "" = no channel, no campaign. */
    public String channelBetween(FactionsHook.FactionInfo src, FactionsHook.FactionInfo dst) {
        // Espionage network channel: Factions infiltrators OR this wave's citizen agents (deeper of the two).
        String esp = effectiveAccessLevel(src.id(), dst.id());
        // Route connections (tunnel/subway are ideology pipes with bandwidth).
        for (Map<String, Object> rt : town.routes) {
            String owner = String.valueOf(rt.get("faction-id"));
            if (!owner.equals(src.id().toString()) && !owner.equals(dst.id().toString())) continue;
            String mode = String.valueOf(rt.get("mode"));
            if (mode.equals("SUBWAY")) return "SUBWAY";
            if (mode.equals("TUNNEL")) return "TUNNEL";
        }
        // Trade/caravan link in the recent caravan log.
        for (Map<String, Object> c : town.caravans) {
            String from = String.valueOf(c.get("from")), to = String.valueOf(c.get("to"));
            if ((from.equals(src.id().toString()) && to.equals(dst.id().toString()))
                    || (from.equals(dst.id().toString()) && to.equals(src.id().toString()))) return "CARAVAN";
        }
        // Shared border: any claim of one adjacent (incl. diagonal) to a claim of the other.
        var a = factions.claimKeys(src.id()); var bSet = new HashSet<>(factions.claimKeys(dst.id()));
        for (String k : a) {
            String[] parts = k.split(":");
            if (parts.length != 3) continue;
            int cx = Integer.parseInt(parts[1]), cz = Integer.parseInt(parts[2]);
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
                if (bSet.contains(parts[0] + ":" + (cx + dx) + ":" + (cz + dz))) return "BORDER";
        }
        if (esp != null && !esp.isBlank() && !esp.equals("NONE")) return "ESPIONAGE";
        return "";
    }

    /** Start/stop a funded propaganda campaign from a faction toward a target. Treasury pays daily while it runs. */
    public String startCampaign(Player p, String targetName, String ideology) {
        var src = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (src == null) return "You are in no faction.";
        FactionsHook.FactionInfo dst = null;
        for (var o : factions.allFactions()) if (o.name().equalsIgnoreCase(targetName)) dst = o;
        if (dst == null) return "No faction named '" + targetName + "'.";
        if (dst.id().equals(src.id())) return "Campaign at home? Run a festival instead.";
        String ideo = ideology == null || ideology.isBlank() ? src.governmentId() : ideology.toLowerCase();
        if (!IdeologyPressure.campaignCanAim(src.governmentId()))
            return "Anarchist pressure is UNSTEERABLE — drift happens, but nobody can aim it, including you (§26).";
        String channel = channelBetween(src, dst);
        if (!IdeologyPressure.channelExists(channel))
            return "No channel, no campaign: you need a shared border, a trade/caravan link, a tunnel/subway connection, or an espionage network into " + dst.name() + ".";
        boolean dstPlayer = !phase9.isNpcFaction(dst.id().toString());
        var dstEntry = sympathyEntry(dst, dstPlayer);
        String rec = src.id() + "|" + ideo + "|" + channel + "|0|" + town.dayIndex;
        if (dstEntry.campaigns.stream().anyMatch(c -> c.startsWith(src.id() + "|"))) return "A campaign from your faction into " + dst.name() + " already runs (stop it first).";
        dstEntry.campaigns.add(rec);
        postEvent("ideology", "Pamphlets, preachers and well-dressed agitators: a " + ideo + " campaign opens toward " + dst.name()
                + " via the " + channel.toLowerCase() + " (its existence is secret unless exposed — the drift is not).");
        save();
        return null;
    }

    public String stopCampaign(Player p, String targetName) {
        var src = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (src == null) return "You are in no faction.";
        for (var o : factions.allFactions()) {
            if (!o.name().equalsIgnoreCase(targetName)) continue;
            var e = sympathyEntry(o, !phase9.isNpcFaction(o.id().toString()));
            if (e != null && e.campaigns.removeIf(c -> c.startsWith(src.id() + "|"))) { save(); return null; }
        }
        return "No running campaign of yours toward '" + targetName + "'.";
    }

    /** Defense toggles for the caller's own faction: counter-propaganda spend, border controls, censorship. */
    public String setDefense(Player p, String kind, String value) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) return "You are in no faction.";
        String rank = factions.rankOf(f.id(), p.getUniqueId());
        var npcEntry = phase9.npcFaction(f.id().toString());
        boolean graduatedLeader = npcEntry != null && npcEntry.leaderPlayer.equals(p.getUniqueId().toString());
        if (!graduatedLeader && PoliticsMath.rankLevel(rank == null ? "" : rank) < 2 && (f.leader() == null || !f.leader().equals(p.getUniqueId())))
            return "Officers and above set ideology defenses.";
        var e = sympathyEntry(f, npcEntry == null);
        if (e == null) return "No ideology book for your faction yet.";
        switch (kind.toLowerCase()) {
            case "counter" -> {
                try { e.counterPropagandaPerDay = Math.max(0, Double.parseDouble(value)); }
                catch (NumberFormatException ex) { return "Counter-propaganda spend must be a number (treasury/day)."; }
            }
            case "borders" -> e.borderControls = Boolean.parseBoolean(value);
            case "censorship" -> {
                e.censorship = Boolean.parseBoolean(value);
                if (e.censorship && f.governmentId().equalsIgnoreCase("republic"))
                    p.sendMessage("§eLiberty cost, named plainly: while censorship runs, your own citizens' strike risk rises (§26). The tradeoff is the policy.");
            }
            case "purge" -> {
                // A Dread action: sympathy for the named ideology drops; grievance + Dread are the price.
                String ideo = value.toLowerCase();
                double before = IdeologyPressure.shareOf(e.sympathy, ideo);
                if (before <= 0) return "No " + ideo + " sympathy to purge here.";
                double after = IdeologyPressure.purgeDrop(before, 1.0);
                e.sympathy = IdeologyPressure.applyDrift(e.sympathy, f.governmentId().toLowerCase(), before - after);
                town.dread.put(factionKey(f.id()), dreadStacks(factionKey(f.id())) + 1);
                postEvent("dread", f.name() + " PURGES " + IdeologyPressure.movementName(ideo) + " sympathizers — sympathy falls from "
                        + (long) before + "% to " + (long) after + "%, Dread rises, and the roads out of town are busy tonight.");
            }
            default -> { return "Defenses: counter <amount/day> | borders <true/false> | censorship <true/false> | purge <ideology>"; }
        }
        save();
        return null;
    }

    /** Daily ideology drift for one faction (target side): passive neighbors, campaigns, people vectors, defenses, stages, flips. */
    private void ideologyDaily(NpcFactionStore.FactionEntry entry, FactionsHook.FactionInfo f, boolean playerFaction) {
        if (entry.sympathy.isEmpty()) entry.sympathy.put(f.governmentId().toLowerCase(), 100.0);
        var citizens = citizensOf(f.id());
        double unpaidFrac = citizens.isEmpty() ? 0 : citizens.stream().filter(r -> r.unpaidDays() > 0).count() / (double) citizens.size();
        double hungryFrac = citizens.isEmpty() ? 0 : (foodDaysOf(f.id(), citizens.size()) <= 0 ? 0.5 : 0);
        double susceptibility = IdeologyPressure.susceptibility(unpaidFrac, hungryFrac, dreadStacks(factionKey(f.id())), !entry.civilWarWith.isBlank());
        double defense = IdeologyPressure.defenseFactor(entry.counterPropagandaPerDay, entry.borderControls, entry.censorship, f.governmentId());
        // Counter-propaganda is treasury-funded; unpaid defense does nothing.
        if (entry.counterPropagandaPerDay > 0 && !factions.treasuryWithdraw(f.id(), entry.counterPropagandaPerDay)) entry.counterPropagandaPerDay = 0;
        // (1) Passive border/route drift + people vectors from every other faction.
        for (var src : factions.allFactions()) {
            if (src.id().equals(f.id())) continue;
            String channel = channelBetween(src, f);
            if (channel.isBlank()) continue;
            double prosperity = src.treasuryBalance() > 200 ? 1.0 : 0.5; // thriving states advertise better (tier/treasury proxy)
            double drift = IdeologyPressure.dailyDrift(plugin.getConfig().getDouble("ideology.passive-drift-percent", 0.15),
                    src.governmentId(), f.governmentId(), susceptibility, prosperity, 0, IdeologyPressure.channelBonusFor(channel));
            if (entry.borderControls && (channel.equals("BORDER") || channel.equals("CARAVAN"))) drift *= 0.4; // border controls cut people vectors, cost trade (named tradeoff)
            drift *= defense;
            if (drift > 0.001) entry.sympathy = IdeologyPressure.applyDrift(entry.sympathy, src.governmentId().toLowerCase(), drift);
            // Trade pull (caravans): doubled for Oligarchy.
            if (channel.equals("CARAVAN")) {
                double pull = IdeologyPressure.tradePull(500, src.governmentId()) * defense;
                if (pull > 0.001) entry.sympathy = IdeologyPressure.applyDrift(entry.sympathy, src.governmentId().toLowerCase(), pull);
            }
            // Allied cultural exchange: small, mutual, allies only.
            if (entry.alliances.stream().anyMatch(a -> a.startsWith(src.id().toString() + "|"))) {
                entry.sympathy = IdeologyPressure.applyDrift(entry.sympathy, src.governmentId().toLowerCase(), 0.02 * defense);
            }
        }
        // Migrants carry ideology: today's arrivals into this faction came from somewhere (migration records).
        long arrivals = town.migrations.values().stream().filter(m -> f.id().toString().equals(String.valueOf(m.get("dest-faction")))).count();
        if (arrivals > 0 && !entry.borderControls) {
            // Origin ideology unknown per-migrant in the record; the server-wide migrant pool leans to the largest neighbor ideology — approximated by the leading challenger.
            String lean = IdeologyPressure.leadingChallenger(entry.sympathy, f.governmentId());
            if (!lean.isBlank()) entry.sympathy = IdeologyPressure.applyDrift(entry.sympathy, lean, IdeologyPressure.migrantCarry((int) Math.min(10, arrivals)));
        }
        // (2) Funded campaigns INTO this faction: cost charged to the SOURCE treasury daily; no pay, no campaign.
        for (String rec : new ArrayList<>(entry.campaigns)) {
            String[] parts = rec.split("\\|");
            if (parts.length < 5) { entry.campaigns.remove(rec); continue; }
            UUID srcId;
            try { srcId = UUID.fromString(parts[0]); } catch (IllegalArgumentException e) { entry.campaigns.remove(rec); continue; }
            var src = factions.byId(srcId);
            if (src == null) { entry.campaigns.remove(rec); continue; }
            double dist = (src.hasHome() && f.hasHome() && src.homeWorld().equals(f.homeWorld()))
                    ? Math.hypot(src.homeX() - f.homeX(), src.homeZ() - f.homeZ()) : 500;
            double cost = IdeologyPressure.campaignDailyCost(Math.max(1, citizens.size()), dist,
                    plugin.getConfig().getDouble("ideology.campaign-cost-per-citizen", 1.5),
                    plugin.getConfig().getDouble("ideology.campaign-cost-per-100-blocks", 2));
            if (!factions.treasuryWithdraw(srcId, cost)) { entry.campaigns.remove(rec); continue; }
            double boost = plugin.getConfig().getDouble("ideology.campaign-boost", 1.5);
            double drift = IdeologyPressure.dailyDrift(plugin.getConfig().getDouble("ideology.campaign-drift-percent", 0.6),
                    src.governmentId(), f.governmentId(), susceptibility, 1.0, boost, IdeologyPressure.channelBonusFor(parts[2])) * defense;
            drift *= campaignBoostMult(srcId, f.id()); // §25.11: a BOOST agent inside the target amplifies the campaign
            entry.sympathy = IdeologyPressure.applyDrift(entry.sympathy, parts[1], drift);
            // Running cost recorded back into the campaign line (for the source's own view).
            entry.campaigns.set(entry.campaigns.indexOf(rec), parts[0] + "|" + parts[1] + "|" + parts[2] + "|" + (long) cost + "|" + parts[4]);
        }
        // (3) Stages + consequences.
        String challenger = IdeologyPressure.leadingChallenger(entry.sympathy, f.governmentId());
        if (challenger.isBlank()) { entry.movementStage = "NONE"; return; }
        double share = IdeologyPressure.shareOf(entry.sympathy, challenger);
        var stage = IdeologyPressure.effectiveStage(share, playerFaction);
        String stageName = stage.name();
        if (!stageName.equals(entry.movementStage)) {
            entry.movementStage = stageName;
            switch (stage) {
                case AWARENESS -> postEvent("ideology", "Foreign pamphlets circulate in " + f.name() + " — " + IdeologyPressure.movementName(challenger) + " ideas at " + (long) share + "% sympathy (S1 AWARENESS).");
                case MOVEMENT -> postEvent("ideology", "A MOVEMENT forms in " + f.name() + ": " + IdeologyPressure.movementName(challenger) + " (" + (long) share
                        + "% sympathy) — it votes as a bloc, files demands, and appears in the politics panel (S2).");
                case PRESSURE -> postEvent("ideology", IdeologyPressure.movementName(challenger) + " bends " + f.name() + " at " + (long) share
                        + "% (S3 PRESSURE) — Director decisions lean, ideological strikes are possible, refugees pull toward the movement's homeland.");
                case FLIP_READY -> postEvent("ideology", IdeologyPressure.movementName(challenger) + " commands " + (long) share + "% of " + f.name() + " (S4) — a political trigger can flip this state.");
                default -> { }
            }
        }
        // S2 movement files demands (citizen-request flavor through the existing request board shape).
        if (stage == IdeologyPressure.Stage.MOVEMENT && random.nextDouble() < 0.3) {
            NpcFactionStore.logFaction(entry, town.dayIndex, "Movement demand: " + IdeologyPressure.movementName(challenger) + " petitions for recognition and a referendum path.");
        }
        // S3 in a Republic: referendum events.
        if (!playerFaction && stage == IdeologyPressure.Stage.PRESSURE && "republic".equalsIgnoreCase(f.governmentId())
                && phase9.openBallots(entry.factionId).stream().noneMatch(b -> "REFERENDUM".equals(b.kind))
                && random.nextDouble() < 0.2) {
            List<String> refOpts = List.of(challenger, f.governmentId().toLowerCase());
            openBallot(entry, f, "REFERENDUM", "Referendum: should " + f.name() + " adopt " + challenger + " as its government?",
                    refOpts, "", blocsForOptions(refOpts, citizens.size(), share / 100.0, entry));
        }
        // S4 flip: NPC factions only — flipEligible hard-blocks player factions inside the math itself.
        if (!playerFaction && IdeologyPressure.flipEligible(share, town.dayIndex - entry.lastLeadershipDay <= 2 || !entry.civilWarWith.isBlank(), false)) {
            if (random.nextBoolean()) {
                factions.setGovernment(f.id(), challenger);
                entry.governmentId = challenger;
                changeLeader(entry, f, "the ideological flip — " + IdeologyPressure.movementName(challenger) + " takes the state");
                postEvent("ideology", f.name() + " FLIPS to " + challenger + " — a season of pressure, cashed in. The pusher gains a kindred state.");
            } else {
                startCivilWar(entry, f, "the incumbent bloc resisted the " + IdeologyPressure.movementName(challenger) + " flip — ideological civil war");
            }
        }
    }

    /** Ideology view lines: own citizens EXACT; foreign internals espionage-gated (until the espionage wave: S2+ public stages only). */
    public List<String> ideologyLines(Player p, String targetName) {
        List<String> out = new ArrayList<>();
        var mine = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        FactionsHook.FactionInfo target = mine;
        if (targetName != null && !targetName.isBlank()) {
            target = null;
            for (var o : factions.allFactions()) if (o.name().equalsIgnoreCase(targetName)) target = o;
            if (target == null) { out.add("No faction named '" + targetName + "'."); return out; }
        }
        if (target == null) { out.add("You are in no faction."); return out; }
        boolean own = mine != null && mine.id().equals(target.id());
        var entry = sympathyEntry(target, !phase9.isNpcFaction(target.id().toString()));
        if (entry == null) { out.add(target.name() + " has no tracked citizen sympathy yet."); return out; }
        String access = mine == null ? "" : effectiveAccessLevel(mine.id(), target.id());
        boolean spyAccess = access != null && !access.isBlank() && !access.equals("NONE");
        if (!own && !spyAccess) {
            // Foreign internals are espionage-gated: only PUBLIC stages (S2+) show until the espionage wave.
            String challenger = IdeologyPressure.leadingChallenger(entry.sympathy, target.governmentId());
            double share = challenger.isBlank() ? 0 : IdeologyPressure.shareOf(entry.sympathy, challenger);
            var stage = IdeologyPressure.stageFor(share);
            if (stage.ordinal() >= IdeologyPressure.Stage.MOVEMENT.ordinal())
                out.add(target.name() + " (foreign — public reporting only): " + IdeologyPressure.movementName(challenger) + " is a public movement there (S2+). Exact internals need espionage access.");
            else out.add(target.name() + " (foreign): no public movement reported. Exact internals are espionage-gated — your access: " + (access == null || access.isBlank() ? "seam unavailable" : access) + ".");
            return out;
        }
        out.add("Ideology in " + target.name() + " (government " + target.governmentId() + (own ? ", your citizens — exact" : ", via espionage access " + access) + "):");
        var sorted = new ArrayList<>(entry.sympathy.entrySet());
        sorted.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        for (var e : sorted) out.add("  " + e.getKey() + ": " + Math.round(e.getValue() * 10.0) / 10.0 + "%"
                + (e.getKey().equalsIgnoreCase(target.governmentId()) ? " (incumbent)" : " — " + IdeologyPressure.movementName(e.getKey())));
        String challenger = IdeologyPressure.leadingChallenger(entry.sympathy, target.governmentId());
        if (!challenger.isBlank()) {
            double share = IdeologyPressure.shareOf(entry.sympathy, challenger);
            out.add("Leading challenger: " + IdeologyPressure.movementName(challenger) + " at " + Math.round(share * 10.0) / 10.0
                    + "% — stage " + IdeologyPressure.effectiveStage(share, !phase9.isNpcFaction(target.id().toString()))
                    + (!phase9.isNpcFaction(target.id().toString()) ? "" : " (player faction: stages stop at S3 — its government can NEVER be flipped by pressure, §26 hard rule)"));
        }
        out.add("Defenses: counter-propaganda " + (long) entry.counterPropagandaPerDay + "/day · border controls " + (entry.borderControls ? "ON (vectors cut, trade costs)" : "off")
                + " · censorship " + (entry.censorship ? "ON" + (target.governmentId().equalsIgnoreCase("republic") ? " (LIBERTY COST: citizen strike risk rises while active)" : "") : "off"));
        for (String c : entry.campaigns) out.add("  Incoming campaign: from faction " + c.split("\\|")[0].substring(0, 8) + "… pushing " + c.split("\\|")[1] + " via " + c.split("\\|")[2] + " (existence is secret unless exposed — shown here because this is the target's own book)");
        return out;
    }

    /** Politics overview lines for a faction (hub politics page + /npc politics parity). */
    public List<String> politicsLines(Player p) {
        List<String> out = new ArrayList<>();
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) { out.add("You are in no faction."); return out; }
        var entry = phase9.npcFaction(f.id().toString());
        if (entry == null) {
            out.add(f.name() + " is a player faction — its politics run under Factions' own government rules.");
            out.addAll(ideologyLines(p, null));
            out.addAll(influenceLines(f)); // §89
            return out;
        }
        out.add(f.name() + " (" + entry.governmentId + ") · control " + entry.control + " · leader " + (entry.leaderName.isBlank() ? "(founder)" : entry.leaderName)
                + " · persona " + (entry.persona.isBlank() ? "—" : entry.persona) + " · succession by " + PoliticsMath.successionMechanism(entry.governmentId));
        if (!entry.founderMemorial.isBlank()) out.add("Founder memorial: " + entry.founderMemorial);
        out.add("Alliances: " + (entry.alliances.isEmpty() ? "none" : String.join("; ", entry.alliances)));
        out.add("Civil war: " + (entry.civilWarWith.isBlank() ? "none" : "at war with " + entry.civilWarWith + " since day " + entry.civilWarSinceDay + ", exhaustion " + Math.round(entry.warExhaustion * 100) + "%")
                + " · split meter " + Math.round(entry.splitMeter * 100) + "%");
        out.add("Opposition funding on the books: " + (long) entry.supportFunding + (entry.supportFunder.isBlank() ? "" : " (last funder recorded — attribution is a grievance risk)"));
        for (String pr : entry.proposals) out.add("Proposal: " + pr);
        out.add("— Ballots —");
        out.addAll(ballotLines(p));
        out.add("— Ideology —");
        out.addAll(ideologyLines(p, null));
        out.addAll(influenceLines(f)); // §89
        for (int i = Math.max(0, entry.log.size() - 6); i < entry.log.size(); i++) out.add("· " + entry.log.get(i));
        return out;
    }

    // ------------------------------------------------------------ §25.11 espionage runtime

    private boolean espOn() { return plugin.getConfig().getBoolean("espionage.enabled", true); }

    /** Current cover access of one agent (deepens with days planted; OBSERVE deepens faster — see espionageDaily). */
    public EspionageMath.Access accessOf(NpcRecord agent) {
        if (agent == null || !agent.isAgent()) return EspionageMath.Access.NONE;
        return EspionageMath.accessForDays(agent.coverDays(),
                plugin.getConfig().getInt("espionage.worker-after-days", 7),
                plugin.getConfig().getInt("espionage.officer-after-days", 21));
    }

    /** All live citizen agents run by a handler faction. */
    public List<NpcRecord> agentsOf(UUID handlerFactionId) {
        List<NpcRecord> out = new ArrayList<>();
        for (NpcRecord r : records.values())
            if (r.isAgent() && r.coverHandler().equals(handlerFactionId.toString())
                    && r.state() != NpcState.DEAD && r.state() != NpcState.QUIT) out.add(r);
        return out;
    }

    /** Citizen-agent access of viewer inside target (this wave's layer only) — name form, NONE when no agents. */
    public String agentAccessLevel(UUID viewerFaction, UUID targetFaction) {
        EspionageMath.Access best = EspionageMath.Access.NONE;
        if (viewerFaction != null && targetFaction != null)
            for (NpcRecord r : agentsOf(viewerFaction))
                if (r.coverTarget().equals(targetFaction.toString())) best = EspionageMath.Access.best(best, accessOf(r));
        return best.name();
    }

    /** Effective access: the DEEPER of Factions' player infiltrators and this wave's citizen agents. */
    public String effectiveAccessLevel(UUID viewerFaction, UUID targetFaction) {
        EspionageMath.Access a = EspionageMath.Access.parse(agentAccessLevel(viewerFaction, targetFaction));
        EspionageMath.Access b = factions.available()
                ? EspionageMath.Access.parse(factions.espionageAccessLevel(viewerFaction, targetFaction))
                : EspionageMath.Access.NONE;
        return EspionageMath.Access.best(a, b).name();
    }

    /**
     * Crown 1.1.0 contract (§C3): public espionageFogWidth(UUID, UUID) -> double,
     * read reflectively by Crown's NpcsHook. Narrowed by the viewer's effective
     * espionage access in the target; negative = no data (Crown falls back to its config fog).
     */
    public double espionageFogWidth(UUID viewerFaction, UUID targetFaction) {
        if (!espOn() || viewerFaction == null || targetFaction == null) return -1;
        return EspionageMath.fogWidth(EspionageMath.Access.parse(effectiveAccessLevel(viewerFaction, targetFaction)),
                plugin.getConfig().getDouble("espionage.fog-width-resident", 25),
                plugin.getConfig().getDouble("espionage.fog-width-worker", 15),
                plugin.getConfig().getDouble("espionage.fog-width-officer", 7));
    }

    /** Amplifier a BOOST agent lends a funded ideology campaign from src into dst (1.0 = no agent boost). */
    public double campaignBoostMult(UUID srcId, UUID dstId) {
        double mult = 1.0;
        for (NpcRecord r : agentsOf(srcId))
            if (r.coverTarget().equals(dstId.toString()) && "BOOST".equals(r.coverMission()))
                mult = Math.max(mult, EspionageMath.boostMultiplier(accessOf(r),
                        plugin.getConfig().getDouble("espionage.boost-bonus-per-depth", 0.25)));
        return mult;
    }

    /** Leader/officer gate for espionage surfaces (Factions rank; graduated NPC-faction leaders count). */
    public boolean spyOfficer(Player p, FactionsHook.FactionInfo f) {
        if (p == null || f == null) return false;
        if (f.leader() != null && f.leader().equals(p.getUniqueId())) return true;
        var entry = phase9.npcFaction(f.id().toString());
        if (entry != null && entry.leaderPlayer.equals(p.getUniqueId().toString())) return true;
        String rank = factions.available() ? factions.rankOf(f.id(), p.getUniqueId()) : null;
        return PoliticsMath.rankLevel(rank == null ? "" : rank) >= 2;
    }

    private FactionsHook.FactionInfo factionByName(String name) {
        if (!factions.available() || name == null) return null;
        for (var o : factions.allFactions()) if (o.name().equalsIgnoreCase(name)) return o;
        return null;
    }

    private boolean directorControlled(UUID factionId) {
        var e = phase9.npcFaction(factionId.toString());
        return e != null && e.control == ContributionMath.Control.DIRECTOR;
    }

    /** Re-home a citizen record into a faction (the migration machinery's move, immediate): owner, anchor, bed cleared. */
    private void rehome(NpcRecord r, FactionsHook.FactionInfo dest) {
        despawn(r);
        r.setOwnerType(OwnerType.FACTION);
        r.setOwnerId(dest.id().toString());
        if (towns.enabled()) r.setTownId(towns.pickMigrationTown(dest.id())); // §36 town landing
        r.setBedRef("");
        r.setUnpaidDays(0);
        if (dest.hasHome()) {
            Location home = new Location(Bukkit.getWorld(dest.homeWorld()), dest.homeX(), dest.homeY(), dest.homeZ());
            r.setAnchorRef(BuildEngine.locRef(home));
            r.setZoneRef(BuildEngine.locRef(home));
        }
        if (r.state() == NpcState.DISABLED) r.setState(NpcState.ACTIVE);
        spawn(r);
    }

    private void clearCover(NpcRecord r) {
        r.setCoverHandler(""); r.setCoverTarget(""); r.setCoverMission("");
        r.setCoverPlantedDay(-1); r.setCoverDays(0); r.setCoverTurned(false);
    }

    /**
     * Plant a citizen agent: recruited from the handler's own citizens and
     * PHYSICALLY moved into the target — the record lives in the target's
     * population (it eats, is paid and can die there) with cover state on
     * the record. Player agents are NOT duplicated here: they ride
     * Factions' infiltrator system; this is the citizen network.
     */
    public String plantAgent(Player p, String citizenName, String targetName) {
        if (!espOn()) return "Espionage is disabled in config.";
        var handler = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (handler == null) return "You need a faction to run agents from.";
        if (!spyOfficer(p, handler)) return "Espionage is leader/officer business.";
        var target = factionByName(targetName);
        if (target == null) return "No faction named '" + targetName + "'.";
        if (target.id().equals(handler.id())) return "Plant an agent in your own faction? Your citizens already live there.";
        if (!target.hasHome()) return target.name() + " has no home to plant an agent into.";
        NpcRecord agent = null;
        for (NpcRecord r : citizensOf(handler.id()))
            if (r.name().equalsIgnoreCase(citizenName) && r.kind() == NpcKind.CITIZEN && !r.isAgent()
                    && r.state() == NpcState.ACTIVE && !isChild(r)) { agent = r; break; }
        if (agent == null) return "No available citizen named '" + citizenName + "' in your faction (active, adult, not already an agent).";
        agent.setCoverHandler(handler.id().toString());
        agent.setCoverTarget(target.id().toString());
        agent.setCoverMission("OBSERVE");
        agent.setCoverPlantedDay(town.dayIndex);
        agent.setCoverDays(0);
        agent.setCoverTurned(false);
        rehome(agent, target);
        plugin.getLogger().info("Espionage: " + handler.name() + " planted citizen agent " + agent.name() + " in " + target.name() + ".");
        save();
        return null;
    }

    /** Recall an agent home (voluntary end of cover). */
    public String recallAgent(Player p, String citizenName) {
        var handler = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (handler == null) return "You are in no faction.";
        if (!spyOfficer(p, handler)) return "Espionage is leader/officer business.";
        for (NpcRecord r : agentsOf(handler.id())) {
            if (!r.name().equalsIgnoreCase(citizenName)) continue;
            clearCover(r);
            rehome(r, handler);
            save();
            return null;
        }
        return "No agent of yours named '" + citizenName + "'.";
    }

    /** Assign an agent's mission. NO assassination exists in the vocabulary — the enum is closed. */
    public String setAgentMission(Player p, String citizenName, String missionName) {
        var handler = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (handler == null) return "You are in no faction.";
        if (!spyOfficer(p, handler)) return "Espionage is leader/officer business.";
        var mission = EspionageMath.Mission.parse(missionName);
        if (mission == null) return "Missions: observe | steal-funds | steal-documents | sabotage | boost. (There is no assassination mission — observation, theft, sabotage, influence only.)";
        for (NpcRecord r : agentsOf(handler.id())) {
            if (!r.name().equalsIgnoreCase(citizenName)) continue;
            var target = factions.byId(UUID.fromString(r.coverTarget()));
            boolean targetPlayer = target != null && !phase9.isNpcFaction(target.id().toString());
            if (!EspionageMath.directorAllowed(mission, directorControlled(handler.id()), targetPlayer))
                return "DIRECTOR NEVER: a Director-run faction's agents only OBSERVE player factions — steal/sabotage/boost against players is refused by construction (§25.11).";
            r.setCoverMission(mission.name());
            save();
            return null;
        }
        return "No agent of yours named '" + citizenName + "'.";
    }

    /** On-demand report pull (config cooldown per handler→target): files a full report set from the deepest agent. */
    public String demandReport(Player p, String targetName) {
        var handler = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (handler == null) return "You are in no faction.";
        if (!spyOfficer(p, handler)) return "Espionage is leader/officer business.";
        var target = factionByName(targetName);
        if (target == null) return "No faction named '" + targetName + "'.";
        NpcRecord best = null;
        for (NpcRecord r : agentsOf(handler.id()))
            if (r.coverTarget().equals(target.id().toString())
                    && (best == null || accessOf(r).depth() > accessOf(best).depth())) best = r;
        if (best == null) return "No agent of yours inside " + target.name() + ".";
        String key = handler.id() + "|" + target.id();
        long last = esp.lastDemandDay.getOrDefault(key, -1000L);
        if (town.dayIndex - last < plugin.getConfig().getInt("espionage.report-cooldown-days", 1))
            return "Your agent needs time to compile — on-demand reports cool down for " + plugin.getConfig().getInt("espionage.report-cooldown-days", 1) + " day(s). The daily cycle files reports regardless.";
        esp.lastDemandDay.put(key, town.dayIndex);
        for (String topic : EspionageMath.topicsFor(accessOf(best))) fileReport(best, target, topic);
        save();
        return null;
    }

    /** Fund (or stop) counter-intelligence sweeps for the caller's own faction: treasury/day, resolved on the daily cycle. */
    public String fundSweep(Player p, double perDay) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) return "You are in no faction.";
        if (!spyOfficer(p, f)) return "Sweep funding is leader/officer business.";
        if (perDay <= 0) esp.sweepFunding.remove(f.id().toString());
        else esp.sweepFunding.put(f.id().toString(), perDay);
        save();
        return null;
    }

    private int stockpileUnits(UUID factionId) {
        Map<String, String> store = town.storeFor(factionKey(factionId));
        int units = 0;
        for (String key : List.of("food", "material")) {
            Inventory inv = BuildEngine.chestInventoryAt(store.getOrDefault(key, ""));
            if (inv == null) continue;
            for (ItemStack it : inv.getContents()) if (it != null) units += it.getAmount();
        }
        return units;
    }

    private int guardsOf(UUID factionId) {
        int n = 0;
        for (NpcRecord r : citizensOf(factionId)) if (r.role() == NpcRole.GUARD && r.state() == NpcState.ACTIVE) n++;
        return n;
    }

    /** Remove up to n items from a faction store chest (sabotage sink — items are destroyed, never moved to the handler). */
    private int removeStock(UUID factionId, String storeKey, int n) {
        Map<String, String> store = town.storeFor(factionKey(factionId));
        Inventory inv = BuildEngine.chestInventoryAt(store.getOrDefault(storeKey, ""));
        if (inv == null || n <= 0) return 0;
        int removed = 0;
        for (int i = 0; i < inv.getSize() && removed < n; i++) {
            ItemStack it = inv.getItem(i);
            if (it == null) continue;
            int take = Math.min(n - removed, it.getAmount());
            it.setAmount(it.getAmount() - take);
            if (it.getAmount() <= 0) inv.setItem(i, null);
            removed += take;
        }
        return removed;
    }

    /** File one banded report from an agent on a topic. Turned agents file FALSE reports (internal flag only). */
    private void fileReport(NpcRecord agent, FactionsHook.FactionInfo tf, String topic) {
        var access = accessOf(agent);
        if (!EspionageMath.topicsFor(access).contains(topic) && !"DOCUMENTS".equals(topic)) return;
        EspionageStore.ReportEntry e = new EspionageStore.ReportEntry();
        e.id = esp.nextReportId();
        e.handler = agent.coverHandler();
        e.target = tf.id().toString();
        e.agentId = agent.id().toString();
        e.agentName = agent.name();
        e.access = access.name();
        e.topic = topic;
        e.day = town.dayIndex;
        e.falseReport = agent.coverTurned();
        double value = 0, width = 0;
        switch (topic) {
            case "PUBLIC" -> {
                value = citizensOf(tf.id()).size();
                e.detail = tf.name() + " (" + tf.governmentId() + ") — public facts: " + (long) value + " citizens, "
                        + tf.claimCount() + " claims, tier " + tierOf(tf.id()) + ". Public facts are exact.";
            }
            case "TREASURY" -> {
                value = tf.treasuryBalance();
                width = EspionageMath.bandWidth(value, access,
                        plugin.getConfig().getDouble("espionage.band-percent-worker", 0.30),
                        plugin.getConfig().getDouble("espionage.band-percent-officer", 0.15));
                e.detail = "Treasury band of " + tf.name() + " (banded, never exact above RESIDENT).";
            }
            case "STOCKPILE" -> {
                value = stockpileUnits(tf.id());
                width = EspionageMath.bandWidth(value, access,
                        plugin.getConfig().getDouble("espionage.band-percent-worker", 0.30),
                        plugin.getConfig().getDouble("espionage.band-percent-officer", 0.15));
                e.detail = "Stockpile level of " + tf.name() + " (food + material stores, banded).";
            }
            case "GARRISON" -> {
                value = guardsOf(tf.id()) + (factions.available() ? factions.activeSoldiers(tf.id()) : 0);
                width = EspionageMath.bandWidth(value, access,
                        plugin.getConfig().getDouble("espionage.band-percent-worker", 0.30),
                        plugin.getConfig().getDouble("espionage.band-percent-officer", 0.15));
                e.detail = "Garrison strength of " + tf.name() + " (posted guards + active soldiers, banded).";
            }
            case "IDEOLOGY_FAITH" -> {
                var entry = sympathyEntry(tf, !phase9.isNpcFaction(tf.id().toString()));
                String challenger = entry == null ? "" : IdeologyPressure.leadingChallenger(entry.sympathy, tf.governmentId());
                value = entry == null || challenger.isBlank() ? 0 : IdeologyPressure.shareOf(entry.sympathy, challenger);
                width = EspionageMath.bandWidth(Math.max(10, value), access,
                        plugin.getConfig().getDouble("espionage.band-percent-worker", 0.30),
                        plugin.getConfig().getDouble("espionage.band-percent-officer", 0.15));
                String faithName = faith.available() ? faith.majorityFaithOf(tf.id()) : "";
                e.detail = "Internal state of " + tf.name() + ": leading movement "
                        + (challenger.isBlank() ? "none" : IdeologyPressure.movementName(challenger) + " (" + challenger + ")")
                        + " sympathy banded below; majority faith " + (faithName.isBlank() ? "none recorded" : faithName) + ".";
            }
            case "DOCUMENTS" -> {
                List<String> wars = new ArrayList<>();
                if (factions.available()) for (var o : factions.allFactions())
                    if (!o.id().equals(tf.id()) && factions.atWarBetween(tf.id(), o.id())) wars.add(o.name());
                List<String> ballots = new ArrayList<>();
                for (var b : phase9.openBallots(tf.id().toString())) ballots.add(b.kind + ": " + b.question);
                // §90: bribe-ledger peek + press-burial proof ride the DOCUMENTS rail.
                List<String> ledger = new ArrayList<>();
                for (var b : town.bribes)
                    if (tf.id().toString().equals(String.valueOf(b.get("faction-id")))
                            && "ACTIVE".equals(b.get("state")))
                        ledger.add(b.get("company") + " (CEO " + b.get("ceo") + ") -> " + b.get("official")
                                + " for " + b.get("favour"));
                List<String> burials = new ArrayList<>();
                for (var o : outletsOf(tf.id())) {
                    int buried = ((Number) o.getOrDefault("buried", 0)).intValue();
                    if (buried > 0) {
                        burials.add(o.get("name") + " (editor " + o.get("editor-name") + ") buried " + buried + " stor"
                                + (buried == 1 ? "y" : "ies"));
                        o.put("credibility", PressMath.credibilityAfter(numOf(o, "credibility"), "burial-proven", 0));
                        o.put("buried", 0);
                    }
                }
                e.detail = "Stolen documents from " + tf.name() + " — war plans: "
                        + (wars.isEmpty() ? "at war with no one" : "at war with " + String.join(", ", wars))
                        + "; open ballot intentions: " + (ballots.isEmpty() ? "no open ballots" : String.join("; ", ballots))
                        + "; bribe ledger: " + (ledger.isEmpty() ? "clean" : String.join("; ", ledger))
                        + "; press burials proven: " + (burials.isEmpty() ? "none" : String.join("; ", burials)) + ".";
            }
            default -> { return; }
        }
        if (e.falseReport && width >= 0 && !"PUBLIC".equals(topic) && !"DOCUMENTS".equals(topic)) {
            double w = width > 0 ? width : Math.max(1, value * 0.15);
            double[] fb = EspionageMath.falseBand(value, w);
            e.bandLow = fb[0]; e.bandHigh = fb[1]; e.width = w;
        } else {
            double[] b = EspionageMath.band(value, width);
            e.bandLow = b[0]; e.bandHigh = b[1]; e.width = width;
        }
        esp.reports.add(e);
    }

    /** A caught agent: TURNED (double agent — stays, feeds false reports) or EXPOSED (Justice record + expelled home). */
    private void caughtAgent(NpcRecord agent, FactionsHook.FactionInfo target, String how) {
        if (!agent.coverTurned() && random.nextDouble() < plugin.getConfig().getDouble("espionage.turned-chance", 0.35)) {
            agent.setCoverTurned(true);
            var te = phase9.npcFaction(target.id().toString());
            if (te != null) NpcFactionStore.logFaction(te, town.dayIndex,
                    "Counter-intelligence: a foreign agent was TURNED in a " + how + " and now feeds false reports home.");
            plugin.getLogger().info("Espionage: agent " + agent.name() + " in " + target.name() + " was TURNED (" + how + ").");
            return;
        }
        exposeAgent(agent, target, how);
    }

    /** Exposure: Justice offense record under the TARGET's law, grievance, and the agent is expelled home. */
    private void exposeAgent(NpcRecord agent, FactionsHook.FactionInfo target, String how) {
        var handler = factions.byId(UUID.fromString(agent.coverHandler()));
        String offenseId = plugin.getConfig().getString("espionage.justice-offense", "espionage");
        String recId = justice.recordOffense(target.id(), "npc:" + agent.id(), agent.name(), offenseId);
        town.grievances.add(target.id() + "|" + agent.coverHandler() + "|" + System.currentTimeMillis());
        postEvent("espionage", "SPY EXPOSED in " + target.name() + ": " + agent.name() + ", run by "
                + (handler == null ? "a foreign handler" : handler.name()) + ", was caught (" + how + ") and expelled home"
                + (recId.isBlank()
                    ? (justice.available() ? " — no '" + offenseId + "' article stands in " + target.name() + "'s law code, so Justice holds no record (no crime without a law; see SPEC §28.18 remainder)."
                                             : " — ArgutusJustice is absent, so the record lives in NPCs' ledger only.")
                    : " — Justice offense record " + recId + " stands under " + target.name() + "'s law."));
        clearCover(agent);
        if (handler != null) rehome(agent, handler);
    }

    /** Daily espionage pass: deepening, reports, mission resolution, exposure rolls, sweeps. Called from runDaily. */
    public void espionageDaily() {
        if (!espOn() || !factions.available()) return;
        esp.prune(town.dayIndex, plugin.getConfig().getInt("espionage.report-retention-days", 30));
        // --- agents: deepen, act, report, risk exposure ---
        for (NpcRecord agent : new ArrayList<>(records.values())) {
            if (!agent.isAgent() || agent.state() == NpcState.DEAD || agent.state() == NpcState.QUIT) continue;
            var target = factions.byId(UUID.fromString(agent.coverTarget()));
            var handler = factions.byId(UUID.fromString(agent.coverHandler()));
            if (target == null || handler == null) { clearCover(agent); continue; }
            agent.setCoverDays(agent.coverDays() + 1);
            var mission = EspionageMath.Mission.parse(agent.coverMission());
            if (mission == null) mission = EspionageMath.Mission.OBSERVE;
            // Director NEVER, enforced on the cycle too (a mission set before a control change cannot run offensively).
            if (!EspionageMath.directorAllowed(mission, directorControlled(handler.id()),
                    !phase9.isNpcFaction(target.id().toString()))) mission = EspionageMath.Mission.OBSERVE;
            switch (mission) {
                case OBSERVE -> agent.setCoverDays(agent.coverDays()
                        + plugin.getConfig().getInt("espionage.observe-deepen-bonus-days", 1));
                case STEAL_FUNDS -> {
                    double amount = EspionageMath.stealAmount(target.treasuryBalance(),
                            plugin.getConfig().getDouble("espionage.steal-percent", 0.02),
                            plugin.getConfig().getDouble("espionage.steal-cap", 200));
                    if (amount > 0 && factions.treasuryWithdraw(target.id(), amount)) {
                        factions.treasuryDeposit(handler.id(), amount); // a TRANSFER — the ledger balances
                        if (random.nextDouble() < plugin.getConfig().getDouble("espionage.steal-attribution-chance", 0.25)) {
                            town.grievances.add(target.id() + "|" + handler.id() + "|" + System.currentTimeMillis());
                            postEvent("espionage", "Coins are missing from " + target.name() + "'s treasury — the trail points at "
                                    + handler.name() + ". A grievance is recorded (theft by agent, attribution roll).");
                        }
                    }
                }
                case STEAL_DOCUMENTS -> fileReport(agent, target, "DOCUMENTS");
                case SABOTAGE -> {
                    int stock = stockpileUnits(target.id());
                    int loss = EspionageMath.sabotageLoss(stock,
                            plugin.getConfig().getDouble("espionage.sabotage-percent", 0.10),
                            plugin.getConfig().getInt("espionage.sabotage-cap-items", 64));
                    int removed = removeStock(target.id(), "material", loss);
                    if (removed < loss) removed += removeStock(target.id(), "food", loss - removed);
                    if (removed > 0 && random.nextDouble() < plugin.getConfig().getDouble("espionage.sabotage-fire-chance", 0.20)) {
                        int burned = removeStock(target.id(), "food", Math.min(removed, plugin.getConfig().getInt("espionage.sabotage-cap-items", 64)));
                        postEvent("espionage", "FIRE in " + target.name() + "'s stores — sabotage is suspected; "
                                + (removed + burned) + " items are gone (bounded loss, fire-risk roll).");
                    }
                }
                case BOOST -> {
                    var entry = sympathyEntry(target, !phase9.isNpcFaction(target.id().toString()));
                    if (entry != null) {
                        double drift = plugin.getConfig().getDouble("espionage.boost-drift-percent", 0.4)
                                * EspionageMath.boostMultiplier(accessOf(agent),
                                        plugin.getConfig().getDouble("espionage.boost-bonus-per-depth", 0.25));
                        entry.sympathy = IdeologyPressure.applyDrift(entry.sympathy, handler.governmentId().toLowerCase(), drift);
                    }
                    // Faith proselytizing pressure: the agent's own faith, whispered to one neighbor at a time.
                    if (!agent.faith().isBlank() && random.nextDouble() < plugin.getConfig().getDouble("espionage.faith-convert-chance", 0.10)) {
                        for (NpcRecord c : citizensOf(target.id())) {
                            if (c.id().equals(agent.id()) || c.faith().equals(agent.faith())) continue;
                            c.setFaith(agent.faith());
                            break;
                        }
                    }
                }
            }
            // Daily report: one topic per day, rotating through what the access level may see.
            var topics = EspionageMath.topicsFor(accessOf(agent));
            if (!topics.isEmpty()) {
                String topic = topics.get((int) Math.floorMod(town.dayIndex + agent.id().hashCode(), topics.size()));
                fileReport(agent, target, topic);
            }
            // Exposure roll for the day's work.
            double base = switch (mission) {
                case OBSERVE -> plugin.getConfig().getDouble("espionage.exposure-observe", 0.02);
                case STEAL_FUNDS -> plugin.getConfig().getDouble("espionage.exposure-steal-funds", 0.10);
                case STEAL_DOCUMENTS -> plugin.getConfig().getDouble("espionage.exposure-steal-documents", 0.08);
                case SABOTAGE -> plugin.getConfig().getDouble("espionage.exposure-sabotage", 0.15);
                case BOOST -> plugin.getConfig().getDouble("espionage.exposure-boost", 0.06);
            };
            double chance = EspionageMath.exposureChance(base, EspionageMath.defenseMultiplier(guardsOf(target.id()),
                    plugin.getConfig().getDouble("espionage.exposure-per-guard", 0.01)));
            if (random.nextDouble() < chance) caughtAgent(agent, target, "mission exposure");
        }
        // --- counter-intelligence sweeps: funded factions hunt foreign agents resident in them ---
        for (var f : factions.allFactions()) {
            double perDay = esp.sweepFunding.getOrDefault(f.id().toString(), 0.0);
            if (perDay <= 0) continue;
            if (!factions.treasuryWithdraw(f.id(), perDay)) { esp.sweepFunding.remove(f.id().toString()); continue; }
            int guards = guardsOf(f.id());
            int investigators = 0;
            for (NpcRecord c : citizensOf(f.id())) if (!isChild(c) && c.education() > 0) investigators++;
            double chance = EspionageMath.sweepCatchChance(guards, investigators,
                    plugin.getConfig().getDouble("espionage.sweep-base-per-staff", 0.04),
                    f.governmentId().equalsIgnoreCase("technocracy"),
                    plugin.getConfig().getDouble("espionage.technocracy-surveillance-mult", 1.5),
                    f.governmentId().equalsIgnoreCase("fascist"),
                    plugin.getConfig().getDouble("espionage.fascist-loyalty-bonus", 0.10),
                    plugin.getConfig().getDouble("espionage.sweep-catch-cap", 0.85));
            for (NpcRecord agent : new ArrayList<>(records.values())) {
                if (!agent.isAgent() || !agent.coverTarget().equals(f.id().toString())) continue;
                if (random.nextDouble() < chance) caughtAgent(agent, f, "counter-intelligence sweep");
            }
        }
    }

    /** Espionage page lines (hub + /npc spy parity): the HANDLER's agents + reports + own sweep funding. Secrets stay with the handler. */
    public List<String> espionageLines(Player p) {
        List<String> out = new ArrayList<>();
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) { out.add("You are in no faction."); return out; }
        if (!spyOfficer(p, f)) { out.add("Espionage is leader/officer business — this page is closed to your rank."); return out; }
        out.add("Espionage — " + f.name() + " (your network; reports are yours alone, banded, never exact above RESIDENT):");
        var agents = agentsOf(f.id());
        if (agents.isEmpty()) out.add("  No citizen agents planted. Plant one: /npc spy plant <citizen> <target faction>");
        for (NpcRecord a : agents) {
            var t = factions.byId(UUID.fromString(a.coverTarget()));
            out.add("  " + a.name() + " → " + (t == null ? a.coverTarget() : t.name()) + " · access " + accessOf(a)
                    + " · mission " + (a.coverMission().isBlank() ? "OBSERVE" : a.coverMission())
                    + " · planted day " + a.coverPlantedDay() + " (" + a.coverDays() + " days in cover)");
        }
        out.add("  Factions infiltrator access (player agents) combines with the above — effective access is the deeper of the two.");
        out.add("  Counter-intelligence: your sweep funding is " + (long) (double) esp.sweepFunding.getOrDefault(f.id().toString(), 0.0)
                + "/day; foreign agents resident here face your guards (" + guardsOf(f.id()) + " posted).");
        out.addAll(reportLines(p));
        return out;
    }

    /** Reports for the HANDLER faction only — other factions never see them (there is no other reader of this store). */
    public List<String> reportLines(Player p) {
        List<String> out = new ArrayList<>();
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) { out.add("You are in no faction."); return out; }
        if (!spyOfficer(p, f)) { out.add("Reports are secrets — leader/officer eyes only."); return out; }
        var mine = esp.reportsFor(f.id().toString());
        if (mine.isEmpty()) { out.add("Reports: none filed yet — agents report on the daily cycle, or pull one: /npc spy report <faction>"); return out; }
        out.add("Reports (newest first; bands widen as reports age — stale intel is wide intel):");
        for (int i = mine.size() - 1; i >= 0 && i >= mine.size() - 12; i--) {
            var e = mine.get(i);
            var t = factions.byId(UUID.fromString(e.target));
            int age = (int) Math.max(0, town.dayIndex - e.day);
            double w = EspionageMath.decayedWidth(e.width, age,
                    plugin.getConfig().getDouble("espionage.band-decay-fraction-per-day", 0.05));
            boolean stale = EspionageMath.stale(age, plugin.getConfig().getInt("espionage.report-stale-days", 7));
            String band = e.width <= 0 && !"DOCUMENTS".equals(e.topic) ? String.format("%.0f", e.bandLow)
                    : String.format("%.0f–%.0f", Math.max(0, (e.bandLow + e.bandHigh) / 2 - w), (e.bandLow + e.bandHigh) / 2 + w);
            out.add("  [" + e.id + " · day " + e.day + (stale ? " · STALE" : "") + "] " + e.topic + " on "
                    + (t == null ? e.target : t.name()) + " via " + e.agentName + " (" + e.access + "): " + e.detail + " Band: " + band + ".");
        }
        return out;
    }

    /** Console/RCON status (house pattern): counts only — report contents are handler secrets even here. */
    public List<String> spyStatusLines() {
        List<String> out = new ArrayList<>();
        out.add("Espionage (§25.11): " + (espOn() ? "enabled" : "DISABLED in config")
                + " · Justice hook " + (justice.available() ? "live" : "absent"));
        if (factions.available()) for (var f : factions.allFactions()) {
            int outN = agentsOf(f.id()).size();
            int inN = 0;
            for (NpcRecord r : records.values()) if (r.isAgent() && r.coverTarget().equals(f.id().toString())) inN++;
            out.add("  " + f.name() + ": agents out " + outN + " · foreign agents resident " + inN
                    + " · reports held " + esp.reportsFor(f.id().toString()).size()
                    + " · sweep funding " + (long) (double) esp.sweepFunding.getOrDefault(f.id().toString(), 0.0) + "/day");
        }
        return out;
    }

    // ---------- Director surfaces data (hub + text parity) ----------

    /** §44 (1.5.9): "<town> ON · <town> OFF" for every town of a faction — the per-city AI states, one line. */
    private String townAiSummary(UUID factionId) {
        var ts = towns.townsOf(factionId);
        if (ts.isEmpty()) return "(no towns)";
        List<String> parts = new ArrayList<>();
        for (var t : ts) parts.add(t.name + " " + (t.aiEnabled ? "ON" : "OFF"));
        return String.join(" · ", parts);
    }

    public List<String> directorPanelLines(FactionsHook.FactionInfo f) {
        List<String> out = new ArrayList<>();
        if (phase9.isNpcFaction(f.id().toString())) {
            var e = phase9.npcFaction(f.id().toString());
            out.add(f.name() + " — NPC faction · control " + e.control + " · stage " + e.stage + " · founded day " + e.foundedDay);
            var dash = dashboardFor(f, true);
            out.add("Citizens " + dash.citizens() + "/" + handicap().citizenCap() + " · claims " + dash.claims() + "/" + dash.claimCap()
                    + " · food " + dash.foodDays() + "d · beds " + dash.beds() + " · unemployed " + dash.unemployed());
            out.add("Faction AI by town (§44): " + townAiSummary(f.id()) + " — admin: /npc director ai <town> on|off");
            for (int i = Math.max(0, e.log.size() - 8); i < e.log.size(); i++) out.add("· " + e.log.get(i));
            // §67 addendum 3 (1.5.28, FA-12): the latest-8 window is labelled, never silent.
            if (e.log.size() > 8) out.add("· … and " + (e.log.size() - 8) + " earlier entries (this panel shows the latest 8)");
            return out;
        }
        var e = phase9.directorFor(f.id().toString());
        var dash = dashboardFor(f, false);
        out.add("Mandate: " + e.mandate + " · Posture: " + e.posture + " · Target: " + (e.populationTarget <= 0 ? "(none)" : e.populationTarget));
        out.add("Budgets: daily " + (long) e.dailyBudgetCap + " · per-action " + (long) e.actionCap
                + " · spent today " + (long) e.spentToday + " · request auto-approve ≤ " + (long) e.requestAutoApproveCap);
        out.add("Auto-plot: " + (e.autoPlot ? "ON" : "OFF") + " · Auto-plan: " + (e.autoPlan ? "ON" : "OFF")
                + " · Auto-chest: " + (e.autoChest ? "ON" : "OFF")
                + " — leader opt-ins, VICEROY only (§25.7 amendment); /npc director autoplot|autoplan|autochest on|off");
        out.add("Terraform: " + (e.terraform ? "ON" : "OFF")
                + " — site prep fells trees + levels slightly in own claims, player builds untouchable (§35); /npc director terraform on|off");
        out.add("Away-work: " + (e.awayWork ? "ON" : "OFF")
                + " — self-running NPCs: anyone nobody watched work today is simulated at the daily cycle (production yields + remote building, §37); /npc director awaywork on|off");
        out.add("Faction AI (§44): per-TOWN switches — " + townAiSummary(f.id())
                + " — OFF silences the Director for that town only (its citizens keep their jobs, wages and food; the capital's switch also gates claims, companies and capital-seated steps); /npc director ai <town> on|off");
        out.add("Dashboard: food " + dash.foodDays() + "d · free beds " + dash.freeBeds() + " · unemployed " + dash.unemployed()
                + " · treasury " + (long) dash.treasury() + " (floor " + (long) dash.reserveFloor() + ")");
        if (!e.lastPauseReason.isBlank()) out.add("Paused: " + e.lastPauseReason);
        out.add("— Briefing —");
        out.addAll(e.briefing.isEmpty() ? List.of("(first briefing lands at the next daily cycle)") : e.briefing);
        out.add("— Claim approval queue (" + e.claimQueue.size() + ") —");
        for (String q : e.claimQueue) out.add("· " + q + " — approve with /npc director approveclaim");
        // §49 (1.5.14): the annex proposal queue — leader approval ONLY; a proposal never executes on its own.
        out.add("— Annex proposals (" + e.annexQueue.size() + ") —");
        for (var t : towns.annexProposals(e)) out.add("· Annex " + (t != null ? t.name : "(town gone — approval drops it)")
                + " — approve with /npc director approveannex, deny with /npc director denyannex");
        out.add("— Activity log —");
        for (int i = Math.max(0, e.activityLog.size() - 8); i < e.activityLog.size(); i++) out.add("· " + e.activityLog.get(i));
        // §67 addendum 3 (1.5.28, FA-12): the latest-8 window points at the full text log.
        if (e.activityLog.size() > 8) out.add("· … and " + (e.activityLog.size() - 8) + " earlier entries — /npc director log prints the full log");
        return out;
    }

    public List<String> npcFactionOverviewLines() {
        List<String> out = new ArrayList<>();
        if (phase9.npcFactions.isEmpty()) { out.add("No NPC factions seeded yet (seeding runs on enable / the daily cycle)."); return out; }
        for (var e : phase9.npcFactions.values()) {
            if (e.factionId.startsWith("shadow:")) continue; // player-faction sympathy book, not an NPC faction
            var f = factions.available() ? factions.byId(UUID.fromString(e.factionId)) : null;
            int pop = f == null ? 0 : citizensOf(f.id()).size();
            out.add(e.name + " (" + e.governmentId + ") · " + e.stage + " · control " + e.control
                    + " · citizens " + pop + " · claims " + (f == null ? "?" : f.claimCount()) + " · origin " + e.origin);
        }
        return out;
    }

    public List<String> directorStatusLines() {
        List<String> out = new ArrayList<>();
        out.add("Phase 9 Director status — day " + town.dayIndex + ", seeded=" + phase9.seeded);
        out.addAll(npcFactionOverviewLines());
        long mandates = phase9.directors.values().stream().filter(d -> d.mandate != FactionDirectorMath.Mandate.OFF).count();
        out.add("Player-faction mandates active: " + mandates + " · state companies: " + phase9.stateCompanies.size());
        out.add("Handicap: claim fraction " + handicap().claimCapFraction() + ", citizen cap " + handicap().citizenCap()
                + ", cadence ×" + handicap().buildCadenceMult() + ", expansion every " + handicap().expansionIntervalDays() + "d");
        out.add("NEVER list enforced by absence: " + (GrowthLoopMath.vocabularyIsClean() ? "vocabulary clean (no war/nationalize/government/dismiss/kill/ballot actions)" : "VOCABULARY VIOLATION"));
        return out;
    }

    /** Leader one-click claim approval: the ONLY path that buys a claim for a player faction. */
    public String approveQueuedClaim(Player leader) {
        var f = factions.available() ? factions.factionOf(leader.getUniqueId()) : null;
        if (f == null || !f.leader().equals(leader.getUniqueId())) return "Only a faction leader can approve claims.";
        var e = phase9.directorFor(f.id().toString());
        if (e.claimQueue.isEmpty()) return "The claim queue is empty.";
        String q = e.claimQueue.get(0);
        String[] parts = q.split(",");
        World w = Bukkit.getWorld(parts[0]);
        if (w == null) { e.claimQueue.remove(0); return "That queued claim's world is gone — dropped from the queue."; }
        Location loc = new Location(w, Integer.parseInt(parts[1]), w.getHighestBlockYAt(Integer.parseInt(parts[1]), Integer.parseInt(parts[2])) + 1, Integer.parseInt(parts[2]));
        double cost = plugin.getConfig().getDouble("npc-faction.claim-cost", 50);
        int cap = factions.claimLimitOf(f.id());
        if (cost > 0 && !factions.treasuryWithdraw(f.id(), cost)) return "Treasury cannot afford the claim cost " + (long) cost + ".";
        var res = factions.claimForFaction(f.id(), loc, cap < 0 ? Integer.MAX_VALUE : cap);
        if (res != FactionsHook.ClaimResult.CLAIMED && res != FactionsHook.ClaimResult.ALREADY_OWNED) {
            if (cost > 0) factions.treasuryDeposit(f.id(), cost);
            return "Claim failed: " + res + " (cost refunded; entry stays queued).";
        }
        e.claimQueue.remove(0);
        NpcFactionStore.logActivity(e, town.dayIndex, "CLAIM_APPROVED", cost, "Leader approved queued claim at " + parts[1] + "," + parts[2], "-", "-");
        save();
        return null;
    }

    /** Undo the newest reversible Director action (posted contract → cancel + refund; queued claim/project → dequeue/cancel). */
    public String undoDirectorAction(Player leader) {
        var f = factions.available() ? factions.factionOf(leader.getUniqueId()) : null;
        if (f == null || !f.leader().equals(leader.getUniqueId())) return "Only the faction leader can undo Director actions.";
        var e = phase9.directorFor(f.id().toString());
        for (int i = e.activityLog.size() - 1; i >= 0; i--) {
            String[] parts = e.activityLog.get(i).split("\\|", 6);
            if (parts.length < 6) continue;
            String kind = parts[4], ref = parts[5];
            if (kind.equals("CONTRACT")) {
                try {
                    UUID ct = UUID.fromString(ref);
                    double cost = Double.parseDouble(parts[2]);
                    if (companies.available() && companies.cancelOpenContract(ct)) {
                        factions.treasuryDeposit(f.id(), cost);
                        e.activityLog.set(i, parts[0] + "|UNDONE|0|Undid contract " + ref + "|-|-");
                        save();
                        return null;
                    }
                } catch (IllegalArgumentException ignored) { }
                return "That contract is no longer open — it cannot be undone.";
            }
            if (kind.equals("QUEUE")) {
                e.claimQueue.remove(ref);
                e.activityLog.set(i, parts[0] + "|UNDONE|0|Removed queued claim " + ref + "|-|-");
                save();
                return null;
            }
            if (kind.equals("PROJECT")) {
                for (Map<String, Object> proj : town.projects) {
                    if (ref.equals(String.valueOf(proj.get("id"))) && "ACTIVE".equals(proj.get("state"))) {
                        build.cancelProject(proj);
                        e.activityLog.set(i, parts[0] + "|UNDONE|0|Cancelled project " + ref + "|-|-");
                        save();
                        return null;
                    }
                }
                return "That project is no longer active — it cannot be undone.";
            }
            if (kind.equals("PLOT")) {
                // §25.7 amendment: undoing an AUTO_PLOT restores the plot designation it replaced ("" = none).
                Map<String, String> store = town.storeFor(factionKey(f.id()));
                if (ref == null || ref.isBlank() || "-".equals(ref)) store.remove("plot");
                else store.put("plot", ref);
                e.activityLog.set(i, parts[0] + "|UNDONE|0|Restored previous build-plot designation (auto-plot undone)|-|-");
                save();
                return null;
            }
            if (kind.equals("CHEST")) {
                // §25.7 amendment extension: undoing an AUTO_CHEST restores BOTH store designations it
                // found (ref = "prevFood,prevMaterial", "-" = undesignated). Slots the auto action did
                // not fill keep their previous value, which is exactly what the ref recorded.
                Map<String, String> store = town.storeFor(factionKey(f.id()));
                String[] prev = (ref == null ? "" : ref).split(",", 2);
                String prevFood = prev.length > 0 ? prev[0] : "-";
                String prevMaterial = prev.length > 1 ? prev[1] : "-";
                if (prevFood.isBlank() || "-".equals(prevFood)) store.remove("food"); else store.put("food", prevFood);
                if (prevMaterial.isBlank() || "-".equals(prevMaterial)) store.remove("material"); else store.put("material", prevMaterial);
                e.activityLog.set(i, parts[0] + "|UNDONE|0|Restored previous food/material store designations (auto-chest undone)|-|-");
                save();
                return null;
            }
        }
        return "Nothing reversible to undo.";
    }


    // ------------------------------------------------------------ per-faction NPC toggle (Tyler 2026-11-27)

    public boolean npcsEnabled(String key) {
        var flag = town.npcFlags.get(key);
        if (flag == null) return plugin.getConfig().getBoolean("npcs.default-enabled", true);
        return !Boolean.FALSE.equals(flag.get("enabled"));
    }

    public String toggleStateLine(String key) {
        var flag = town.npcFlags.get(key);
        if (npcsEnabled(key)) return "NPCs: ON";
        int departed = flag == null ? 0 : ((Number) flag.getOrDefault("departed", 0)).intValue();
        return "NPCs: OFF \u2014 citizens departed (" + departed + "), tiers frozen";
    }

    public String toggleNpcs(Player actor) {
        var f = factions.factionOf(actor.getUniqueId());
        if (f == null) return "NPC toggles are per-faction.";
        if (!f.leader().equals(actor.getUniqueId())) return "Only the faction leader may toggle NPCs.";
        String key = factionKey(f.id());
        var flag = town.npcFlags.computeIfAbsent(key, k -> { Map<String, Object> m = new LinkedHashMap<>(); m.put("faction", k); return m; });
        long last = ((Number) flag.getOrDefault("lastToggleDay", -1)).longValue();
        int cooldown = plugin.getConfig().getInt("npcs.toggle-cooldown-days", 3);
        if (!ToggleMath.canToggle(last, town.dayIndex, cooldown))
            return "Toggle cooldown: " + cooldown + " days between changes (anti-flap).";
        boolean now = !npcsEnabled(key);
        flag.put("enabled", now);
        flag.put("lastToggleDay", town.dayIndex);
        if (!now) {
            flag.put("windDownUntil", town.dayIndex + Math.max(1, plugin.getConfig().getInt("npcs.winddown-days", 3)));
            flag.putIfAbsent("departed", 0);
            postEvent("NPC_TOGGLE", f.name() + " turned NPCs OFF \u2014 citizens emigrate over the coming days; wages paid out, debts stay on the ledger, Dread is NOT forgiven.");
        } else {
            postEvent("NPC_TOGGLE", f.name() + " turned NPCs ON \u2014 hiring and migration eligibility resume.");
        }
        save();
        return null;
    }

    // 1.5.33 (code-quality pass): windDownPass() was REMOVED from here as
    // dead code — a complete NPC-toggle wind-down pass that no caller ever
    // invoked (grep proof: its only occurrence in main+test was the
    // declaration). The toggle state it consumed (npcFlags / windDownUntil)
    // is still written by the toggle path, and ToggleMath.windDownBatch +
    // its tests remain. Wiring the pass into runDaily would be a behaviour
    // change requiring a SPEC entry.

    public String seasonLine() {
        if (!seasonsEnabled()) return "Seasons: not yet enabled (seasons.enabled: false in config).";
        return "Season: " + currentSeason() + " (day " + town.dayIndex + ")"
                + (festivalToday.isBlank() ? "" : " · Today: " + festivalToday);
    }

    public String festivalToday() { return festivalToday; }

    /** Days of food in the faction food chest vs days until winter (payroll warning; null = no warning). */
    public String foodWarning(FactionsHook.FactionInfo f) {
        if (!seasonsEnabled() || f == null) return null;
        Inventory inv = BuildEngine.chestInventoryAt(town.storeFor(factionKey(f.id())).getOrDefault("food", ""));
        if (inv == null) return null;
        int food = 0;
        for (ItemStack it : inv.getContents()) if (it != null && it.getType().isEdible()) food += it.getAmount();
        long mouths = records.values().stream().filter(r -> r.ownerType() == OwnerType.FACTION
                && r.ownerId().equals(f.id().toString()) && r.state() != NpcState.DEAD && r.state() != NpcState.QUIT).count();
        int daysOfFood = (int) (food / Math.max(1.0, mouths * 2.0));
        int dps = plugin.getConfig().getInt("seasons.days-per-season", 7);
        long cycle = 4L * dps;
        long pos = Math.floorMod(town.dayIndex, cycle);
        int daysUntilWinter = pos >= 3L * dps ? 0 : (int) (3L * dps - pos);
        if (SeasonMath.foodRunsOutBeforeWinter(daysOfFood, daysUntilWinter)) {
            return "AUTUMN WARNING: " + daysOfFood + " days of food vs winter in " + daysUntilWinter
                    + " days - shortfall " + SeasonMath.foodShortfallDays(daysOfFood, daysUntilWinter) + " days.";
        }
        if (SeasonMath.foodCritical(daysOfFood, 3)) return "Food critical: " + daysOfFood + " days left.";
        return null;
    }

    // ------------------------------------------------------------ natural death

    /** Age/plague death: the normal pipeline (waterfall + memorial), no killer, no atrocity. */
    public void dieNaturally(NpcRecord r, String cause) {
        town.prisoners.remove(r.id().toString());
        despawn(r);
        r.setState(NpcState.DEAD);
        runDeathWaterfall(r, false);
        NpcEvents.died(plugin, r.name(), r.name() + " " + cause + ". Estate settled by the death waterfall (see /npc memorials).");
        save();
    }

    // ------------------------------------------------------------ prisoners: capture

    /** War capture (SPEC §28.4): a defeating blow in declared war may take the victim alive. */
    @EventHandler
    public void onLethalDamage(org.bukkit.event.entity.EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Villager v)) return;
        UUID rid = entityToRecord.get(v.getUniqueId());
        if (rid == null) return;
        NpcRecord r = records.get(rid);
        if (r == null || r.state() == NpcState.PRISONER || r.state() == NpcState.DEAD
                || r.state() == NpcState.QUIT || r.state() == NpcState.DISABLED) return;
        if (isAmbassador(r)) return; // diplomatic immunity: never captured or held as a POW (SPEC §28.12)
        if (v.getHealth() - e.getFinalDamage() > 0) return; // not a defeating blow
        Player attacker = null;
        if (e.getDamager() instanceof Player p) attacker = p;
        else if (e.getDamager() instanceof org.bukkit.entity.Projectile proj
                && proj.getShooter() instanceof Player p) attacker = p;
        if (attacker == null) return;
        var victimFaction = factionContext(r);
        var attackerFaction = factions.available() ? factions.factionOf(attacker.getUniqueId()) : null;
        boolean atWar = victimFaction != null && attackerFaction != null
                && factions.atWarBetween(victimFaction.id(), attackerFaction.id());
        if (!atWar) return;
        String holderKey = attackerFaction != null ? factionKey(attackerFaction.id()) : playerKey(attacker.getUniqueId());
        String policy = town.warPolicy.getOrDefault(holderKey,
                plugin.getConfig().getString("prisoners.default-policy", "capture"));
        if (!"capture".equalsIgnoreCase(policy)) return;
        double chance = r.role() == NpcRole.GUARD
                ? plugin.getConfig().getDouble("prisoners.capture-chance-guard", 0.5)
                : plugin.getConfig().getDouble("prisoners.capture-chance-civilian", 0.7);
        if (!CaptureMath.captureRoll(true, true, chance, random.nextDouble())) return;
        e.setCancelled(true);
        v.setHealth(Math.max(1.0, v.getMaxHealth() * 0.25));
        capturePrisoner(r, attacker, attackerFaction);
    }

    public void capturePrisoner(NpcRecord r, Player captor, FactionsHook.FactionInfo captorFaction) {
        OwnerType holderType = captorFaction != null ? OwnerType.FACTION : OwnerType.PLAYER;
        String holderId = captorFaction != null ? captorFaction.id().toString() : captor.getUniqueId().toString();
        String holderKey = captorFaction != null ? factionKey(captorFaction.id()) : playerKey(captor.getUniqueId());
        Location prison = BuildEngine.parseLoc(town.storeFor(holderKey).getOrDefault("prison", ""));
        if (prison == null) prison = captor.getLocation();
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("npc", r.id().toString());
        entry.put("holderType", holderType.name());
        entry.put("holderId", holderId);
        entry.put("originType", r.ownerType().name());
        entry.put("originId", r.ownerId());
        entry.put("originAnchor", r.anchorRef());
        entry.put("since", town.dayIndex);
        entry.put("work", false);
        entry.put("thrall", false);
        entry.put("laborCredit", 0.0);
        entry.put("jailDays", 0);
        entry.put("domestic", false);
        entry.put("swapWith", "");
        entry.put("swapBy", "");
        town.prisoners.put(r.id().toString(), entry);
        r.setState(NpcState.PRISONER);
        r.setAnchorRef(BuildEngine.locRef(prison));
        despawn(r);
        spawn(r);
        NpcEvents.emit(plugin, "captured", r.name(), captor.getName(),
                r.name() + " was CAPTURED by " + captor.getName()
                        + (captorFaction != null ? " (" + captorFaction.name() + ")" : "")
                        + " in the war - held for ransom (see /npc prisoners).");
        save();
    }

    // ------------------------------------------------------------ generations pass

    private void generationsPass() {
        if (!plugin.getConfig().getBoolean("generations.enabled", true)) return;
        int childDays = plugin.getConfig().getInt("generations.child-days", 6);
        int elderDays = plugin.getConfig().getInt("generations.elder-days", 60);
        // Pairing: unpaired housed adults of the same owner pair up (one partner each).
        Map<String, List<NpcRecord>> adults = new HashMap<>();
        for (NpcRecord r : records.values()) {
            if (r.kind() != NpcKind.CITIZEN || r.state() != NpcState.ACTIVE || r.bedRef().isBlank()) continue;
            if (GenerationMath.stageFor(r.ageDays(), childDays, elderDays) != GenerationMath.LifeStage.ADULT) continue;
            adults.computeIfAbsent(ownerKeyOf(r), k -> new ArrayList<>()).add(r);
        }
        for (List<NpcRecord> group : adults.values()) {
            List<NpcRecord> free = new ArrayList<>();
            for (NpcRecord r : group) if (r.partnerId().isBlank()) free.add(r);
            for (int i = 0; i + 1 < free.size(); i += 2) {
                free.get(i).setPartnerId(free.get(i + 1).id().toString());
                free.get(i + 1).setPartnerId(free.get(i).id().toString());
            }
        }
        // Births: each pair rolls once (counted from the lexicographically smaller id).
        for (NpcRecord a : new ArrayList<>(records.values())) {
            if (a.partnerId().isBlank() || a.state() != NpcState.ACTIVE) continue;
            if (a.partnerId().startsWith("player:")) { playerMarriageBirth(a); continue; }
            NpcRecord b = records.get(UUID.fromString(a.partnerId()));
            if (b == null || b.state() != NpcState.ACTIVE) continue;
            if (a.id().toString().compareTo(b.id().toString()) > 0) continue;
            boolean housed = !a.bedRef().isBlank() && !b.bedRef().isBlank();
            boolean fed = a.unpaidDays() == 0 && b.unpaidDays() == 0 && !a.sick() && !b.sick();
            boolean stable = dreadStacks(ownerKeyOf(a)) < plugin.getConfig().getInt("dread.threshold", 3);
            if (!GenerationMath.birthChance(housed, fed, stable, true,
                    plugin.getConfig().getDouble("generations.birth-chance-per-day", 0.08), random.nextDouble())) continue;
            long seed = random.nextLong();
            String race = random.nextBoolean() ? a.race() : b.race();
            NpcRecord child = new NpcRecord(UUID.randomUUID(), NpcKind.CITIZEN, NpcRole.RESIDENT,
                    a.ownerType(), a.ownerId(), Names.pickName(race, seed));
            child.setRace(race);
            child.setTrait(GenerationMath.inheritTrait(Traits.byName(a.trait()), Traits.byName(b.trait()), random.nextDouble()).name());
            child.setFaith(GenerationMath.inheritFaith(faithOfRecord(a), faithOfRecord(b), random.nextDouble()));
            child.setIdeology(GenerationMath.inheritFaith(a.ideology(), b.ideology(), random.nextDouble()));
            child.setAgeDays(0);
            child.setCreatedDay(town.dayIndex);
            child.setHealth(Math.max(10, (a.health() + b.health()) / 2.0));
            child.setParentA(a.id().toString());
            child.setParentB(b.id().toString());
            child.setAnchorRef(a.anchorRef());
            child.setBedRef(a.bedRef());
            child.setChestRef(a.chestRef());
            child.setZoneRef(a.zoneRef());
            child.setWage(plugin.getConfig().getDouble("citizens.daily-wage", 10));
            records.put(child.id(), child);
            spawn(child);
            town.events.add(System.currentTimeMillis() + "|born|" + child.name() + "|-|"
                    + child.name() + " was born to " + a.name() + " and " + b.name() + ".");
            plugin.getLogger().info("Birth: " + child.name() + " (" + race + ") to " + a.name() + " & " + b.name());
        }
    }

    public String faithOfRecord(NpcRecord r) {
        return faith.available() ? faith.faithOfNpc(r.id(), r.faith()) : r.faith();
    }

    // ------------------------------------------------------------ health & plague pass

    private Map<String, List<NpcRecord>> livingByOwner() {
        Map<String, List<NpcRecord>> byOwner = new HashMap<>();
        for (NpcRecord r : records.values()) {
            if (r.state() == NpcState.DEAD || r.state() == NpcState.QUIT || r.state() == NpcState.DISABLED) continue;
            byOwner.computeIfAbsent(ownerKeyOf(r), k -> new ArrayList<>()).add(r);
        }
        return byOwner;
    }

    private void healthAndPlaguePass(int arrivals) {
        Map<String, List<NpcRecord>> byOwner = livingByOwner();
        // Health drift for everyone not imprisoned.
        for (var e : byOwner.entrySet()) {
            List<NpcRecord> group = e.getValue();
            double crowding = Math.min(1.0, group.size() / 20.0);
            for (NpcRecord r : group) {
                if (r.state() == NpcState.PRISONER) continue;
                var f = factionContext(r);
                String gov = f == null ? null : f.governmentId();
                double baseline;
                if (gov == null) baseline = 65;
                else if ("oligarchy".equalsIgnoreCase(gov)) baseline = HealthMath.effectiveBaseline(gov, r.purseBalance(), 500);
                else baseline = HealthMath.baselineFor(gov, r.role() == NpcRole.GUARD,
                        f != null && "scholarly".equalsIgnoreCase(f.doctrineId()));
                double danger = switch (r.role()) {
                    case MINER, DIGGER -> 0.8;
                    case GUARD -> 0.7;
                    case FARMER, WOODCUTTER -> 0.3;
                    default -> 0.15;
                };
                r.setHealth(HealthMath.drift(r.health(), baseline, 0.5, crowding, danger,
                        Math.min(1.0, r.ageDays() / 90.0), 1));
            }
        }
        // Plague per town (owner group of 3+).
        for (var e : byOwner.entrySet()) {
            String key = e.getKey();
            List<NpcRecord> group = e.getValue().stream().filter(r -> r.state() != NpcState.PRISONER).toList();
            if (group.size() < 3) continue;
            var f = factionContext(group.get(0));
            String gov = f == null ? null : f.governmentId();
            double quality = gov == null ? 0.4 : HealthMath.healthcareQuality(gov);
            double propensity = gov == null ? 1.0 : HealthMath.plaguePropensity(gov);
            // Bountiful Harvest (traditions addendum, NPC channel): plague outbreak roll modifier −25%.
            if (f != null) propensity *= com.argutus.npcs.logic.TraditionModifiers.plaguePropensityMult(
                    factions.traditionIdsOf(f.id()),
                    plugin.getConfig().getDouble("traditions.bountiful-harvest-plague-mult", 0.75));
            double crowding = Math.min(1.0, group.size() / 20.0);
            Map<String, Object> st = town.plague.computeIfAbsent(key, k -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("faction", k);
                m.put("active", false); m.put("quarantine", false); m.put("care", false); m.put("cleanDays", 0);
                return m;
            });
            boolean active = Boolean.TRUE.equals(st.get("active"));
            if (!active) {
                if (PlagueMath.seedChance(plugin.getConfig().getDouble("plague.base-seed-chance", 0.01),
                        arrivals, crowding, propensity, random.nextDouble())) {
                    NpcRecord zero = group.get(random.nextInt(group.size()));
                    zero.setSick(true);
                    zero.setHealth(Math.max(5, zero.health() - 20));
                    st.put("active", true);
                    st.put("cleanDays", 0);
                    String where = f == null ? "a household" : f.name();
                    NpcEvents.emit(plugin, "plague", zero.name(), "-",
                            "PLAGUE outbreak in " + where + " - " + zero.name() + " has fallen sick. "
                                    + "Responses in /npc (Health & Plague): quarantine, care priority, healers.");
                    plugin.getLogger().warning("Plague outbreak seeded in " + where + " (patient zero " + zero.name() + ")");
                }
                continue;
            }
            // Active outbreak: outcomes, then spread.
            List<NpcRecord> sick = group.stream().filter(NpcRecord::sick).toList();
            boolean careOn = Boolean.TRUE.equals(st.get("care"));
            boolean carePaid = false;
            if (careOn && !sick.isEmpty()) {
                double cost = PlagueMath.careCostPerDay(sick.size(),
                        plugin.getConfig().getDouble("plague.care-cost-per-sick-per-day", 3));
                carePaid = ownerWithdraw(group.get(0).ownerType(), group.get(0).ownerId(), cost);
            }
            long healers = group.stream().filter(r -> r.role() == NpcRole.HEALER).count();
            long priests = group.stream().filter(r -> r.role() == NpcRole.PRIEST).count();
            double healerCov = carePaid ? 1.0 : Math.min(1.0, healers / (double) Math.max(1, sick.size()));
            double priestCov = Math.min(1.0, priests / (double) Math.max(1, sick.size()));
            var outcome = PlagueMath.dailyOutcome(quality, healerCov, priestCov);
            for (NpcRecord r : new ArrayList<>(sick)) {
                double roll = random.nextDouble();
                if (roll < outcome.mortalityPerDay()) {
                    r.setSick(false);
                    dieNaturally(r, "died of plague");
                } else if (roll < outcome.mortalityPerDay() + outcome.recoveryPerDay()) {
                    r.setSick(false);
                    r.setHealth(Math.min(100, r.health() + 10));
                }
            }
            int stillSick = (int) group.stream().filter(NpcRecord::sick).count();
            if (stillSick > 0) {
                double effCrowding = crowding * (Boolean.TRUE.equals(st.get("quarantine"))
                        ? PlagueMath.quarantineSpreadMultiplier() : 1.0);
                int fresh = PlagueMath.spreadDaily(stillSick, group.size(), effCrowding, quality);
                List<NpcRecord> healthy = new ArrayList<>(group.stream().filter(r -> !r.sick()).toList());
                for (int i = 0; i < fresh && !healthy.isEmpty(); i++) {
                    NpcRecord v = healthy.remove(random.nextInt(healthy.size()));
                    v.setSick(true);
                    v.setHealth(Math.max(5, v.health() - 15));
                }
                st.put("cleanDays", 0);
            } else {
                int clean = ((Number) st.getOrDefault("cleanDays", 0)).intValue() + 1;
                st.put("cleanDays", clean);
                if (clean >= 2) {
                    st.put("active", false);
                    st.put("cleanDays", 0);
                    String where = f == null ? "a household" : f.name();
                    NpcEvents.emit(plugin, "plague", "-", "-",
                            "The plague in " + where + " has burned out. The town breathes again.");
                }
            }
        }
    }

    // ------------------------------------------------------------ prisoners: daily + actions

    private String holderKeyOf(Map<String, Object> entry) {
        String type = String.valueOf(entry.get("holderType"));
        String id = String.valueOf(entry.get("holderId"));
        return switch (type) {
            case "FACTION" -> factionKey(UUID.fromString(id));
            case "COMPANY" -> companyKey(UUID.fromString(id));
            default -> playerKey(UUID.fromString(id));
        };
    }

    public double ransomPrice(NpcRecord r, Map<String, Object> entry) {
        double base = CaptureMath.ransomFor(r.role().name(), Math.max(1, r.level()),
                plugin.getConfig().getDouble("prisoners.ransom-base", 150),
                plugin.getConfig().getDouble("prisoners.ransom-per-level", 15));
        double credit = entry == null ? 0 : ((Number) entry.getOrDefault("laborCredit", 0.0)).doubleValue();
        return Math.max(10, Math.round((base - credit) * 100.0) / 100.0);
    }

    private void freePrisoner(NpcRecord r, Map<String, Object> entry, String reason) {
        String home = String.valueOf(entry.getOrDefault("originAnchor", ""));
        town.prisoners.remove(r.id().toString());
        if (!home.isBlank()) r.setAnchorRef(home);
        r.setState(NpcState.ACTIVE);
        despawn(r);
        spawn(r);
        NpcEvents.emit(plugin, "released", r.name(), "-", r.name() + " is free - " + reason + ".");
        save();
    }

    private void prisonerDaily() {
        // Faith interlock: religious settlements free co-religionist prisoners first (FAITH-SPEC §F11).
        if (faith.available()) {
            for (String marker : faith.pendingPrisonerReleases()) {
                if (!marker.startsWith("RELEASE_CO_RELIGIONIST:")) continue;
                String rel = marker.substring("RELEASE_CO_RELIGIONIST:".length());
                for (var e : new ArrayList<>(town.prisoners.entrySet())) {
                    NpcRecord r = records.get(UUID.fromString(e.getKey()));
                    if (r != null && rel.equals(faithOfRecord(r))) {
                        freePrisoner(r, e.getValue(), "freed under the religious settlement (co-religionist release)");
                    }
                }
            }
        }
        for (var e : new ArrayList<>(town.prisoners.entrySet())) {
            NpcRecord r = records.get(UUID.fromString(e.getKey()));
            Map<String, Object> entry = e.getValue();
            if (r == null || r.state() == NpcState.DEAD) { town.prisoners.remove(e.getKey()); continue; }
            int jail = ((Number) entry.getOrDefault("jailDays", 0)).intValue();
            if (jail > 0) {
                entry.put("jailDays", jail - 1);
                if (jail - 1 <= 0) freePrisoner(r, entry, "served their sentence");
                continue;
            }
            if (Boolean.TRUE.equals(entry.get("work"))) {
                double credit = ((Number) entry.getOrDefault("laborCredit", 0.0)).doubleValue()
                        + r.wage() * plugin.getConfig().getDouble("prisoners.work-rate-fraction", 0.5) * 0.5;
                double base = CaptureMath.ransomFor(r.role().name(), Math.max(1, r.level()),
                        plugin.getConfig().getDouble("prisoners.ransom-base", 150),
                        plugin.getConfig().getDouble("prisoners.ransom-per-level", 15));
                entry.put("laborCredit", Math.min(credit, base));
            }
            // Escape rolls: guard coverage of the HOLDER's people suppresses them.
            String hk = holderKeyOf(entry);
            long holderGuards = records.values().stream().filter(o -> ownerKeyOf(o).equals(hk)
                    && o.role() == NpcRole.GUARD && o.state() == NpcState.ACTIVE).count();
            long holderTotal = Math.max(1, records.values().stream().filter(o -> ownerKeyOf(o).equals(hk)
                    && o.state() != NpcState.DEAD && o.state() != NpcState.QUIT).count());
            double coverage = Math.min(1.0, holderGuards / (double) holderTotal * 3.0);
            double chance = CaptureMath.escapeChance(
                    plugin.getConfig().getDouble("prisoners.escape-chance-per-day", 0.03),
                    coverage, Boolean.TRUE.equals(entry.get("thrall")));
            if (random.nextDouble() < chance) {
                String name = r.name();
                freePrisoner(r, entry, "ESCAPED in the night and vanished into the migration pool");
                plugin.getLogger().info("Prisoner escaped: " + name + " from " + hk);
            }
        }
    }

    /** Viewer-side checks: is this player the holder of / the origin owner for this prisoner? */
    public boolean isHolder(Player p, Map<String, Object> entry) {
        String type = String.valueOf(entry.get("holderType"));
        String id = String.valueOf(entry.get("holderId"));
        if ("PLAYER".equals(type)) return p.getUniqueId().toString().equals(id);
        if ("FACTION".equals(type)) {
            var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
            return f != null && f.id().toString().equals(id);
        }
        if ("COMPANY".equals(type) && companies.available()) {
            var co = companies.byId(UUID.fromString(id));
            return co != null && co.ceo().equals(p.getUniqueId());
        }
        return false;
    }

    public boolean isOriginSide(Player p, NpcRecord r) {
        return switch (r.ownerType()) {
            case PLAYER -> r.ownerId().equals(p.getUniqueId().toString());
            case FACTION -> {
                var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
                yield f != null && f.id().toString().equals(r.ownerId());
            }
            case COMPANY -> {
                if (!companies.available()) yield false;
                var co = companies.byId(UUID.fromString(r.ownerId()));
                yield co != null && co.ceo().equals(p.getUniqueId());
            }
            case BAND -> {
                var b = mercStore.band(r.ownerId());
                yield b != null && b.captainKey.equals("PLAYER:" + p.getUniqueId());
            }
        };
    }

    public String payRansom(Player p, NpcRecord r) {
        Map<String, Object> entry = town.prisoners.get(r.id().toString());
        if (entry == null) return "Not a prisoner.";
        if (Boolean.TRUE.equals(entry.get("thrall"))) return "Thralls are not ransomed - they belong to the warband until freed or escaped.";
        if (!isOriginSide(p, r)) return "Only the prisoner's own side can pay their ransom.";
        double price = ransomPrice(r, entry);
        if (!ownerWithdraw(r.ownerType(), r.ownerId(), price)) return "The ransom of " + (long) price + " cannot be paid.";
        OwnerType ht = OwnerType.valueOf(String.valueOf(entry.get("holderType")));
        ownerDeposit(ht, String.valueOf(entry.get("holderId")), price);
        freePrisoner(r, entry, "ransomed for " + (long) price);
        return null;
    }

    public String releasePrisonerBy(Player p, NpcRecord r) {
        Map<String, Object> entry = town.prisoners.get(r.id().toString());
        if (entry == null) return "Not a prisoner.";
        if (!isHolder(p, entry)) return "Only the holder can release a prisoner.";
        // Goodwill: releasing eases one standing grievance of the origin faction against the holder's.
        if (r.ownerType() == OwnerType.FACTION && "FACTION".equals(String.valueOf(entry.get("holderType")))) {
            String prefix = r.ownerId() + "|" + entry.get("holderId") + "|";
            for (int i = 0; i < town.grievances.size(); i++) {
                if (town.grievances.get(i).startsWith(prefix)) { town.grievances.remove(i); break; }
            }
        }
        freePrisoner(r, entry, "released by their holder (goodwill)");
        return null;
    }

    public String togglePrisonerWork(Player p, NpcRecord r) {
        Map<String, Object> entry = town.prisoners.get(r.id().toString());
        if (entry == null) return "Not a prisoner.";
        if (!isHolder(p, entry)) return "Only the holder sets a prisoner to work.";
        entry.put("work", !Boolean.TRUE.equals(entry.get("work")));
        save();
        return null;
    }

    public String makeThrall(Player p, NpcRecord r) {
        Map<String, Object> entry = town.prisoners.get(r.id().toString());
        if (entry == null) return "Not a prisoner.";
        if (!isHolder(p, entry)) return "Only the holder can take a thrall.";
        var hf = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (hf == null || !"warband".equalsIgnoreCase(hf.governmentId())) return "Only a Warband holds thralls.";
        entry.put("thrall", true);
        save();
        return null;
    }

    /** Execution: the worst atrocity class (SPEC §28.4). Two-click confirm lives in the GUI. */
    public String executePrisoner(Player p, NpcRecord r) {
        Map<String, Object> entry = town.prisoners.get(r.id().toString());
        if (entry == null) return "Not a prisoner.";
        if (!isHolder(p, entry)) return "Only the holder can execute a prisoner.";
        town.prisoners.remove(r.id().toString());
        var a = atrocityRecord(p.getUniqueId());
        int infamy = infamyOf(p.getUniqueId()) + CaptureMath.EXECUTION_INFAMY;
        a.put("infamy", infamy);
        a.put("lastDecay", System.currentTimeMillis());
        double due = plugin.getConfig().getDouble("atrocity.reparation", 250) * CaptureMath.executionAtrocityMultiplier();
        boolean paidFull = economy() != null && due > 0 && economy().withdrawPlayer(p, due).transactionSuccess();
        if (paidFull) ownerDeposit(r.ownerType(), r.ownerId(), due);
        else if (due > 0) {
            double existing = ((Number) a.getOrDefault("debt", 0.0)).doubleValue();
            if (existing <= 0) {
                a.put("debtOwnerType", r.ownerType().name());
                a.put("debtOwnerId", r.ownerId());
            }
            a.put("debt", existing + due);
        }
        var victimFaction = factionContext(r);
        var execFaction = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (victimFaction != null && execFaction != null && !victimFaction.id().equals(execFaction.id())) {
            town.grievances.add(victimFaction.id() + "|" + execFaction.id() + "|" + System.currentTimeMillis());
        }
        String vf = faithOfRecord(r);
        if (execFaction != null && faith.available() && !vf.isBlank() && vf.equals(faith.stateFaithOf(execFaction.id()))) {
            faith.recordPersecution(vf, execFaction.id(), 2.0);
        }
        despawn(r);
        r.setState(NpcState.DEAD);
        runDeathWaterfall(r, false);
        NpcEvents.emit(plugin, "died", r.name(), p.getName(),
                "ATROCITY (EXECUTION): " + p.getName() + " executed the prisoner " + r.name()
                        + " - infamy " + infamy + ", reparation " + (long) due + (paidFull ? " paid" : " owed as debt") + ".");
        save();
        return null;
    }

    public String proposeSwap(Player p, NpcRecord mine, NpcRecord theirs) {
        Map<String, Object> a = town.prisoners.get(mine.id().toString());
        Map<String, Object> b = town.prisoners.get(theirs.id().toString());
        if (a == null || b == null) return "Both must be prisoners.";
        if (!isHolder(p, a)) return "You don't hold " + mine.name() + ".";
        if (holderKeyOf(a).equals(holderKeyOf(b))) return "You can't swap with yourself.";
        a.put("swapWith", theirs.id().toString());
        a.put("swapBy", holderKeyOf(a));
        save();
        return null;
    }

    public String acceptSwap(Player p, NpcRecord theirs) {
        Map<String, Object> b = town.prisoners.get(theirs.id().toString());
        if (b == null || !isHolder(p, b)) return "You don't hold that prisoner.";
        for (var e : town.prisoners.entrySet()) {
            if (theirs.id().toString().equals(String.valueOf(e.getValue().get("swapWith")))) {
                Map<String, Object> a = e.getValue();
                String ht = String.valueOf(a.get("holderType")), hi = String.valueOf(a.get("holderId"));
                a.put("holderType", String.valueOf(b.get("holderType")));
                a.put("holderId", String.valueOf(b.get("holderId")));
                b.put("holderType", ht);
                b.put("holderId", hi);
                a.put("swapWith", "");
                a.put("swapBy", "");
                NpcEvents.emit(plugin, "released", theirs.name(), p.getName(),
                        "Prisoner exchange completed: " + theirs.name() + " and another captive changed hands.");
                save();
                return null;
            }
        }
        return "No swap proposal targets that prisoner.";
    }

    public void setWarPolicy(Player p) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        String key = f != null ? factionKey(f.id()) : playerKey(p.getUniqueId());
        String cur = town.warPolicy.getOrDefault(key, plugin.getConfig().getString("prisoners.default-policy", "capture"));
        town.warPolicy.put(key, "capture".equalsIgnoreCase(cur) ? "kill" : "capture");
        save();
    }

    public String warPolicyOf(Player p) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        String key = f != null ? factionKey(f.id()) : playerKey(p.getUniqueId());
        return town.warPolicy.getOrDefault(key, plugin.getConfig().getString("prisoners.default-policy", "capture")).toUpperCase();
    }

    // ------------------------------------------------------------ crime pass

    private void crimeDaily() {
        Map<String, List<NpcRecord>> byOwner = livingByOwner();
        for (var e : byOwner.entrySet()) {
            String key = e.getKey();
            List<NpcRecord> group = e.getValue();
            long guards = group.stream().filter(r -> r.role() == NpcRole.GUARD && r.state() == NpcState.ACTIVE).count();
            for (NpcRecord r : group) {
                if (r.state() == NpcState.PRISONER || isChild(r)) continue;
                boolean prone = "SLY".equalsIgnoreCase(r.trait()) || "RESTLESS".equalsIgnoreCase(r.trait());
                if (!prone) continue;
                double hardship = r.unpaidDays() > 0 ? 0.7
                        : dreadStacks(key) >= 2 ? 0.5
                        : r.purseBalance() < 20 ? 0.45 : 0.08;
                if (!CrimeMath.theftChance(true, hardship, random.nextDouble())) continue;
                Inventory inv = BuildEngine.chestInventoryAt(town.storeFor(key).getOrDefault("material", ""));
                if (inv == null) continue;
                int units = 0;
                for (ItemStack it : inv.getContents()) if (it != null) units += it.getAmount();
                int steal = Math.min(8, CrimeMath.theftAmount(units, random.nextDouble()));
                if (steal <= 0) continue;
                int removed = 0;
                for (int i = 0; i < inv.getSize() && removed < steal; i++) {
                    ItemStack it = inv.getItem(i);
                    if (it == null) continue;
                    int take = Math.min(steal - removed, it.getAmount());
                    it.setAmount(it.getAmount() - take);
                    if (it.getAmount() <= 0) inv.setItem(i, null);
                    removed += take;
                }
                double value = removed * 1.0;
                r.setPurseBalance(r.purseBalance() + value * 0.5); // fenced at a loss; the goods are gone
                if (random.nextDouble() < CrimeMath.catchChance((int) guards, Math.max(1, group.size()))) {
                    double fine = Math.min(r.purseBalance(), CrimeMath.fineFor(value,
                            plugin.getConfig().getDouble("crime.fine-multiplier", 2.0)));
                    r.setPurseBalance(r.purseBalance() - fine);
                    ownerDeposit(r.ownerType(), r.ownerId(), fine);
                    // Domestic jail through the prisoner machinery.
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("npc", r.id().toString());
                    entry.put("holderType", r.ownerType().name());
                    entry.put("holderId", r.ownerId());
                    entry.put("originType", r.ownerType().name());
                    entry.put("originId", r.ownerId());
                    entry.put("originAnchor", r.anchorRef());
                    entry.put("since", town.dayIndex);
                    entry.put("work", false); entry.put("thrall", false); entry.put("laborCredit", 0.0);
                    entry.put("jailDays", plugin.getConfig().getInt("prisoners.jail-days-per-theft", 2));
                    entry.put("domestic", true); entry.put("swapWith", ""); entry.put("swapBy", "");
                    if (isAmbassador(r)) { // immunity: the host's remedy is EXPULSION, not a cell (SPEC §28.12)
                        r.setAmbassadorTo("");
                        town.crimeLog.add("AMBASSADOR_EXPELLED|" + r.name() + "|" + town.dayIndex);
                        NpcEvents.emit(plugin, "crime", r.name(), "-", r.name() + " held diplomatic immunity — expelled (persona non grata) instead of jailed.");
                        continue;
                    }
                    town.prisoners.put(r.id().toString(), entry);
                    r.setState(NpcState.PRISONER);
                    town.crimeLog.add("THEFT|caught|" + r.name() + "|" + (long) value + "|" + key + "|" + town.dayIndex);
                    NpcEvents.emit(plugin, "crime", r.name(), "-",
                            r.name() + " was CAUGHT stealing from the stores (goods worth " + (long) value
                                    + ") - fined " + (long) fine + " and jailed.");
                } else {
                    town.crimeLog.add("THEFT|unnoticed|" + r.name() + "|" + (long) value + "|" + key + "|" + town.dayIndex);
                }
            }
        }
        // Shadow board: appears under toll/tax pressure (funded by the spiking route owner's treasury).
        Map<String, Object> spikeRoute = null;
        for (Map<String, Object> route : town.routes) {
            if (!"ACTIVE".equals(route.get("state"))) continue;
            double rate = ((Number) route.getOrDefault("tollRate", -1.0)).doubleValue();
            TransportMath.Mode mode = TransportMath.Mode.valueOf(String.valueOf(route.get("mode")));
            double cap = TransportMath.maxFare(mode, plugin.getConfig().getDouble("fares.cap-road", 10), 3);
            if (rate >= 0.75 * cap) { spikeRoute = route; break; }
        }
        boolean taxSpike = spikeRoute != null;
        if (CrimeMath.blackMarketAppears(false, taxSpike) && town.shadowBoard.size() < 5 && random.nextDouble() < 0.5) {
            UUID ownerFid = UUID.fromString(String.valueOf(spikeRoute.get("faction-id")));
            String[] items = {"IRON_INGOT", "OAK_LOG", "WHEAT", "COAL", "STRING", "LEATHER"};
            String item = items[random.nextInt(items.length)];
            int qty = 8 + random.nextInt(24);
            double reward = Math.round(qty * 5.0 + random.nextDouble() * 40);
            if (factions.treasuryWithdraw(ownerFid, reward)) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("id", UUID.randomUUID().toString());
                entry.put("item", item);
                entry.put("qty", qty);
                entry.put("reward", reward);
                entry.put("fundedBy", ownerFid.toString());
                entry.put("expiresDay", town.dayIndex + 3);
                town.shadowBoard.add(entry);
            }
        }
        while (town.crimeLog.size() > 200) town.crimeLog.remove(0);
    }

    // ------------------------------------------------------------ citizen requests

    private static final Map<NpcRole, String> WANTS = Map.ofEntries(
            Map.entry(NpcRole.FARMER, "BREAD"), Map.entry(NpcRole.BAKER, "WHEAT"), Map.entry(NpcRole.WOODCUTTER, "IRON_AXE"),
            Map.entry(NpcRole.FISHER, "COOKED_COD"), Map.entry(NpcRole.MINER, "TORCH"),
            Map.entry(NpcRole.GUARD, "COOKED_BEEF"), Map.entry(NpcRole.BUILDER, "OAK_PLANKS"),
            Map.entry(NpcRole.BANKER, "PAPER"), Map.entry(NpcRole.BROKER, "BOOK"),
            Map.entry(NpcRole.SHOPKEEPER, "LANTERN"), Map.entry(NpcRole.HEALER, "GLISTERING_MELON_SLICE"),
            Map.entry(NpcRole.PRIEST, "CANDLE"), Map.entry(NpcRole.RESIDENT, "APPLE"));

    private void requestsDaily() {
        // Expiry: citizen escrows refund; shadow escrows refund their funder.
        for (Map<String, Object> q : new ArrayList<>(town.citizenRequests)) {
            if (((Number) q.getOrDefault("expiresDay", 0)).longValue() < town.dayIndex) {
                NpcRecord r = records.get(UUID.fromString(String.valueOf(q.get("npc"))));
                if (r != null) r.setPurseBalance(r.purseBalance() + ((Number) q.getOrDefault("reward", 0.0)).doubleValue());
                town.citizenRequests.remove(q);
            }
        }
        for (Map<String, Object> q : new ArrayList<>(town.shadowBoard)) {
            if (((Number) q.getOrDefault("expiresDay", 0)).longValue() < town.dayIndex) {
                factions.treasuryDeposit(UUID.fromString(String.valueOf(q.get("fundedBy"))),
                        ((Number) q.getOrDefault("reward", 0.0)).doubleValue());
                town.shadowBoard.remove(q);
            }
        }
        for (Map<String, Object> q : new ArrayList<>(town.infRequests)) {
            if ("PENDING".equals(q.get("state"))
                    && ((Number) q.getOrDefault("createdDay", 0)).longValue() + 7 < town.dayIndex) {
                factions.treasuryDeposit(UUID.fromString(String.valueOf(q.get("requester"))),
                        ((Number) q.getOrDefault("offer", 0.0)).doubleValue());
                q.put("state", "EXPIRED");
            }
        }
        // Generation: a comfortable citizen posts a want, escrowed from their own purse.
        for (NpcRecord r : records.values()) {
            if (r.kind() != NpcKind.CITIZEN || r.state() != NpcState.ACTIVE || isChild(r)) continue;
            if (r.purseBalance() < 120) continue;
            boolean hasActive = town.citizenRequests.stream().anyMatch(q -> r.id().toString().equals(String.valueOf(q.get("npc"))));
            if (hasActive) continue;
            if (random.nextDouble() >= plugin.getConfig().getDouble("requests.citizen-request-chance-per-day", 0.10)) continue;
            double reward = Math.min(r.purseBalance() * 0.3,
                    plugin.getConfig().getDouble("requests.citizen-request-max-reward", 80));
            if (reward < 10) continue;
            r.setPurseBalance(r.purseBalance() - reward);
            Map<String, Object> q = new LinkedHashMap<>();
            q.put("id", UUID.randomUUID().toString());
            q.put("npc", r.id().toString());
            q.put("name", r.name());
            q.put("ownerKey", ownerKeyOf(r));
            q.put("item", WANTS.getOrDefault(r.role(), "BREAD"));
            q.put("qty", 4 + random.nextInt(12));
            q.put("reward", Math.round(reward * 100.0) / 100.0);
            q.put("expiresDay", town.dayIndex + plugin.getConfig().getLong("requests.citizen-request-expiry-days", 3));
            town.citizenRequests.add(q);
        }
    }

    /** Deliver an item stack from the player's inventory against a request/shadow entry. */
    public String claimRequest(Player p, String id, boolean shadow) {
        List<Map<String, Object>> board = shadow ? town.shadowBoard : town.citizenRequests;
        Map<String, Object> q = null;
        for (Map<String, Object> e : board) if (id.equals(String.valueOf(e.get("id")))) q = e;
        if (q == null) return "That posting is gone.";
        Material mat = Material.matchMaterial(String.valueOf(q.get("item")));
        int qty = ((Number) q.getOrDefault("qty", 1)).intValue();
        if (mat == null) return "Bad item on that posting.";
        if (!p.getInventory().contains(mat, qty)) return "You need " + qty + " x " + mat.name() + " in your inventory.";
        var leftover = p.getInventory().removeItem(new ItemStack(mat, qty));
        if (!leftover.isEmpty()) return "Could not take the items.";
        double reward = ((Number) q.getOrDefault("reward", 0.0)).doubleValue();
        double pay = reward;
        if (shadow && random.nextDouble() < 0.3) {
            pay = Math.round(reward * plugin.getConfig().getDouble("requests.shadow-scam-fraction", 0.5) * 100.0) / 100.0;
        }
        if (economy() != null) economy().depositPlayer(p, pay);
        board.remove(q);
        save();
        return shadow && pay < reward
                ? "The anonymous poster short-paid you: " + (long) pay + " of " + (long) reward + ". The shadow board is risky."
                : null;
    }

    // ------------------------------------------------------------ festivals

    private void festivalsDaily(String today) {
        festivalToday = "";
        LocalDate date = LocalDate.parse(today);
        java.time.DayOfWeek dow = date.getDayOfWeek();
        java.time.DayOfWeek marketDow = parseDow(plugin.getConfig().getString("festivals.market-day", "SATURDAY"));
        java.time.DayOfWeek festDow = parseDow(plugin.getConfig().getString("festivals.signature-day", "SUNDAY"));
        if (FestivalCalendar.isMarketDay(dow, marketDow)) {
            festivalToday = "Market Day";
            for (NpcRecord r : records.values()) {
                if (r.state() == NpcState.DEAD || r.state() == NpcState.QUIT || r.state() == NpcState.PRISONER) continue;
                double spend = Math.round(r.purseBalance() * 0.05 * 100.0) / 100.0;
                if (spend < 1) continue;
                r.setPurseBalance(r.purseBalance() - spend);
                // Market Day spend circulates on the same A-4 rails as daily spend.
                var fSplit = PurseMath.allocate(spend,
                        plugin.getConfig().getDouble("purse.spend-food-percent", 40),
                        plugin.getConfig().getDouble("purse.spend-goods-percent", 35),
                        plugin.getConfig().getDouble("purse.spend-services-percent", 25));
                var fFaction = factionContext(r);
                var fRoute = PurseMath.route(fSplit, fFaction != null);
                ownerDeposit(r.ownerType(), r.ownerId(), fRoute.toOwnerRails());
                if (fRoute.goodsToFactionTreasury() > 0) factions.treasuryDeposit(fFaction.id(), fRoute.goodsToFactionTreasury());
            }
            town.events.add(System.currentTimeMillis() + "|festival|Market Day|-|Market Day - purses loosen, services boom.");
        }
        if (factions.available()) {
            for (var f : factions.allFactions()) {
                if (!FestivalCalendar.isSignatureDay(f.governmentId(), dow, festDow)) continue;
                String name = FestivalCalendar.signatureObservance(f.governmentId());
                festivalToday = name + " (" + f.name() + ")";
                for (NpcRecord r : records.values()) {
                    if (r.ownerType() == OwnerType.FACTION && r.ownerId().equals(f.id().toString())
                            && r.state() == NpcState.ACTIVE
                            && factions.treasuryWithdraw(f.id(), 5)) {
                        r.setPurseBalance(r.purseBalance() + 5);
                    }
                }
                town.events.add(System.currentTimeMillis() + "|festival|" + name + "|" + f.name()
                        + "|" + f.name() + " observes " + name + " - a small stipend reaches every citizen.");
            }
        }
    }

    private static java.time.DayOfWeek parseDow(String s) {
        try { return java.time.DayOfWeek.valueOf(s.toUpperCase()); }
        catch (Exception e) { return java.time.DayOfWeek.SATURDAY; }
    }

    // ------------------------------------------------------------ caravans

    private void caravansDaily() {
        if (!factions.available()) return;
        var all = factions.allFactions();
        if (all.size() < 2) return;
        double capRoad = plugin.getConfig().getDouble("fares.cap-road", 10);
        for (var src : all) {
            if (tierOf(src.id()).ordinal() < PopulationTiers.Tier.TOWN.ordinal()) continue;
            if (random.nextDouble() >= 0.4) continue;
            var dst = all.get(random.nextInt(all.size()));
            if (dst.id().equals(src.id()) || factions.atWarBetween(src.id(), dst.id())) continue;
            double value = 100 + random.nextDouble() * 150;
            if (!factions.treasuryWithdraw(src.id(), value)) continue;
            // Route: an ACTIVE route owned by either side, else an abstract road journey.
            Map<String, Object> route = null;
            for (Map<String, Object> rt : town.routes) {
                if (!"ACTIVE".equals(rt.get("state")) && !"BLOCKADED".equals(rt.get("state"))) continue;
                String owner = String.valueOf(rt.get("faction-id"));
                if (owner.equals(src.id().toString()) || owner.equals(dst.id().toString())) { route = rt; break; }
            }
            TransportMath.Mode mode = TransportMath.Mode.ROAD;
            int grade = 3;
            double tollAmt = 0;
            if (route != null) {
                mode = TransportMath.Mode.valueOf(String.valueOf(route.get("mode")));
                grade = Math.max(0, 3 - ((Number) route.getOrDefault("decayStage", 0)).intValue());
                UUID routeOwner = UUID.fromString(String.valueOf(route.get("faction-id")));
                boolean blockaded = "BLOCKADED".equals(route.get("state"))
                        || (mode == TransportMath.Mode.SHIP && factions.atWarBetween(routeOwner, src.id()));
                if (blockaded) {
                    factions.treasuryDeposit(src.id(), value); // never sailed; no grievance (war act)
                    continue;
                }
                boolean own = routeOwner.equals(src.id());
                TransportMath.Relation rel = own ? TransportMath.Relation.MEMBER
                        : hasTransitAgreement(src.id(), routeOwner) ? TransportMath.Relation.ALLY
                        : TransportMath.Relation.NEUTRAL;
                double rate = ((Number) route.getOrDefault("tollRate", -1.0)).doubleValue();
                if (rate < 0) rate = TransportMath.maxFare(mode, capRoad, grade) * 0.5;
                tollAmt = TransportMath.toll(rate, mode, capRoad, grade, rel);
                if (tollAmt > 0) {
                    double cap = TransportMath.maxFare(mode, capRoad, grade);
                    if (random.nextDouble() < CrimeMath.smugglingChance(tollAmt, cap)) {
                        long ownerGuards = records.values().stream().filter(o -> o.ownerType() == OwnerType.FACTION
                                && o.ownerId().equals(routeOwner.toString()) && o.role() == NpcRole.GUARD
                                && o.state() == NpcState.ACTIVE).count();
                        double coverage = Math.min(1.0, ownerGuards / 5.0);
                        if (random.nextDouble() < CrimeMath.smugglerCatchChance(coverage)) {
                            double fine = tollAmt * plugin.getConfig().getDouble("crime.smuggler-fine-multiplier", 3);
                            if (factions.treasuryWithdraw(src.id(), fine)) factions.treasuryDeposit(routeOwner, fine);
                            town.crimeLog.add("SMUGGLE|caught|" + src.name() + "|" + (long) fine + "|" + routeOwner + "|" + town.dayIndex);
                        } else {
                            tollAmt = 0; // evaded
                            town.crimeLog.add("SMUGGLE|evaded|" + src.name() + "|0|" + routeOwner + "|" + town.dayIndex);
                        }
                    }
                }
                if (tollAmt > 0) {
                    String companyId = String.valueOf(route.getOrDefault("company-id", ""));
                    boolean companyHeld = !companyId.isBlank() && !"null".equals(companyId);
                    double[] split = TransportMath.split(tollAmt, companyHeld,
                            plugin.getConfig().getDouble("tolls.company-share-percent", 60) / 100.0);
                    boolean companyPaid = false;
                    if (companyHeld && companies.available()) {
                        var co = companies.byId(UUID.fromString(companyId));
                        if (co != null) { companies.companyTreasuryDeposit(co.id(), split[0]); companyPaid = true; }
                    }
                    factions.treasuryDeposit(routeOwner, companyHeld && companyPaid ? split[1] : tollAmt);
                }
            }
            double danger = 0.05 * TransportMath.safetyFactor(mode);
            if (mode == TransportMath.Mode.SHIP) {
                danger *= ShipMath.stormDangerMultiplier(seasonsEnabled() && currentSeason() == SeasonMath.Season.WINTER);
            } else if (mode == TransportMath.Mode.BRIDGE) {
                danger *= SeasonMath.bridgeDangerMultiplier(currentSeason(), seasonsEnabled());
            }
            double lost = 0;
            if (random.nextDouble() < danger) {
                lost = value * 0.3;
                NpcEvents.emit(plugin, "caravan", src.name(), dst.name(),
                        "A caravan from " + src.name() + " to " + dst.name() + " was hit on the "
                                + mode.name().toLowerCase() + " route - 30% of its goods were lost.");
            }
            double delivered = Math.max(0, value - tollAmt - lost);
            if (delivered > 0) factions.treasuryDeposit(dst.id(), delivered);
            arrivalsToday++;
            // Missionaries ride caravans: one destination citizen may drift toward the source's state faith.
            if (faith.available()) {
                String srcFaith = faith.stateFaithOf(src.id());
                if (!srcFaith.isBlank() && random.nextDouble() < 0.3) {
                    List<NpcRecord> dstCitizens = records.values().stream().filter(o -> o.ownerType() == OwnerType.FACTION
                            && o.ownerId().equals(dst.id().toString()) && o.state() == NpcState.ACTIVE).toList();
                    if (!dstCitizens.isEmpty()) {
                        dstCitizens.get(random.nextInt(dstCitizens.size())).setFaith(srcFaith);
                    }
                }
            }
            Map<String, Object> log = new LinkedHashMap<>();
            log.put("from", src.id().toString());
            log.put("to", dst.id().toString());
            log.put("value", value);
            log.put("mode", mode.name());
            log.put("day", town.dayIndex);
            town.caravans.add(log);
            while (town.caravans.size() > 50) town.caravans.remove(0);
        }
    }

    public boolean hasTransitAgreement(UUID a, UUID b) {
        for (Map<String, Object> q : town.infRequests) {
            if (!"TRANSIT".equals(q.get("type")) || !"APPROVED".equals(q.get("state"))) continue;
            String req = String.valueOf(q.get("requester")), tgt = String.valueOf(q.get("target"));
            if ((req.equals(a.toString()) && tgt.equals(b.toString()))
                    || (req.equals(b.toString()) && tgt.equals(a.toString()))) return true;
        }
        return false;
    }

    // ------------------------------------------------------------ infrastructure requests

    public String createInfraRequest(Player p, String type, UUID targetFaction, double offer, String fromRef, String toRef, String mode) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) return "Requests are made by factions.";
        if (targetFaction == null || targetFaction.equals(f.id())) return "Target must be another faction.";
        if (offer > 0 && !factions.treasuryWithdraw(f.id(), offer)) return "Your treasury cannot escrow " + (long) offer + ".";
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("id", UUID.randomUUID().toString());
        q.put("type", type);
        q.put("requester", f.id().toString());
        q.put("target", targetFaction.toString());
        q.put("offer", offer);
        q.put("state", "PENDING");
        q.put("createdDay", town.dayIndex);
        q.put("from", fromRef);
        q.put("to", toRef);
        q.put("mode", mode);
        town.infRequests.add(q);
        save();
        return null;
    }

    public String resolveInfraRequest(Player p, String id, boolean approve) {
        Map<String, Object> q = null;
        for (Map<String, Object> e : town.infRequests) if (id.equals(String.valueOf(e.get("id")))) q = e;
        if (q == null || !"PENDING".equals(q.get("state"))) return "That request is no longer pending.";
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null || !f.id().toString().equals(String.valueOf(q.get("target")))) return "Only the target faction decides.";
        if (!f.leader().equals(p.getUniqueId())) return "Only the target faction's leader decides.";
        UUID requester = UUID.fromString(String.valueOf(q.get("requester")));
        double offer = ((Number) q.getOrDefault("offer", 0.0)).doubleValue();
        if (!approve) {
            if (offer > 0) factions.treasuryDeposit(requester, offer);
            q.put("state", "DENIED");
            save();
            return null;
        }
        q.put("state", "APPROVED");
        if (offer > 0) factions.treasuryDeposit(f.id(), offer); // the fee/concession price goes to the decider
        if ("COMMISSION".equals(String.valueOf(q.get("type"))) || "EXTENSION".equals(String.valueOf(q.get("type")))) {
            // COMMISSION: the requester builds (concession on the target's land).
            // EXTENSION: the target builds, extending its own network toward the requester (offer funds it).
            var rf = "EXTENSION".equals(String.valueOf(q.get("type"))) ? f : factions.byId(requester);
            Location a = BuildEngine.parseLoc(String.valueOf(q.get("from")));
            Location b = BuildEngine.parseLoc(String.valueOf(q.get("to")));
            if (rf != null && a != null && b != null) {
                switch (String.valueOf(q.getOrDefault("mode", "ROAD"))) {
                    case "BRIDGE" -> build.startBridge(rf, a, b, TransportMath.BridgeTier.WOOD);
                    case "TUNNEL" -> build.startTunnel(rf, a, b, false);
                    case "SUBWAY" -> build.startTunnel(rf, a, b, true);
                    case "SHIP" -> build.createSeaRoute(rf, a, b);
                    default -> build.startRoad(rf, a, b);
                }
            }
        }
        save();
        return null;
    }

    // ------------------------------------------------------------ route actions (GUI)

    public String cycleToll(Player p, Map<String, Object> route) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null || !f.id().toString().equals(String.valueOf(route.get("faction-id")))) {
            return "Only the route owner's faction sets its toll.";
        }
        TransportMath.Mode mode = TransportMath.Mode.valueOf(String.valueOf(route.get("mode")));
        int grade = Math.max(0, 3 - ((Number) route.getOrDefault("decayStage", 0)).intValue());
        double cap = TransportMath.maxFare(mode, plugin.getConfig().getDouble("fares.cap-road", 10), grade);
        double cur = ((Number) route.getOrDefault("tollRate", -1.0)).doubleValue();
        double next = cur < 0 ? 0 : cur < cap * 0.25 ? cap * 0.25 : cur < cap * 0.5 ? cap * 0.5
                : cur < cap * 0.75 ? cap * 0.75 : cur < cap ? cap : -1;
        route.put("tollRate", next);
        save();
        return null;
    }

    public String convertRoute(Player p, Map<String, Object> route) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null || !f.id().toString().equals(String.valueOf(route.get("faction-id")))) {
            return "Only the route owner's faction can upgrade it.";
        }
        if (!"TUNNEL".equals(String.valueOf(route.get("mode")))) return "Only tunnels convert to subways.";
        Location a = BuildEngine.parseLoc(String.valueOf(route.get("from")));
        Location b = BuildEngine.parseLoc(String.valueOf(route.get("to")));
        if (a == null || b == null) return "Route endpoints are missing.";
        var proj = build.startTunnel(f, a, b, true);
        if (proj == null) return "Could not start the conversion.";
        proj.put("replacesRoute", String.valueOf(route.get("id")));
        save();
        return null;
    }

    public String blockadeRoute(Player p, Map<String, Object> route) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) return "Blockades are a faction war act.";
        UUID owner = UUID.fromString(String.valueOf(route.get("faction-id")));
        if (f.id().equals(owner)) {
            if ("BLOCKADED".equals(route.get("state"))) { route.put("state", "ACTIVE"); save(); return null; }
            return "You own this route.";
        }
        if (!"SHIP".equals(String.valueOf(route.get("mode")))) return "Only sea routes can be blockaded.";
        if (!factions.atWarBetween(f.id(), owner)) return "Blockades require a declared war.";
        route.put("state", "BLOCKADED");
        NpcEvents.emit(plugin, "blockade", f.name(), "-",
                f.name() + " has BLOCKADED a sea route of " + String.valueOf(route.get("faction-name")) + " - their caravans do not sail.");
        save();
        return null;
    }

    /**
     * §67 addendum (1.5.26, NEW-3): commission a ship for a sea route — the
     * COMBINED gate in one home, like cycleToll/convertRoute/blockadeRoute
     * above. Before this, the text leg checked ownership but not route
     * state and the GUI handler checked state (at render) but not
     * ownership, while BuildEngine.startShipBuild itself was ungated —
     * neither leg enforced both. Now both legs call here: the clicker's
     * faction must OWN the route AND the route must be NEEDS_SHIP.
     */
    public String commissionShip(Player p, Map<String, Object> route, int capacityTier) {
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null || !f.id().toString().equals(String.valueOf(route.get("faction-id")))) {
            return "Ships are commissioned by the route's owner.";
        }
        if (!"NEEDS_SHIP".equals(String.valueOf(route.get("state")))) {
            return "This route is not waiting on a ship.";
        }
        Location port = BuildEngine.parseLoc(String.valueOf(route.get("from")));
        if (port == null) return "The route's port point is unreadable.";
        build.startShipBuild(f, port, String.valueOf(route.get("id")), f.name() + " Ship", capacityTier);
        return null;
    }

    // ============================================================ PHASE 10 (v1.3.0): Great Projects §30, fleet service §29.11, seams

    private boolean gpOn() { return plugin.getConfig().getBoolean("great-projects.enabled", true); }

    /** R24: cathedral approval requires the faction's Faith settlement resolved (no longer settlement-pending). */
    public boolean faithSettlementResolved(UUID factionId) {
        if (!faith.available()) return true; // no Faith layer: no settlement can be pending
        try {
            var p = Bukkit.getPluginManager().getPlugin("ArgutusFaith");
            // §39 (1.5.4, audit LOW-3): fail CLOSED. Faith reported
            // available but its plugin/manager/data is null mid-call —
            // the settlement state is UNKNOWN, and unknown must not
            // open the cathedral gate. (Faith wholly absent is the
            // first branch above: no Faith layer exists at all.)
            if (p == null) return false;
            Object mgr = null;
            try { mgr = p.getClass().getMethod("manager").invoke(p); }
            catch (NoSuchMethodException e) {
                var fld = p.getClass().getDeclaredField("manager"); fld.setAccessible(true); mgr = fld.get(p);
            }
            if (mgr == null) return false;
            Object data = mgr.getClass().getMethod("data").invoke(mgr);
            if (data == null) return false;
            Object s = data.getClass().getMethod("settlement", UUID.class).invoke(data, factionId);
            if (s == null) return false; // unseen by Faith = still pending (§F12 migration rule)
            return !Boolean.TRUE.equals(s.getClass().getMethod("settlementPending").invoke(s));
        } catch (ReflectiveOperationException | RuntimeException e) {
            // Seam unreadable: fall back to the state-faith read — a declared state faith IS a resolved settlement.
            String sf = faith.stateFaithOf(factionId);
            return sf != null && !sf.isBlank();
        }
    }

    /** Propose a Great Project (draft). Returns an error line or null. Joint: partnerNames comma-separated (R22). */
    public String proposeProject(Player actor, String typeName, String partnerNames, String dedication) {
        if (!gpOn()) return "Great Projects are disabled on this server.";
        var f = factions.available() ? factions.factionOf(actor.getUniqueId()) : null;
        if (f == null) return "Great Projects are faction works.";
        var type = com.argutus.npcs.logic.ProjectMath.Type.parse(typeName);
        if (type == null) return "Unknown project type. Types: ROAD, WALLS, CATHEDRAL, HARBOR, AQUEDUCT_GRANARY, HALL, GREAT_WORK.";
        if (!com.argutus.npcs.logic.ProjectMath.typeAvailableFor(type, f.governmentId()))
            return "Your government raises no " + type.display + " (§30.2).";
        var store = town.storeFor(factionKey(f.id()));
        String plot = store.getOrDefault("plot", "");
        if (plot == null || plot.isBlank()) return "Designate a build plot first (/npc point + the town plot), §30.3.";
        var rec = new com.argutus.npcs.store.ProjectStore.ProjectRec();
        rec.id = UUID.randomUUID().toString();
        rec.type = type.name();
        rec.hostFaction = f.id().toString(); rec.hostName = f.name();
        rec.partners.add(f.id().toString());
        if (partnerNames != null && !partnerNames.isBlank()) {
            for (String pn : partnerNames.split(",")) {
                var pf = factions.allFactions().stream().filter(x -> x.name().equalsIgnoreCase(pn.trim())).findFirst().orElse(null);
                if (pf == null) return "No faction named '" + pn.trim() + "'.";
                if (!rec.partners.contains(pf.id().toString())) rec.partners.add(pf.id().toString());
            }
        }
        rec.state = "DRAFT";
        rec.anchorRef = plot;
        rec.originalBuilder = f.id().toString(); rec.originalBuilderName = f.name();
        rec.dedication = dedication == null ? "" : dedication;
        rec.priority = (int) projectStore.ofFaction(f.id()).stream().filter(x -> "ACTIVE".equals(x.state)).count();
        projectStore.projects.put(rec.id, rec);
        save();
        postEvent("PROJECT_PROPOSED", f.name() + " proposed a Great Project: " + type.display
                + (rec.partners.size() > 1 ? " (joint, " + rec.partners.size() + " partners)" : "") + ". Awaiting approval.");
        return null;
    }

    /** Approve a draft (leader of EVERY partner for joint projects, R22; cathedral gate R24; tier cap R20). */
    public String approveProject(Player actor, String projectId) {
        var rec = projectStore.projects.get(projectId);
        if (rec == null) return "No such project.";
        if (!"DRAFT".equals(rec.state)) return "Only drafts can be approved.";
        var type = com.argutus.npcs.logic.ProjectMath.Type.parse(rec.type);
        for (String pid : rec.partners) {
            var pf = factions.byId(UUID.fromString(pid));
            if (pf == null) return "A partner faction no longer exists.";
            boolean leaderHere = pf.leader() != null && pf.leader().equals(actor.getUniqueId());
            // Joint approval is recorded per partner: the surface caller approves for their own faction;
            // activation requires every partner's approval flag in the log.
            if (leaderHere && !rec.log.contains("approved:" + pid)) rec.log.add("approved:" + pid);
        }
        var actorFaction = factions.factionOf(actor.getUniqueId());
        if (actorFaction == null || !rec.partners.contains(actorFaction.id().toString())
                || actorFaction.leader() == null || !actorFaction.leader().equals(actor.getUniqueId()))
            return "Project approval is a partner-faction LEADER act (R22: every partner leader approves).";
        long approved = rec.partners.stream().filter(pid -> rec.log.contains("approved:" + pid)).count();
        if (approved < rec.partners.size()) { save(); return "Recorded your approval — joint project awaits " + (rec.partners.size() - approved) + " partner leader(s)."; }
        if (type == com.argutus.npcs.logic.ProjectMath.Type.CATHEDRAL && !faithSettlementResolved(UUID.fromString(rec.hostFaction)))
            return "A cathedral is a state answer: the faction's Faith settlement must be resolved first (R24).";
        var host = factions.byId(UUID.fromString(rec.hostFaction));
        int cap = com.argutus.npcs.logic.ProjectMath.maxConcurrent(tierOf(UUID.fromString(rec.hostFaction)).name(),
                plugin.getConfig().getInt("great-projects.max-concurrent-hamlet", 1),
                plugin.getConfig().getInt("great-projects.max-concurrent-town", 2),
                plugin.getConfig().getInt("great-projects.max-concurrent-city", 3));
        if (cap <= 0) return "Your settlement tier supports no concurrent Great Projects yet (R20: Hamlet 1 / Town 2 / City 3).";
        if (projectStore.activeCount(UUID.fromString(rec.hostFaction)) >= cap)
            return "Concurrency cap reached for your tier (" + cap + ") — finish or abandon one first (R20).";
        rec.state = "ACTIVE"; rec.startDay = town.dayIndex; rec.approvedBy = actor.getName();
        save();
        postEvent("PROJECT_STARTED", (host != null ? host.name() : rec.hostName) + " begins a Great Project: " + type.display
                + (rec.dedication.isBlank() ? "" : " — dedicated: " + rec.dedication) + ".");
        return null;
    }

    public String projectControl(Player actor, String projectId, String action) {
        var rec = projectStore.projects.get(projectId);
        if (rec == null) return "No such project.";
        var f = factions.available() ? factions.factionOf(actor.getUniqueId()) : null;
        if (f == null || !rec.partners.contains(f.id().toString())) return "Not your faction's project.";
        switch (action.toLowerCase()) {
            case "pause" -> { if ("ACTIVE".equals(rec.state)) { rec.state = "PAUSED"; rec.pauseReason = "paused by leadership"; } }
            case "resume" -> { if ("PAUSED".equals(rec.state)) { rec.state = "ACTIVE"; rec.pauseReason = ""; } }
            case "abandon" -> {
                if ("ACTIVE".equals(rec.state) || "PAUSED".equals(rec.state) || "DRAFT".equals(rec.state)) {
                    rec.state = rec.stage > 0 ? "RUIN" : "ABANDONED";
                    projectStore.annals.add(town.dayIndex + "|ABANDONED|" + rec.type + "|" + rec.hostName + "|stage " + rec.stage);
                    postEvent("PROJECT_ABANDONED", rec.hostName + " abandoned its " + rec.type + " at stage " + rec.stage + " — what stands, stands (§30.8).");
                }
            }
            case "demolish" -> {
                if ("RUIN".equals(rec.state) || "COMPLETE".equals(rec.state) || "ABANDONED".equals(rec.state)) {
                    projectStore.annals.add(town.dayIndex + "|DEMOLISHED|" + rec.type + "|" + rec.hostName + "|by " + f.name());
                    projectStore.projects.remove(rec.id);
                    postEvent("PROJECT_DEMOLISHED", f.name() + " demolished the " + rec.type + " (salvage per §30.8 returns to the material chest).");
                } else return "Only ruins and completed projects can be demolished.";
            }
            default -> { return "Unknown project action."; }
        }
        save();
        return null;
    }

    /** R25 rededication: append-only — the old name is never edited out. */
    public String rededicateProject(Player actor, String projectId, String newName) {
        var rec = projectStore.projects.get(projectId);
        if (rec == null) return "No such project.";
        var f = factions.available() ? factions.factionOf(actor.getUniqueId()) : null;
        if (f == null || !rec.hostFaction.equals(f.id().toString()) || f.leader() == null || !f.leader().equals(actor.getUniqueId()))
            return "Rededication is the host faction leader's act.";
        rec.dedicationHistory.add(town.dayIndex + ": " + (rec.dedication.isBlank() ? "(unnamed)" : rec.dedication) + " -> " + newName);
        rec.dedication = newName;
        projectStore.annals.add(town.dayIndex + "|REDEDICATED|" + rec.type + "|" + rec.hostName + "|" + newName);
        save();
        return null;
    }

    /** R21: name a company as supplier and/or general contractor for a project. */
    public String setProjectCompany(Player actor, String projectId, String kind, String companyName) {
        var rec = projectStore.projects.get(projectId);
        if (rec == null) return "No such project.";
        if (!companies.available()) return "ArgutusCompanies is not present.";
        var co = companies.allCompanies().stream().filter(x -> x.name().equalsIgnoreCase(companyName)).findFirst().orElse(null);
        if (co == null) return "No company named '" + companyName + "'.";
        if ("supplier".equalsIgnoreCase(kind)) rec.supplierCompany = co.id().toString();
        else if ("contractor".equalsIgnoreCase(kind)) rec.contractorCompany = co.id().toString();
        else return "Kind must be supplier or contractor (R21: companies serve as both).";
        save();
        return null;
    }

    public List<String> projectLines(UUID factionId) {
        List<String> out = new ArrayList<>();
        for (var rec : projectStore.ofFaction(factionId)) {
            var type = com.argutus.npcs.logic.ProjectMath.Type.parse(rec.type);
            out.add(type.display + " [" + rec.state + "] stage " + Math.min(rec.stage + 1, type.stages) + "/" + type.stages
                    + (rec.dedication.isBlank() ? "" : " — " + rec.dedication)
                    + " · builder credit: " + rec.originalBuilderName
                    + (rec.partners.size() > 1 ? " · joint x" + rec.partners.size() : "")
                    + (!rec.pauseReason.isBlank() ? " · " + rec.pauseReason : "")
                    + " · id " + rec.id.substring(0, 8));
        }
        if (out.isEmpty()) out.add("No Great Projects. Propose one: /npc project propose <type>.");
        return out;
    }

    /** Daily §30 pass: stage draws from the material chest (shortfall pauses, §30.5), workforce per §30.6, one stage per cycle. */
    public void projectsDaily() {
        pilgrimageRequestsDaily();
        if (!gpOn() || !factions.available()) return;
        for (var rec : new ArrayList<>(projectStore.projects.values())) {
            if (!"ACTIVE".equals(rec.state)) continue;
            var host = factions.byId(UUID.fromString(rec.hostFaction));
            if (host == null) continue;
            var type = com.argutus.npcs.logic.ProjectMath.Type.parse(rec.type);
            if (type == null || rec.stage >= type.stages) continue;
            // Stage draw at stage start only (§30.5): progress==0 means the stage has not drawn yet.
            if (rec.progress <= 0) {
                var bill = com.argutus.npcs.logic.ProjectMath.stageBill(type, rec.stage, host.governmentId(),
                        plugin.getConfig().getDouble("great-projects.great-work.bill-multiplier", 10));
                String shortfall = tryDrawStageBill(host, bill);
                if (shortfall != null) {
                    rec.state = "PAUSED"; rec.pauseReason = "stage " + (rec.stage + 1) + " waiting: " + shortfall;
                    continue;
                }
                rec.log.add("day " + town.dayIndex + ": stage " + (rec.stage + 1) + " materials drawn");
            }
            // Workforce: citizens of the host not on survival duty, honoring the job floor (§30.6).
            List<NpcRecord> citizens = citizensOf(host.id());
            int total = citizens.size();
            int survival = Math.min(total, 2);
            var alloc = com.argutus.npcs.logic.ProjectMath.allocate(total, survival,
                    plugin.getConfig().getInt("great-projects.workforce-job-floor-percent", 60),
                    List.of(rec.id), List.of(4));
            int builders = alloc.getOrDefault(rec.id, 0);
            if (!rec.contractorCompany.isBlank()) builders += 4; // R21 general contractor crew: paid labor, additional (§30.6)
            if (builders <= 0) { rec.pauseReason = "no builders available under the §30.6 priority rule"; continue; }
            double size = com.argutus.npcs.logic.ProjectMath.stageSize(type, rec.stage, 1.0);
            rec.progress = com.argutus.npcs.logic.ProjectMath.progressAfterCycle(rec.progress, builders, 0.28, size);
            rec.pauseReason = "";
            if (com.argutus.npcs.logic.ProjectMath.stageCompletes(rec.progress, size)) {
                rec.stage++; rec.progress = 0;
                postEvent("PROJECT_STAGE", host.name() + "'s " + type.display + " completes stage " + rec.stage + "/" + type.stages + ".");
                if (rec.stage >= type.stages) completeProject(rec, host, type);
            }
        }
        // R23 conquest pass: a project whose host claim changed hands passes to the conqueror as an adoptable ruin, builder credit permanent.
        for (var rec : new ArrayList<>(projectStore.projects.values())) {
            if (!"ACTIVE".equals(rec.state) && !"PAUSED".equals(rec.state)) continue;
            var loc = BuildEngine.parseLoc(rec.anchorRef);
            if (loc == null) continue;
            var owner = factions.claimOwnerAt(loc);
            if (owner != null && !rec.partners.contains(owner.id().toString())) {
                String oldHost = rec.hostName;
                rec.state = "RUIN";
                rec.hostFaction = owner.id().toString(); rec.hostName = owner.name();
                rec.partners = new ArrayList<>(List.of(owner.id().toString()));
                projectStore.annals.add(town.dayIndex + "|CONQUERED|" + rec.type + "|" + oldHost + " -> " + owner.name()
                        + "|builder credit: " + rec.originalBuilderName);
                postEvent("PROJECT_CONQUERED", "The " + rec.type + " of " + oldHost + " passes to " + owner.name()
                        + " as an adoptable ruin — builder credit stays with " + rec.originalBuilderName + " (R23). The conqueror may resume or raze it.");
            }
        }
        save();
    }

    private String tryDrawStageBill(FactionsHook.FactionInfo host, Map<String, Integer> bill) {
        var store = town.storeFor(factionKey(host.id()));
        var inv = BuildEngine.chestInventoryAt(store.getOrDefault("material", ""));
        if (inv == null) return "no material chest designated";
        var totals = BuildEngine.chestTotals(inv);
        for (var e : bill.entrySet())
            if (totals.getOrDefault(e.getKey(), 0) < e.getValue())
                return e.getKey() + " " + totals.getOrDefault(e.getKey(), 0) + "/" + e.getValue() + " (buy contracts post per §21.2)";
        for (var e : bill.entrySet()) {
            var mat = Material.matchMaterial(e.getKey());
            if (mat != null) BuildEngine.consume(inv, mat, e.getValue());
        }
        return null;
    }

    private void completeProject(com.argutus.npcs.store.ProjectStore.ProjectRec rec, FactionsHook.FactionInfo host,
                                 com.argutus.npcs.logic.ProjectMath.Type type) {
        rec.state = "COMPLETE"; rec.completeDay = town.dayIndex;
        projectStore.annals.add(town.dayIndex + "|COMPLETED|" + rec.type + "|" + rec.hostName + "|builder credit: " + rec.originalBuilderName
                + (rec.dedication.isBlank() ? "" : "|dedicated: " + rec.dedication));
        postEvent("PROJECT_COMPLETE", host.name() + " completes a Great Project: " + type.display
                + (rec.dedication.isBlank() ? "" : " — " + rec.dedication) + ". Annals entry filed; triumph to Crown's ledger (delta "
                + plugin.getConfig().getInt("great-projects.completion-legitimacy-delta", 4) + ", via Crown's own API).");
        boolean filed = fileCrownTriumph(host.id(), plugin.getConfig().getInt("great-projects.completion-legitimacy-delta", 4),
                type.display + " completed by " + host.name());
        if (!filed) projectStore.annals.add(town.dayIndex + "|TRIUMPH-LEDGERED|" + rec.type + "|" + rec.hostName
                + "|Crown exposes no legitimacy append in this build - triumph ledgered here, never faked (§30.10)");
        if (type == com.argutus.npcs.logic.ProjectMath.Type.GREAT_WORK) {
            String deliver = host.leader() != null ? host.leader().toString() : "";
            String minted = artifacts.mintGreatWorkArtifact(rec.hostFaction,
                    rec.greatWorkClazz.isBlank() ? "MASTERWORK" : rec.greatWorkClazz,
                    rec.greatWorkName.isBlank() ? rec.dedication : rec.greatWorkName,
                    rec.greatWorkMaterial.isBlank() ? "NETHERITE_INGOT" : rec.greatWorkMaterial,
                    rec.makersLabel.isBlank() ? ("Master crew of " + rec.hostName) : rec.makersLabel, deliver);
            if (minted == null || minted.isBlank()) {
                rec.mintResult = "LEDGERED";
                projectStore.mintLedger.add(rec.hostFaction + "|" + rec.greatWorkClazz + "|" + rec.greatWorkName + "|"
                        + rec.greatWorkMaterial + "|" + rec.makersLabel + "|" + deliver + "|" + town.dayIndex);
                postEvent("GREAT_WORK_MINT_LEDGERED", "The Great Work of " + host.name() + " is complete, but ArgutusArtifacts did not mint — the mint intent is LEDGERED in projects.yml, never faked (§30.2.7).");
            } else {
                rec.mintResult = minted;
                postEvent("GREAT_WORK_MINTED", "The Great Work of " + host.name() + " produces its artifact: " + minted + " (Artifacts §A3.6).");
            }
        }
    }

    /** §30.10: file the triumph through Crown's OWN ledger API (see CrownTriumphFiler); false = ledger here instead. */
    private boolean fileCrownTriumph(UUID factionId, int delta, String label) {
        try {
            var p = Bukkit.getPluginManager().getPlugin("ArgutusCrown");
            if (p == null) return false;
            return com.argutus.npcs.hook.CrownTriumphFiler.file(p, factionId, delta, label);
        } catch (RuntimeException e) { return false; }
    }

    /** §30.11/R26 road-speed tick helper: true when the player stands on a completed project-road segment of their own faction. */
    public boolean projectRoadSpeedFor(Player p) {
        if (!plugin.getConfig().getBoolean("roads.player-speed-enabled", true) || !factions.available()) return false;
        var f = factions.factionOf(p.getUniqueId());
        if (f == null) return false;
        for (var seg : town.roads) {
            if (!Boolean.TRUE.equals(seg.get("project-road"))) continue;
            if (!f.id().toString().equals(String.valueOf(seg.get("faction-id")))) continue;
            if (!"COMPLETE".equals(String.valueOf(seg.get("state")))) continue;
            var a = BuildEngine.parseLoc(String.valueOf(seg.get("from")));
            if (a != null && a.getWorld() == p.getWorld() && a.distanceSquared(p.getLocation()) < 100) return true;
        }
        return false;
    }

    // ------------------------------------------------------------ §29.11 fleet service (via MercenaryManager-facing surface)

    /** A band's naval capability, earned from its sea-service record (§29.11). */
    public String bandCapability(String bandId) {
        var b = mercStore.band(bandId);
        if (b == null) return "LAND";
        return com.argutus.npcs.logic.FleetMath.capabilityFor(b.seaServiceDays, b.hasLandRecord,
                plugin.getConfig().getDouble("mercenaries.fleet.sea-service-days", 10)).name();
    }

    /** Record sea time for a band's roster (escort/trade sailings) — the earning path for the naval attribute. */
    public void recordSeaService(String bandId, double days) {
        var b = mercStore.band(bandId);
        if (b == null || days <= 0) return;
        String before = bandCapability(bandId);
        b.seaServiceDays += days;
        String after = bandCapability(bandId);
        if (!before.equals(after)) postEvent("BAND_NAVAL", b.name + " earns the " + after + " attribute — " + (long) b.seaServiceDays + " days of sea service (§29.11).");
        save();
    }

    // ------------------------------------------------------------ sibling seams (Schemes / Tournaments / §25.9 cast)

    /** Schemes §S3.4 probe, exact shape: true when the schemer holds a TURNED (double) agent inside the target. */
    public boolean agentTurned(UUID schemerFaction, UUID targetFaction) {
        if (schemerFaction == null || targetFaction == null) return false;
        for (NpcRecord r : records.values())
            if (r.isAgent() && r.coverTurned()
                    && schemerFaction.toString().equals(r.coverHandler())
                    && targetFaction.toString().equals(r.coverTarget())) return true;
        return false;
    }

    /** Schemes CI probe, exact shape: the faction's counter-intelligence posture 0..1 (funded sweeps scaled by guard + investigator staffing). */
    public double counterIntelligence(UUID factionId) {
        if (factionId == null) return 0;
        double funding = sweepFunding(factionId);
        if (funding <= 0) return 0;
        long guards = records.values().stream().filter(r -> r.ownerType() == OwnerType.FACTION
                && factionId.toString().equals(r.ownerId()) && r.role() == NpcRole.GUARD
                && r.state() == NpcState.ACTIVE).count();
        long investigators = records.values().stream().filter(r -> r.ownerType() == OwnerType.FACTION
                && factionId.toString().equals(r.ownerId()) && r.education() > 0
                && r.state() == NpcState.ACTIVE).count();
        var tf = factions.available() ? factions.byId(factionId) : null;
        String gov = tf != null ? tf.governmentId() : "";
        double chance = EspionageMath.sweepCatchChance((int) guards, (int) investigators,
                plugin.getConfig().getDouble("espionage.sweep-base-per-staff", 0.04),
                "technocracy".equalsIgnoreCase(gov),
                plugin.getConfig().getDouble("espionage.technocracy-surveillance-mult", 1.5),
                "fascist".equalsIgnoreCase(gov),
                plugin.getConfig().getDouble("espionage.fascist-loyalty-bonus", 0.10),
                plugin.getConfig().getDouble("espionage.sweep-catch-cap", 0.85));
        return Math.max(0, Math.min(1, chance));
    }

    /** Schemes CI probe companion, exact shape: the faction's funded sweep amount per day (0 = unfunded). */
    public double sweepFunding(UUID factionId) {
        return factionId == null ? 0 : esp.sweepFunding.getOrDefault(factionId.toString(), 0.0);
    }

    /** Public kill-citizen seam (Schemes §S7.3 assassination): the citizen DIES through the full death pipeline (waterfall + memorial). */
    public boolean killCitizen(UUID citizenId) {
        NpcRecord r = citizenId == null ? null : records.get(citizenId);
        if (r == null || r.state() == NpcState.DEAD || r.state() == NpcState.QUIT) return false;
        dieNaturally(r, "was assassinated");
        return true;
    }
    /** String-id overload the Schemes probe also tries. */
    public boolean killCitizen(String citizenId) {
        try { return killCitizen(UUID.fromString(citizenId)); } catch (Exception e) { return false; }
    }

    /** §25.9 politics cast surface for siblings: kin / ambassador / hostage / heir / spouse flags of a citizen, as a snapshot map. */
    public Map<String, Object> politicsCast(UUID citizenId) {
        Map<String, Object> out = new LinkedHashMap<>();
        NpcRecord r = citizenId == null ? null : records.get(citizenId);
        if (r == null) return out;
        out.put("id", r.id().toString()); out.put("name", r.name());
        out.put("ambassador", isAmbassador(r)); out.put("ambassadorTo", r.ambassadorTo());
        out.put("hostage", r.state() == NpcState.PRISONER || town.prisoners.containsKey(r.id().toString()));
        out.put("spousePlayer", spouseOf(r.id()) != null || designatedHeirOf(r.id()) != null);
        out.put("heir", designatedHeirOf(r.id()) != null);
        out.put("parentA", r.parentA()); out.put("parentB", r.parentB());
        out.put("kin", !r.parentA().isBlank() || !r.parentB().isBlank());
        out.put("faith", faithOfRecord(r)); out.put("ideology", r.ideology());
        out.put("state", r.state().name()); out.put("ownerType", r.ownerType().name()); out.put("ownerId", r.ownerId());
        return out;
    }
    public Map<String, Object> politicsCast(String citizenId) {
        try { return politicsCast(UUID.fromString(citizenId)); } catch (Exception e) { return Map.of(); }
    }

    /** Tournaments R29 seam: deposit into a citizen's purse (champion personal shares). Returns false when no living record matches. */
    public boolean depositCitizenPurse(UUID citizenId, double amount) {
        NpcRecord r = citizenId == null ? null : records.get(citizenId);
        if (r == null || amount <= 0 || r.state() == NpcState.DEAD || r.state() == NpcState.QUIT) return false;
        r.setPurseBalance(r.purseBalance() + amount);
        save();
        return true;
    }
    public boolean depositCitizenPurse(String citizenId, double amount) {
        try { return depositCitizenPurse(UUID.fromString(citizenId), amount); } catch (Exception e) { return false; }
    }
    /** Companion read for the same seam family. */
    public double citizenPurse(UUID citizenId) {
        NpcRecord r = citizenId == null ? null : records.get(citizenId);
        return r == null ? -1 : r.purseBalance();
    }

    /** Companies §19.15 seam (citizen investors): withdraw from a citizen's
     *  purse for a share purchase. The purse is the ONLY citizen money store -
     *  Companies reaches it here, never through a shadow balance. Returns
     *  false when the citizen is unknown, dead/departed, or cannot cover it. */
    public boolean withdrawCitizenPurse(UUID citizenId, double amount) {
        NpcRecord r = citizenId == null ? null : records.get(citizenId);
        if (r == null || amount <= 0 || r.state() == NpcState.DEAD || r.state() == NpcState.QUIT) return false;
        if (r.purseBalance() < amount - 1e-9) return false;
        r.setPurseBalance(Math.round((r.purseBalance() - amount) * 100.0) / 100.0);
        save();
        return true;
    }
    /** Companies §19.15 seam: can a payout to this citizen actually land? */
    public boolean citizenReceivable(UUID citizenId) {
        NpcRecord r = citizenId == null ? null : records.get(citizenId);
        return r != null && r.state() != NpcState.DEAD && r.state() != NpcState.QUIT;
    }
    /** Companies §19.15 seam: display name for the market registry, null when unknown. */
    public String citizenName(UUID citizenId) {
        NpcRecord r = citizenId == null ? null : records.get(citizenId);
        return r == null ? null : r.name();
    }

    /** §28.10d ARENA registration API: sibling plugins register a building type into the designation catalog. */
    public boolean registerBuildingType(String type, String registrant) {
        if (type == null || type.isBlank()) return false;
        projectStore.registeredBuildingTypes.put(type.trim().toUpperCase(), registrant == null ? "" : registrant);
        save();
        return true;
    }
    public boolean isBuildingTypeRegistered(String type) {
        return type != null && projectStore.registeredBuildingTypes.containsKey(type.trim().toUpperCase());
    }
    public Map<String, String> registeredBuildingTypes() { return Map.copyOf(projectStore.registeredBuildingTypes); }

    // ------------------------------------------------------------ Faith pilgrimage REQUEST KIND (§F13.11 / §F13.4)

    /**
     * File a citizen pilgrimage request on the /npc requests board with
     * kind=PILGRIMAGE — the native request kind that closes Faith
     * 1.2.0's named exception (its `send` grant act was interim).
     * Grant/deny rides officerDecideRequest; a grant puts the citizen
     * into transit via Faith's own pilgrimage machinery when present,
     * else the request records GRANTED-LEDGERED and says so.
     */
    public String filePilgrimageRequest(NpcRecord r, String siteLabel) {
        if (r == null) return "No such citizen.";
        for (var q : town.citizenRequests)
            if ("PILGRIMAGE".equals(String.valueOf(q.get("kind"))) && r.id().toString().equals(String.valueOf(q.get("npc"))))
                return r.name() + " already has a pilgrimage request open.";
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("id", UUID.randomUUID().toString());
        q.put("kind", "PILGRIMAGE");
        q.put("npc", r.id().toString());
        q.put("name", r.name());
        q.put("ownerKey", ownerKeyOf(r));
        q.put("item", "PILGRIMAGE");
        q.put("site", siteLabel == null ? "" : siteLabel);
        q.put("qty", 1); q.put("reward", 0.0);
        q.put("faith", faithOfRecord(r));
        q.put("expiresDay", town.dayIndex + 30);
        town.citizenRequests.add(q);
        save();
        return null;
    }

    /** Generation side (§F13.4): citizens of a faith with pressure events request pilgrimage leave; confirmation (cured) requests outrank all. */
    private void pilgrimageRequestsDaily() {
        if (!faith.available()) return;
        for (NpcRecord r : records.values()) {
            if (r.kind() != NpcKind.CITIZEN || r.state() != NpcState.ACTIVE || isChild(r)) continue;
            String fth = faithOfRecord(r);
            if (fth == null || fth.isBlank()) continue;
            boolean hasActive = town.citizenRequests.stream().anyMatch(q -> r.id().toString().equals(String.valueOf(q.get("npc"))));
            if (hasActive) continue;
            double chance = plugin.getConfig().getDouble("pilgrimage.citizen-request-chance-per-day", 0.02);
            if (random.nextDouble() >= chance) continue;
            filePilgrimageRequest(r, "temple of " + fth);
        }
    }

    // ------------------------------------------------------------ Tradition deed-progress producers (Factions 1.6.0 API)

    /** Feed one NPCs-owned ledger fact into Factions' recordTraditionProgress, once per enable per (faction, deed). */
    private void feedTradition(UUID factionId, String deedKey, double delta, boolean npcFaction) {
        String key = factionId + "|" + deedKey;
        if (delta <= 0 || traditionFed.contains(key)) return;
        if (tradition.recordTraditionProgress(factionId, deedKey, delta, npcFaction)) traditionFed.add(key);
    }

    /** Ports/caravans/schools: the three NPCs-owned ledgers Factions 1.6.0 awaits producers for. */
    public void traditionProducersDaily() {
        if (!factions.available()) return;
        for (var f : factions.allFactions()) {
            boolean npcF = phase9.isNpcFaction(f.id().toString());
            // PORTS: a commissioned ship on a SHIP route = one port-day (SEAFARING deed "port_days").
            boolean portDay = town.ships.stream().anyMatch(s -> f.id().toString().equals(String.valueOf(s.get("faction-id"))))
                    && town.routes.stream().anyMatch(rt -> "SHIP".equals(String.valueOf(rt.get("mode")))
                            && f.id().toString().equals(String.valueOf(rt.get("faction-id"))));
            if (portDay) feedTradition(f.id(), "port_days", 1, npcF);
            // CARAVANS: completed caravan journeys on ROAD routes today (HORSE_LORDS deed "road_journeys").
            long journeys = town.caravans.stream().filter(c -> "ROAD".equals(String.valueOf(c.get("mode")))
                    && (f.id().toString().equals(String.valueOf(c.get("from"))) || f.id().toString().equals(String.valueOf(c.get("to"))))).count();
            if (journeys > 0) { feedTradition(f.id(), "road_journeys", journeys, npcF); }
            // SCHOOLS: an operating school (completed SCHOOL + a TEACHER-role citizen) = one school-day (ARCHIVISTS deed "school_days").
            boolean school = build.completedCount(f.id(), "SCHOOL") > 0
                    && citizensOf(f.id()).stream().anyMatch(r -> r.role() == NpcRole.TEACHER);
            if (school) feedTradition(f.id(), "school_days", 1, npcF);
        }
    }


    // ------------------------------------------------------------ §M quests (1.5.36, patch N-1: IA-2 + N-2)

    /** Config: the quests block's family toggles as the pure selector's set. */
    private java.util.Set<String> questEnabledFamilies() {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (var f : com.argutus.npcs.logic.QuestNeedsMath.Family.values())
            if (plugin.getConfig().getBoolean("quests.families." + f.name().toLowerCase(), true)) out.add(f.name());
        return out;
    }

    private double questReward(com.argutus.npcs.logic.QuestNeedsMath.Family f) {
        double def = switch (f) {
            case C1 -> 100; case C2 -> 150; case C3 -> 120; case C4 -> 200; case C5 -> 200; case F1 -> 200;
        };
        return plugin.getConfig().getDouble("quests.reward-" + f.name().toLowerCase(), def);
    }

    /** A town's quest-relevant state, snapshotted from the same reads the Director already judges. */
    private com.argutus.npcs.logic.QuestNeedsMath.Needs questNeedsFor(FactionsHook.FactionInfo f) {
        var dash = dashboardFor(f, phase9.isNpcFaction(f.id().toString()));
        int injured = 0; boolean guardPressure = false;
        for (NpcRecord r : citizensOf(f.id())) {
            if (r.injured()) { injured++; if (r.role() == NpcRole.GUARD) guardPressure = true; }
        }
        if (!guardPressure) guardPressure = town.grievances.stream().anyMatch(g -> g.startsWith(f.id() + "|"));
        UUID pilgrim = null;
        for (NpcRecord r : citizensOf(f.id())) if (pilgrimActive(r.id())) { pilgrim = r.id(); break; }
        boolean atWar = false;
        if (factions.available()) for (var other : factions.allFactions())
            if (!other.id().equals(f.id()) && factions.atWarBetween(f.id(), other.id())) { atWar = true; break; }
        String bossId = plugin.getConfig().getString("quests.c5-boss-id", "");
        boolean stockNeed = injured > 0 && plugin.getConfig().getBoolean("quests.c1-stock-need-on-injury", true);
        return new com.argutus.npcs.logic.QuestNeedsMath.Needs(injured, guardPressure,
                dash.foodDays(), plugin.getConfig().getInt("director.food-reserve-days", 5),
                stockNeed, pilgrim, atWar, bossId, mmo.encounterSourceExists(bossId), questEnabledFamilies());
    }

    /**
     * §M/IA-2 (1.5.36) THE DIRECTOR QUEST PASS — runs inside the Director's
     * existing pass cadence (runPlayerDirector + runNpcFactionDirector,
     * beside the §50/§56/§58/§60 passes, under capital-AI + mandate gates
     * judged by the callers). Needs→family selection is the pure
     * QuestNeedsMath; every coin is judged through directorCanSpend
     * exactly like material contracts (NPC factions: the reserve floor,
     * as with their contracts), ADDITIONALLY through
     * MmoHook.questPostingAllowed BEFORE any escrow moves, and the
     * whole pass suspends under the §65.5 runway rule — the same check
     * the §72 bonus beat suspends on (QuestNeedsMath.suspended over the
     * dashboard runway). One quest per faction per pass, and never a
     * duplicate of a live board row with the same description.
     */
    private void directorQuestPass(FactionsHook.FactionInfo f, NpcFactionStore.DirectorEntry entry,
                                   NpcFactionStore.FactionEntry npcEntry) {
        if (!plugin.getConfig().getBoolean("quests.enabled", true)
                || !plugin.getConfig().getBoolean("quests.director-posting", true)) return;
        if (!companies.available() || !mmo.available()) return;
        Town town = towns.capitalOf(f.id());
        if (town == null || town.dissolved) return;
        var dash = dashboardFor(f, npcEntry != null);
        int runwayThreshold = plugin.getConfig().getInt("director.sustainability-runway-days", 30);
        if (com.argutus.npcs.logic.QuestNeedsMath.suspended(dash.runwayDays(), runwayThreshold)) return; // §65.5: wages, food, housing outrank adventure
        var needs = questNeedsFor(f);
        var famOpt = com.argutus.npcs.logic.QuestNeedsMath.select(needs);
        if (famOpt.isEmpty()) return;
        var fam = famOpt.get();
        double reward = questReward(fam);
        if (!com.argutus.npcs.logic.QuestPostFlow.rewardPostable(reward)) return;
        // Dedupe: a live row with this exact description already carries the need.
        String desc = com.argutus.npcs.logic.QuestNeedsMath.description(fam, town.name);
        for (var ct : companies.openContracts())
            if (desc.equals(ct.description()) && f.id().equals(ct.posterId())) return;
        boolean directorGate = entry != null ? directorCanSpend(entry, reward)
                : dash.treasury() - reward >= dash.reserveFloor();
        boolean moduleAllowed = mmo.questPostingAllowed(f.id(), "TOWN", reward); // IA-5 caps — BEFORE escrow moves
        if (!com.argutus.npcs.logic.QuestPostFlow.mayWithdraw(true, false, directorGate, moduleAllowed)) return;
        String err = postQuestEscrowed(f, town, fam, reward, needs, "TOWN");
        if (err == null) {
            if (entry != null) {
                entry.spentToday += reward;
                NpcFactionStore.logActivity(entry, this.town.dayIndex, "POST_QUEST", reward,
                        "Quest: " + fam.name() + " (" + fam.label() + ") for " + town.name, "-", "-");
            } else if (npcEntry != null) {
                NpcFactionStore.logFaction(npcEntry, this.town.dayIndex,
                        "Posted a quest: " + fam.name() + " (" + fam.label() + ") for " + town.name + " — " + (long) reward + " escrowed from the treasury.");
            }
        }
    }

    /**
     * The ONE quest posting flow (Director + ruler share it): escrow is
     * withdrawn from the town's faction treasury first (the Director
     * contract rail), the contract posts (C1 as a DELIVERY to the town's
     * designated store chest, everything else SERVICE), then the module
     * registers the objective. A registerQuest refusal unwinds exactly
     * as QuestPostFlow.onRegister rules: cancel the OPEN contract +
     * refund the escrow to the treasury. Returns null on success, else
     * the refusal line (with every coin already refunded).
     */
    private String postQuestEscrowed(FactionsHook.FactionInfo f, Town town,
                                     com.argutus.npcs.logic.QuestNeedsMath.Family fam, double reward,
                                     com.argutus.npcs.logic.QuestNeedsMath.Needs needs, String giverKind) {
        String desc = com.argutus.npcs.logic.QuestNeedsMath.description(fam, town.name);
        if (!mmo.questFamilyKnown(fam.name())) return "The module does not know the " + fam.name() + " family.";
        if (!factions.treasuryWithdraw(f.id(), reward)) return "The treasury cannot cover " + (long) reward + ".";
        UUID contractId;
        if (fam == com.argutus.npcs.logic.QuestNeedsMath.Family.C1) {
            String item = plugin.getConfig().getString("quests.c1-item", "PAPER");
            int amount = Math.max(1, plugin.getConfig().getInt("quests.c1-amount", 16));
            if (needs != null && needs.foodDays() < needs.foodReserveDays() && !needs.stockNeed()) {
                item = plugin.getConfig().getString("quests.c1-food-item", "BREAD");
            }
            contractId = companies.postDeliveryContract("FACTION", f.id(), f.name(), f.governmentId(),
                    item, amount, desc, reward, plugin.getConfig().getLong("quests.expiry-hours", 72));
            if (contractId != null) stampDirectorContract(contractId, f, flavorStoreEntry(item));
        } else {
            contractId = companies.postServiceContract("FACTION", f.id(), f.name(), f.governmentId(), desc, reward, plugin.getConfig().getLong("quests.expiry-hours", 72));
        }
        if (contractId == null) { factions.treasuryDeposit(f.id(), reward); return "The board refused the posting — escrow refunded."; }
        var spec = questSpecFor(f, town, fam, needs);
        boolean registered = mmo.registerQuest(fam.name(), contractId, f.id(), giverKind, null, spec);
        switch (com.argutus.npcs.logic.QuestPostFlow.onRegister(registered, true)) {
            case KEEP -> { return null; }
            case CANCEL_AND_REFUND -> {
                companies.cancelOpenContract(contractId);
                factions.treasuryDeposit(f.id(), reward);
                return "The module refused the quest — contract cancelled, escrow refunded to the treasury.";
            }
            default -> { factions.treasuryDeposit(f.id(), reward); return "The module refused the quest — escrow refunded."; }
        }
    }

    private java.util.Map<String, String> questSpecFor(FactionsHook.FactionInfo f, Town town,
                                                       com.argutus.npcs.logic.QuestNeedsMath.Family fam,
                                                       com.argutus.npcs.logic.QuestNeedsMath.Needs needs) {
        int radius = plugin.getConfig().getInt("quests.c2-radius", 48);
        int count = plugin.getConfig().getInt("quests.c2-count", 12);
        if (fam == com.argutus.npcs.logic.QuestNeedsMath.Family.C3) {
            radius = plugin.getConfig().getInt("quests.c3-radius", 16); // C3 point: the town centre (no designated guard-post point is read — see SPEC 1.5.36)
        }
        if (fam == com.argutus.npcs.logic.QuestNeedsMath.Family.C4) radius = plugin.getConfig().getInt("quests.c4-radius", 32);
        if (fam == com.argutus.npcs.logic.QuestNeedsMath.Family.F1) count = plugin.getConfig().getInt("quests.f1-count", 3);
        String item = plugin.getConfig().getString("quests.c1-item", "PAPER");
        int amount = Math.max(1, plugin.getConfig().getInt("quests.c1-amount", 16));
        UUID pilgrim = needs == null ? null : needs.pilgrimCitizen();
        String bossId = needs == null ? plugin.getConfig().getString("quests.c5-boss-id", "") : needs.bossId();
        return com.argutus.npcs.logic.QuestNeedsMath.spec(fam, town.centerRef, radius, count, pilgrim, item, amount, bossId, f.id());
    }

    // ------------------------------------------------------------ ruler manual posting (IA-2, second door)

    /** The town a ruler's quest panel serves: the player's own capital town. */
    private Town rulerTown(FactionsHook.FactionInfo f) { return f == null ? null : towns.capitalOf(f.id()); }

    /** Text lines for /town quest (no family arg): the families, the town's state against them, and the posting rule. One provider — the GUI panel renders the same facts. */
    public java.util.List<String> questPanelLines(Player p) {
        java.util.List<String> out = new java.util.ArrayList<>();
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) { out.add("§cYou are in no faction."); return out; }
        Town town = rulerTown(f);
        if (town == null) { out.add("§cYour faction has no capital town to commission from."); return out; }
        boolean leader = f.leader() != null && f.leader().equals(p.getUniqueId());
        out.add("§eIssue commission — by decree of " + f.name() + " §7(" + town.name + ")");
        out.add("§7Only the faction leader commissions in the faction's name. " + (leader ? "§aThat is you." : "§cThat is not you."));
        var needs = questNeedsFor(f);
        for (var fam : com.argutus.npcs.logic.QuestNeedsMath.Family.values()) {
            if (fam == com.argutus.npcs.logic.QuestNeedsMath.Family.C5 || fam == com.argutus.npcs.logic.QuestNeedsMath.Family.F1) continue;
            boolean applicable = com.argutus.npcs.logic.QuestNeedsMath.manualApplicable(fam, needs);
            out.add("§7" + fam.name() + " " + fam.label() + ": §f" + (applicable ? "applicable to " + town.name + "'s state" : "not applicable now")
                    + " §7· default reward §f" + (long) questReward(fam));
        }
        out.add("§7Post with /town quest post <family> <reward> — escrow leaves the town treasury at posting; module caps bind.");
        return out;
    }

    /**
     * Ruler manual posting (IA-2): the leader of the town's faction —
     * and only the leader — commissions C1/C2/C3/C4 as applicable to
     * the town's state. NOT Director-capped (the leader's own call);
     * the module's caps (questPostingAllowed) and the treasury balance
     * bind. Same post+register+refund-on-refusal flow as the Director.
     * Returns null on success, else the refusal line.
     */
    public String postManualQuest(Player p, String familyCode, double reward) {
        if (!plugin.getConfig().getBoolean("quests.enabled", true)) return "Quests are disabled in config.";
        var f = factions.available() ? factions.factionOf(p.getUniqueId()) : null;
        if (f == null) return "You are in no faction.";
        if (f.leader() == null || !f.leader().equals(p.getUniqueId())) return "Only the leader of " + f.name() + " commissions in the faction's name.";
        Town town = rulerTown(f);
        if (town == null) return "Your faction has no capital town to commission from.";
        var fam = com.argutus.npcs.logic.QuestNeedsMath.Family.byCode(familyCode);
        if (fam == null) return "Unknown quest family '" + familyCode + "'. Families: C1, C2, C3, C4.";
        if (!questEnabledFamilies().contains(fam.name())) return "The " + fam.name() + " family is disabled in config.";
        var needs = questNeedsFor(f);
        if (!com.argutus.npcs.logic.QuestNeedsMath.manualApplicable(fam, needs))
            return fam.name() + " (" + fam.label() + ") is not applicable to " + town.name + "'s state right now.";
        if (!com.argutus.npcs.logic.QuestPostFlow.rewardPostable(reward)) return "Reward must be a positive amount.";
        if (!companies.available()) return "ArgutusCompanies is not available — there is no board to post on.";
        if (!mmo.available()) return "ArgutusMmo is not available — no module judges quests.";
        boolean moduleAllowed = mmo.questPostingAllowed(f.id(), "TOWN", reward); // module caps — BEFORE escrow moves
        boolean treasuryCovers = f.treasuryBalance() >= reward;
        if (!com.argutus.npcs.logic.QuestPostFlow.mayWithdrawManual(true, moduleAllowed, treasuryCovers))
            return !moduleAllowed ? "The module refuses this posting (per-quest cap / daily quest budget)."
                    : "The treasury cannot cover " + (long) reward + ".";
        return postQuestEscrowed(f, town, fam, reward, needs, "TOWN");
    }

    // ------------------------------------------------------------ N-2: the pilgrim read (read-only, reflection-friendly)

    /**
     * Faith's citizen PilgrimState for one citizen, read reflectively
     * through Faith's own public shape (ArgutusFaith#manager →
     * FaithManager#data → FaithData#pilgrim("C:<uuid>")). Null when
     * Faith is absent or holds no state — the read never invents one.
     */
    private Object faithPilgrimState(UUID citizenId) {
        try {
            var fp = Bukkit.getPluginManager().getPlugin("ArgutusFaith");
            if (fp == null || !fp.isEnabled()) return null;
            Object fmgr = fp.getClass().getMethod("manager").invoke(fp);
            if (fmgr == null) return null;
            Object data = fmgr.getClass().getMethod("data").invoke(fmgr);
            if (data == null) return null;
            return data.getClass().getMethod("pilgrim", String.class).invoke(data, "C:" + citizenId);
        } catch (ReflectiveOperationException | RuntimeException e) { return null; }
    }

    private static String pilgrimField(Object state, String method) {
        if (state == null) return "";
        try {
            Object v = state.getClass().getMethod(method).invoke(state);
            return v == null ? "" : String.valueOf(v);
        } catch (ReflectiveOperationException | RuntimeException e) { return ""; }
    }

    private static boolean pilgrimFlag(Object state, String method) {
        return "true".equals(pilgrimField(state, method));
    }

    /** The citizen's open PILGRIMAGE filing on the /npc requests board (§F13.4), or null. */
    private java.util.Map<String, Object> pilgrimageFiling(UUID citizenId) {
        if (citizenId == null) return null;
        for (var q : town.citizenRequests)
            if ("PILGRIMAGE".equals(String.valueOf(q.get("kind"))) && citizenId.toString().equals(String.valueOf(q.get("npc")))) return q;
        return null;
    }

    /**
     * N-2: is this citizen's pilgrimage IN PROGRESS — granted and on
     * the road under Faith's §F13.4 citizen transit (citizenPhase
     * OUTBOUND/STAY/RETURN, or the journey status ACTIVE)? A mere
     * filing on the requests board is NOT progress (named in SPEC
     * 1.5.36): the citizen has not departed until Faith sends them.
     */
    public boolean pilgrimActive(UUID citizenId) {
        if (citizenId == null) return false;
        Object st = faithPilgrimState(citizenId);
        if (st == null) return false;
        if (!pilgrimField(st, "citizenPhase").isBlank()) return true;
        return pilgrimFlag(st, "active");
    }

    /**
     * N-2: the pilgrim's live position as "world;x;y;z", or null.
     * HONEST SHAPE: citizen pilgrims travel as abstract §F13.4 transit
     * (a phase + day counts in Faith's record) — there is no embodied
     * walking position to report while on the road, so this returns
     * the citizen's live entity position when an entity is embodied
     * here, and null otherwise (never a fabricated interpolation).
     */
    public String pilgrimPosition(UUID citizenId) {
        if (citizenId == null) return null;
        for (var e : entityToRecord.entrySet()) {
            if (!citizenId.equals(e.getValue())) continue;
            var ent = Bukkit.getEntity(e.getKey());
            if (ent == null) return null;
            var loc = ent.getLocation();
            return loc.getWorld().getName() + ";" + loc.getBlockX() + ";" + loc.getBlockY() + ";" + loc.getBlockZ();
        }
        return null;
    }

    /**
     * N-2: the pilgrimage destination as "world;x;y;z" — the dest
     * temple's locRef from Faith's registry (the current leg's temple,
     * circuit-aware via PilgrimState#currentDest). Falls back to the
     * filed request's site LABEL when no Faith state exists yet (a
     * label, not a position — named in SPEC 1.5.36); null when neither.
     */
    public String pilgrimDestination(UUID citizenId) {
        if (citizenId == null) return null;
        Object st = faithPilgrimState(citizenId);
        if (st != null) {
            try {
                Object destId = st.getClass().getMethod("currentDest").invoke(st);
                if (destId != null) {
                    var fp = Bukkit.getPluginManager().getPlugin("ArgutusFaith");
                    Object fmgr = fp.getClass().getMethod("manager").invoke(fp);
                    Object data = fmgr.getClass().getMethod("data").invoke(fmgr);
                    Object temples = data.getClass().getField("temples").get(data);
                    if (temples instanceof java.util.Map<?, ?> tm) {
                        Object temple = tm.get(destId);
                        if (temple != null) {
                            Object loc = temple.getClass().getMethod("locRef").invoke(temple);
                            if (loc != null && !String.valueOf(loc).isBlank()) return String.valueOf(loc);
                        }
                    }
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) {}
        }
        var filing = pilgrimageFiling(citizenId);
        if (filing != null) {
            String site = String.valueOf(filing.getOrDefault("site", ""));
            return site.isBlank() ? null : site;
        }
        return null;
    }

    /**
     * N-2: has the pilgrim ARRIVED at the destination? Truthful read
     * of Faith's transit: the STAY phase IS arrival (outbound days
     * elapsed, the citizen is at the dest temple), and citizenRiteDone
     * marks the rite performed there. OUTBOUND/RETURN are not arrival.
     */
    public boolean pilgrimArrived(UUID citizenId) {
        if (citizenId == null) return false;
        Object st = faithPilgrimState(citizenId);
        if (st == null) return false;
        return "STAY".equals(pilgrimField(st, "citizenPhase")) || pilgrimFlag(st, "citizenRiteDone");
    }

}
