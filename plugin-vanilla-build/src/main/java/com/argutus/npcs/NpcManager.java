package com.argutus.npcs;

import com.argutus.npcs.build.BuildEngine;
import com.argutus.npcs.hook.CompaniesHook;
import com.argutus.npcs.hook.FactionsHook;
import com.argutus.npcs.hook.FaithHook;
import com.argutus.npcs.hook.NpcEvents;
import com.argutus.npcs.logic.*;
import com.argutus.npcs.model.*;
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
    private final FactionsHook factions;
    private final CompaniesHook companies;
    private final FaithHook faith;
    private final BuildEngine build;
    private Economy economy;
    private NamespacedKey pdcKey;

    final Map<UUID, NpcRecord> records = new LinkedHashMap<>();
    private final Map<UUID, UUID> entityToRecord = new ConcurrentHashMap<>();
    private final Map<UUID, Long> nextActionAt = new HashMap<>();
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
        this.store = new NpcStore(plugin.getDataFolder());
        this.town = new TownStore(plugin.getDataFolder());
        this.build = new BuildEngine(plugin, town, factions, companies);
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
    public JavaPlugin plugin() { return plugin; }
    public FactionsHook factions() { return factions; }
    public CompaniesHook companies() { return companies; }
    public FaithHook faith() { return faith; }
    public TownStore town() { return town; }
    public Collection<NpcRecord> records() { return records.values(); }
    public PopulationTiers.Tier tierOf(UUID factionId) { return factionTiers.getOrDefault(factionId, PopulationTiers.Tier.NONE); }

    public void enable() {
        pdcKey = new NamespacedKey(plugin, "npc-id");
        for (NpcRecord r : store.load()) records.put(r.id(), r);
        town.load();
        if (Bukkit.getPluginManager().getPlugin("Vault") != null) {
            var rsp = Bukkit.getServicesManager().getRegistration(Economy.class);
            if (rsp != null) economy = rsp.getProvider();
        }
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
        plugin.getLogger().info("ArgutusNpcs runtime live: " + records.size() + " NPC records loaded, "
                + town.npcCompanies.size() + " NPC companies, " + town.projects.size() + " build projects, "
                + town.roads.size() + " roads.");
    }

    public void disable() { save(); }

    public void save() {
        try {
            store.save(new ArrayList<>(records.values()));
            town.save();
        } catch (IOException e) {
            plugin.getLogger().warning("Failed to save NPC data: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------ owners / money

    public static String playerKey(UUID u) { return "PLAYER:" + u; }
    public static String factionKey(UUID u) { return "FACTION:" + u; }
    public static String companyKey(UUID u) { return "COMPANY:" + u; }

    public String ownerKeyOf(NpcRecord r) {
        return switch (r.ownerType()) {
            case PLAYER -> playerKey(UUID.fromString(r.ownerId()));
            case FACTION -> factionKey(UUID.fromString(r.ownerId()));
            case COMPANY -> companyKey(UUID.fromString(r.ownerId()));
        };
    }

    public boolean ownerWithdraw(NpcRecord r, double amount) { return ownerWithdraw(r.ownerType(), r.ownerId(), amount); }

    public boolean ownerWithdraw(OwnerType type, String ownerId, double amount) {
        if (amount <= 0) return true;
        return switch (type) {
            case PLAYER -> {
                if (economy == null) yield false;
                var op = Bukkit.getOfflinePlayer(UUID.fromString(ownerId));
                yield economy.withdrawPlayer(op, amount).transactionSuccess();
            }
            case FACTION -> factions.available() && factions.treasuryWithdraw(UUID.fromString(ownerId), amount);
            case COMPANY -> companies.available() && companies.companyTreasuryWithdraw(UUID.fromString(ownerId), amount);
        };
    }

    public void ownerDeposit(OwnerType type, String ownerId, double amount) {
        if (amount <= 0) return;
        switch (type) {
            case PLAYER -> {
                if (economy != null) economy.depositPlayer(Bukkit.getOfflinePlayer(UUID.fromString(ownerId)), amount);
            }
            case FACTION -> { if (factions.available()) factions.treasuryDeposit(UUID.fromString(ownerId), amount); }
            case COMPANY -> { if (companies.available()) companies.companyTreasuryDeposit(UUID.fromString(ownerId), amount); }
        }
    }

    public double ownerBalance(OwnerType type, String ownerId) {
        return switch (type) {
            case PLAYER -> economy == null ? 0 : economy.getBalance(Bukkit.getOfflinePlayer(UUID.fromString(ownerId)));
            case FACTION -> {
                var f = factions.available() ? factions.byId(UUID.fromString(ownerId)) : null;
                yield f == null ? 0 : f.treasuryBalance();
            }
            case COMPANY -> {
                var c = companies.available() ? companies.byId(UUID.fromString(ownerId)) : null;
                yield c == null ? 0 : c.treasury();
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
            "MARRIAGE", "DISSOLUTION", "TRANSFER", "EXPELLED", "FOSTERED", "HOSTAGE", "FOSTER_RETURN", "HEIR");

    public void postEvent(String type, String detail) {
        com.argutus.npcs.hook.NpcEvents.emit(plugin, type.toLowerCase(), "-", "-", detail);
        if (ANNALS_TYPES.contains(type)) {
            try {
                var core = plugin.getServer().getPluginManager().getPlugin("ArgutusCore");
                if (core != null) core.getClass().getMethod("annals", String.class, String.class).invoke(core, type, detail);
            } catch (Exception ignored) { /* the chronicle is best-effort; the gazette already fired */ }
        }
    }

    public ModifierStack.Result modifiersFor(NpcRecord r) {
        var f = factionContext(r);
        List<Modifiers> layers = new ArrayList<>();
        if (f != null) {
            layers.add(GovNpcModifiers.forGovernment(f.governmentId()));
            layers.add(GovNpcModifiers.forDoctrine(f.doctrineId()));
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
        if (r.ageDays() < plugin.getConfig().getInt("veterans.aura-min-age-days", 45)) {
            for (NpcRecord o : records.values()) {
                if (o != r && o.ownerType() == r.ownerType() && o.ownerId().equals(r.ownerId())
                        && o.ageDays() >= plugin.getConfig().getInt("veterans.aura-min-age-days", 45)
                        && o.state() != NpcState.DEAD && o.state() != NpcState.QUIT) {
                    rate = Math.min(0.50, rate * (1.0 + Math.min(0.10,
                            plugin.getConfig().getDouble("veterans.aura-percent", 5) / 100.0)));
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
        if (economy != null && due > 0) {
            paidFull = economy.withdrawPlayer(killer, due).transactionSuccess();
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
        if (economy == null || !economy.withdrawPlayer(player, fee).transactionSuccess()) {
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
        records.put(r.id(), r);
        spawn(r);
        save();
        String detail = r.name() + " the " + race + " " + role.name().toLowerCase() + " joined "
                + (ownerType == OwnerType.FACTION && f != null ? f.name() : "your household");
        if (kind == NpcKind.CITIZEN) NpcEvents.citizenJoined(plugin, r.name(), player.getName(), detail);
        else NpcEvents.hired(plugin, r.name(), player.getName(), detail);
        // "As soon as possible": a fresh citizen can tip a faction to Town tier and trigger founding.
        if (f != null) { recalcTier(f); checkNpcCompanies(f); build.checkAutoStart(f, tierOf(f.id()), industriesOfFaction(f.id())); }
        return null;
    }

    public void fire(Player actor, NpcRecord r) {
        despawn(r);
        r.setState(NpcState.QUIT);
        records.remove(r.id());
        NpcEvents.fired(plugin, r.name(), actor == null ? "-" : actor.getName(), r.name() + " was dismissed.");
        save();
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
    }

    public void despawn(NpcRecord r) {
        Entity e = entityOf(r);
        if (e != null) { entityToRecord.remove(e.getUniqueId()); e.remove(); }
        r.setEntityRef("");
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
            case PLAYER -> "";
        };
    }

    static Villager.Profession professionFor(NpcRole role) {
        return switch (role) {
            case FARMER -> Villager.Profession.FARMER;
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
        if (r.ownerType() == OwnerType.COMPANY) {
            for (NpcRecord o : records.values()) {
                if (o != r && o.ownerType() == OwnerType.COMPANY && o.ownerId().equals(r.ownerId())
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
                if (economy != null) economy.depositPlayer(Bukkit.getOfflinePlayer(UUID.fromString(key.substring(7))), share.amount());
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
        if (pool == null || pool <= 0 || killer == null || killer.equals(dead) || economy == null) return;
        town.bounties.remove(dead.getUniqueId().toString());
        economy.depositPlayer(killer, pool);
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
            if (ent.getLocation().distanceSquared(anchor) > 40.0 * 40.0) ent.teleport(anchor);
            if (!playerNear) continue;
            boolean night = ent.getWorld().getTime() >= 13000 && ent.getWorld().getTime() <= 23000;
            if (night) {
                Location bed = BuildEngine.parseLoc(r.bedRef());
                Location home = bed != null ? bed : anchor;
                if (ent.getLocation().distanceSquared(home) > 9) ent.teleport(home);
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
            if (builderPresent) build.stepProject(p, true, 1.0);
        }
    }

    private void stepBuildFor(NpcRecord r, Entity ent) {
        if (r.ownerType() != OwnerType.FACTION) return;
        Map<String, Object> p = build.activeProject(UUID.fromString(r.ownerId()));
        if (p == null) return;
        Location origin = BuildEngine.parseLoc(String.valueOf(p.get("origin")));
        if (origin != null && ent.getLocation().distanceSquared(origin) > 100) ent.teleport(origin.clone().add(1, 1, 1));
        build.stepProject(p, true, modifiersFor(r).rateFraction() / plugin.getConfig().getDouble("workers.rate-fraction-of-player", 0.28));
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

    private void doWork(NpcRecord r, Entity ent, Location anchor) {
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
        if (now.getHour() >= 4 && !today.equals(town.lastDailyDate)) {
            town.lastDailyDate = today;
            runDaily(today);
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
                // Spending: services share returns to the owner; goods/food shares leave as local purchases.
                double spend = PurseMath.dailySpend(r.purseBalance(), wage,
                        plugin.getConfig().getDouble("purse.spend-fraction-of-income", 0.80));
                var split = PurseMath.allocate(spend,
                        plugin.getConfig().getDouble("purse.spend-food-percent", 40),
                        plugin.getConfig().getDouble("purse.spend-goods-percent", 35),
                        plugin.getConfig().getDouble("purse.spend-services-percent", 25));
                r.setPurseBalance(Math.max(0, r.purseBalance() - spend));
                ownerDeposit(r.ownerType(), r.ownerId(), split.services());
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
                build.checkAutoStart(f, tier, industriesOfFaction(fid));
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
        save();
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
            if (debt > 0 && economy != null) {
                UUID debtor = UUID.fromString(e.getKey());
                var op = Bukkit.getOfflinePlayer(debtor);
                double canPay = Math.min(debt, Math.max(0, economy.getBalance(op)));
                if (canPay > 0 && economy.withdrawPlayer(op, canPay).transactionSuccess()) {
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
        return MigrationMath.destinationScore(new MigrationMath.DestFacts(payRel, foodSec,
                dreadStacks(factionKey(dest.id())), tierOf(dest.id()).ordinal(), dist, 0), oligarchy);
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
            if (!MigrationMath.accepts(cand.ethnostate(), r.race(), cand.compositionRace(), war, room)) continue;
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
        String race = MarriageMath.childRace(playerRace, a.race(), random.nextDouble());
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
        boolean paidFull = economy != null && due > 0 && economy.withdrawPlayer(p, due).transactionSuccess();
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
            Map.entry(NpcRole.FARMER, "BREAD"), Map.entry(NpcRole.WOODCUTTER, "IRON_AXE"),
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
        if (economy != null) economy.depositPlayer(p, pay);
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
                ownerDeposit(r.ownerType(), r.ownerId(), spend * 0.25); // services share circulates home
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

}
