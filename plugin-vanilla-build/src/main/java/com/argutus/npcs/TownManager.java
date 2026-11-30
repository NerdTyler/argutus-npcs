package com.argutus.npcs;

import com.argutus.npcs.build.BuildEngine;
import com.argutus.npcs.hook.FactionsHook;
import com.argutus.npcs.logic.AnnexMath;
import com.argutus.npcs.logic.ElectionMath;
import com.argutus.npcs.logic.ExplorationMath;
import com.argutus.npcs.logic.FactionDirectorMath;
import com.argutus.npcs.logic.LocRef;
import com.argutus.npcs.logic.NpcTownNameMath;
import com.argutus.npcs.logic.PopulationTiers;
import com.argutus.npcs.logic.TownMath;
import com.argutus.npcs.logic.TownNameMath;
import com.argutus.npcs.model.NpcKind;
import com.argutus.npcs.model.NpcRecord;
import com.argutus.npcs.model.NpcRole;
import com.argutus.npcs.model.NpcState;
import com.argutus.npcs.model.OwnerType;
import com.argutus.npcs.model.Town;
import com.argutus.npcs.store.NpcFactionStore;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.*;

/**
 * Multiple towns per faction (SPEC §36, Tyler ruling 2026-11-28).
 * Owns: capital synthesis/migration, town founding + dissolution,
 * citizen town assignment, mayors (appointment / election /
 * scoreboard / none — by government), exploration parties, the
 * per-town Director build pass, and NPC-faction town founding.
 * All rules live in the pure logic classes (TownMath /
 * ElectionMath / ExplorationMath); this class is the runtime glue.
 */
public final class TownManager {
    private final NpcManager manager;

    public TownManager(NpcManager manager) { this.manager = manager; }

    // ------------------------------------------------------------ config

    public boolean enabled() { return manager.plugin().getConfig().getBoolean("towns.enabled", true); }
    private double charterCost() { return manager.plugin().getConfig().getDouble("towns.charter-cost", 500); }
    private int citizensPerTown() { return manager.plugin().getConfig().getInt("towns.citizens-per-town", 20); }
    private int termDays() { return manager.plugin().getConfig().getInt("towns.election-term-days", 7); }
    private int windowDays() { return manager.plugin().getConfig().getInt("towns.election-window-days", 1); }
    private int vacancyFillDays() { return manager.plugin().getConfig().getInt("towns.vacancy-fill-days", 1); }
    private double oligarchyPurse() { return manager.plugin().getConfig().getDouble("towns.oligarchy-candidacy-purse", 250); }
    private int minGuards() { return manager.plugin().getConfig().getInt("towns.exploration.min-guards", 2); }
    private int settlersCount() { return manager.plugin().getConfig().getInt("towns.exploration.settlers", 5); }
    private int foodPerMember() { return manager.plugin().getConfig().getInt("towns.exploration.food-per-member", 3); }
    private double contiguousBlocks() { return manager.plugin().getConfig().getDouble("towns.exploration.contiguous-blocks", 32); }
    private double blocksPerDay() { return manager.plugin().getConfig().getDouble("towns.exploration.blocks-per-day", 100); }

    private long day() { return manager.town().dayIndex; }
    private NpcFactionStore phase9() { return manager.phase9(); }

    // ------------------------------------------------------------ identity / lookup

    /** The store key a town's chests/plot live under: the capital reuses the faction key (zero migration). */
    public static String storeKey(Town t) {
        return t.capital ? NpcManager.factionKey(UUID.fromString(t.factionId))
                : NpcManager.factionKey(UUID.fromString(t.factionId)) + "@" + t.id;
    }

    public Map<String, String> storeFor(Town t) { return manager.town().storeFor(storeKey(t)); }

    /** The Director book of a town: the capital's is the faction DirectorEntry; other towns have their own. */
    public NpcFactionStore.DirectorEntry directorFor(Town t) {
        return t.capital ? phase9().directorFor(t.factionId) : phase9().townDirectorFor(t.factionId, t.id);
    }

    // ------------------------------------------------------------ §44 Faction AI switch (per town)

    /** §44 (1.5.9): a town's AI switch read — a null town (towns off / record not yet synthesised) reads ON, the pre-1.5.9 behaviour. */
    public boolean townAiEnabled(Town t) { return t == null || t.aiEnabled; }

    /** §44: the CAPITAL town's switch — the fallback for every Director decision that anchors on no town of its own (claims, companies, faction-seated steps). */
    public boolean capitalAiEnabled(UUID factionId) {
        return townAiEnabled(manager.town().capitalOf(factionId.toString()));
    }

    /** §44: the switch of the town a citizen belongs to (blank assignment = the capital). */
    public boolean citizenTownAiEnabled(NpcRecord r) {
        return townAiEnabled(townById(effectiveTownId(r)));
    }

    /**
     * §44: flip ONE town's AI switch. The town's Director mandate is
     * NOT touched — OFF silences decisions for this town only, ON
     * resumes them. The flip is written to the faction's Director log
     * with the town's name. Returns an error string, or null.
     * §67 addendum 3 (1.5.28, FA-2): the FACTION-LEADER gate the text
     * leg always enforced (/npc director ai) lives HERE, at the one
     * write path — the TownHub button rendered under it, and a stale
     * panel can no longer flip a switch the text door would refuse.
     */
    public String setTownAi(Town t, FactionsHook.FactionInfo f, UUID actor, boolean on, String actorName) {
        if (!isLeader(f, actor)) return "Only the faction leader flips a town's AI switch.";
        return applyTownAi(t, on, actorName);
    }

    /**
     * §67 addendum 3 (1.5.28, FA-2): the admin path of /npc director
     * ai — flipping ANOTHER faction's town. Its gate is the
     * argutusnpcs.admin permission, judged at execution in the
     * command (the only place a CommandSender exists; console has
     * no faction role to judge here). Named so the ungated write is
     * never reachable by accident from a player surface.
     */
    public String setTownAiAsAdmin(Town t, boolean on, String actorName) {
        return applyTownAi(t, on, actorName);
    }

    private String applyTownAi(Town t, boolean on, String actorName) {
        if (t.aiEnabled == on) return "Faction AI is already " + (on ? "ON" : "OFF") + " for " + t.name + ".";
        t.aiEnabled = on;
        var f = manager.factions().available() ? manager.factions().byId(UUID.fromString(t.factionId)) : null;
        if (f != null) logDirector(f, "AI_TOGGLE", 0,
                "Faction AI turned " + (on ? "ON" : "OFF") + " for " + t.name + " by " + actorName + ".");
        manager.save();
        return null;
    }

    /** A record's effective town id: blank reads as the capital (whose id IS the faction id). */
    public static String effectiveTownId(NpcRecord r) {
        return r.townId().isBlank() ? r.ownerId() : r.townId();
    }

    public List<Town> townsOf(UUID factionId) { return manager.town().townsOf(factionId.toString()); }
    public Town townById(String townId) { return manager.town().townById(townId); }

    /** Find a town of a faction by name (case-insensitive, partial ok) — command/GUI resolution. */
    public Town townByName(UUID factionId, String name) {
        if (name == null) return null;
        Town partial = null;
        for (Town t : townsOf(factionId)) {
            if (t.name.equalsIgnoreCase(name)) return t;
            if (partial == null && t.name.toLowerCase().contains(name.toLowerCase())) partial = t;
        }
        return partial;
    }

    public Town capitalOf(UUID factionId) {
        Town t = manager.town().capitalOf(factionId.toString());
        return t != null ? t : ensureCapital(factionId);
    }

    // ------------------------------------------------------------ §48 town naming

    /** Every live (non-dissolved) town name on the server, optionally skipping one town — the §48 uniqueness field. */
    public List<String> allTownNames(Town exclude) {
        List<String> out = new ArrayList<>();
        for (Town t : manager.town().towns) {
            if (t.dissolved || t == exclude) continue;
            out.add(t.name);
        }
        return out;
    }

    /**
     * §48: judge a PROPOSED town name — TownNameMath validity first,
     * then server-wide uniqueness (excluding `exclude`, the town
     * being renamed). Returns the exact refusal, or null when the
     * (normalised) name may be used. Pure refusal: no charge, no
     * state change ever happens behind a non-null return.
     */
    public String townNameError(String rawName, Town exclude) {
        String n = TownNameMath.normalize(rawName);
        return switch (TownNameMath.validate(n)) {
            case OK -> TownNameMath.collides(n, allTownNames(exclude))
                    ? "A town named '" + n + "' already exists — town names are unique across the whole server."
                    : null;
            case TOO_SHORT -> "A town name is required (at least " + TownNameMath.MIN_LENGTH + " characters) — give the town a name.";
            case TOO_LONG -> "Town names are at most " + TownNameMath.MAX_LENGTH + " characters — '" + n + "' is " + n.length() + ".";
            case BAD_CHARS -> "Town names may only use letters, numbers, spaces, hyphens, apostrophes and periods.";
            case NO_LETTER -> "A town name must contain at least one letter.";
        };
    }

    /**
     * §48: rename a town (the CAPITAL included — that is the point:
     * capitals get names distinct from their faction). Validation +
     * uniqueness bind exactly as at founding. On success the rename
     * is written to the faction's Director book and posted as an
     * event, like a founding. Returns an error string, or null.
     * §67 addendum 7 (1.5.32, audit-fix NEW-B): the FACTION-LEADER
     * gate lives HERE, at the one write path — the FA-2 placement
     * setTownAi/setMandateCap already use. Both legs always checked
     * it at their edges (the command's usage gate, the hub's render
     * gate); the manager is now the gate of record, so no future
     * caller inherits an ungated rename.
     */
    public String renameTown(Town t, FactionsHook.FactionInfo f, UUID actor, String rawNewName, String actorName) {
        if (!isLeader(f, actor)) return "Only the faction leader renames towns.";
        String err = townNameError(rawNewName, t);
        if (err != null) return err;
        String newName = TownNameMath.normalize(rawNewName);
        if (TownNameMath.sameName(newName, t.name)) return t.name + " is already named '" + newName + "'.";
        String oldName = t.name;
        t.name = newName;
        if (f != null) {
            logDirector(f, "TOWN_RENAMED", 0, actorName + " renamed " + oldName + " to " + newName + ".");
            manager.postEvent("TOWN_RENAMED", f.name() + " renamed the town of " + oldName + " to " + newName + ".");
        }
        manager.save();
        return null;
    }

    // ------------------------------------------------------------ §49 annexation

    /** The town cap founding uses, recomputed for an annexer (same law, same config). */
    private int townCapOf(FactionsHook.FactionInfo f) {
        return TownMath.townCapFor(manager.tierOf(f.id()),
                manager.plugin().getConfig().getInt("towns.max-towns-hamlet", 1),
                manager.plugin().getConfig().getInt("towns.max-towns-town", 2),
                manager.plugin().getConfig().getInt("towns.max-towns-city", 3));
    }

    /** True while an exploration party of this town is in flight (parties name a town only as their ORIGIN — "from-town"). */
    public boolean partyOut(Town t) {
        for (Map<String, Object> p : manager.town().parties) if (t.id.equals(String.valueOf(p.get("from-town")))) return true;
        return false;
    }

    /**
     * §49: gather the live facts for annexing `t` into `annexer`'s
     * faction and judge them with AnnexMath. The center-claim deed
     * is read through the Factions hook AT CALL TIME — every caller
     * (propose, confirm, Director, approval, execution) re-judges,
     * so no stale deed ever carries a transfer.
     */
    public AnnexMath.Verdict annexVerdict(Town t, FactionsHook.FactionInfo annexer) {
        Location center = BuildEngine.parseLoc(t.centerRef);
        var owner = center == null ? null : manager.factions().claimOwnerAt(center);
        var victim = manager.factions().available() ? manager.factions().byId(UUID.fromString(t.factionId)) : null;
        return AnnexMath.judge(new AnnexMath.Facts(
                t.factionId.equals(annexer.id().toString()),
                owner != null && owner.id().equals(annexer.id()),
                t.capital,
                victim != null,
                townsOf(annexer.id()).size() >= townCapOf(annexer),
                partyOut(t)));
    }

    /** The exact refusal for annexing `t` into `annexer`'s faction, or null when the annexation may proceed. */
    public String annexError(Town t, FactionsHook.FactionInfo annexer) {
        if (t != null && t.village) return manager.villages().villageAnnexError(t, annexer); // §64: free villages judge on the leaning ledger
        if (t == null) return "No such town.";
        if (annexer == null) return "You are not in a faction.";
        if (!enabled()) return "The towns system is disabled (towns.enabled).";
        if (t.dissolved) return "That town is dissolved — there is nothing left to annex.";
        var victim = manager.factions().available() ? manager.factions().byId(UUID.fromString(t.factionId)) : null;
        String victimName = victim != null ? victim.name() : victimFactionName(t.factionId);
        return switch (annexVerdict(t, annexer)) {
            case OK -> null;
            case OWN_TOWN -> t.name + " is already yours.";
            case LIVING_CAPITAL -> t.name + " is the capital of " + victimName
                    + " — a living faction's capital cannot be annexed. Destroy the faction first; then its capital is a free city.";
            case CENTER_NOT_OWNED -> "Your faction does not own the claim under " + t.name
                    + "'s center — conquer the ground first; the town follows the land.";
            case AT_CAP -> "Your faction is at its town cap (" + townCapOf(annexer) + ") for its capital tier.";
            case PARTY_OUT -> t.name + " has an exploration party out — annexation waits until the party returns or is lost.";
        };
    }

    /** Best-known display name for a faction that may be dead: Factions name, else the NPC-faction book, else the raw id. */
    private String victimFactionName(String factionId) {
        var npcEntry = phase9().npcFaction(factionId);
        return npcEntry != null && !npcEntry.name.isBlank() ? npcEntry.name : factionId;
    }

    /**
     * §49: annex `t` into `annexer`'s faction. Re-judges every gate
     * first (a refusal changes NOTHING); on success the whole
     * transfer set moves and ONE save flushes it — town record
     * (faction, capital flag, NEW id for an annexed capital; the
     * NAME is kept — renaming it is the annexer's §48 right),
     * its citizens (owner reassigned, jobs/purses/anchors
     * untouched; townId remapped only in the capital case), its
     * store (chest/plot refs travel under the recomputed store
     * key), its non-capital Director book, and its build projects'
     * town/store references. The mayor seat falls VACANT and any
     * open election dies with the old rule. Returns an error
     * string, or null.
     */
    public String annexTown(Town t, FactionsHook.FactionInfo annexer, String actorName) {
        if (t != null && t.village) return manager.villages().annexVillage(t, annexer, actorName); // §64: village union / seizure
        String err = annexError(t, annexer);
        if (err != null) return err;
        var victim = manager.factions().available() ? manager.factions().byId(UUID.fromString(t.factionId)) : null;
        String victimName = victim != null ? victim.name() : victimFactionName(t.factionId);
        String oldFactionId = t.factionId;
        String oldTownId = t.id;
        String oldKey = storeKey(t);
        var plan = AnnexMath.plan(t.capital, oldTownId, UUID.randomUUID().toString());
        List<NpcRecord> citizens = recordsOfTown(t, null); // collected BEFORE the faction changes

        // Citizens: ownership moves; only the capital remap rewrites a townId.
        for (NpcRecord r : citizens) {
            r.setTownId(AnnexMath.transferredTownId(r.townId(), r.ownerId(), oldTownId, plan));
            r.setOwnerId(annexer.id().toString());
        }
        // The victim's players assigned to this town fall back to their own capital.
        for (var e : phase9().membersOf(oldFactionId)) if (oldTownId.equals(e.townId)) e.townId = "";

        // The town record itself (storeKey reads the mutated fields from here on).
        t.factionId = annexer.id().toString();
        if (plan.remapTownId()) t.id = plan.townIdAfter();
        manager.propertyOnAnnex(oldTownId, t.id, annexer.id().toString()); // §52 (1.5.15): units/escrows/positions follow the town
        t.capital = plan.capitalAfter();
        clearMayor(t);
        t.vacantSinceDay = day();
        t.electionOpen = false; t.votes.clear(); t.candidates.clear();
        String newKey = storeKey(t);

        // The town's store (material/food/plot refs) travels under its new key.
        Map<String, String> store = manager.town().stores.remove(oldKey);
        if (store != null) {
            store.put("owner", newKey);
            Map<String, String> existing = manager.town().stores.get(newKey);
            if (existing != null && existing != store) existing.putAll(store);
            else manager.town().stores.put(newKey, store);
        }
        // A NON-capital town's Director book travels (re-keyed, mandate intact).
        // An annexed CAPITAL starts a fresh town book under its new key — the dead
        // faction's faction-level Director book stays with the dead faction's records.
        if (!plan.remapTownId()) {
            var book = phase9().townDirectorIfPresent(oldFactionId, oldTownId);
            if (book != null) {
                phase9().townDirectors.remove(oldFactionId + "|" + oldTownId);
                book.factionId = annexer.id().toString();
                phase9().townDirectors.put(annexer.id() + "|" + t.id, book);
            }
        }
        // Build projects follow the town: id remap (capital case) + store-key re-point.
        for (Map<String, Object> pr : manager.town().projects) {
            if (oldTownId.equals(String.valueOf(pr.get("town-id")))) pr.put("town-id", t.id);
            if (oldKey.equals(String.valueOf(pr.get("store-key")))) pr.put("store-key", newKey);
        }

        logDirector(annexer, "TOWN_ANNEXED", 0, actorName + " annexed " + t.name + " from " + victimName
                + " — " + citizens.size() + " citizen(s), its stores and its name came with it; the mayor seat is vacant.");
        if (victim != null) logDirector(victim, "TOWN_LOST", 0, annexer.name() + " annexed " + t.name
                + " — the town, its citizens and its stores are theirs now.");
        manager.postEvent("TOWN_ANNEXED", annexer.name() + " annexed the town of " + t.name
                + (victim != null ? " from " + victim.name() : "") + ".");
        // §64: an annexed village-origin town changes holders — its copied
        // culture is untouched, but the heritage bookkeeping follows the holder.
        if (t.villageOrigin) manager.villages().onHolderChange(t, annexer.id().toString(), annexer.governmentId());
        manager.save();
        return null;
    }

    // ------------------------------------------------------------ §49 the Director annexes

    /**
     * §49: does this faction have a HUMAN member? The codebase's
     * established test — the Factions member map, the same check
     * the alliance-ratification ballot uses (§25.10). NPC citizens
     * are NPCs-plugin records, never Factions members, so they
     * never count as humans here.
     */
    public boolean hasHumanMember(FactionsHook.FactionInfo f) {
        return !manager.factions().playerMembers(f.id()).isEmpty();
    }

    /**
     * §49: the Director's annexation evaluation for ONE faction —
     * called ONLY from decision passes (§46 machinery: the 16:00
     * pass and the manual runpass for player factions; the same
     * pass's annex sweep for NPC factions), never from the daily
     * economy cycle. The §44 capital AI switch gates it (annexation
     * is a capital-seated Director decision). Permission split
     * (AnnexMath.permission): no human member → the Director
     * annexes autonomously (at most ONE town per pass); any human
     * member → it only FILES proposals, which never execute on
     * their own.
     */
    public void directorAnnexPass(FactionsHook.FactionInfo f) {
        if (!enabled() || !manager.factions().available()) return;
        if (!capitalAiEnabled(f.id())) return; // §44: a silenced capital silences its Director's conquests too
        var permission = AnnexMath.permission(true, hasHumanMember(f));
        if (permission == AnnexMath.Permission.NONE) return;
        for (Town t : new ArrayList<>(manager.town().towns)) {
            if (t.village) continue; // §64: free villages are the VillageManager's beat, never the §49 path
            if (t.dissolved || t.factionId.equals(f.id().toString())) continue;
            if (annexVerdict(t, f) != AnnexMath.Verdict.OK) continue;
            if (permission == AnnexMath.Permission.AUTONOMOUS) {
                if (annexTown(t, f, "the Director") == null) return; // one annexation per pass
            } else {
                proposeAnnexation(f, t);
            }
        }
    }

    /** File one annex proposal for a human-member faction: the Director book queue (player factions) or the faction book (NPC factions with human members). Deduped; never executes. */
    private void proposeAnnexation(FactionsHook.FactionInfo f, Town t) {
        String victimName = victimFactionName(t.factionId);
        var liveVictim = manager.factions().byId(UUID.fromString(t.factionId));
        if (liveVictim != null) victimName = liveVictim.name();
        if (phase9().isNpcFaction(f.id().toString())) {
            // An NPC faction WITH human members: no Director book exists for the
            // claimQueue pattern, so the proposal rides the faction book — visible
            // in its log and proposals list; a human leader annexes by command.
            var entry = phase9().npcFaction(f.id().toString());
            if (entry == null) return;
            String detail = "Annex " + t.name + " (from " + victimName + ")?";
            for (String pr : entry.proposals) if (pr.contains("|ANNEX|") && pr.contains(detail)) return;
            entry.proposals.add(day() + "|director|ANNEX|" + detail
                    + " The faction has human members — the Director does not annex alone; the leader may /town annex it.");
            while (entry.proposals.size() > 50) entry.proposals.remove(0);
            NpcFactionStore.logFaction(entry, day(), "The Director proposes annexing " + t.name + " from " + victimName
                    + " — the faction has human members, so it does not annex alone (a leader may /town annex it).");
            manager.save();
            return;
        }
        var entry = phase9().directorIfPresent(f.id().toString());
        if (entry == null) return;
        if (!fileAnnexProposal(entry, t)) return;
        logDirector(f, "ANNEX_PROPOSAL", 0, "The Director proposes annexing " + t.name + " from " + victimName
                + " — your faction owns the ground under its center. Approve with /npc director approveannex; it never executes on its own.");
        manager.save();
    }

    /** Queue an annex proposal on a Director book (deduped by town, capped like the claim queue). Returns false when already queued or the queue is full. */
    public boolean fileAnnexProposal(NpcFactionStore.DirectorEntry entry, Town t) {
        for (String q : entry.annexQueue) if (AnnexMath.queueTownId(q).equals(t.id)) return false;
        if (entry.annexQueue.size() >= AnnexMath.MAX_QUEUE) return false;
        entry.annexQueue.add(AnnexMath.queueEntry(t.id, day()));
        return true;
    }

    /** The pending annex proposals of a Director book, head first: "townId,day" entries resolved to towns (nulls dropped). */
    public List<Town> annexProposals(NpcFactionStore.DirectorEntry entry) {
        List<Town> out = new ArrayList<>();
        for (String q : entry.annexQueue) out.add(townById(AnnexMath.queueTownId(q)));
        return out;
    }

    /**
     * §49: leader approval of the head annex proposal — the
     * approveclaim pattern. EVERY gate is re-judged at execution
     * time; a proposal whose gates no longer hold LAPSES (dropped,
     * with the refusal as the reason) instead of executing stale.
     * Returns an error/refusal string, or null on annexation.
     */
    public String approveAnnexProposal(org.bukkit.entity.Player leader) {
        var f = manager.factions().available() ? manager.factions().factionOf(leader.getUniqueId()) : null;
        if (f == null || !isLeader(f, leader.getUniqueId())) return "Only a faction leader can approve annexations.";
        var entry = phase9().directorFor(f.id().toString());
        if (entry.annexQueue.isEmpty()) return "No annexation is proposed.";
        Town t = townById(AnnexMath.queueTownId(entry.annexQueue.get(0)));
        if (t == null || t.dissolved) {
            entry.annexQueue.remove(0);
            manager.save();
            return "That town is gone — the proposal is dropped.";
        }
        String err = annexError(t, f);
        entry.annexQueue.remove(0);
        if (err != null) { manager.save(); return "The proposal for " + t.name + " lapses: " + err; }
        return annexTown(t, f, leader.getName());
    }

    /** §49: leader denial of the head annex proposal — dropped, logged, never executed. Returns null on success. */
    public String denyAnnexProposal(org.bukkit.entity.Player leader) {
        var f = manager.factions().available() ? manager.factions().factionOf(leader.getUniqueId()) : null;
        if (f == null || !isLeader(f, leader.getUniqueId())) return "Only a faction leader can deny annexations.";
        var entry = phase9().directorFor(f.id().toString());
        if (entry.annexQueue.isEmpty()) return "No annexation is proposed.";
        Town t = townById(AnnexMath.queueTownId(entry.annexQueue.get(0)));
        entry.annexQueue.remove(0);
        NpcFactionStore.logActivity(entry, day(), "ANNEX_DENIED", 0,
                leader.getName() + " denied the proposed annexation of " + (t != null ? t.name : "a town") + ".", "-", "-");
        manager.save();
        return null;
    }

    /** All live (non-DEAD/QUIT) records of a town; kind == null means citizens + workers. */
    public List<NpcRecord> recordsOfTown(Town t, NpcKind kind) {
        List<NpcRecord> out = new ArrayList<>();
        for (NpcRecord r : manager.records()) {
            if (r.ownerType() != OwnerType.FACTION || !r.ownerId().equals(t.factionId)) continue;
            if (r.state() == NpcState.DEAD || r.state() == NpcState.QUIT) continue;
            if (!effectiveTownId(r).equals(t.id)) continue;
            if (kind != null && r.kind() != kind) continue;
            out.add(r);
        }
        return out;
    }

    public List<NpcRecord> citizensOfTown(Town t) { return recordsOfTown(t, NpcKind.CITIZEN); }

    /** A town's own tier, from its own assigned citizens (SPEC §36.1). */
    public PopulationTiers.Tier townTier(Town t) {
        var cfg = manager.plugin().getConfig();
        return PopulationTiers.tierFor(citizensOfTown(t).size(),
                cfg.getInt("population.hamlet-at", 5), cfg.getInt("population.town-at", 10), cfg.getInt("population.city-at", 20));
    }

    public TownMath.SelectionMode selectionMode(FactionsHook.FactionInfo f) {
        return TownMath.selectionModeFor(f == null ? null : f.governmentId());
    }

    // ------------------------------------------------------------ migration (load path)

    /**
     * Capital synthesis: every faction the plugin already knows —
     * from the Director book, the NPC-faction book, faction-owned
     * records, or an existing faction store — gets a capital Town
     * record (id = faction id) if it has none. Stores, projects and
     * records are NOT touched: the capital reads through the exact
     * keys they already use. Idempotent; also backfills a blank
     * capital center from the faction home / NPC capital / a
     * citizen anchor when the Factions hook is up.
     */
    public void migrate() {
        Set<String> factionIds = new LinkedHashSet<>();
        factionIds.addAll(phase9().directors.keySet());
        factionIds.addAll(phase9().npcFactions.keySet());
        for (NpcRecord r : manager.records()) if (r.ownerType() == OwnerType.FACTION) factionIds.add(r.ownerId());
        for (String key : manager.town().stores.keySet()) {
            if (key.startsWith("FACTION:")) {
                String rest = key.substring("FACTION:".length());
                int at = rest.indexOf('@');
                factionIds.add(at >= 0 ? rest.substring(0, at) : rest);
            }
        }
        for (String fid : factionIds) {
            try { ensureCapital(UUID.fromString(fid)); } catch (IllegalArgumentException ignored) {}
        }
    }

    public Town ensureCapital(UUID factionId) {
        Town existing = manager.town().capitalOf(factionId.toString());
        if (existing != null) {
            if (existing.centerRef.isBlank()) existing.centerRef = hqRefFor(factionId);
            return existing;
        }
        Town t = new Town();
        t.id = factionId.toString();
        t.factionId = factionId.toString();
        var f = manager.factions().available() ? manager.factions().byId(factionId) : null;
        t.name = f != null ? f.name() : "Capital";
        t.capital = true;
        t.centerRef = hqRefFor(factionId);
        t.mayorKind = "LEADER";
        var npcEntry = phase9().npcFaction(factionId.toString());
        t.foundedDay = npcEntry != null ? npcEntry.foundedDay : day();
        t.mandateCap = defaultMandateCap();
        manager.town().towns.add(t);
        return t;
    }

    private String defaultMandateCap() {
        String s = manager.plugin().getConfig().getString("towns.mayor-mandate-cap-default", "STEWARD");
        try { return FactionDirectorMath.Mandate.valueOf(s.toUpperCase()).name(); }
        catch (Exception e) { return "STEWARD"; }
    }

    /** Best-known HQ reference for a faction: NPC capital, else faction home, else a citizen anchor. */
    private String hqRefFor(UUID factionId) {
        var npcEntry = phase9().npcFaction(factionId.toString());
        if (npcEntry != null && !npcEntry.capitalRef.isBlank()) return npcEntry.capitalRef;
        if (manager.factions().available()) {
            var f = manager.factions().byId(factionId);
            if (f != null && f.hasHome()) return LocRef.encode(f.homeWorld(), (int) f.homeX(), (int) f.homeY(), (int) f.homeZ());
        }
        for (NpcRecord r : manager.records()) {
            if (r.ownerType() == OwnerType.FACTION && r.ownerId().equals(factionId.toString()) && !r.anchorRef().isBlank())
                return r.anchorRef();
        }
        return "";
    }

    // ------------------------------------------------------------ founding / dissolution

    /** Founding gate evaluation shared by every founding path; returns null when founding may proceed. */
    public String foundingError(FactionsHook.FactionInfo f, Location center) {
        if (f == null || center == null) return "No faction / no site.";
        var owner = manager.factions().claimOwnerAt(center);
        boolean owned = owner != null && owner.id().equals(f.id());
        int cap = TownMath.townCapFor(manager.tierOf(f.id()),
                manager.plugin().getConfig().getInt("towns.max-towns-hamlet", 1),
                manager.plugin().getConfig().getInt("towns.max-towns-town", 2),
                manager.plugin().getConfig().getInt("towns.max-towns-city", 3));
        // §42.5 (1.5.7): no nearest-town distance is computed here any
        // more — the minimum-separation gate was removed by Tyler's
        // 2026-11-28 20:32 ruling; towns may found at any distance.
        var block = TownMath.foundingBlock(new TownMath.FoundingFacts(enabled(), owned,
                townsOf(f.id()).size(), cap, f.treasuryBalance(), charterCost()));
        return switch (block) {
            case OK -> null;
            case DISABLED -> "The towns system is disabled (towns.enabled).";
            case CLAIM_NOT_OWNED -> "The town center must be on land your faction claims.";
            case AT_CAP -> "Your faction is at its town cap (" + cap + ") for its capital tier.";
            case CANNOT_AFFORD -> "The charter costs " + (long) charterCost() + " from the faction treasury.";
        };
    }

    /** Create the town record (charter already handled by the caller). */
    public Town createTown(FactionsHook.FactionInfo f, String name, Location center, String founderName) {
        Town t = new Town();
        t.id = UUID.randomUUID().toString();
        t.factionId = f.id().toString();
        // §48: player/NPC founding arrives here pre-validated via dispatchFounding;
        // the "<Faction> Town" fallback is defensive only (internal callers), never a player path.
        t.name = name == null || name.isBlank() ? (f.name() + " Town") : TownNameMath.normalize(name);
        t.centerRef = BuildEngine.locRef(center);
        t.capital = false;
        t.foundedDay = day();
        t.founderName = founderName == null ? "" : founderName;
        t.mayorKind = "NONE";
        t.vacantSinceDay = day();
        t.mandateCap = defaultMandateCap();
        manager.town().towns.add(t);
        return t;
    }

    /** Immediate founding (founder present / contiguous site): gates, charter, record, settlers relocate. */
    public String foundTownNow(FactionsHook.FactionInfo f, String name, Location center, String founderName,
                               Town origin, int settlerCount) {
        String err = foundingError(f, center);
        if (err != null) return err;
        if (!manager.factions().treasuryWithdraw(f.id(), charterCost()))
            return "The charter costs " + (long) charterCost() + " from the faction treasury.";
        Town t = createTown(f, name, center, founderName);
        List<NpcRecord> settlers = pickSettlers(origin, settlerCount, null);
        for (NpcRecord r : settlers) relocateToTown(r, t);
        logDirector(f, "TOWN_FOUNDED", charterCost(), "Founded " + t.name + " at " + t.centerRef
                + " with " + settlers.size() + " settlers from " + origin.name + ".");
        manager.postEvent("TOWN_FOUNDED", f.name() + " founded the town of " + t.name
                + " (" + settlers.size() + " settlers from " + origin.name + ").");
        manager.save();
        return null;
    }

    /**
     * Leader-only dissolution of a non-capital town: citizens fall
     * back to the capital.
     * §67 addendum 7 (1.5.32, audit-fix NEW-B): the leader rule is
     * judged HERE, at the write path — the FA-2 placement. The two
     * shipped callers (the command's two-step, the hub's arm) are
     * the leader's own legs and keep their edge checks as mirrors;
     * the manager is the gate of record. No admin overload exists:
     * unlike setTownAi, no non-leader caller of dissolveTown has
     * ever shipped.
     */
    public String dissolveTown(Town t, FactionsHook.FactionInfo f, UUID actor, String actorName) {
        if (t == null) return "No such town.";
        if (!isLeader(f, actor)) return "Only the faction leader dissolves towns.";
        if (t.capital) return "The capital cannot be dissolved.";
        Town capital = capitalOf(UUID.fromString(t.factionId));
        for (NpcRecord r : recordsOfTown(t, null)) relocateToTown(r, capital);
        // Parties from the dissolved town are cancelled — their members never left.
        manager.town().parties.removeIf(p -> t.id.equals(String.valueOf(p.get("from-town"))));
        manager.propertyOnDissolve(t); // §52 (1.5.15): escrow refunds, position settlement, unit removal
        t.dissolved = true;
        t.mayorKind = "NONE"; t.mayorId = ""; t.mayorName = "";
        t.electionOpen = false; t.votes.clear(); t.candidates.clear();
        var tf = manager.factions().available() ? manager.factions().byId(UUID.fromString(t.factionId)) : null;
        if (tf != null) logDirector(tf, "TOWN_DISSOLVED", 0, actorName + " dissolved " + t.name + "; its citizens returned to " + capital.name + ".");
        manager.postEvent("TOWN_DISSOLVED", (tf != null ? tf.name() : "A faction") + " dissolved the town of " + t.name + ".");
        manager.save();
        return null;
    }

    /** Move a record into a town: assignment + anchor/zone relocation to the town center. */
    public void relocateToTown(NpcRecord r, Town t) {
        r.setTownId(t.capital ? "" : t.id);
        Location center = BuildEngine.parseLoc(t.centerRef);
        if (center != null) {
            String ref = BuildEngine.locRef(center);
            r.setAnchorRef(ref);
            r.setZoneRef(ref);
            if (manager.entityOf(r) != null) { manager.despawn(r); manager.spawn(r); }
        }
    }

    /** Settlers for a founding: junior citizens first (the origin keeps its seniors), mayor and excluded ids stay. */
    public List<NpcRecord> pickSettlers(Town origin, int count, Set<String> excludeIds) {
        List<NpcRecord> pool = new ArrayList<>();
        for (NpcRecord r : citizensOfTown(origin)) {
            if (r.state() != NpcState.ACTIVE && r.state() != NpcState.IDLE) continue;
            if (manager.isChild(r) || manager.isElder(r)) continue;
            if (excludeIds != null && excludeIds.contains(r.id().toString())) continue;
            if ("NPC".equals(origin.mayorKind) && origin.mayorId.equals(r.id().toString())) continue;
            pool.add(r);
        }
        pool.sort((a, b) -> TownMath.seniorityCompare(b, a)); // junior first
        // Never drain the origin bare: at least one citizen stays behind.
        int take = Math.min(Math.max(0, count), Math.max(0, pool.size() - 1));
        return new ArrayList<>(pool.subList(0, take));
    }

    // ------------------------------------------------------------ mayors

    public String mayorLine(Town t, FactionsHook.FactionInfo f) {
        if (t.capital) return "the faction leader (capital seat)";
        var mode = selectionMode(f);
        if (mode == TownMath.SelectionMode.NONE) return "no mayor — anarchist towns have no rulers";
        return switch (t.mayorKind) {
            case "PLAYER", "NPC" -> t.mayorName + " (" + t.mayorKind.toLowerCase() + ", since day " + t.mayorSinceDay + ")";
            default -> "vacant";
        };
    }

    public String mayorKey(Town t) {
        return switch (t.mayorKind) {
            case "PLAYER" -> "P:" + t.mayorId;
            case "NPC" -> "N:" + t.mayorId;
            default -> "";
        };
    }

    public boolean isLeader(FactionsHook.FactionInfo f, UUID player) {
        return f != null && player != null && player.equals(f.leader());
    }

    public boolean isMayor(Town t, UUID player) {
        return "PLAYER".equals(t.mayorKind) && player != null && t.mayorId.equals(player.toString());
    }

    /** Who may run a town's surfaces/actions: its mayor, or the faction leader. */
    public boolean canManage(Town t, FactionsHook.FactionInfo f, UUID player) {
        return isLeader(f, player) || isMayor(t, player);
    }

    /**
     * §67 addendum (1.5.26, NEW-2): the ONE path that designates a town's
     * stores (material/food chest, build plot) — the canManage gate
     * (faction leader or this town's mayor) lives here, so both legs
     * inherit it. Before this, the GUI rendered the buttons under
     * canManage but the /town store text leg required only faction
     * membership and storeFor(t) writes were ungated downstream.
     * locRef is the already-resolved BuildEngine.locRef string (the
     * chest at the player's gaze, or the player's own position for the
     * plot) — resolving it stays a surface concern; judging + writing
     * is the manager's.
     */
    public String designateStore(Town t, FactionsHook.FactionInfo f, UUID player, String kind, String locRef) {
        if (!canManage(t, f, player)) return "Only the faction leader or " + t.name + "'s mayor designates its stores.";
        storeFor(t).put(kind, locRef);
        manager.save();
        return null;
    }

    /**
     * Leader appointment (APPOINTMENT governments). candidateKey is
     * "P:<playerUuid>" or "N:<npcId>". Returns null on success.
     */
    public String appointMayor(Town t, FactionsHook.FactionInfo f, String candidateKey, String actorName) {
        if (t.capital) return "The capital's mayor is the faction leader — there is no seat to appoint.";
        var mode = selectionMode(f);
        if (mode == TownMath.SelectionMode.NONE) return "Anarchist towns have no mayor seat.";
        if (mode == TownMath.SelectionMode.ELECTION) return "Mayors here are elected, not appointed (" + f.governmentId() + ").";
        if (mode == TownMath.SelectionMode.SCOREBOARD) return "The scoreboard seats the mayor here (" + f.governmentId() + ") — no appointments.";
        String err = validateCandidate(t, f, candidateKey);
        if (err != null) return err;
        installMayor(t, candidateKey, candidateName(candidateKey), day() + termDays());
        logDirector(f, "MAYOR_APPOINTED", 0, actorName + " appointed " + t.mayorName + " mayor of " + t.name + ".");
        manager.postEvent("TOWN_MAYOR", t.mayorName + " was appointed mayor of " + t.name + " (" + f.name() + ").");
        manager.save();
        return null;
    }

    /** Leader dismissal: instant for appointment governments; an elected mayor serves the term. */
    public String dismissMayor(Town t, FactionsHook.FactionInfo f, String actorName) {
        if (t.capital) return "The capital's mayor is the faction leader.";
        var mode = selectionMode(f);
        if (mode == TownMath.SelectionMode.NONE) return "Anarchist towns have no mayor seat.";
        if (mode == TownMath.SelectionMode.ELECTION && !"NONE".equals(t.mayorKind))
            return "An elected mayor serves their term — only dissolving the town removes them early.";
        if (mode == TownMath.SelectionMode.SCOREBOARD && !"NONE".equals(t.mayorKind))
            return "The scoreboard seats the mayor here — the seat turns over at the cycle, not by dismissal.";
        if ("NONE".equals(t.mayorKind)) return "The seat is already vacant.";
        String old = t.mayorName;
        clearMayor(t);
        t.vacantSinceDay = day();
        logDirector(f, "MAYOR_DISMISSED", 0, actorName + " dismissed " + old + " as mayor of " + t.name + ".");
        manager.postEvent("TOWN_MAYOR", old + " was dismissed as mayor of " + t.name + " (" + f.name() + ").");
        manager.save();
        return null;
    }

    private void clearMayor(Town t) {
        t.mayorKind = "NONE"; t.mayorId = ""; t.mayorName = ""; t.mayorSinceDay = -1; t.termEndDay = -1;
    }

    private void installMayor(Town t, String candidateKey, String name, long termEnd) {
        if (candidateKey.startsWith("P:")) { t.mayorKind = "PLAYER"; t.mayorId = candidateKey.substring(2); }
        else if (candidateKey.startsWith("N:")) { t.mayorKind = "NPC"; t.mayorId = candidateKey.substring(2); }
        else { clearMayor(t); return; }
        t.mayorName = name;
        t.mayorSinceDay = day();
        t.termEndDay = termEnd;
        t.vacantSinceDay = -1;
        t.electionOpen = false;
        t.votes.clear();
        t.candidates.clear();
    }

    /** Candidate validation shared by appointment + election candidacy. Returns null when eligible. */
    public String validateCandidate(Town t, FactionsHook.FactionInfo f, String candidateKey) {
        if (candidateKey == null) return "No candidate.";
        if (candidateKey.startsWith("P:")) {
            UUID uuid;
            try { uuid = UUID.fromString(candidateKey.substring(2)); } catch (Exception e) { return "No such player."; }
            if (!manager.factions().playerMembers(f.id()).containsKey(uuid))
                return "Mayoral candidates must be members of the faction.";
            if (!playerTownId(f.id(), uuid).equals(t.id))
                return "That player is not assigned to " + t.name + " (they can /town join it).";
            return null;
        }
        if (candidateKey.startsWith("N:")) {
            NpcRecord r = recordById(candidateKey.substring(2));
            if (r == null || r.kind() != NpcKind.CITIZEN || !effectiveTownId(r).equals(t.id)
                    || r.state() == NpcState.DEAD || r.state() == NpcState.QUIT)
                return "That citizen does not live in " + t.name + ".";
            // Theocracy: the mayor must be of the state faith — when Faith answers.
            if ("theocracy".equalsIgnoreCase(f.governmentId()) && manager.faith().available()) {
                String stateFaith = manager.faith().stateFaithOf(f.id());
                if (stateFaith != null && !stateFaith.isBlank()) {
                    String faith = manager.faith().faithOfNpc(r.id(), r.faith());
                    if (faith == null || !faith.equalsIgnoreCase(stateFaith))
                        return "A theocracy's mayor must be of the state faith (" + stateFaith + ").";
                }
            }
            return null;
        }
        return "No such candidate.";
    }

    public String candidateName(String candidateKey) {
        if (candidateKey == null) return "";
        if (candidateKey.startsWith("P:")) {
            try {
                var op = Bukkit.getOfflinePlayer(UUID.fromString(candidateKey.substring(2)));
                return op.getName() != null ? op.getName() : candidateKey.substring(2);
            } catch (Exception e) { return candidateKey.substring(2); }
        }
        if (candidateKey.startsWith("N:")) {
            NpcRecord r = recordById(candidateKey.substring(2));
            return r != null ? r.name() : candidateKey.substring(2);
        }
        return candidateKey;
    }

    public NpcRecord recordById(String id) {
        try { return manager.records().stream().filter(r -> r.id().equals(UUID.fromString(id))).findFirst().orElse(null); }
        catch (Exception e) { return null; }
    }

    /** Fill a vacant seat with the town's senior citizen (appointment auto-fill / scoreboard / acclaim). */
    public boolean autoFillMayor(Town t, FactionsHook.FactionInfo f, String how) {
        NpcRecord senior = TownMath.pickSenior(citizensOfTown(t).stream()
                .filter(r -> r.state() == NpcState.ACTIVE || r.state() == NpcState.IDLE).toList());
        if (senior == null) return false;
        installMayor(t, "N:" + senior.id(), senior.name(), day() + termDays());
        logDirector(f, "MAYOR_SEATED", 0, senior.name() + " seated as mayor of " + t.name + " (" + how + ").");
        manager.postEvent("TOWN_MAYOR", senior.name() + " became mayor of " + t.name + " (" + f.name() + ", " + how + ").");
        return true;
    }

    // ------------------------------------------------------------ player town assignment

    /** A player's effective town in a faction: their MemberEntry assignment, capital by default. */
    public String playerTownId(UUID factionId, UUID player) {
        var e = phase9().memberIfPresent(factionId.toString(), player.toString());
        String t = e == null ? "" : e.townId;
        return t == null || t.isBlank() ? factionId.toString() : t;
    }

    public void setPlayerTown(UUID factionId, UUID player, Town t) {
        var e = phase9().member(factionId.toString(), player.toString());
        e.townId = t.capital ? "" : t.id;
    }

    // ------------------------------------------------------------ elections

    /** Eligible candidate keys for a town: assigned players + up to 3 senior citizens, oligarchy gate applied. */
    public List<String> candidateKeys(Town t, FactionsHook.FactionInfo f) {
        List<String> keys = new ArrayList<>();
        double threshold = ElectionMath.oligarchyGateApplies(f.governmentId()) ? oligarchyPurse() : 0;
        for (var e : phase9().membersOf(f.id().toString())) {
            if (!playerTownId(f.id(), safeUuid(e.player)).equals(t.id)) continue;
            UUID uuid = safeUuid(e.player);
            if (uuid == null || !manager.factions().playerMembers(f.id()).containsKey(uuid)) continue;
            var cand = new ElectionMath.Candidate("P:" + uuid, true, candidateName("P:" + uuid),
                    playerPurse(uuid), playerOwnsCompany(uuid), mayorKey(t).equals("P:" + uuid), 0, 0, 0);
            if (ElectionMath.candidacyEligible(cand, TownMath.SelectionMode.ELECTION, threshold)) keys.add(cand.key());
        }
        for (NpcRecord r : TownMath.seniorPool(citizensOfTown(t).stream()
                .filter(c -> (c.state() == NpcState.ACTIVE || c.state() == NpcState.IDLE) && !manager.isChild(c)).toList(), 3)) {
            var cand = new ElectionMath.Candidate("N:" + r.id(), false, r.name(),
                    r.purseBalance(), npcOwnsCompany(r), mayorKey(t).equals("N:" + r.id()), 0, 0, 0);
            if (ElectionMath.candidacyEligible(cand, TownMath.SelectionMode.ELECTION, threshold)) keys.add(cand.key());
        }
        return keys;
    }

    private UUID safeUuid(String s) {
        try { return UUID.fromString(s); } catch (Exception e) { return null; }
    }

    private double playerPurse(UUID uuid) {
        var eco = manager.economy();
        if (eco == null) return 0;
        var p = Bukkit.getOfflinePlayer(uuid);
        try { return eco.getBalance(p); } catch (Exception e) { return 0; }
    }

    private boolean playerOwnsCompany(UUID uuid) {
        if (!manager.companies().available()) return false;
        for (var c : manager.companies().allCompanies()) if (uuid.equals(c.ceo())) return true;
        return false;
    }

    private boolean npcOwnsCompany(NpcRecord r) {
        for (Map<String, Object> c : manager.town().npcCompanies.values()) {
            if (r.id().toString().equals(String.valueOf(c.get("ceo"))) || r.id().toString().equals(String.valueOf(c.get("ceo-npc")))) return true;
        }
        return false;
    }

    /** Town satisfaction ratios [paid, fed, housed] from the inputs that already exist (SPEC §36.2). */
    public double[] satisfaction(Town t) {
        List<NpcRecord> citizens = citizensOfTown(t);
        if (citizens.isEmpty()) return new double[]{1, 1, 1};
        int paid = 0, fed = 0, housed = 0;
        for (NpcRecord r : citizens) {
            if (r.unpaidDays() == 0) paid++;
            if (r.health() >= 50) fed++;                 // health is the fed proxy the record keeps
            if (!r.bedRef().isBlank()) housed++;
        }
        double n = citizens.size();
        return new double[]{paid / n, fed / n, housed / n};
    }

    public String openElection(Town t, FactionsHook.FactionInfo f) {
        List<String> keys = candidateKeys(t, f);
        if (keys.isEmpty()) {
            // Nobody to elect: the senior citizen is acclaimed (also the NPC-faction path when a town is empty of players).
            if (autoFillMayor(t, f, "acclaimed — no candidates stood")) { manager.save(); return null; }
            return "No candidates for " + t.name + ".";
        }
        t.candidates = new ArrayList<>(keys);
        t.votes.clear();
        t.electionOpen = true;
        t.electionCloseDay = day() + Math.max(1, windowDays());
        logDirector(f, "ELECTION_OPEN", 0, "Election opened in " + t.name + " — " + keys.size() + " candidates, window "
                + Math.max(1, windowDays()) + " day(s).");
        manager.postEvent("TOWN_ELECTION", "Election in " + t.name + " (" + f.name() + "): "
                + keys.stream().map(this::candidateName).reduce((a, b) -> a + ", " + b).orElse("") + ".");
        manager.save();
        return null;
    }

    /** Cast (or change) a player's ballot in an open election. Returns null on success. */
    public String castVote(Town t, FactionsHook.FactionInfo f, Player voter, String candidateKey) {
        if (!t.electionOpen) return "No election is open in " + t.name + ".";
        if (!playerTownId(f.id(), voter.getUniqueId()).equals(t.id))
            return "You are not assigned to " + t.name + " — /town join it to vote there.";
        String key = resolveCandidateKey(t, candidateKey);
        if (key == null) return "No such candidate in " + t.name + "'s election.";
        t.votes.put(voter.getUniqueId().toString(), key);
        manager.save();
        return null;
    }

    /** Resolve a typed candidate name/key against the open candidate list (exact key, else unique name match). */
    public String resolveCandidateKey(Town t, String typed) {
        if (typed == null) return null;
        if (t.candidates.contains(typed)) return typed;
        String found = null;
        for (String k : t.candidates) {
            if (candidateName(k).equalsIgnoreCase(typed)) {
                if (found != null) return null; // ambiguous
                found = k;
            }
        }
        return found;
    }

    public void closeElection(Town t, FactionsHook.FactionInfo f) {
        double[] sat = satisfaction(t);
        List<ElectionMath.Candidate> cands = new ArrayList<>();
        for (String key : t.candidates) {
            boolean incumbent = mayorKey(t).equals(key);
            if (key.startsWith("P:")) {
                UUID uuid = safeUuid(key.substring(2));
                cands.add(new ElectionMath.Candidate(key, true, candidateName(key),
                        uuid == null ? 0 : playerPurse(uuid), uuid != null && playerOwnsCompany(uuid),
                        incumbent, sat[0], sat[1], sat[2]));
            } else {
                NpcRecord r = recordById(key.substring(2));
                cands.add(new ElectionMath.Candidate(key, false, candidateName(key),
                        r == null ? 0 : r.purseBalance(), r != null && npcOwnsCompany(r),
                        incumbent, sat[0], sat[1], sat[2]));
            }
        }
        var result = ElectionMath.tally(cands, citizensOfTown(t).size(), t.votes.values());
        t.electionOpen = false;
        t.votes.clear();
        t.candidates.clear();
        if (result.winnerKey() == null) {
            autoFillMayor(t, f, "acclaimed — the ballot was empty");
            manager.save();
            return;
        }
        installMayor(t, result.winnerKey(), candidateName(result.winnerKey()), day() + termDays());
        StringBuilder sb = new StringBuilder();
        result.totals().forEach((k, v) -> sb.append(candidateName(k)).append(" ").append(v).append(", "));
        logDirector(f, "ELECTION_RESULT", 0, t.mayorName + " elected mayor of " + t.name + " — votes: "
                + (sb.length() > 2 ? sb.substring(0, sb.length() - 2) : "none") + ".");
        manager.postEvent("TOWN_ELECTION", t.mayorName + " was elected mayor of " + t.name + " (" + f.name() + ").");
        manager.save();
    }

    // ------------------------------------------------------------ exploration parties

    /** Distance from a site to the faction's nearest OTHER claim (the site's own chunk excluded). */
    public double nearestOtherClaimDistance(FactionsHook.FactionInfo f, Location site) {
        double best = Double.MAX_VALUE;
        int siteCx = site.getBlockX() >> 4, siteCz = site.getBlockZ() >> 4;
        for (String key : manager.factions().claimKeys(f.id())) {
            String[] p = key.split(":");
            if (p.length != 3 || !p[0].equals(site.getWorld().getName())) continue;
            int cx, cz;
            try { cx = Integer.parseInt(p[1]); cz = Integer.parseInt(p[2]); } catch (NumberFormatException e) { continue; }
            if (cx == siteCx && cz == siteCz) continue;
            double dx = (cx * 16 + 8) - site.getBlockX(), dz = (cz * 16 + 8) - site.getBlockZ();
            best = Math.min(best, Math.sqrt(dx * dx + dz * dz));
        }
        return best;
    }

    public boolean siteNeedsParty(FactionsHook.FactionInfo f, Location site) {
        return ExplorationMath.requiresParty(nearestOtherClaimDistance(f, site), contiguousBlocks());
    }

    /** Guards assigned to a town (Guard-role records, active). */
    public List<NpcRecord> guardsOfTown(Town t) {
        List<NpcRecord> out = new ArrayList<>();
        for (NpcRecord r : recordsOfTown(t, null))
            if (r.role() == NpcRole.GUARD && (r.state() == NpcState.ACTIVE || r.state() == NpcState.IDLE)) out.add(r);
        return out;
    }

    /**
     * Dispatch an exploration party (or found immediately when the
     * site is contiguous). Returns null on success, else the refusal
     * — including the guard gate's exact wording. Charter is charged
     * at dispatch and not refunded by a turned-back party (§36.3).
     */
    public String dispatchFounding(FactionsHook.FactionInfo f, Town origin, Location site, String newName, String founderName) {
        // §48: the name gate binds FIRST — before the founding gates and
        // before either charter charge (immediate founding withdraws in
        // foundTownNow; the party path withdraws below at dispatch).
        String nameErr = townNameError(newName, null);
        if (nameErr != null) return nameErr;
        newName = TownNameMath.normalize(newName);
        String err = foundingError(f, site);
        if (err != null) return err;
        if (!siteNeedsParty(f, site)) {
            return foundTownNow(f, newName, site, founderName, origin, settlersCount());
        }
        // --- the party path: guards are REQUIRED (Tyler's rule) ---
        List<NpcRecord> guards = guardsOfTown(origin);
        if (!ExplorationMath.guardGate(guards.size(), minGuards()))
            return "An exploration party needs at least " + minGuards() + " guards — " + origin.name
                    + " has " + guards.size() + " assigned. Hire guards first.";
        // Party leader: the town's senior citizen who is not its NPC mayor (the mayor stays and governs).
        List<NpcRecord> citizens = citizensOfTown(origin);
        NpcRecord leader = null;
        for (NpcRecord r : TownMath.seniorPool(citizens.stream()
                .filter(c -> (c.state() == NpcState.ACTIVE || c.state() == NpcState.IDLE) && !manager.isChild(c) && !manager.isElder(c)).toList(), citizens.size())) {
            if ("NPC".equals(origin.mayorKind) && origin.mayorId.equals(r.id().toString())) continue;
            leader = r; break;
        }
        if (leader == null && "NPC".equals(origin.mayorKind)) leader = recordById(origin.mayorId);
        if (leader == null) return origin.name + " has no citizen able to lead an exploration party.";
        Set<String> taken = new HashSet<>();
        taken.add(leader.id().toString());
        guards.subList(0, minGuards()).forEach(g -> taken.add(g.id().toString()));
        List<NpcRecord> settlers = pickSettlers(origin, settlersCount(), taken);
        List<String> memberIds = new ArrayList<>();
        memberIds.add(leader.id().toString());
        settlers.forEach(r -> memberIds.add(r.id().toString()));
        List<String> guardIds = new ArrayList<>();
        guards.subList(0, minGuards()).forEach(g -> guardIds.add(g.id().toString()));
        int partySize = memberIds.size() + guardIds.size();
        // Food from the origin town's food chest.
        int foodNeeded = ExplorationMath.foodNeeded(partySize, foodPerMember());
        Inventory food = BuildEngine.chestInventoryAt(storeFor(origin).getOrDefault("food", ""));
        if (countEdible(food) < foodNeeded)
            return "The party needs " + foodNeeded + " food in " + origin.name + "'s food chest (has " + countEdible(food) + ").";
        if (!manager.factions().treasuryWithdraw(f.id(), charterCost()))
            return "The charter costs " + (long) charterCost() + " from the faction treasury.";
        consumeEdible(food, foodNeeded);
        Location originCenter = BuildEngine.parseLoc(origin.centerRef);
        double distance = originCenter == null ? 0 : originCenter.distance(site); // §42.5: was the removed towns.min-distance-blocks fallback — travel distance only, never a gate
        Map<String, Object> party = new LinkedHashMap<>();
        party.put("id", UUID.randomUUID().toString());
        party.put("faction", f.id().toString());
        party.put("from-town", origin.id);
        party.put("site", BuildEngine.locRef(site));
        party.put("name", newName == null || newName.isBlank() ? (f.name() + " Town") : newName.trim());
        party.put("members", memberIds);
        party.put("guards", guardIds);
        party.put("depart-day", day());
        party.put("arrive-day", day() + ExplorationMath.travelDays(distance, blocksPerDay()));
        party.put("founder", founderName == null ? "" : founderName);
        manager.town().parties.add(party);
        logDirector(f, "EXPEDITION", charterCost(), "Exploration party left " + origin.name + " for a new town site ("
                + memberIds.size() + " settlers, " + guardIds.size() + " guards, " + (int) distance + " blocks).");
        manager.postEvent("TOWN_EXPEDITION", "An exploration party from " + origin.name + " (" + f.name() + ") set out to found "
                + party.get("name") + " — " + guardIds.size() + " guards escort " + memberIds.size() + " settlers.");
        manager.save();
        return null;
    }

    private int countEdible(Inventory inv) {
        if (inv == null) return 0;
        int n = 0;
        for (ItemStack it : inv.getContents()) if (it != null && it.getType().isEdible()) n += it.getAmount();
        return n;
    }

    private void consumeEdible(Inventory inv, int units) {
        if (inv == null) return;
        int left = units;
        for (int i = 0; i < inv.getSize() && left > 0; i++) {
            ItemStack it = inv.getItem(i);
            if (it == null || !it.getType().isEdible()) continue;
            int take = Math.min(left, it.getAmount());
            it.setAmount(it.getAmount() - take);
            if (it.getAmount() <= 0) inv.setItem(i, null);
            left -= take;
        }
    }

    private void resolveParty(Map<String, Object> party) {
        var f = manager.factions().byId(safeUuid(String.valueOf(party.get("faction"))));
        Location site = BuildEngine.parseLoc(String.valueOf(party.get("site")));
        if (f == null || site == null) return;
        List<NpcRecord> members = new ArrayList<>(), guards = new ArrayList<>();
        if (party.get("members") instanceof List<?> l) for (Object o : l) { NpcRecord r = recordById(String.valueOf(o)); if (r != null && r.state() != NpcState.DEAD && r.state() != NpcState.QUIT) members.add(r); }
        if (party.get("guards") instanceof List<?> l) for (Object o : l) { NpcRecord r = recordById(String.valueOf(o)); if (r != null && r.state() != NpcState.DEAD && r.state() != NpcState.QUIT) guards.add(r); }
        Town origin = townById(String.valueOf(party.get("from-town")));
        Location originCenter = origin == null ? null : BuildEngine.parseLoc(origin.centerRef);
        double distance = originCenter == null ? 0 : originCenter.distance(site); // §42.5: was the removed towns.min-distance-blocks fallback — travel distance only, never a gate
        double risk = ExplorationMath.riskChance(distance, guards.size(),
                manager.plugin().getConfig().getDouble("towns.exploration.base-risk", 0.10),
                manager.plugin().getConfig().getDouble("towns.exploration.risk-per-1000-blocks", 0.05),
                manager.plugin().getConfig().getDouble("towns.exploration.guard-risk-reduction", 0.03),
                manager.plugin().getConfig().getDouble("towns.exploration.min-risk", 0.02),
                manager.plugin().getConfig().getDouble("towns.exploration.max-risk", 0.60));
        var outcome = ExplorationMath.outcome(manager.rng().nextDouble(), risk);
        int losses = ExplorationMath.losses(members.size(), outcome);
        // The fallen: settlers first, the leader last (documented in §36.3's band math).
        List<NpcRecord> fallen = new ArrayList<>();
        if (losses > 0 && !members.isEmpty()) {
            List<NpcRecord> shuffled = new ArrayList<>(members.subList(1, members.size()));
            Collections.shuffle(shuffled, manager.rng());
            List<NpcRecord> order = new ArrayList<>(shuffled);
            order.add(members.get(0));
            for (int i = 0; i < Math.min(losses, order.size()); i++) fallen.add(order.get(i));
        }
        String townName = String.valueOf(party.get("name"));
        for (NpcRecord r : fallen) manager.dieNaturally(r, "was lost on the expedition to found " + townName);
        if (outcome == ExplorationMath.Outcome.TURNED_BACK) {
            logDirector(f, "EXPEDITION_FAILED", 0, "The party to found " + townName + " was turned back — "
                    + fallen.size() + " lost, survivors returned to " + (origin == null ? "their town" : origin.name) + ". The charter is spent.");
            manager.postEvent("TOWN_EXPEDITION", "The expedition to found " + townName + " (" + f.name() + ") was turned back — "
                    + fallen.size() + " lost. No town was founded.");
            return;
        }
        Town t = createTown(f, townName, site, String.valueOf(party.get("founder")));
        for (NpcRecord r : members) if (!fallen.contains(r)) relocateToTown(r, t);
        for (NpcRecord r : guards) relocateToTown(r, t); // the escort stays as the garrison
        String how = outcome == ExplorationMath.Outcome.BLOODIED ? "bloodied (" + fallen.size() + " lost)" : "intact";
        logDirector(f, "TOWN_FOUNDED", 0, "The expedition founded " + t.name + " — arrived " + how + "; "
                + (members.size() - fallen.size()) + " settlers and " + guards.size() + " guards hold it.");
        manager.postEvent("TOWN_FOUNDED", f.name() + " founded the town of " + t.name + " — the expedition arrived " + how + ".");
    }

    /** The town a hire at this location joins: nearest town center of the faction; the capital when ambiguous (§36.1). */
    public Town townForHire(FactionsHook.FactionInfo f, Location at) {
        Town capital = capitalOf(f.id());
        if (at == null) return capital;
        Town best = capital;
        double bestDist = Double.MAX_VALUE;
        String ref = BuildEngine.locRef(at);
        for (Town t : townsOf(f.id())) {
            if (t.centerRef.isBlank()) continue;
            double d = LocRef.distance(ref, t.centerRef);
            if (d < bestDist) { bestDist = d; best = t; }
        }
        return best;
    }

    /** Where a migrating citizen lands in the destination faction (§36.4): best-scoring town with space, capital fallback. */
    public String pickMigrationTown(UUID destFactionId) {
        List<TownMath.TownSlot> slots = new ArrayList<>();
        for (Town t : townsOf(destFactionId))
            slots.add(new TownMath.TownSlot(t.id, citizensOfTown(t).size(), citizensPerTown(), t.capital, t.name));
        String picked = TownMath.pickMigrationTown(slots);
        return picked.equals(destFactionId.toString()) ? "" : picked; // capital reads blank
    }

    // ------------------------------------------------------------ mandates

    /**
     * The leader sets a town's mandate CAP; the mayor sets the town Director's mandate up to it.
     * §67 addendum 3 (1.5.28, FA-2): the LEADER gate the text leg always
     * enforced (/town mandatecap) lives HERE — the TownHub cap button
     * rendered under it, and the manager now re-judges it at execution.
     */
    public String setMandateCap(Town t, FactionsHook.FactionInfo f, UUID actor, String level) {
        if (!isLeader(f, actor)) return "Only the faction leader sets mandate caps.";
        try {
            t.mandateCap = FactionDirectorMath.Mandate.valueOf(level.toUpperCase()).name();
            var entry = directorFor(t);
            if (entry.mandate.ordinal() > FactionDirectorMath.Mandate.valueOf(t.mandateCap).ordinal())
                entry.mandate = FactionDirectorMath.Mandate.valueOf(t.mandateCap);
            manager.save();
            return null;
        } catch (Exception e) { return "Unknown mandate level: " + level; }
    }

    /**
     * Mayor (or leader) sets the town Director's mandate — clamped by the leader's cap. Returns null on success.
     * §67 addendum 3 (1.5.28, FA-2): the canManage gate (faction leader or
     * this town's mayor) the text leg always enforced (/town mandate)
     * lives HERE, at the one write path — the TownHub button rendered
     * under it, and a stale panel can no longer set a mandate the text
     * door would refuse. The refusal sentence is the text leg's own.
     */
    public String setTownMandate(Town t, FactionsHook.FactionInfo f, UUID actor, String level) {
        if (!canManage(t, f, actor)) return "Only the town's mayor or the faction leader sets its mandate.";
        FactionDirectorMath.Mandate want;
        try { want = FactionDirectorMath.Mandate.valueOf(level.toUpperCase()); }
        catch (Exception e) { return "Unknown mandate level: " + level; }
        var cap = FactionDirectorMath.Mandate.valueOf(t.mandateCap);
        if (want.ordinal() > cap.ordinal())
            return "The faction leader capped " + t.name + "'s Director at " + cap.name() + " — the mayor cannot raise it past the cap.";
        directorFor(t).mandate = want;
        manager.save();
        return null;
    }

    /**
     * Mayor approves the next project from the town plan: planner queue head, built from the TOWN chest.
     * §67 addendum (1.5.26, NEW-1): the canManage gate (faction leader or this
     * town's mayor) is judged HERE, at the one start path — the panel button
     * rendered under it, and the new /town startproject text twin calls the
     * same gated method, so neither leg can start a project the other refuses.
     */
    public String startNextProject(Town t, FactionsHook.FactionInfo f, UUID actor) {
        if (!canManage(t, f, actor)) return "Only the faction leader or " + t.name + "'s mayor starts its projects.";
        if (manager.build().activeProjectForTown(t.id) != null) return t.name + " already has a project underway.";
        var store = storeFor(t);
        if (!LocRef.valid(store.getOrDefault("plot", ""))) return "No build plot is marked for " + t.name + " yet.";
        Inventory inv = BuildEngine.chestInventoryAt(store.getOrDefault("material", ""));
        var queue = com.argutus.npcs.logic.TownPlanner.buildQueue(townTier(t), f.governmentId(), f.doctrineId(),
                industriesOfTown(t), BuildEngine.chestTotals(inv),
                citizensOfTown(t).size(), manager.townHoused(t));
        for (var p : queue) {
            if (manager.build().completedCountForTown(t.id, p.template()) > 0) continue;
            if (!p.shortfall().isEmpty()) continue;
            Location plot = BuildEngine.parseLoc(store.get("plot"));
            int idx = 0;
            for (Map<String, Object> pr : manager.town().projects) if (t.id.equals(String.valueOf(pr.get("town-id")))) idx++;
            Location origin = new Location(plot.getWorld(), plot.getBlockX() + (idx % 4) * 11,
                    plot.getWorld().getHighestBlockYAt(plot.getBlockX() + (idx % 4) * 11, plot.getBlockZ() + (idx / 4) * 11),
                    plot.getBlockZ() + (idx / 4) * 11);
            manager.build().startProject(f, p.template(), origin, store.getOrDefault("cancelMode", "stay"), storeKey(t), t.id);
            manager.save();
            return null;
        }
        return "Nothing in " + t.name + "'s plan is both unbuilt and fully stocked in its material chest.";
    }

    public Set<String> industriesOfTown(Town t) {
        Set<String> out = new HashSet<>();
        for (NpcRecord r : recordsOfTown(t, NpcKind.WORKER)) out.add(r.role().name().toLowerCase());
        return out;
    }

    // ------------------------------------------------------------ daily pass

    /** Called from NpcManager.runDaily after directorDaily(). Guarded: towns off or no Factions = no-op. */
    public void dailyTowns() {
        if (!enabled() || !manager.factions().available()) return;
        migrate();
        // Exploration parties resolve on arrival.
        for (Map<String, Object> party : new ArrayList<>(manager.town().parties)) {
            long arrive = party.get("arrive-day") instanceof Number n ? n.longValue() : Long.MAX_VALUE;
            if (day() >= arrive) {
                manager.town().parties.remove(party);
                resolveParty(party);
            }
        }
        for (var f : manager.factions().allFactions()) {
            boolean npcFaction = phase9().isNpcFaction(f.id().toString());
            for (Town t : townsOf(f.id())) {
                if (!t.capital) mayorDaily(t, f);
            }
            townBuildPass(f, npcFaction);
            if (npcFaction) npcFoundingPass(f);
        }
        manager.save();
    }

    /** Seat maintenance for one non-capital town: validity sweep, then the government's fill rule. */
    private void mayorDaily(Town t, FactionsHook.FactionInfo f) {
        var mode = selectionMode(f);
        // Validity: a mayor who died, left the town, or left the faction vacates the seat.
        if ("NPC".equals(t.mayorKind)) {
            NpcRecord r = recordById(t.mayorId);
            if (r == null || r.state() == NpcState.DEAD || r.state() == NpcState.QUIT || !effectiveTownId(r).equals(t.id)) {
                clearMayor(t); t.vacantSinceDay = day();
                logDirector(f, "MAYOR_VACATED", 0, "The mayor seat of " + t.name + " fell vacant.");
            }
        } else if ("PLAYER".equals(t.mayorKind)) {
            UUID uuid = safeUuid(t.mayorId);
            if (uuid == null || !manager.factions().playerMembers(f.id()).containsKey(uuid)
                    || !playerTownId(f.id(), uuid).equals(t.id)) {
                clearMayor(t); t.vacantSinceDay = day();
                logDirector(f, "MAYOR_VACATED", 0, "The mayor seat of " + t.name + " fell vacant.");
            }
        }
        switch (mode) {
            case NONE -> {
                if (!"NONE".equals(t.mayorKind)) {
                    clearMayor(t);
                    logDirector(f, "MAYOR_ABOLISHED", 0, t.name + " has no mayor — anarchist towns have no rulers.");
                }
            }
            case APPOINTMENT -> {
                if ("NONE".equals(t.mayorKind) && t.vacantSinceDay >= 0 && day() - t.vacantSinceDay >= vacancyFillDays())
                    autoFillMayor(t, f, "senior citizen, the seat left unfilled");
            }
            case SCOREBOARD -> {
                if ("NONE".equals(t.mayorKind) || day() >= t.termEndDay)
                    autoFillMayor(t, f, "top of the merit table — the scoreboard decides");
            }
            case ELECTION -> {
                if (t.electionOpen) {
                    if (day() >= t.electionCloseDay) closeElection(t, f);
                } else if ("NONE".equals(t.mayorKind) || (t.termEndDay >= 0 && day() >= t.termEndDay)) {
                    openElection(t, f);
                }
            }
        }
    }

    /** Non-capital towns build through their own Director book + TOWN store when their mandate allows. */
    private void townBuildPass(FactionsHook.FactionInfo f, boolean npcFaction) {
        for (Town t : townsOf(f.id())) {
            if (t.capital) continue;
            if (!t.aiEnabled) continue; // §44 (1.5.9): this town's AI is OFF — its Director starts no projects
            var entry = directorFor(t);
            var mandate = npcFaction ? FactionDirectorMath.Mandate.VICEROY : entry.mandate;
            if (!FactionDirectorMath.mandateAllows(mandate, FactionDirectorMath.Action.QUEUE_BUILDING)) continue;
            // §62 (1.5.20): citizens + housed counts threaded — a NONE-tier town's
            // founding bootstrap houses are visible to its own build pass.
            manager.build().checkAutoStartScoped(f, townTier(t), industriesOfTown(t), storeKey(t), t.id,
                    citizensOfTown(t).size(), manager.townHoused(t));
            // §68 (1.5.34, A4b): the Director's in-place densification — with
            // no project underway it may upgrade a completed house to an
            // apartment block, ONLY when spare beds cover the −2 dip
            // (the guard lives in NpcManager.directorAutoUpgrade).
            if (manager.build().activeProjectForTown(t.id) == null) manager.directorAutoUpgrade(t, f);
        }
    }

    /** NPC factions found towns themselves (SPEC §36.4): CITY capital + surplus + treasury, same exploration law. */
    private void npcFoundingPass(FactionsHook.FactionInfo f) {
        // §44 (1.5.9): founding dispatches FROM the capital — the origin town's switch gates it.
        if (!capitalAiEnabled(f.id())) return;
        if (manager.tierOf(f.id()) != PopulationTiers.Tier.CITY) return;
        Town capital = capitalOf(f.id());
        int cityAt = manager.plugin().getConfig().getInt("population.city-at", 20);
        int surplus = manager.plugin().getConfig().getInt("towns.npc-founding.surplus-citizens", 5);
        if (citizensOfTown(capital).size() < cityAt + surplus) return;
        double reserve = manager.plugin().getConfig().getDouble("towns.npc-founding.reserve-after-charter", 200);
        if (f.treasuryBalance() < charterCost() + reserve) return;
        int cap = TownMath.townCapFor(PopulationTiers.Tier.CITY,
                manager.plugin().getConfig().getInt("towns.max-towns-hamlet", 1),
                manager.plugin().getConfig().getInt("towns.max-towns-town", 2),
                manager.plugin().getConfig().getInt("towns.max-towns-city", 3));
        if (townsOf(f.id()).size() >= cap) return;
        // Site (§42, 1.5.7): own claims that satisfy the founding gates,
        // farthest first — then judged by the SHARED site survey
        // (build/SiteSurvey, the same relaxed suitability the capital
        // search uses: forest and terraform-levelable slopes qualify;
        // water, lava, foreign-claim buffer and unlevelable ground
        // refuse). The first SUITABLE claim wins; claims in ungenerated
        // chunks are evaluated by spending the shared per-cycle
        // generation budget. Pre-§42 this picked the farthest gate-
        // passing claim with NO terrain judgement at all (and read its
        // heightmap unguarded — a hybrid region-accessor hazard).
        Location capitalCenter = BuildEngine.parseLoc(capital.centerRef);
        List<Location> candidates = new ArrayList<>();
        for (String key : manager.factions().claimKeys(f.id())) {
            String[] p = key.split(":");
            if (p.length != 3) continue;
            var w = Bukkit.getWorld(p[0]);
            if (w == null) continue;
            int cx, cz;
            try { cx = Integer.parseInt(p[1]); cz = Integer.parseInt(p[2]); } catch (NumberFormatException e) { continue; }
            int topY;
            try { topY = w.getHighestBlockYAt(cx * 16 + 8, cz * 16 + 8); }
            catch (RuntimeException e) { continue; }   // ungenerated region on hybrid: the survey judges it properly below if the budget reaches it — skip the raw read
            Location site = new Location(w, cx * 16 + 8, topY, cz * 16 + 8);
            if (foundingError(f, site) != null) continue;
            candidates.add(site);
        }
        candidates.sort((a, b) -> Double.compare(
                capitalCenter == null ? 0 : b.distance(capitalCenter),
                capitalCenter == null ? 0 : a.distance(capitalCenter)));
        var survey = manager.siteSurvey();
        var budget = manager.surveyBudget();
        var foreignByWorld = new java.util.HashMap<String, java.util.Set<String>>();
        Location best = null;
        int judged = 0, unsuitable = 0;
        for (Location site : candidates) {
            var foreign = foreignByWorld.computeIfAbsent(site.getWorld().getName(),
                    wn -> survey.foreignClaimChunks(wn, f.id()));
            var verdict = survey.judgeSite(site.getWorld(), site.getBlockX(), site.getBlockZ(), budget, foreign);
            if (verdict == null) continue;   // chunks unavailable within this cycle's generation budget
            judged++;
            if (verdict == com.argutus.npcs.logic.SiteSurveyMath.Verdict.SUITABLE) {
                best = new Location(site.getWorld(), site.getBlockX(),
                        survey.groundY(site.getWorld(), site.getBlockX(), site.getBlockZ()), site.getBlockZ());
                break;
            }
            unsuitable++;
        }
        if (best == null) {
            if (judged > 0) {
                var entry0 = phase9().npcFaction(f.id().toString());
                if (entry0 != null) NpcFactionStore.logFaction(entry0, day(),
                        "Town founding deferred: the survey judged " + judged + " own-claim site(s), "
                        + unsuitable + " unsuitable (water / lava / slope beyond the terraform envelope).");
            }
            return;
        }
        // §48: themed NPC name (government pool, deterministic, collision-walked) —
        // never the pre-§48 "<Faction> N" placeholder again.
        String name = NpcTownNameMath.pick(f.governmentId(), f.id().toString(), f.name(),
                townsOf(f.id()).size(), day(), allTownNames(null));
        String err = dispatchFounding(f, capital, best, name, "the Director");
        var entry = phase9().npcFaction(f.id().toString());
        if (entry != null) NpcFactionStore.logFaction(entry, day(),
                err == null ? "Founded/settling a new town: " + name + "." : "Town founding deferred: " + err);
    }

    private void logDirector(FactionsHook.FactionInfo f, String action, double cost, String detail) {
        var entry = phase9().directorFor(f.id().toString());
        NpcFactionStore.logActivity(entry, day(), action, cost, detail, "", "");
        var npcEntry = phase9().npcFaction(f.id().toString());
        if (npcEntry != null) NpcFactionStore.logFaction(npcEntry, day(), detail);
    }
}
