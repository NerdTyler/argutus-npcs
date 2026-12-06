package com.argutus.npcs.gui;

import com.argutus.npcs.MercenaryManager;
import com.argutus.npcs.NpcManager;
import com.argutus.npcs.logic.GuiSteps;
import com.argutus.npcs.logic.MercenaryMath;
import com.argutus.npcs.store.MercenaryStore;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.*;
import java.util.function.Consumer;

/**
 * The mercenary board GUI (§29.4): the SAME board behind both doors —
 * /merc, the /npc hub button, and Factions' /f mercenary reflective
 * door (ArgutusNpcs#openMercenaryBoard). Pages: Board / Band detail
 * (hire + join) / Membership / Captain management / Found a Band.
 * Text parity for every action lives in MercCommand.
 */
public final class MercenaryHub implements Listener {
    private static final String T = "§8Argutus Mercenaries";
    private final NpcManager manager;
    private final MercenaryManager merc;
    private Consumer<Player> backToHub;
    private final Map<UUID, String> selectedBand = new HashMap<>();
    private final Map<UUID, Boolean> disbandArmed = new HashMap<>();
    private final Map<UUID, Integer> hireDaysSel = new HashMap<>(); // §67 (V-39): the GUI hire term (default 7, as before)
    private final Map<UUID, String> hireRoeSel = new HashMap<>(); // §67 (V-39): the GUI rules of engagement (default SOLDIERS_ONLY)
    private final Map<UUID, String> selectedContract = new HashMap<>(); // §67 (V-41)
    private final Map<UUID, String> releaseArm = new HashMap<>(); // §67 (V-42): two-click release arm (contract id)

    private int hireDays(Player p) { return hireDaysSel.getOrDefault(p.getUniqueId(), 7); }
    private String hireRoe(Player p) { return hireRoeSel.getOrDefault(p.getUniqueId(), "SOLDIERS_ONLY"); }

    /** The same war-signature gate MercCommand applies: leader or officer rank. */
    private boolean canSignWar(Player p, com.argutus.npcs.hook.FactionsHook.FactionInfo f) {
        if (f.leader() != null && f.leader().equals(p.getUniqueId())) return true;
        String rank = manager.factions().rankOf(f.id(), p.getUniqueId());
        return rank != null && (rank.equalsIgnoreCase("OFFICER") || rank.equalsIgnoreCase("LEADER"));
    }

    public MercenaryHub(NpcManager manager) { this.manager = manager; this.merc = manager.mercenary(); }

    public void setBackToHub(Consumer<Player> back) { this.backToHub = back; }

    private static ItemStack item(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(name);
        if (lore.length > 0) meta.setLore(List.of(lore));
        it.setItemMeta(meta);
        return it;
    }

    private static Inventory inv(String title, int size) { return Bukkit.createInventory(null, size, T + " · " + title); }

    private MercenaryStore store() { return manager.mercStore(); }

    // Pre-deploy fix wave (1.5.27, PD-4): panel paging on the Gazette pattern — no silent caps.
    private final Map<UUID, Map<String, Integer>> panelPages = new HashMap<>();
    private final Map<UUID, Boolean> enemyPickerFleet = new HashMap<>();

    private int pageOf(Player p, String key) {
        return panelPages.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>()).getOrDefault(key, 0);
    }

    private int paginate(Inventory i, Player p, String key, int total, int perPage, int prevSlot, int nextSlot) {
        int pages = GuiSteps.pageCount(total, perPage);
        int page = GuiSteps.clampPage(pageOf(p, key), total, perPage);
        if (pages > 1) {
            if (page > 0) i.setItem(prevSlot, item(Material.ARROW, "§ePrev page", "§8pg:" + key + ":prev", "§7Page " + (page + 1) + " of " + pages));
            if (page < pages - 1) i.setItem(nextSlot, item(Material.ARROW, "§eNext page", "§8pg:" + key + ":next", "§7Page " + (page + 1) + " of " + pages));
        }
        return page;
    }

    private void reopenPage(Player p, String key) {
        switch (key) {
            case "merc-board" -> openBoard(p);
            case "band-roster" -> {
                var b = store().band(selectedBand.getOrDefault(p.getUniqueId(), ""));
                if (b != null) openBand(p, b); else openBoard(p);
            }
            case "captain-roster", "captain-offers" -> openCaptain(p);
            case "merc-contracts" -> openContracts(p);
            case "enemy-picker" -> {
                var b = store().band(selectedBand.getOrDefault(p.getUniqueId(), ""));
                if (b != null) openEnemyPicker(p, b, enemyPickerFleet.getOrDefault(p.getUniqueId(), false));
                else openBoard(p);
            }
            default -> openBoard(p);
        }
    }

    // ------------------------------------------------------------ Board

    public void openBoard(Player p) {
        Inventory i = inv("Board", 54);
        // 1.5.27 (PD-4): the board pages at 36/page (45–53 are panel buttons; arrows at 36/37).
        List<MercenaryStore.BandRec> bands = new ArrayList<>(store().bands.values());
        int page = paginate(i, p, "merc-board", bands.size(), 36, 36, 37);
        int slot = 0;
        for (int idx = GuiSteps.pageStart(page, 36); idx < GuiSteps.pageEnd(page, 36, bands.size()); idx++) {
            MercenaryStore.BandRec b = bands.get(idx);
            var live = store().liveContractOf(b.id);
            String avail = "DISSOLVED".equals(b.state) ? "§8retired"
                    : live != null ? "§con contract to " + live.hirerName + " until day " + live.endDay() : "§aavailable";
            var q = merc.quoteFor(b, MercenaryMath.ContractType.GARRISON, 7, "PLAYER:board", "board");
            i.setItem(slot++, item(Material.IRON_SWORD, "§e" + merc.displayName(b),
                    "§7" + merc.bandSizeBand(b) + " · roster " + b.roster.size() + " citizens + " + store().membersOf(b.id).size() + " sellswords",
                    "§7Captain: §f" + b.captainName + " §7· quality §f" + (long) merc.bandQuality(b) + " (" + MercenaryMath.qualityBand(merc.bandQuality(b)) + ")",
                    "§7Strength §f" + (long) merc.bandStrength(b) + " §7· " + avail,
                    "§7Ledger: taken " + b.taken + " · honored " + b.honored + " · battles " + b.battlesFought + " · casualties " + b.casualties + " · defaults suffered " + b.defaultsSuffered,
                    "§77d garrison: signing §f" + (long) q.signing() + "§7, wage §f" + (long) q.dailyWage() + "/day §7(the board's price is the price)",
                    "§7Naval: §f" + merc.capabilityOf(b) + " §7· sea service " + (long) b.seaServiceDays + "d · hulls " + b.hulls + " (§29.11 — earned, never picked)",
                    "§7Retainer between contracts: " + (int) (manager.plugin().getConfig().getDouble("mercenaries.retainer-fraction", 0.25) * 100) + "%",
                    "§aClick for terms, hiring and joining",
                    "§8band:" + b.id));
        }
        if (slot == 0) i.setItem(22, item(Material.PAPER, "§7No bands muster yet", "§7The first seed lands at enable / the daily cycle."));
        i.setItem(45, item(Material.PLAYER_HEAD, "§eMy Membership", "§7Your band, rank, standing, calls — the math shown"));
        i.setItem(47, item(Material.WRITTEN_BOOK, "§eFound a Band", "§7The third side of the triangle (§29.10)"));
        // §67 addendum 5 (1.5.30, GUI-flow S-11): Back takes the standard slot 49;
        // My Contracts moves to 53.
        i.setItem(53, item(Material.PAPER, "§eMy Contracts", "§7Yours, both directions"));
        i.setItem(51, item(Material.GOLD_INGOT, "§eCaptain's Page", "§7Roster, treasury, offers, deposition, disband"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    // ------------------------------------------------------------ Band detail

    public void openBand(Player p, MercenaryStore.BandRec b) {
        selectedBand.put(p.getUniqueId(), b.id);
        Inventory i = inv("Band", 54);
        var live = store().liveContractOf(b.id);
        i.setItem(4, item(Material.IRON_SWORD, "§e" + merc.displayName(b),
                "§7Captain " + b.captainName + " · " + merc.bandSizeBand(b) + " · strength " + (long) merc.bandStrength(b),
                "§7Quality " + (long) merc.bandQuality(b) + " (" + MercenaryMath.qualityBand(merc.bandQuality(b)) + ") · purse " + (long) b.purse,
                "§7Muster point: " + b.musterWorld + " " + (int) b.musterX + ", " + (int) b.musterZ + " (a camp, never a claim)",
                "§7Naval capability: §f" + merc.capabilityOf(b) + " §7(sea service " + (long) b.seaServiceDays + " days, hulls " + b.hulls + ") — fleet contracts: /merc fleet",
                live != null ? "§cOn contract: " + live.type + " for " + live.hirerName + " until day " + live.endDay()
                        : "§aAvailable for signature"));
        // §67 (1.5.25, V-39): the term and the rules of engagement are GUI state now —
        // the quotes follow the selection, exactly as /merc hire takes them as arguments.
        int days = hireDays(p);
        String roe = hireRoe(p);
        int slot = 18;
        for (MercenaryMath.ContractType type : MercenaryMath.ContractType.values()) {
            var q = merc.quoteFor(b, type, days, "PLAYER:" + p.getUniqueId(), p.getName());
            i.setItem(slot++, item(Material.PAPER, "§eHire: " + type.name() + " · " + days + " days",
                    "§7Signing §f" + (long) q.signing() + " §7· wage §f" + (long) q.dailyWage() + "/day §7· total §f" + (long) q.termTotal(),
                    type == MercenaryMath.ContractType.BODYGUARD ? "§7Personal purse, own tiny cap, outside war-host math"
                            : type == MercenaryMath.ContractType.FIELD_SERVICE ? "§7Declared wars only — the hirer must be able to fight it"
                            : type == MercenaryMath.ContractType.ESCORT ? "§7Company or faction treasury" : "§7Posts to your claim (the one you stand in)",
                    type == MercenaryMath.ContractType.FIELD_SERVICE ? "§aClick: pick the enemy faction"
                            : live != null ? "§cContract-loyal: refused, and the attempt is recorded" : "§aClick: review & sign at the posted price",
                    "§8hire:" + type.name()));
        }
        i.setItem(27, item(Material.NAME_TAG, "§eJoin this band",
                "§7Sell your sword: wage share by standing + rank, calls are invitations",
                "§7The one hard bar is a conflict of interest — checked now",
                "§8join:yes"));
        i.setItem(28, item(Material.CLOCK, "§eTerm: " + days + " days",
                "§7Click to cycle 7 → 14 → 30 → 60 (the quotes follow)", "§7Shift-click: type any term (or /merc hire <band> <type> <days>)", "§8cycle:days"));
        i.setItem(29, item(Material.IRON_SWORD, "§eRules of engagement: " + roe,
                "§7Click to cycle SOLDIERS_ONLY → CAPTURE_PREFERRED → WEAPONS_FREE", "§8cycle:roe"));
        // §67 (V-40): fleet service (§29.11) gets its buttons — same hireFleet call as /merc fleet.
        i.setItem(45, item(Material.OAK_BOAT, "§eFleet: Blockade · " + days + "d",
                "§7Naval capability: §f" + merc.capabilityOf(b),
                "§7Faction signature + a named enemy (declared war)", "§aClick: pick the enemy faction", "§8fleet:BLOCKADE"));
        i.setItem(46, item(Material.OAK_BOAT, "§eFleet: Convoy · " + days + "d",
                "§7Your company or faction signs", "§aClick: review & sign at the posted terms", "§8fleet:CONVOY"));
        i.setItem(47, item(Material.OAK_BOAT, "§eFleet: Port guard · " + days + "d",
                "§7Faction signature — guards your home port", "§aClick: review & sign at the posted terms", "§8fleet:PORTGUARD"));
        // The hirer's own employer record — captains evaluating YOU see this too (information flows both ways).
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        String key = f != null ? NpcManager.factionKey(f.id()) : NpcManager.playerKey(p.getUniqueId());
        var emp = store().employers.get(key);
        i.setItem(31, item(Material.BOOK, "§eYour employer record (as captains see it)",
                "§7Reputation §f" + (long) (emp == null ? manager.plugin().getConfig().getDouble("mercenaries.employer-start-reputation", 50) : emp.reputation)
                        + " §7· defaults §f" + (emp == null ? 0 : emp.defaults) + " §7· ledger debt §f" + (long) (emp == null ? 0 : emp.totalDebt()),
                "§7Below the refusal floor, bands decline you — with the reason shown."));
        // §67 addendum 3 (1.5.28, FA-9): the roster heads page at 9/page
        // (arrows at 34/35) — the silent 9-cap is gone; every member is reachable.
        List<ItemStack> heads = new ArrayList<>();
        for (String cid : b.roster) {
            var rec = manager.recordById(cid);
            if (rec == null) continue;
            heads.add(item(Material.PLAYER_HEAD, "§f" + rec.name(),
                    "§7" + b.ranks.getOrDefault(cid, "RECRUIT") + " · battles " + b.battles.getOrDefault(cid, 0)
                            + (b.deserters.contains(cid) ? " · §cdesertion on record (prices in)" : "")));
        }
        int rpage = paginate(i, p, "band-roster", heads.size(), 9, 34, 35);
        int r = 36;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(rpage, 9); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(rpage, 9, heads.size()); idx++)
            i.setItem(r++, heads.get(idx));
        // §67 addendum 5 (1.5.30, GUI-flow S-11): Back at the standard slot 49 (was 53).
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    // ------------------------------------------------------------ Membership

    public void openMembership(Player p) {
        Inventory i = inv("Membership", 45);
        var lines = merc.standingLines(p);
        i.setItem(4, item(Material.PLAYER_HEAD, "§e" + p.getName(), lines.toArray(new String[0])));
        var m = store().members.get(p.getUniqueId().toString());
        if (m != null && !m.callContract.isBlank())
            i.setItem(20, item(Material.BELL, "§eAnswer the Call", "§7Raises the BAND SERVICE flag — never moves you", "§8act:answer"));
        for (MercenaryStore.BandRec b : store().bands.values())
            if (b.captainOfferTo.equals("PLAYER:" + p.getUniqueId()))
                i.setItem(22, item(Material.GOLDEN_SWORD, "§eAccept the Sword of " + b.name, "§7Captaincy by the one list — no thumb on the scale", "§8act:captain"));
        if (m != null && !m.bandId.isBlank())
            i.setItem(24, item(Material.BARRIER, "§eLeave the Band", "§7Clean between contracts; mid-contract without release = desertion record", "§8act:leave"));
        i.setItem(40, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    // ------------------------------------------------------------ Captain management

    public void openCaptain(Player p) {
        var b = merc.bandCaptainedBy(p);
        Inventory i = inv("Captain", 54);
        if (b == null) {
            i.setItem(22, item(Material.PAPER, "§7You captain no band", "§7Found one from the board, or take a sword offered to you."));
            i.setItem(49, item(Material.ARROW, "§7Back"));
            p.openInventory(i);
            return;
        }
        var live = store().liveContractOf(b.id);
        i.setItem(4, item(Material.GOLDEN_SWORD, "§e" + merc.displayName(b),
                "§7Treasury (band purse) §f" + (long) b.purse + " §7· roster §f" + b.roster.size() + " citizens + " + store().membersOf(b.id).size() + " sellswords",
                "§7Payroll misses (internal): §f" + b.internalMissed + " §7— the roster is paid before the captain draws",
                live != null ? "§7On contract: " + live.id + " " + live.type + " for " + live.hirerName + " (" + live.state + ")" : "§7Between contracts — retainer discipline",
                "§7Officers: " + String.join(", ", merc.officerKeys(b).stream().map(k -> merc.nameOfKey(b, k)).toList())));
        // 1.5.27 (PD-4): citizens + sellswords are one roster sequence — it pages
        // as one list (region 18–26; arrows at 36/37). Offers page too (27–35; arrows at 38/39).
        List<ItemStack> rosterItems = new ArrayList<>();
        for (String cid : b.roster) {
            var rec = manager.recordById(cid);
            if (rec == null) continue;
            rosterItems.add(item(Material.PLAYER_HEAD, "§f" + rec.name(),
                    "§7" + b.ranks.getOrDefault(cid, "RECRUIT") + " · wage " + (long) rec.wage() + "/day · purse " + (long) rec.purseBalance()
                            + " · " + rec.state().name(), "§aClick: raise to officer", "§8roster:" + cid));
        }
        for (MercenaryStore.MemberRec m : store().membersOf(b.id)) {
            rosterItems.add(item(Material.PLAYER_HEAD, "§e" + m.name,
                    "§7sellsword · " + m.rank + " · standing " + (long) m.standing + " · calls " + m.callsAnswered + "/" + (m.callsAnswered + m.callsMissed),
                    "§7Click: raise to officer", "§cRight-click: release from the band (clean)", "§8member:" + m.name));
        }
        int rpage = paginate(i, p, "captain-roster", rosterItems.size(), 9, 36, 37);
        int slot = 18;
        for (int idx = GuiSteps.pageStart(rpage, 9); idx < GuiSteps.pageEnd(rpage, 9, rosterItems.size()); idx++)
            i.setItem(slot++, rosterItems.get(idx));
        List<ItemStack> offerItems = new ArrayList<>();
        for (var offer : store().offers) {
            if (!offer.bandId.equals(b.id) || !"PENDING".equals(offer.state)) continue;
            offerItems.add(item(Material.WRITTEN_BOOK, "§eOffer " + offer.id + ": " + offer.type,
                    "§7From " + offer.hirerName + " · " + offer.termDays + "d · signing " + (long) offer.signing + " · wage " + (long) offer.dailyWage + "/day",
                    "§7" + offer.advice, "§aClick: SIGN personally", "§cRight-click: DECLINE", "§8offer:" + offer.id));
        }
        int opage = paginate(i, p, "captain-offers", offerItems.size(), 9, 38, 39);
        int o = 27;
        for (int idx = GuiSteps.pageStart(opage, 9); idx < GuiSteps.pageEnd(opage, 9, offerItems.size()); idx++)
            i.setItem(o++, offerItems.get(idx));
        i.setItem(45, item(Material.VILLAGER_SPAWN_EGG, "§eRecruit a Citizen", "§7§4.1 hire fee from the band treasury; caps name themselves", "§8act:recruit"));
        // §67 (1.5.25, V-47): the deposition item acts — call the vote, then cast it here.
        if (b.deposeCandidate.isBlank()) {
            i.setItem(46, item(Material.NAME_TAG, "§eDeposition",
                    "§7No vote open", "§aClick: call a deposition (officers vote; a majority of ALL officers deposes)", "§8act:depose"));
        } else {
            i.setItem(46, item(Material.NAME_TAG, "§aVote YES — depose for " + merc.nameOfKey(b, b.deposeCandidate),
                    "§7A majority of ALL officers deposes", "§8act:vote-yes"));
            i.setItem(48, item(Material.NAME_TAG, "§cVote NO — keep the captain", "§8act:vote-no"));
        }
        i.setItem(47, item(Material.BARRIER, disbandArmed.getOrDefault(p.getUniqueId(), false) ? "§cClick AGAIN to disband" : "§eDisband the Band",
                "§7Wages first, shortfall = your ledger debt, name retires", "§8act:disband"));
        // §67 addendum 5 (1.5.30, GUI-flow S-11): Back at the standard slot 49 (was 53).
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    // ------------------------------------------------------------ Found a Band

    public void openFound(Player p) {
        Inventory i = inv("Found a Band", 45);
        double fee = manager.plugin().getConfig().getDouble("mercenaries.founding-fee", 500);
        double hireFee = manager.plugin().getConfig().getDouble("citizens.hire-fee", 50);
        int min = manager.plugin().getConfig().getInt("mercenaries.min-founding-roster", 2);
        i.setItem(13, item(Material.WRITTEN_BOOK, "§eFound a Band (§29.10)",
                "§7Charter fee §f" + (long) fee + " §7+ " + min + " citizen recruits at the §4.1 fee (" + (long) hireFee + " each)",
                "§7You are its first captain. The band registers on the MERCENARY board only —",
                "§7it does NOT consume your one-company membership. No land, no claims:",
                "§7its assets are its roster, its treasury and its name.",
                "§7Founding takes NO roster with you — followers move by their own acts,",
                "§7and a desertion record is not laundered: it shows on your board page.",
                "§eName it with the button below (or /merc found <band name>) §7— your position becomes its muster point"));
        // §67 (1.5.25, V-44): founding from the GUI — the name comes from chat, the call is foundBand.
        i.setItem(22, item(Material.EMERALD, "§eFound it — name in chat",
                "§7The charter fee and the founding recruits are charged on founding", "§8act:found"));
        i.setItem(40, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    public void openContracts(Player p) {
        Inventory i = inv("Contracts", 54);
        var hirer = new MercCommand2(manager).hirerFor(p);
        // 1.5.27 (PD-4): the contract lines page — /merc contracts prints them all.
        List<ItemStack> rows = new ArrayList<>();
        for (String line : merc.contractLines(hirer, p)) {
            // §67 (1.5.25, V-41): contract rows open their detail (renew/release) — the id rides the lore.
            if (line.startsWith("§e") && !line.startsWith("§e===")) {
                String cid = line.substring(2).split(" ")[0];
                rows.add(item(Material.PAPER, line, "§aClick: detail — renew / release", "§8contract:" + cid));
            } else rows.add(item(Material.PAPER, line));
        }
        int page = paginate(i, p, "merc-contracts", rows.size(), 45, 45, 46);
        int slot = 0;
        for (int idx = GuiSteps.pageStart(page, 45); idx < GuiSteps.pageEnd(page, 45, rows.size()); idx++)
            i.setItem(slot++, rows.get(idx));
        // §67 addendum 5 (1.5.30, GUI-flow S-11): Back at the standard slot 49 (was 53).
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /** §67 (V-41/V-42): the contract detail — renew +7/+30, release behind a two-click arm. */
    private void openContract(Player p, MercenaryStore.ContractRec c) {
        selectedContract.put(p.getUniqueId(), c.id);
        Inventory i = inv("Contract", 45);
        var b = store().band(c.bandId);
        i.setItem(4, item(Material.PAPER, "§e" + c.id,
                "§7" + (b == null ? c.bandId : merc.displayName(b)) + " · " + c.type + " · " + c.state,
                "§7Hirer " + c.hirerName + " · day " + c.daysServed + "/" + c.termDays + " · wage " + (long) c.dailyWage + "/day"
                        + (c.targetName.isBlank() ? "" : " · " + c.targetName)));
        if (c.live()) {
            i.setItem(20, item(Material.CLOCK, "§eRenew +7 days", "§7Re-quoted at the band's current size and reputation", "§8renew:7"));
            i.setItem(22, item(Material.CLOCK, "§eRenew +30 days", "§7Re-quoted at the band's current size and reputation", "§8renew:30"));
            // §67 addendum 3 (1.5.28, FA-7e): the text leg's free term
            // (/merc renew <id> <days>) as a chat prompt — same renewContract call.
            i.setItem(26, item(Material.CLOCK, "§eRenew custom…", "§7Type any number of days in chat — re-quoted the same way", "§8renewcustom:1"));
            boolean armed = c.id.equals(releaseArm.get(p.getUniqueId()));
            i.setItem(24, item(Material.BARRIER, armed ? "§cRelease — click again to CONFIRM" : "§eRelease early",
                    "§7Negotiated: the release fee applies; the ledger records who ended it and how", "§8release:yes"));
        }
        i.setItem(40, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /** The same hirer resolution MercCommand uses for renew/release (the contract's own principal). */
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

    /** §67 (V-39/V-40): the enemy-faction picker for field service and blockades. */
    private void openEnemyPicker(Player p, MercenaryStore.BandRec b, boolean fleet) {
        selectedBand.put(p.getUniqueId(), b.id);
        enemyPickerFleet.put(p.getUniqueId(), fleet);
        Inventory i = inv(fleet ? "Fleet Target" : "Field Target", 54);
        var mine = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        // 1.5.27 (PD-4): the enemy picker pages.
        List<com.argutus.npcs.hook.FactionsHook.FactionInfo> foes = new ArrayList<>();
        if (manager.factions().available()) for (var f : manager.factions().allFactions()) {
            if (mine != null && f.id().equals(mine.id())) continue;
            foes.add(f);
        }
        int page = paginate(i, p, "enemy-picker", foes.size(), 45, 45, 46);
        int s = 0;
        for (int idx = GuiSteps.pageStart(page, 45); idx < GuiSteps.pageEnd(page, 45, foes.size()); idx++) {
            var f = foes.get(idx);
            i.setItem(s++, item(Material.WHITE_BANNER, "§e" + f.name(),
                    "§7Declared wars only — the band checks before it marches",
                    "§8enemy:" + f.id() + "|" + f.name()));
        }
        if (foes.isEmpty()) i.setItem(22, item(Material.PAPER, "§7No other factions to name"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /** Tiny local adapter so the contracts page resolves the same hirer the command uses. */
    private record MercCommand2(NpcManager manager) {
        MercenaryManager.Hirer hirerFor(Player p) {
            var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
            return f == null ? manager.mercenary().playerHirer(p) : manager.mercenary().factionHirer(f);
        }
    }

    // ------------------------------------------------------------ §67 addendum 5 (1.5.30, GUI-flow S-8): the signing confirm

    /**
     * A signing staged for the Confirm Signing panel: mode "hire" (type =
     * a ContractType name) or "fleet" (type = the kind, lowercase). The
     * enemy fields ride field-service and blockade signings.
     */
    private record PendingSign(String bandId, String mode, String type, String enemyId, String enemyName) { }
    private final Map<UUID, PendingSign> pendingSign = new HashMap<>();

    /** A resolved signing principal, or the refusal that stops the signing. */
    private record HirerPick(MercenaryManager.Hirer hirer, String target, String targetName, String refusal) { }

    /** /merc hire's hirer resolution, shared by the click (which stages the
     *  confirm) and the confirm itself (which re-judges every gate fresh). */
    private HirerPick resolveBandHirer(Player p, MercenaryMath.ContractType type) {
        if (type == MercenaryMath.ContractType.BODYGUARD)
            return new HirerPick(merc.playerHirer(p), "", "", null);
        if (type == MercenaryMath.ContractType.ESCORT) {
            var co = manager.companies().available() ? manager.companies().companyOf(p.getUniqueId()) : null;
            if (co != null) return new HirerPick(merc.companyHirer(co.id(), co.name()), "caravan route", "caravan route", null);
            var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
            if (f == null) return new HirerPick(null, "", "", "Escorts are signed by a company or a faction.");
            return new HirerPick(merc.factionHirer(f), "caravan route", "caravan route", null);
        }
        // GARRISON
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        if (f == null) return new HirerPick(null, "", "", "Garrisons are posted by factions.");
        if (!canSignWar(p, f)) return new HirerPick(null, "", "", "Faction contracts are signed by the leader or an officer.");
        var loc = p.getLocation();
        String target = loc.getWorld().getName() + ":" + (loc.getBlockX() >> 4) + ":" + (loc.getBlockZ() >> 4);
        if (!manager.factions().claimKeys(f.id()).contains(target))
            return new HirerPick(null, "", "", "Stand in one of your faction's claims to post the garrison there.");
        return new HirerPick(merc.factionHirer(f), target, target, null);
    }

    /** /merc fleet's hirer resolution for the two target-less kinds (convoy, portguard). */
    private HirerPick resolveFleetHirer(Player p, String kindLower) {
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        if ("convoy".equals(kindLower) && f == null) {
            var co = manager.companies().available() ? manager.companies().companyOf(p.getUniqueId()) : null;
            if (co == null) return new HirerPick(null, "", "", "Convoy escorts are signed by a faction or your company.");
            return new HirerPick(merc.companyHirer(co.id(), co.name()), "", "caravan route (sea)", null);
        }
        if (f == null) return new HirerPick(null, "", "", "Fleet service is signed by factions (companies: convoy only).");
        if (!canSignWar(p, f)) return new HirerPick(null, "", "", "Faction contracts are signed by the leader or an officer.");
        return new HirerPick(merc.factionHirer(f), "", "portguard".equals(kindLower) ? "home port" : "caravan route (sea)", null);
    }

    /** The signing principal for a staged signing — ONE resolution shared by
     *  the Confirm Signing quote and the execution itself (1.5.31, GUI-flow
     *  re-audit NEW-1): the quote is computed under the same employer record
     *  the charge will use, so the posted price is the charged price. */
    private HirerPick resolveSignPick(Player p, PendingSign s) {
        boolean enemyNamed = "fleet".equals(s.mode()) && "blockade".equals(s.type())
                || "hire".equals(s.mode()) && MercenaryMath.ContractType.FIELD_SERVICE.name().equals(s.type());
        if (enemyNamed) {
            // Enemy-named signings: faction signature.
            var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
            if (f == null) return new HirerPick(null, "", "", "Field and blockade service are faction signatures.");
            if (!canSignWar(p, f)) return new HirerPick(null, "", "", "Faction contracts are signed by the leader or an officer.");
            return new HirerPick(merc.factionHirer(f), s.enemyId(), s.enemyName(), null);
        }
        if ("fleet".equals(s.mode())) return resolveFleetHirer(p, s.type());
        return resolveBandHirer(p, MercenaryMath.ContractType.parse(s.type()));
    }

    /** The confirm panel: every term and price of the signing, before it binds —
     *  the Hire panel's Confirm discipline, which band/fleet signings lacked. */
    private void openSignConfirm(Player p, MercenaryStore.BandRec b, PendingSign s) {
        // 1.5.31 (re-audit NEW-1): resolve the principal FIRST and quote under
        // ITS employer record. The panel used to quote under the player's
        // personal record ("PLAYER:" + uuid) while the charge ran under the
        // resolved faction/company principal — and reputation prices the
        // signing fraction, so the two numbers could differ under a panel
        // asserting "the posted price is the price."
        HirerPick pick = resolveSignPick(p, s);
        if (pick.refusal() != null) { p.sendMessage("§c" + pick.refusal()); openBand(p, b); return; }
        pendingSign.put(p.getUniqueId(), s);
        Inventory i = inv("Confirm Signing", 27);
        int days = hireDays(p);
        List<String> lore = new ArrayList<>();
        lore.add("§7Band: §f" + merc.displayName(b));
        lore.add("§7Signing as: §f" + pick.hirer().name() + " §7(" + pick.hirer().kind() + ")");
        if ("fleet".equals(s.mode())) {
            lore.add("§7Service: §fFleet — " + s.type() + (s.enemyName() == null || s.enemyName().isBlank() ? "" : " against " + s.enemyName()));
            var base = switch (s.type()) {
                case "blockade" -> MercenaryMath.ContractType.FIELD_SERVICE;
                case "convoy" -> MercenaryMath.ContractType.ESCORT;
                default -> MercenaryMath.ContractType.GARRISON;
            };
            var q = merc.quoteFor(b, base, days, pick.hirer().employerKey(), pick.hirer().name());
            double[] split = com.argutus.npcs.logic.FleetMath.quoteSplit(q.perSoldierDay(), Math.max(1, b.roster.size()),
                    1, b.hulls, manager.plugin().getConfig().getDouble("mercenaries.fleet.hull-day-rate", 15));
            lore.add("§7Term: §f" + days + " days §7· ROE §f" + hireRoe(p));
            lore.add("§7Signing §f" + (long) q.signing() + " §7· crew §f" + (long) split[0] + "/day §7+ hull §f" + (long) split[1] + "/day §7(§29.11 split)");
        } else {
            var type = MercenaryMath.ContractType.parse(s.type());
            lore.add("§7Service: §f" + type.name() + (s.enemyName() == null || s.enemyName().isBlank() ? "" : " against " + s.enemyName()));
            var q = merc.quoteFor(b, type, days, pick.hirer().employerKey(), pick.hirer().name());
            lore.add("§7Term: §f" + days + " days §7· ROE §f" + hireRoe(p));
            lore.add("§7Signing §f" + (long) q.signing() + " §7· wage §f" + (long) q.dailyWage() + "/day §7· total §f" + (long) q.termTotal());
        }
        lore.add("§7The posted price is the price — charged on signing.");
        i.setItem(4, item(Material.PAPER, "§eSign " + merc.displayName(b) + "?", lore.toArray(new String[0])));
        i.setItem(11, item(Material.EMERALD_BLOCK, "§aCONFIRM signing", "§8sign:confirm"));
        i.setItem(15, item(Material.BARRIER, "§cCancel", "§8sign:cancel"));
        p.openInventory(i);
    }

    /** Execute a confirmed signing — every gate is re-judged at this moment,
     *  exactly as the one-click path judged them. */
    private void executePendingSign(Player p) {
        PendingSign s = pendingSign.remove(p.getUniqueId());
        if (s == null) { openBoard(p); return; }
        var b = store().band(s.bandId());
        if (b == null) { p.sendMessage("§cThat band is gone."); openBoard(p); return; }
        int days = hireDays(p);
        String roe = hireRoe(p);
        String signer = "PLAYER:" + p.getUniqueId();
        // 1.5.31 (re-audit NEW-1): the principal resolves through the SAME
        // resolveSignPick the Confirm Signing panel quoted under — re-judged
        // fresh at this moment, exactly as the one-click path judged them.
        boolean enemyNamed = "fleet".equals(s.mode()) && "blockade".equals(s.type())
                || "hire".equals(s.mode()) && MercenaryMath.ContractType.FIELD_SERVICE.name().equals(s.type());
        HirerPick pick = resolveSignPick(p, s);
        if (pick.refusal() != null) { p.sendMessage("§c" + pick.refusal()); openBand(p, b); return; }
        String err;
        if ("fleet".equals(s.mode())) {
            err = merc.hireFleet(pick.hirer(), b, s.type(), days, pick.target(), pick.targetName(), roe, signer);
            p.sendMessage(err == null ? (enemyNamed ? "§aSigned at the posted price." : "§aFleet service signed.") : "§c" + err);
        } else {
            var type = MercenaryMath.ContractType.parse(s.type());
            err = merc.hireBand(pick.hirer(), b, type, days, pick.target(), pick.targetName(), roe, signer);
            p.sendMessage(err == null ? (enemyNamed ? "§aSigned at the posted price." : "§aSigned at the posted price (" + days + "-day term).") : "§c" + err);
        }
        openBand(p, b);
    }

    // ------------------------------------------------------------ clicks

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (e.getView().getTitle() == null || !e.getView().getTitle().startsWith(T)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        ItemStack clicked = e.getCurrentItem();
        if (clicked == null || !clicked.hasItemMeta()) return;
        String title = e.getView().getTitle();
        String name = clicked.getItemMeta().getDisplayName();
        List<String> lore = clicked.getItemMeta().getLore() == null ? List.of() : clicked.getItemMeta().getLore();
        String bandId = null, act = null, hireType = null, offerId = null, memberName = null;
        String cycle = null, fleetKind = null, enemySpec = null, rosterId = null, contractId = null, pgSpec = null, signSpec = null;
        int renewDays = 0;
        boolean renewCustom = false;
        boolean releaseClick = false;
        for (String l : lore) {
            if (l.startsWith("§8pg:")) pgSpec = l.substring(5);
            if (l.startsWith("§8band:")) bandId = l.substring(7);
            if (l.startsWith("§8act:")) act = l.substring(6);
            if (l.startsWith("§8hire:")) hireType = l.substring(7);
            if (l.startsWith("§8offer:")) offerId = l.substring(8);
            if (l.startsWith("§8member:")) memberName = l.substring(9);
            if (l.startsWith("§8join:")) act = "join";
            if (l.startsWith("§8cycle:")) cycle = l.substring(8);
            if (l.startsWith("§8fleet:")) fleetKind = l.substring(8);
            if (l.startsWith("§8enemy:")) enemySpec = l.substring(8);
            if (l.startsWith("§8roster:")) rosterId = l.substring(9);
            if (l.startsWith("§8contract:")) contractId = l.substring(11);
            if (l.startsWith("§8renew:")) { try { renewDays = Integer.parseInt(l.substring(8)); } catch (NumberFormatException ignored) { } }
            if (l.startsWith("§8renewcustom:")) renewCustom = true;
            if (l.startsWith("§8release:")) releaseClick = true;
            if (l.startsWith("§8sign:")) signSpec = l.substring(7);
        }
        // 1.5.27 (PD-4): page navigation — the lore carries panel key + direction.
        if (pgSpec != null) {
            int cut = pgSpec.lastIndexOf(':');
            String key = pgSpec.substring(0, cut);
            int delta = pgSpec.endsWith(":next") ? 1 : -1;
            panelPages.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>())
                    .merge(key, delta, (a, b) -> Math.max(0, a + b));
            reopenPage(p, key);
            return;
        }
        if (name.equals("§7Back")) {
            if (title.endsWith("Board")) { if (backToHub != null) backToHub.accept(p); else p.closeInventory(); }
            else if (title.endsWith("Field Target") || title.endsWith("Fleet Target")) {
                var b = store().band(selectedBand.getOrDefault(p.getUniqueId(), ""));
                if (b != null) openBand(p, b); else openBoard(p);
            }
            else if (title.endsWith("Contract")) openContracts(p);
            else openBoard(p);
            return;
        }
        if (title.endsWith("Board")) {
            if (bandId != null) { var b = store().band(bandId); if (b != null) { openBand(p, b); return; } }
            if (name.contains("My Membership")) { openMembership(p); return; }
            if (name.contains("Found a Band")) { openFound(p); return; }
            if (name.contains("My Contracts")) { openContracts(p); return; }
            if (name.contains("Captain's Page")) { openCaptain(p); return; }
            return;
        }
        // §67 (V-44): the Found panel's own branch (its title also ends in "Band").
        if (title.endsWith("Found a Band")) {
            if ("found".equals(act)) {
                ChatPrompt.ask(p, "§eName the new band:", bandName -> {
                    String err = merc.foundBand(p, bandName.trim());
                    p.sendMessage(err == null ? "§aCharter sealed. Manage it with /merc band — the roster is paid before the captain draws." : "§c" + err);
                }, () -> openFound(p));
            }
            return;
        }
        // §67 addendum 5 (1.5.30, GUI-flow S-8): the signing confirm — CONFIRM
        // executes through the same manager calls with every gate re-judged;
        // Cancel returns to the band.
        if (title.endsWith("Confirm Signing")) {
            if ("confirm".equals(signSpec)) { executePendingSign(p); return; }
            if ("cancel".equals(signSpec)) {
                PendingSign s = pendingSign.remove(p.getUniqueId());
                var b = s == null ? null : store().band(s.bandId());
                if (b != null) openBand(p, b); else openBoard(p);
                return;
            }
            return;
        }
        if (title.endsWith("Field Target") || title.endsWith("Fleet Target")) {
            if (enemySpec != null) {
                var b = store().band(selectedBand.getOrDefault(p.getUniqueId(), ""));
                if (b == null) return;
                String[] parts = enemySpec.split("\\|", 2);
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                if (f == null) { p.sendMessage("§cField and blockade service are faction signatures."); return; }
                if (!canSignWar(p, f)) { p.sendMessage("§cFaction contracts are signed by the leader or an officer."); return; }
                // §67 addendum 5 (S-8): naming the enemy stages the signing — the
                // Confirm Signing panel binds it (gates re-judged there).
                boolean fleet = title.endsWith("Fleet Target");
                openSignConfirm(p, b, new PendingSign(b.id, fleet ? "fleet" : "hire",
                        fleet ? "blockade" : MercenaryMath.ContractType.FIELD_SERVICE.name(), parts[0], parts[1]));
            }
            return;
        }
        if (title.endsWith("Contracts")) {
            if (contractId != null) { var c = store().contract(contractId); if (c != null) { openContract(p, c); return; } }
            return;
        }
        if (title.endsWith("Contract")) {
            var c = store().contract(selectedContract.getOrDefault(p.getUniqueId(), ""));
            if (c == null) return;
            if (renewCustom) {
                // §67 addendum 3 (1.5.28, FA-7e): free days via the house chat
                // capture — executes through the same renewContract + hirer
                // resolution as the +7/+30 buttons.
                ChatPrompt.ask(p, "§eRenew for how many extra days?", text -> {
                    try {
                        int d = Integer.parseInt(text.trim());
                        if (d <= 0) { p.sendMessage("§cDays must be positive."); openContract(p, c); return; }
                        var h = hirerForContract(p, c);
                        String err = h == null ? "The signing principal is gone." : merc.renewContract(c, h, d);
                        p.sendMessage(err == null ? "§aRenewed — re-quoted at the band's current size and reputation." : "§c" + err);
                    } catch (NumberFormatException ex) { p.sendMessage("§cDays must be a whole number."); }
                    openContract(p, c);
                }, () -> openContract(p, c));
                return;
            }
            if (renewDays > 0) {
                var h = hirerForContract(p, c);
                String err = h == null ? "The signing principal is gone." : merc.renewContract(c, h, renewDays);
                p.sendMessage(err == null ? "§aRenewed — re-quoted at the band's current size and reputation." : "§c" + err);
                openContract(p, c);
            } else if (releaseClick) {
                if (!c.id.equals(releaseArm.get(p.getUniqueId()))) { releaseArm.put(p.getUniqueId(), c.id); openContract(p, c); return; }
                releaseArm.remove(p.getUniqueId());
                var h = hirerForContract(p, c);
                String err = h == null ? "The signing principal is gone." : merc.releaseContract(p, c, h);
                p.sendMessage(err == null ? "§aReleased — fee paid, the ledger records who ended it and how." : "§c" + err);
                openContracts(p);
            }
            return;
        }
        if (title.endsWith("Band")) {
            var b = store().band(selectedBand.getOrDefault(p.getUniqueId(), ""));
            if (b == null) return;
            if ("days".equals(cycle)) {
                // §67 addendum 3 (1.5.28, FA-7d): shift-click asks for the text
                // leg's free term in chat (the V-28 house capture pattern) and
                // stores it as the GUI term, so the quotes follow; plain click cycles.
                if (e.isShiftClick()) {
                    ChatPrompt.ask(p, "§eContract term in days (any value):", text -> {
                        try {
                            int d = Integer.parseInt(text.trim());
                            if (d <= 0) { p.sendMessage("§cTerm must be a positive number of days."); }
                            else { hireDaysSel.put(p.getUniqueId(), d); p.sendMessage("§aTerm: " + d + " days — the quotes follow it."); }
                        } catch (NumberFormatException ex) { p.sendMessage("§cTerm must be a whole number of days."); }
                        openBand(p, b);
                    }, () -> openBand(p, b));
                    return;
                }
                hireDaysSel.put(p.getUniqueId(), GuiSteps.nextHireDays(hireDays(p))); openBand(p, b); return;
            }
            if ("roe".equals(cycle)) { hireRoeSel.put(p.getUniqueId(), GuiSteps.nextRoe(hireRoe(p))); openBand(p, b); return; }
            if (fleetKind != null) {
                // §67 (V-40): the fleet buttons run /merc fleet's exact resolution.
                // §67 addendum 5 (1.5.30, GUI-flow S-8): the click STAGES the signing
                // on the Confirm Signing panel — the resolution runs first (a refusal
                // explains itself here), and again at the confirm.
                if (fleetKind.equals("BLOCKADE")) { openEnemyPicker(p, b, true); return; }
                HirerPick pick = resolveFleetHirer(p, fleetKind.toLowerCase());
                if (pick.refusal() != null) { p.sendMessage("§c" + pick.refusal()); return; }
                openSignConfirm(p, b, new PendingSign(b.id, "fleet", fleetKind.toLowerCase(), "", ""));
                return;
            }
            if (hireType != null) {
                // GUI signature uses the same resolution as /merc hire: garrison posts to the claim stood in,
                // bodyguard is personal, escort rides the player's company/faction, field picks its enemy (§67).
                // §67 addendum 5 (1.5.30, GUI-flow S-8): staged on the Confirm Signing
                // panel like the /npc Hire flow — resolution first, confirm binds.
                var type = MercenaryMath.ContractType.parse(hireType);
                if (type == MercenaryMath.ContractType.FIELD_SERVICE) { openEnemyPicker(p, b, false); return; }
                HirerPick pick = resolveBandHirer(p, type);
                if (pick.refusal() != null) { p.sendMessage("§c" + pick.refusal()); return; }
                openSignConfirm(p, b, new PendingSign(b.id, "hire", type.name(), "", ""));
                return;
            }
            if ("join".equals(act)) {
                String err = merc.joinBand(p, b);
                p.sendMessage(err == null ? "§aYou sell your sword to " + merc.displayName(b) + "." : "§c" + err);
                openBand(p, b);
            }
            return;
        }
        if (title.endsWith("Membership")) {
            if ("answer".equals(act)) { String err = merc.answerCall(p); p.sendMessage(err == null ? "§aCall answered — BAND SERVICE flies." : "§c" + err); }
            else if ("captain".equals(act)) { String err = merc.acceptCaptaincy(p); p.sendMessage(err == null ? "§aThe sword is yours." : "§c" + err); }
            else if ("leave".equals(act)) { String err = merc.leaveBand(p, false); p.sendMessage(err == null ? "Done — the record it left is in /merc standing." : "§c" + err); }
            else return;
            openMembership(p);
            return;
        }
        if (title.endsWith("Captain")) {
            var b = merc.bandCaptainedBy(p);
            if (b == null) return;
            if (offerId != null) {
                // §67 (V-43): right-click declines — the same answerOffer call, the other answer.
                boolean accept = !e.isRightClick();
                String err = merc.answerOffer(p, offerId, accept);
                p.sendMessage(err == null ? (accept ? "§aSigned personally." : "Declined.") : "§c" + err);
            } else if (rosterId != null) {
                // §67 (V-45): citizen roster heads raise officers, by name — as /merc band officer does.
                var rec = manager.recordById(rosterId);
                String err = rec == null ? "No such citizen." : merc.setOfficer(p, rec.name(), true);
                p.sendMessage(err == null ? "§a" + rec.name() + " is an officer of the band." : "§c" + err);
            } else if (memberName != null) {
                // §67 (V-46): right-click releases a sellsword — captainReleaseMember, players only (as text).
                if (e.isRightClick()) {
                    String err = merc.captainReleaseMember(p, memberName);
                    p.sendMessage(err == null ? "§aReleased clean." : "§c" + err);
                } else {
                    String err = merc.setOfficer(p, memberName, true);
                    p.sendMessage(err == null ? "§a" + memberName + " is an officer of the band." : "§c" + err);
                }
            } else if ("depose".equals(act)) {
                String err = merc.callDeposition(p);
                p.sendMessage(err == null ? "§aDeposition called — officers vote here or with /merc band vote." : "§c" + err);
            } else if ("vote-yes".equals(act) || "vote-no".equals(act)) {
                String err = merc.castDepositionVote(p, "vote-yes".equals(act));
                p.sendMessage(err == null ? "§aVote cast." : "§c" + err);
            } else if ("recruit".equals(act)) {
                String err = merc.recruitCitizen(p, b);
                p.sendMessage(err == null ? "§aRecruited." : "§c" + err);
            } else if ("disband".equals(act)) {
                if (!disbandArmed.getOrDefault(p.getUniqueId(), false)) { disbandArmed.put(p.getUniqueId(), true); openCaptain(p); return; }
                disbandArmed.put(p.getUniqueId(), false);
                String err = merc.disbandBand(p);
                p.sendMessage(err == null ? "§aDisbanded — the name retires." : "§c" + err);
                openBoard(p);
                return;
            } else return;
            openCaptain(p);
            return;
        }
    }
}
