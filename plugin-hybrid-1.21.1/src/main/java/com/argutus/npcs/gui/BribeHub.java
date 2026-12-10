package com.argutus.npcs.gui;

import com.argutus.npcs.NpcManager;
import com.argutus.npcs.logic.BribeMath;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * §89.9 (1.5.51) — the Bribe & Influence panel: GUI door for /bribe and
 * /npc influence|policy|nonprofit. Pick official -> favour -> confirm
 * (price + exposure risk named before coin moves). Every button runs the
 * same NpcManager call the text command runs — parity, no second path.
 */
public final class BribeHub implements Listener {
    private static final String T = "§8Bribes & Influence";
    private final NpcManager manager;
    private Consumer<Player> backToHub;
    private final Map<UUID, String> pickedOfficial = new ConcurrentHashMap<>();
    private final Map<UUID, String> pickedFavour = new ConcurrentHashMap<>();

    public BribeHub(NpcManager manager) { this.manager = manager; }

    public void setBackToHub(Consumer<Player> back) { this.backToHub = back; }

    private static ItemStack item(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(name);
        if (lore.length > 0) meta.setLore(List.of(lore));
        it.setItemMeta(meta);
        return it;
    }

    private static String loreId(ItemStack it, String prefix) {
        if (it == null || !it.hasItemMeta() || it.getItemMeta().getLore() == null) return null;
        for (String l : it.getItemMeta().getLore()) if (l.startsWith(prefix)) return l.substring(prefix.length());
        return null;
    }

    public void openMain(Player p) {
        Inventory i = Bukkit.createInventory(null, 36, T);
        i.setItem(10, item(Material.GOLD_INGOT, "§6Bribe an official", "§8act:officials", "§7Named officials, rumour-tier hints"));
        i.setItem(12, item(Material.PAPER, "§eFavour catalogue", "§8act:favours", "§7What can be bought, base prices"));
        i.setItem(14, item(Material.WRITABLE_BOOK, "§eOffers to you", "§8act:offers", "§7Accept / decline / report"));
        i.setItem(16, item(Material.BOOK, "§eYour ledger", "§8act:ledger", "§7Active favours, bribes paid, scandals"));
        i.setItem(20, item(Material.COMPASS, "§bCompany influence", "§8act:influence", "§7Lobbying, legitimacy, policy"));
        i.setItem(22, item(Material.BREAD, "§aNon-profits", "§8act:nonprofits", "§7Missions, directors, ratios"));
        i.setItem(24, item(Material.WRITABLE_BOOK, "§fPress", "§8act:press", "§7Outlets, editors, reach x credibility"));
        i.setItem(25, item(Material.RED_BANNER, "§dPolitical parties", "§8act:parties", "§7Platforms, leaders, campaigns"));
        i.setItem(18, item(Material.IRON_BARS, "§fCourts", "§8act:courts", "§7Judges, cases, precedent, appeals"));
        i.setItem(19, item(Material.SHIELD, "§aInsurance", "§8act:insurance", "§7Mutuals, premiums, claims, solvency"));
        i.setItem(21, item(Material.ENCHANTING_TABLE, "§bUniversities", "§8act:universities", "§7Rectors, students, research, unrest"));
        i.setItem(27, item(Material.GOLD_BLOCK, "§6Shareholders", "§8act:shares", "§7Votes, takeovers, poison pills, dividends"));
        i.setItem(29, item(Material.ANVIL, "§eTariffs", "§8act:tariffs", "§7Rates, embargoes, exemptions, smuggling"));
        i.setItem(31, item(Material.BELL, "§fWhistleblowers", "§8act:whistle", "§7Evidence, protection, silence"));
        if (backToHub != null) i.setItem(35, item(Material.BARRIER, "§cBack", "§8act:back"));
        p.openInventory(i);
    }

    private void openOfficials(Player p) {
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        Inventory i = Bukkit.createInventory(null, 54, T + " · Officials");
        if (f != null) {
            int slot = 0;
            for (String[] o : manager.bribeOfficials(f)) {
                if (slot >= 45) break;
                double sus = BribeMath.susceptibility(o[3]);
                i.setItem(slot++, item(Material.PLAYER_HEAD, "§e" + o[1],
                        "§8official:" + o[1], "§7" + o[2], "§7Rumour: " + BribeMath.susceptibilityHint(sus)));
            }
        }
        i.setItem(53, item(Material.BARRIER, "§cBack", "§8act:main"));
        p.openInventory(i);
    }

    private void openFavours(Player p, boolean picking) {
        Inventory i = Bukkit.createInventory(null, 54, T + " · Favours");
        int slot = 0;
        for (var e : BribeMath.favours().entrySet()) {
            if (slot >= 45) break;
            i.setItem(slot++, item(Material.PAPER, "§e" + e.getKey(),
                    "§8favour:" + e.getKey(), "§7Base price " + (long) e.getValue().doubleValue() + " coin",
                    picking ? "§7Click to choose this favour" : "§7A bribe buys a decision, never a government"));
        }
        i.setItem(53, item(Material.BARRIER, "§cBack", "§8act:main"));
        p.openInventory(i);
    }

    private void openConfirm(Player p) {
        String official = pickedOfficial.get(p.getUniqueId());
        String favour = pickedFavour.get(p.getUniqueId());
        Inventory i = Bukkit.createInventory(null, 27, T + " · Confirm");
        i.setItem(13, item(Material.GOLD_BLOCK, "§6Confirm bribe",
                "§8act:confirm",
                "§7Official: " + official,
                "§7Favour: " + favour,
                "§7Price: asking price from your company treasury",
                "§cExposure: daily discovery rolls; scandal names you, your CEO, and the official"));
        i.setItem(22, item(Material.BARRIER, "§cCancel", "§8act:main"));
        p.openInventory(i);
    }

    private void openOffers(Player p) {
        Inventory i = Bukkit.createInventory(null, 54, T + " · Offers");
        int row = 0;
        for (var b : manager.town().bribes) {
            if (!"OFFERED".equals(b.get("state"))) continue;
            if (!p.getUniqueId().toString().equals(String.valueOf(b.get("official-id")))) continue;
            if (row >= 9) break;
            int base = row * 6;
            i.setItem(base, item(Material.WRITABLE_BOOK, "§e" + b.get("company") + " (CEO " + b.get("ceo") + ")",
                    "§7" + (long) ((Number) b.get("amount")).doubleValue() + " coin for " + b.get("favour")));
            i.setItem(base + 2, item(Material.EMERALD, "§aAccept", "§8answer:accept:" + b.get("id")));
            i.setItem(base + 3, item(Material.REDSTONE, "§cDecline", "§8answer:decline:" + b.get("id")));
            i.setItem(base + 4, item(Material.BELL, "§eReport", "§8answer:report:" + b.get("id"),
                    "§7Clean act: legitimacy rises, scandal names the briber"));
            row++;
        }
        if (row == 0) i.setItem(13, item(Material.PAPER, "§7No offers await you"));
        i.setItem(53, item(Material.BARRIER, "§cBack", "§8act:main"));
        p.openInventory(i);
    }

    private void openLines(Player p, String title, List<String> lines, boolean influenceButtons) {
        Inventory i = Bukkit.createInventory(null, 54, T + " · " + title);
        int slot = 0;
        for (String line : lines) {
            if (slot >= 45) break;
            String name = line.length() > 48 ? line.substring(0, 48) : line;
            i.setItem(slot++, item(Material.PAPER, "§7" + name, "§8" + line));
        }
        if (influenceButtons) {
            i.setItem(47, item(Material.LEVER, "§eToggle my company lobbying", "§8act:toggle-influence"));
            i.setItem(49, item(Material.BELL, "§ePropose Republic policy ballot", "§8act:policy",
                    "§7Leader only; the ballot decides, never a decree"));
        }
        if (title.equals("Press")) {
            i.setItem(45, item(Material.GOLD_NUGGET, "§eAdvertise 100 (top outlet)", "§8act:press-advertise",
                    "§7Same call as /npc press advertise 100 <outlet>"));
            i.setItem(47, item(Material.GOLD_INGOT, "§eBuy top outlet", "§8act:press-buy",
                    "§7Company buys, editor retained — /npc press buy <outlet>"));
            i.setItem(49, item(Material.IRON_BARS, "§eCensor underground (leader)", "§8act:press-censor",
                    "§7Where the government allows — /npc press censor <outlet>"));
        }
        if (title.equals("Courts")) {
            i.setItem(45, item(Material.BELL, "§eAppeal top closed case", "§8act:court-appeal",
                    "§7Same call as /npc court appeal <caseId>"));
            i.setItem(47, item(Material.IRON_BARS, "§eRemove judge (leader)", "§8act:court-remove",
                    "§7Republic independence refuses — /npc court remove-judge"));
        }
        if (title.equals("Insurance")) {
            i.setItem(45, item(Material.GOLD_NUGGET, "§eEnroll my company", "§8act:insurance-enroll",
                    "§7Same call as /npc insurance enroll-company"));
            i.setItem(47, item(Material.GOLD_INGOT, "§eDonate 100", "§8act:insurance-donate",
                    "§7Same call as /npc insurance donate 100"));
            i.setItem(49, item(Material.SHIELD, "§eClaim wage-arrears", "§8act:insurance-claim",
                    "§7Same call as /npc insurance claim wage-arrears"));
        }
        if (title.equals("Universities")) {
            i.setItem(45, item(Material.GOLD_NUGGET, "§eDonate 100", "§8act:university-donate",
                    "§7Same call as /npc university donate 100"));
            i.setItem(47, item(Material.WRITABLE_BOOK, "§eOpen enrolment", "§8act:university-enroll",
                    "§7Same call as /npc university enroll"));
        }
        if (title.equals("Parties")) {
            i.setItem(45, item(Material.GOLD_NUGGET, "§eDonate 100 (top party)", "§8act:party-donate",
                    "§7Same call as /npc party donate 100 <party>"));
            i.setItem(47, item(Material.BELL, "§eCampaign (top party)", "§8act:party-campaign",
                    "§7Party leader/faction leader — /npc party campaign <party>"));
            i.setItem(49, item(Material.IRON_BARS, "§eBan top party (leader)", "§8act:party-ban",
                    "§7Where the government allows — /npc party ban <party>"));
        }
        if (title.equals("Shareholders")) {
            i.setItem(45, item(Material.GOLD_BLOCK, "§eAdopt poison pill (my company)", "§8act:shares-pill",
                    "§7Same call as /npc shares pill"));
            i.setItem(47, item(Material.EMERALD, "§aVote YES (top open vote)", "§8act:shares-vote-yes",
                    "§7Same call as /npc shares vote <id> yes"));
            i.setItem(49, item(Material.REDSTONE, "§cVote NO (top open vote)", "§8act:shares-vote-no",
                    "§7Same call as /npc shares vote <id> no"));
        }
        if (title.equals("Tariffs")) {
            i.setItem(45, item(Material.GOLD_NUGGET, "§eBuy exemption (my company)", "§8act:tariff-exempt",
                    "§7Where sold — /npc tariff exempt"));
            i.setItem(47, item(Material.ANVIL, "§eSet rate 10% (leader/ballot)", "§8act:tariff-set",
                    "§7Same call as /npc tariff set 10"));
        }
        if (title.equals("Whistleblowers")) {
            i.setItem(45, item(Material.BELL, "§eProtect top whistleblower (leader)", "§8act:whistle-protect",
                    "§7Same call as /npc whistle protect <id>"));
            i.setItem(47, item(Material.WRITABLE_BOOK, "§eReport top whistleblower (leader)", "§8act:whistle-report",
                    "§7Same call as /npc whistle report <id>"));
            i.setItem(49, item(Material.GOLD_INGOT, "§eBuy silence (accused CEO)", "§8act:whistle-silence",
                    "§7Same call as /npc whistle silence <id>"));
        }
        i.setItem(53, item(Material.BARRIER, "§cBack", "§8act:main"));
        p.openInventory(i);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (!e.getView().getTitle().startsWith(T)) return;
        e.setCancelled(true);
        ItemStack it = e.getCurrentItem();
        if (it == null) return;
        String act = loreId(it, "§8act:");
        String official = loreId(it, "§8official:");
        String favour = loreId(it, "§8favour:");
        String answer = loreId(it, "§8answer:");
        if (official != null) {
            pickedOfficial.put(p.getUniqueId(), official);
            openFavours(p, true);
            return;
        }
        if (favour != null) {
            if (pickedOfficial.containsKey(p.getUniqueId())) {
                pickedFavour.put(p.getUniqueId(), favour);
                openConfirm(p);
            }
            return;
        }
        if (answer != null) {
            String[] parts = answer.split(":", 2);
            String err = manager.answerBribe(p, parts[1], parts[0]);
            p.sendMessage(err == null ? "Done: " + parts[0] + "." : err);
            openOffers(p);
            return;
        }
        if (act == null) return;
        switch (act) {
            case "main" -> openMain(p);
            case "back" -> { if (backToHub != null) backToHub.accept(p); }
            case "officials" -> openOfficials(p);
            case "favours" -> { pickedOfficial.remove(p.getUniqueId()); openFavours(p, false); }
            case "offers" -> openOffers(p);
            case "ledger" -> openLines(p, "Ledger", manager.bribeLedgerLines(p), false);
            case "influence" -> {
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                openLines(p, "Influence", f == null ? List.of("You are in no faction.") : manager.influenceLines(f), true);
            }
            case "press" -> {
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                openLines(p, "Press", f == null ? List.of("You are in no faction.") : manager.pressLines(f), false);
            }
            case "parties" -> {
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                openLines(p, "Parties", f == null ? List.of("You are in no faction.") : manager.partyLines(f), false);
            }
            case "press-advertise", "press-buy", "press-censor" -> {
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                String top = null;
                if (f != null) for (var o : manager.town().pressOutlets)
                    if (f.id().toString().equals(o.get("faction-id")) && !"CLOSED".equals(o.get("state"))) {
                        if (act.equals("press-censor") && !"underground".equals(o.get("kind"))) continue;
                        top = String.valueOf(o.get("name")); break;
                    }
                if (top == null) { p.sendMessage("No outlet here for that act."); break; }
                String err = switch (act) {
                    case "press-advertise" -> manager.pressAdvertise(p, 100, top);
                    case "press-buy" -> manager.pressBuy(p, top);
                    default -> manager.pressCensor(p, top, true);
                };
                p.sendMessage(err == null ? "Done: " + top + "." : err);
                openLines(p, "Press", manager.pressLines(f), false);
            }
            case "party-donate", "party-campaign", "party-ban" -> {
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                String top = null;
                if (f != null) for (var x : manager.town().politicalParties)
                    if (f.id().toString().equals(x.get("faction-id")) && "ACTIVE".equals(x.get("state"))) {
                        top = String.valueOf(x.get("name")); break;
                    }
                if (top == null) { p.sendMessage("No active party here."); break; }
                String err = switch (act) {
                    case "party-donate" -> manager.partyDonate(p, 100, top, false);
                    case "party-campaign" -> manager.partyAct(p, "campaign", top);
                    default -> manager.partyAct(p, "ban", top);
                };
                p.sendMessage(err == null ? "Done: " + top + "." : err);
                openLines(p, "Parties", manager.partyLines(f), false);
            }
            case "courts" -> {
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                openLines(p, "Courts", f == null ? List.of("You are in no faction.") : manager.courtLines(f), false);
            }
            case "insurance" -> {
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                openLines(p, "Insurance", f == null ? List.of("You are in no faction.") : manager.insuranceLines(f), false);
            }
            case "universities" -> {
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                openLines(p, "Universities", f == null ? List.of("You are in no faction.") : manager.universityLines(f), false);
            }
            case "court-appeal", "court-remove" -> {
                String err;
                if (act.equals("court-remove")) err = manager.courtAct(p, "remove-judge", "");
                else {
                    var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                    String top = null;
                    if (f != null) for (var c : manager.town().courtCases)
                        if (f.id().toString().equals(c.get("faction-id")) && "CLOSED".equals(c.get("state"))) {
                            top = String.valueOf(c.get("id")); break;
                        }
                    err = top == null ? "No closed case to appeal." : manager.courtAct(p, "appeal", top);
                }
                p.sendMessage(err == null ? "Done." : err);
                var f2 = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                if (f2 != null) openLines(p, "Courts", manager.courtLines(f2), false);
            }
            case "insurance-enroll", "insurance-donate", "insurance-claim" -> {
                String err = switch (act) {
                    case "insurance-enroll" -> manager.insuranceAct(p, "enroll-company", "", 0);
                    case "insurance-donate" -> manager.insuranceAct(p, "donate", "", 100);
                    default -> manager.insuranceAct(p, "claim", "wage-arrears", 0);
                };
                p.sendMessage(err == null ? "Done." : err);
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                if (f != null) openLines(p, "Insurance", manager.insuranceLines(f), false);
            }
            case "university-donate", "university-enroll" -> {
                String err = act.equals("university-donate")
                        ? manager.universityAct(p, "donate", "", 100)
                        : manager.universityAct(p, "enroll", "", 0);
                p.sendMessage(err == null ? "Done." : err);
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                if (f != null) openLines(p, "Universities", manager.universityLines(f), false);
            }
            case "shares", "tariffs", "whistle" -> {
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                if (f == null) { p.sendMessage("You are in no faction."); break; }
                switch (act) {
                    case "shares" -> openLines(p, "Shareholders", manager.shareholderLines(f), false);
                    case "tariffs" -> openLines(p, "Tariffs", manager.tariffLines(f), false);
                    default -> openLines(p, "Whistleblowers", manager.whistleLines(f), false);
                }
            }
            case "shares-pill", "shares-vote-yes", "shares-vote-no" -> {
                String err;
                if (act.equals("shares-pill")) err = manager.sharesAct(p, "pill", null, null);
                else {
                    String top = null;
                    for (var v : manager.town().shareholderVotes)
                        if ("OPEN".equals(v.get("state"))) { top = String.valueOf(v.get("id")); break; }
                    err = top == null ? "No open shareholder vote."
                            : manager.sharesAct(p, "vote", top, act.endsWith("yes") ? "yes" : "no");
                }
                p.sendMessage(err == null ? "Done." : err);
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                if (f != null) openLines(p, "Shareholders", manager.shareholderLines(f), false);
            }
            case "tariff-exempt", "tariff-set" -> {
                String err = act.equals("tariff-exempt")
                        ? manager.tariffAct(p, "exempt", "") : manager.tariffAct(p, "set", "10");
                p.sendMessage(err == null ? "Done." : err);
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                if (f != null) openLines(p, "Tariffs", manager.tariffLines(f), false);
            }
            case "whistle-protect", "whistle-report", "whistle-silence" -> {
                String top = null;
                for (var w : manager.town().whistleblowers)
                    if ("PENDING".equals(w.get("state"))) { top = String.valueOf(w.get("id")); break; }
                String err = top == null ? "No pending whistleblower."
                        : manager.whistleAct(p, act.substring("whistle-".length()), top);
                p.sendMessage(err == null ? "Done." : err);
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                if (f != null) openLines(p, "Whistleblowers", manager.whistleLines(f), false);
            }
            case "nonprofits" -> {
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                List<String> lines = manager.nonprofitLines(f == null ? null : f.id());
                openLines(p, "Non-profits", lines.isEmpty() ? List.of("No non-profits chartered here.") : lines, false);
            }
            case "toggle-influence" -> {
                var co = manager.companies().available() ? manager.companies().companyOf(p.getUniqueId()) : null;
                if (co == null) { p.sendMessage("You do not run a company."); return; }
                boolean on = Boolean.TRUE.equals(manager.town().companyInfluence
                        .getOrDefault(co.id().toString(), Map.of()).get("opt-in"));
                String err = manager.influenceToggle(p, on ? "off" : "on", null);
                p.sendMessage(err == null ? co.name() + " lobbying " + (on ? "OFF" : "ON") + "." : err);
            }
            case "policy" -> {
                String err = manager.proposePolicyBallot(p);
                p.sendMessage(err == null ? "Policy ballot proposed — members vote in /npc vote." : err);
            }
            case "confirm" -> {
                String off = pickedOfficial.remove(p.getUniqueId());
                String fav = pickedFavour.remove(p.getUniqueId());
                if (off == null || fav == null) { openMain(p); return; }
                String err = manager.offerBribe(p, off, fav, 0);
                p.sendMessage(err == null ? "Offer made to " + off + " for " + fav + "." : err);
                p.closeInventory();
            }
            default -> { }
        }
    }
}
