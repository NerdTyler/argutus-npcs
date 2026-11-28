package com.argutus.npcs.gui;

import com.argutus.npcs.MercenaryManager;
import com.argutus.npcs.NpcManager;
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

    // ------------------------------------------------------------ Board

    public void openBoard(Player p) {
        Inventory i = inv("Board", 54);
        int slot = 0;
        for (MercenaryStore.BandRec b : store().bands.values()) {
            if (slot >= 45) break;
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
        i.setItem(49, item(Material.PAPER, "§eMy Contracts", "§7Yours, both directions"));
        i.setItem(51, item(Material.GOLD_INGOT, "§eCaptain's Page", "§7Roster, treasury, offers, deposition, disband"));
        i.setItem(53, item(Material.ARROW, "§7Back"));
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
        int slot = 18;
        for (MercenaryMath.ContractType type : MercenaryMath.ContractType.values()) {
            var q = merc.quoteFor(b, type, 7, "PLAYER:" + p.getUniqueId(), p.getName());
            i.setItem(slot++, item(Material.PAPER, "§eHire: " + type.name() + " · 7 days",
                    "§7Signing §f" + (long) q.signing() + " §7· wage §f" + (long) q.dailyWage() + "/day §7· total §f" + (long) q.termTotal(),
                    type == MercenaryMath.ContractType.BODYGUARD ? "§7Personal purse, own tiny cap, outside war-host math"
                            : type == MercenaryMath.ContractType.FIELD_SERVICE ? "§7Declared wars only — the hirer must be able to fight it"
                            : type == MercenaryMath.ContractType.ESCORT ? "§7Company or faction treasury" : "§7Posts to your claim (the one you stand in)",
                    live != null ? "§cContract-loyal: refused, and the attempt is recorded" : "§aClick to sign at the posted price",
                    "§8hire:" + type.name()));
        }
        i.setItem(27, item(Material.NAME_TAG, "§eJoin this band",
                "§7Sell your sword: wage share by standing + rank, calls are invitations",
                "§7The one hard bar is a conflict of interest — checked now",
                "§8join:yes"));
        // The hirer's own employer record — captains evaluating YOU see this too (information flows both ways).
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        String key = f != null ? NpcManager.factionKey(f.id()) : NpcManager.playerKey(p.getUniqueId());
        var emp = store().employers.get(key);
        i.setItem(31, item(Material.BOOK, "§eYour employer record (as captains see it)",
                "§7Reputation §f" + (long) (emp == null ? manager.plugin().getConfig().getDouble("mercenaries.employer-start-reputation", 50) : emp.reputation)
                        + " §7· defaults §f" + (emp == null ? 0 : emp.defaults) + " §7· ledger debt §f" + (long) (emp == null ? 0 : emp.totalDebt()),
                "§7Below the refusal floor, bands decline you — with the reason shown."));
        int r = 36;
        for (String cid : b.roster) {
            if (r >= 45) break;
            var rec = manager.recordById(cid);
            if (rec == null) continue;
            i.setItem(r++, item(Material.PLAYER_HEAD, "§f" + rec.name(),
                    "§7" + b.ranks.getOrDefault(cid, "RECRUIT") + " · battles " + b.battles.getOrDefault(cid, 0)
                            + (b.deserters.contains(cid) ? " · §cdesertion on record (prices in)" : "")));
        }
        i.setItem(53, item(Material.ARROW, "§7Back"));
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
        int slot = 18;
        for (String cid : b.roster) {
            if (slot >= 27) break;
            var rec = manager.recordById(cid);
            if (rec == null) continue;
            i.setItem(slot++, item(Material.PLAYER_HEAD, "§f" + rec.name(),
                    "§7" + b.ranks.getOrDefault(cid, "RECRUIT") + " · wage " + (long) rec.wage() + "/day · purse " + (long) rec.purseBalance()
                            + " · " + rec.state().name(), "§8roster:" + cid));
        }
        for (MercenaryStore.MemberRec m : store().membersOf(b.id)) {
            if (slot >= 27) break;
            i.setItem(slot++, item(Material.PLAYER_HEAD, "§e" + m.name,
                    "§7sellsword · " + m.rank + " · standing " + (long) m.standing + " · calls " + m.callsAnswered + "/" + (m.callsAnswered + m.callsMissed),
                    "§7Click: raise to officer", "§8member:" + m.name));
        }
        int o = 27;
        for (var offer : store().offers) {
            if (!offer.bandId.equals(b.id) || !"PENDING".equals(offer.state) || o >= 36) continue;
            i.setItem(o++, item(Material.WRITTEN_BOOK, "§eOffer " + offer.id + ": " + offer.type,
                    "§7From " + offer.hirerName + " · " + offer.termDays + "d · signing " + (long) offer.signing + " · wage " + (long) offer.dailyWage + "/day",
                    "§7" + offer.advice, "§aClick: SIGN personally", "§8offer:" + offer.id));
        }
        i.setItem(45, item(Material.VILLAGER_SPAWN_EGG, "§eRecruit a Citizen", "§7§4.1 hire fee from the band treasury; caps name themselves", "§8act:recruit"));
        i.setItem(46, item(Material.NAME_TAG, "§eDeposition State", b.deposeCandidate.isBlank()
                ? "§7No vote open. Officers call one with /merc band depose" : "§7Vote open — successor: " + merc.nameOfKey(b, b.deposeCandidate)));
        i.setItem(47, item(Material.BARRIER, disbandArmed.getOrDefault(p.getUniqueId(), false) ? "§cClick AGAIN to disband" : "§eDisband the Band",
                "§7Wages first, shortfall = your ledger debt, name retires", "§8act:disband"));
        i.setItem(53, item(Material.ARROW, "§7Back"));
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
                "§eName it by text: /merc found <band name> §7(your position becomes its muster point)"));
        i.setItem(40, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    public void openContracts(Player p) {
        Inventory i = inv("Contracts", 54);
        int slot = 0;
        var hirer = new MercCommand2(manager).hirerFor(p);
        for (String line : merc.contractLines(hirer, p)) {
            if (slot >= 45) break;
            i.setItem(slot++, item(Material.PAPER, line));
        }
        i.setItem(53, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /** Tiny local adapter so the contracts page resolves the same hirer the command uses. */
    private record MercCommand2(NpcManager manager) {
        MercenaryManager.Hirer hirerFor(Player p) {
            var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
            return f == null ? manager.mercenary().playerHirer(p) : manager.mercenary().factionHirer(f);
        }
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
        for (String l : lore) {
            if (l.startsWith("§8band:")) bandId = l.substring(7);
            if (l.startsWith("§8act:")) act = l.substring(6);
            if (l.startsWith("§8hire:")) hireType = l.substring(7);
            if (l.startsWith("§8offer:")) offerId = l.substring(8);
            if (l.startsWith("§8member:")) memberName = l.substring(9);
            if (l.startsWith("§8join:")) act = "join";
        }
        if (name.equals("§7Back")) {
            if (title.endsWith("Board")) { if (backToHub != null) backToHub.accept(p); else p.closeInventory(); }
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
        if (title.endsWith("Band")) {
            var b = store().band(selectedBand.getOrDefault(p.getUniqueId(), ""));
            if (b == null) return;
            if (hireType != null) {
                // GUI signature uses the same resolution as /merc hire: garrison posts to the claim stood in,
                // bodyguard is personal, escort rides the player's company/faction, field needs a named enemy (text).
                var type = MercenaryMath.ContractType.parse(hireType);
                if (type == MercenaryMath.ContractType.FIELD_SERVICE) {
                    p.sendMessage("§eField service names its enemy: /merc hire " + b.id + " field <days> <enemy faction> — declared wars only.");
                    return;
                }
                MercenaryManager.Hirer hirer;
                String target = "", targetName = "";
                if (type == MercenaryMath.ContractType.BODYGUARD) hirer = merc.playerHirer(p);
                else if (type == MercenaryMath.ContractType.ESCORT) {
                    var co = manager.companies().available() ? manager.companies().companyOf(p.getUniqueId()) : null;
                    if (co != null) hirer = merc.companyHirer(co.id(), co.name());
                    else {
                        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                        if (f == null) { p.sendMessage("§cEscorts are signed by a company or a faction."); return; }
                        hirer = merc.factionHirer(f);
                    }
                    target = "caravan route"; targetName = target;
                } else {
                    var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                    if (f == null) { p.sendMessage("§cGarrisons are posted by factions."); return; }
                    hirer = merc.factionHirer(f);
                    var loc = p.getLocation();
                    target = loc.getWorld().getName() + ":" + (loc.getBlockX() >> 4) + ":" + (loc.getBlockZ() >> 4);
                    if (!manager.factions().claimKeys(f.id()).contains(target)) { p.sendMessage("§cStand in one of your faction's claims to post the garrison there."); return; }
                    targetName = target;
                }
                String err = merc.hireBand(hirer, b, type, 7, target, targetName, "SOLDIERS_ONLY", "PLAYER:" + p.getUniqueId());
                p.sendMessage(err == null ? "§aSigned at the posted price (7-day term; other terms via /merc hire)." : "§c" + err);
                openBand(p, b);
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
                String err = merc.answerOffer(p, offerId, true);
                p.sendMessage(err == null ? "§aSigned personally." : "§c" + err);
            } else if (memberName != null) {
                String err = merc.setOfficer(p, memberName, true);
                p.sendMessage(err == null ? "§a" + memberName + " is an officer of the band." : "§c" + err);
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
