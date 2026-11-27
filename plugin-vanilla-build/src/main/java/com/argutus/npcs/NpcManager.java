package com.argutus.npcs;

import com.argutus.npcs.build.BuildEngine;
import com.argutus.npcs.hook.CompaniesHook;
import com.argutus.npcs.hook.FactionsHook;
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
    private final BuildEngine build;
    private Economy economy;
    private NamespacedKey pdcKey;

    final Map<UUID, NpcRecord> records = new LinkedHashMap<>();
    private final Map<UUID, UUID> entityToRecord = new ConcurrentHashMap<>();
    private final Map<UUID, Long> nextActionAt = new HashMap<>();
    private final Map<UUID, PopulationTiers.Tier> factionTiers = new HashMap<>();
    private final Random random = new Random();

    public NpcManager(JavaPlugin plugin, FactionsHook factions, CompaniesHook companies) {
        this.plugin = plugin;
        this.factions = factions;
        this.companies = companies;
        this.store = new NpcStore(plugin.getDataFolder());
        this.town = new TownStore(plugin.getDataFolder());
        this.build = new BuildEngine(plugin, town, factions, companies);
    }

    public BuildEngine build() { return build; }
    public JavaPlugin plugin() { return plugin; }
    public FactionsHook factions() { return factions; }
    public CompaniesHook companies() { return companies; }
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
        NpcRecord r = new NpcRecord(UUID.randomUUID(), kind, role, ownerType, ownerId, Names.pickName(race, seed));
        r.setRace(race);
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
        v.setAdult();
        v.setProfession(professionFor(r.role()));
        v.setCustomName("§e" + r.name() + " §7— " + prettyRole(r) + ownerSuffix(r));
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
            if (killer != null && civilian) {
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
        var result = DeathPurse.distribute(purse, f == null ? null : f.governmentId(), f != null,
                plugin.getConfig().getDouble("death.funeral-cost", 10), dreadKill,
                plugin.getConfig().getDouble("death.dread-funeral-multiplier", 2.0),
                crew, citizens, ownerKey);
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
        boolean desk = r.role() == NpcRole.BANKER || r.role() == NpcRole.BROKER || r.role() == NpcRole.SHOPKEEPER;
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
        plugin.getLogger().info("ArgutusNpcs daily processing for " + today);
        dailyStandingMaintenance();
        processMigrationArrivals();
        Map<UUID, int[]> factionQualifying = new HashMap<>(); // factionId -> [qualifying citizens]
        // 1) Wages, food, spending per NPC.
        for (NpcRecord r : new ArrayList<>(records.values())) {
            if (r.state() == NpcState.DEAD || r.state() == NpcState.QUIT || r.state() == NpcState.DISABLED) continue;
            var mods = modifiersFor(r);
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
                    factionQualifying.computeIfAbsent(UUID.fromString(r.ownerId()), k -> new int[1])[0]++;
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
                int qualifying = factionQualifying.getOrDefault(fid, new int[1])[0];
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
        save();
    }

    private boolean drawFood(NpcRecord r, ModifierStack.Result mods) {
        double units = (r.kind() == NpcKind.WORKER
                ? plugin.getConfig().getDouble("workers.food-units-per-day", 2)
                : plugin.getConfig().getDouble("citizens.food-units-per-day", 2)) * mods.foodMult();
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
        int q = 0;
        for (NpcRecord r : records.values()) {
            if (r.ownerType() == OwnerType.FACTION && r.ownerId().equals(f.id().toString())
                    && r.kind() == NpcKind.CITIZEN && !r.bedRef().isBlank() && r.state() == NpcState.ACTIVE) q++;
        }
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
}
