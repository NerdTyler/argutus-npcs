package com.argutus.npcs.command;

import com.argutus.npcs.MercenaryManager;
import com.argutus.npcs.NpcManager;
import com.argutus.npcs.gui.MercenaryHub;
import com.argutus.npcs.logic.MercenaryMath;
import com.argutus.npcs.store.MercenaryStore;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * /merc — FULL text parity with the mercenary board + membership +
 * captain pages (§29.4/§29.6/§29.10 Interface Law). Console-safe
 * `status` is the admin/RCON surface in the house pattern.
 */
public final class MercCommand implements CommandExecutor, TabCompleter {
    private final MercenaryHub hub;
    private final NpcManager manager;
    private final MercenaryManager merc;

    public MercCommand(MercenaryHub hub, NpcManager manager) {
        this.hub = hub;
        this.manager = manager;
        this.merc = manager.mercenary();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length >= 1 && args[0].equalsIgnoreCase("status")) { merc.statusLines().forEach(sender::sendMessage); return true; }
        if (!(sender instanceof Player p)) { sender.sendMessage("Players only (console: /merc status)."); return true; }
        if (args.length == 0) { hub.openBoard(p); return true; }
        switch (args[0].toLowerCase()) {
            case "board" -> merc.boardLines().forEach(sender::sendMessage);
            case "hire" -> hire(p, args);
            case "fleet" -> fleet(p, args);
            case "renew" -> {
                if (args.length < 3) { sender.sendMessage("Usage: /merc renew <contract-id> <extra-days>"); return true; }
                var c = mercStore().contract(args[1]);
                if (c == null) { sender.sendMessage("No contract " + args[1] + "."); return true; }
                try {
                    String err = merc.renewContract(c, hirerForContract(p, c), Integer.parseInt(args[2]));
                    sender.sendMessage(err == null ? "Renewed — re-quoted at the band's current size and reputation." : "§c" + err);
                } catch (NumberFormatException e) { sender.sendMessage("Days must be a number."); }
            }
            case "release" -> {
                if (args.length < 2) { sender.sendMessage("Usage: /merc release <contract-id> — early release is negotiated: the release fee applies."); return true; }
                var c = mercStore().contract(args[1]);
                if (c == null) { sender.sendMessage("No contract " + args[1] + "."); return true; }
                String err = merc.releaseContract(p, c, hirerForContract(p, c));
                sender.sendMessage(err == null ? "Released — fee paid, the ledger records who ended it and how." : "§c" + err);
            }
            case "contracts" -> merc.contractLines(hirerForPlayer(p), p).forEach(sender::sendMessage);
            case "join" -> {
                if (args.length < 2) { sender.sendMessage("Usage: /merc join <band-id|name> — terms are on the board first (/merc board)."); return true; }
                var b = bandArg(args, 1);
                if (b == null) { sender.sendMessage("No such band — see /merc board."); return true; }
                String err = merc.joinBand(p, b);
                sender.sendMessage(err == null ? "§aYou sell your sword to " + merc.displayName(b) + " now. Employment, not allegiance — your faction membership is untouched."
                        : "§c" + err);
            }
            case "leave" -> {
                String err = merc.leaveBand(p, false);
                sender.sendMessage(err == null ? "Done — see /merc standing for the record it left." : "§c" + err);
            }
            case "standing" -> merc.standingLines(p).forEach(sender::sendMessage);
            case "calls" -> {
                var m = mercStore().members.get(p.getUniqueId().toString());
                if (m == null || m.callContract.isBlank()) { sender.sendMessage("No outstanding call."); return true; }
                var c = mercStore().contract(m.callContract);
                var b = mercStore().band(m.bandId);
                sender.sendMessage(c == null || b == null ? "That call has lapsed." : merc.callText(b, c));
                sender.sendMessage("Answer with /merc answer — an invitation, never a summons on your person.");
            }
            case "answer" -> {
                String err = merc.answerCall(p);
                sender.sendMessage(err == null ? "§aCall answered — the BAND SERVICE flag flies: your conduct in this operation ledgers to the band under the employer's command responsibility." : "§c" + err);
            }
            case "accept-captain" -> {
                String err = merc.acceptCaptaincy(p);
                sender.sendMessage(err == null ? "§aThe sword is yours. Contracts now arrive as proposals — /merc offers." : "§c" + err);
            }
            case "offers" -> {
                var b = merc.bandCaptainedBy(p);
                if (b == null) { sender.sendMessage("You do not captain a band."); return true; }
                boolean any = false;
                for (var o : mercStore().offers) {
                    if (!o.bandId.equals(b.id) || !"PENDING".equals(o.state)) continue;
                    any = true;
                    sender.sendMessage("§e" + o.id + " §7" + o.type + " from " + o.hirerName + " · " + o.termDays + "d · signing "
                            + (long) o.signing + " · wage " + (long) o.dailyWage + "/day" + (o.targetName.isBlank() ? "" : " · " + o.targetName));
                    sender.sendMessage("  §7" + o.advice);
                }
                if (!any) sender.sendMessage("No pending offers. A famous band is bid for; a new one waits.");
                sender.sendMessage("§7Answer: /merc accept <id> · /merc decline <id>");
            }
            case "accept" -> {
                if (args.length < 2) { sender.sendMessage("Usage: /merc accept <offer-id>"); return true; }
                String err = merc.answerOffer(p, args[1], true);
                sender.sendMessage(err == null ? "§aSigned — personally. The calls go out." : "§c" + err);
            }
            case "decline" -> {
                if (args.length < 2) { sender.sendMessage("Usage: /merc decline <offer-id>"); return true; }
                String err = merc.answerOffer(p, args[1], false);
                sender.sendMessage(err == null ? "Declined." : "§c" + err);
            }
            case "found" -> {
                if (args.length < 2) { sender.sendMessage("Usage: /merc found <band name> — you become its first captain; the charter recruits its floor of citizen soldiers at the §4.1 fee. Registered on the MERCENARY board only — your one-company membership is untouched."); return true; }
                String err = merc.foundBand(p, String.join(" ", Arrays.copyOfRange(args, 1, args.length)));
                sender.sendMessage(err == null ? "§aCharter sealed. Manage it with /merc band — and remember: the roster is paid before the captain draws." : "§c" + err);
            }
            case "band" -> band(p, args);
            case "help" -> help(sender);
            default -> help(sender);
        }
        return true;
    }

    private MercenaryStore mercStore() { return manager.mercStore(); }

    private MercenaryStore.BandRec bandArg(String[] args, int from) {
        String key = String.join(" ", Arrays.copyOfRange(args, from, args.length)).replace('_', ' ');
        var byId = mercStore().band(key);
        if (byId != null) return byId;
        return mercStore().bandByName(key);
    }

    /** The signing principal for a player action: faction (leader/officer) for war contracts, company for escorts, personal for bodyguards. */
    public MercenaryManager.Hirer hirerForPlayer(Player p) {
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        return f == null ? merc.playerHirer(p) : merc.factionHirer(f);
    }

    private MercenaryManager.Hirer hirerForContract(Player p, MercenaryStore.ContractRec c) {
        return switch (c.hirerKind) {
            case "FACTION" -> {
                var f = manager.factions().available() ? manager.factions().byId(UUID.fromString(c.hirerId)) : null;
                yield f == null ? null : merc.factionHirer(f);
            }
            case "COMPANY" -> {
                var co = manager.companies().available() ? manager.companies().byId(UUID.fromString(c.hirerId)) : null;
                yield co == null ? null : merc.companyHirer(co.id(), co.name());
            }
            default -> merc.playerHirer(p);
        };
    }

    private void hire(Player p, String[] args) {
        if (args.length < 4) {
            p.sendMessage("Usage: /merc hire <band-id> <garrison|field|escort|bodyguard> <term-days> [target] [roe]");
            p.sendMessage("Targets: garrison = claim key (default: the claim you stand in) · field = enemy faction name · escort = route name · bodyguard = none (personal purse).");
            return;
        }
        var b = bandArg(new String[]{args[1]}, 0);
        if (b == null) { p.sendMessage("No such band — see /merc board."); return; }
        var type = MercenaryMath.ContractType.parse(args[2]);
        if (type == null) { p.sendMessage("Types: garrison | field | escort | bodyguard."); return; }
        int days;
        try { days = Integer.parseInt(args[3]); } catch (NumberFormatException e) { p.sendMessage("Term days must be a number."); return; }
        String target = "", targetName = "";
        String roe = "SOLDIERS_ONLY";
        if (args.length >= 6) roe = args[args.length - 1].toUpperCase();
        MercenaryManager.Hirer hirer;
        switch (type) {
            case BODYGUARD -> hirer = merc.playerHirer(p);
            case ESCORT -> {
                var co = manager.companies().available() ? manager.companies().companyOf(p.getUniqueId()) : null;
                if (co != null) hirer = merc.companyHirer(co.id(), co.name());
                else {
                    var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                    if (f == null) { p.sendMessage("Escorts are signed by a company (yours) or your faction."); return; }
                    hirer = merc.factionHirer(f);
                }
                target = args.length >= 5 ? String.join(" ", Arrays.copyOfRange(args, 4, roeGiven(args) ? args.length - 1 : args.length)) : "caravan route";
                targetName = target;
            }
            case GARRISON -> {
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                if (f == null) { p.sendMessage("Garrisons are posted by factions."); return; }
                if (!canSignWar(p, f)) { p.sendMessage("Faction contracts are signed by the leader or an officer."); return; }
                hirer = merc.factionHirer(f);
                if (args.length >= 5) target = args[4];
                else {
                    var loc = p.getLocation();
                    target = loc.getWorld().getName() + ":" + (loc.getBlockX() >> 4) + ":" + (loc.getBlockZ() >> 4);
                }
                if (!manager.factions().claimKeys(f.id()).contains(target)) { p.sendMessage("That claim is not your faction's — a garrison posts to your own claims."); return; }
                targetName = target;
            }
            case FIELD_SERVICE -> {
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                if (f == null) { p.sendMessage("Field service is a faction signature."); return; }
                if (!canSignWar(p, f)) { p.sendMessage("Faction contracts are signed by the leader or an officer."); return; }
                hirer = merc.factionHirer(f);
                if (args.length < 5) { p.sendMessage("Field service needs a target: the enemy faction's name (a DECLARED war — bands never launder an undeclared one)."); return; }
                String enemyName = String.join(" ", Arrays.copyOfRange(args, 4, roeGiven(args) ? args.length - 1 : args.length));
                var enemy = findFaction(enemyName);
                if (enemy == null) { p.sendMessage("No faction named " + enemyName + "."); return; }
                target = enemy.id().toString();
                targetName = enemy.name();
            }
            default -> { return; }
        }
        String err = merc.hireBand(hirer, b, type, days, target, targetName, roe, "PLAYER:" + p.getUniqueId());
        if (err == null) {
            boolean playerCaptain = b.captainKey.startsWith("PLAYER:");
            p.sendMessage(playerCaptain
                    ? "§aOffer sent to Captain " + b.captainName + " personally — a player-captain signs their own contracts. Watch /merc contracts."
                    : "§aSigned. " + merc.displayName(b) + " is yours for " + days + " days — pay them daily or they leave, and the debt is public.");
        } else p.sendMessage("§c" + err);
    }

    private boolean roeGiven(String[] args) {
        String last = args[args.length - 1].toUpperCase();
        return last.equals("WEAPONS_FREE") || last.equals("SOLDIERS_ONLY") || last.equals("CAPTURE_PREFERRED");
    }

    private boolean canSignWar(Player p, com.argutus.npcs.hook.FactionsHook.FactionInfo f) {
        if (f.leader() != null && f.leader().equals(p.getUniqueId())) return true;
        String rank = manager.factions().rankOf(f.id(), p.getUniqueId());
        return rank != null && (rank.equalsIgnoreCase("OFFICER") || rank.equalsIgnoreCase("LEADER"));
    }

    private com.argutus.npcs.hook.FactionsHook.FactionInfo findFaction(String name) {
        if (!manager.factions().available()) return null;
        for (var f : manager.factions().allFactions()) if (f.name().equalsIgnoreCase(name)) return f;
        return null;
    }

    private void band(Player p, String[] args) {
        var b = merc.bandCaptainedBy(p);
        if (args.length >= 2) {
            switch (args[1].toLowerCase()) {
                case "recruit" -> {
                    if (b == null) { p.sendMessage("You do not captain a band."); return; }
                    String err = merc.recruitCitizen(p, b);
                    p.sendMessage(err == null ? "§aRecruited — a full citizen record, employer of record: the band." : "§c" + err);
                    return;
                }
                case "officer" -> {
                    if (args.length < 3) { p.sendMessage("Usage: /merc band officer <member name> — raise a roster member to officer rank (the deposition board)."); return; }
                    String err = merc.setOfficer(p, String.join(" ", Arrays.copyOfRange(args, 2, args.length)), true);
                    p.sendMessage(err == null ? "§aOfficer raised." : "§c" + err);
                    return;
                }
                case "release" -> {
                    if (args.length < 3) { p.sendMessage("Usage: /merc band release <member name> — the captain's clean mid-contract release."); return; }
                    String err = merc.captainReleaseMember(p, String.join(" ", Arrays.copyOfRange(args, 2, args.length)));
                    p.sendMessage(err == null ? "§aReleased clean." : "§c" + err);
                    return;
                }
                case "depose" -> {
                    String err = merc.callDeposition(p);
                    p.sendMessage(err == null ? "§aDeposition called — officers vote with /merc band vote yes|no. Majority of ALL officers deposes." : "§c" + err);
                    return;
                }
                case "vote" -> {
                    if (args.length < 3) { p.sendMessage("Usage: /merc band vote yes|no"); return; }
                    String err = merc.castDepositionVote(p, args[2].equalsIgnoreCase("yes"));
                    p.sendMessage(err == null ? "§aVote cast." : "§c" + err);
                    return;
                }
                case "disband" -> {
                    String err = merc.disbandBand(p);
                    p.sendMessage(err == null ? "§aDisbanded — wages paid first, citizens scattered, the name retires to the Annals." : "§c" + err);
                    return;
                }
                default -> { /* fall through to the management view */ }
            }
        }
        if (b == null) {
            var memberBand = merc.bandOf(p.getUniqueId());
            if (memberBand == null) { p.sendMessage("You neither captain nor serve in a band. Found one: /merc found <name> — or join one: /merc join <band>."); return; }
            merc.standingLines(p).forEach(p::sendMessage);
            return;
        }
        hub.openCaptain(p);
    }

    private void help(CommandSender s) {
        s.sendMessage("§eArgutus Mercenaries (§29) — one board, one law, posted prices");
        s.sendMessage("/merc — the board (GUI) · /merc board — the board as text");
        s.sendMessage("/merc hire <band> <garrison|field|escort|bodyguard> <days> [target] [roe] — sign at the posted price");
        s.sendMessage("/merc fleet <band> <blockade|convoy|portguard> <days> [enemy faction] — naval service (§29.11; the board's Fleet buttons sign the same)");
        s.sendMessage("/merc renew <contract> <days> · /merc release <contract> · /merc contracts — yours, both directions");
        s.sendMessage("/merc join <band> · /merc leave · /merc standing · /merc calls · /merc answer — sell your sword (§29.6)");
        s.sendMessage("/merc found <name> — found your own band (§29.10); it never touches your company membership");
        s.sendMessage("/merc band — captain's page · band recruit · band officer <name> · band release <name> · band depose · band vote yes|no · band disband");
        s.sendMessage("/merc offers · /merc accept <id> · /merc decline <id> · /merc accept-captain — a captain signs personally");
        s.sendMessage("/merc status — admin/RCON overview");
        s.sendMessage("§7UNPAID = THEY LEAVE: one missed payday warns, the second voids — and the debt is public. A player is never forced into PvP: calls are invitations.");
    }


    /** §29.11 fleet service: /merc fleet <band> <blockade|convoy|portguard> <days> [target faction] — same board, no new grammar family. */
    private void fleet(Player p, String[] args) {
        if (args.length < 4) { p.sendMessage("Usage: /merc fleet <band-id|name> <blockade|convoy|portguard> <days> [enemy faction for blockade]"); return; }
        var b = bandArg(args, 1);
        if (b == null) { p.sendMessage("No such band — see /merc board (naval bands show their capability + sea record)."); return; }
        int days;
        try { days = Integer.parseInt(args[3]); } catch (NumberFormatException e) { p.sendMessage("Days must be a number."); return; }
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        MercenaryManager.Hirer hirer;
        String target = "", targetName = "";
        String kind = args[2].toLowerCase();
        if (kind.equals("convoy") && f == null) {
            var co = manager.companies().available() ? manager.companies().companyOf(p.getUniqueId()) : null;
            if (co == null) { p.sendMessage("Convoy escorts are signed by a faction or your company."); return; }
            hirer = merc.companyHirer(co.id(), co.name());
            targetName = "caravan route (sea)";
        } else {
            if (f == null) { p.sendMessage("Fleet service is signed by factions (companies: convoy only)."); return; }
            if (!canSignWar(p, f)) { p.sendMessage("Faction contracts are signed by the leader or an officer."); return; }
            hirer = merc.factionHirer(f);
            if (kind.equals("blockade")) {
                if (args.length < 5) { p.sendMessage("Blockade service needs the enemy faction's name (a DECLARED war, §B2)."); return; }
                var enemy = findFaction(String.join(" ", Arrays.copyOfRange(args, 4, args.length)));
                if (enemy == null) { p.sendMessage("No such faction."); return; }
                target = enemy.id().toString(); targetName = enemy.name();
            } else targetName = kind.equals("portguard") ? "home port" : "caravan route (sea)";
        }
        String err = merc.hireFleet(hirer, b, kind, days, target, targetName, "SOLDIERS_ONLY", "PLAYER:" + p.getUniqueId());
        p.sendMessage(err == null ? "§aFleet service signed. " + merc.displayName(b) + " sails for you — unpaid, they sail HOME, and the debt is public (§29.11)." : "§c" + err);
    }

    /** §67 addendum 3 (1.5.28, FA-8): band completion offers BOTH forms the
     *  parser resolves — the id and the name (spaces as underscores, the
     *  bandArg convention) — for every band that isn't dissolved. */
    private List<String> bandCompletions() {
        List<String> out = new ArrayList<>();
        for (var b : mercStore().bands.values()) {
            if ("DISSOLVED".equals(b.state)) continue;
            out.add(b.id);
            if (b.name != null && !b.name.isBlank()) out.add(b.name.replace(' ', '_'));
        }
        return out;
    }

    /** §67 addendum 3 (1.5.28, FA-8): the caller's own hirer identities —
     *  the principals renewContract/releaseContract will accept from them
     *  (the manager re-judges the hirer at execution; completion offers
     *  exactly the contracts one of these principals signed). */
    private List<String[]> hirerIdentities(Player p) {
        List<String[]> out = new ArrayList<>();
        out.add(new String[]{"PLAYER", p.getUniqueId().toString()});
        if (manager.factions().available()) {
            var f = manager.factions().factionOf(p.getUniqueId());
            if (f != null) out.add(new String[]{"FACTION", f.id().toString()});
        }
        if (manager.companies().available()) {
            var co = manager.companies().companyOf(p.getUniqueId());
            if (co != null) out.add(new String[]{"COMPANY", co.id().toString()});
        }
        return out;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) return List.of("board", "hire", "fleet", "renew", "release", "contracts", "join", "leave", "standing",
                "calls", "answer", "accept-captain", "offers", "accept", "decline", "found", "band", "status", "help");
        if (args.length == 2 && args[0].equalsIgnoreCase("hire")) return bandCompletions();
        if (args.length == 3 && args[0].equalsIgnoreCase("hire")) return List.of("garrison", "field", "escort", "bodyguard");
        // §67 addendum 3 (1.5.28, FA-8): hire target (arg 5) by contract type —
        // field names its enemy faction, garrison one of your faction's claim
        // keys; escort's target is free route text and bodyguard has none.
        if (args.length == 5 && args[0].equalsIgnoreCase("hire") && sender instanceof Player hp) {
            List<String> out = new ArrayList<>();
            if (args[2].equalsIgnoreCase("field") && manager.factions().available())
                for (var f : manager.factions().allFactions()) out.add(f.name());
            else if (args[2].equalsIgnoreCase("garrison") && manager.factions().available()) {
                var f = manager.factions().factionOf(hp.getUniqueId());
                if (f != null) out.addAll(manager.factions().claimKeys(f.id()));
            }
            return out;
        }
        // §67 addendum 3 (1.5.28, FA-8): the ROE slot — the parser reads the
        // LAST argument as the ROE whenever one is present; field targets are
        // multi-token names, so their continuation rides along here too.
        if (args.length >= 6 && args[0].equalsIgnoreCase("hire")) {
            List<String> out = new ArrayList<>(List.of("WEAPONS_FREE", "SOLDIERS_ONLY", "CAPTURE_PREFERRED"));
            if (args[2].equalsIgnoreCase("field") && manager.factions().available())
                for (var f : manager.factions().allFactions()) out.add(f.name());
            return out;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("fleet")) return bandCompletions();
        if (args.length == 3 && args[0].equalsIgnoreCase("fleet")) return List.of("blockade", "convoy", "portguard");
        if (args.length == 5 && args[0].equalsIgnoreCase("fleet") && args[2].equalsIgnoreCase("blockade")
                && manager.factions().available()) {
            List<String> out = new ArrayList<>();
            for (var f : manager.factions().allFactions()) out.add(f.name());
            return out;
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("renew") || args[0].equalsIgnoreCase("release"))) {
            // §67 addendum 3 (1.5.28, FA-8): scoped to the caller's actionable
            // set — live contracts signed by one of the caller's own principals.
            List<String> out = new ArrayList<>();
            if (sender instanceof Player cp) {
                var ids = hirerIdentities(cp);
                for (var c : mercStore().contracts.values()) {
                    if (!c.live()) continue;
                    for (String[] id : ids) if (id[0].equals(c.hirerKind) && id[1].equals(c.hirerId)) { out.add(c.id); break; }
                }
            }
            return out;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("join")) return bandCompletions();
        if (args.length == 2 && (args[0].equalsIgnoreCase("accept") || args[0].equalsIgnoreCase("decline"))) {
            // §67 addendum 3 (1.5.28, FA-8): only the caller's own band's
            // PENDING offers — the set /merc offers lists and answerOffer accepts.
            List<String> out = new ArrayList<>();
            if (sender instanceof Player cp) {
                var b = merc.bandCaptainedBy(cp);
                if (b != null) for (var o : mercStore().offers)
                    if (o.bandId.equals(b.id) && "PENDING".equals(o.state)) out.add(o.id);
            }
            return out;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("band")) return List.of("recruit", "officer", "release", "depose", "vote", "disband");
        if (args.length == 3 && args[0].equalsIgnoreCase("band") && args[1].equalsIgnoreCase("vote")) return List.of("yes", "no");
        // 1.5.27 (PD-5): officer/release take a member name — offer the same
        // names the manager calls resolve (officer: sellswords + citizen roster;
        // release: sellsword members only, exactly as captainReleaseMember reads).
        if (args.length == 3 && args[0].equalsIgnoreCase("band")
                && (args[1].equalsIgnoreCase("officer") || args[1].equalsIgnoreCase("release")) && sender instanceof Player cp) {
            var b = merc.bandCaptainedBy(cp);
            if (b == null) return List.of();
            List<String> out = new ArrayList<>();
            for (var m : mercStore().membersOf(b.id)) out.add(m.name);
            if (args[1].equalsIgnoreCase("officer"))
                for (String cid : b.roster) { var r = manager.recordById(cid); if (r != null) out.add(r.name()); }
            return out;
        }
        return List.of();
    }
}
