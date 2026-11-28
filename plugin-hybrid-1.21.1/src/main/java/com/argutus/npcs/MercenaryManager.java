package com.argutus.npcs;

import com.argutus.npcs.build.BuildEngine;
import com.argutus.npcs.hook.FactionsHook;
import com.argutus.npcs.logic.MercenaryMath;
import com.argutus.npcs.logic.Names;
import com.argutus.npcs.logic.StrikeMath;
import com.argutus.npcs.model.NpcKind;
import com.argutus.npcs.model.NpcRecord;
import com.argutus.npcs.model.NpcRole;
import com.argutus.npcs.model.NpcState;
import com.argutus.npcs.model.OwnerType;
import com.argutus.npcs.store.MercenaryStore;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.*;
import java.util.function.Consumer;

/**
 * Mercenary runtime (SPEC §29 + §29.10): bands, the board, contract law,
 * player membership, player-founded bands, war parties, and the daily
 * payroll cycle. All money is TRANSFER on the house rails (faction
 * treasury / company treasury / Vault / band purse) — never a faucet.
 *
 * STRUCTURAL INVARIANTS:
 * - A player is NEVER forced into PvP: no method here teleports, locks
 *   or session-binds a player. Calls move standing numbers only.
 * - Contract-loyal: a live contract refuses every second signature,
 *   and the refusal path WRITES the Justice bribe-attempt record.
 * - Band membership never touches Companies membership: this class
 *   contains no Companies membership write of any kind (§29.10).
 */
public final class MercenaryManager {
    private final NpcManager mgr;
    private Consumer<Player> boardOpener;

    public MercenaryManager(NpcManager mgr) { this.mgr = mgr; }

    public void setBoardOpener(Consumer<Player> opener) { this.boardOpener = opener; }

    /** The /f mercenary door + /npc hub button land here (GUI when wired, text board otherwise). */
    public void openBoard(Player p) {
        if (boardOpener != null) boardOpener.accept(p);
        else boardLines().forEach(p::sendMessage);
    }

    // ------------------------------------------------------------ config

    private boolean enabled() { return mgr.plugin().getConfig().getBoolean("mercenaries.enabled", true); }
    private double cfg(String k, double d) { return mgr.plugin().getConfig().getDouble("mercenaries." + k, d); }
    private int cfgi(String k, int d) { return mgr.plugin().getConfig().getInt("mercenaries." + k, d); }
    private String cfgs(String k, String d) { return mgr.plugin().getConfig().getString("mercenaries." + k, d); }
    private long day() { return mgr.town().dayIndex; }

    public MercenaryMath.Tuning tuning() {
        return new MercenaryMath.Tuning(
                cfg("base-wage-per-soldier-day", 10), cfg("quality-multiplier-max", 0.5),
                cfg("captain-multiplier-per-rank", 0.02), cfg("signing-fraction", 0.25),
                cfg("hirer-strength-fraction", 0.5), cfg("population-fraction", 0.5),
                cfg("population-strength-per-head", 1.0), cfg("server-contracted-strength-cap", 500),
                cfgi("bodyguard-cap", 4), cfg("retainer-fraction", 0.25),
                cfg("exhaustion-casualty-weight", 0.25), cfg("employer-reputation-floor", 20),
                cfg("release-fee-fraction", 0.5));
    }

    private MercenaryStore store() { return mgr.mercStore(); }

    private void logBand(MercenaryStore.BandRec b, String text) {
        b.log.add("day " + day() + ": " + text);
        while (b.log.size() > 60) b.log.remove(0);
    }

    // ------------------------------------------------------------ roster views (MercenaryMath inputs)

    public MercenaryMath.Soldier soldierOf(String citizenId, MercenaryStore.BandRec b) {
        NpcRecord r = mgr.recordById(citizenId);
        int battles = b.battles.getOrDefault(citizenId, 0);
        boolean vet = battles >= 3 || (r != null && r.level() >= 5);
        return new MercenaryMath.Soldier("NPC:" + citizenId,
                MercenaryMath.Rank.parse(b.ranks.getOrDefault(citizenId, "RECRUIT")),
                r == null ? 1 : r.level(), battles, vet, b.deserters.contains(citizenId));
    }

    public List<MercenaryMath.Soldier> rosterSoldiers(MercenaryStore.BandRec b) {
        List<MercenaryMath.Soldier> out = new ArrayList<>();
        for (String id : b.roster) out.add(soldierOf(id, b));
        for (MercenaryStore.MemberRec m : store().membersOf(b.id))
            out.add(new MercenaryMath.Soldier("PLAYER:" + m.player, MercenaryMath.Rank.parse(m.rank),
                    1, m.battles, m.battles >= 3, false));
        return out;
    }

    public MercenaryMath.Soldier captainSoldier(MercenaryStore.BandRec b) {
        if (b.captainKey.startsWith("NPC:")) {
            String cid = b.captainKey.substring(4);
            if (b.roster.contains(cid)) return soldierOf(cid, b);
            NpcRecord r = mgr.recordById(cid);
            return new MercenaryMath.Soldier(b.captainKey, MercenaryMath.Rank.CAPTAIN,
                    r == null ? 5 : r.level(), b.battles.getOrDefault(cid, 5), true, b.deserters.contains(cid));
        }
        if (b.captainKey.startsWith("PLAYER:")) {
            var m = store().members.get(b.captainKey.substring(7));
            if (m != null) return new MercenaryMath.Soldier(b.captainKey, MercenaryMath.Rank.parse(m.rank), 1, m.battles, m.battles >= 3, false);
            return new MercenaryMath.Soldier(b.captainKey, MercenaryMath.Rank.CAPTAIN, 1, 2, false, false);
        }
        return null;
    }

    public double bandStrength(MercenaryStore.BandRec b) { return MercenaryMath.effectiveStrength(rosterSoldiers(b)); }
    public double bandQuality(MercenaryStore.BandRec b) { return MercenaryMath.qualityOf(rosterSoldiers(b), captainSoldier(b)); }
    public String bandSizeBand(MercenaryStore.BandRec b) {
        return MercenaryMath.sizeBand(b.roster.size() + store().membersOf(b.id).size(),
                cfgi("size-skirmish-max", 8), cfgi("size-company-max", 20));
    }
    public String displayName(MercenaryStore.BandRec b) { return b.name + (b.epithet.isBlank() ? "" : " " + b.epithet); }

    public MercenaryMath.Quote quoteFor(MercenaryStore.BandRec b, MercenaryMath.ContractType type, int termDays, String employerKey, String employerName) {
        var emp = store().employer(employerKey, employerName, cfg("employer-start-reputation", 50));
        return MercenaryMath.quote(rosterSoldiers(b), captainSoldier(b), type, termDays, emp.reputation, tuning());
    }

    // ------------------------------------------------------------ citizen soldiers

    /** Create a full citizen record employed by the band (§29.1/§29.10: purse, family, death pipeline; employer of record = BAND). */
    public NpcRecord createBandCitizen(MercenaryStore.BandRec b, String rank, int level, int battles, boolean deserter) {
        long seed = mgr.rng().nextLong();
        String race = Names.pickRace(seed);
        NpcRecord r = new NpcRecord(UUID.randomUUID(), NpcKind.CITIZEN, NpcRole.GUARD, OwnerType.BAND, b.id, Names.pickName(race, seed));
        r.setRace(race);
        r.setAgeDays(22 + mgr.rng().nextInt(14));
        r.setCreatedDay(day());
        r.setTrait(Names.pickTrait(seed).name());
        r.setLevel(Math.max(1, level));
        Location camp = new Location(Bukkit.getWorld(b.musterWorld), b.musterX, b.musterY, b.musterZ);
        r.setAnchorRef(BuildEngine.locRef(camp));
        r.setZoneRef(BuildEngine.locRef(camp));
        r.setHomeClaim("");
        r.setWage(cfg("base-wage-per-soldier-day", 10) * MercenaryMath.rankWeight(MercenaryMath.Rank.parse(rank)));
        mgr.records.put(r.id(), r);
        b.roster.add(r.id().toString());
        b.ranks.put(r.id().toString(), rank);
        b.battles.put(r.id().toString(), battles);
        if (deserter) b.deserters.add(r.id().toString());
        if (camp.getWorld() != null && camp.getChunk().isLoaded()) mgr.spawn(r);
        return r;
    }

    /** Scatter a citizen to the migrant pool: the §4 QUIT state — the pool new bands recruit washed-in soldiers from. */
    public void scatterCitizen(NpcRecord r) {
        mgr.despawn(r);
        r.setState(NpcState.QUIT);
    }

    private boolean drawBandFood(NpcRecord r, MercenaryStore.BandRec b) {
        int items = (int) Math.ceil(mgr.plugin().getConfig().getDouble("citizens.food-units-per-day", 2));
        Map<String, String> storeMap = mgr.town().storeFor(NpcManager.bandKey(b.id));
        Inventory inv = BuildEngine.chestInventoryAt(storeMap.getOrDefault("food", ""));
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

    // ------------------------------------------------------------ seeding (§29.1)

    /** Seed bands at Phase 9 enable (retried on the daily cycle until the count lands). Muster points keep §25.12 distance discipline. */
    public void seedBandsIfNeeded() {
        if (!enabled()) return;
        int want = cfgi("seed-band-count", 3);
        long live = store().bands.values().stream().filter(b -> !"DISSOLVED".equals(b.state)).count();
        if (live >= want) return;
        World world = Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
        if (world == null) return;
        List<Location> capitals = new ArrayList<>();
        if (mgr.factions().available()) for (var f : mgr.factions().allFactions())
            if (f.hasHome() && f.homeWorld().equals(world.getName())) capitals.add(new Location(world, f.homeX(), f.homeY(), f.homeZ()));
        seedNextBand(world, capitals, (int) live, want);
    }

    /** Seed one band, then chain to the next. Candidate chunks are requested
     *  ASYNC (no generation) — on the hybrid (Youer) a synchronous
     *  getHighestBlockYAt on an unloaded region throws or stalls the main
     *  thread waiting on a region load, which hung the server thread at the
     *  first Phase 9 deploy. Loaded chunks evaluate immediately; unloaded
     *  ones resolve in the chunk callback (Phase 9 deploy fix, 2026-11-27). */
    private void seedNextBand(World world, List<Location> capitals, int have, int want) {
        if (have >= want) { mgr.save(); return; }
        trySeedBandCandidate(world, capitals, have, want, 0);
    }

    private void trySeedBandCandidate(World world, List<Location> capitals, int have, int want, int attempt) {
        int minDist = cfgi("muster-min-distance-blocks", 500);
        if (attempt >= 12) { seedNextBand(world, capitals, have + 1, want); return; } // no site found — move on, daily cycle retries
        double angle = mgr.rng().nextDouble() * Math.PI * 2;
        double dist = minDist + mgr.rng().nextInt(600);
        int x = (int) (world.getSpawnLocation().getX() + Math.cos(angle) * dist);
        int z = (int) (world.getSpawnLocation().getZ() + Math.sin(angle) * dist);
        if (world.isChunkLoaded(x >> 4, z >> 4)) {
            Location cand = clearCandidate(world, capitals, x, z, minDist);
            if (cand != null) { placeSeedBand(world, cand); seedNextBand(world, capitals, have + 1, want); }
            else trySeedBandCandidate(world, capitals, have, want, attempt + 1);
            return;
        }
        world.getChunkAtAsync(x >> 4, z >> 4, false, chunk -> {
            Location cand = chunk == null ? null : clearCandidate(world, capitals, x, z, minDist);
            if (cand != null) { placeSeedBand(world, cand); seedNextBand(world, capitals, have + 1, want); }
            else trySeedBandCandidate(world, capitals, have, want, attempt + 1);
        });
    }

    /** A muster candidate at (x,z), or null when the site fails the distance /
     *  claim discipline or the height lookup fails. Call ONLY with the chunk loaded. */
    private Location clearCandidate(World world, List<Location> capitals, int x, int z, int minDist) {
        Location cand;
        try { cand = new Location(world, x, world.getHighestBlockYAt(x, z) + 1, z); }
        catch (RuntimeException e) { return null; }
        for (Location cap : capitals) if (cap.distance(cand) < minDist) return null;
        if (mgr.factions().available() && mgr.factions().claimOwnerAt(cand) != null) return null;
        return cand;
    }

    private void placeSeedBand(World world, Location muster) {
        MercenaryStore.BandRec b = new MercenaryStore.BandRec();
        b.id = store().nextBandId();
        b.name = MercenaryMath.bandNameFor(mgr.rng().nextLong());
        while (store().bandByName(b.name) != null) b.name = MercenaryMath.bandNameFor(mgr.rng().nextLong());
        b.kind = "NPC";
        b.musterWorld = world.getName(); b.musterX = muster.getX(); b.musterY = muster.getY(); b.musterZ = muster.getZ();
        b.foundedDay = day();
        b.state = "AVAILABLE";
        store().bands.put(b.id, b);
        // Generated veteran captain + roster (§29.1 seeding).
        NpcRecord captain = createBandCitizen(b, "CAPTAIN", 6, 6 + mgr.rng().nextInt(6), false);
        b.captainKey = "NPC:" + captain.id();
        b.captainName = captain.name();
        int size = 5 + mgr.rng().nextInt(5);
        String[] ranks = {"SERGEANT", "CORPORAL", "PRIVATE", "PRIVATE", "RECRUIT", "PRIVATE", "CORPORAL", "RECRUIT"};
        for (int k = 0; k < size; k++)
            createBandCitizen(b, ranks[k % ranks.length], 2 + mgr.rng().nextInt(4), mgr.rng().nextInt(5), false);
        // §29.11 seeding (DESIGN DEFAULT): a minority of seeded bands start NAVAL where the coast allows —
        // modeled as an earned sea record at seeding (the attribute is never a menu pick in play).
        if (mgr.rng().nextDouble() < cfg("fleet.naval-seed-share", 0.25)) {
            b.seaServiceDays = cfg("fleet.sea-service-days", 10);
            b.hasLandRecord = false;
            b.hulls = 1 + mgr.rng().nextInt(2);
            logBand(b, "A ship's company by record: " + (long) b.seaServiceDays + " days of sea service, " + b.hulls + " hull(s) of its own (§29.11).");
        }
        logBand(b, "Seeded at its muster point with Captain " + captain.name() + " and " + (size + 1) + " swords.");
        mgr.postEvent("MERC_FOUNDED", displayName(b) + " musters under Captain " + captain.name() + " — " + (size + 1) + " swords for hire on the board.");
    }

    /** New bands form from discharged veterans rallying + deserters washing in (§29.1 lifecycle). */
    private void formBandFromPool() {
        if (store().bands.values().stream().filter(b -> !"DISSOLVED".equals(b.state)).count() >= cfgi("max-bands", 8)) return;
        List<NpcRecord> pool = new ArrayList<>();
        for (NpcRecord r : mgr.records())
            if (r.state() == NpcState.QUIT && r.role() == NpcRole.GUARD && r.ownerType() != OwnerType.BAND) pool.add(r);
        if (pool.size() < 4) return;
        World world = Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
        if (world == null) return;
        MercenaryStore.BandRec b = new MercenaryStore.BandRec();
        b.id = store().nextBandId();
        b.name = MercenaryMath.bandNameFor(mgr.rng().nextLong());
        while (store().bandByName(b.name) != null) b.name = MercenaryMath.bandNameFor(mgr.rng().nextLong());
        b.kind = "NPC";
        Location spawn = world.getSpawnLocation();
        b.musterWorld = world.getName();
        b.musterX = spawn.getX() + 300 + mgr.rng().nextInt(300); b.musterZ = spawn.getZ() + 300 + mgr.rng().nextInt(300);
        try { b.musterY = world.getHighestBlockYAt((int) b.musterX, (int) b.musterZ) + 1; }
        catch (RuntimeException e) { b.musterY = spawn.getY() + 1; } // unloaded region on hybrid — approximate, corrected on first visit
        b.foundedDay = day();
        b.state = "AVAILABLE";
        store().bands.put(b.id, b);
        pool.sort(Comparator.comparingInt(r -> -r.level()));
        NpcRecord captain = pool.get(0);
        rejoinBand(captain, b, "CAPTAIN");
        b.captainKey = "NPC:" + captain.id();
        b.captainName = captain.name();
        for (int i = 1; i < Math.min(pool.size(), 8); i++)
            rejoinBand(pool.get(i), b, i % 3 == 0 ? "CORPORAL" : "PRIVATE");
        logBand(b, "Formed from discharged veterans rallying to " + captain.name() + ".");
        mgr.postEvent("MERC_FOUNDED", displayName(b) + " forms from discharged veterans under " + captain.name() + ".");
    }

    private void rejoinBand(NpcRecord r, MercenaryStore.BandRec b, String rank) {
        boolean deserter = r.unpaidDays() > 0; // washed in after running from unpaid service — the record stays (§29.1)
        r.setOwnerType(OwnerType.BAND);
        r.setOwnerId(b.id);
        r.setState(NpcState.ACTIVE);
        r.setUnpaidDays(0);
        Location camp = new Location(Bukkit.getWorld(b.musterWorld), b.musterX, b.musterY, b.musterZ);
        r.setAnchorRef(BuildEngine.locRef(camp));
        if (!b.roster.contains(r.id().toString())) b.roster.add(r.id().toString());
        b.ranks.put(r.id().toString(), rank);
        b.battles.putIfAbsent(r.id().toString(), Math.max(1, r.level()));
        if (deserter && !b.deserters.contains(r.id().toString())) b.deserters.add(r.id().toString());
        if (camp.getWorld() != null && camp.getChunk().isLoaded()) mgr.spawn(r);
    }

    // ------------------------------------------------------------ hirers (§29.5)

    /** A resolved hiring principal: who signs, who pays, which employer record answers for it. */
    public record Hirer(String kind, String id, String name, String employerKey) {}

    public Hirer factionHirer(FactionsHook.FactionInfo f) {
        return f == null ? null : new Hirer("FACTION", f.id().toString(), f.name(), NpcManager.factionKey(f.id()));
    }
    public Hirer companyHirer(UUID companyId, String name) {
        return new Hirer("COMPANY", companyId.toString(), name, NpcManager.companyKey(companyId));
    }
    public Hirer playerHirer(Player p) {
        return new Hirer("PLAYER", p.getUniqueId().toString(), p.getName(), NpcManager.playerKey(p.getUniqueId()));
    }

    private boolean hirerWithdraw(Hirer h, double amount) {
        if (amount <= 0) return true;
        return switch (h.kind()) {
            case "FACTION" -> mgr.factions().available() && mgr.factions().treasuryWithdraw(UUID.fromString(h.id()), amount);
            case "COMPANY" -> mgr.companies().available() && mgr.companies().companyTreasuryWithdraw(UUID.fromString(h.id()), amount);
            default -> {
                var eco = mgr.economy();
                yield eco != null && eco.withdrawPlayer(Bukkit.getOfflinePlayer(UUID.fromString(h.id())), amount).transactionSuccess();
            }
        };
    }

    private void hirerDeposit(Hirer h, double amount) {
        if (amount <= 0) return;
        switch (h.kind()) {
            case "FACTION" -> { if (mgr.factions().available()) mgr.factions().treasuryDeposit(UUID.fromString(h.id()), amount); }
            case "COMPANY" -> { if (mgr.companies().available()) mgr.companies().companyTreasuryDeposit(UUID.fromString(h.id()), amount); }
            default -> { var eco = mgr.economy(); if (eco != null) eco.depositPlayer(Bukkit.getOfflinePlayer(UUID.fromString(h.id())), amount); }
        }
    }

    private double hirerBalance(Hirer h) {
        return switch (h.kind()) {
            case "FACTION" -> { var f = mgr.factions().available() ? mgr.factions().byId(UUID.fromString(h.id())) : null; yield f == null ? 0 : f.treasuryBalance(); }
            case "COMPANY" -> { var c = mgr.companies().available() ? mgr.companies().byId(UUID.fromString(h.id())) : null; yield c == null ? 0 : c.treasury(); }
            default -> mgr.economy() == null ? 0 : mgr.economy().getBalance(Bukkit.getOfflinePlayer(UUID.fromString(h.id())));
        };
    }

    /** Hirer's own muster strength + population for capFor: Factions soldiers (hook) + faction citizens; players/companies use enlisted + roster proxies. */
    private double[] hirerStrengthPopulation(Hirer h) {
        if ("FACTION".equals(h.kind()) && mgr.factions().available()) {
            UUID fid = UUID.fromString(h.id());
            int soldiers = mgr.military().available() ? mgr.military().activeSoldiers(fid) : 0;
            int citizens = 0;
            for (NpcRecord r : mgr.records())
                if (r.ownerType() == OwnerType.FACTION && r.ownerId().equals(h.id())
                        && r.state() != NpcState.DEAD && r.state() != NpcState.QUIT) citizens++;
            var f = mgr.factions().byId(fid);
            int members = f == null ? 0 : mgr.factions().playerMembers(fid).size();
            // Own muster strength: enlisted players at ladder weight + posted citizen guards.
            double own = soldiers * 1.2;
            for (NpcRecord r : mgr.records())
                if (r.ownerType() == OwnerType.FACTION && r.ownerId().equals(h.id()) && r.role() == NpcRole.GUARD
                        && r.state() != NpcState.DEAD && r.state() != NpcState.QUIT) own += 1.0;
            return new double[]{own, Math.max(1, citizens + members)};
        }
        return new double[]{5, 5}; // personal/company hirers: bodyguard & escort only — small lawful base
    }

    private double contractedStrengthOf(Hirer h) {
        double sum = 0;
        for (MercenaryStore.ContractRec c : store().contracts.values()) {
            if (!c.live() || !c.hirerKind.equals(h.kind()) || !c.hirerId.equals(h.id())) continue;
            var b = store().band(c.bandId);
            if (b != null) sum += bandStrength(b);
        }
        return sum;
    }

    private double serverContractedStrength() {
        double sum = 0;
        Set<String> seen = new HashSet<>();
        for (MercenaryStore.ContractRec c : store().contracts.values()) {
            if (!c.live() || !seen.add(c.bandId)) continue;
            var b = store().band(c.bandId);
            if (b != null) sum += bandStrength(b);
        }
        return sum;
    }

    /** Could this hirer legally fight the target war itself? The handicap binds contracts exactly as declarations (§29.5). */
    private boolean hirerCanLegallyFight(Hirer h, String targetFactionId) {
        if (targetFactionId == null || targetFactionId.isBlank()) return true;
        if (!"FACTION".equals(h.kind())) return false; // only factions fight wars; companies/players cannot field-service at all
        if (!mgr.factions().available()) return false;
        UUID hid = UUID.fromString(h.id()), tid;
        try { tid = UUID.fromString(targetFactionId); } catch (IllegalArgumentException e) { return false; }
        if (!mgr.factions().atWarBetween(hid, tid)) return false; // no undeclared wars, for anyone
        boolean hirerNpc = mgr.phase9().isNpcFaction(h.id());
        boolean targetPlayer = !mgr.phase9().isNpcFaction(targetFactionId);
        // The no-offensive-war-vs-player-factions handicap: an NPC faction may not rent swords for a war it could not declare.
        return !(hirerNpc && targetPlayer);
    }

    // ------------------------------------------------------------ contracts (§29.2)

    /**
     * Sign a contract. Returns null on success, else the REFUSAL with its
     * reason (never silent). A signature attempt on a contracted band is
     * refused by construction AND recorded as a bribe attempt (§29.2).
     */
    public String hireBand(Hirer hirer, MercenaryStore.BandRec b, MercenaryMath.ContractType type, int termDays,
                           String target, String targetName, String roe, String signerKey) {
        if (!enabled()) return "Mercenaries are disabled in config.";
        if (b == null) return "No such band on the board.";
        if ("DISSOLVED".equals(b.state)) return b.name + " is dissolved — its name is retired.";
        if (termDays < 1 || termDays > 90) return "Term must be 1–90 days.";
        if (type == null) return "Contract types: garrison | field | escort | bodyguard.";
        if (type == MercenaryMath.ContractType.FIELD_SERVICE && !"FACTION".equals(hirer.kind()))
            return "Field service is a faction signature — companies hire escorts, players hire bodyguards.";
        if (type == MercenaryMath.ContractType.ESCORT && "PLAYER".equals(hirer.kind()))
            return "Escorts are signed by factions or companies, not personal purses.";
        var live = store().liveContractOf(b.id);
        if (live != null) {
            recordBribeAttempt(hirer, b, live);
            return "CONTRACT-LOYAL: " + displayName(b) + " is under contract to " + live.hirerName
                    + " until day " + live.endDay() + ". The offer is refused — and the attempt is on the Justice record.";
        }
        // Conflict re-check for the band's own player members (§29.6: re-checked at every signature).
        releaseConflictedMembers(b, hirer);
        var emp = store().employer(hirer.employerKey(), hirer.name(), cfg("employer-start-reputation", 50));
        boolean playerCaptain = b.captainKey.startsWith("PLAYER:");
        // Caps (§29.3) — bodyguard exempt from war-host math, inside its own cap via quote.
        // The hirer-fraction / population fractions are defined on a FACTION's muster strength and
        // population; a company has neither — its binding caps are the server cap plus treasury
        // discipline (signing + daily payroll are withdrawn from the company treasury or refused).
        double strength = bandStrength(b);
        if (type != MercenaryMath.ContractType.BODYGUARD) {
            if ((type == MercenaryMath.ContractType.GARRISON || type == MercenaryMath.ContractType.FIELD_SERVICE)
                    && !"FACTION".equals(hirer.kind()))
                return "Garrison and field signatures belong to factions.";
            if ("COMPANY".equals(hirer.kind())) {
                double serverHeadroom = tuning().serverContractedCap() - serverContractedStrength();
                if (strength > serverHeadroom)
                    return "CAP (SERVER_CAP): renting " + displayName(b) + " (" + (long) strength
                            + " strength) exceeds the server contracted-strength headroom of " + (long) Math.max(0, serverHeadroom) + ".";
            } else {
                double[] sp = hirerStrengthPopulation(hirer);
                var cap = MercenaryMath.capFor(sp[0], (int) sp[1], contractedStrengthOf(hirer), serverContractedStrength(), tuning());
                if (!cap.legal() || strength > cap.headroom())
                    return "CAP (" + cap.binding() + "): renting " + displayName(b) + " (" + (long) strength
                            + " strength) exceeds this hirer's lawful mercenary headroom of " + (long) Math.max(0, cap.headroom())
                            + ". Rented strength supplements — it never replaces.";
                if (type == MercenaryMath.ContractType.FIELD_SERVICE
                        && !MercenaryMath.warHostLegal(contractedStrengthOf(hirer) + strength, sp[0]))
                    return "WAR-HOST MAJORITY: mercenaries must remain strictly below half the war host. This signature would field a rented war.";
            }
        }
        boolean legalWar = type != MercenaryMath.ContractType.FIELD_SERVICE || hirerCanLegallyFight(hirer, target);
        if (!playerCaptain) {
            double enemyStrength = 0;
            if (type == MercenaryMath.ContractType.FIELD_SERVICE && target != null && !target.isBlank()) {
                double[] esp = hirerStrengthPopulation(new Hirer("FACTION", target, targetName, ""));
                enemyStrength = esp[0];
            }
            String refusal = MercenaryMath.captainEvaluate(false, emp.reputation, tuning(), type, strength, enemyStrength, legalWar);
            if (refusal != null) return "The captain declines: " + refusal;
        } else if (!legalWar) {
            return "ILLEGAL_WAR: a band may only fight wars the hirer could legally fight — this hirer cannot.";
        }
        var quote = quoteFor(b, type, termDays, hirer.employerKey(), hirer.name());
        if (playerCaptain) {
            // The offer goes to the captain PERSONALLY; the captain-math rides along as ADVICE (§29.6/§29.10).
            var o = new MercenaryStore.OfferRec();
            o.id = store().nextOfferId(); o.bandId = b.id;
            o.hirerKind = hirer.kind(); o.hirerId = hirer.id(); o.hirerName = hirer.name();
            o.type = type.name(); o.target = target == null ? "" : target; o.targetName = targetName == null ? "" : targetName;
            o.roe = roe == null || roe.isBlank() ? "SOLDIERS_ONLY" : roe;
            o.termDays = termDays; o.signing = quote.signing(); o.dailyWage = quote.dailyWage(); o.day = day();
            o.advice = "Captain-math (advice only): strength " + (long) strength + ", quality " + (long) bandQuality(b)
                    + ", employer reputation " + (long) emp.reputation + " (" + emp.defaults + " defaults), signing fraction "
                    + quote.signingFractionUsed() + ".";
            store().offers.add(o);
            logBand(b, "Offer " + o.id + " from " + hirer.name() + " (" + type + ", " + termDays + "d) awaits the captain's signature.");
            notifyCaptain(b, "§eNew contract offer §f" + o.id + "§e from " + hirer.name() + " — /merc offers, /merc accept " + o.id + ".");
            mgr.save();
            return null;
        }
        return signContract(hirer, b, type, termDays, target, targetName, roe, quote, signerKey);
    }

    /** The actual signature: signing payment moves hirer -> band purse (TRANSFER), contract + calls are written. */
    public String signContract(Hirer hirer, MercenaryStore.BandRec b, MercenaryMath.ContractType type, int termDays,
                               String target, String targetName, String roe, MercenaryMath.Quote quote, String signerKey) {
        if (store().liveContractOf(b.id) != null) return "The band signed elsewhere first — contract-loyal.";
        if (!hirerWithdraw(hirer, quote.signing()))
            return hirer.name() + " cannot cover the signing payment of " + (long) quote.signing() + " — the board's price is the price.";
        b.purse = Math.round((b.purse + quote.signing()) * 100.0) / 100.0;
        var c = new MercenaryStore.ContractRec();
        c.id = store().nextContractId(); c.bandId = b.id; c.type = type.name();
        c.hirerKind = hirer.kind(); c.hirerId = hirer.id(); c.hirerName = hirer.name();
        c.target = target == null ? "" : target; c.targetName = targetName == null ? "" : targetName;
        c.roe = roe == null || roe.isBlank() ? "SOLDIERS_ONLY" : roe;
        c.termDays = termDays; c.startDay = day(); c.signingPaid = quote.signing();
        c.dailyWage = quote.dailyWage(); c.perSoldierDay = quote.perSoldierDay();
        c.detachment = type == MercenaryMath.ContractType.BODYGUARD
                ? Math.min(b.roster.size(), cfgi("bodyguard-cap", 4)) : b.roster.size();
        store().contracts.put(c.id, c);
        b.state = "ON_CONTRACT";
        b.taken++;
        logBand(b, "Signed " + c.id + " with " + hirer.name() + " (" + type + ", " + termDays + "d, signing " + (long) quote.signing()
                + ", wage " + (long) quote.dailyWage() + "/day, ROE " + c.roe + ").");
        if (type == MercenaryMath.ContractType.FIELD_SERVICE) startWarParty(b, c);
        issueCalls(b, c);
        double value = quote.termTotal();
        if (MercenaryMath.chronicleWorthy(value, cfg("chronicle-contract-value-threshold", 5000)))
            mgr.postEvent("MERC_CONTRACT", "Great contract: " + displayName(b) + " signs with " + hirer.name()
                    + " for " + (long) value + " over " + termDays + " days (" + type + ").");
        mgr.save();
        return null;
    }


    // ------------------------------------------------------------ §29.11 fleet service (Phase 10)

    /** The band's earned naval capability (LAND / NAVAL / DUAL_SERVICE) from its sea-service record. */
    public com.argutus.npcs.logic.FleetMath.Capability capabilityOf(MercenaryStore.BandRec b) {
        return com.argutus.npcs.logic.FleetMath.capabilityFor(b.seaServiceDays, b.hasLandRecord,
                cfg("fleet.sea-service-days", 10));
    }

    /**
     * Sign a FLEET contract (§29.11): BLOCKADE_SERVICE / CONVOY_ESCORT_SEA /
     * PORT_GUARD_AFLOAT on the §29.2 rails (same signing/payroll/invariants).
     * Naval capability must be EARNED; the whole roster binds to one contract;
     * blockade service needs a declared war the hirer could lawfully fight;
     * §29.3 caps incl. the war-host majority rule read on water.
     */
    public String hireFleet(Hirer hirer, MercenaryStore.BandRec b, String fleetTypeName, int termDays,
                            String target, String targetName, String roe, String signerKey) {
        if (!enabled()) return "Mercenaries are disabled in config.";
        if (b == null) return "No such band on the board.";
        var ft = com.argutus.npcs.logic.FleetMath.parseContract(fleetTypeName);
        if (ft == null) return "Fleet contract types: blockade | convoy | portguard (§29.11).";
        if (!com.argutus.npcs.logic.FleetMath.canSignFleet(capabilityOf(b)))
            return b.name + " is a LAND band — naval capability is EARNED by sea service ("
                    + (long) b.seaServiceDays + "/" + (long) cfg("fleet.sea-service-days", 10) + " days), never picked from a menu (§29.11).";
        if (store().liveContractOf(b.id) != null)
            return "CONTRACT-LOYAL: the whole roster is where its contract is — a band under contract signs nothing, on either element (§29.11).";
        if (!"FACTION".equals(hirer.kind()) && ft != com.argutus.npcs.logic.FleetMath.FleetContract.CONVOY_ESCORT_SEA)
            return "Blockade service and port guard afloat are faction signatures; companies sign convoy escorts.";
        if (ft == com.argutus.npcs.logic.FleetMath.FleetContract.BLOCKADE_SERVICE) {
            boolean declared = target != null && !target.isBlank() && hirerCanLegallyFight(hirer, target);
            if (!com.argutus.npcs.logic.FleetMath.blockadeLegal(declared, declared))
                return "BLOCKADE SERVICE requires a DECLARED war the hirer could lawfully commit its own fleet to (§B2 gates) — a band cannot rent a faction a war it may not fight itself.";
        }
        // §29.3 on water: rented strength counts against the hirer's caps; war-host majority reads the pooled commitment.
        if ("FACTION".equals(hirer.kind())) {
            double[] sp = hirerStrengthPopulation(hirer);
            double strength = bandStrength(b);
            var cap = MercenaryMath.capFor(sp[0], (int) sp[1], contractedStrengthOf(hirer), serverContractedStrength(), tuning());
            if (!cap.legal() || strength > cap.headroom())
                return "CAP (" + cap.binding() + "): fleet strength counts against the hirer's §29.3 caps exactly as land strength does.";
            if (ft == com.argutus.npcs.logic.FleetMath.FleetContract.BLOCKADE_SERVICE
                    && !com.argutus.npcs.logic.FleetMath.warHostLegalOnWater(contractedStrengthOf(hirer) + strength, sp[0]))
                return "WAR-HOST MAJORITY (ON WATER): mercenaries are never the majority of a pooled blockade commitment (§29.11).";
        }
        var base = switch (ft) {
            case BLOCKADE_SERVICE -> MercenaryMath.ContractType.FIELD_SERVICE;
            case CONVOY_ESCORT_SEA -> MercenaryMath.ContractType.ESCORT;
            case PORT_GUARD_AFLOAT -> MercenaryMath.ContractType.GARRISON;
        };
        var quote = quoteFor(b, base, termDays, hirer.employerKey(), hirer.name());
        // Quote split (§29.11): crew + hull where the band provides hulls; the split is on the record, no hidden dice.
        double[] split = com.argutus.npcs.logic.FleetMath.quoteSplit(quote.perSoldierDay(), Math.max(1, b.roster.size()),
                1, b.hulls, cfg("fleet.hull-day-rate", 15));
        String err = signContract(hirer, b, base, termDays, target, targetName, roe, quote, signerKey);
        if (err != null) return err;
        var c = store().liveContractOf(b.id);
        if (c != null) {
            c.group = "FLEET"; c.type = ft.name();
            c.hullWage = Math.round(split[1] * 100.0) / 100.0;
            c.dailyWage = Math.round((c.dailyWage + c.hullWage) * 100.0) / 100.0;
            logBand(b, "Fleet service: " + ft.name() + " for " + hirer.name() + " — crew " + (long) split[0]
                    + " + hull " + (long) split[1] + " per term quoted (§29.11 split on the board).");
        }
        mgr.save();
        return null;
    }

    /** War-party record (§29.2/§29.8 machinery): the party TRAVELS on the transport abstraction — days by route, never teleportation. */
    private void startWarParty(MercenaryStore.BandRec b, MercenaryStore.ContractRec c) {
        c.partyState = "TRAVELING";
        c.partyLocation = "muster point of " + b.name;
        double dist = 400;
        if (mgr.factions().available() && !c.target.isBlank()) {
            try {
                var tf = mgr.factions().byId(UUID.fromString(c.target));
                if (tf != null && tf.hasHome()) {
                    double dx = tf.homeX() - b.musterX, dz = tf.homeZ() - b.musterZ;
                    dist = Math.sqrt(dx * dx + dz * dz);
                }
            } catch (IllegalArgumentException ignored) {}
        }
        c.travelDaysLeft = MercenaryMath.travelDays(dist, cfg("travel-blocks-per-day", 500));
        if (c.travelDaysLeft == 0) { c.partyState = "DEPLOYED"; c.partyLocation = c.targetName; }
    }

    /** Early release is negotiated: the hirer pays the release fee; the ledger records who ended it and how (§29.4). */
    public String releaseContract(Player actor, MercenaryStore.ContractRec c, Hirer hirer) {
        if (c == null || !c.live()) return "No live contract by that id.";
        if (hirer == null || !hirer.kind().equals(c.hirerKind) || !hirer.id().equals(c.hirerId))
            return "Only the signing hirer may release this contract.";
        var b = store().band(c.bandId);
        int remaining = (int) Math.max(0, c.endDay() - day());
        double fee = MercenaryMath.releaseFee(c.dailyWage, remaining, tuning());
        if (!hirerWithdraw(hirer, fee)) return "The release fee is " + (long) fee + " (half the remaining wages) — " + hirer.name() + " cannot cover it.";
        if (b != null) b.purse = Math.round((b.purse + fee) * 100.0) / 100.0;
        c.state = "RELEASED"; c.endedBy = hirer.name(); c.endHow = "released early, fee " + (long) fee;
        var emp = store().employer(hirer.employerKey(), hirer.name(), cfg("employer-start-reputation", 50));
        emp.reputation = MercenaryMath.employerReputationStep(emp.reputation, MercenaryMath.EmployerEvent.CONTRACT_RELEASED_PAID);
        emp.log.add("day " + day() + ": released " + c.id + " early, fee paid.");
        endContractSideEffects(b, c, false);
        mgr.save();
        return null;
    }

    /** Renewal inside the window re-quotes at the band's CURRENT size and reputation (§29.2). */
    public String renewContract(MercenaryStore.ContractRec c, Hirer hirer, int extraDays) {
        if (c == null || !c.live()) return "No live contract by that id.";
        if (hirer == null || !hirer.kind().equals(c.hirerKind) || !hirer.id().equals(c.hirerId))
            return "Only the signing hirer may renew this contract.";
        long window = cfgi("renewal-window-days", 2);
        if (c.endDay() - day() > window) return "Too early: the renewal window opens " + window + " days before expiry (day " + (c.endDay() - window) + ").";
        var b = store().band(c.bandId);
        if (b == null) return "The band is gone.";
        var type = MercenaryMath.ContractType.parse(c.type);
        var quote = quoteFor(b, type, extraDays, hirer.employerKey(), hirer.name());
        if (!hirerWithdraw(hirer, quote.signing())) return "Renewal signing payment " + (long) quote.signing() + " cannot be covered.";
        b.purse = Math.round((b.purse + quote.signing()) * 100.0) / 100.0;
        c.termDays += extraDays;
        c.dailyWage = quote.dailyWage();
        c.perSoldierDay = quote.perSoldierDay();
        logBand(b, "Contract " + c.id + " renewed +" + extraDays + "d at current size/reputation (wage now " + (long) quote.dailyWage() + "/day).");
        mgr.save();
        return null;
    }

    /** Contract end (any road): band stands down to its muster point, members' service flags drop, AAR for field service. */
    private void endContractSideEffects(MercenaryStore.BandRec b, MercenaryStore.ContractRec c, boolean honored) {
        if (b != null && store().liveContractOf(b.id) == null) b.state = "AVAILABLE";
        for (MercenaryStore.MemberRec m : store().membersOf(c.bandId)) {
            if (c.id.equals(m.serviceContract)) m.serviceContract = "";
            if (c.id.equals(m.callContract)) m.callContract = "";
            if (honored) {
                m.contractsCompleted++;
                m.standing = MercenaryMath.standingStep(m.standing, MercenaryMath.MemberEvent.CONTRACT_COMPLETED, cfg("call-skip-standing-cost", 10));
            }
        }
        if (b != null) {
            if ("FIELD_SERVICE".equals(c.type)) fileAar(b, c);
            if (!c.partyState.isBlank()) { c.partyState = "RETURNING"; c.travelDaysLeft = Math.max(1, c.travelDaysLeft); }
            logBand(b, "Contract " + c.id + " ended (" + c.state + (c.endedBy.isBlank() ? "" : ", by " + c.endedBy) + ").");
        }
    }

    /** AAR: filed against a matching Factions war-party record when one exists; always into the band ledger + gazette line. */
    private void fileAar(MercenaryStore.BandRec b, MercenaryStore.ContractRec c) {
        int returned = b.roster.size();
        String result = c.state + " after " + c.daysServed + "/" + c.termDays + " days; casualties " + Math.max(0, c.casualtiesFed);
        boolean filed = false;
        if (mgr.military().available() && "FACTION".equals(c.hirerKind)) {
            try {
                UUID fid = UUID.fromString(c.hirerId);
                for (Map<String, Object> party : mgr.military().activeParties(fid)) {
                    if (c.target.equals(String.valueOf(party.get("target")))) {
                        filed = mgr.military().fileAfterActionReport(fid, UUID.fromString(String.valueOf(party.get("id"))),
                                returned, Math.max(0, c.casualtiesFed), "Mercenary band " + b.name + ": " + result);
                        break;
                    }
                }
            } catch (IllegalArgumentException ignored) {}
        }
        c.aarFiled = filed;
        mgr.postEvent("MERC_AAR", "After-action: " + displayName(b) + " returns from " + c.targetName + " — " + result
                + (filed ? " (filed to the hirer's war records)" : " (band ledger; no matching Factions party record)"));
    }

    /** §29.2 bribe record: refused by construction, written to Justice under the CURRENT hirer's law where it applies. */
    public void recordBribeAttempt(Hirer attempter, MercenaryStore.BandRec b, MercenaryStore.ContractRec live) {
        var emp = store().employer(attempter.employerKey(), attempter.name(), cfg("employer-start-reputation", 50));
        emp.reputation = MercenaryMath.employerReputationStep(emp.reputation, MercenaryMath.EmployerEvent.BRIBE_ATTEMPT);
        emp.log.add("day " + day() + ": attempted to hire away " + b.name + " mid-contract from " + live.hirerName + " — refused, recorded.");
        String justiceId = "";
        if (mgr.justice().available() && "FACTION".equals(live.hirerKind)) {
            try {
                justiceId = mgr.justice().recordOffense(UUID.fromString(live.hirerId),
                        attempter.employerKey(), attempter.name(), cfgs("bribe-offense", "bribery"));
            } catch (IllegalArgumentException ignored) {}
        }
        logBand(b, "Bribe/poach attempt by " + attempter.name() + " refused (contract-loyal)"
                + (justiceId.isBlank() ? "; Justice record skipped (no such article in the hirer's law, or Justice absent)." : "; Justice record " + justiceId + "."));
        mgr.postEvent("MERC_BRIBE", attempter.name() + " tried to hire away " + displayName(b) + " mid-contract from "
                + live.hirerName + " — refused by construction and recorded.");
    }

    // ------------------------------------------------------------ garrison publishing (closes Factions remainder #1, NPCs side)

    /** Citizen defenders a band posts at one claim under a live GARRISON contract for one faction. */
    public int citizenDefendersAt(UUID factionId, String claimKey) {
        int n = 0;
        for (MercenaryStore.ContractRec c : store().contracts.values()) {
            if (!c.live() || !"GARRISON".equals(c.type)) continue;
            if (!"FACTION".equals(c.hirerKind) || !c.hirerId.equals(factionId.toString())) continue;
            if (!c.target.equals(claimKey)) continue;
            var b = store().band(c.bandId);
            if (b != null) n += b.roster.size();
        }
        return n;
    }

    /** Total expected defenders at a claim: Factions' player postings + NPCs citizen postings (the composed number). */
    public int expectedDefendersAt(UUID factionId, String claimKey) {
        int base = mgr.military().available() ? mgr.military().expectedDefenders(factionId, claimKey) : 0;
        return base + citizenDefendersAt(factionId, claimKey);
    }

    // ------------------------------------------------------------ player membership (§29.6)

    /** The ONE hard bar: the band's current employer at declared war with / contracted against the player's faction. */
    public String conflictOfInterest(Player p, MercenaryStore.BandRec b) {
        if (!mgr.factions().available()) return null;
        var pf = mgr.factions().factionOf(p.getUniqueId());
        if (pf == null) return null;
        var live = store().liveContractOf(b.id);
        if (live == null || !"FACTION".equals(live.hirerKind)) return null;
        UUID employer;
        try { employer = UUID.fromString(live.hirerId); } catch (IllegalArgumentException e) { return null; }
        if (employer.equals(pf.id())) return null; // serving your own faction's contract is no conflict
        if (mgr.factions().atWarBetween(employer, pf.id()))
            return "CONFLICT OF INTEREST: " + b.name + " is currently contracted to " + live.hirerName
                    + ", which is at declared war with your faction (" + pf.name() + ").";
        if ("FIELD_SERVICE".equals(live.type) && live.target.equals(pf.id().toString()))
            return "CONFLICT OF INTEREST: " + b.name + " is contracted AGAINST your faction (" + pf.name() + ").";
        return null;
    }

    private void releaseConflictedMembers(MercenaryStore.BandRec b, Hirer newHirer) {
        if (!mgr.factions().available() || !"FACTION".equals(newHirer.kind())) return;
        for (MercenaryStore.MemberRec m : new ArrayList<>(store().membersOf(b.id))) {
            Player p = Bukkit.getPlayer(UUID.fromString(m.player));
            var pf = mgr.factions().factionOf(UUID.fromString(m.player));
            if (pf == null) continue;
            boolean conflict = mgr.factions().atWarBetween(UUID.fromString(newHirer.id()), pf.id());
            if (conflict) {
                // The contract's world changed, not their word: released WITHOUT breach, standing intact (§29.6).
                store().members.remove(m.player);
                logBand(b, m.name + " released at signature without breach — the new employer is at war with their faction.");
                if (p != null) p.sendMessage("§eYou were released from " + b.name + " without breach: its new employer is at war with your faction. Standing intact.");
            }
        }
    }

    public String joinBand(Player p, MercenaryStore.BandRec b) {
        if (!enabled()) return "Mercenaries are disabled in config.";
        if (b == null) return "No such band on the board.";
        if ("DISSOLVED".equals(b.state)) return "That band is dissolved.";
        if (b.captainKey.equals("PLAYER:" + p.getUniqueId())) return "You captain this band already.";
        var existing = store().members.get(p.getUniqueId().toString());
        if (existing != null && !existing.bandId.isBlank()) {
            var eb = store().band(existing.bandId);
            return "You already sell your sword to " + (eb == null ? "another band" : eb.name) + " — one band at a time.";
        }
        String conflict = conflictOfInterest(p, b);
        if (conflict != null) return conflict;
        var m = new MercenaryStore.MemberRec();
        m.player = p.getUniqueId().toString(); m.name = p.getName(); m.bandId = b.id;
        m.breachRecords = existing == null ? 0 : existing.breachRecords; // tombstone rows carry the breach record (§29.6)
        m.standing = MercenaryMath.startingStanding(m.breachRecords);
        m.rank = "RECRUIT";
        m.joinedDay = day();
        store().members.put(m.player, m);
        logBand(b, p.getName() + " joined as a sellsword (starting standing " + (long) m.standing
                + (m.breachRecords > 0 ? "; " + m.breachRecords + " breach record(s) on file — priced in, not barred" : "") + ").");
        mgr.save();
        return null;
    }

    private int breachCountOf(UUID player) {
        var m = store().members.get(player.toString());
        return m == null ? 0 : m.breachRecords;
    }

    /** Resign: clean between contracts; mid-contract without the captain's release is desertion (§29.6). */
    public String leaveBand(Player p, boolean captainRelease) {
        var m = store().members.get(p.getUniqueId().toString());
        if (m == null || m.bandId.isBlank()) return "You are not a member of any band.";
        var b = store().band(m.bandId);
        var live = b == null ? null : store().liveContractOf(b.id);
        boolean midContract = live != null && live.live();
        if (midContract && !captainRelease) {
            // Desertion: Justice-readable breach record, standing with the band zeroed, wages forfeit.
            m.standing = MercenaryMath.standingStep(m.standing, MercenaryMath.MemberEvent.DESERTION, 0);
            m.breachRecords++;
            String justiceId = "";
            if (mgr.justice().available() && mgr.factions().available()) {
                var pf = mgr.factions().factionOf(p.getUniqueId());
                if (pf != null) justiceId = mgr.justice().recordOffense(pf.id(), "PLAYER:" + p.getUniqueId(), p.getName(), cfgs("desertion-offense", "desertion"));
            }
            if (b != null) logBand(b, p.getName() + " DESERTED mid-contract (" + live.id + ") — breach record "
                    + (justiceId.isBlank() ? "kept on the board (Justice article absent)" : justiceId) + ", standing zeroed, wages forfeit.");
            store().members.remove(m.player);
            // The breach record must outlive the membership: keep a tombstone member row with no band.
            m.bandId = ""; m.callContract = ""; m.serviceContract = "";
            store().members.put(m.player, m);
            mgr.save();
            return null;
        }
        if (b != null) logBand(b, p.getName() + (captainRelease ? " was released by the captain mid-contract — clean." : " resigned between contracts — clean, standing preserved."));
        store().members.remove(m.player);
        mgr.save();
        return null;
    }

    /** Captain grants a member release mid-contract (clean) — /merc band release parity lives in MercCommand via this. */
    public String captainReleaseMember(Player captain, String memberName) {
        var b = bandCaptainedBy(captain);
        if (b == null) return "You do not captain a band.";
        for (MercenaryStore.MemberRec m : store().membersOf(b.id)) {
            if (m.name.equalsIgnoreCase(memberName)) {
                Player mp = Bukkit.getPlayer(UUID.fromString(m.player));
                store().members.remove(m.player);
                logBand(b, m.name + " released by the captain — clean.");
                if (mp != null) mp.sendMessage("§aThe captain of " + b.name + " released you mid-contract — clean, standing intact.");
                mgr.save();
                return null;
            }
        }
        return "No member named " + memberName + " in your band.";
    }

    private void issueCalls(MercenaryStore.BandRec b, MercenaryStore.ContractRec c) {
        for (MercenaryStore.MemberRec m : store().membersOf(b.id)) {
            m.callContract = c.id;
            m.callAnswered = false;
            m.loginNotice = true;
            Player p = Bukkit.getPlayer(UUID.fromString(m.player));
            if (p != null) p.sendMessage(callText(b, c));
        }
    }

    public String callText(MercenaryStore.BandRec b, MercenaryStore.ContractRec c) {
        return "§cCALL TO SERVICE: §e" + displayName(b) + " signed " + c.type + " with " + c.hirerName
                + " — ROE " + c.roe + ", term " + c.termDays + " days"
                + (c.targetName.isBlank() ? "" : ", posting: " + c.targetName)
                + ". §7Answer with /merc answer — calls are invitations, never orders on your person; skipping costs standing.";
    }

    /** Answering a call raises the BAND SERVICE flag. It never moves the player (§29.6 invariant). */
    public String answerCall(Player p) {
        var m = store().members.get(p.getUniqueId().toString());
        if (m == null || m.callContract.isBlank()) return "No outstanding call.";
        var c = store().contract(m.callContract);
        if (c == null || !c.live()) { m.callContract = ""; return "That contract is over — the call lapses."; }
        m.callAnswered = true;
        m.serviceContract = c.id;
        m.callsAnswered++;
        m.standing = MercenaryMath.standingStep(m.standing, MercenaryMath.MemberEvent.CALL_ANSWERED, cfg("call-skip-standing-cost", 10));
        mgr.save();
        return null;
    }

    public boolean bandServiceActive(UUID player) {
        var m = store().members.get(player.toString());
        if (m == null || m.serviceContract.isBlank()) return false;
        var c = store().contract(m.serviceContract);
        return c != null && c.live();
    }

    public MercenaryStore.BandRec bandCaptainedBy(Player p) {
        for (MercenaryStore.BandRec b : store().bands.values())
            if (b.captainKey.equals("PLAYER:" + p.getUniqueId()) && !"DISSOLVED".equals(b.state)) return b;
        return null;
    }

    public MercenaryStore.BandRec bandOf(UUID player) {
        var m = store().members.get(player.toString());
        if (m == null || m.bandId.isBlank()) return null;
        return store().band(m.bandId);
    }

    /** The band this player captains, by uuid (offline-safe). */
    public MercenaryStore.BandRec bandCaptainedBy(UUID player) {
        for (MercenaryStore.BandRec b : store().bands.values())
            if (b.captainKey.equals("PLAYER:" + player) && !"DISSOLVED".equals(b.state)) return b;
        return null;
    }

    private void notifyCaptain(MercenaryStore.BandRec b, String msg) {
        if (b.captainKey.startsWith("PLAYER:")) {
            Player p = Bukkit.getPlayer(UUID.fromString(b.captainKey.substring(7)));
            if (p != null) p.sendMessage(msg);
            var m = store().members.get(b.captainKey.substring(7));
            if (m != null) m.loginNotice = true;
        }
    }

    // ------------------------------------------------------------ player-founded bands (§29.10)

    /**
     * FOUND a band: founder = first captain. The band registers in the
     * MERCENARY registry only — founding writes NO Companies membership
     * (asserted structurally: this method touches no Companies API).
     */
    public String foundBand(Player p, String name) {
        if (!enabled()) return "Mercenaries are disabled in config.";
        if (name == null || name.isBlank() || name.length() > 40) return "Name your band (1–40 characters).";
        if (store().bandByName(name) != null) return "That name is taken — a retired name stays retired, a live one is spoken for.";
        if (bandCaptainedBy(p) != null) return "You already captain " + bandCaptainedBy(p).name + ".";
        var existing = store().members.get(p.getUniqueId().toString());
        if (existing != null && !existing.bandId.isBlank())
            return "Resign from " + store().band(existing.bandId).name + " first (clean between contracts; mid-contract desertion follows you onto your own board page).";
        double fee = cfg("founding-fee", 500);
        double hireFee = mgr.plugin().getConfig().getDouble("citizens.hire-fee", 50);
        int minRoster = cfgi("min-founding-roster", 2);
        double total = fee + hireFee * minRoster;
        var eco = mgr.economy();
        if (eco == null || !eco.withdrawPlayer(p, total).transactionSuccess())
            return "Founding costs " + (long) total + " (charter " + (long) fee + " + " + minRoster + " recruits at the §4.1 hire fee) — you cannot cover it.";
        MercenaryStore.BandRec b = new MercenaryStore.BandRec();
        b.id = store().nextBandId();
        b.name = name.trim();
        b.kind = "PLAYER_FOUNDED";
        b.captainKey = "PLAYER:" + p.getUniqueId();
        b.captainName = p.getName();
        b.founderKey = "PLAYER:" + p.getUniqueId();
        Location loc = p.getLocation();
        b.musterWorld = loc.getWorld().getName(); b.musterX = loc.getX(); b.musterY = loc.getY(); b.musterZ = loc.getZ();
        b.foundedDay = day();
        b.captainLastActiveDay = day();
        b.state = "AVAILABLE";
        store().bands.put(b.id, b);
        // The founder takes NO roster with them (§29.10): the charter's first swords are fresh recruits at the band's fee.
        for (int i = 0; i < minRoster; i++) createBandCitizen(b, i == 0 ? "SERGEANT" : "PRIVATE", 3, 1, false);
        if (!MercenaryMath.charterActivates(b.roster.size(), minRoster)) {
            // Cannot happen with the auto-recruit above; the gate stands so a charter below the floor never activates.
            b.state = "DISSOLVED";
            return "The charter never activated — roster below the founding floor.";
        }
        // The founder's own record rides onto the board page: a desertion past is NOT laundered by founding.
        int breaches = existing == null ? 0 : existing.breachRecords;
        logBand(b, "Founded by " + p.getName() + " (charter fee " + (long) fee + ", " + minRoster + " fresh recruits)"
                + (breaches > 0 ? ". Founder carries " + breaches + " breach record(s) — shown to every hirer." : "."));
        mgr.postEvent("MERC_FOUNDED", p.getName() + " founds " + b.name + " — a new sword on the board, ledger blank, name unwritten.");
        mgr.save();
        return null;
    }

    /** Recruit a citizen soldier into a band. The surface names WHICH cap stopped a recruit (§29.10/§4.1 discipline). */
    public String recruitCitizen(Player captain, MercenaryStore.BandRec b) {
        if (b == null) return "No band.";
        if (!b.captainKey.equals("PLAYER:" + captain.getUniqueId()) && !captain.hasPermission("argutusnpcs.admin"))
            return "Only the band's captain recruits.";
        String sizeBand = bandSizeBand(b);
        int rosterCap = MercenaryMath.rosterCapFor(sizeBand,
                cfgi("roster-cap-skirmish", 12), cfgi("roster-cap-company", 24), cfgi("roster-cap-legion", 40));
        int totalRoster = b.roster.size() + store().membersOf(b.id).size();
        if (totalRoster >= rosterCap)
            return "CAP (per-band roster cap): a " + sizeBand + " band fields at most " + rosterCap + " — discharge or grow the band's name first.";
        if (store().totalBandPopulation() >= cfgi("server-band-population-cap", 60))
            return "CAP (server band-population cap " + cfgi("server-band-population-cap", 60) + "): the citizen economy cannot feed another sword.";
        int serverNpcs = 0;
        for (NpcRecord r : mgr.records()) if (r.state() != NpcState.DEAD && r.state() != NpcState.QUIT) serverNpcs++;
        if (serverNpcs >= mgr.plugin().getConfig().getInt("caps.npcs-per-server", 80))
            return "CAP (caps.npcs-per-server " + mgr.plugin().getConfig().getInt("caps.npcs-per-server", 80) + "): the server NPC budget is spent.";
        double hireFee = mgr.plugin().getConfig().getDouble("citizens.hire-fee", 50);
        // §29.10 FLAGGED DIVERGENCE: caps.citizens-per-company (10) does NOT bind bands — size-band + server caps above do.
        if (!mgr.ownerWithdraw(OwnerType.BAND, b.id, hireFee))
            return "The §4.1 hire fee (" + (long) hireFee + ") comes from the band treasury — it holds " + (long) b.purse + ".";
        NpcRecord r = createBandCitizen(b, "RECRUIT", 1 + mgr.rng().nextInt(3), 0, false);
        logBand(b, "Recruited " + r.name() + " at the §4.1 fee (employer of record: the band; bed at the muster camp, food from the camp chest).");
        mgr.save();
        return null;
    }

    /** Promote/demote a member or citizen to officer rank (captain's roster power). */
    public String setOfficer(Player captain, String memberName, boolean promote) {
        var b = bandCaptainedBy(captain);
        if (b == null) return "You do not captain a band.";
        String officerRank = cfgs("officer-rank", "CAPTAIN");
        for (MercenaryStore.MemberRec m : store().membersOf(b.id)) {
            if (m.name.equalsIgnoreCase(memberName)) {
                m.rank = promote ? officerRank : "SERGEANT";
                logBand(b, m.name + (promote ? " raised to officer (" + officerRank + ")." : " returned to the ranks (SERGEANT)."));
                mgr.save();
                return null;
            }
        }
        for (String cid : b.roster) {
            var r = mgr.recordById(cid);
            if (r != null && r.name().equalsIgnoreCase(memberName)) {
                b.ranks.put(cid, promote ? officerRank : "SERGEANT");
                logBand(b, r.name() + (promote ? " raised to officer (" + officerRank + ")." : " returned to the ranks (SERGEANT)."));
                mgr.save();
                return null;
            }
        }
        return "No roster member named " + memberName + ".";
    }

    public boolean isOfficer(MercenaryStore.BandRec b, String key) {
        int threshold = MercenaryMath.Rank.parse(cfgs("officer-rank", "CAPTAIN")).ordinal();
        if (key.startsWith("PLAYER:")) {
            var m = store().members.get(key.substring(7));
            return m != null && m.bandId.equals(b.id) && MercenaryMath.Rank.parse(m.rank).ordinal() >= threshold;
        }
        if (key.startsWith("NPC:")) {
            String cid = key.substring(4);
            return MercenaryMath.Rank.parse(b.ranks.getOrDefault(cid, "RECRUIT")).ordinal() >= threshold;
        }
        return false;
    }

    public List<String> officerKeys(MercenaryStore.BandRec b) {
        List<String> out = new ArrayList<>();
        for (String cid : b.roster) if (isOfficer(b, "NPC:" + cid)) out.add("NPC:" + cid);
        for (MercenaryStore.MemberRec m : store().membersOf(b.id)) if (isOfficer(b, "PLAYER:" + m.player)) out.add("PLAYER:" + m.player);
        return out;
    }

    /** DEPOSITION (§29.10): an officer calls the vote naming the senior officer as successor; majority of ALL officers deposes. */
    public String callDeposition(Player caller) {
        var b = bandOf(caller.getUniqueId());
        if (b == null) { var cap = bandCaptainedBy(caller); if (cap != null) return "The captain does not depose themselves — disband or hand over via succession."; return "You are not in a band."; }
        if (!isOfficer(b, "PLAYER:" + caller.getUniqueId())) return "Only officers of the band may call a deposition.";
        if (day() < b.deposeCooldownUntilDay) return "The officers voted too recently — deposition cooldown until day " + b.deposeCooldownUntilDay + ".";
        if (!b.deposeCandidate.isBlank()) return "A deposition vote is already open (successor: " + nameOfKey(b, b.deposeCandidate) + ") — /merc band vote yes|no.";
        List<String> officers = officerKeys(b);
        officers.remove(b.captainKey);
        if (officers.isEmpty()) return "No other officers stand in this band — there is no board to depose with.";
        // Successor named FROM the officers: highest contribution first (the §29.8 list).
        List<MercenaryMath.Candidate> cands = new ArrayList<>();
        for (String k : officers) cands.add(candidateOf(b, k));
        b.deposeCandidate = MercenaryMath.captainSuccessor(cands).get(0);
        b.deposeVotes.clear();
        // Citizen officers vote their conscience arithmetically: they stand against a captain who starves payroll or vanishes.
        for (String k : officers) {
            if (k.startsWith("NPC:")) {
                boolean against = b.internalMissed > 0 || day() - b.captainLastActiveDay >= cfgi("captain-absence-days", 7);
                b.deposeVotes.put(k, against);
            }
        }
        logBand(b, "Deposition called by " + caller.getName() + " — successor named: " + nameOfKey(b, b.deposeCandidate) + ".");
        mgr.save();
        return null;
    }

    public String castDepositionVote(Player voter, boolean yes) {
        var b = bandOf(voter.getUniqueId());
        if (b == null) b = bandCaptainedBy(voter);
        if (b == null || b.deposeCandidate.isBlank()) return "No deposition vote is open.";
        if (!isOfficer(b, "PLAYER:" + voter.getUniqueId())) return "Only officers vote in a deposition.";
        b.deposeVotes.put("PLAYER:" + voter.getUniqueId(), yes);
        resolveDeposition(b);
        mgr.save();
        return null;
    }

    private void resolveDeposition(MercenaryStore.BandRec b) {
        List<String> officers = officerKeys(b);
        officers.remove(b.captainKey);
        if (officers.isEmpty()) { b.deposeCandidate = ""; b.deposeVotes.clear(); return; }
        int cast = 0, yes = 0;
        for (String k : officers) { Boolean v = b.deposeVotes.get(k); if (v != null) { cast++; if (v) yes++; } }
        if (MercenaryMath.depositionPasses(yes, officers.size())) {
            String oldCaptain = b.captainKey;
            String successor = b.deposeCandidate;
            // The deposed captain falls to ordinary member — NOT kicked (§29.10 / Companies §4 rule).
            if (oldCaptain.startsWith("PLAYER:")) {
                var m = store().members.get(oldCaptain.substring(7));
                if (m == null) {
                    m = new MercenaryStore.MemberRec();
                    m.player = oldCaptain.substring(7); m.name = b.captainName; m.joinedDay = day();
                    store().members.put(m.player, m);
                }
                m.bandId = b.id; m.rank = "PRIVATE";
            }
            b.captainKey = successor;
            b.captainName = nameOfKey(b, successor);
            b.deposeCandidate = ""; b.deposeVotes.clear();
            b.deposeCooldownUntilDay = day() + cfgi("depose-cooldown-days", 7);
            logBand(b, "DEPOSED: the officers voted the captain down to the ranks; " + b.captainName + " takes the sword.");
            mgr.postEvent("MERC_CAPTAINCY", displayName(b) + ": the officers deposed their captain — " + b.captainName + " takes the sword.");
        } else if (cast >= officers.size()) {
            b.deposeCandidate = ""; b.deposeVotes.clear();
            b.deposeCooldownUntilDay = day() + cfgi("depose-cooldown-days", 7);
            logBand(b, "Deposition FAILED — the captain keeps the sword; the vote is on cooldown.");
        }
    }

    /** DISBAND (§29.10): wages first, shortfall = founder's ledger debt, citizens scatter, members released clean, remainder to founder. */
    public String disbandBand(Player captain) {
        var b = bandCaptainedBy(captain);
        if (b == null) return "You do not captain a band.";
        var live = store().liveContractOf(b.id);
        if (live != null) return "The band is under contract (" + live.id + ") — contract-loyal to term, or the hirer releases it.";
        double shortfall = 0;
        for (String cid : new ArrayList<>(b.roster)) {
            var r = mgr.recordById(cid);
            if (r == null) continue;
            double wage = Math.max(0, r.wage());
            if (b.purse >= wage) { b.purse = Math.round((b.purse - wage) * 100.0) / 100.0; r.setPurseBalance(r.purseBalance() + wage); }
            else shortfall += wage;
            scatterCitizen(r);
        }
        if (shortfall > 0) {
            // A captain cannot disband out of a wage debt: the shortfall becomes a ledger debt on the founder's record.
            var emp = store().employer(NpcManager.playerKey(captain.getUniqueId()), captain.getName(), cfg("employer-start-reputation", 50));
            emp.debts.add(b.id + "|" + Math.round(shortfall * 100.0) / 100.0 + "|" + day() + "|disband wage shortfall");
            emp.reputation = MercenaryMath.employerReputationStep(emp.reputation, MercenaryMath.EmployerEvent.DEFAULT);
            emp.defaults++;
            logBand(b, "Wage shortfall " + (long) shortfall + " at disband — ledger debt on the founder's employer record.");
        }
        for (MercenaryStore.MemberRec m : new ArrayList<>(store().membersOf(b.id))) {
            Player mp = Bukkit.getPlayer(UUID.fromString(m.player));
            if (mp != null) mp.sendMessage("§e" + b.name + " disbanded — you are released clean, standing intact.");
            store().members.remove(m.player);
        }
        double remainder = Math.max(0, b.purse);
        b.purse = 0;
        if (remainder > 0 && mgr.economy() != null)
            mgr.economy().depositPlayer(Bukkit.getOfflinePlayer(captain.getUniqueId()), remainder);
        b.roster.clear();
        b.state = "DISSOLVED";
        logBand(b, "Disbanded by Captain " + captain.getName() + " — wages paid first, citizens scattered to the migrant pool, treasury remainder "
                + (long) remainder + " to the founder. The name retires.");
        mgr.postEvent("MERC_DESTRUCTION", b.name + " is disbanded by its captain — the name retires to the Annals.");
        mgr.save();
        return null;
    }

    /** Accept/decline a pending offer (player-captain bands sign PERSONALLY). */
    public String answerOffer(Player captain, String offerId, boolean accept) {
        MercenaryStore.OfferRec o = null;
        for (var x : store().offers) if (x.id.equalsIgnoreCase(offerId)) o = x;
        if (o == null || !"PENDING".equals(o.state)) return "No pending offer by that id.";
        var b = store().band(o.bandId);
        if (b == null || !b.captainKey.equals("PLAYER:" + captain.getUniqueId())) return "That offer is not yours to answer.";
        if (!accept) {
            o.state = "DECLINED";
            logBand(b, "Captain declined offer " + o.id + " from " + o.hirerName + ".");
            mgr.save();
            return null;
        }
        Hirer h = new Hirer(o.hirerKind, o.hirerId, o.hirerName,
                "FACTION".equals(o.hirerKind) ? NpcManager.factionKey(UUID.fromString(o.hirerId))
                        : "COMPANY".equals(o.hirerKind) ? NpcManager.companyKey(UUID.fromString(o.hirerId))
                        : NpcManager.playerKey(UUID.fromString(o.hirerId)));
        var type = MercenaryMath.ContractType.parse(o.type);
        var quote = new MercenaryMath.Quote(o.signing, o.dailyWage, o.signing + o.dailyWage * o.termDays,
                o.dailyWage / Math.max(1, b.roster.size()), 0);
        String err = signContract(h, b, type, o.termDays, o.target, o.targetName, o.roe, quote, "PLAYER:" + captain.getUniqueId());
        if (err != null) return err;
        o.state = "ACCEPTED";
        mgr.save();
        return null;
    }

    // ------------------------------------------------------------ board / contracts / standing text (§29.4)

    public List<String> boardLines() {
        List<String> out = new ArrayList<>();
        out.add("§e=== The Mercenary Board (§29) — every sword, one law, posted prices ===");
        var bands = new ArrayList<>(store().bands.values());
        bands.sort(Comparator.comparing((MercenaryStore.BandRec b) -> "DISSOLVED".equals(b.state)));
        if (bands.isEmpty()) out.add("§7No bands muster yet — the first seed lands at enable/daily.");
        for (var b : bands) {
            var live = store().liveContractOf(b.id);
            String avail = "DISSOLVED".equals(b.state) ? "§8retired"
                    : live != null ? "§con contract to " + live.hirerName + " until day " + live.endDay()
                    : "§aavailable";
            out.add("§e" + displayName(b) + " §7[" + b.id + "] · " + bandSizeBand(b) + " · roster " + b.roster.size()
                    + " citizens + " + store().membersOf(b.id).size() + " sellswords");
            out.add("  §7Captain: §f" + b.captainName + " §7· quality §f" + (long) bandQuality(b) + " (" + MercenaryMath.qualityBand(bandQuality(b))
                    + ") §7· strength §f" + (long) bandStrength(b) + " §7· " + avail);
            var q = quoteFor(b, MercenaryMath.ContractType.GARRISON, 7, "PLAYER:board", "board");
            out.add("  §7Ledger: §ftaken " + b.taken + " · honored " + b.honored + " · battles " + b.battlesFought
                    + " · casualties " + b.casualties + " · defaults suffered " + b.defaultsSuffered
                    + " §7· 7-day garrison quote: signing §f" + (long) q.signing() + "§7, wage §f" + (long) q.dailyWage() + "/day");
            out.add("  §7Retainer between contracts: §f" + (int) (cfg("retainer-fraction", 0.25) * 100)
                    + "% of the per-soldier rate" + (b.kind.equals("PLAYER_FOUNDED") ? " §7· player-founded" : ""));
        }
        out.add("§7Hire: /merc hire <band> <garrison|field|escort|bodyguard> <days> [target] — the board's price is the price.");
        return out;
    }

    public List<String> contractLines(Hirer hirer, Player p) {
        List<String> out = new ArrayList<>();
        out.add("§e=== Your contracts ===");
        boolean any = false;
        for (MercenaryStore.ContractRec c : store().contracts.values()) {
            boolean mine = hirer != null && c.hirerKind.equals(hirer.kind()) && c.hirerId.equals(hirer.id());
            boolean bandside = p != null && ((bandCaptainedBy(p) != null && bandCaptainedBy(p).id.equals(c.bandId))
                    || (store().members.get(p.getUniqueId().toString()) != null
                    && c.bandId.equals(store().members.get(p.getUniqueId().toString()).bandId)));
            if (!mine && !bandside) continue;
            any = true;
            var b = store().band(c.bandId);
            out.add("§e" + c.id + " §7" + (b == null ? c.bandId : displayName(b)) + " · " + c.type + " · hirer " + c.hirerName
                    + " · " + c.state + " · day " + c.daysServed + "/" + c.termDays + " · wage " + (long) c.dailyWage + "/day"
                    + (c.targetName.isBlank() ? "" : " · " + c.targetName)
                    + (c.endedBy.isBlank() ? "" : " · ended by " + c.endedBy + " (" + c.endHow + ")"));
        }
        if (!any) out.add("§7None. The board is in /merc board.");
        return out;
    }

    public List<String> standingLines(Player p) {
        List<String> out = new ArrayList<>();
        var m = store().members.get(p.getUniqueId().toString());
        var capBand = bandCaptainedBy(p);
        if (capBand != null) {
            out.add("§eYou captain " + displayName(capBand) + " — purse " + (long) capBand.purse
                    + ", roster " + capBand.roster.size() + ", internal payroll misses " + capBand.internalMissed + ".");
            out.add("§7Manage it: /merc band (page) · recruit · officer <name> · depose · disband · offers.");
        }
        if (m == null || m.bandId.isBlank()) {
            out.add("§7You sell your sword to no band." + (m != null && m.breachRecords > 0
                    ? " Your record carries " + m.breachRecords + " breach(es) — captains see it; it prices your start, it never bars you." : ""));
            return out;
        }
        var b = store().band(m.bandId);
        out.add("§e" + p.getName() + " — sellsword of " + (b == null ? m.bandId : displayName(b)));
        out.add("§7Rank §f" + m.rank + " §7· standing §f" + (long) m.standing + " §7(calls answered " + m.callsAnswered
                + " · missed " + m.callsMissed + " · battles " + m.battles + " · contracts completed " + m.contractsCompleted + ")");
        var live = b == null ? null : store().liveContractOf(b.id);
        if (live != null) {
            double share = MercenaryMath.memberWageShare(live.perSoldierDay, m.standing, MercenaryMath.Rank.parse(m.rank));
            out.add("§7Current contract: §f" + live.type + " for " + live.hirerName + " §7· your wage share §f" + (long) share
                    + "/day §7· band service flag: §f" + (bandServiceActive(p.getUniqueId()) ? "FLYING" : "down (answer the call: /merc answer)"));
        } else {
            out.add("§7Between contracts — retainer " + (int) (cfg("retainer-fraction", 0.25) * 100) + "% or nothing, as the board states.");
        }
        out.add("§7Standing math is public: +5 a call answered, −" + (long) cfg("call-skip-standing-cost", 10)
                + " a call missed, +3 a battle, +10 a contract completed; " + cfgi("call-skip-discharge-threshold", 3) + " missed calls = discharge.");
        return out;
    }

    public List<String> statusLines() {
        List<String> out = new ArrayList<>();
        long live = store().bands.values().stream().filter(b -> !"DISSOLVED".equals(b.state)).count();
        long onContract = store().contracts.values().stream().filter(MercenaryStore.ContractRec::live).count();
        out.add("ArgutusNpcs mercenaries (§29): bands " + live + " (" + store().bands.size() + " incl. retired), contracts live "
                + onContract + " / " + store().contracts.size() + " total, members " + store().members.size()
                + ", band population " + store().totalBandPopulation() + ", contracted strength " + (long) serverContractedStrength()
                + ", offers pending " + store().offers.stream().filter(o -> "PENDING".equals(o.state)).count() + ".");
        for (var b : store().bands.values()) {
            var c = store().liveContractOf(b.id);
            out.add("· " + displayName(b) + " [" + b.id + "] " + b.state + " · captain " + b.captainName
                    + " · roster " + b.roster.size() + " · purse " + (long) b.purse + " · strength " + (long) bandStrength(b)
                    + (c == null ? "" : " · " + c.id + " " + c.type + " for " + c.hirerName + " (" + c.state + ", missed " + c.missedDays + ")"));
        }
        for (var e : store().employers.values())
            if (e.defaults > 0 || e.totalDebt() > 0)
                out.add("· EMPLOYER " + e.name + ": reputation " + (long) e.reputation + ", defaults " + e.defaults + ", ledger debt " + (long) e.totalDebt());
        return out;
    }

    private MercenaryMath.Candidate candidateOf(MercenaryStore.BandRec b, String key) {
        if (key.startsWith("PLAYER:")) {
            var m = store().members.get(key.substring(7));
            if (m != null) return new MercenaryMath.Candidate(key, true, m.standing,
                    m.callsAnswered * 10.0 + m.battles * 15.0 + m.contractsCompleted * 25.0, m.battles, m.contractsCompleted, m.joinedDay);
            return new MercenaryMath.Candidate(key, true, 50, 0, 0, 0, b.foundedDay);
        }
        String cid = key.substring(4);
        var r = mgr.recordById(cid);
        int battles = b.battles.getOrDefault(cid, 0);
        return new MercenaryMath.Candidate(key, false, 40 + Math.min(50, battles * 5),
                battles * 15.0 + (r == null ? 0 : r.level() * 5.0), battles, 0, r == null ? 0 : r.createdDay());
    }

    public String nameOfKey(MercenaryStore.BandRec b, String key) {
        if (key == null) return "?";
        if (key.startsWith("PLAYER:")) {
            var m = store().members.get(key.substring(7));
            return m != null ? m.name : Bukkit.getOfflinePlayer(UUID.fromString(key.substring(7))).getName();
        }
        if (key.startsWith("NPC:")) {
            var r = mgr.recordById(key.substring(4));
            return r != null ? r.name() : key;
        }
        return key;
    }

    // ------------------------------------------------------------ the daily cycle (§29.2 payroll discipline)

    public void mercenaryDaily() {
        if (!enabled()) return;
        seedBandsIfNeeded();
        formBandFromPool();
        for (MercenaryStore.BandRec b : new ArrayList<>(store().bands.values())) {
            if ("DISSOLVED".equals(b.state)) continue;
            reconcileDeaths(b);
            checkSuccession(b);
            var viability = MercenaryMath.bandViability(
                    b.roster.size() + store().membersOf(b.id).size(),
                    captainAlive(b), !MercenaryMath.captainSuccessor(candidatesOf(b)).isEmpty(),
                    cfgi("roster-floor", 3));
            if (!viability.viable()) { dissolveBand(b, viability.reason()); continue; }
            if ("REFITTING".equals(b.state)) b.state = "AVAILABLE";
            growthRecruit(b);
        }
        for (MercenaryStore.ContractRec c : new ArrayList<>(store().contracts.values()))
            if (c.live()) contractDaily(c);
        // §29.11 earning: a live FLEET contract accrues one sea-service day per roster per day; land contracts mark the land record.
        for (MercenaryStore.ContractRec c : new ArrayList<>(store().contracts.values())) {
            if (!c.live()) continue;
            var bb = store().band(c.bandId);
            if (bb == null) continue;
            if ("FLEET".equals(c.group)) mgr.recordSeaService(bb.id, 1);
            else bb.hasLandRecord = true;
        }
        for (MercenaryStore.BandRec b : new ArrayList<>(store().bands.values()))
            if (!"DISSOLVED".equals(b.state) && store().liveContractOf(b.id) == null) internalPayroll(b);
        directorHiringDaily();
        // Offers to player captains expire after the config window.
        for (var o : store().offers)
            if ("PENDING".equals(o.state) && day() - o.day > cfgi("offer-expiry-days", 3)) o.state = "EXPIRED";
    }

    private List<MercenaryMath.Candidate> candidatesOf(MercenaryStore.BandRec b) {
        List<MercenaryMath.Candidate> out = new ArrayList<>();
        for (String cid : b.roster) out.add(candidateOf(b, "NPC:" + cid));
        for (MercenaryStore.MemberRec m : store().membersOf(b.id)) out.add(candidateOf(b, "PLAYER:" + m.player));
        return out;
    }

    private boolean captainAlive(MercenaryStore.BandRec b) {
        if (b.captainKey.startsWith("NPC:")) {
            var r = mgr.recordById(b.captainKey.substring(4));
            return r != null && r.state() != NpcState.DEAD && r.state() != NpcState.QUIT;
        }
        return b.captainKey.startsWith("PLAYER:"); // a player captain is "alive" while they hold the sword; inactivity runs the regency mirror
    }

    private void reconcileDeaths(MercenaryStore.BandRec b) {
        for (String cid : new ArrayList<>(b.roster)) {
            var r = mgr.recordById(cid);
            if (r == null) { b.roster.remove(cid); continue; }
            // Band citizens age on the mercenary cycle (the main citizen loop skips BAND-owned records);
            // past life expectancy the reaper rolls exactly as for any citizen, through the standard pipeline.
            if (r.state() != NpcState.DEAD && r.state() != NpcState.QUIT) {
                r.setAgeDays(r.ageDays() + 1);
                if (r.ageDays() > com.argutus.npcs.logic.GenerationMath.lifeExpectancyDays(
                        mgr.plugin().getConfig().getDouble("generations.life-expectancy-days", 90), r.health())
                        && mgr.rng().nextDouble() < 0.25) {
                    mgr.dieNaturally(r, "died of old age at " + r.ageDays() + " days, a sword of " + b.name);
                }
            }
            if (r.state() == NpcState.QUIT) { b.roster.remove(cid); b.ranks.remove(cid); continue; } // struck out / scattered
            if (r.state() != NpcState.DEAD) continue;
            b.roster.remove(cid); b.ranks.remove(cid); b.battles.remove(cid);
            b.casualties++;
            boolean wasCaptain = b.captainKey.equals("NPC:" + cid);
            var live = store().liveContractOf(b.id);
            if (live != null && "FACTION".equals(live.hirerKind)) {
                double amount = MercenaryMath.exhaustionWeight(wasCaptain ? "MERCENARY_CAPTAIN" : "MERCENARY_SOLDIER",
                        cfg("exhaustion-casualty-weight", 0.25));
                store().crownLedger.add(live.hirerId + "|" + amount + "|" + day() + "|" + b.name + " casualty under " + live.id);
            }
            // Funeral share: no kin -> the captain's purse funds it (§29.1), when the captain is a citizen with a purse.
            boolean hasKin = false;
            for (NpcRecord o : mgr.records())
                if (cid.equals(o.parentA()) || cid.equals(o.parentB())) { hasKin = true; break; }
            if (!hasKin && b.captainKey.startsWith("NPC:") && !wasCaptain) {
                var cap = mgr.recordById(b.captainKey.substring(4));
                double funeral = mgr.plugin().getConfig().getDouble("death.funeral-cost", 10);
                if (cap != null && cap.purseBalance() >= funeral) {
                    cap.setPurseBalance(cap.purseBalance() - funeral);
                    b.purse = Math.round((b.purse + funeral) * 100.0) / 100.0;
                    logBand(b, "Captain " + cap.name() + "'s purse funded the funeral share for " + r.name() + " (no kin).");
                }
            }
            logBand(b, r.name() + " is dead — a real citizen death, settled by the standard pipeline; the band is the crew.");
            mgr.postEvent("MERC_CASUALTY", r.name() + " of " + displayName(b) + " has fallen. The muster point keeps the name.");
        }
    }

    private void checkSuccession(MercenaryStore.BandRec b) {
        // Player-captain inactivity: the senior veteran holds the band as acting captain (§29.6 regency mirror).
        if (b.captainKey.startsWith("PLAYER:")) {
            Player p = Bukkit.getPlayer(UUID.fromString(b.captainKey.substring(7)));
            if (p != null) b.captainLastActiveDay = day();
            if (day() - b.captainLastActiveDay >= cfgi("captain-absence-days", 7) && b.actingCaptain.isBlank()
                    && !b.roster.isEmpty()) {
                String senior = b.roster.get(0);
                int best = -1;
                for (String cid : b.roster) { int bt = b.battles.getOrDefault(cid, 0); if (bt > best) { best = bt; senior = cid; } }
                b.actingCaptain = senior;
                var r = mgr.recordById(senior);
                logBand(b, "The captain is absent " + (day() - b.captainLastActiveDay) + " days — " + (r == null ? senior : r.name())
                        + " holds the band as acting captain. Rosters outlive captains.");
            }
            if (p != null) b.actingCaptain = "";
            return;
        }
        if (captainAlive(b)) return;
        // Citizen captain dead/gone: the sword is offered by the ONE list (§29.8 captainSuccessor).
        List<String> order = MercenaryMath.captainSuccessor(candidatesOf(b));
        if (order.isEmpty()) return; // viability dissolves the band
        String next = order.get(0);
        if (next.startsWith("NPC:")) {
            b.captainKey = next;
            b.captainName = nameOfKey(b, next);
            b.captainOfferTo = "";
            b.actingCaptain = "";
            logBand(b, "Captaincy passes to " + b.captainName + " by the contribution record.");
            mgr.postEvent("MERC_CAPTAINCY", displayName(b) + ": the sword passes to " + b.captainName + ".");
        } else {
            b.captainOfferTo = next;
            if (!b.roster.isEmpty()) b.actingCaptain = b.roster.get(0);
            var m = store().members.get(next.substring(7));
            if (m != null) { m.loginNotice = true; }
            Player p = Bukkit.getPlayer(UUID.fromString(next.substring(7)));
            if (p != null) p.sendMessage("§eThe sword of " + b.name + " is offered to YOU — highest standing in the record. /merc accept-captain takes it; the band endures meanwhile under its acting captain.");
            logBand(b, "The sword is offered to " + nameOfKey(b, next) + " (a player) by the one list — no thumb on the scale.");
        }
    }

    /** A player accepts an offered captaincy (§29.6: contracts are then signed personally). */
    public String acceptCaptaincy(Player p) {
        for (MercenaryStore.BandRec b : store().bands.values()) {
            if (!b.captainOfferTo.equals("PLAYER:" + p.getUniqueId())) continue;
            b.captainKey = "PLAYER:" + p.getUniqueId();
            b.captainName = p.getName();
            b.captainOfferTo = "";
            b.actingCaptain = "";
            b.captainLastActiveDay = day();
            var m = store().members.get(p.getUniqueId().toString());
            if (m != null) { store().members.remove(m.player); } // the captain is not also a rank-and-file member row
            logBand(b, p.getName() + " takes the sword — a player captains " + b.name + " now; offers arrive as proposals, captain-math as advice.");
            mgr.postEvent("MERC_CAPTAINCY", "A player takes the sword: " + p.getName() + " now captains " + displayName(b) + ".");
            mgr.save();
            return null;
        }
        return "No captaincy is offered to you.";
    }

    private void dissolveBand(MercenaryStore.BandRec b, String reason) {
        for (String cid : new ArrayList<>(b.roster)) {
            var r = mgr.recordById(cid);
            if (r != null && r.state() != NpcState.DEAD) scatterCitizen(r);
        }
        b.roster.clear();
        for (MercenaryStore.MemberRec m : new ArrayList<>(store().membersOf(b.id))) {
            Player mp = Bukkit.getPlayer(UUID.fromString(m.player));
            if (mp != null) mp.sendMessage("§e" + b.name + " has dissolved (" + reason + ") — you are released clean, standing intact.");
            store().members.remove(m.player);
        }
        b.state = "DISSOLVED";
        logBand(b, "DISSOLVED: " + reason + " Soldiers scatter to the migrant pool; the name retires.");
        mgr.postEvent("MERC_DESTRUCTION", displayName(b) + " is destroyed — " + reason + " The Annals take the name.");
    }

    private void growthRecruit(MercenaryStore.BandRec b) {
        if (!"NPC".equals(b.kind) || store().liveContractOf(b.id) != null) return;
        int target = cfgi("size-skirmish-max", 8);
        if (b.roster.size() >= target) return;
        if (store().totalBandPopulation() >= cfgi("server-band-population-cap", 60)) return;
        int serverNpcs = 0;
        for (NpcRecord r : mgr.records()) if (r.state() != NpcState.DEAD && r.state() != NpcState.QUIT) serverNpcs++;
        if (serverNpcs >= mgr.plugin().getConfig().getInt("caps.npcs-per-server", 80)) return;
        // Growth draws from the factionless veteran/migrant pool between contracts (§29.1).
        createBandCitizen(b, "PRIVATE", 2 + mgr.rng().nextInt(3), mgr.rng().nextInt(3), false);
        logBand(b, "Recruited from the veteran/migrant pool between contracts.");
    }

    private Hirer hirerOf(MercenaryStore.ContractRec c) {
        String key = switch (c.hirerKind) {
            case "FACTION" -> NpcManager.factionKey(UUID.fromString(c.hirerId));
            case "COMPANY" -> NpcManager.companyKey(UUID.fromString(c.hirerId));
            default -> NpcManager.playerKey(UUID.fromString(c.hirerId));
        };
        return new Hirer(c.hirerKind, c.hirerId, c.hirerName, key);
    }

    private void contractDaily(MercenaryStore.ContractRec c) {
        var b = store().band(c.bandId);
        if (b == null) { c.state = "VOID"; c.endedBy = "system"; c.endHow = "band record gone"; return; }
        c.daysServed++;
        // War-party travel resolves on the transport abstraction (days by route).
        if ("TRAVELING".equals(c.partyState)) {
            c.travelDaysLeft--;
            if (c.travelDaysLeft <= 0) {
                c.partyState = "DEPLOYED";
                c.partyLocation = c.targetName;
                if ("FIELD_SERVICE".equals(c.type)) {
                    b.battlesFought++;
                    for (String cid : b.roster) b.battles.merge(cid, 1, Integer::sum);
                    for (MercenaryStore.MemberRec m : store().membersOf(b.id))
                        if (c.id.equals(m.serviceContract)) {
                            m.battles++;
                            m.standing = MercenaryMath.standingStep(m.standing, MercenaryMath.MemberEvent.BATTLE_PRESENT, cfg("call-skip-standing-cost", 10));
                        }
                    logBand(b, "The party reaches " + c.targetName + " and fights under " + c.hirerName + "'s ROE (" + c.roe + ") — command responsibility is the hirer's.");
                }
            }
        }
        // Call discipline resolves on the first full day: unanswered calls cost standing; a pattern discharges (§29.6).
        if (c.daysServed == 1) resolveCallSkips(b, c);
        if (c.daysServed > c.termDays) {
            c.state = "COMPLETED";
            c.endedBy = "term";
            c.endHow = "honored to term";
            b.honored++;
            var emp = store().employer(hirerOf(c).employerKey(), c.hirerName, cfg("employer-start-reputation", 50));
            emp.honored++;
            emp.reputation = MercenaryMath.employerReputationStep(emp.reputation, MercenaryMath.EmployerEvent.CONTRACT_HONORED);
            emp.log.add("day " + day() + ": contract " + c.id + " with " + b.name + " honored to term.");
            updateEpithet(b);
            endContractSideEffects(b, c, true);
            return;
        }
        Hirer h = hirerOf(c);
        boolean paid = hirerWithdraw(h, c.dailyWage);
        var step = MercenaryMath.payrollStep(MercenaryMath.ContractState.valueOf(c.state), paid, c.missedDays, c.dailyWage);
        c.missedDays = step.missedDays();
        if (paid) {
            c.state = "ACTIVE";
            b.purse = Math.round((b.purse + c.dailyWage) * 100.0) / 100.0;
            distributeContractPay(b, c);
            return;
        }
        c.state = step.next().name();
        var emp = store().employer(h.employerKey(), c.hirerName, cfg("employer-start-reputation", 50));
        if (step.next() == MercenaryMath.ContractState.WARNING) {
            emp.log.add("day " + day() + ": MISSED PAYDAY on " + c.id + " (" + b.name + ") — WARNING. One more miss and they leave.");
            notifyHirer(h, "§cPAYROLL WARNING: §e" + b.name + " was not paid today on contract " + c.id
                    + ". The band holds position but takes no new orders. A second consecutive miss VOIDS the contract and the owed wages become a ledger debt on your public employer record.");
            logBand(b, "Payday missed by " + c.hirerName + " — WARNING. The band holds position, takes no new orders.");
        } else if (step.next() == MercenaryMath.ContractState.VOID) {
            emp.debts.add(b.id + "|" + step.debtAccrued() + "|" + day() + "|voided contract " + c.id + " wages");
            emp.defaults++;
            emp.reputation = MercenaryMath.employerReputationStep(emp.reputation, MercenaryMath.EmployerEvent.VOIDED_ON_HIRER);
            emp.log.add("day " + day() + ": DEFAULTED on " + c.id + " — " + b.name + " departed under safe conduct; debt " + (long) step.debtAccrued() + " on this record.");
            b.defaultsSuffered++;
            c.endedBy = c.hirerName;
            c.endHow = "VOID — unpaid, band departed under safe conduct";
            notifyHirer(h, "§cCONTRACT VOID: §e" + b.name + " departs for its muster point under safe conduct. Owed wages ("
                    + (long) step.debtAccrued() + ") are now a collectible ledger debt on your employer record, and bands will quote you worse — or refuse you.");
            logBand(b, "UNPAID = THEY LEAVE: " + c.hirerName + " missed a second payday. The band departs under safe conduct; the debt stands.");
            mgr.postEvent("MERC_DEFAULT", c.hirerName + " stiffed " + displayName(b) + " — the band departed unpaid, debt " + (long) step.debtAccrued() + " on the public employer record.");
            endContractSideEffects(b, c, false);
        }
    }

    private void resolveCallSkips(MercenaryStore.BandRec b, MercenaryStore.ContractRec c) {
        for (MercenaryStore.MemberRec m : store().membersOf(b.id)) {
            if (!c.id.equals(m.callContract) || m.callAnswered) continue;
            m.callContract = "";
            m.callsMissed++;
            m.standing = MercenaryMath.standingStep(m.standing, MercenaryMath.MemberEvent.CALL_MISSED, cfg("call-skip-standing-cost", 10));
            Player p = Bukkit.getPlayer(UUID.fromString(m.player));
            if (p != null) p.sendMessage("§eYou skipped the call of " + b.name + " (" + c.id + ") — standing now " + (long) m.standing
                    + ". Calls are invitations; the cost is standing, never your person.");
            if (MercenaryMath.dischargeDue(m.callsMissed, cfgi("call-skip-discharge-threshold", 3))) {
                store().members.remove(m.player);
                var tomb = new MercenaryStore.MemberRec();
                tomb.player = m.player; tomb.name = m.name; tomb.breachRecords = m.breachRecords;
                store().members.put(tomb.player, tomb);
                logBand(b, m.name + " discharged for a pattern of skipped calls — a record, not a punishment; they may sell their sword elsewhere.");
                if (p != null) p.sendMessage("§cThe captain of " + b.name + " struck your name: a pattern of skipped calls is a discharge.");
            }
        }
    }

    /** The captain distributes to the roster as paymaster: citizens first (their §4 wage), then member shares; the captain draws last. */
    private void distributeContractPay(MercenaryStore.BandRec b, MercenaryStore.ContractRec c) {
        for (String cid : b.roster) {
            var r = mgr.recordById(cid);
            if (r == null || r.state() == NpcState.DEAD || r.state() == NpcState.QUIT) continue;
            double wage = Math.max(0, r.wage());
            if (b.purse >= wage) {
                b.purse = Math.round((b.purse - wage) * 100.0) / 100.0;
                r.setPurseBalance(r.purseBalance() + wage);
                r.setUnpaidDays(0);
                if (r.state() == NpcState.ON_STRIKE || r.state() == NpcState.UNPAID_WARNING) r.setState(NpcState.ACTIVE);
            }
            drawBandFood(r, b);
        }
        for (MercenaryStore.MemberRec m : store().membersOf(b.id)) {
            double share = MercenaryMath.memberWageShare(c.perSoldierDay, m.standing, MercenaryMath.Rank.parse(m.rank));
            if (share > 0 && b.purse >= share && mgr.economy() != null) {
                b.purse = Math.round((b.purse - share) * 100.0) / 100.0;
                mgr.economy().depositPlayer(Bukkit.getOfflinePlayer(UUID.fromString(m.player)), share);
            }
        }
    }

    /** Between contracts the band pays its own roster from its purse (§29.10 internal law): retainer wages, §4.5 discipline on misses. */
    private void internalPayroll(MercenaryStore.BandRec b) {
        double retainer = cfg("retainer-fraction", 0.25);
        boolean allPaid = true;
        for (String cid : new ArrayList<>(b.roster)) {
            var r = mgr.recordById(cid);
            if (r == null || r.state() == NpcState.DEAD || r.state() == NpcState.QUIT || r.state() == NpcState.PRISONER) continue;
            // Aging runs once daily in reconcileDeaths for every band citizen — not here (no double-aging).
            double wage = Math.round(Math.max(0, r.wage()) * retainer * 100.0) / 100.0;
            boolean paid = b.purse >= wage;
            if (paid) {
                b.purse = Math.round((b.purse - wage) * 100.0) / 100.0;
                r.setPurseBalance(r.purseBalance() + wage);
            }
            boolean fed = drawBandFood(r, b);
            if (paid && fed) {
                r.setUnpaidDays(0);
                if (r.state() == NpcState.ON_STRIKE || r.state() == NpcState.UNPAID_WARNING) r.setState(NpcState.ACTIVE);
            } else {
                allPaid = false;
                int unpaid = r.unpaidDays() + 1;
                r.setUnpaidDays(unpaid);
                NpcState st = StrikeMath.stateForUnpaidDays(unpaid,
                        mgr.plugin().getConfig().getInt("workers.unpaid-warning-days", 1),
                        mgr.plugin().getConfig().getInt("workers.unpaid-strike-days", 2),
                        mgr.plugin().getConfig().getInt("workers.unpaid-quit-days", 3),
                        com.argutus.npcs.logic.Traits.byName(r.trait()));
                r.setState(st);
                if (st == NpcState.QUIT) {
                    if (!mgr.tryMigrate(r, "band payroll failed")) {
                        scatterCitizen(r);
                        logBand(b, r.name() + " quit the band unpaid and scattered to the migrant pool.");
                    }
                }
            }
        }
        // Player members: retainer share or nothing — the board said which, in advance (§29.6).
        for (MercenaryStore.MemberRec m : store().membersOf(b.id)) {
            double share = MercenaryMath.memberWageShare(cfg("base-wage-per-soldier-day", 10), m.standing, MercenaryMath.Rank.parse(m.rank)) * retainer;
            if (share > 0 && b.purse >= share && mgr.economy() != null) {
                b.purse = Math.round((b.purse - share) * 100.0) / 100.0;
                mgr.economy().depositPlayer(Bukkit.getOfflinePlayer(UUID.fromString(m.player)), share);
            }
        }
        if (allPaid) { b.internalMissed = 0; return; }
        b.internalMissed++;
        if (b.internalMissed == 1) {
            logBand(b, "Internal payroll missed — WARNING to the captain: unpaid swords leave, whoever holds the charter.");
            notifyCaptain(b, "§cBAND PAYROLL WARNING: §eyour roster went unpaid today. A second miss releases your player members WITHOUT breach and your citizens strike/quit (§4.5).");
        } else if (b.internalMissed >= 2) {
            // The band defaulted, not them: player members are released WITHOUT breach (§29.10).
            for (MercenaryStore.MemberRec m : new ArrayList<>(store().membersOf(b.id))) {
                Player mp = Bukkit.getPlayer(UUID.fromString(m.player));
                if (mp != null) mp.sendMessage("§e" + b.name + " cannot make payroll — you are released WITHOUT breach. The band defaulted, not you.");
                var tomb = new MercenaryStore.MemberRec();
                tomb.player = m.player; tomb.name = m.name; tomb.breachRecords = m.breachRecords;
                store().members.remove(m.player);
                store().members.put(tomb.player, tomb);
            }
            logBand(b, "Internal payroll VOID: player members released without breach; citizen discipline runs its §4.5 course.");
            b.internalMissed = 0;
        }
    }

    private void updateEpithet(MercenaryStore.BandRec b) {
        String e = MercenaryMath.epithetFor(b.honored, b.battlesFought, b.casualties, b.defaultsSuffered);
        if (!e.isBlank() && !e.equals(b.epithet)) {
            boolean first = b.epithet.isBlank();
            b.epithet = e;
            logBand(b, "Epithet earned from the record: " + e + ".");
            if (first) mgr.postEvent("MERC_EPITHET", b.name + " earns its first epithet — " + e + ". The gazette writes it down.");
        }
    }

    private void notifyHirer(Hirer h, String msg) {
        if ("FACTION".equals(h.kind()) && mgr.factions().available()) {
            var f = mgr.factions().byId(UUID.fromString(h.id()));
            if (f != null && f.leader() != null) {
                Player p = Bukkit.getPlayer(f.leader());
                if (p != null) p.sendMessage(msg);
            }
        } else if ("PLAYER".equals(h.kind())) {
            Player p = Bukkit.getPlayer(UUID.fromString(h.id()));
            if (p != null) p.sendMessage(msg);
        } else if ("COMPANY".equals(h.kind()) && mgr.companies().available()) {
            var co = mgr.companies().byId(UUID.fromString(h.id()));
            if (co != null) { Player p = Bukkit.getPlayer(co.ceo()); if (p != null) p.sendMessage(msg); }
        }
    }

    // ------------------------------------------------------------ Director hiring (§29.5 — the symmetry, kept honest)

    private void directorHiringDaily() {
        if (!mgr.factions().available()) return;
        // NPC factions: defensive/garrison hiring is FREE within budget + reserve discipline.
        for (var entry : new ArrayList<>(mgr.phase9().npcFactions.values())) {
            if (entry.factionId.startsWith("shadow:")) continue;
            var f = mgr.factions().byId(UUID.fromString(entry.factionId));
            if (f == null) continue;
            Hirer h = factionHirer(f);
            boolean hasGarrison = false;
            for (var c : store().contracts.values())
                if (c.live() && "FACTION".equals(c.hirerKind) && c.hirerId.equals(f.id().toString())) { hasGarrison = true; break; }
            if (hasGarrison) continue;
            var claims = mgr.factions().claimKeys(f.id());
            if (claims.isEmpty()) continue;
            double reserve = f.treasuryBalance() * mgr.handicap().reserveRatio();
            MercenaryStore.BandRec best = null;
            MercenaryMath.Quote bestQuote = null;
            for (var b : store().bands.values()) {
                if ("DISSOLVED".equals(b.state) || store().liveContractOf(b.id) != null) continue;
                var q = quoteFor(b, MercenaryMath.ContractType.GARRISON, cfgi("director-garrison-term-days", 7), h.employerKey(), h.name());
                if (q.termTotal() <= f.treasuryBalance() - reserve && (bestQuote == null || q.termTotal() < bestQuote.termTotal())) { best = b; bestQuote = q; }
            }
            if (best == null) continue;
            String err = hireBand(h, best, MercenaryMath.ContractType.GARRISON, cfgi("director-garrison-term-days", 7),
                    claims.get(0), claims.get(0), "SOLDIERS_ONLY", "DIRECTOR");
            com.argutus.npcs.store.NpcFactionStore.logFaction(entry, day(),
                    err == null ? "Director hired " + best.name + " for garrison duty (" + (long) bestQuote.termTotal() + " over the term) — defensive hiring inside reserve discipline."
                            : "Director weighed a garrison hire and declined: " + err);
        }
        // Player-faction Directors per mandate (§25.7): ADVISOR proposes, STEWARD signs defensive within cap, VICEROY may sign field service within cap.
        for (var f : mgr.factions().allFactions()) {
            if (mgr.phase9().isNpcFaction(f.id().toString())) continue;
            var de = mgr.phase9().directorFor(f.id().toString());
            if (de.mandate == com.argutus.npcs.logic.FactionDirectorMath.Mandate.OFF) continue;
            Hirer h = factionHirer(f);
            boolean hasLive = false;
            for (var c : store().contracts.values())
                if (c.live() && "FACTION".equals(c.hirerKind) && c.hirerId.equals(f.id().toString())) { hasLive = true; break; }
            if (hasLive) continue;
            MercenaryStore.BandRec best = null;
            MercenaryMath.Quote bestQuote = null;
            for (var b : store().bands.values()) {
                if ("DISSOLVED".equals(b.state) || store().liveContractOf(b.id) != null) continue;
                var q = quoteFor(b, MercenaryMath.ContractType.GARRISON, cfgi("director-garrison-term-days", 7), h.employerKey(), h.name());
                if (bestQuote == null || q.termTotal() < bestQuote.termTotal()) { best = b; bestQuote = q; }
            }
            if (best == null || bestQuote == null) continue;
            if (de.mandate == com.argutus.npcs.logic.FactionDirectorMath.Mandate.ADVISOR) {
                de.briefing.add("Director advises: hire " + best.name + " for garrison duty — quote " + (long) bestQuote.termTotal()
                        + " over " + cfgi("director-garrison-term-days", 7) + " days. ADVISOR proposes; the leader signs.");
                continue;
            }
            double cap = Math.min(de.actionCap, de.dailyBudgetCap);
            if (bestQuote.signing() > cap || bestQuote.termTotal() > de.stateCompanyBudgetCap + cap) continue;
            var claims = mgr.factions().claimKeys(f.id());
            if (claims.isEmpty()) continue;
            String err = hireBand(h, best, MercenaryMath.ContractType.GARRISON, cfgi("director-garrison-term-days", 7),
                    claims.get(0), claims.get(0), "SOLDIERS_ONLY", "DIRECTOR:" + de.mandate);
            if (err == null) com.argutus.npcs.store.NpcFactionStore.logActivity(de, day(), "MERC_HIRE", bestQuote.signing(),
                    "Director (" + de.mandate + ") signed " + best.name + " to a garrison contract within the mandate budget cap.", "-", "-");
        }
    }

    // ------------------------------------------------------------ login notices (calls + captain offers + payroll warnings)

    public List<String> loginNotices(Player p) {
        List<String> out = new ArrayList<>();
        var m = store().members.get(p.getUniqueId().toString());
        var capBand = bandCaptainedBy(p);
        if (capBand != null) capBand.captainLastActiveDay = day();
        if (m != null && m.loginNotice) {
            m.loginNotice = false;
            if (!m.callContract.isBlank()) {
                var c = store().contract(m.callContract);
                var b = store().band(m.bandId);
                if (c != null && b != null && c.live()) out.add(callText(b, c));
            }
        }
        for (MercenaryStore.BandRec b : store().bands.values())
            if (b.captainOfferTo.equals("PLAYER:" + p.getUniqueId()))
                out.add("§eThe sword of " + b.name + " is offered to you — /merc accept-captain.");
        if (capBand != null) {
            long pending = store().offers.stream().filter(o -> o.bandId.equals(capBand.id) && "PENDING".equals(o.state)).count();
            if (pending > 0) out.add("§eYour band " + capBand.name + " has " + pending + " contract offer(s) waiting — /merc offers.");
            if (capBand.internalMissed > 0) out.add("§cYour band " + capBand.name + " missed payroll — the roster's patience is one day deep.");
        }
        return out;
    }
}
