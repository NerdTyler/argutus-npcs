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
import com.argutus.npcs.store.NpcFactionStore;
import com.argutus.npcs.store.NpcStore;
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
    final com.argutus.npcs.store.MercenaryStore merc;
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
    // §39 (1.5.4, MED-5): the Vault economy is a RetryableHook seam,
    // not an enable-time field — see VaultEconomyHook.
    private final com.argutus.npcs.hook.VaultEconomyHook vaultEconomy;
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
    private String festivalToday = "";  // set by the festivals pass, shown in the hub/gazette

    public NpcManager(JavaPlugin plugin, FactionsHook factions, CompaniesHook companies, FaithHook faith) {
        this.plugin = plugin;
        this.factions = factions;
        this.companies = companies;
        this.faith = faith;
        this.crown = new com.argutus.npcs.hook.CrownHook(plugin.getLogger());
        this.justice = new com.argutus.npcs.hook.JusticeHook(plugin.getLogger());
        this.esp = new com.argutus.npcs.store.EspionageStore(plugin.getDataFolder());
        this.merc = new com.argutus.npcs.store.MercenaryStore(plugin.getDataFolder());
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
        this.towns = new TownManager(this); // §36 (1.5.0): multiple towns per faction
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
    public JavaPlugin plugin() { return plugin; }
    public FactionsHook factions() { return factions; }
    public CompaniesHook companies() { return companies; }
    public FaithHook faith() { return faith; }
    public com.argutus.npcs.hook.CrownHook crown() { return crown; }
    public com.argutus.npcs.hook.JusticeHook justice() { return justice; }
    public com.argutus.npcs.store.EspionageStore espionage() { return esp; }
    public com.argutus.npcs.store.MercenaryStore mercStore() { return merc; }
    public com.argutus.npcs.store.ProjectStore projects() { return projectStore; }
    public com.argutus.npcs.hook.ArtifactsHook artifacts() { return artifacts; }
    public com.argutus.npcs.hook.MilitaryHook military() { return military; }
    public com.argutus.npcs.hook.CoreHook core() { return core; }
    public MercenaryManager mercenary() { return mercenary; }
    public Economy economy() { return vaultEconomy.economy(); }
    public Random rng() { return random; }
    public TownStore town() { return town; }
    public NpcFactionStore phase9() { return phase9; }
    public Collection<NpcRecord> records() { return records.values(); }
    public PopulationTiers.Tier tierOf(UUID factionId) { return factionTiers.getOrDefault(factionId, PopulationTiers.Tier.NONE); }

    public void enable() {
        pdcKey = new NamespacedKey(plugin, "npc-id");
        for (NpcRecord r : store.load()) records.put(r.id(), r);
        town.load();
        phase9.load();
        towns.migrate(); // §36: capital synthesis over the loaded state — stores/projects untouched
        esp.load();
        merc.load();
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
                vaultEconomy, factionsSubSeams, crownSubSeams);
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
            if (towns.capitalAiEnabled(f.id())) build.checkAutoStart(f, tierOf(f.id()), industriesOfFaction(f.id()));
        }
    }

    public void save() {
        try {
            store.save(new ArrayList<>(records.values()));
            try { projectStore.save(); } catch (Exception ignored) {}
            town.save();
            phase9.save();
            esp.save();
            merc.save();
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
                var band = merc.band(ownerId);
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
                var band = merc.band(ownerId);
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
                var band = merc.band(ownerId);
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
        if (f != null) { recalcTier(f); checkNpcCompanies(f); if (towns.capitalAiEnabled(f.id())) build.checkAutoStart(f, tierOf(f.id()), industriesOfFaction(f.id())); }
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
        if (towns.capitalAiEnabled(f.id())) build.checkAutoStart(f, tierOf(f.id()), industriesOfFaction(f.id()));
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
        // Respawn records anchored in this chunk whose entity is missing.
        for (NpcRecord r : records.values()) {
            if (r.state() == NpcState.QUIT || r.state() == NpcState.DEAD || r.state() == NpcState.DISABLED) continue;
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
        Location loc = BuildEngine.parseLoc(r.anchorRef());
        if (loc == null || loc.getWorld() == null) return;
        if (entityOf(r) != null) return;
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
        v.setCustomName("§e" + r.name() + (title.isBlank() ? "" : " §6" + title) + " §7— " + prettyRole(r) + ownerSuffix(r));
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
                var b = merc.band(r.ownerId());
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
        if (r != null && r.state() != NpcState.QUIT) {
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
        for (NpcRecord r : new ArrayList<>(records.values())) {
            if (r.state() == NpcState.DEAD || r.state() == NpcState.QUIT || r.state() == NpcState.DISABLED) continue;
            Entity ent = entityOf(r);
            if (ent == null) continue;
            Location anchor = BuildEngine.parseLoc(r.anchorRef());
            if (anchor == null) continue;
            // Inactive radius: no player near -> no AI work (performance budget).
            boolean playerNear = ent.getWorld().getPlayers().stream()
                    .anyMatch(p -> p.getLocation().distanceSquared(ent.getLocation()) < 48.0 * 48.0);
            // Leash home if dragged/wandered too far.
            if (ent.getLocation().distanceSquared(anchor) > 40.0 * 40.0) ent.teleport(safeReturn(anchor));
            if (!playerNear) continue;
            boolean night = ent.getWorld().getTime() >= 13000 && ent.getWorld().getTime() <= 23000;
            if (night) {
                Location bed = BuildEngine.parseLoc(r.bedRef());
                Location home = bed != null ? bed : anchor;
                if (ent.getLocation().distanceSquared(home) > 9) ent.teleport(safeReturn(home));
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
        for (Map<String, Object> p : new ArrayList<>(town.projects)) {
            if (!"ACTIVE".equals(p.get("state"))) continue;
            UUID fid = UUID.fromString(String.valueOf(p.get("faction-id")));
            boolean builderPresent = records.values().stream().anyMatch(r -> r.role() == NpcRole.BUILDER
                    && r.ownerType() == OwnerType.FACTION && r.ownerId().equals(fid.toString())
                    && StrikeMath.willWork(r.state()) && entityOf(r) != null);
            if (!builderPresent) {
                Location origin = BuildEngine.parseLoc(String.valueOf(p.get("origin")));
                if (origin != null) {
                    builderPresent = origin.getWorld().getPlayers().stream()
                            .anyMatch(pl -> pl.getLocation().distanceSquared(origin) < 48.0 * 48.0);
                }
            }
            if (builderPresent && build.stepProject(p, true, 1.0)) liveSteppedProjects.add(String.valueOf(p.get("id"))); // §37: live-stepped projects are never remote-stepped the same cycle
        }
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
        // §46 (1.5.11): the SECOND daily decision pass — 16:00 Detroit,
        // player factions only, DECISIONS ONLY (DecisionCadenceMath is
        // the contract: no economy beat, no life-cycle beat is reachable
        // from directorDecisionsPass). Same stamp-after-success discipline
        // as the full cycle (§39): on failure the day stays unstamped and
        // the next minute tick retries.
        if (DecisionCadenceMath.secondPassDue(now.getHour(), today.equals(town.lastDailyDate),
                today.equals(town.lastDecisionsDate), ranDailyThisTick)) {
            try {
                directorDecisionsPass();
                town.lastDecisionsDate = today;
            } catch (RuntimeException e) {
                plugin.getLogger().log(java.util.logging.Level.SEVERE,
                        "ArgutusNpcs decisions pass failed for " + today
                                + " - day NOT marked done; will retry next tick.", e);
            }
        }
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
        Map<UUID, double[]> factionQualifying = new HashMap<>(); // factionId -> [weighted qualifying citizens]
        // 1) Wages, food, spending per NPC.
        for (NpcRecord r : new ArrayList<>(records.values())) {
            if (r.state() == NpcState.DEAD || r.state() == NpcState.QUIT || r.state() == NpcState.DISABLED) continue;
            // Band soldiers run on the mercenary cycle (§29): the band is their employer and paymaster.
            if (r.ownerType() == OwnerType.BAND) continue;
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
                if (r.ownerType() == OwnerType.FACTION && !r.bedRef().isBlank()) {
                    factionQualifying.computeIfAbsent(UUID.fromString(r.ownerId()), k -> new double[1])[0]
                            += plugin.getConfig().getDouble("generations.child-tier-weight", 0.5);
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
                if (r.ownerType() == OwnerType.FACTION && !r.bedRef().isBlank()) {
                    factionQualifying.computeIfAbsent(UUID.fromString(r.ownerId()), k -> new double[1])[0] += 1.0;
                }
                continue;
            }
            double wage = Math.round(mods.dailyWage() * 100.0) / 100.0;
            boolean paid = ownerWithdraw(r, wage);
            boolean fed = drawFood(r, mods);
            if (paid && fed) {
                r.setPurseBalance(r.purseBalance() + wage);
                r.setUnpaidDays(0);
                if (r.state() == NpcState.ON_STRIKE || r.state() == NpcState.UNPAID_WARNING) r.setState(NpcState.ACTIVE);
                // Spending (audit A-4): EVERY share circulates — services to the owner,
                // food to the owner's food-storage operator/treasury, goods to the
                // faction treasury as market purchases (owner fallback when the
                // citizen has no faction market). Fractions/splits unchanged.
                double spend = PurseMath.dailySpend(r.purseBalance(), wage,
                        plugin.getConfig().getDouble("purse.spend-fraction-of-income", 0.80));
                var split = PurseMath.allocate(spend,
                        plugin.getConfig().getDouble("purse.spend-food-percent", 40),
                        plugin.getConfig().getDouble("purse.spend-goods-percent", 35),
                        plugin.getConfig().getDouble("purse.spend-services-percent", 25));
                r.setPurseBalance(Math.max(0, r.purseBalance() - spend));
                var spendFaction = factionContext(r);
                var route = PurseMath.route(split, spendFaction != null);
                ownerDeposit(r.ownerType(), r.ownerId(), route.toOwnerRails());
                if (route.goodsToFactionTreasury() > 0) factions.treasuryDeposit(spendFaction.id(), route.goodsToFactionTreasury());
                if (r.ownerType() == OwnerType.FACTION && !r.bedRef().isBlank()) {
                    factionQualifying.computeIfAbsent(UUID.fromString(r.ownerId()), k -> new double[1])[0] += 1.0;
                }
            } else {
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
            if (r.kind() == NpcKind.CITIZEN) {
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
                if (towns.capitalAiEnabled(fid)) build.checkAutoStart(f, tier, industriesOfFaction(fid));
            }
        }
        runNpcCompanyDirectors();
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
        directorDaily();
        towns.dailyTowns(); // §36: town seats, elections, exploration arrivals, town builds, NPC-faction founding
        awayWorkDaily(); // §37: self-running NPCs — simulated labor for everyone nobody watched work today
        espionageDaily();
        projectsDaily();
        traditionProducersDaily();
        mercenary.mercenaryDaily();
        citizenInvestingDaily();
        save();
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
        boolean masterOn = plugin.getConfig().getBoolean("workers.away-work.enabled", true);
        Map<String, AwayLog> logs = new LinkedHashMap<>();
        List<NpcRecord> starvedBakers = new ArrayList<>(); // §40: eligible bakers who found no wheat in a foodless town
        if (masterOn) {
            double efficiency = plugin.getConfig().getDouble("workers.away-work.efficiency", 0.5);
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
                List<String> parts = new ArrayList<>();
                for (var e : yieldTableFor(r.role()).entrySet()) {
                    int amt = AwayWorkMath.yieldAmount(e.getValue(), efficiency, lvlMult, traitMult);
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

    private boolean drawFood(NpcRecord r, ModifierStack.Result mods) {
        double units = (r.kind() == NpcKind.WORKER
                ? plugin.getConfig().getDouble("workers.food-units-per-day", 2)
                : plugin.getConfig().getDouble("citizens.food-units-per-day", 2)) * mods.foodMult();
        if (isChild(r)) units *= plugin.getConfig().getDouble("generations.child-food-fraction", 0.5);
        int items = (int) Math.ceil(units);
        Map<String, String> store = town.storeFor(ownerKeyOf(r));
        Inventory inv = BuildEngine.chestInventoryAt(store.getOrDefault("food", ""));
        if (inv == null) inv = BuildEngine.chestInventoryAt(r.chestRef());
        if (inv == null) return false;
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
        }
    }

    // ------------------------------------------------------------ NPC companies

    /** Recalculate and cache a faction's population tier from housed+fed+paid citizens (approximation outside the daily run: housed+paid). */
    public void recalcTier(FactionsHook.FactionInfo f) {
        double qw = 0;
        for (NpcRecord r : records.values()) {
            if (r.ownerType() == OwnerType.FACTION && r.ownerId().equals(f.id().toString())
                    && r.kind() == NpcKind.CITIZEN && !r.bedRef().isBlank() && r.state() == NpcState.ACTIVE) {
                qw += GenerationMath.populationTierWeight(
                        GenerationMath.stageFor(r.ageDays(),
                                plugin.getConfig().getInt("generations.child-days", 6),
                                plugin.getConfig().getInt("generations.elder-days", 60)),
                        plugin.getConfig().getDouble("generations.child-tier-weight", 0.5));
            }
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

    /** Autonomous founding check — runs on the daily cycle and whenever a citizen joins. */
    public void checkNpcCompanies(FactionsHook.FactionInfo f) {
        if (!companies.available() || f == null) return;
        // §44 (1.5.9): NPC-company formation is a Director decision seated at the capital —
        // inert while the capital town's AI is OFF.
        if (!towns.capitalAiEnabled(f.id())) return;
        PopulationTiers.Tier tier = tierOf(f.id());
        if (!PopulationTiers.npcCompanyEligible(tier)) return;
        int maxServer = plugin.getConfig().getInt("npc-companies.max-server", 6);
        long liveCount = town.npcCompanies.keySet().stream().filter(k -> !k.startsWith("pending:")).count();
        for (String industry : INDUSTRIES) {
            if (liveCount >= maxServer) return;
            boolean exists = town.npcCompanies.values().stream().anyMatch(c ->
                    f.id().toString().equals(String.valueOf(c.get("faction-id"))) && industry.equals(String.valueOf(c.get("industry"))));
            if (exists) continue;
            // A player company already serving this industry for this faction blocks founding.
            boolean playerServes = companies.allCompanies().stream().anyMatch(co -> industry.equals(co.industry())
                    && !town.npcCompanies.containsKey(co.id().toString())
                    && f.id().equals(factionIdOfPlayer(co.ceo())));
            if (playerServes) continue;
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

    private UUID factionIdOfPlayer(UUID player) {
        if (!factions.available() || player == null) return null;
        var f = factions.factionOf(player);
        return f == null ? null : f.id();
    }

    /** Leader approval from the GUI for governments without an auto-rule. */
    public boolean approveNpcCompany(Player leader, String industry) {
        var f = factions.factionOf(leader.getUniqueId());
        if (f == null || !f.leader().equals(leader.getUniqueId())) return false;
        String key = "pending:" + f.id() + ":" + industry;
        if (town.npcCompanies.remove(key) == null) return false;
        return foundNpcCompany(f, industry);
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
        book.put("ceo", ceo.id().toString());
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
            v.setCustomName("§e" + r.name() + " §7— " + prettyRole(r) + ownerSuffix(r));
            ItemStack tool = toolFor(role);
            if (tool != null) v.getEquipment().setItemInMainHand(tool);
        }
    }

    private void runNpcCompanyDirectors() {
        if (!companies.available()) return;
        int playerFirstHours = plugin.getConfig().getInt("npc-companies.player-first-window-hours", 12);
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
                        NpcEvents.emit(plugin, "company_founded", co.name(), "-",
                                co.name() + " RELOCATED tenancy from " + (host == null ? "its old host" : host.name())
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
            // Player-first expired contracts this company could fulfil from storage.
            CompaniesHook.ContractInfo deliverable = null;
            for (var ct : companies.openContracts()) {
                if (!"DELIVERY".equals(ct.kind()) || ct.acceptorCompany() != null) continue;
                if (companyId.equals(ct.posterId())) continue;
                long ageHours = (System.currentTimeMillis() - ct.createdAt()) / 3_600_000L;
                if (ageHours < playerFirstHours) continue;
                if (storage.getOrDefault(ct.item(), 0) >= ct.amount()) { deliverable = ct; break; }
            }
            int below = ((Number) book.getOrDefault("below-days", 0)).intValue();
            double threshold = Math.max(dailyCost * 3, 100);
            below = co.treasury() < threshold ? below + 1 : 0;
            book.put("below-days", below);
            var snap = new NpcCompanyDirector.Snapshot(co.treasury(), Math.max(dailyCost, 1), threshold,
                    below, plugin.getConfig().getInt("npc-companies.debt-threshold-days", 3),
                    workers.size(), plugin.getConfig().getInt("caps.workers-per-company", 10),
                    storageTotal < 20, deliverable != null, deliverable != null,
                    false, plugin.getConfig().getInt("npc-companies.hire-reserve-days", 7),
                    plugin.getConfig().getInt("npc-companies.expand-reserve-days", 14), false);
            List<NpcCompanyDirector.Action> actions = NpcCompanyDirector.decide(snap);
            for (var action : actions) {
                switch (action) {
                    case POST_BUY_CONTRACT -> {
                        double reward = 60;
                        if (companies.companyTreasuryWithdraw(companyId, reward)) {
                            UUID ct = companies.postDeliveryContract("COMPANY", companyId, co.name(), null,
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
                    case ENTER_DEBT -> plugin.getLogger().warning("NPC company " + co.name() + " entered debt flow (treasury " + (long) co.treasury() + ").");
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
                        NpcEvents.emit(plugin, "dissolved", co.name(), "-", co.name() + " wound down in " + book.get("faction-name"));
                    }
                    default -> { }
                }
            }
        }
        // Player-supremacy rival countdowns: a player company in the same industry+faction starts the clock.
        for (Map<String, Object> book : town.npcCompanies.values()) {
            if (!"ACTIVE".equals(book.get("state"))) continue;
            UUID factionId = UUID.fromString(String.valueOf(book.get("faction-id")));
            String industry = String.valueOf(book.get("industry"));
            boolean rival = companies.allCompanies().stream().anyMatch(co -> industry.equals(co.industry())
                    && !town.npcCompanies.containsKey(co.id().toString())
                    && factionId.equals(factionIdOfPlayer(co.ceo())));
            if (rival && !book.containsKey("rivalSince")) book.put("rivalSince", System.currentTimeMillis());
            if (rival && book.containsKey("rivalSince")) {
                long since = ((Number) book.get("rivalSince")).longValue();
                int days = plugin.getConfig().getInt("npc-companies.rival-wind-down-days", 7);
                if (System.currentTimeMillis() - since > days * 86_400_000L) {
                    book.put("state", "WOUND_DOWN");
                    companies.disband(UUID.fromString(String.valueOf(book.get("company-id"))), "NPC company wound down (player rival founded)");
                }
            }
        }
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

    // ------------------------------------------------------------ education + shocks (Tyler 2026-11-27)

    /** Children in a town with a SCHOOL (or TEMPLE school) and a TEACHER accrue education. */
    private void schoolingDaily() {
        Set<String> schoolTowns = new HashSet<>(), templeTowns = new HashSet<>();
        for (var entry : townProjectsByOwner()) {
            // completed project types per owner key are tracked via build.completedCount by faction id; approximate per owner below
        }
        Map<String, Boolean> teacherByOwner = new HashMap<>();
        for (NpcRecord r : records.values())
            if (r.role() == NpcRole.TEACHER && r.state() == NpcState.ACTIVE)
                teacherByOwner.put(r.ownerType() + ":" + r.ownerId(), true);
        for (NpcRecord r : records.values()) {
            if (r.ownerType() != OwnerType.FACTION) continue;
            var fac = factions.byId(UUID.fromString(r.ownerId()));
            if (fac == null) continue;
            boolean teacher = teacherByOwner.getOrDefault("FACTION:" + r.ownerId(), false);
            if (!teacher) continue;
            boolean school = build.completedCount(fac.id(), "SCHOOL") > 0;
            boolean temple = build.completedCount(fac.id(), "TEMPLE") > 0 || build.completedCount(fac.id(), "SHRINE") > 0;
            double gain = EducationMath.dailyGain(school, temple, true,
                    plugin.getConfig().getDouble("education.daily-gain", EducationMath.DEFAULT_DAILY_GAIN));
            // Archivists (traditions addendum, NPC channel): education leveling speed +15%.
            gain *= com.argutus.npcs.logic.TraditionModifiers.educationGainMult(factions.traditionIdsOf(fac.id()),
                    plugin.getConfig().getDouble("traditions.archivists-education-mult", 1.15));
            if (gain <= 0) continue;
            if (GenerationMath.stageFor(r.ageDays(), plugin.getConfig().getInt("generations.child-days", 6),
                    plugin.getConfig().getInt("generations.elder-days", 60)) == GenerationMath.LifeStage.CHILD) {
                r.setEducation(Math.min(100, r.education() + gain));
            }
        }
    }

    private List<Map.Entry<String, List<Map<String, Object>>>> townProjectsByOwner() { return List.of(); }

    /** Shocks: rare state-level events per faction town (never world griefing, never player damage). */
    private void shocksDaily() {
        double chance = plugin.getConfig().getDouble("shocks.daily-chance", 0.02);
        if (chance <= 0) return;
        int deathCap = plugin.getConfig().getInt("shocks.max-citizen-deaths", 1);
        Set<String> seen = new HashSet<>();
        for (NpcRecord anchor : new ArrayList<>(records.values())) {
            if (anchor.ownerType() != OwnerType.FACTION) continue;
            String key = factionKey(UUID.fromString(anchor.ownerId()));
            if (!seen.add(key)) continue;
            var fac = factions.byId(UUID.fromString(anchor.ownerId()));
            if (fac == null) continue;
            ShockMath.Shock shock = ShockMath.roll(random, chance);
            if (shock == ShockMath.Shock.NONE) continue;
            String townName = fac.name();
            switch (shock) {
                case MINE_COLLAPSE -> {
                    int hurt = 0;
                    for (NpcRecord r : records.values())
                        if (key.equals(ownerKeyOf(r)) && (r.role() == NpcRole.MINER || r.role() == NpcRole.DIGGER) && hurt < 2) {
                            r.setHealth(Math.max(5, r.health() - 25)); hurt++;
                        }
                    postEvent("SHOCK", "Mine collapse in " + townName + " — miners injured. Reserves and care decide how bad this gets.");
                }
                case WAREHOUSE_FIRE -> postEvent("SHOCK", "Warehouse fire in " + townName + " — stock lost; builders assess the damage.");
                case HARVEST_BLIGHT -> {
                    var st = town.plague.computeIfAbsent(key, k -> new LinkedHashMap<>());
                    st.put("shockFoodDebt", ((Number) st.getOrDefault("shockFoodDebt", 0)).intValue()
                            + ShockMath.foodLoss(40, 0.25));
                    postEvent("SHOCK", "Harvest blight strikes " + townName + " — food stocks suffer. Relief purchases soften it.");
                }
                case FLOOD -> {
                    for (var route : town.routes) if (key.equals(String.valueOf(route.get("owner")))) {
                        route.put("condition", Math.max(10, ((Number) route.getOrDefault("condition", 100)).intValue() - ShockMath.floodRouteDamage()));
                        break;
                    }
                    postEvent("SHOCK", "Flood damage on a route out of " + townName + " — repair crews wanted.");
                }
                case CARAVAN_WRECK -> {
                    var it = town.caravans.iterator();
                    if (it.hasNext()) { it.next(); it.remove(); postEvent("SHOCK", "A caravan out of " + townName + " was wrecked — goods lost."); }
                }
                case WELL_CONTAMINATION -> {
                    for (NpcRecord r : records.values())
                        if (key.equals(ownerKeyOf(r))) r.setHealth(Math.max(5, r.health() + ShockMath.wellHealthHit()));
                    postEvent("SHOCK", "Well contamination in " + townName + " — citizens sicken. Healers and clean water, quickly.");
                }
                default -> { }
            }
        }
    }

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
        int capacity = BuildingValidator.capacityFrom(type, counts);
        Map<String, Object> proj = new LinkedHashMap<>();
        proj.put("faction-id", f.id().toString());
        proj.put("template", type);
        proj.put("state", "COMPLETE");
        proj.put("designated", true);
        proj.put("builder", actor.getName());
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
        if (!plugin.getConfig().getBoolean("marriage.enabled", true)) return "Marriage is disabled on this server.";
        NpcRecord target = null;
        for (NpcRecord r : records.values())
            if (r.name().equalsIgnoreCase(citizenName)
                    && (r.kind() == NpcKind.CITIZEN || r.kind() == NpcKind.WORKER)) { target = r; break; }
        if (target == null) return "No citizen or worker named " + citizenName + ".";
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
            Map<String, Integer> remaining = NeedsMath.remainingBill(entries, placed);
            Map<String, Integer> have = BuildEngine.chestTotals(BuildEngine.chestInventoryAt(
                    build.storeForProject(p, fid).getOrDefault("material", "")));
            String template = String.valueOf(p.getOrDefault("template", "?"));
            String label = template + (p.get("kind") != null && !"BUILDING".equals(String.valueOf(p.get("kind")))
                    ? " (" + String.valueOf(p.get("kind")).toLowerCase() + ")" : "");
            active.add(new NeedsMath.ProjectNeed(label, "ACTIVE", NeedsMath.itemNeeds(remaining, have)));
            if ("BUILDING".equals(String.valueOf(p.getOrDefault("kind", "BUILDING")))) activeTemplate = template;
        }
        if (f != null) {
            var queue = TownPlanner.buildQueue(towns.townTier(t), f.governmentId(), f.doctrineId(),
                    towns.industriesOfTown(t), townChestTotals);
            Map<String, Integer> doneCounts = new HashMap<>();
            boolean activeSkipped = false;
            for (TownPlanner.Project qp : queue) {
                // The project already underway is reported as ACTIVE — never again as queued.
                if (!activeSkipped && activeTemplate != null && qp.template().equals(activeTemplate)) { activeSkipped = true; continue; }
                int done = doneCounts.computeIfAbsent(qp.template(), x -> completedCountForNeeds(t, fid, x));
                if (done > 0) { doneCounts.put(qp.template(), done - 1); continue; } // multiset subtraction, as checkAutoStartScoped
                queued.add(new NeedsMath.ProjectNeed(qp.template(), "QUEUED",
                        NeedsMath.itemNeeds(qp.bill(), townChestTotals)));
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

        return new NeedsMath.Report(t.name, f != null ? f.name() : t.factionId, active, queued, food, money);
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
        return bedded + 2 * build.completedCount(factionId, "CITIZEN_HOUSE") + 2 * build.completedCount(factionId, "HUT");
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
        return new GrowthLoopMath.Dashboard(citizens.size(), beds, foodDaysOf(f.id(), citizens.size()),
                unemployedOf(citizens), f.treasuryBalance(), floor, f.claimCount(), cap, deficit,
                build.activeProject(f.id()) != null);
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
     */
    public void directorDecisionsPass() {
        if (!factions.available()) return;
        plugin.getLogger().info("ArgutusNpcs decisions pass (16:00, player factions, decisions only)");
        for (var f : factions.allFactions()) {
            if (!DecisionCadenceMath.secondPassEligible(phase9.isNpcFaction(f.id().toString()))) continue;
            var entry = phase9.directorIfPresent(f.id().toString());
            if (entry == null || entry.mandate == FactionDirectorMath.Mandate.OFF) continue;
            if (!npcsEnabled(factionKey(f.id()))) continue; // §28 toggle — the 04:00 briefing already says so
            if (DecisionCadenceMath.shouldResetSpent(entry.spentDay, town.dayIndex)) {
                entry.spentDay = town.dayIndex; entry.spentToday = 0;
            }
            runPlayerDirector(entry, f);
        }
        save();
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
                GrowthLoopMath.Posture.GROW, handicap().citizenCap(), reserveDays, expansionDay, claimCost);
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
                case SECURE_FOOD -> { if (capitalAi) directorSecureFood(f, dash, null, entry); }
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
                entry.populationTarget, reserveDays, true, claimCost);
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
                case SECURE_FOOD -> { if (capitalAi && mandate != FactionDirectorMath.Mandate.ADVISOR) directorSecureFood(f, dash, entry, null); }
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
                    Location loc = capitalAi ? factions.nextExpansionLocation(f.id(),
                            f.hasHome() ? Bukkit.getWorld(f.homeWorld()) : (Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0))) : null;
                    if (loc != null && entry.claimQueue.size() < 5) {
                        String q = loc.getWorld().getName() + "," + loc.getBlockX() + "," + loc.getBlockZ() + "," + town.dayIndex;
                        if (entry.claimQueue.stream().noneMatch(s -> s.startsWith(loc.getWorld().getName() + "," + loc.getBlockX() + "," + loc.getBlockZ()))) {
                            entry.claimQueue.add(q);
                            NpcFactionStore.logActivity(entry, town.dayIndex, "QUEUE_CLAIM", 0,
                                    "Claim queued for leader approval at " + loc.getBlockX() + "," + loc.getBlockZ() + " (never auto-bought)", "QUEUE", q);
                        }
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
    private void advanceGrowthChain(NpcFactionStore.DirectorEntry entry, FactionsHook.FactionInfo f,
                                    FactionDirectorMath.Mandate mandate, boolean capitalAi,
                                    boolean leaderOnline, double pauseThreshold,
                                    int reserveDays, double claimCost) {
        int rounds = 1; // the caller's plan execution was round 1
        boolean progressed = true; // the first re-evaluation IS the compression check
        while (DecisionCadenceMath.chainMayContinue(rounds, progressed)) {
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
        build.checkAutoStart(f, tierOf(f.id()), industriesOfFaction(f.id()));
        // Material shortfall for the next queued project → buy contract (same machinery as food).
        if (!companies.available()) return;
        Map<String, String> store = town.storeFor(factionKey(f.id()));
        Inventory inv = BuildEngine.chestInventoryAt(store.getOrDefault("material", ""));
        var queue = TownPlanner.buildQueue(tierOf(f.id()), f.governmentId(), f.doctrineId(),
                industriesOfFaction(f.id()), BuildEngine.chestTotals(inv));
        for (var proj : queue) {
            if (proj.shortfall().isEmpty()) continue;
            var first = proj.shortfall().entrySet().iterator().next();
            double reward = Math.min(plugin.getConfig().getDouble("director.material-contract-cap", 200), first.getValue() * 2.0);
            if (entry != null && !directorCanSpend(entry, reward)) return;
            if (entry == null && dash.treasury() - reward < dash.reserveFloor()) return;
            if (!factions.treasuryWithdraw(f.id(), reward)) return;
            UUID ct = companies.postDeliveryContract("FACTION", f.id(), f.name(), f.governmentId(),
                    first.getKey(), first.getValue(), "Director materials for " + proj.template() + " in " + f.name(), reward, 72);
            if (ct == null) { factions.treasuryDeposit(f.id(), reward); return; }
            if (entry != null) {
                entry.spentToday += reward;
                NpcFactionStore.logActivity(entry, town.dayIndex, "POST_BUY_CONTRACT", reward,
                        "Materials for " + proj.template() + ": " + first.getValue() + " " + first.getKey(), "CONTRACT", ct.toString());
            } else if (npcEntry != null) {
                NpcFactionStore.logFaction(npcEntry, town.dayIndex, "Posted a materials contract for " + proj.template() + " (" + first.getValue() + " " + first.getKey() + ").");
            }
            return;
        }
    }

    /** (4) Jobs: residents take the missing industry posts (farmer first when food is short; Warband keeps guards). */
    private void directorAssignJobs(FactionsHook.FactionInfo f, GrowthLoopMath.Dashboard dash, boolean warband) {
        List<NpcRecord> citizens = citizensOf(f.id());
        Set<String> have = industriesOfFaction(f.id());
        List<String> want = new ArrayList<>();
        if (dash.foodDays() < plugin.getConfig().getInt("director.food-reserve-days", 5)) { want.add("farmer"); want.add("fisher"); }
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
            setRoleInternal(r, roleOfIndustry(ind));
        }
    }

    /** (5) NPC territory: one claim at the nearest unclaimed chunk (§43 — enclaves allowed), cost + reserve floor held, cap enforced. Returns true on a claim. */
    private boolean directorBuyClaim(FactionsHook.FactionInfo f, GrowthLoopMath.Dashboard dash, double claimCost) {
        World world = f.hasHome() ? Bukkit.getWorld(f.homeWorld()) : (Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0));
        if (world == null) return false;
        Location loc = factions.nextExpansionLocation(f.id(), world);
        if (loc == null) return false;
        if (claimCost > 0 && !factions.treasuryWithdraw(f.id(), claimCost)) return false;
        var res = factions.claimForFaction(f.id(), loc, dash.claimCap());
        if (res != FactionsHook.ClaimResult.CLAIMED) {
            if (claimCost > 0) factions.treasuryDeposit(f.id(), claimCost);
            return false;
        }
        return true;
    }

    /**
     * §25.7 amendment (Tyler ruling 2026-11-28): AUTO-PLOT survey. When a
     * VICEROY player faction with the leader's autoplot opt-in has no
     * designated plot, survey candidate origins in an 11-block grid
     * outward from HQ inside ALREADY-OWNED claims and let AutoPlotMath
     * pick the nearest one passing the planner's existing checks
     * unchanged. NEVER claims new land; NEVER touches player blocks
     * (the Core tracker exposes no API — the named §19.4 gap — so the
     * survey uses the same conservative occupancy rule the build engine
     * enforces: any worked/built top block in the footprint rejects it).
     * On success the designation is stored like a hand-marked plot and
     * logged with the previous designation as the undo ref.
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
        int maxDelta = plugin.getConfig().getInt("building.max-terrain-delta-blocks", 3);
        int maxCut = plugin.getConfig().getInt("building.max-cut-depth-blocks", 2);
        int radius = Math.max(11, plugin.getConfig().getInt("director.autoplot-search-radius-blocks", 66));
        Set<String> naturalTop = Set.of("GRASS_BLOCK", "DIRT", "COARSE_DIRT", "ROOTED_DIRT", "PODZOL", "MYCELIUM",
                "STONE", "ANDESITE", "DIORITE", "GRANITE", "GRAVEL", "SAND", "RED_SAND", "SANDSTONE", "RED_SANDSTONE",
                "SNOW", "SNOW_BLOCK", "ICE", "PACKED_ICE", "CLAY", "TERRACOTTA", "BEDROCK", "MOSS_BLOCK", "MUD",
                "SHORT_GRASS", "TALL_GRASS", "FERN", "LARGE_FERN", "DEAD_BUSH", "DANDELION", "POPPY");
        List<com.argutus.npcs.logic.AutoPlotMath.Candidate> candidates = new ArrayList<>();
        Map<String, Location> byKey = new HashMap<>();
        for (int dx = -radius; dx <= radius; dx += 11) {
            for (int dz = -radius; dz <= radius; dz += 11) {
                int ox = hqX + dx, oz = hqZ + dz;
                // Footprint = the engine's 11x11 project cell; sample corners + center + edge midpoints.
                int[][] pts = {{ox, oz}, {ox + 10, oz}, {ox, oz + 10}, {ox + 10, oz + 10}, {ox + 5, oz + 5},
                        {ox + 5, oz}, {ox + 5, oz + 10}, {ox, oz + 5}, {ox + 10, oz + 5}};
                boolean inClaim = true, occupied = false;
                int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE, originY = 0;
                for (int[] pt : pts) {
                    var owner = factions.claimOwnerAt(new Location(world, pt[0], 0, pt[1]));
                    if (owner == null || !owner.id().equals(f.id())) { inClaim = false; break; }
                }
                if (inClaim) {
                    for (int x = ox; x <= ox + 10 && !occupied; x += 2) {
                        for (int z = oz; z <= oz + 10; z += 2) {
                            int y = world.getHighestBlockYAt(x, z);
                            String top = world.getBlockAt(x, y, z).getType().name();
                            if (!naturalTop.contains(top) && !top.endsWith("_LEAVES") && !top.endsWith("_LOG")
                                    && !top.endsWith("_WOOD") && !top.equals("SNOW")) occupied = true;
                        }
                    }
                    for (int[] pt : pts) {
                        int y = world.getHighestBlockYAt(pt[0], pt[1]);
                        minY = Math.min(minY, y); maxY = Math.max(maxY, y);
                        if (pt[0] == ox && pt[1] == oz) originY = y;
                    }
                }
                boolean overlaps = false;
                for (Map<String, Object> proj : town.projects) {
                    if (!f.id().toString().equals(String.valueOf(proj.get("faction-id")))) continue;
                    if ("CANCELLED".equals(proj.get("state")) || "COMPLETE".equals(proj.get("state"))) continue;
                    Location o = BuildEngine.parseLoc(String.valueOf(proj.get("origin")));
                    if (o != null && Math.abs(o.getBlockX() - ox) < 11 && Math.abs(o.getBlockZ() - oz) < 11) { overlaps = true; break; }
                }
                var c = new com.argutus.npcs.logic.AutoPlotMath.Candidate(ox, oz, inClaim, occupied,
                        inClaim ? maxY - minY : 0, inClaim ? Math.max(0, maxY - originY) : 0, overlaps);
                candidates.add(c);
                byKey.put(ox + "," + oz, new Location(world, ox, originY, oz));
            }
        }
        var chosen = com.argutus.npcs.logic.AutoPlotMath.selectNearest(candidates, hqX, hqZ, maxDelta, maxCut);
        if (chosen == null) {
            NpcFactionStore.logActivity(entry, town.dayIndex, "PAUSED", 0,
                    "Auto-plot: no plot inside owned claims passed the planner checks (claims/terrain/occupancy) — nothing claimed, nothing forced", "-", "-");
            return null;
        }
        Location plot = byKey.get(chosen.x() + "," + chosen.z());
        String prev = store.getOrDefault("plot", "");
        store.put("plot", BuildEngine.locRef(plot));
        NpcFactionStore.logActivity(entry, town.dayIndex, "AUTO_PLOT", 0,
                "Auto-selected build plot at " + chosen.x() + "," + chosen.z() + " inside owned claims (planner checks passed; no new land claimed)",
                "PLOT", prev == null || prev.isBlank() ? "-" : prev);
        return plot;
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
                    var queue = TownPlanner.buildQueue(tierOf(f.id()), f.governmentId(), f.doctrineId(),
                            industriesOfFaction(f.id()), BuildEngine.chestTotals(inv));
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
        build.checkAutoStart(f, tierOf(f.id()), industriesOfFaction(f.id()));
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
        var f = factions.byId(UUID.fromString(b.factionId));
        if (f == null) return "That faction is gone.";
        if (!b.factionId.equals(factions.factionOf(p.getUniqueId()) == null ? "" : factions.factionOf(p.getUniqueId()).id().toString()))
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
            var f = factions.byId(UUID.fromString(b.factionId));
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
            case "REFERENDUM" -> {
                // winner is an ideology/government id: the movement carried the vote — flip (NPC factions only reach here).
                if (!winner.equalsIgnoreCase(f.governmentId()) && phase9.isNpcFaction(f.id().toString())) {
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
        if (!phase9.isNpcFaction(f.id().toString())) { out.add("§25.10 ballots belong to NPC factions; " + f.name() + " votes under its own government's Factions rules."); return out; }
        var open = phase9.openBallots(f.id().toString());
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

    /** Login notice: once per open ballot per member (§25.10 — one notice, no nagging). */
    @EventHandler
    public void onJoinBallotNotice(org.bukkit.event.player.PlayerJoinEvent e) {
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
                e.detail = "Stolen documents from " + tf.name() + " — war plans: "
                        + (wars.isEmpty() ? "at war with no one" : "at war with " + String.join(", ", wars))
                        + "; open ballot intentions: " + (ballots.isEmpty() ? "no open ballots" : String.join("; ", ballots)) + ".";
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
        out.add("— Activity log —");
        for (int i = Math.max(0, e.activityLog.size() - 8); i < e.activityLog.size(); i++) out.add("· " + e.activityLog.get(i));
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

    private void windDownPass() {
        for (var entry : new ArrayList<>(town.npcFlags.entrySet())) {
            String key = entry.getKey();
            if (npcsEnabled(key)) continue;
            var flag = entry.getValue();
            long until = ((Number) flag.getOrDefault("windDownUntil", 0)).longValue();
            int daysLeft = (int) Math.max(0, until - town.dayIndex);
            List<NpcRecord> mine = new ArrayList<>();
            for (NpcRecord r : records.values())
                if (r.ownerType() == OwnerType.FACTION && key.equals(ownerKeyOf(r)) && r.state() != NpcState.PRISONER) mine.add(r);
            if (mine.isEmpty()) continue;
            int batch = ToggleMath.windDownBatch(mine.size(), daysLeft);
            var fac = factions.byId(java.util.UUID.fromString(key.substring("faction:".length())));
            for (int i = 0; i < Math.min(batch, mine.size()); i++) {
                NpcRecord r = mine.get(i);
                despawn(r);
                records.remove(r.id());
                flag.put("departed", ((Number) flag.getOrDefault("departed", 0)).intValue() + 1);
                postEvent("MIGRATION", r.name() + " emigrated from " + (fac == null ? "their faction" : fac.name()) + " (NPCs off; purse, household and faith intact).");
            }
        }
    }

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
                var b = merc.band(r.ownerId());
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
        var b = merc.band(bandId);
        if (b == null) return "LAND";
        return com.argutus.npcs.logic.FleetMath.capabilityFor(b.seaServiceDays, b.hasLandRecord,
                plugin.getConfig().getDouble("mercenaries.fleet.sea-service-days", 10)).name();
    }

    /** Record sea time for a band's roster (escort/trade sailings) — the earning path for the naval attribute. */
    public void recordSeaService(String bandId, double days) {
        var b = merc.band(bandId);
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

}
