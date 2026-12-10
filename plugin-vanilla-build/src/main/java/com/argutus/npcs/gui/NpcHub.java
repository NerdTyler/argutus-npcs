package com.argutus.npcs.gui;

import com.argutus.npcs.NpcManager;
import com.argutus.npcs.build.BuildEngine;
import com.argutus.npcs.logic.DreadMath;
import com.argutus.npcs.logic.PopulationTiers;
import com.argutus.npcs.logic.RosterOwnerMath;
import com.argutus.npcs.model.NpcKind;
import com.argutus.npcs.model.NpcRecord;
import com.argutus.npcs.model.NpcRole;
import com.argutus.npcs.hook.FactionsHook;
import com.argutus.npcs.model.OwnerType;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.*;

/**
 * /npc GUI hub (SPEC GUI mandate): GUI-first management, commands
 * underneath, controller parity (everything is inventory clicks).
 * Panels: Hub / My Workers / Citizens / Hire (informed confirm) /
 * Payroll / Standing (infamy, outlaw, Dread, Tyrant, pull score) /
 * Town & Roads (tier, projects, approvals, departures, memorials) /
 * Stores designation.
 */
public final class NpcHub implements Listener {
    private static final String T = "§8Argutus NPCs";
    private final NpcManager manager;
    private TownHub townHub; // §36: wired by ArgutusNpcs.onEnable (the Towns panel lives in its own hub)
    public void setTownHub(TownHub townHub) { this.townHub = townHub; }
    private BackupMarketHub backupHub; // §67: wired by ArgutusNpcs.onEnable
    public void setBackupHub(BackupMarketHub backupHub) { this.backupHub = backupHub; }
    private UnionHub unionHub; // §67: wired by ArgutusNpcs.onEnable
    public void setUnionHub(UnionHub unionHub) { this.unionHub = unionHub; }
    private HousingBoard housingBoard; // §67 addendum 5 (1.5.30, L-1): wired by ArgutusNpcs.onEnable
    public void setHousingBoard(HousingBoard housingBoard) { this.housingBoard = housingBoard; }
    // §67 addendum 5 (1.5.30, L-3): Great Projects abandon/demolish run the two-click arm.
    private final Map<UUID, com.argutus.npcs.logic.ArmGate> projectArms = new HashMap<>();
    private final Map<UUID, String> pendingHire = new HashMap<>(); // player -> "KIND:ROLE"
    private final Map<UUID, UUID> selectedNpc = new HashMap<>();
    private final Map<UUID, String> releaseArm = new HashMap<>(); // §38: player -> record id armed for the confirming click
    private final Map<UUID, String> employArm = new HashMap<>(); // §76 (1.5.38): player -> record id armed for the confirming Employ click
    private final Map<UUID, String> companyReleaseArm = new HashMap<>(); // §76 (1.5.38): player -> record id armed for the confirming company-release click
    private final Map<UUID, com.argutus.npcs.logic.ArmGate> fireArms = new HashMap<>(); // §67 addendum 7 (1.5.32): player -> Fire arm gate (key: "fire:<record id>")

    // Pre-deploy fix wave (1.5.27, PD-1/PD-3): panel paging on the Gazette
    // pattern — every actionable list pages; no silent caps anywhere.
    private final Map<UUID, Map<String, Integer>> panelPages = new HashMap<>();

    private int pageOf(Player p, String key) {
        return panelPages.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>()).getOrDefault(key, 0);
    }

    /** Clamp the stored page for {@code key} and place Prev/Next arrows when the list spans pages. Returns the page to render. */
    private int paginate(Inventory i, Player p, String key, int total, int perPage, int prevSlot, int nextSlot) {
        int pages = com.argutus.npcs.logic.GuiSteps.pageCount(total, perPage);
        int page = com.argutus.npcs.logic.GuiSteps.clampPage(pageOf(p, key), total, perPage);
        if (pages > 1) {
            if (page > 0) i.setItem(prevSlot, item(Material.ARROW, "§ePrev page", "§8pg:" + key + ":prev", "§7Page " + (page + 1) + " of " + pages));
            if (page < pages - 1) i.setItem(nextSlot, item(Material.ARROW, "§eNext page", "§8pg:" + key + ":next", "§7Page " + (page + 1) + " of " + pages));
        }
        return page;
    }

    /** Re-render the panel a page key belongs to (the nav click's other half). */
    private void reopenPage(Player p, String key) {
        switch (key) {
            case "roster-workers" -> openList(p, NpcKind.WORKER);
            case "roster-citizens" -> openList(p, NpcKind.CITIZEN);
            case "company-staff" -> openCompanyStaff(p);
            case "payroll" -> openPayroll(p);
            case "standing-outlaws" -> openStanding(p);
            case "town-approvals" -> openTown(p);
            case "memorials" -> openMemorials(p);
            case "departures" -> openDepartures(p);
            case "director-lines" -> openDirector(p);
            case "factions" -> openFactions(p);
            case "politics-lines", "politics-decide" -> openPolitics(p);
            case "polfac-support" -> openPoliticsFactions(p, "support");
            case "polfac-stance" -> openPoliticsFactions(p, "stance");
            case "ambassadors-appoint", "ambassadors-expel" -> openAmbassadors(p);
            case "ambassador-target" -> { String c = ambCitizen.get(p.getUniqueId()); if (c != null) openAmbassadorTarget(p, c); else openAmbassadors(p); }
            case "ballots-lines", "ballots-votes" -> openBallots(p);
            case "ideology-lines", "ideology-targets" -> openIdeology(p);
            case "espionage-lines", "espionage-agents", "espionage-targets" -> openEspionage(p);
            case "transport-routes" -> openTransport(p);
            case "prisoners" -> openPrisoners(p);
            case "family" -> openFamily(p);
            case "marry" -> openMarry(p);
            case "heir" -> openHeir(p);
            case "transfers" -> openTransfers(p);
            case "courtship-propose", "courtship-foster" -> openCourtship(p);
            case "foster-hosts" -> { String c = fosterChildSel.get(p.getUniqueId()); if (c != null) openFosterHosts(p, c); else openFamily(p); }
            case "requests-board", "requests-infra" -> openRequests(p);
            case "pilgrimage" -> openPilgrimage(p);
            case "projects" -> openProjects(p);
            case "project-companies" -> {
                String sel = selectedProject.get(p.getUniqueId());
                if (sel != null) openProjectCompanies(p, sel, projectCompanyMode.getOrDefault(p.getUniqueId(), "supplier"));
                else openProjects(p);
            }
            default -> openHub(p);
        }
    }

    public NpcHub(NpcManager manager) { this.manager = manager; }

    private static ItemStack item(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(name);
        if (lore.length > 0) meta.setLore(List.of(lore));
        it.setItemMeta(meta);
        return it;
    }

    private static Inventory inv(String title, int size) {
        return Bukkit.createInventory(null, size, T + " · " + title);
    }

    public void openHub(Player p) {
        Inventory i = inv("Hub", 54);
        i.setItem(10, item(Material.IRON_PICKAXE, "§eMy Workers", "§7Hire, assign and manage workers"));
        i.setItem(12, item(Material.EMERALD, "§eCitizens", "§7Residents and service desks"));
        i.setItem(14, item(Material.WRITTEN_BOOK, "§eHire", "§7Bring in a new citizen or worker"));
        i.setItem(16, item(Material.GOLD_INGOT, "§ePayroll", "§7Daily wages, purses and costs"));
        i.setItem(19, item(Material.PAPER, "§eGazette", "§7Your faction's bulletin — on demand only"));
        i.setItem(21, item(Material.NAME_TAG, "§eStanding", "§7Infamy, outlaws, Dread, pull score"));
        i.setItem(23, item(Material.BRICKS, "§eTown & Roads", "§7Tier, projects, approvals, memorials",
                "§7(Town list, stores and mayors live on the Towns panel)"));
        i.setItem(25, item(Material.CHEST, "§eStores", "§7Designate material/food chests, plots, beds"));
        i.setItem(27, item(Material.COMPASS, "§eTransport & Tolls", "§7Routes, bridges, tunnels, subways, ships"));
        i.setItem(28, item(Material.IRON_BARS, "§ePrisoners", "§7War captives: ransom, exchange, work, release"));
        i.setItem(29, item(Material.PLAYER_HEAD, "§eFamily", "§7Households, children, elders, heirs"));
        i.setItem(30, item(Material.WRITABLE_BOOK, "§eRequests & Shadow", "§7Citizen wants, shadow board, infrastructure requests"));
        i.setItem(31, item(Material.SPLASH_POTION, "§eHealth & Plague", "§7Town health, outbreaks, quarantine, care"));
        i.setItem(32, item(Material.CLOCK, "§eSeason", "§7" + manager.seasonLine(),
                "§7Click to print the season line in chat (opens no panel)"));
        {
            var tf = factionOf(p);
            String tstate = tf == null ? "NPCs: (no faction)" : manager.toggleStateLine(NpcManager.factionKey(tf.id()));
            i.setItem(33, item(Material.LEVER, "§e" + tstate,
                    "§7Leader only. Turning OFF winds citizens down over days:",
                    "§7wages paid out, debts stay on the ledger, Dread is NOT forgiven.",
                    "§7Click to toggle (cooldown applies)."));
        }
        i.setItem(34, item(Material.BRICKS, "§eDesignate building", "§7Use YOUR OWN build as a school/prison/temple/... (checklist-gated)"));
        i.setItem(35, item(Material.LECTERN, "§eFaction Director", "§7Mandate, growth posture, briefing, activity log,", "§7claim-approval queue — claims are NEVER auto-bought"));
        i.setItem(36, item(Material.MAP, "§eNPC Factions", "§7Seeded NPC factions: stage, population, control"));
        i.setItem(37, item(Material.BOOK, "§ePolitics & Standing", "§7Your NPC-faction standing (full math), leader/persona,", "§7alliances, civil wars, officer proposals, abdication"));
        i.setItem(38, item(Material.PAPER, "§eBallots", "§7Open votes in your NPC faction — one ballot each,", "§7changeable until close; abstention is the default (§25.10)"));
        i.setItem(39, item(Material.COMPASS, "§eIdeology", "§7Citizen sympathy, movements, campaigns and defenses (§26)"));
        i.setItem(40, item(Material.SPYGLASS, "§eEspionage", "§7Citizen agents, banded reports, missions, sweeps (§25.11)", "§7Leader/officer only — reports are handler secrets"));
        i.setItem(41, item(Material.IRON_SWORD, "§eMercenary Board", "§7Bands, contracts, sellsword membership, founded bands (§29)", "§7One board, one law, posted prices — also /merc and /f mercenary"));
        i.setItem(42, item(Material.BEACON, "§eGreat Projects", "§7Monumental faction works (§30): roads, walls, cathedrals,", "§7harbors, halls — and THE GREAT WORK. Labor view + status."));
        i.setItem(43, item(Material.OAK_DOOR, "§eTowns", "§7Multiple towns per faction (§36): mayors by government,", "§7elections, guard-escorted exploration — also /town",
                "§7(Faction tier, projects and approvals live in Town & Roads)"));
        // §67 (1.5.25): the §51 backup market and §57 unions get their hub doors (V-51/V-52).
        i.setItem(44, item(Material.GOLD_INGOT, "§eBackup Market", "§7The §51 price-backup market — opens only while DivinityEconomy is down", "§7Also /backupmarket"));
        i.setItem(45, item(Material.IRON_PICKAXE, "§eUnions", "§7Labour locals, funds, arrears, leader settlement (§57)", "§7Also /union"));
        // §67 addendum 5 (1.5.30, GUI-flow L-1): the §52 property market gets its hub
        // door — it was the one subsystem reachable only by guessing /property board.
        i.setItem(47, item(Material.RED_BED, "§eProperty & Investments", "§7The housing board: homes for sale, your own units,",
                "§7investments and escrows (§52/§56)", "§7Also /property board"));
        // §86 (1.5.47): the Company Staff door — rendered ONLY for a
        // viewer who personally CEOs at least one company (the same
        // lookup the window's membership reads); hidden otherwise.
        // (NAME_TAG: Material.BRIEFCASE exists in neither Paper API
        // this plugin builds against — checked 1.21.1 and 26.3.)
        if (!manager.playerCompaniesCeoOf(p).isEmpty()) {
            i.setItem(48, item(Material.NAME_TAG, "§eCompany Staff",
                    "§7Your companies' NPC employees — zones, work, management (§86)",
                    "§7Also /npc company staff"));
        }
        // §67 (1.5.25, V-30): the /npc info counts, on the hub.
        i.setItem(46, item(Material.PAPER, "§eServer counts",
                "§7Records: §f" + manager.records().size() + " §7· NPC companies: §f" + manager.town().npcCompanies.size(),
                "§7Projects: §f" + manager.town().projects.size() + " §7· roads: §f" + manager.town().roads.size()
                        + " §7· routes: §f" + manager.town().routes.size() + " §7· ships: §f" + manager.town().ships.size(),
                "§7Prisoners: §f" + manager.town().prisoners.size() + " §7· day §f" + manager.town().dayIndex,
                "§7" + manager.seasonLine(),
                "§7Click to print the /npc info line"));
        p.openInventory(i);
    }

    /** §67 (1.5.25): public — /npc list reads the SAME roster the GUI shows (V-02). */
    public List<NpcRecord> visibleTo(Player p) {
        List<NpcRecord> out = new ArrayList<>();
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        for (NpcRecord r : manager.records()) {
            if (r.state().name().equals("DEAD") || r.state().name().equals("QUIT")) continue;
            if (r.ownerType() == OwnerType.PLAYER && r.ownerId().equals(p.getUniqueId().toString())) out.add(r);
            else if (f != null && r.ownerType() == OwnerType.FACTION && r.ownerId().equals(f.id().toString())) out.add(r);
            else if (r.ownerType() == OwnerType.COMPANY && manager.companies().available()) {
                var co = manager.companies().byId(UUID.fromString(r.ownerId()));
                if (co != null && co.ceo().equals(p.getUniqueId())) out.add(r);
            }
        }
        return out;
    }

    /**
     * The roster row lore — shared by openList and the §86 staff
     * window so the doors can never drift: identity lines, the §85
     * owner line (after the wage/purse lines, before the injury
     * line), the §66 injury line, and — on staff rows — the §86
     * work-behavior lines. The ClickIdentity line rides last.
     */
    private List<String> rosterLore(Player p, NpcRecord r, boolean staff) {
        var mods = manager.modifiersFor(r);
        List<String> lore = new ArrayList<>(List.of(
                "§7" + r.race() + " · " + r.role().name() + " · " + r.trait(),
                "§7Level " + r.level() + " · state " + r.state().name(),
                "§7Wage/day " + (long) mods.dailyWage() + " · rate " + (int) (mods.rateFraction() * 100) + "% of player",
                "§7Purse " + (long) r.purseBalance() + " · unpaid " + r.unpaidDays() + "d"));
        // §85 (1.5.47): ONE owner line on every row — whose payroll this
        // person is on, named through the owning hook when it can be.
        lore.add(RosterOwnerMath.ownerLine(r.ownerType(), manager.ownerDisplayName(r)));
        String inj = com.argutus.npcs.HealingManager.injuryLine(r); // §66 (1.5.24): injury state + count, same line as /npc list
        if (!inj.isBlank()) lore.add(r.injured() ? "§c" + inj : "§7" + inj);
        if (staff) {
            // §86 (1.5.47): the work-behavior lines — where this employee
            // works from, and the work facts of the record.
            lore.add(RosterOwnerMath.zoneLine(r.zoneRef()));
            lore.add(RosterOwnerMath.workLine(r.role().name(), r.state().name()));
        }
        lore.add("§aClick to manage");
        // §67 addendum 5 (1.5.30, GUI-flow L-2): the row carries the record's
        // IDENTITY — names come from a pool and repeat, so the click resolves
        // by this id, never by the display name (ClickIdentity).
        lore.add(com.argutus.npcs.logic.ClickIdentity.npcLore(r.id()));
        return lore;
    }

    private void openList(Player p, NpcKind kind) {
        Inventory i = inv(kind == NpcKind.WORKER ? "My Workers" : "Citizens", 54);
        // 1.5.27 (PD-3): the roster pages — the text twin (/npc list) is uncapped.
        List<NpcRecord> rows = new ArrayList<>();
        for (NpcRecord r : visibleTo(p)) if (r.kind() == kind) rows.add(r);
        // §85 (1.5.47): the rows group into owner bands (own, company,
        // faction, rest) BEFORE the page is cut — pagination applies
        // to the grouped list, and the band order is stable within.
        rows = RosterOwnerMath.grouped(rows, NpcRecord::ownerType);
        int page = paginate(i, p, kind == NpcKind.WORKER ? "roster-workers" : "roster-citizens", rows.size(), 45, 45, 46);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(page, 45); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(page, 45, rows.size()); idx++) {
            NpcRecord r = rows.get(idx);
            i.setItem(slot++, item(Material.PLAYER_HEAD, "§e" + r.name(), rosterLore(p, r, false).toArray(new String[0])));
        }
        // §67 addendum 5 (1.5.30, GUI-flow S-10): an empty roster explains itself.
        if (rows.isEmpty()) i.setItem(22, item(Material.PAPER,
                kind == NpcKind.WORKER ? "§7No workers yet" : "§7No citizens yet",
                "§7Bring one in from the Hire panel — they will appear here."));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /**
     * §86 (1.5.47): the Company Staff window — ONLY the COMPANY-owned
     * NPCs of the companies the viewer personally CEOs (§85's owner
     * line names the firm on every row, so a CEO of several sees his
     * staff grouped by company, in hook order), each row carrying the
     * work-behavior lines (zone, work) beyond the standard roster
     * lore. Clicking a row opens the ordinary NPC detail panel —
     * bed, zone, chest, recall and the §76 employ/release door all
     * live there already; this window is the CEO's index into it.
     * Membership is RosterOwnerMath.isStaff over the §86 CEO lookup —
     * another CEO's employees are never here.
     */
    public void openCompanyStaff(Player p) {
        var cos = manager.playerCompaniesCeoOf(p);
        Map<String, Integer> band = new HashMap<>();
        Set<String> ids = new HashSet<>();
        for (int k = 0; k < cos.size(); k++) {
            band.put(cos.get(k).id().toString(), k);
            ids.add(cos.get(k).id().toString());
        }
        List<NpcRecord> rows = new ArrayList<>();
        for (NpcRecord r : manager.records()) {
            if (r.state().name().equals("DEAD") || r.state().name().equals("QUIT")) continue;
            if (RosterOwnerMath.isStaff(r.ownerType(), r.ownerId(), ids)) rows.add(r);
        }
        // Group by company: the sort is stable, so each firm's staff
        // keep their roster order inside the group.
        rows.sort(Comparator.comparingInt(r -> band.getOrDefault(r.ownerId(), Integer.MAX_VALUE)));
        Inventory i = inv("Company Staff", 54);
        int page = paginate(i, p, "company-staff", rows.size(), 45, 45, 46);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(page, 45); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(page, 45, rows.size()); idx++) {
            NpcRecord r = rows.get(idx);
            i.setItem(slot++, item(Material.PLAYER_HEAD, "§e" + r.name(), rosterLore(p, r, true).toArray(new String[0])));
        }
        if (rows.isEmpty()) i.setItem(22, item(Material.PAPER, "§7No company staff yet",
                "§7Employ an NPC by your company — they will appear here."));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private void openNpcDetail(Player p, NpcRecord r) {
        selectedNpc.put(p.getUniqueId(), r.id());
        Inventory i = inv("NPC " + r.name(), 27);
        List<String> headLore = new ArrayList<>(List.of(
                "§7" + r.race() + " · " + r.role().name() + " · " + r.trait() + " · level " + r.level(),
                "§7State " + r.state().name() + " · purse " + (long) r.purseBalance()));
        // §66 (1.5.24): injury state + the persistent count, same line as the roster and /npc list.
        String injLine = com.argutus.npcs.HealingManager.injuryLine(r);
        if (!injLine.isBlank()) headLore.add(r.injured() ? "§c" + injLine : "§7" + injLine);
        // §41 (1.5.6): donor provenance — shown only on citizens who were GIFTED to the town.
        if (!r.giftedByName().isBlank()) headLore.add("§7Gifted to the town by §f" + r.giftedByName());
        i.setItem(4, item(Material.PLAYER_HEAD, "§e" + r.name(), headLore.toArray(new String[0])));
        i.setItem(10, item(Material.RED_BED, "§eAssign bed here", "§7Sets this NPC's bed to your position"));
        i.setItem(12, item(Material.COMPASS, "§eSet work zone here", "§7Bounded work area centre = your position"));
        i.setItem(14, item(Material.CHEST, "§eSet output chest", "§7Look at a chest, then click"));
        i.setItem(16, item(Material.ENDER_PEARL, "§eRecall to me", "§7Teleport the NPC to you and re-anchor"));
        // §38: release to the town — only the owner's own household workers carry the button.
        if (r.kind() == NpcKind.WORKER && r.ownerType() == OwnerType.PLAYER && r.ownerId().equals(p.getUniqueId().toString())) {
            var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
            boolean armed = r.id().toString().equals(releaseArm.get(p.getUniqueId()));
            i.setItem(20, item(Material.EMERALD, armed ? "§cRelease to the town — click again to CONFIRM" : "§aRelease to the town",
                    "§7" + r.name() + " becomes a citizen of " + (f == null ? "your faction" : f.name()),
                    "§7Counts toward its population · paid on the faction's rails",
                    "§7Keeps name, role, level, XP and purse",
                    "§cPERMANENT — one-way (§38)"));
        }
        // §76 (1.5.38): the player-company door — a CEO viewer sees the
        // Employ button on records the door's gate passes (his household
        // workers, his faction's resident citizens), and the Release
        // button on his own company's employees. The buttons render on
        // the gate's verdict; the click re-judges before it acts.
        var doorCo = manager.playerCompanyCeoOf(p);
        if (doorCo != null && r.ownerType() == OwnerType.COMPANY && r.ownerId().equals(doorCo.id().toString())) {
            boolean armed = r.id().toString().equals(companyReleaseArm.get(p.getUniqueId()));
            i.setItem(21, item(Material.IRON_INGOT, armed ? "§cRelease from " + doorCo.name() + " — click again to CONFIRM" : "§eRelease from " + doorCo.name(),
                    "§7" + r.name() + " leaves " + doorCo.name() + "'s employment",
                    "§7Returns to your faction as a citizen · workers land as RESIDENT",
                    "§7Keeps name, level, XP and purse"));
        } else if (doorCo != null && manager.companyHireCheck(p, r) == null) {
            boolean armed = r.id().toString().equals(employArm.get(p.getUniqueId()));
            i.setItem(21, item(Material.NAME_TAG, armed ? "§cEmploy by " + doorCo.name() + " — click again to CONFIRM" : "§aEmploy by " + doorCo.name(),
                    "§7" + r.name() + " works for " + doorCo.name() + " — paid from its treasury",
                    "§7Keeps role, level, XP and purse — a farmer stays a farmer",
                    "§7Produce feeds the company's storage"));
        }
        // §40: the baker's auto-find wheat toggle — bakers only.
        if (r.role() == NpcRole.BAKER) {
            i.setItem(24, item(Material.WHEAT, "§eAuto-find wheat: " + (r.bakerAutoFind() ? "§aON" : "§cOFF"),
                    "§7ON: he sources wheat from the whole town storage",
                    "§7(assigned chest, material, food, town stores)",
                    "§7OFF: only from his assigned chest",
                    "§7(material chest while he has none) — click to flip"));
        }
        // §67 addendum 7 (1.5.32, audit-fix NEW-A): Fire is armed like its
        // irreversible neighbours — the armed state renders on the button.
        var fireGate = fireArms.get(p.getUniqueId());
        boolean fireArmed = fireGate != null && fireGate.isArmed(com.argutus.npcs.logic.ArmGate.key("fire", r.id().toString()));
        i.setItem(22, item(Material.LAVA_BUCKET, fireArmed ? "§cFire / release — click again to CONFIRM" : "§cFire / release",
                "§7Dismiss this NPC (no fee back)",
                "§cPERMANENT — the record is removed"));
        i.setItem(26, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private void openHire(Player p) {
        Inventory i = inv("Hire", 54);
        int slot = 0;
        for (NpcRole role : NpcRole.values()) {
            if (!role.isWorkerRole()) continue;
            i.setItem(slot++, item(materialFor(role), "§eWorker: " + role.name(), "§7Click for cost breakdown"));
        }
        // §67 (1.5.25, V-01): EVERY citizen role the model defines — HEALER and
        // PRIEST were hireable by text but missing here. The row is driven by
        // NpcRole itself, so a future citizen role appears on both doors at once.
        for (NpcRole role : NpcRole.values()) {
            if (role.isWorkerRole()) continue;
            i.setItem(slot++, item(Material.EMERALD, "§aCitizen: " + role.name(), "§7Click for cost breakdown"));
        }
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private static Material materialFor(NpcRole role) {
        return switch (role) {
            case FARMER -> Material.WHEAT;
            case BAKER -> Material.BREAD;
            case WOODCUTTER -> Material.OAK_LOG;
            case FISHER -> Material.FISHING_ROD;
            case MINER -> Material.IRON_PICKAXE;
            case DIGGER -> Material.IRON_SHOVEL;
            case GUARD -> Material.IRON_SWORD;
            case HAULER -> Material.CHEST;
            case BUILDER -> Material.BRICKS;
            default -> Material.PAPER;
        };
    }

    private void openHireConfirm(Player p, NpcKind kind, NpcRole role) {
        pendingHire.put(p.getUniqueId(), kind.name() + ":" + role.name());
        double fee = kind == NpcKind.WORKER
                ? manager.plugin().getConfig().getDouble("workers.hire-fee", 100)
                : manager.plugin().getConfig().getDouble("citizens.hire-fee", 50);
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        String ownerKey = kind == NpcKind.CITIZEN && f != null ? NpcManager.factionKey(f.id()) : NpcManager.playerKey(p.getUniqueId());
        int effThr = DreadMath.effectiveThreshold(manager.plugin().getConfig().getInt("dread.threshold", 3), f == null ? null : f.governmentId());
        fee = Math.round(fee * DreadMath.hireFeeMult(manager.dreadStacks(ownerKey), effThr) * 100.0) / 100.0;
        double wage = kind == NpcKind.WORKER
                ? manager.plugin().getConfig().getDouble("workers.base-wage-per-day", 25)
                : manager.plugin().getConfig().getDouble("citizens.daily-wage", 10);
        Inventory i = inv("Confirm hire", 27);
        i.setItem(4, item(Material.WRITTEN_BOOK, "§eHire " + kind.name().toLowerCase() + " " + role.name(),
                "§7Hire fee (burned): §f" + (long) fee,
                "§7Wage: §f" + (long) wage + "/day §7into their purse",
                "§7Food: §f2 units/day §7from your food chest",
                "§7Unpaid 1d = warning, 2d = strike, 3d = quit/migrate",
                "§7Output goes to chests only — no money/XP farming"));
        // §67 addendum 5 (1.5.30, GUI-flow S-12): the confirm pair is the house
        // standard — EMERALD_BLOCK confirm / BARRIER cancel at 11/15 (as on
        // Confirm Founding and Politics Decide); names unchanged, dispatch holds.
        i.setItem(11, item(Material.EMERALD_BLOCK, "§aConfirm"));
        i.setItem(15, item(Material.BARRIER, "§cCancel"));
        p.openInventory(i);
    }

    private void openPayroll(Player p) {
        Inventory i = inv("Payroll", 54);
        // 1.5.27 (PD-3): rows page like the roster; the total still sums EVERYONE.
        List<NpcRecord> rows = visibleTo(p);
        double total = 0;
        for (NpcRecord r : rows) total += manager.modifiersFor(r).dailyWage();
        int pages = com.argutus.npcs.logic.GuiSteps.pageCount(rows.size(), 45);
        int page = paginate(i, p, "payroll", rows.size(), 45, 45, 46);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(page, 45); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(page, 45, rows.size()); idx++) {
            NpcRecord r = rows.get(idx);
            var mods = manager.modifiersFor(r);
            i.setItem(slot++, item(Material.PAPER, "§e" + r.name(),
                    "§7Wage/day " + (long) mods.dailyWage() + " · purse " + (long) r.purseBalance(),
                    "§7Unpaid days: " + r.unpaidDays()));
        }
        // §67 addendum 5 (1.5.30, GUI-flow S-1/S-10): Payroll gets the standard
        // Back at 49 (the totals move to 47) and an empty-state explainer.
        if (rows.isEmpty()) i.setItem(22, item(Material.PAPER, "§7Nobody on the payroll",
                "§7Hire from the Hire panel — their wages will land here."));
        i.setItem(47, item(Material.GOLD_INGOT, "§eTotal daily wages: " + (long) total));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        var pf = factionOf(p);
        String warn = manager.foodWarning(pf);
        if (warn != null) i.setItem(pages > 1 ? 53 : 45, item(Material.WHEAT, "§c" + warn));
        p.openInventory(i);
    }

    /** §67 (1.5.25, V-05): the Payroll panel's numbers as text lines — /npc payroll prints these. */
    public List<String> payrollLines(Player p) {
        List<String> out = new ArrayList<>();
        List<NpcRecord> vis = visibleTo(p);
        double total = 0;
        for (NpcRecord r : vis) {
            var mods = manager.modifiersFor(r);
            total += mods.dailyWage();
            out.add("§e" + r.name() + " §7— wage/day " + (long) mods.dailyWage()
                    + " · purse " + (long) r.purseBalance() + " · unpaid " + r.unpaidDays() + "d");
        }
        if (vis.isEmpty()) out.add("§7No NPCs on your payroll.");
        out.add("§eTotal daily wages: " + (long) total);
        String warn = manager.foodWarning(factionOf(p));
        if (warn != null) out.add("§c" + warn);
        return out;
    }

    private void openStanding(Player p) {
        Inventory i = inv("Standing", 54);
        int infamy = manager.infamyOf(p.getUniqueId());
        boolean outlaw = manager.isOutlaw(p.getUniqueId());
        var myRec = manager.town().atrocity.get(p.getUniqueId().toString());
        double debt = myRec == null ? 0 : ((Number) myRec.getOrDefault("debt", 0.0)).doubleValue();
        Double bounty = manager.town().bounties.get(p.getUniqueId().toString());
        i.setItem(4, item(Material.NAME_TAG, "§eYour standing",
                "§7Infamy: §f" + infamy + (outlaw ? " §c(OUTLAW)" : ""),
                "§7Reparation debt: §f" + (long) debt,
                bounty != null ? "§cBounty on you: " + (long) (double) bounty : "§7No bounty on you"));
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        if (f != null) {
            int stacks = manager.dreadStacks(NpcManager.factionKey(f.id()));
            boolean tyrant = manager.ownerIsTyrant(NpcManager.factionKey(f.id()), f.governmentId());
            i.setItem(13, item(Material.WITHER_SKELETON_SKULL, "§e" + f.name(),
                    "§7Dread: §f" + stacks + (tyrant ? " §c(TYRANT — general strike, tiers frozen)" : ""),
                    "§7Population tier: §f" + manager.tierOf(f.id()).name(),
                    "§7Pull score (migration): §f" + (long) manager.pullScore(f, null),
                    "§7Grievances held: §f" + manager.town().grievances.stream().filter(g -> g.startsWith(f.id() + "|")).count()));
        }
        // 1.5.27 (PD-3): the outlaw list pages (region 18–44).
        List<UUID> outlaws = new ArrayList<>();
        for (var e : manager.town().atrocity.entrySet()) {
            UUID who = UUID.fromString(e.getKey());
            if (manager.isOutlaw(who)) outlaws.add(who);
        }
        int opage = paginate(i, p, "standing-outlaws", outlaws.size(), 27, 45, 46);
        int slot = 18;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(opage, 27); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(opage, 27, outlaws.size()); idx++) {
            UUID who = outlaws.get(idx);
            i.setItem(slot++, item(Material.SKELETON_SKULL, "§cOutlaw: " + Bukkit.getOfflinePlayer(who).getName(),
                    "§7Infamy " + manager.infamyOf(who),
                    manager.town().bounties.containsKey(who.toString())
                            ? "§7Bounty: " + (long) (double) manager.town().bounties.get(who.toString()) : "§7No funded bounty"));
        }
        long thefts = manager.town().crimeLog.stream().filter(l -> l.startsWith("THEFT|")).count();
        long caught = manager.town().crimeLog.stream().filter(l -> l.startsWith("THEFT|caught")).count();
        long smuggled = manager.town().crimeLog.stream().filter(l -> l.startsWith("SMUGGLE|")).count();
        i.setItem(22, item(Material.COAL, "§eCrime (server log)",
                "§7Thefts: " + thefts + " (caught " + caught + ")",
                "§7Smuggling incidents: " + smuggled,
                "§7Shadow-board postings: " + manager.town().shadowBoard.size()));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private void openTown(Player p) {
        Inventory i = inv("Town & Roads", 54);
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        if (f == null) {
            i.setItem(4, item(Material.BARRIER, "§cNo faction", "§7Towns belong to factions."));
            i.setItem(49, item(Material.ARROW, "§7Back"));
            p.openInventory(i);
            return;
        }
        PopulationTiers.Tier tier = manager.tierOf(f.id());
        i.setItem(4, item(Material.BRICKS, "§e" + f.name() + " — " + tier.name(),
                "§7Hamlet 5 · Town 10 · City 20 housed+fed+paid citizens",
                "§7Government: " + f.governmentId() + " · Doctrine: " + f.doctrineId()));
        var active = manager.build().activeProject(f.id());
        if (active != null) {
            String[] blocks = String.valueOf(active.get("blocks")).split(" ");
            int placed = ((Number) active.get("placed")).intValue();
            i.setItem(13, item(Material.CRAFTING_TABLE, "§eBuilding: " + active.get("template"),
                    // §70 (1.5.34): standing, not visited — the same BuildMath line the /npc town text leg prints.
                    "§7Progress: " + com.argutus.npcs.build.BuildEngine.progressLineFor(active),
                    "§7Materials come from the faction material chest"));
            i.setItem(22, item(Material.BARRIER, "§cCancel project", "§7Cancel mode: " + manager.town().storeFor(NpcManager.factionKey(f.id())).getOrDefault("cancelMode", "stay")));
        } else {
            i.setItem(13, item(Material.PAPER, "§7No active project", "§7Projects auto-start when tier + plot + materials allow"));
        }
        // §18.4 naming (1.5.50): the faction's NPC companies with CEOs named (slots 14–21;
        // the server cap is 6) — the same lines /npc town prints.
        int coSlot = 14;
        for (String line : manager.npcCompanyLines(f.id())) {
            if (coSlot > 21) break;
            i.setItem(coSlot++, item(Material.IRON_PICKAXE, "§e" + line, "§7NPC company — rivals compete openly (§18.4)"));
        }
        // 1.5.27 (PD-3): the approval queue pages (region 27–44; nav at 48/52 — 45–47 are panel buttons).
        List<String> approvals = manager.pendingApprovals(f.id());
        int apage = paginate(i, p, "town-approvals", approvals.size(), 18, 48, 52);
        int slot = 27;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(apage, 18); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(apage, 18, approvals.size()); idx++) {
            String industry = approvals.get(idx);
            i.setItem(slot++, item(Material.WRITABLE_BOOK, "§eApprove NPC company: " + industry,
                    "§7Your government requires leader approval", "§aClick to found it"));
        }
        long roads = manager.town().roads.stream().filter(r -> f.id().toString().equals(String.valueOf(r.get("faction-id")))).count();
        i.setItem(45, item(Material.DIRT_PATH, "§eRoads: " + roads, "§7Build with /npc road a, then /npc road b"));
        i.setItem(46, item(Material.POPPY, "§eMemorials", "§7The dead and their purse waterfalls"));
        i.setItem(47, item(Material.MAP, "§eDepartures", "§7Who left, where to, and why"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private void openMemorials(Player p) {
        Inventory i = inv("Memorials", 54);
        var list = new ArrayList<>(manager.town().memorials);
        Collections.reverse(list);
        // 1.5.27 (PD-3): memorials page — no silent cap.
        int page = paginate(i, p, "memorials", list.size(), 45, 45, 46);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(page, 45); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(page, 45, list.size()); idx++) {
            var m = list.get(idx);
            i.setItem(slot++, item(Material.POPPY, "§e" + m.get("name"),
                    "§7" + m.get("race") + " · " + m.get("role"),
                    "§7Purse " + (long) ((Number) m.get("purse")).doubleValue()
                            + " → funeral " + (long) ((Number) m.get("funeral")).doubleValue()
                            + ", estate " + (long) ((Number) m.get("estate")).doubleValue(),
                    "§7Household: " + String.valueOf(m.get("household"))));
        }
        if (list.isEmpty()) i.setItem(22, item(Material.PAPER, "§7No memorials yet",
                "§7The dead are remembered here — name, role, and where their purse went."));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private void openDepartures(Player p) {
        Inventory i = inv("Departures", 54);
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        var list = new ArrayList<>(manager.town().departures);
        Collections.reverse(list);
        // 1.5.27 (PD-3): filter first, then page — no silent cap.
        List<String[]> rows = new ArrayList<>();
        for (String d : list) {
            String[] parts = d.split("\\|");
            if (parts.length < 5) continue;
            if (f != null && !parts[0].equals(f.id().toString())) continue;
            rows.add(parts);
        }
        int page = paginate(i, p, "departures", rows.size(), 45, 45, 46);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(page, 45); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(page, 45, rows.size()); idx++) {
            String[] parts = rows.get(idx);
            i.setItem(slot++, item(Material.MAP, "§e" + parts[1] + " → " + parts[2], "§7" + parts[3], "§7" + parts[4]));
        }
        if (rows.isEmpty()) i.setItem(22, item(Material.PAPER, "§7No departures yet",
                "§7Citizens who quit or migrate are recorded here — who, where to, and why."));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private final Map<UUID, Integer> gazettePage = new HashMap<>();

    /** Gazette (SPEC §24.1): on-demand faction bulletin from the NPC event log. Never auto-posted, never bridged. */
    public void openGazette(Player p) {
        boolean ops = p.hasPermission("argutusnpcs.admin");
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        List<String> lines = manager.gazetteLines(f, ops);
        int page = gazettePage.getOrDefault(p.getUniqueId(), 0);
        int perPage = 21;
        int pages = Math.max(1, (lines.size() + perPage - 1) / perPage);
        page = Math.min(page, pages - 1);
        Inventory i = inv("Gazette" + (ops ? " (server)" : f == null ? "" : " — " + f.name()), 54);
        if (lines.isEmpty()) {
            i.setItem(4, item(Material.PAPER, "§7No news", "§7Nothing has happened yet. It will."));
        }
        for (int s = 0; s < perPage; s++) {
            int idx = page * perPage + s;
            if (idx >= lines.size()) break;
            String line = lines.get(idx);
            i.setItem(s, item(Material.PAPER, "§e·", "§f" + (line.length() > 90 ? line.substring(0, 90) + "…" : line)));
        }
        if (page > 0) i.setItem(45, item(Material.ARROW, "§eGazette prev"));
        if (page < pages - 1) i.setItem(53, item(Material.ARROW, "§eGazette next"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    public void openStoresPublic(Player p) { openStores(p); }

    /** Designate-your-own-build panel (INTERFACE LAW: the GUI door for /npc designate). */
    public void openDesignate(Player p) {
        Inventory i = inv("Designate Building", 27);
        String[] types = {"SCHOOL", "PRISON", "JAIL", "TEMPLE", "SHRINE", "CATHEDRAL", "PORT", "WAREHOUSE",
                // §66 (1.5.24): the player's own healing station and tavern — designated, the designator operates them.
                "HOSPITAL", "TAVERN",
                // §68 (1.5.34, S9): the apartment block (its 6 units are read
                // from the build's beds) and the ruler's seat (bed + desk
                // point; one per town — the guard's refusal is the manager's).
                "APARTMENT_BLOCK", "RULERS_SEAT",
                // §69 (1.5.34, L2): the HOTEL — designated hotels stack past
                // the planner's one (Q2 settled); rooms read from its beds.
                "HOTEL"};
        Material[] mats = {Material.BOOK, Material.IRON_BARS, Material.IRON_DOOR, Material.BEACON,
                Material.STONE_BRICKS, Material.QUARTZ_BLOCK, Material.OAK_BOAT, Material.BARREL,
                Material.SPLASH_POTION, Material.BREWING_STAND, Material.BRICKS, Material.GOLD_BLOCK,
                Material.RED_BED};
        for (int t = 0; t < types.length; t++) {
            var req = com.argutus.npcs.logic.BuildingValidator.requiredPoints(types[t]);
            i.setItem(t, item(mats[t], "§eDesignate: " + types[t],
                    "§7Stand inside your build. Required points: " + (req.isEmpty() ? "none" : String.join(", ", req)),
                    "§7Set points with /npc point <name>. Checklist must be green."));
        }
        i.setItem(22, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private void openStores(Player p) {
        // §87 (1.5.49, audit B2): the chest buttons say WHICH stores they designate —
        // the click writes the designator's own store AND his faction's (see the
        // "Stores" click handler); the lore names both so the panel cannot repeat
        // the silent faction-only trap the bare "Designated." hid.
        var sf = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        String chestTarget = sf != null ? "§7Designates YOUR chest + your FACTION's" : "§7Designates YOUR chest";
        String singleTarget = sf != null ? "§7Your FACTION's" : "§7YOUR";
        Inventory i = inv("Stores", 27);
        i.setItem(10, item(Material.CHEST, "§eMaterial chest", "§7Look at a chest and click — building + worker output", chestTarget));
        i.setItem(12, item(Material.BREAD, "§eFood chest", "§7Look at a chest and click — daily food draw", chestTarget));
        i.setItem(14, item(Material.GRASS_BLOCK, "§eMark build plot here", "§7Town projects start at your position", singleTarget + " plot"));
        i.setItem(16, item(Material.LEVER, "§eToggle cancel mode", "§7stay = cancelled projects remain; dismantle = blocks removed", singleTarget + " stores"));
        i.setItem(18, item(Material.IRON_BARS, "§ePrison point here", "§7Captured prisoners are held at your position (stockade)", singleTarget + " point"));
        i.setItem(22, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (e.getView().getTitle() == null || !e.getView().getTitle().startsWith(T)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        ItemStack clicked = e.getCurrentItem();
        if (clicked == null || !clicked.hasItemMeta()) return;
        String title = e.getView().getTitle();
        String name = clicked.getItemMeta().getDisplayName();
        if (name.equals("§7Back")) { openHub(p); return; }
        // 1.5.27 (PD-1/PD-3): page navigation — the lore carries panel key + direction.
        String pg = loreVal(clicked, "§8pg:");
        if (pg != null) {
            int cut = pg.lastIndexOf(':');
            String key = pg.substring(0, cut);
            int delta = pg.endsWith(":next") ? 1 : -1;
            panelPages.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>())
                    .merge(key, delta, (a, b) -> Math.max(0, a + b));
            reopenPage(p, key);
            return;
        }
        if (title.endsWith("Hub")) {
            if (name.contains("My Workers")) openList(p, NpcKind.WORKER);
            else if (name.contains("Citizens")) openList(p, NpcKind.CITIZEN);
            else if (name.contains("Hire")) openHire(p);
            else if (name.contains("Payroll")) openPayroll(p);
            else if (name.contains("Gazette")) { gazettePage.put(p.getUniqueId(), 0); openGazette(p); }
            else if (name.contains("Standing")) openStanding(p);
            else if (name.contains("Town & Roads")) openTown(p);
            else if (name.contains("Stores")) openStores(p);
            else if (name.contains("Transport & Tolls")) openTransport(p);
            else if (name.contains("Prisoners")) openPrisoners(p);
            else if (name.contains("Family")) openFamily(p);
            else if (name.contains("Requests & Shadow")) openRequests(p);
            else if (name.contains("Health & Plague")) openHealth(p);
            else if (name.contains("Season")) p.sendMessage("§e" + manager.seasonLine());
            else if (name.startsWith("§eNPCs: ")) {
                String err = manager.toggleNpcs(p);
                var tf = factionOf(p);
                p.sendMessage(err == null ? "§a" + (tf == null ? "Toggled." : manager.toggleStateLine(NpcManager.factionKey(tf.id()))) : "§c" + err);
                openHub(p);
            }
            else if (name.contains("Designate building")) openDesignate(p);
            else if (name.contains("Faction Director")) openDirector(p);
            else if (name.contains("NPC Factions")) openFactions(p);
            else if (name.contains("Politics & Standing")) openPolitics(p);
            else if (name.contains("Ballots")) openBallots(p);
            else if (name.contains("Espionage")) openEspionage(p);
            else if (name.contains("Ideology")) openIdeology(p);
            else if (name.contains("Mercenary Board")) { manager.mercenary().openBoard(p); return; }
            else if (name.contains("Great Projects")) openProjects(p);
            else if (name.contains("Towns")) { if (townHub != null) townHub.openTowns(p); return; }
            else if (name.contains("Backup Market")) { if (backupHub != null) backupHub.openMarket(p); return; }
            else if (name.contains("Unions")) { if (unionHub != null) unionHub.openUnions(p); return; }
            else if (name.contains("Property & Investments")) { if (housingBoard != null) housingBoard.openBoard(p); return; }
            else if (name.contains("Company Staff")) openCompanyStaff(p);
            else if (name.contains("Server counts")) {
                p.sendMessage("ArgutusNpcs " + manager.plugin().getDescription().getVersion()
                        + " — records: " + manager.records().size()
                        + ", NPC companies: " + manager.town().npcCompanies.size()
                        + ", projects: " + manager.town().projects.size()
                        + ", roads: " + manager.town().roads.size()
                        + ", routes: " + manager.town().routes.size()
                        + ", ships: " + manager.town().ships.size()
                        + ", prisoners: " + manager.town().prisoners.size()
                        + ", day: " + manager.town().dayIndex + ", " + manager.seasonLine());
                return;
            }
            return;
        }
        if (title.endsWith("Great Projects")) {
            var f = factionOf(p);
            if (name.startsWith("§ePropose: ")) {
                String type = name.substring("§ePropose: ".length());
                if (e.isShiftClick()) {
                    // §67 (V-29): the advanced propose — partners + dedication via chat prompts.
                    // §67 addendum 5 (1.5.30, S-3): cancelling either prompt returns to
                    // the Projects panel; a completed propose lands back there too.
                    ChatPrompt.ask(p, "§ePartners for the " + type + " (comma-separated faction names, or 'none'):", partners ->
                            ChatPrompt.ask(p, "§eDedication for the " + type + " (or 'none'):", dedication -> {
                                String err = manager.proposeProject(p, type,
                                        "none".equalsIgnoreCase(partners.trim()) ? "" : partners.trim(),
                                        "none".equalsIgnoreCase(dedication.trim()) ? "" : dedication.trim());
                                p.sendMessage(err == null ? "§aDraft proposed — approve it here or via /npc project approve <id>." : "§c" + err);
                                openProjects(p);
                            }, () -> openProjects(p)), () -> openProjects(p));
                    return;
                }
                String err = manager.proposeProject(p, type, "", "");
                p.sendMessage(err == null ? "§aDraft proposed — approve it here or via /npc project approve <id>." : "§c" + err);
                openProjects(p); return;
            }
            String loreId = null;
            if (clicked.getItemMeta().getLore() != null) for (String l : clicked.getItemMeta().getLore()) if (l.startsWith("§8id:")) loreId = l.substring(5);
            if (loreId != null) {
                selectedProject.put(p.getUniqueId(), loreId);
                // §67 addendum 5 (L-3): a selection change clears any armed verb.
                var arm0 = projectArms.get(p.getUniqueId());
                if (arm0 != null) arm0.clear();
                openProjects(p); return;
            }
            String sel = selectedProject.get(p.getUniqueId());
            if (sel != null && f != null) {
                if (name.contains("Set supplier")) { openProjectCompanies(p, sel, "supplier"); return; }
                if (name.contains("Set contractor")) { openProjectCompanies(p, sel, "contractor"); return; }
                if (name.contains("Rededicate")) {
                    ChatPrompt.ask(p, "§eNew name for the project (the old name stays in the Annals, append-only):", newName -> {
                        String err = manager.rededicateProject(p, sel, newName.trim());
                        p.sendMessage(err == null ? "§aRededicated — the old name stays in the Annals (append-only)." : "§c" + err);
                        openProjects(p);
                    }, () -> openProjects(p));
                    return;
                }
                // §67 addendum 5 (1.5.30, GUI-flow L-3): Abandon and Demolish are
                // irreversible — the first click ARMS (ArmGate), the second on the
                // same project+verb executes. Any other action disarms.
                var arm = projectArms.computeIfAbsent(p.getUniqueId(), k -> new com.argutus.npcs.logic.ArmGate());
                if (name.contains("Abandon: ") || name.contains("Abandon ") && name.contains("CONFIRM")) {
                    if (!arm.click(sel + ":abandon")) {
                        var rec = manager.projects().projects.get(sel);
                        p.sendMessage("§eAbandon " + (rec == null ? "the project" : rec.type) + "? What stands, stands — click Abandon again to confirm.");
                        openProjects(p); return;
                    }
                    String err = manager.projectControl(p, sel, "abandon");
                    p.sendMessage(err == null ? "§aProject abandoned." : "§c" + err);
                    openProjects(p); return;
                }
                if (name.contains("Demolish: ") || name.contains("Demolish ") && name.contains("CONFIRM")) {
                    if (!arm.click(sel + ":demolish")) {
                        var rec = manager.projects().projects.get(sel);
                        p.sendMessage("§eDemolish " + (rec == null ? "the project" : rec.type) + "? Salvage returns per §30.8 — click Demolish again to confirm.");
                        openProjects(p); return;
                    }
                    String err = manager.projectControl(p, sel, "demolish");
                    p.sendMessage(err == null ? "§aProject demolished." : "§c" + err);
                    openProjects(p); return;
                }
                arm.clear();
                String err = null; String verb = "";
                if (name.contains("Approve: ")) { err = manager.approveProject(p, sel); verb = "approved"; }
                else if (name.contains("Pause/Resume: ")) {
                    var rec = manager.projects().projects.get(sel);
                    err = manager.projectControl(p, sel, rec != null && "PAUSED".equals(rec.state) ? "resume" : "pause"); verb = "toggled";
                }
                if (!verb.isBlank()) p.sendMessage(err == null ? "§aProject " + verb + "." : "§c" + err);
            }
            openProjects(p); return;
        }
        if (title.endsWith("Project Company")) {
            String co = loreVal(clicked, "§8co:");
            String sel = selectedProject.get(p.getUniqueId());
            String mode = projectCompanyMode.getOrDefault(p.getUniqueId(), "supplier");
            if (co != null && sel != null) {
                String err = manager.setProjectCompany(p, sel, mode, co);
                p.sendMessage(err == null ? "§aSet: " + mode + "." : "§c" + err);
                openProjects(p);
            }
            return;
        }
        if (title.endsWith("Politics")) {
            var pf = factionOf(p);
            String decideId = loreVal(clicked, "§8decide:");
            if (decideId != null) { openPoliticsDecide(p, decideId); return; }
            if (name.contains("Ambassadors")) { openAmbassadors(p); return; }
            if (name.contains("Support opposition")) { openPoliticsFactions(p, "support"); return; }
            if (name.contains("Civil-war stance")) { openPoliticsFactions(p, "stance"); return; }
            if (name.contains("Abdicate")) {
                String err = manager.abdicate(p);
                p.sendMessage(err == null ? "§aAbdicated — the Director resumes control; existing land is never stripped." : "§c" + err);
            } else if (name.contains("Propose WAR")) {
                String err = manager.officerPropose(p, "WAR", "officer proposal from the Politics panel");
                p.sendMessage(err == null ? "§aWar proposal recorded (officers propose; they cannot declare)." : "§c" + err);
            } else if (name.contains("Propose ALLIANCE")) {
                String err = manager.officerPropose(p, "ALLIANCE", "officer proposal from the Politics panel");
                p.sendMessage(err == null ? "§aAlliance proposal recorded — it feeds the Director's daily diplomacy." : "§c" + err);
            } else if (name.contains("Open Ballots")) { openBallots(p); return; }
            else if (name.contains("Open Ideology")) { openIdeology(p); return; }
            else return;
            openPolitics(p);
            return;
        }
        if (title.endsWith("Politics Decide")) {
            String id = decideSel.get(p.getUniqueId());
            if (id != null && (name.contains("APPROVE") || name.contains("DENY"))) {
                String err = manager.officerDecideRequest(p, id, name.contains("APPROVE"));
                p.sendMessage(err == null ? "§aDecided." : "§c" + err);
                decideSel.remove(p.getUniqueId());
            }
            openPolitics(p);
            return;
        }
        if (title.endsWith("Ambassadors")) {
            String amb = loreVal(clicked, "§8amb:");
            if (amb != null) { openAmbassadorTarget(p, amb); return; }
            String exp = loreVal(clicked, "§8expel:");
            if (exp != null) {
                String err = manager.expelAmbassador(p, exp);
                p.sendMessage(err == null ? "§aAmbassador expelled." : "§c" + err);
                openAmbassadors(p);
            }
            return;
        }
        if (title.endsWith("Ambassador Target")) {
            String tid = idFromLore(clicked);
            String citizen = ambCitizen.get(p.getUniqueId());
            if (tid != null && citizen != null && manager.factions().available()) {
                String targetName = null;
                for (var o : manager.factions().allFactions()) if (o.id().toString().equals(tid)) targetName = o.name();
                if (targetName != null) {
                    String err = manager.appointAmbassador(p, citizen, targetName);
                    p.sendMessage(err == null ? "§aAmbassador appointed." : "§c" + err);
                }
                openAmbassadors(p);
            }
            return;
        }
        if (title.endsWith("Support Opposition") || title.endsWith("Civil-War Stance")) {
            boolean support = title.endsWith("Support Opposition");
            if (name.contains("Amount:")) {
                // §67 addendum 3 (1.5.28, FA-7b): shift-click asks for the text
                // leg's free amount in chat (the V-28 house capture pattern);
                // the step ladder stays on a plain click.
                if (e.isShiftClick()) {
                    ChatPrompt.ask(p, "§eSupport amount (treasury, any value):", text -> {
                        try {
                            double amt = Double.parseDouble(text.trim());
                            if (amt <= 0) { p.sendMessage("§cAmount must be positive."); }
                            else { supportAmount.put(p.getUniqueId(), amt); p.sendMessage("§aSupport amount: " + (long) amt); }
                        } catch (NumberFormatException ex) { p.sendMessage("§cAmount must be a number."); }
                        openPoliticsFactions(p, "support");
                    }, () -> openPoliticsFactions(p, "support"));
                    return;
                }
                supportAmount.put(p.getUniqueId(),
                        com.argutus.npcs.logic.GuiSteps.nextSupportAmount(supportAmount.getOrDefault(p.getUniqueId(), 100.0)));
                openPoliticsFactions(p, "support");
                return;
            }
            if (name.contains("Stance:")) {
                politicsStance.put(p.getUniqueId(),
                        politicsStance.getOrDefault(p.getUniqueId(), "recognize").equals("recognize") ? "mediate" : "recognize");
                openPoliticsFactions(p, "stance");
                return;
            }
            String tid = idFromLore(clicked);
            if (tid != null && manager.factions().available()) {
                String targetName = null;
                for (var o : manager.factions().allFactions()) if (o.id().toString().equals(tid)) targetName = o.name();
                if (targetName != null) {
                    String err = support
                            ? manager.supportOpposition(p, targetName, supportAmount.getOrDefault(p.getUniqueId(), 100.0))
                            : manager.civilWarStance(p, targetName, politicsStance.getOrDefault(p.getUniqueId(), "recognize"));
                    p.sendMessage(err == null ? "§aDone." : "§c" + err);
                }
                openPoliticsFactions(p, support ? "support" : "stance");
            }
            return;
        }
        if (title.endsWith("Ballots")) {
            // Option buttons carry the ballot id in lore ("§8ballot:<id>"); the button name is the option.
            String bid = null;
            if (clicked.getItemMeta().getLore() != null) for (String l : clicked.getItemMeta().getLore()) if (l.startsWith("§8ballot:")) bid = l.substring(9);
            if (bid != null && name.startsWith("§eVote: ")) {
                String err = manager.castBallot(p, bid, name.substring("§eVote: ".length()));
                p.sendMessage(err == null ? "§aBallot cast — exactly one vote, no privilege. Changeable until close." : "§c" + err);
                openBallots(p);
            }
            return;
        }
        if (title.endsWith("Ideology")) {
            String tid = idFromLore(clicked);
            if (name.startsWith("§eTarget: ") && tid != null) {
                ideologyTarget.put(p.getUniqueId(), tid);
                openIdeology(p);
                return;
            }
            String targetName = null;
            String tid2 = ideologyTarget.get(p.getUniqueId());
            if (tid2 != null) {
                for (var o : manager.factions().allFactions()) if (o.id().toString().equals(tid2)) targetName = o.name();
            }
            if (name.contains("Campaign ideology:")) {
                ideologyGov.put(p.getUniqueId(), cycleGov(ideologyGov.getOrDefault(p.getUniqueId(), ""), true));
                openIdeology(p);
                return;
            }
            if (name.contains("Purge target:")) {
                ideologyPurge.put(p.getUniqueId(), cycleGov(ideologyPurge.getOrDefault(p.getUniqueId(), ""), true));
                openIdeology(p);
                return;
            }
            if (name.contains("Start campaign")) {
                if (targetName == null) { p.sendMessage("§cPick a target faction first (the map items above)."); return; }
                String err = manager.startCampaign(p, targetName, ideologyGov.getOrDefault(p.getUniqueId(), ""));
                p.sendMessage(err == null ? "§aCampaign running toward " + targetName + "." : "§c" + err);
            } else if (name.contains("Stop campaign")) {
                if (targetName == null) { p.sendMessage("§cPick a target faction first."); return; }
                String err = manager.stopCampaign(p, targetName);
                p.sendMessage(err == null ? "§aCampaign stopped." : "§c" + err);
            } else if (name.contains("Censorship")) {
                var ef = factionOf(p);
                var ee = ef == null ? null : manager.sympathyEntry(ef, !manager.phase9().isNpcFaction(ef.id().toString()));
                String err = manager.setDefense(p, "censorship", String.valueOf(ee == null || !ee.censorship));
                p.sendMessage(err == null ? "§aCensorship toggled." + (ef != null && ef.governmentId().equalsIgnoreCase("republic") ? " §eRepublic liberty cost: citizen strike risk rises while active — named, not hidden." : "") : "§c" + err);
            } else if (name.contains("Border controls")) {
                var ef = factionOf(p);
                var ee = ef == null ? null : manager.sympathyEntry(ef, !manager.phase9().isNpcFaction(ef.id().toString()));
                String err = manager.setDefense(p, "borders", String.valueOf(ee == null || !ee.borderControls));
                p.sendMessage(err == null ? "§aBorder controls toggled (vectors cut; trade pays the price)." : "§c" + err);
            } else if (name.contains("Counter-propaganda:")) {
                var ef = factionOf(p);
                var ee = ef == null ? null : manager.sympathyEntry(ef, !manager.phase9().isNpcFaction(ef.id().toString()));
                double next = com.argutus.npcs.logic.GuiSteps.nextCounterStep(ee == null ? 0 : ee.counterPropagandaPerDay);
                String err = manager.setDefense(p, "counter", String.valueOf(next));
                p.sendMessage(err == null ? "§aCounter-propaganda set to " + (long) next + "/day (treasury-funded drift war)." : "§c" + err);
            } else if (name.contains("Purge movement")) {
                var ef = factionOf(p);
                var ee = ef == null ? null : manager.sympathyEntry(ef, !manager.phase9().isNpcFaction(ef.id().toString()));
                String chal = ideologyPurge.getOrDefault(p.getUniqueId(), "");
                if (chal.isBlank()) chal = ee == null ? "" : com.argutus.npcs.logic.IdeologyPressure.leadingChallenger(ee.sympathy, ef == null ? "" : ef.governmentId());
                if (chal.isBlank()) { p.sendMessage("§cNo challenger movement to purge."); return; }
                String err = manager.setDefense(p, "purge", chal);
                p.sendMessage(err == null ? "§aPurge carried out against " + chal + " — sympathy falls, Dread rises, the roads out are busy." : "§c" + err);
            } else return;
            openIdeology(p);
            return;
        }
        if (title.endsWith("Espionage")) {
            if (clicked.getItemMeta().getLore() != null) for (String l : clicked.getItemMeta().getLore())
                if (l.startsWith("§8agent:")) { spyAgent.put(p.getUniqueId(), l.substring(8)); p.sendMessage("§aAgent selected: " + l.substring(8)); openEspionage(p); return; }
            String tid = idFromLore(clicked);
            if (name.startsWith("§eTarget: ") && tid != null) { spyTarget.put(p.getUniqueId(), tid); openEspionage(p); return; }
            String targetName = null;
            String tid2 = spyTarget.get(p.getUniqueId());
            if (tid2 != null && manager.factions().available())
                for (var o : manager.factions().allFactions()) if (o.id().toString().equals(tid2)) targetName = o.name();
            String agentName = spyAgent.get(p.getUniqueId());
            if (name.contains("Plant selected citizen")) {
                var sel = selectedNpc.get(p.getUniqueId());
                var rec = sel == null ? null : manager.recordById(sel.toString());
                if (rec == null) { p.sendMessage("§cSelect a citizen first (Citizens page → click the citizen)."); return; }
                if (targetName == null) { p.sendMessage("§cPick a target faction first (the map items above)."); return; }
                String err = manager.plantAgent(p, rec.name(), targetName);
                p.sendMessage(err == null ? "§aPlanted: " + rec.name() + " now lives in " + targetName + " under cover." : "§c" + err);
            } else if (name.contains("Recall selected agent")) {
                if (agentName == null) { p.sendMessage("§cSelect an agent first (the heads above)."); return; }
                String err = manager.recallAgent(p, agentName);
                p.sendMessage(err == null ? "§a" + agentName + " recalled home." : "§c" + err);
            } else if (name.contains("Cycle mission")) {
                if (agentName == null) { p.sendMessage("§cSelect an agent first (the heads above)."); return; }
                var f2 = factionOf(p);
                String cur = "OBSERVE";
                if (f2 != null) for (NpcRecord a : manager.agentsOf(f2.id())) if (a.name().equals(agentName)) cur = a.coverMission().isBlank() ? "OBSERVE" : a.coverMission();
                String[] cycle = {"OBSERVE", "STEAL_FUNDS", "STEAL_DOCUMENTS", "SABOTAGE", "BOOST"};
                int idx = java.util.Arrays.asList(cycle).indexOf(cur);
                String next = cycle[(idx + 1) % cycle.length];
                String err = manager.setAgentMission(p, agentName, next);
                p.sendMessage(err == null ? "§a" + agentName + "'s mission: " + next + " (resolves daily; exposure rolls apply)." : "§c" + err);
            } else if (name.contains("Pull report")) {
                if (targetName == null) { p.sendMessage("§cPick a target faction first."); return; }
                String err = manager.demandReport(p, targetName);
                p.sendMessage(err == null ? "§aReport compiled — read it here or with /npc spy reports." : "§c" + err);
            } else if (name.contains("Set sweep amount")) {
                // §67 addendum (1.5.26, V-28): the text leg's free amount (/npc spy sweep <n>) —
                // asked in chat (house capture pattern); the +25/+100 steps stay for convenience.
                ChatPrompt.ask(p, "§eSweep funding (treasury/day, 0 stops):", text -> {
                    try {
                        String err = manager.fundSweep(p, Double.parseDouble(text.trim()));
                        p.sendMessage(err == null ? "§aSweep funding set — sweeps resolve on the daily cycle against foreign agents resident here." : "§c" + err);
                    } catch (NumberFormatException ex) { p.sendMessage("§cAmount must be a number."); }
                    openEspionage(p);
                }, () -> openEspionage(p));
                return;
            } else if (name.contains("Fund sweeps +100")) {
                var f2 = factionOf(p);
                double cur = f2 == null ? 0 : manager.espionage().sweepFunding.getOrDefault(f2.id().toString(), 0.0);
                String err = manager.fundSweep(p, cur + 100);
                p.sendMessage(err == null ? "§aSweep funding: " + (long) (cur + 100) + "/day." : "§c" + err);
            } else if (name.contains("Fund sweeps")) {
                var f2 = factionOf(p);
                double cur = f2 == null ? 0 : manager.espionage().sweepFunding.getOrDefault(f2.id().toString(), 0.0);
                String err = manager.fundSweep(p, cur + 25);
                p.sendMessage(err == null ? "§aSweep funding: " + (long) (cur + 25) + "/day." : "§c" + err);
            } else if (name.contains("Stop sweeps")) {
                String err = manager.fundSweep(p, 0);
                p.sendMessage(err == null ? "§aSweeps stopped." : "§c" + err);
            } else return;
            openEspionage(p);
            return;
        }
        if (title.endsWith("Director")) {
            var f = factionOf(p);
            if (f == null) return;
            if (manager.phase9().isNpcFaction(f.id().toString())) return; // NPC factions: read-only panel
            boolean leader = f.leader() != null && f.leader().equals(p.getUniqueId());
            var de = manager.phase9().directorFor(f.id().toString());
            if (name.contains("Mandate:")) {
                if (!leader) { p.sendMessage("§cOnly the faction leader sets the mandate."); return; }
                var vals = com.argutus.npcs.logic.FactionDirectorMath.Mandate.values();
                var next = vals[(de.mandate.ordinal() + 1) % vals.length];
                var cap = com.argutus.npcs.logic.FactionDirectorMath.mandateCap(f.governmentId());
                if (next.ordinal() > cap.ordinal()) next = com.argutus.npcs.logic.FactionDirectorMath.Mandate.OFF;
                de.mandate = next;
                manager.save();
                p.sendMessage("§aDirector mandate: " + next);
            } else if (name.contains("Posture:")) {
                if (!leader) { p.sendMessage("§cOnly the faction leader sets the posture."); return; }
                var vals = com.argutus.npcs.logic.GrowthLoopMath.Posture.values();
                de.posture = vals[(de.posture.ordinal() + 1) % vals.length];
                manager.save();
                p.sendMessage("§aGrowth posture: " + de.posture);
            } else if (name.contains("Approve claim")) {
                if (!leader) { p.sendMessage("§cClaims are the leader's signature."); return; }
                String err = manager.approveQueuedClaim(p);
                p.sendMessage(err == null ? "§aClaim approved and bought." : "§c" + err);
            } else if (name.contains("Approve annexation")) {
                if (!leader) { p.sendMessage("§cAnnexation is the leader's signature."); return; }
                String err = manager.towns().approveAnnexProposal(p);
                p.sendMessage(err == null ? "§aAnnexation approved — the town is yours." : "§c" + err);
                openDirector(p);
            } else if (name.contains("Deny annexation")) {
                if (!leader) { p.sendMessage("§cOnly the leader denies annexations."); return; }
                String err = manager.towns().denyAnnexProposal(p);
                p.sendMessage(err == null ? "§aAnnex proposal denied and dropped." : "§c" + err);
                openDirector(p);
            } else if (name.contains("Undo last")) {
                if (!leader) { p.sendMessage("§cOnly the leader can undo Director actions."); return; }
                String err = manager.undoDirectorAction(p);
                p.sendMessage(err == null ? "§aUndone." : "§c" + err);
            } else if (name.contains("Auto-plot:")) {
                if (!leader) { p.sendMessage("§cOnly the faction leader sets the auto-plot opt-in."); return; }
                de.autoPlot = !de.autoPlot;
                manager.save();
                p.sendMessage("§aDirector auto-plot: " + (de.autoPlot ? "ON" : "OFF") + " (VICEROY only; off stops future auto-plots, in-progress builds finish)");
            } else if (name.contains("Auto-plan:")) {
                if (!leader) { p.sendMessage("§cOnly the faction leader sets the auto-plan opt-in."); return; }
                de.autoPlan = !de.autoPlan;
                manager.save();
                p.sendMessage("§aDirector auto-plan: " + (de.autoPlan ? "ON" : "OFF") + " (VICEROY only; off stops future auto-approvals, in-progress builds finish)");
            } else if (name.contains("Auto-chest:")) {
                if (!leader) { p.sendMessage("§cOnly the faction leader sets the auto-chest opt-in."); return; }
                de.autoChest = !de.autoChest;
                manager.save();
                p.sendMessage("§aDirector auto-chest: " + (de.autoChest ? "ON" : "OFF") + " (VICEROY only; off stops future auto-designations, designations already made stay)");
            } else if (name.contains("Terraform:")) {
                if (!leader) { p.sendMessage("§cOnly the faction leader sets the terraform switch."); return; }
                de.terraform = !de.terraform;
                manager.save();
                p.sendMessage("§aDirector terraform: " + (de.terraform ? "ON" : "OFF") + " (§35 site prep at project starts; off stops future site prep, projects already started finish as planned)");
            } else if (name.contains("Away-work:")) {
                if (!leader) { p.sendMessage("§cOnly the faction leader sets the away-work switch."); return; }
                de.awayWork = !de.awayWork;
                manager.save();
                p.sendMessage("§aDirector away-work: " + (de.awayWork ? "ON" : "OFF") + " (§37 self-running NPCs; off stops future daily simulation, live work is unaffected)");
            } else if (name.contains("Pop target:")) {
                if (!leader) { p.sendMessage("§cOnly the faction leader sets the population target."); return; }
                int step = e.isShiftClick() ? 10 : 1;
                if (e.isRightClick()) step = -step;
                de.populationTarget = Math.max(0, de.populationTarget + step);
                manager.save();
                p.sendMessage("§aPopulation target: " + de.populationTarget);
            } else if (name.contains("Daily budget cap:")) {
                if (!leader) { p.sendMessage("§cOnly the faction leader sets budget caps."); return; }
                double step = e.isShiftClick() ? 500 : 50;
                if (e.isRightClick()) step = -step;
                de.dailyBudgetCap = Math.max(0, de.dailyBudgetCap + step);
                manager.save();
                p.sendMessage("§aDaily budget cap: " + (long) de.dailyBudgetCap);
            } else if (name.contains("Per-action cap:")) {
                if (!leader) { p.sendMessage("§cOnly the faction leader sets budget caps."); return; }
                double step = e.isShiftClick() ? 250 : 25;
                if (e.isRightClick()) step = -step;
                de.actionCap = Math.max(0, de.actionCap + step);
                manager.save();
                p.sendMessage("§aPer-action cap: " + (long) de.actionCap);
            } else if (name.contains("Plan: add template")) {
                if (!leader) { p.sendMessage("§cOnly the faction leader approves the building plan."); return; }
                openDirectorPlan(p);
                return;
            } else if (name.contains("Plan: clear")) {
                if (!leader) { p.sendMessage("§cOnly the faction leader approves the building plan."); return; }
                de.approvedPlan.clear();
                manager.save();
                p.sendMessage("§aApproved plan cleared.");
            } else if (name.contains("Approve state company")) {
                if (!leader) { p.sendMessage("§cOnly the leader approves state companies."); return; }
                String done = manager.foundStateCompany(f, de.stateCompanyMax, de.stateCompanyBudgetCap, de.industryWhitelist, null);
                if (done == null) p.sendMessage("§cCould not found a state company (government gate, caps, budget, or no CEO available).");
                else {
                    com.argutus.npcs.store.NpcFactionStore.logActivity(de, manager.town().dayIndex, "FOUND_COMPANY", 0, "Panel-approved: " + done, "-", "-");
                    manager.save();
                    p.sendMessage("§aFounded: " + done);
                }
            } else return;
            openDirector(p);
            return;
        }
        if (title.endsWith("Director Plan")) {
            var f = factionOf(p);
            if (f == null) return;
            if (f.leader() == null || !f.leader().equals(p.getUniqueId())) { p.sendMessage("§cOnly the faction leader approves the building plan."); return; }
            String tpl = loreVal(clicked, "§8plan:");
            if (tpl != null) {
                var de = manager.phase9().directorFor(f.id().toString());
                if (de.approvedPlan.contains(tpl)) { de.approvedPlan.remove(tpl); p.sendMessage("§eRemoved " + tpl + " from the approved plan."); }
                else { de.approvedPlan.add(tpl); p.sendMessage("§aAdded " + tpl + " to the approved plan (VICEROY queues from this list)."); }
                manager.save();
                openDirectorPlan(p);
            }
            return;
        }
        if (title.endsWith("NPC Factions")) return;
        if (title.contains("Gazette")) {
            if (name.contains("Gazette next")) { gazettePage.merge(p.getUniqueId(), 1, Integer::sum); openGazette(p); }
            else if (name.contains("Gazette prev")) { gazettePage.merge(p.getUniqueId(), -1, (a, b) -> Math.max(0, a + b)); openGazette(p); }
            return;
        }
        if (title.endsWith("My Workers") || title.endsWith("Citizens") || title.endsWith("Company Staff")) {
            // §67 addendum 5 (1.5.30, GUI-flow L-2): resolve by the id stamped in
            // the row's lore — with duplicate names, the clicked record is the
            // opened record (Fire/release act on the detail's record, by id).
            // §86 (1.5.47): the Company Staff rows resolve the same way, into
            // the same detail panel.
            UUID rid = com.argutus.npcs.logic.ClickIdentity.parseId(
                    clicked.getItemMeta().getLore(), com.argutus.npcs.logic.ClickIdentity.NPC_PREFIX);
            if (rid != null) {
                NpcRecord r = manager.recordById(rid.toString());
                if (r != null) { openNpcDetail(p, r); return; }
            }
            for (NpcRecord r : visibleTo(p)) {
                if (name.equals("§e" + r.name())) { openNpcDetail(p, r); return; }
            }
            return;
        }
        if (title.contains("NPC ") && selectedNpc.containsKey(p.getUniqueId())) {
            NpcRecord r = null;
            for (NpcRecord rec : manager.records()) if (rec.id().equals(selectedNpc.get(p.getUniqueId()))) r = rec;
            if (r == null) return;
            // §67 addendum 7 (1.5.32): any detail action other than Fire itself
            // disarms a pending fire arm (the ArmGate discipline: an arm is a
            // decision about THIS click, not a standing state).
            if (!name.contains("Fire")) {
                var fg = fireArms.get(p.getUniqueId());
                if (fg != null) fg.clear();
            }
            if (name.contains("Assign bed")) {
                r.setBedRef(BuildEngine.locRef(p.getLocation()));
                p.sendMessage("§aBed assigned for " + r.name() + " at your position.");
            } else if (name.contains("work zone")) {
                r.setZoneRef(BuildEngine.locRef(p.getLocation()));
                p.sendMessage("§aWork zone set for " + r.name() + ".");
            } else if (name.contains("output chest")) {
                Block target = p.getTargetBlockExact(6);
                if (target != null && target.getState() instanceof org.bukkit.block.Chest) {
                    r.setChestRef(BuildEngine.locRef(target.getLocation()));
                    p.sendMessage("§aOutput chest set for " + r.name() + ".");
                } else { p.sendMessage("§cLook at a chest first."); return; }
            } else if (name.contains("Recall")) {
                r.setAnchorRef(BuildEngine.locRef(p.getLocation()));
                manager.despawn(r);
                manager.spawn(r);
                p.sendMessage("§a" + r.name() + " recalled.");
            } else if (name.contains("Release to the town")) {
                // §38 two-click confirm (the execute-arm discipline): first click checks the gates and arms.
                if (!r.id().toString().equals(releaseArm.get(p.getUniqueId()))) {
                    String err = manager.releaseCheck(p, r);
                    if (err != null) { p.sendMessage("§c" + err); return; }
                    releaseArm.put(p.getUniqueId(), r.id().toString());
                    p.sendMessage("§eRelease is PERMANENT — click Release to the town again to confirm.");
                } else {
                    releaseArm.remove(p.getUniqueId());
                    String err = manager.releaseToTown(p, r);
                    if (err != null) { p.sendMessage("§c" + err); return; }
                    p.sendMessage("§a" + r.name() + " released — now a citizen of the town.");
                    openHub(p);
                    return;
                }
            } else if (name.contains("Employ by")) {
                // §76 (1.5.38) two-click confirm, the release-arm discipline: first click checks the gates and arms.
                if (!r.id().toString().equals(employArm.get(p.getUniqueId()))) {
                    String err = manager.companyHireCheck(p, r);
                    if (err != null) { p.sendMessage("§c" + err); return; }
                    employArm.put(p.getUniqueId(), r.id().toString());
                    var co = manager.playerCompanyCeoOf(p);
                    p.sendMessage("§eEmploy " + r.name() + " by " + (co == null ? "your company" : co.name()) + "? Wages come out of the company treasury — click Employ again to confirm.");
                } else {
                    employArm.remove(p.getUniqueId());
                    String err = manager.companyHire(p, r);
                    if (err != null) { p.sendMessage("§c" + err); return; }
                    p.sendMessage("§a" + r.name() + " now works for your company.");
                }
            } else if (name.contains("Release from")) {
                // §76 (1.5.38) two-click confirm, same discipline: the employee returns to the CEO's faction.
                if (!r.id().toString().equals(companyReleaseArm.get(p.getUniqueId()))) {
                    String err = manager.companyFireCheck(p, r);
                    if (err != null) { p.sendMessage("§c" + err); return; }
                    companyReleaseArm.put(p.getUniqueId(), r.id().toString());
                    p.sendMessage("§eRelease " + r.name() + " from the company? They become a citizen of your faction — click Release again to confirm.");
                } else {
                    companyReleaseArm.remove(p.getUniqueId());
                    String err = manager.companyFire(p, r);
                    if (err != null) { p.sendMessage("§c" + err); return; }
                    p.sendMessage("§a" + r.name() + " released — now a citizen of your faction.");
                }
            } else if (name.contains("Auto-find wheat")) {
                String err = manager.bakerDirectCheck(p, r);
                if (err != null) { p.sendMessage("§c" + err); return; }
                r.setBakerAutoFind(!r.bakerAutoFind());
                p.sendMessage("§a" + r.name() + " — auto-find wheat now " + (r.bakerAutoFind() ? "ON (searches the town's storage)" : "OFF (his assigned chest only)") + ".");
            } else if (name.contains("Fire")) {
                // §67 addendum 7 (1.5.32, audit-fix NEW-A): Fire removes the
                // record outright — it was the one irreversible on this screen
                // with no arm. It now runs the same ArmGate two-click
                // discipline as Abandon/Demolish (addendum 5) and the release
                // arm beside it: first click arms (the re-render shows it),
                // second click on THIS record executes; the arm click falls
                // through to the save + detail re-render below, like release.
                var gate = fireArms.computeIfAbsent(p.getUniqueId(), k -> new com.argutus.npcs.logic.ArmGate());
                if (!gate.click(com.argutus.npcs.logic.ArmGate.key("fire", r.id().toString()))) {
                    p.sendMessage("§eDismiss " + r.name() + "? The record is removed and no hire fee comes back — click Fire / release again to confirm.");
                } else {
                    manager.fire(p, r);
                    p.sendMessage("§e" + r.name() + " dismissed.");
                    openHub(p);
                    return;
                }
            } else return;
            manager.save();
            openNpcDetail(p, r);
            return;
        }
        if (title.endsWith("Hire")) {
            if (name.startsWith("§eWorker: ")) {
                openHireConfirm(p, NpcKind.WORKER, NpcRole.valueOf(name.substring("§eWorker: ".length())));
            } else if (name.startsWith("§aCitizen: ")) {
                openHireConfirm(p, NpcKind.CITIZEN, NpcRole.valueOf(name.substring("§aCitizen: ".length())));
            }
            return;
        }
        if (title.endsWith("Confirm hire")) {
            if (name.contains("Confirm")) {
                String spec = pendingHire.remove(p.getUniqueId());
                if (spec != null) {
                    String[] parts = spec.split(":");
                    String err = manager.hire(p, NpcKind.valueOf(parts[0]), NpcRole.valueOf(parts[1]));
                    p.sendMessage(err == null ? "§aHired! Assign a bed, zone and chest from the roster." : "§c" + err);
                }
                openHub(p);
            } else if (name.contains("Cancel")) {
                pendingHire.remove(p.getUniqueId());
                openHire(p);
            }
            return;
        }
        if (title.endsWith("Town & Roads")) {
            if (name.startsWith("§eApprove NPC company: ")) {
                String industry = name.substring("§eApprove NPC company: ".length());
                boolean ok = manager.approveNpcCompany(p, industry);
                p.sendMessage(ok ? "§aNPC company founded." : "§cCould not found it (needs a resident citizen CEO candidate and treasury loan).");
                openTown(p);
            } else if (name.contains("Cancel project")) {
                var f = manager.factions().factionOf(p.getUniqueId());
                var active = f == null ? null : manager.build().activeProject(f.id());
                if (active != null) { manager.build().cancelProject(active); manager.save(); p.sendMessage("§eProject cancelled."); }
                openTown(p);
            } else if (name.contains("Memorials")) openMemorials(p);
            else if (name.contains("Departures")) openDepartures(p);
            return;
        }

        if (title.endsWith("Designate Building")) {
            if (name.startsWith("§eDesignate: ")) {
                String type = name.substring("§eDesignate: ".length()).trim();
                String err = manager.designateBuilding(p, type);
                p.sendMessage(err == null ? "§aDesignated! The building is in service — plaque credits you as builder." : "§c" + err);
                if (err == null) openHub(p); else openDesignate(p);
            }
            return;
        }
        if (title.endsWith("Transport & Tolls")) {
            var f = factionOf(p);
            if (name.contains("Mark point A")) { markA.put(p.getUniqueId(), p.getLocation()); p.sendMessage("§aPoint A marked."); openTransport(p); }
            else if (name.contains("Mark point B")) { markB.put(p.getUniqueId(), p.getLocation()); p.sendMessage("§aPoint B marked."); openTransport(p); }
            else if (name.contains("Build PORT")) {
                if (f == null) { p.sendMessage("§cPorts belong to factions."); return; }
                var store = manager.town().storeFor(NpcManager.factionKey(f.id()));
                manager.build().startProject(f, "PORT", p.getLocation(), store.getOrDefault("cancelMode", "stay"));
                p.sendMessage("§aPORT project queued — builders raise it from the material chest.");
                openTransport(p);
            } else if (name.startsWith("§eBuild: ") || name.contains("Build: Sea route")) {
                if (f == null) { p.sendMessage("§cRoads and routes belong to factions."); return; }
                Location a = markA.get(p.getUniqueId()), b = markB.get(p.getUniqueId());
                if (a == null || b == null) { p.sendMessage("§cMark A and B first."); return; }
                Object proj = null;
                if (name.contains("Road")) proj = manager.build().startRoad(f, a, b);
                else if (name.contains("Bridge")) proj = manager.build().startBridge(f, a, b, com.argutus.npcs.logic.TransportMath.BridgeTier.WOOD);
                else if (name.contains("Tunnel")) proj = manager.build().startTunnel(f, a, b, false);
                else if (name.contains("Subway")) proj = manager.build().startTunnel(f, a, b, true);
                else if (name.contains("Sea route")) {
                    if (manager.build().completedCount(f.id(), "PORT") < 1) { p.sendMessage("§cBuild a PORT first (button above)."); return; }
                    var route = manager.build().createSeaRoute(f, a, b);
                    p.sendMessage(route == null ? "§cCould not chart that route." : "§aSea route charted — commission a ship to open it.");
                    openTransport(p);
                    return;
                }
                p.sendMessage(proj == null ? "§cCould not start that project." : "§aProject started — builders will work from the material chest.");
                openTransport(p);
            } else if (name.startsWith("§eRequest: ")) {
                if (f == null) return;
                Location a = markA.get(p.getUniqueId()), b = markB.get(p.getUniqueId());
                var ownerB = b == null ? null : manager.factions().claimOwnerAt(b);
                if (ownerB == null || a == null) { p.sendMessage("§cMark B must be on another faction's claim."); return; }
                String type = name.contains("Commission") ? "COMMISSION" : name.contains("Extension") ? "EXTENSION" : "TRANSIT";
                double offer = name.contains("Commission") ? 100 : name.contains("Extension") ? 150 : 50;
                String err = manager.createInfraRequest(p, type, ownerB.id(), offer,
                        BuildEngine.locRef(a), BuildEngine.locRef(b), "ROAD");
                p.sendMessage(err == null ? "§aRequest sent to " + ownerB.name() + " (offer escrowed)." : "§c" + err);
                openTransport(p);
            } else if (name.contains("route —")) {
                String id = idFromLore(clicked);
                if (id != null) { selectedRoute.put(p.getUniqueId(), id); openTransport(p); }
            } else if (name.contains("Cycle toll")) {
                String id = selectedRoute.get(p.getUniqueId());
                for (var route : manager.town().routes) if (String.valueOf(route.get("id")).equals(id)) {
                    String err = manager.cycleToll(p, route);
                    p.sendMessage(err == null ? "§aToll updated." : "§c" + err);
                }
                openTransport(p);
            } else if (name.contains("Convert to Subway")) {
                String id = selectedRoute.get(p.getUniqueId());
                for (var route : manager.town().routes) if (String.valueOf(route.get("id")).equals(id)) {
                    String err = manager.convertRoute(p, route);
                    p.sendMessage(err == null ? "§aConversion started — the tunnel stays open while builders work." : "§c" + err);
                }
                openTransport(p);
            } else if (name.contains("Commission ship:")) {
                String id = selectedRoute.get(p.getUniqueId());
                int tier = name.contains("Sloop") ? 0 : name.contains("Schooner") ? 1 : 2;
                for (var route : manager.town().routes) if (String.valueOf(route.get("id")).equals(id)) {
                    // §67 addendum (1.5.26, NEW-3): ownership + NEEDS_SHIP judged in the
                    // manager at execution (the render gate alone no longer carries it).
                    String err = manager.commissionShip(p, route, tier);
                    p.sendMessage(err == null ? "§aShip laid down — builders consume the bill from the material chest." : "§c" + err);
                }
                openTransport(p);
            } else if (name.contains("Blockade this route") || name.contains("Lift blockade")) {
                String id = selectedRoute.get(p.getUniqueId());
                for (var route : manager.town().routes) if (String.valueOf(route.get("id")).equals(id)) {
                    String err = manager.blockadeRoute(p, route);
                    p.sendMessage(err == null ? "§aDone." : "§c" + err);
                }
                openTransport(p);
            }
            return;
        }
        if (title.endsWith("Prisoners")) {
            if (name.contains("War policy:")) { manager.setWarPolicy(p); p.sendMessage("§eWar policy: " + manager.warPolicyOf(p)); openPrisoners(p); return; }
            if (name.contains("Raise a JAIL")) {
                var f = factionOf(p);
                if (f == null) { p.sendMessage("§cJails belong to factions."); return; }
                var store = manager.town().storeFor(NpcManager.factionKey(f.id()));
                manager.build().startProject(f, "JAIL", p.getLocation(), store.getOrDefault("cancelMode", "stay"));
                p.sendMessage("§aJAIL project queued.");
                openPrisoners(p);
                return;
            }
            String id = idFromLore(clicked);
            if (id != null) {
                // Swap flow: if a swap is armed and this is a foreign prisoner, propose it.
                String armed = swapArm.get(p.getUniqueId());
                if (armed != null && !armed.equals(id)) {
                    NpcRecord mine = null, theirs = null;
                    for (NpcRecord r : manager.records()) {
                        if (r.id().toString().equals(armed)) mine = r;
                        if (r.id().toString().equals(id)) theirs = r;
                    }
                    if (mine != null && theirs != null) {
                        String err = manager.proposeSwap(p, mine, theirs);
                        p.sendMessage(err == null ? "§aSwap proposed." : "§c" + err);
                    }
                    swapArm.remove(p.getUniqueId());
                    openPrisoners(p);
                    return;
                }
                for (NpcRecord r : manager.records()) if (r.id().toString().equals(id)) { openPrisonerDetail(p, r); return; }
            }
            return;
        }
        if (title.endsWith("Prisoner Detail")) {
            NpcRecord r = null;
            for (NpcRecord rec : manager.records()) if (rec.id().equals(selectedNpc.get(p.getUniqueId()))) r = rec;
            if (r == null) { openPrisoners(p); return; }
            if (name.contains("Toggle work")) { String err = manager.togglePrisonerWork(p, r); p.sendMessage(err == null ? "§aWork assignment toggled." : "§c" + err); }
            else if (name.contains("Release (goodwill)")) { String err = manager.releasePrisonerBy(p, r); p.sendMessage(err == null ? "§aReleased." : "§c" + err); openPrisoners(p); return; }
            else if (name.contains("EXECUTE")) { String err = manager.executePrisoner(p, r); executeArm.remove(p.getUniqueId()); p.sendMessage(err == null ? "§cDone. The ledger remembers." : "§c" + err); openPrisoners(p); return; }
            else if (name.contains("Execute prisoner")) { executeArm.put(p.getUniqueId(), r.id().toString()); openPrisonerDetail(p, r); return; }
            else if (name.contains("Make thrall")) { String err = manager.makeThrall(p, r); p.sendMessage(err == null ? "§aThrall taken." : "§c" + err); }
            else if (name.contains("Propose swap")) { swapArm.put(p.getUniqueId(), r.id().toString()); p.sendMessage("§eNow click one of THEIR prisoners in the list."); openPrisoners(p); return; }
            else if (name.contains("Accept swap")) { String err = manager.acceptSwap(p, r); p.sendMessage(err == null ? "§aExchange completed." : "§c" + err); openPrisoners(p); return; }
            else if (name.contains("Pay ransom")) { String err = manager.payRansom(p, r); p.sendMessage(err == null ? "§aRansomed — they walk home." : "§c" + err); openPrisoners(p); return; }
            else return;
            openPrisonerDetail(p, r);
            return;
        }
        if (title.endsWith("Family")) {
            if (name.contains("Memorials")) openMemorials(p);
            else if (name.contains("Marry a citizen")) openMarry(p);
            else if (name.contains("Dynasty & Line")) {
                // §67 (V-20): the button renders now — clicking prints the full line, as /npc dynasty does.
                var line = manager.dynastyLineForPlayer(p);
                if (line.isEmpty()) p.sendMessage("§7Your house has no line members in your faction yet.");
                else {
                    p.sendMessage("§eYour house's order under your government's succession rules:");
                    int n = 1;
                    for (String id : line) {
                        var r = manager.recordById(id);
                        p.sendMessage("§7" + (n++) + ". §f" + (r == null ? id : r.name()) + (r != null && r.playerLineage() ? " §e(of your line)" : ""));
                    }
                }
            }
            else if (name.contains("Marriage transfers")) openTransfers(p);
            else if (name.contains("Designate heir")) openHeir(p);
            else if (name.contains("Courtship & Fosterage")) openCourtship(p);
            return;
        }
        if (title.endsWith("Designate Heir")) {
            String hn = loreVal(clicked, "§8heir:");
            if (hn != null) {
                String err = manager.designateHeir(p, hn);
                p.sendMessage(err == null ? "§aHeir designated." : "§c" + err);
                openFamily(p);
            }
            return;
        }
        if (title.endsWith("Marriage Transfers")) {
            String tn = loreVal(clicked, "§8transfer:");
            if (tn != null) {
                String err = manager.approveTransfer(p, tn);
                p.sendMessage(err == null ? "§aTransfer approved." : "§c" + err);
                openTransfers(p);
            }
            return;
        }
        if (title.endsWith("Courtship & Fosterage")) {
            String prop = loreVal(clicked, "§8propose:");
            if (prop != null) {
                String err = manager.proposePlayer(p, Bukkit.getPlayerExact(prop));
                p.sendMessage(err == null ? "§aProposal sent." : "§c" + err);
                openCourtship(p);
                return;
            }
            String fo = loreVal(clicked, "§8foster:");
            if (fo != null) { openFosterHosts(p, fo); return; }
            String fok = loreVal(clicked, "§8fosterok:");
            if (fok != null) {
                String err = manager.approveFoster(p, fok);
                p.sendMessage(err == null ? "§aFosterage accepted — the ward is your honored guest." : "§c" + err);
                openCourtship(p);
                return;
            }
            if (name.contains("Accept proposal")) {
                String err = manager.acceptProposal(p);
                p.sendMessage(err == null ? "§aMarried!" : "§c" + err);
            } else if (name.contains("Divorce")) {
                String err = manager.divorcePlayer(p);
                p.sendMessage(err == null ? "§aMarriage dissolved (the children's line is permanent)." : "§c" + err);
            } else if (name.contains("Claim shield")) {
                String err = manager.paintArmsShield(p);
                p.sendMessage(err == null ? "§aYour arms are on a shield." : "§c" + err);
            } else return;
            openCourtship(p);
            return;
        }
        if (title.endsWith("Foster Host")) {
            String host = loreVal(clicked, "§8host:");
            String child = fosterChildSel.get(p.getUniqueId());
            if (host != null && child != null) {
                String err = manager.fosterChild(p, child, host);
                p.sendMessage(err == null ? "§aFosterage offered." : "§c" + err);
                openFamily(p);
            }
            return;
        }
        if (title.endsWith("Marry")) {
            if (name.startsWith("§ePropose: ")) {
                // §67 addendum 5 (1.5.30, GUI-flow S-5): resolve by the id the row
                // already stamps in its lore — the name-substring path married the
                // first same-named citizen, whoever was clicked.
                UUID mid = com.argutus.npcs.logic.ClickIdentity.parseId(
                        clicked.getItemMeta().getLore(), com.argutus.npcs.logic.ClickIdentity.ID_PREFIX);
                String err = mid != null ? manager.marryById(p, mid)
                        : manager.marry(p, name.substring("§ePropose: ".length()).trim());
                p.sendMessage(err == null ? "§aMarried! Your spouse keeps their life and work; children may follow." : "§c" + err);
                if (err == null) openFamily(p); else openMarry(p);
            }
            return;
        }
        if (title.endsWith("Pilgrimage")) {
            String pid = loreVal(clicked, "§8pilgrim:");
            if (pid != null) {
                var r = manager.recordById(pid);
                if (r != null) {
                    // §67 addendum (1.5.26, V-22): the text leg's optional [site] —
                    // asked in chat (house capture pattern); 'none' files with no named site.
                    ChatPrompt.ask(p, "§eSite for " + r.name() + "'s pilgrimage (or 'none' for no named site):", site -> {
                        String err = manager.filePilgrimageRequest(r, "none".equalsIgnoreCase(site.trim()) ? "" : site.trim());
                        p.sendMessage(err == null ? "§aPilgrimage request filed for " + r.name() + " — officers grant or deny it on the board." : "§c" + err);
                        openRequests(p);
                    }, () -> openRequests(p));
                } else openRequests(p);
            }
            return;
        }
        if (title.endsWith("Requests & Shadow")) {
            if (name.contains("File pilgrimage")) { openPilgrimage(p); return; }
            if (name.contains("Approve request")) {
                String err = manager.resolveInfraRequest(p, selectedInfra.get(p.getUniqueId()), true);
                p.sendMessage(err == null ? "§aApproved." : "§c" + err);
                selectedInfra.remove(p.getUniqueId());
                openRequests(p);
                return;
            }
            if (name.contains("Deny request")) {
                String err = manager.resolveInfraRequest(p, selectedInfra.get(p.getUniqueId()), false);
                p.sendMessage(err == null ? "§aDenied — escrow refunded." : "§c" + err);
                selectedInfra.remove(p.getUniqueId());
                openRequests(p);
                return;
            }
            String id = idFromLore(clicked);
            if (id != null) {
                if (clicked.getType() == Material.MAP) { selectedInfra.put(p.getUniqueId(), id); openRequests(p); return; }
                boolean shadow = clicked.getType() == Material.COAL;
                String err = manager.claimRequest(p, id, shadow);
                p.sendMessage(err == null ? "§aDelivered — reward paid." : "§e" + err);
                openRequests(p);
            }
            return;
        }
        if (title.endsWith("Health & Plague")) {
            var f = factionOf(p);
            String key = f != null ? NpcManager.factionKey(f.id()) : NpcManager.playerKey(p.getUniqueId());
            Map<String, Object> st = manager.town().plague.get(key);
            if (st != null && name.contains("Quarantine:")) {
                st.put("quarantine", !Boolean.TRUE.equals(st.get("quarantine")));
                manager.save();
                openHealth(p);
            } else if (st != null && name.contains("Care priority:")) {
                st.put("care", !Boolean.TRUE.equals(st.get("care")));
                manager.save();
                openHealth(p);
            }
            return;
        }
        if (title.endsWith("Stores")) {
            // §87 (1.5.49, audit B2): same law as /npc store — chest designations write the
            // designator's own PLAYER store AND his FACTION store (the old write resolved
            // faction-if-in-faction only, starving his personal workers); plot/prison/
            // cancelMode keep the single-store resolution their readers use.
            var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
            String playerKey = NpcManager.playerKey(p.getUniqueId());
            String factionKey = f != null ? NpcManager.factionKey(f.id()) : null;
            var store = manager.town().storeFor(com.argutus.npcs.logic.StoreDesignation.singleTarget(playerKey, factionKey));
            if (name.contains("Material chest") || name.contains("Food chest")) {
                Block target = p.getTargetBlockExact(6);
                if (target != null && target.getState() instanceof org.bukkit.block.Chest) {
                    String field = name.contains("Material") ? "material" : "food";
                    String ref = BuildEngine.locRef(target.getLocation());
                    for (String k : com.argutus.npcs.logic.StoreDesignation.chestTargets(playerKey, factionKey))
                        manager.town().storeFor(k).put(field, ref);
                    p.sendMessage("§aDesignated as " + com.argutus.npcs.logic.StoreDesignation.chestName(field, factionKey != null) + ".");
                } else p.sendMessage("§cLook at a chest first.");
            } else if (name.contains("Mark build plot")) {
                store.put("plot", BuildEngine.locRef(p.getLocation()));
                p.sendMessage("§aBuild plot marked here (" + com.argutus.npcs.logic.StoreDesignation.possessive(factionKey != null) + "). Projects auto-start when tier + materials allow.");
                if (f != null) { var cits = manager.citizensOf(f.id()); manager.build().checkAutoStart(f, manager.tierOf(f.id()), manager.industriesOfFaction(f.id()), cits.size(), manager.housedOf(cits)); }
            } else if (name.contains("Prison point")) {
                store.put("prison", BuildEngine.locRef(p.getLocation()));
                p.sendMessage("§aPrison point set (" + com.argutus.npcs.logic.StoreDesignation.possessive(factionKey != null) + ") — captives will be held here.");
            } else if (name.contains("Toggle cancel mode")) {
                String cur = store.getOrDefault("cancelMode", "stay");
                store.put("cancelMode", cur.equals("stay") ? "dismantle" : "stay");
                p.sendMessage("§eCancel mode (" + com.argutus.npcs.logic.StoreDesignation.possessive(factionKey != null) + " stores): " + store.get("cancelMode"));
            } else return;
            manager.save();
            openStores(p);
            return;
        }
    }

    // ------------------------------------------------------------ v1.1 panels

    private final Map<UUID, Location> markA = new HashMap<>();
    private final Map<UUID, Location> markB = new HashMap<>();
    private final Map<UUID, String> selectedRoute = new HashMap<>();
    private final Map<UUID, String> swapArm = new HashMap<>();
    private final Map<UUID, String> executeArm = new HashMap<>();
    private final Map<UUID, String> selectedInfra = new HashMap<>();

    /** Director panel (Phase 9, SS25.7/SS25.12): mandate, posture, briefing, log, claim queue — full parity with /npc director. */
    public void openDirector(Player p) {
        var f = factionOf(p);
        Inventory i = inv("Director", 54);
        if (f == null) {
            i.setItem(4, item(Material.BARRIER, "§cNo faction", "§7Directors serve factions."));
            i.setItem(49, item(Material.ARROW, "§7Back"));
            p.openInventory(i);
            return;
        }
        var lines = manager.directorPanelLines(f);
        // 1.5.27 (PD-3): briefing lines page (27/page — slots 27/28 carry the arrows, buttons start at 36).
        int dpage = paginate(i, p, "director-lines", lines.size(), 27, 27, 28);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(dpage, 27); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(dpage, 27, lines.size()); idx++) {
            String line = lines.get(idx);
            i.setItem(slot++, item(Material.PAPER, "§f" + (line.length() > 48 ? line.substring(0, 48) : line), "§7" + line));
        }
        boolean npc = manager.phase9().isNpcFaction(f.id().toString());
        if (!npc) {
            var e = manager.phase9().directorFor(f.id().toString());
            i.setItem(45, item(Material.LECTERN, "§eMandate: " + e.mandate, "§7Leader only — click to cycle OFF → ADVISOR → STEWARD → VICEROY"));
            i.setItem(46, item(Material.COMPASS, "§ePosture: " + e.posture, "§7Leader only — click to cycle MAINTAIN → GROW → CONSOLIDATE"));
            i.setItem(47, item(Material.MAP, "§eApprove claim (" + e.claimQueue.size() + " queued)", "§7Leader only — the ONLY way a queued claim is bought"));
            i.setItem(48, item(Material.BARRIER, "§eUndo last Director action", "§7Leader only — cancels an open contract (escrow refunded), a queued claim, or an active queued project"));
            i.setItem(50, item(Material.EMERALD, "§eApprove state company", "§7Leader one-click approval of the advisor proposal (SS25.8)"));
            i.setItem(51, item(Material.GRASS_BLOCK, "§eAuto-plot: " + (e.autoPlot ? "ON" : "OFF"), "§7Leader opt-in (§25.7 amendment) — VICEROY only: the Director picks a plot inside ALREADY-OWNED claims passing the planner checks. NEVER claims land, NEVER touches player blocks. Click to toggle"));
            i.setItem(52, item(Material.WRITABLE_BOOK, "§eAuto-plan: " + (e.autoPlan ? "ON" : "OFF"), "§7Leader opt-in (§25.7 amendment) — VICEROY only: auto-approves STOCK government templates in queue order. Custom blueprints still need leader approval. Click to toggle"));
            i.setItem(53, item(Material.CHEST, "§eAuto-chest: " + (e.autoChest ? "ON" : "OFF"), "§7Leader opt-in (§25.7 amendment extension) — VICEROY only: designates an EXISTING chest inside ALREADY-OWNED claims as a missing food/material store. NEVER places a chest, NEVER overrides a designation. Click to toggle"));
            i.setItem(41, item(Material.IRON_SWORD, "§eApprove annexation (" + e.annexQueue.size() + " proposed)", "§7Leader only — approves the head Director annex proposal (§49); EVERY gate is re-checked before the town changes hands. A proposal never executes on its own"));
            i.setItem(42, item(Material.SHIELD, "§eDeny annexation", "§7Leader only — drops the head Director annex proposal (§49)"));
            i.setItem(44, item(Material.IRON_SHOVEL, "§eTerraform: " + (e.terraform ? "ON" : "OFF"), "§7Leader switch (§35) — default ON: at project starts, builders fell trees and level terrain SLIGHTLY (config cap) inside ALREADY-OWNED claims only. Player builds are protected three ways (placed-block registry + seed-diff + tree rule) and are NEVER touched. Click to toggle"));
            i.setItem(43, item(Material.CLOCK, "§eAway-work: " + (e.awayWork ? "ON" : "OFF"), "§7Leader switch (§37) — default ON: at the daily cycle, NPCs nobody watched work today are SIMULATED — production roles yield into their output chest, builders advance faction projects under a daily block budget. Live work always wins: nobody works twice. Click to toggle"));
            // §67 (1.5.25, V-24): target / budget caps / approved plan — the text
            // director's remaining knobs, as step buttons (ladders on the buttons).
            i.setItem(36, item(Material.PLAYER_HEAD, "§ePop target: " + e.populationTarget, "§7Leader only — left-click +1, right-click −1, shift ×10"));
            i.setItem(37, item(Material.GOLD_INGOT, "§eDaily budget cap: " + (long) e.dailyBudgetCap, "§7Leader only — clicks step ±50 (shift ±500); the Director NEVER overspends it", "§7Exact values: /npc director budget <daily> [action]"));
            i.setItem(38, item(Material.GOLD_NUGGET, "§ePer-action cap: " + (long) e.actionCap, "§7Leader only — clicks step ±25 (shift ±250)", "§7Exact values: /npc director budget <daily> [action]"));
            i.setItem(39, item(Material.BRICKS, "§ePlan: add template…", "§7The leader-approved build list the VICEROY queues from — " + e.approvedPlan.size() + " template(s) on it"));
            i.setItem(40, item(Material.BARRIER, "§ePlan: clear", "§7Leader only — empty the approved plan"));
        }
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /** §67 (V-24): the approved-plan picker — click a template to add/remove it from the VICEROY's list. */
    private void openDirectorPlan(Player p) {
        var f = factionOf(p);
        if (f == null) return;
        var e = manager.phase9().directorFor(f.id().toString());
        Inventory i = inv("Director Plan", 54);
        int slot = 0;
        // 1.5.27 (PD-5): the canonical set lives in GuiSteps — the /npc director plan add completion offers the same list.
        for (String t : com.argutus.npcs.logic.GuiSteps.PLAN_TEMPLATES) {
            boolean on = e.approvedPlan.contains(t);
            i.setItem(slot++, item(on ? Material.EMERALD : Material.PAPER, "§e" + t,
                    on ? "§aOn the approved plan — click to remove" : "§7Click to add to the approved plan",
                    "§8plan:" + t));
        }
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /** NPC-faction overview (Phase 9): seeded factions, stage, population — parity with /npc factions. */
    public void openFactions(Player p) {
        Inventory i = inv("NPC Factions", 54);
        var lines = manager.npcFactionOverviewLines();
        // 1.5.27 (PD-3): the overview pages — /npc factions prints them all.
        int page = paginate(i, p, "factions", lines.size(), 45, 45, 46);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(page, 45); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(page, 45, lines.size()); idx++) {
            String line = lines.get(idx);
            i.setItem(slot++, item(Material.MAP, "§e" + (line.length() > 48 ? line.substring(0, 48) : line), "§7" + line));
        }
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private final Map<UUID, String> ideologyTarget = new HashMap<>();
    private final Map<UUID, String> ideologyGov = new HashMap<>(); // §67: "" = own government
    private final Map<UUID, String> ideologyPurge = new HashMap<>(); // §67: "" = leading challenger
    private static final List<String> GOVS = List.of("republic", "collective", "technocracy", "feudal", "theocracy",
            "junta", "fascist", "monarchy", "warband", "anarchist", "oligarchy");

    private static String cycleGov(String cur, boolean allowBlank) {
        List<String> all = new ArrayList<>();
        if (allowBlank) all.add("");
        all.addAll(GOVS);
        int idx = all.indexOf(cur == null ? "" : cur);
        return all.get((idx + 1) % all.size());
    }

    /** Politics page (Phase 9 wave 2): standing (full math) + politics lines + officer/leader actions — parity with /npc standing + /npc politics. */
    public void openPolitics(Player p) {
        Inventory i = inv("Politics", 54);
        List<String> lines = new ArrayList<>();
        var f = factionOf(p);
        if (f != null && manager.phase9().isNpcFaction(f.id().toString())) lines.addAll(manager.standingLines(p));
        lines.addAll(manager.politicsLines(p));
        // 1.5.27 (PD-3): the lines page (27/page; arrows at 27/28, decide queue below at 36–44).
        int ppage = paginate(i, p, "politics-lines", lines.size(), 27, 27, 28);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(ppage, 27); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(ppage, 27, lines.size()); idx++) {
            String line = lines.get(idx);
            i.setItem(slot++, item(Material.PAPER, "§f" + (line.length() > 48 ? line.substring(0, 48) : line), "§7" + line));
        }
        i.setItem(45, item(Material.BARRIER, "§eAbdicate (graduated leader)", "§7Formal abdication: Director resumes control,", "§7existing land is never stripped (§25.5)"));
        i.setItem(46, item(Material.IRON_SWORD, "§ePropose WAR (officers)", "§7Officers PROPOSE wars — they cannot declare (§25.3)"));
        i.setItem(47, item(Material.EMERALD, "§ePropose ALLIANCE (officers)", "§7Feeds the Director's daily diplomacy (§25.9)"));
        i.setItem(48, item(Material.PAPER, "§eOpen Ballots", "§7Your faction's open votes (§25.10)"));
        i.setItem(50, item(Material.COMPASS, "§eOpen Ideology", "§7Sympathy, movements, campaigns, defenses (§26)"));
        // §67 (1.5.25): the text-only politics actions get their GUI doors.
        i.setItem(51, item(Material.NAME_TAG, "§eAmbassadors…", "§7Appoint your citizens abroad; expel foreign ambassadors at your court (V-15)"));
        i.setItem(52, item(Material.GOLD_INGOT, "§eSupport opposition…", "§7Fund an NPC faction's opposition — pick the faction and the amount (V-26)"));
        i.setItem(53, item(Material.SHIELD, "§eCivil-war stance…", "§7Recognize or mediate in an NPC faction's civil war (V-26)"));
        // §67 (V-25): this NPC faction's decidable citizen requests (officer power, §25.3).
        if (f != null && manager.phase9().isNpcFaction(f.id().toString())) {
            List<Map<String, Object>> decidable = new ArrayList<>();
            for (Map<String, Object> q : manager.town().citizenRequests)
                if (NpcManager.factionKey(f.id()).equals(String.valueOf(q.get("ownerKey")))) decidable.add(q);
            int ds = 36;
            for (Map<String, Object> q : decidable) {
                if (ds >= 45) break;
                i.setItem(ds++, item(Material.WRITABLE_BOOK, "§eDecide: " + q.get("name"),
                        "§7" + q.get("kind") + " — " + q.get("item") + " x" + q.get("qty")
                                + " · reward " + (long) ((Number) q.getOrDefault("reward", 0.0)).doubleValue(),
                        "§aClick to approve or deny (officers, §25.3)",
                        "§8decide:" + q.get("id")));
            }
            // 1.5.27 (PD-3): the decide strip holds 9 — beyond that, point at the full
            // text leg instead of truncating silently (the Town Needs precedent).
            if (decidable.size() > 9)
                i.setItem(35, item(Material.PAPER, "§e+ " + (decidable.size() - 9) + " more requests to decide",
                        "§7The strip above shows the first 9 — every request is decidable by text:",
                        "§7/npc politics decide <request-id> approve|deny",
                        "§7(request ids ride the /npc requests list)"));
        }
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private final Map<UUID, String> decideSel = new HashMap<>();
    private final Map<UUID, String> ambCitizen = new HashMap<>();
    private final Map<UUID, String> politicsStance = new HashMap<>();
    private final Map<UUID, Double> supportAmount = new HashMap<>();

    private String factionNameById(String id) {
        if (id == null || id.isBlank() || !manager.factions().available()) return "?";
        try {
            var o = manager.factions().byId(UUID.fromString(id));
            return o != null ? o.name() : "?";
        } catch (IllegalArgumentException e) { return "?"; }
    }

    /** §67 (V-25): the decide detail — approve/deny one citizen request of your NPC faction. */
    private void openPoliticsDecide(Player p, String requestId) {
        decideSel.put(p.getUniqueId(), requestId);
        Map<String, Object> q = null;
        for (Map<String, Object> e : manager.town().citizenRequests) if (requestId.equals(String.valueOf(e.get("id")))) q = e;
        if (q == null) { openPolitics(p); return; }
        Inventory i = inv("Politics Decide", 27);
        i.setItem(4, item(Material.WRITABLE_BOOK, "§e" + q.get("name") + " — " + q.get("kind"),
                "§7Wants " + q.get("item") + " x" + q.get("qty"),
                "§7Reward " + (long) ((Number) q.getOrDefault("reward", 0.0)).doubleValue() + " (escrowed from their purse)",
                "§7Denying refunds the reward to the citizen"));
        // 1.5.31 (GUI-flow re-audit S-12 residual): APPROVE conforms to the
        // confirm standard — EMERALD_BLOCK at 11, BARRIER at 15.
        i.setItem(11, item(Material.EMERALD_BLOCK, "§aAPPROVE", "§7Grant it — pilgrimages ride the Faith send seam"));
        i.setItem(15, item(Material.BARRIER, "§cDENY", "§7Refuse it — the escrow refunds"));
        i.setItem(22, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /** §67 (V-15): ambassadors — appoint your citizens abroad, expel foreign ambassadors at your court. */
    private void openAmbassadors(Player p) {
        Inventory i = inv("Ambassadors", 54);
        var f = factionOf(p);
        if (f == null) {
            i.setItem(22, item(Material.PAPER, "§7Ambassadors serve factions"));
            i.setItem(49, item(Material.ARROW, "§7Back"));
            p.openInventory(i);
            return;
        }
        // 1.5.27 (PD-3): both strips page — appoint region 0–17, expel region 27–35.
        List<NpcRecord> appointable = new ArrayList<>();
        for (NpcRecord r : manager.records()) {
            if (r.ownerType() != OwnerType.FACTION || !f.id().toString().equals(r.ownerId())) continue;
            if (r.state() == com.argutus.npcs.model.NpcState.DEAD || r.state() == com.argutus.npcs.model.NpcState.QUIT) continue;
            appointable.add(r);
        }
        int apage = paginate(i, p, "ambassadors-appoint", appointable.size(), 18, 18, 19);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(apage, 18); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(apage, 18, appointable.size()); idx++) {
            NpcRecord r = appointable.get(idx);
            String post = r.ambassadorTo().isBlank() ? "at home" : "ambassador to " + factionNameById(r.ambassadorTo());
            i.setItem(slot++, item(Material.PLAYER_HEAD, "§eAppoint: " + r.name(),
                    "§7" + r.role() + " · now " + post, "§aClick to pick the posting", "§8amb:" + r.name()));
        }
        List<NpcRecord> atCourt = new ArrayList<>();
        for (NpcRecord r : manager.records()) if (f.id().toString().equals(r.ambassadorTo())) atCourt.add(r);
        int epage = paginate(i, p, "ambassadors-expel", atCourt.size(), 9, 36, 37);
        int es = 27;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(epage, 9); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(epage, 9, atCourt.size()); idx++) {
            NpcRecord r = atCourt.get(idx);
            i.setItem(es++, item(Material.BARRIER, "§eExpel: " + r.name(),
                    "§7Ambassador of " + factionNameById(r.ownerId()) + " at your court", "§8expel:" + r.name()));
        }
        if (appointable.isEmpty() && atCourt.isEmpty()) i.setItem(22, item(Material.PAPER, "§7No citizens to post, no ambassadors at your court"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private void openAmbassadorTarget(Player p, String citizenName) {
        ambCitizen.put(p.getUniqueId(), citizenName);
        Inventory i = inv("Ambassador Target", 54);
        var f = factionOf(p);
        // 1.5.27 (PD-3): the target picker pages.
        List<com.argutus.npcs.hook.FactionsHook.FactionInfo> targets = new ArrayList<>();
        if (manager.factions().available())
            for (var o : manager.factions().allFactions()) if (f == null || !o.id().equals(f.id())) targets.add(o);
        int page = paginate(i, p, "ambassador-target", targets.size(), 45, 45, 46);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(page, 45); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(page, 45, targets.size()); idx++) {
            var o = targets.get(idx);
            i.setItem(slot++, item(Material.MAP, "§ePost to: " + o.name(), "§7" + o.governmentId(), "§8id:" + o.id()));
        }
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /** §67 (V-26): the faction picker behind Support opposition and Civil-war stance. */
    private void openPoliticsFactions(Player p, String mode) {
        Inventory i = inv(mode.equals("support") ? "Support Opposition" : "Civil-War Stance", 54);
        // 1.5.27 (PD-3): the picker pages (region 0–35; arrows at 36/37).
        List<com.argutus.npcs.hook.FactionsHook.FactionInfo> npcs = new ArrayList<>();
        if (manager.factions().available())
            for (var o : manager.factions().allFactions()) if (manager.phase9().isNpcFaction(o.id().toString())) npcs.add(o);
        int page = paginate(i, p, mode.equals("support") ? "polfac-support" : "polfac-stance", npcs.size(), 36, 36, 37);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(page, 36); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(page, 36, npcs.size()); idx++) {
            var o = npcs.get(idx);
            i.setItem(slot++, item(Material.MAP, "§e" + o.name(),
                    "§7" + o.governmentId() + (mode.equals("support") ? " — click to fund its opposition" : " — click to take the stance"),
                    "§8id:" + o.id()));
        }
        if (npcs.isEmpty()) i.setItem(22, item(Material.PAPER, "§7No NPC factions"));
        if (mode.equals("support")) {
            double amt = supportAmount.getOrDefault(p.getUniqueId(), 100.0);
            i.setItem(45, item(Material.GOLD_INGOT, "§eAmount: " + (long) amt, "§7Click to step the amount (treasury, deniable)", "§7Shift-click: type an exact amount (or /npc politics support <faction> <amount>)"));
        } else {
            String stance = politicsStance.getOrDefault(p.getUniqueId(), "recognize");
            i.setItem(45, item(Material.SHIELD, "§eStance: " + stance.toUpperCase(), "§7Click to switch recognize / mediate"));
        }
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /** Ballots page (§25.10): every open ballot with one button per option — parity with /npc vote. */
    public void openBallots(Player p) {
        Inventory i = inv("Ballots", 54);
        var f = factionOf(p);
        int slot = 0;
        if (f == null || !manager.phase9().isNpcFaction(f.id().toString())) {
            i.setItem(4, item(Material.BARRIER, "§cNo NPC-faction ballots", "§7Ballots belong to members of NPC factions (§25.10)."));
        } else {
            // 1.5.27 (PD-3): lines and vote buttons both page — /npc vote is uncapped.
            var blines = manager.ballotLines(p);
            int lpage = paginate(i, p, "ballots-lines", blines.size(), 18, 18, 19);
            for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(lpage, 18); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(lpage, 18, blines.size()); idx++) {
                String line = blines.get(idx);
                i.setItem(slot++, item(Material.PAPER, "§f" + (line.length() > 48 ? line.substring(0, 48) : line), "§7" + line));
            }
            List<ItemStack> votes = new ArrayList<>();
            for (var b : manager.phase9().openBallots(f.id().toString())) {
                for (String opt : b.options) {
                    votes.add(item(Material.PAPER, "§eVote: " + opt,
                            "§7" + b.kind + ": " + (b.question.length() > 40 ? b.question.substring(0, 40) : b.question),
                            "§7Your current ballot: " + b.playerBallots.getOrDefault(p.getUniqueId().toString(), "(abstaining)"),
                            "§8ballot:" + b.id));
                }
            }
            int vpage = paginate(i, p, "ballots-votes", votes.size(), 18, 45, 46);
            slot = 27;
            for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(vpage, 18); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(vpage, 18, votes.size()); idx++)
                i.setItem(slot++, votes.get(idx));
        }
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /** Ideology page (§26): own sympathy exact / foreign public-only, target picker, campaign + defense buttons — parity with /npc ideology. */
    public void openIdeology(Player p) {
        Inventory i = inv("Ideology", 54);
        String tid = ideologyTarget.get(p.getUniqueId());
        String targetName = null;
        if (tid != null && manager.factions().available())
            for (var o : manager.factions().allFactions()) if (o.id().toString().equals(tid)) targetName = o.name();
        List<String> lines = manager.ideologyLines(p, targetName);
        // 1.5.27 (PD-3): lines and the target picker both page.
        int lpage = paginate(i, p, "ideology-lines", lines.size(), 18, 18, 19);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(lpage, 18); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(lpage, 18, lines.size()); idx++) {
            String line = lines.get(idx);
            i.setItem(slot++, item(Material.PAPER, "§f" + (line.length() > 48 ? line.substring(0, 48) : line), "§7" + line));
        }
        List<com.argutus.npcs.hook.FactionsHook.FactionInfo> targets = new ArrayList<>();
        if (manager.factions().available()) targets.addAll(manager.factions().allFactions());
        int tpage = paginate(i, p, "ideology-targets", targets.size(), 9, 36, 37);
        slot = 27;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(tpage, 9); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(tpage, 9, targets.size()); idx++) {
            var o = targets.get(idx);
            ItemStack it = item(Material.MAP, "§eTarget: " + o.name(),
                    "§7" + o.governmentId() + " — click to target campaigns / view",
                    "§8id:" + o.id());
            i.setItem(slot++, it);
        }
        i.setItem(45, item(Material.WRITTEN_BOOK, "§eStart campaign", "§7Toward the targeted faction, pushing the campaign ideology below;", "§7needs a channel; cost scales with target population + distance"));
        i.setItem(46, item(Material.BARRIER, "§eStop campaign", "§7Ends your campaign toward the targeted faction"));
        {
            // §67 (1.5.25, V-27): the counter is an absolute step-set now (the text
            // door sets any amount; the ladder is printed on the button).
            var ef = factionOf(p);
            var ee = ef == null ? null : manager.sympathyEntry(ef, !manager.phase9().isNpcFaction(ef.id().toString()));
            double counter = ee == null ? 0 : ee.counterPropagandaPerDay;
            i.setItem(47, item(Material.SHIELD, "§eCounter-propaganda: " + (long) counter + "/day",
                    "§7Treasury-funded drift war against incoming pressure",
                    "§7Click: next step 0 → 10 → 25 → 50 → 100 → 250 → 0 (free amounts: /npc ideology defense counter <n>)"));
        }
        i.setItem(48, item(Material.IRON_BARS, "§eBorder controls (toggle)", "§7Cuts people vectors — and costs trade"));
        i.setItem(50, item(Material.TNT, "§ePurge movement", "§7A Dread action: sympathy drops fast; grievance + migration-out spike"));
        i.setItem(51, item(Material.PAPER, "§eCensorship (toggle)", "§7Cheap/strong for Fascist/Junta/Theocracy;", "§7Republics pay a LIBERTY COST: citizen strike risk rises"));
        // §67 (V-27): campaign ideology + purge target are GUI parameters now, not forced defaults.
        String gov = ideologyGov.getOrDefault(p.getUniqueId(), "");
        i.setItem(52, item(Material.WRITTEN_BOOK, "§eCampaign ideology: " + (gov.isBlank() ? "your government" : gov),
                "§7Click to cycle the ideology the campaign pushes (blank = your own government)"));
        String purge = ideologyPurge.getOrDefault(p.getUniqueId(), "");
        i.setItem(53, item(Material.TNT, "§ePurge target: " + (purge.isBlank() ? "leading challenger" : purge),
                "§7Click to cycle the movement the purge hits (blank = the leading challenger)"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private final Map<UUID, String> spyTarget = new HashMap<>();
    private final Map<UUID, String> spyAgent = new HashMap<>();

    /** Espionage page (§25.11): agents, banded reports, plant/recall, mission cycling, report pull, sweep funding — parity with /npc spy. */
    public void openEspionage(Player p) {
        Inventory i = inv("Espionage", 54);
        List<String> lines = manager.espionageLines(p);
        // 1.5.27 (PD-3): lines, agents and targets all page.
        int lpage = paginate(i, p, "espionage-lines", lines.size(), 12, 12, 13);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(lpage, 12); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(lpage, 12, lines.size()); idx++) {
            String line = lines.get(idx);
            i.setItem(slot++, item(Material.PAPER, "§f" + (line.length() > 48 ? line.substring(0, 48) : line), "§7" + line));
        }
        var f = factionOf(p);
        List<NpcRecord> agents = f == null ? List.of() : manager.agentsOf(f.id());
        int apage = paginate(i, p, "espionage-agents", agents.size(), 9, 36, 37);
        slot = 18;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(apage, 9); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(apage, 9, agents.size()); idx++) {
            NpcRecord a = agents.get(idx);
            ItemStack it = item(Material.PLAYER_HEAD, "§eAgent: " + a.name(),
                    "§7Access " + manager.accessOf(a) + " · mission " + (a.coverMission().isBlank() ? "OBSERVE" : a.coverMission()),
                    "§7Click to select for mission cycling / recall",
                    "§8agent:" + a.name());
            i.setItem(slot++, it);
        }
        List<com.argutus.npcs.hook.FactionsHook.FactionInfo> targets = new ArrayList<>();
        if (manager.factions().available()) targets.addAll(manager.factions().allFactions());
        int tpage = paginate(i, p, "espionage-targets", targets.size(), 9, 38, 39);
        slot = 27;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(tpage, 9); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(tpage, 9, targets.size()); idx++) {
            var o = targets.get(idx);
            ItemStack it = item(Material.MAP, "§eTarget: " + o.name(),
                    "§7" + o.governmentId() + " — click to target plant / report pull",
                    "§8id:" + o.id());
            i.setItem(slot++, it);
        }
        i.setItem(45, item(Material.SPYGLASS, "§ePlant selected citizen", "§7Select a citizen in the Citizens page first,", "§7pick a target above, then plant — they move in and live there"));
        i.setItem(46, item(Material.BARRIER, "§eRecall selected agent", "§7Ends the selected agent's cover and brings them home"));
        i.setItem(47, item(Material.WRITTEN_BOOK, "§eCycle mission (selected agent)", "§7OBSERVE → STEAL FUNDS → STEAL DOCUMENTS → SABOTAGE → BOOST", "§7There is NO assassination mission (§25.11)"));
        i.setItem(48, item(Material.PAPER, "§ePull report (target)", "§7Full report set from your deepest agent there (cooldown applies)"));
        i.setItem(50, item(Material.SHIELD, "§eFund sweeps +25/day", "§7Counter-intelligence in YOUR faction: catch chance scales", "§7with guards/investigators (Technocracy/Fascist bonuses apply)"));
        // §67 (1.5.25, V-28): a +100 step beside +25; §67 addendum (1.5.26): free amounts via "Set sweep amount…" below.
        i.setItem(52, item(Material.SHIELD, "§eFund sweeps +100/day", "§7The bigger step — same funding call, +100"));
        i.setItem(51, item(Material.BARRIER, "§eStop sweeps", "§7Sweep funding to zero"));
        // §67 addendum (1.5.26, V-28): any amount, not just steps of 25 — the text leg's rule.
        i.setItem(53, item(Material.WRITABLE_BOOK, "§eSet sweep amount…", "§7Type any treasury/day amount in chat (0 stops)", "§7The same free amount /npc spy sweep <n> accepts"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private FactionsHook.FactionInfo factionOf(Player p) {
        return manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
    }

    private static String idFromLore(ItemStack it) {
        if (it == null || !it.hasItemMeta() || it.getItemMeta().getLore() == null) return null;
        for (String line : it.getItemMeta().getLore()) if (line.startsWith("§8id:")) return line.substring(5);
        return null;
    }

    // ------------------------------------------------------------ transport

    public void openTransport(Player p) {
        Inventory i = inv("Transport & Tolls", 54);
        var f = factionOf(p);
        i.setItem(0, item(Material.COMPASS, "§eMark point A", "§7Sets A at your position"));
        i.setItem(1, item(Material.COMPASS, "§eMark point B", "§7Sets B at your position"));
        Location a = markA.get(p.getUniqueId()), b = markB.get(p.getUniqueId());
        i.setItem(2, item(Material.PAPER, "§eMarks",
                "§7A: " + (a == null ? "not set" : a.getBlockX() + "," + a.getBlockZ()),
                "§7B: " + (b == null ? "not set" : b.getBlockX() + "," + b.getBlockZ())));
        if (f != null && a != null && b != null) {
            i.setItem(3, item(Material.DIRT_PATH, "§eBuild: Road", "§7Surface road A → B (builders lay it)"));
            i.setItem(4, item(Material.OAK_PLANKS, "§eBuild: Bridge", "§7Wooden bridge A → B with pylons"));
            i.setItem(5, item(Material.STONE, "§eBuild: Tunnel", "§7Real excavation; stops on lava/water"));
            i.setItem(6, item(Material.RAIL, "§eBuild: Subway", "§7Tunnel + rails (the upgrade path)"));
            i.setItem(7, item(Material.OAK_BOAT, "§eBuild: Sea route", "§7Needs a PORT at both ends; commission a ship after"));
            var ownerB = manager.factions().claimOwnerAt(b);
            if (ownerB != null && !ownerB.id().equals(f.id())) {
                i.setItem(8, item(Material.WRITABLE_BOOK, "§eRequest: Commission (100)",
                        "§7Ask " + ownerB.name() + " to let you build on their land"));
                i.setItem(9, item(Material.WRITABLE_BOOK, "§eRequest: Extension (150)",
                        "§7Pay " + ownerB.name() + " to extend their network to you"));
                i.setItem(10, item(Material.WRITABLE_BOOK, "§eRequest: Transit (50)",
                        "§7Ask " + ownerB.name() + " for ally toll rates on their routes"));
            }
        }
        if (f != null) {
            i.setItem(11, item(Material.BRICKS, "§eBuild PORT here", "§7Ports anchor sea routes (town building set)"));
            // 1.5.27 (PD-3): routes page at 25/page (slots 18–42; arrows at 43/44,
            // clear of the route-action buttons that may occupy 45–51).
            int rpage = paginate(i, p, "transport-routes", manager.town().routes.size(), 25, 43, 44);
            int slot = 18;
            for (int ridx = com.argutus.npcs.logic.GuiSteps.pageStart(rpage, 25); ridx < com.argutus.npcs.logic.GuiSteps.pageEnd(rpage, 25, manager.town().routes.size()); ridx++) {
                Map<String, Object> route = manager.town().routes.get(ridx);
                String mode = String.valueOf(route.get("mode"));
                Material icon = switch (mode) {
                    case "BRIDGE" -> Material.OAK_PLANKS; case "TUNNEL" -> Material.STONE;
                    case "SUBWAY" -> Material.RAIL; case "SHIP" -> Material.OAK_BOAT; default -> Material.DIRT_PATH;
                };
                int grade = Math.max(0, 3 - ((Number) route.getOrDefault("decayStage", 0)).intValue());
                double toll = ((Number) route.getOrDefault("tollRate", -1.0)).doubleValue();
                boolean mine = f.id().toString().equals(String.valueOf(route.get("faction-id")));
                i.setItem(slot++, item(icon, "§e" + mode + " route — " + route.get("faction-name"),
                        "§7State: " + route.get("state") + " · Grade: " + grade + "/3",
                        "§7Toll: " + (toll < 0 ? "default (half cap)" : String.valueOf((long) toll)) + (mine ? " (yours)" : ""),
                        "§8id:" + route.get("id"),
                        "§7Click to select for actions"));
            }
            String sel = selectedRoute.get(p.getUniqueId());
            if (sel != null) {
                for (Map<String, Object> route : manager.town().routes) {
                    if (!sel.equals(String.valueOf(route.get("id")))) continue;
                    boolean mine = f.id().toString().equals(String.valueOf(route.get("faction-id")));
                    if (mine) {
                        i.setItem(45, item(Material.GOLD_INGOT, "§eCycle toll", "§7Step the toll: default → 0 → 25% → 50% → 75% → cap"));
                        if ("TUNNEL".equals(String.valueOf(route.get("mode")))) {
                            i.setItem(46, item(Material.RAIL, "§eConvert to Subway", "§7Upgrade: pay the difference bill (rails + finishing)"));
                        }
                        if ("NEEDS_SHIP".equals(String.valueOf(route.get("state")))) {
                            i.setItem(47, item(Material.OAK_BOAT, "§eCommission ship: Sloop", "§7Tier 0 — bill from the material chest"));
                            i.setItem(48, item(Material.OAK_BOAT, "§eCommission ship: Schooner", "§7Tier 1 — bigger hull, more cargo"));
                            i.setItem(50, item(Material.OAK_BOAT, "§eCommission ship: Galleon", "§7Tier 2 — the big one"));
                        }
                        if ("BLOCKADED".equals(String.valueOf(route.get("state")))) {
                            i.setItem(51, item(Material.SHIELD, "§eLift blockade (yours)", "§7Reopen your route"));
                        }
                    } else if ("SHIP".equals(String.valueOf(route.get("mode")))) {
                        i.setItem(45, item(Material.TNT, "§eBlockade this route", "§7War act: their caravans don't sail (needs declared war)"));
                    }
                }
            }
        }
        // §67 addendum 5 (1.5.30, GUI-flow S-11): Back takes the standard slot 49
        // (was 53; slot 49 is free in every Transport state).
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    // ------------------------------------------------------------ prisoners

    public void openPrisoners(Player p) {
        Inventory i = inv("Prisoners", 54);
        i.setItem(0, item(Material.IRON_SWORD, "§eWar policy: " + manager.warPolicyOf(p),
                "§7Click to toggle CAPTURE / KILL for your faction's war takings"));
        i.setItem(1, item(Material.BRICKS, "§eRaise a JAIL here", "§7Town building: cells for domestic sentences (stockade point in Stores)"));
        // 1.5.27 (PD-3): the prisoner list pages (region 9–44).
        List<NpcRecord> heldList = new ArrayList<>();
        for (NpcRecord r : manager.records()) {
            Map<String, Object> entry = manager.town().prisoners.get(r.id().toString());
            if (entry == null) continue;
            if (manager.isHolder(p, entry) || manager.isOriginSide(p, r)) heldList.add(r);
        }
        int prpage = paginate(i, p, "prisoners", heldList.size(), 36, 45, 46);
        int slot = 9;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(prpage, 36); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(prpage, 36, heldList.size()); idx++) {
            NpcRecord r = heldList.get(idx);
            Map<String, Object> entry = manager.town().prisoners.get(r.id().toString());
            boolean held = manager.isHolder(p, entry);
            i.setItem(slot++, item(Material.IRON_BARS, "§e" + r.name(),
                    "§7" + (held ? "Held by you" : "Yours, held abroad") + " · " + r.role()
                            + (Boolean.TRUE.equals(entry.get("thrall")) ? " · THRALL" : "")
                            + (Boolean.TRUE.equals(entry.get("domestic")) ? " · domestic jail" : ""),
                    "§7Ransom: " + (long) manager.ransomPrice(r, entry) + " · Labor credit: "
                            + (long) ((Number) entry.getOrDefault("laborCredit", 0.0)).doubleValue(),
                    "§8id:" + r.id(),
                    "§7Click for actions"));
        }
        if (slot == 9) i.setItem(22, item(Material.PAPER, "§7No prisoners", "§7Captures happen in declared wars (policy: CAPTURE)"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private void openPrisonerDetail(Player p, NpcRecord r) {
        Map<String, Object> entry = manager.town().prisoners.get(r.id().toString());
        if (entry == null) { openPrisoners(p); return; }
        selectedNpc.put(p.getUniqueId(), r.id());
        Inventory i = inv("Prisoner Detail", 27);
        boolean held = manager.isHolder(p, entry);
        boolean mine = manager.isOriginSide(p, r);
        i.setItem(4, item(Material.IRON_BARS, "§e" + r.name(),
                "§7Role " + r.role() + " · level " + r.level() + " · health " + (long) r.health(),
                "§7Faith: " + (manager.faithOfRecord(r).isBlank() ? "none" : manager.faithOfRecord(r)),
                "§7Ransom: " + (long) manager.ransomPrice(r, entry)));
        int slot = 9;
        if (held) {
            i.setItem(slot++, item(Material.IRON_PICKAXE, "§eToggle work", "§7Working prisoners earn labor credit against ransom"));
            i.setItem(slot++, item(Material.LANTERN, "§eRelease (goodwill)", "§7Frees them; eases one grievance"));
            String armed = executeArm.get(p.getUniqueId());
            i.setItem(slot++, item(Material.WITHER_SKELETON_SKULL,
                    r.id().toString().equals(armed) ? "§cEXECUTE — click again to confirm" : "§cExecute prisoner",
                    "§7The worst atrocity class: +2 infamy, full reparation"));
            var hf = factionOf(p);
            if (hf != null && "warband".equalsIgnoreCase(hf.governmentId()) && !Boolean.TRUE.equals(entry.get("thrall"))) {
                i.setItem(slot++, item(Material.IRON_BARS, "§eMake thrall", "§7Warband law: no ransom, harder escape"));
            }
            String swap = swapArm.get(p.getUniqueId());
            if (swap == null) {
                i.setItem(slot++, item(Material.COMPARATOR, "§ePropose swap", "§7Then click one of THEIR prisoners in the list"));
            }
            for (Map<String, Object> other : manager.town().prisoners.values()) {
                if (r.id().toString().equals(String.valueOf(other.get("swapWith")))) {
                    i.setItem(slot++, item(Material.EMERALD, "§eAccept swap", "§7A holder proposed exchanging for this prisoner"));
                }
            }
        }
        if (mine && !held) {
            i.setItem(slot++, item(Material.GOLD_INGOT, "§ePay ransom " + (long) manager.ransomPrice(r, entry),
                    "§7Transfer to the holder; they walk home"));
        }
        i.setItem(22, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    // ------------------------------------------------------------ family

    public void openFamily(Player p) {
        Inventory i = inv("Family", 54);
        // 1.5.27 (PD-3): households page at 36/page (buttons own 45–53; arrows at 36/37).
        List<ItemStack> households = new ArrayList<>();
        Set<String> shown = new HashSet<>();
        for (NpcRecord r : visibleTo(p)) {
            String partner = r.partnerId();
            if (partner.isBlank() || shown.contains(r.id().toString())) continue;
            NpcRecord b = null;
            for (NpcRecord o : manager.records()) if (o.id().toString().equals(partner)) b = o;
            if (b == null) continue;
            shown.add(r.id().toString());
            shown.add(b.id().toString());
            int kids = 0;
            for (NpcRecord o : manager.records()) {
                if (r.id().toString().equals(o.parentA()) || r.id().toString().equals(o.parentB())) kids++;
            }
            households.add(item(Material.PLAYER_HEAD, "§e" + r.name() + " & " + b.name(),
                    "§7Children: " + kids,
                    "§7Ages " + r.ageDays() + " / " + b.ageDays() + " days · health "
                            + (long) r.health() + " / " + (long) b.health()));
        }
        int fpage = paginate(i, p, "family", households.size(), 36, 36, 37);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(fpage, 36); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(fpage, 36, households.size()); idx++)
            i.setItem(slot++, households.get(idx));
        int elders = 0, children = 0;
        for (NpcRecord r : visibleTo(p)) {
            if (manager.isChild(r)) children++;
            if (manager.isElder(r)) elders++;
        }
        i.setItem(45, item(Material.PAPER, "§eHousehold summary",
                "§7Children: " + children + " · Elders (retired, pensioned): " + elders,
                "§7Children inherit trait/faith/ideology blends; the dead's purses go to children first"));
        i.setItem(46, item(Material.POPPY, "§eMemorials", "§7The dead and their purse waterfalls (also in Town & Roads)"));
        {
            var spouse = manager.spouseOf(p.getUniqueId());
            var heir = manager.designatedHeirOf(p.getUniqueId());
            i.setItem(47, item(Material.GOLDEN_APPLE, "§eYour household",
                    "§7Spouse: " + (spouse == null ? "none" : spouse.name()),
                    "§7Designated heir: " + (heir == null ? "none" : heir.name()),
                    "§7Designate with the button below (or /npc heir <name>)"));
            i.setItem(48, item(Material.RED_BED, "§eMarry a citizen", "§7Propose to any adult unmarried NPC — any role, any faction",
                    "§7They keep their job and become an Ambassador"));
            var myLine = manager.dynastyLineForPlayer(p);
            java.util.List<String> lineLore = new java.util.ArrayList<>();
            lineLore.add("§7Your house's order under your government's rules (live):");
            int ln = 1;
            for (String id : myLine) { if (ln > 5) break; var rr = manager.recordById(id); lineLore.add("§7" + (ln++) + ". §f" + (rr == null ? id : rr.name())); }
            if (myLine.isEmpty()) lineLore.add("§7No line members yet — marry, and children follow.");
            String spouseName = manager.playerSpouseName(p.getUniqueId());
            if (!spouseName.isBlank()) lineLore.add("§7Married to player: §f" + spouseName);
            // §67 (1.5.25, V-20): Dynasty & Line KEEPS slot 49 — the Back button
            // moves to 53 (it used to overwrite the Dynasty button entirely).
            // 1.5.31 (GUI-flow re-audit S-11): NAMED EXCEPTION, Tyler-ruled —
            // the household list pages through slot 44 and the button row
            // 45–53 is fully occupied, so no layout gives Back slot 49 without
            // displacing Dynasty & Line. The deviation stands by ruling
            // (SPEC §67 addendum 6), not by oversight.
            i.setItem(49, item(Material.WRITABLE_BOOK, "§eDynasty & Line", lineLore.toArray(new String[0])));
            int pending = manager.town().marriageTransfers.size();
            // §67 (V-16): the transfers button now OPENS the approval panel.
            i.setItem(50, item(Material.OAK_DOOR, "§eMarriage transfers", "§7Foreign spouses awaiting leader permission: §f" + pending,
                    "§aClick to review and approve (leader)"));
            // §67 (V-14): heir designation gets its own picker panel.
            i.setItem(51, item(Material.GOLDEN_APPLE, "§eDesignate heir…", "§7Pick from your lineage — the same rule as /npc heir"));
            // §67 (V-17/V-18/V-19): player courtship, fosterage and heraldry get their panel.
            i.setItem(52, item(Material.PLAYER_HEAD, "§eCourtship & Fosterage…", "§7Propose to a player, accept, divorce · foster a child out,",
                    "§7accept a ward · your line's arms and shield"));
        }
        i.setItem(53, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /** Marriage proposals (INTERFACE LAW: the GUI door for /npc marry). */
    public void openMarry(Player p) {
        Inventory i = inv("Marry", 54);
        // §67 (1.5.25, V-13): the MANAGER's rule — Tyler's settled Q1 law
        // (2026-11-27): ANY adult NPC, any role, any faction. This panel used
        // to narrow eligibility to the viewer's own ACTIVE CITIZENs; the
        // manager rule is canonical, so the GUI aligns to it.
        // 1.5.27 (PD-3): the picker pages over the same eligible set.
        List<NpcRecord> eligible = new ArrayList<>();
        for (NpcRecord r : manager.records()) {
            if (r.kind() != com.argutus.npcs.model.NpcKind.CITIZEN && r.kind() != com.argutus.npcs.model.NpcKind.WORKER) continue;
            if (!r.partnerId().isBlank() || manager.isChild(r) || manager.isElder(r)) continue;
            if (r.state() == com.argutus.npcs.model.NpcState.DEAD || r.state() == com.argutus.npcs.model.NpcState.QUIT) continue;
            eligible.add(r);
        }
        int page = paginate(i, p, "marry", eligible.size(), 45, 45, 46);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(page, 45); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(page, 45, eligible.size()); idx++) {
            NpcRecord r = eligible.get(idx);
            i.setItem(slot++, item(Material.PLAYER_HEAD, "§ePropose: " + r.name(),
                    "§7" + r.race() + " · " + r.role() + " · health " + (long) r.health(),
                    "§7Acceptance rises with a content, paid, healthy citizenry",
                    "§fid:" + r.id()));
        }
        if (eligible.isEmpty()) i.setItem(22, item(Material.PAPER, "§7No eligible citizens", "§7Adult unmarried NPCs of any role and faction appear here."));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    // ------------------------------------------------------------ §67 family sub-panels

    private final Map<UUID, String> fosterChildSel = new HashMap<>();

    private static String loreVal(ItemStack it, String prefix) {
        if (it == null || !it.hasItemMeta() || it.getItemMeta().getLore() == null) return null;
        for (String line : it.getItemMeta().getLore()) if (line.startsWith(prefix)) return line.substring(prefix.length());
        return null;
    }

    /** §67 (V-14): heir picker — your lineage records; the manager judges the designation. */
    private void openHeir(Player p) {
        Inventory i = inv("Designate Heir", 54);
        var cur = manager.designatedHeirOf(p.getUniqueId());
        // 1.5.27 (PD-3): the heir picker pages.
        List<NpcRecord> lineage = new ArrayList<>();
        for (NpcRecord r : manager.records()) {
            if (!r.playerLineage()) continue;
            if (r.state() == com.argutus.npcs.model.NpcState.DEAD || r.state() == com.argutus.npcs.model.NpcState.QUIT) continue;
            lineage.add(r);
        }
        int page = paginate(i, p, "heir", lineage.size(), 45, 45, 46);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(page, 45); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(page, 45, lineage.size()); idx++) {
            NpcRecord r = lineage.get(idx);
            i.setItem(slot++, item(Material.PLAYER_HEAD, "§e" + r.name(),
                    "§7" + r.race() + " · " + r.role() + " · age " + r.ageDays() + "d",
                    cur != null && cur.id().equals(r.id()) ? "§aYour designated heir" : "§aClick to designate",
                    "§8heir:" + r.name()));
        }
        if (lineage.isEmpty()) i.setItem(22, item(Material.PAPER, "§7No lineage children yet", "§7Marry a citizen — children of your line are eligible"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /** §67 (V-16): marriage-transfer approvals — the leader clicks a pending transfer to approve it. */
    private void openTransfers(Player p) {
        Inventory i = inv("Marriage Transfers", 54);
        // 1.5.27 (PD-3): the approvals list pages.
        List<Map.Entry<String, String>> pending = new ArrayList<>();
        for (var e : manager.town().marriageTransfers.entrySet()) if (manager.recordById(e.getKey()) != null) pending.add(e);
        int page = paginate(i, p, "transfers", pending.size(), 45, 45, 46);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(page, 45); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(page, 45, pending.size()); idx++) {
            var e = pending.get(idx);
            var r = manager.recordById(e.getKey());
            var req = Bukkit.getOfflinePlayer(UUID.fromString(e.getValue()));
            i.setItem(slot++, item(Material.OAK_DOOR, "§e" + r.name(),
                    "§7Spouse-to-be of §f" + req.getName(),
                    "§7Leader approves: the citizen takes an ambassador posting home",
                    "§8transfer:" + r.name()));
        }
        if (pending.isEmpty()) i.setItem(22, item(Material.PAPER, "§7No pending transfers"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /** §67 (V-17/V-18/V-19): player courtship, fosterage and heraldry — the GUI doors of /npc propose|accept|divorce, /npc foster, /npc heraldry. */
    private void openCourtship(Player p) {
        Inventory i = inv("Courtship & Fosterage", 54);
        String spouseName = manager.playerSpouseName(p.getUniqueId());
        if (!spouseName.isBlank()) {
            i.setItem(4, item(Material.RED_BED, "§eMarried to " + spouseName, "§7A joint household; the children's line is permanent"));
            i.setItem(22, item(Material.BARRIER, "§eDivorce", "§7Dissolve the marriage (the children's line is permanent)"));
        } else {
            String proposer = manager.town().pendingProposals.get(p.getUniqueId().toString());
            if (proposer != null) {
                var op = Bukkit.getOfflinePlayer(UUID.fromString(proposer));
                i.setItem(4, item(Material.WRITABLE_BOOK, "§e" + op.getName() + " proposes marriage!", "§7Household faction: the proposer's"));
                i.setItem(22, item(Material.EMERALD, "§aAccept proposal", "§7Wed " + op.getName() + " — a joint household"));
            } else {
                // 1.5.27 (PD-3): the propose list pages (region 0–17; arrows at 19/20).
                List<Player> others = new ArrayList<>();
                for (Player o : Bukkit.getOnlinePlayers()) if (!o.getUniqueId().equals(p.getUniqueId())) others.add(o);
                int ppage = paginate(i, p, "courtship-propose", others.size(), 18, 19, 20);
                int slot = 0;
                for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(ppage, 18); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(ppage, 18, others.size()); idx++) {
                    Player o = others.get(idx);
                    i.setItem(slot++, item(Material.PLAYER_HEAD, "§ePropose: " + o.getName(),
                            "§7They accept here or with /npc accept", "§8propose:" + o.getName()));
                }
                if (others.isEmpty()) i.setItem(4, item(Material.PAPER, "§7No other players online", "§7Proposals need the other player online"));
            }
        }
        // 1.5.27 (PD-3): foster-out and foster-accept share one sequence — it pages as one list (region 27–44; arrows at 47/48).
        List<ItemStack> fosterItems = new ArrayList<>();
        String me = "player:" + p.getUniqueId();
        for (NpcRecord r : manager.records()) {
            if ((me.equals(r.parentA()) || me.equals(r.parentB())) && manager.isChild(r))
                fosterItems.add(item(Material.PLAYER_HEAD, "§eFoster out: " + r.name(),
                        "§7Your minor child — pick a host court next", "§8foster:" + r.name()));
        }
        var f = factionOf(p);
        if (f != null) {
            for (var e : manager.town().fosterRequests.entrySet()) {
                if (!e.getValue().equals(f.id().toString())) continue;
                var child = manager.recordById(e.getKey());
                if (child == null) continue;
                fosterItems.add(item(Material.EMERALD, "§eAccept fosterage: " + child.name(),
                        "§7A ward offered to your court — the host leader accepts", "§8fosterok:" + child.name()));
            }
        }
        int fpage = paginate(i, p, "courtship-foster", fosterItems.size(), 18, 47, 48);
        int fs = 27;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(fpage, 18); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(fpage, 18, fosterItems.size()); idx++)
            i.setItem(fs++, fosterItems.get(idx));
        var arms = manager.armsOf(p);
        if (!arms.isEmpty()) {
            i.setItem(45, item(Material.SHIELD, "§eArms of your line",
                    "§f" + com.argutus.npcs.logic.HeraldryMath.describe(arms), "§7" + arms));
            i.setItem(46, item(Material.SHIELD, "§eClaim shield", "§7Your arms, painted on a shield"));
        } else {
            i.setItem(45, item(Material.PAPER, "§7No arms yet", "§7Marry or have a child to found the line"));
        }
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private void openFosterHosts(Player p, String childName) {
        fosterChildSel.put(p.getUniqueId(), childName);
        Inventory i = inv("Foster Host", 54);
        // 1.5.27 (PD-3): the host picker pages.
        List<com.argutus.npcs.hook.FactionsHook.FactionInfo> hosts = new ArrayList<>();
        if (manager.factions().available()) hosts.addAll(manager.factions().allFactions());
        int page = paginate(i, p, "foster-hosts", hosts.size(), 45, 45, 46);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(page, 45); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(page, 45, hosts.size()); idx++) {
            var o = hosts.get(idx);
            i.setItem(slot++, item(Material.MAP, "§eHost: " + o.name(),
                    "§7" + o.governmentId() + " — its leader accepts the ward", "§8host:" + o.name()));
        }
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    // ------------------------------------------------------------ requests & shadow board

    public void openRequests(Player p) {
        Inventory i = inv("Requests & Shadow", 54);
        // 1.5.27 (PD-3): both boards are ONE sequence (citizen, then shadow) and it
        // pages as one list — /npc requests list prints every posting.
        List<ItemStack> board = new ArrayList<>();
        for (Map<String, Object> q : manager.town().citizenRequests) {
            board.add(item(Material.WRITABLE_BOOK, "§e" + q.get("name") + ("PILGRIMAGE".equals(String.valueOf(q.get("kind"))) ? " seeks PILGRIMAGE to " + q.get("site") : " wants " + q.get("item")),
                    "§7Deliver " + q.get("qty") + " x " + q.get("item") + " from your inventory",
                    "§7Reward " + (long) ((Number) q.getOrDefault("reward", 0.0)).doubleValue() + " (escrowed from their purse)",
                    "§8id:" + q.get("id")));
        }
        for (Map<String, Object> q : manager.town().shadowBoard) {
            board.add(item(Material.COAL, "§8Anonymous wants " + q.get("item"),
                    "§7Deliver " + q.get("qty") + " x " + q.get("item"),
                    "§cNo escrow protection: the poster may short-pay (scam risk)",
                    "§7Posted reward " + (long) ((Number) q.getOrDefault("reward", 0.0)).doubleValue(),
                    "§8id:" + q.get("id")));
        }
        int bpage = paginate(i, p, "requests-board", board.size(), 21, 21, 22);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(bpage, 21); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(bpage, 21, board.size()); idx++)
            i.setItem(slot++, board.get(idx));
        // 1.5.27 (PD-3): the infrastructure queue pages too (region 27–44; arrows at 48/52).
        var f = factionOf(p);
        List<Map<String, Object>> infra = new ArrayList<>();
        for (Map<String, Object> q : manager.town().infRequests) {
            boolean incoming = f != null && f.id().toString().equals(String.valueOf(q.get("target")));
            boolean outgoing = f != null && f.id().toString().equals(String.valueOf(q.get("requester")));
            if (incoming || outgoing) infra.add(q);
        }
        int ipage = paginate(i, p, "requests-infra", infra.size(), 18, 48, 52);
        int islot = 27;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(ipage, 18); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(ipage, 18, infra.size()); idx++) {
            Map<String, Object> q = infra.get(idx);
            boolean incoming = f != null && f.id().toString().equals(String.valueOf(q.get("target")));
            i.setItem(islot++, item(Material.MAP, "§e" + q.get("type") + " — " + q.get("state"),
                    "§7" + (incoming ? "Incoming (click to select, then decide below)" : "Outgoing"),
                    "§7Offer: " + (long) ((Number) q.getOrDefault("offer", 0.0)).doubleValue(),
                    "§8id:" + q.get("id")));
        }
        String sel = selectedInfra.get(p.getUniqueId());
        if (sel != null && f != null) {
            i.setItem(45, item(Material.EMERALD, "§eApprove request", "§7Offer transfers; COMMISSION/EXTENSION builds start"));
            i.setItem(46, item(Material.BARRIER, "§eDeny request", "§7Escrow refunds to the requester"));
        }
        // §67 (1.5.25, V-22): pilgrimage filing gets its GUI door (was text-only).
        i.setItem(47, item(Material.BEACON, "§eFile pilgrimage…", "§7Pick any NPC and name the site — the request rides this board (§F13.11)"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /**
     * §67 (V-22) + §67 addendum (1.5.26): pick an NPC to file a pilgrimage
     * request for — the TEXT leg's record set (/npc requests pilgrimage
     * resolves ANY record by name out of manager.records(), any kind, any
     * owner), so this picker iterates the same set; the click then asks
     * for the optional site in chat, exactly as text's trailing [site].
     */
    private void openPilgrimage(Player p) {
        Inventory i = inv("Pilgrimage", 54);
        // 1.5.27 (PD-1, RESIDUAL): the picker pages over the full record set —
        // the 45-head silent cap is gone; every record the text leg resolves
        // is reachable here too.
        List<NpcRecord> records = new ArrayList<>(manager.records());
        int page = paginate(i, p, "pilgrimage", records.size(), 45, 45, 46);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(page, 45); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(page, 45, records.size()); idx++) {
            NpcRecord r = records.get(idx);
            i.setItem(slot++, item(Material.PLAYER_HEAD, "§e" + r.name(),
                    "§7" + r.race() + " · " + r.role() + " · age " + r.ageDays() + "d",
                    "§aClick to file — you will be asked for the site (optional)",
                    "§8pilgrim:" + r.id()));
        }
        if (records.isEmpty()) i.setItem(22, item(Material.PAPER, "§7No NPCs to file for"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    // ------------------------------------------------------------ Great Projects (§30 labor view)

    private final Map<UUID, String> selectedProject = new HashMap<>();
    private final Map<UUID, String> projectCompanyMode = new HashMap<>();

    /** §67 (V-29): the company picker behind Set supplier / Set contractor. */
    private void openProjectCompanies(Player p, String projectId, String mode) {
        projectCompanyMode.put(p.getUniqueId(), mode);
        selectedProject.put(p.getUniqueId(), projectId);
        Inventory i = inv("Project Company", 54);
        // 1.5.27 (PD-3): the company picker pages.
        List<com.argutus.npcs.hook.CompaniesHook.CompanyInfo> companies = new ArrayList<>();
        if (manager.companies().available()) companies.addAll(manager.companies().allCompanies());
        int page = paginate(i, p, "project-companies", companies.size(), 45, 45, 46);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(page, 45); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(page, 45, companies.size()); idx++) {
            var co = companies.get(idx);
            i.setItem(slot++, item(Material.PAPER, "§e" + co.name(),
                    "§7Set as the project's " + mode + " (R21)", "§8co:" + co.name()));
        }
        if (companies.isEmpty()) i.setItem(22, item(Material.PAPER, "§7No companies exist"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /** Projects panel (INTERFACE LAW twin of /npc project): list, propose types, approve/pause/resume/abandon/demolish. */
    public void openProjects(Player p) {
        Inventory i = inv("Great Projects", 54);
        var f = factionOf(p);
        int slot = 0;
        if (f != null) {
            // 1.5.27 (PD-3): the project list pages (region 0–17; arrows at 18/19).
            var recs = manager.projects().ofFaction(f.id());
            int prpage = paginate(i, p, "projects", recs.size(), 18, 18, 19);
            for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(prpage, 18); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(prpage, 18, recs.size()); idx++) {
                var rec = recs.get(idx);
                var lore = new java.util.ArrayList<String>();
                for (String l : manager.projectLines(f.id())) if (l.contains(rec.id.substring(0, 8))) lore.add("§7" + l);
                lore.add("§8id:" + rec.id);
                i.setItem(slot++, item(Material.BRICKS, "§e" + rec.type + " [" + rec.state + "]", lore.toArray(new String[0])));
            }
            // Propose row: one button per type (draft; leader approval is its own button/command).
            String[] types = {"ROAD", "WALLS", "CATHEDRAL", "HARBOR", "AQUEDUCT_GRANARY", "HALL", "GREAT_WORK"};
            int tslot = 27;
            for (String t : types) i.setItem(tslot++, item(Material.PAPER, "§ePropose: " + t, "§7Creates a DRAFT at your designated plot (§30.3)", "§7Bill preview + approval live on /npc project", "§7Shift-click: name partners + a dedication first (§67)"));
            String sel = selectedProject.get(p.getUniqueId());
            if (sel != null) {
                // §67 addendum 5 (1.5.30, GUI-flow L-3): the panel NAMES the selected
                // project (header + every action button), and Abandon/Demolish run
                // the two-click arm — they used to execute on one click, unnamed.
                var selRec = manager.projects().projects.get(sel);
                String selName = selRec == null ? sel.substring(0, Math.min(8, sel.length())) : selRec.type;
                var arm = projectArms.get(p.getUniqueId());
                boolean abandonArmed = arm != null && arm.isArmed(sel + ":abandon");
                boolean demolishArmed = arm != null && arm.isArmed(sel + ":demolish");
                i.setItem(44, item(Material.BRICKS, "§eSelected: " + selName + (selRec == null ? "" : " [" + selRec.state + "]"),
                        "§7The action buttons below act on THIS project — and no other"));
                i.setItem(45, item(Material.EMERALD, "§eApprove: " + selName, "§7Leader act; joint = every partner leader (R22); cathedral needs Faith settled (R24)"));
                i.setItem(46, item(Material.CLOCK, "§ePause/Resume: " + selName, "§7Toggles pause — a paused project does not decay (§30.5)"));
                i.setItem(47, item(Material.BARRIER, abandonArmed ? "§cAbandon " + selName + " — click again to CONFIRM" : "§eAbandon: " + selName,
                        "§7What stands, stands — a partial ruin (§30.8)", "§7Two-click: the first click arms, the second abandons"));
                i.setItem(48, item(Material.TNT, demolishArmed ? "§cDemolish " + selName + " — click again to CONFIRM" : "§eDemolish: " + selName,
                        "§7Ruins/completed only; salvage returns per §30.8", "§7Two-click: the first click arms, the second demolishes"));
                // §67 (1.5.25, V-29): supplier / contractor / rededicate — the text project's remaining verbs.
                i.setItem(50, item(Material.CHEST, "§eSet supplier…", "§7Name the supplying company (R21)"));
                i.setItem(51, item(Material.ANVIL, "§eSet contractor…", "§7Name the building company (R21)"));
                i.setItem(52, item(Material.NAME_TAG, "§eRededicate…", "§7Rename the work — the old name stays in the Annals (R25)"));
            }
        } else i.setItem(4, item(Material.PAPER, "§eGreat Projects are faction works."));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    // ------------------------------------------------------------ health & plague

    public void openHealth(Player p) {
        Inventory i = inv("Health & Plague", 54);
        var f = factionOf(p);
        String key = f != null ? NpcManager.factionKey(f.id()) : NpcManager.playerKey(p.getUniqueId());
        List<NpcRecord> group = new ArrayList<>();
        for (NpcRecord r : visibleTo(p)) if (key.equals(manager.ownerKeyOf(r))) group.add(r);
        double avg = group.stream().mapToDouble(NpcRecord::health).average().orElse(0);
        long sick = group.stream().filter(NpcRecord::sick).count();
        long healers = group.stream().filter(r -> r.role() == NpcRole.HEALER).count();
        long priests = group.stream().filter(r -> r.role() == NpcRole.PRIEST).count();
        Map<String, Object> st = manager.town().plague.get(key);
        boolean active = st != null && Boolean.TRUE.equals(st.get("active"));
        i.setItem(4, item(Material.SPLASH_POTION, "§eTown health",
                "§7Average health: " + (long) avg + " / 100",
                "§7Sick: " + sick + " · Healers: " + healers + " · Priests: " + priests,
                active ? "§cPLAGUE ACTIVE in your town" : "§7No active outbreak",
                "§7Government baseline shapes health (see the guide)"));
        if (active) {
            boolean quar = Boolean.TRUE.equals(st.get("quarantine"));
            boolean care = Boolean.TRUE.equals(st.get("care"));
            i.setItem(11, item(Material.IRON_BARS, "§eQuarantine: " + (quar ? "ON" : "OFF"),
                    "§7Slows spread x0.25; closes transit/migration while on"));
            i.setItem(13, item(Material.GOLD_INGOT, "§eCare priority: " + (care ? "ON" : "OFF"),
                    "§7Treasury pays per sick citizen per day; outcomes improve"));
        }
        String warn = manager.foodWarning(f);
        if (warn != null) i.setItem(22, item(Material.WHEAT, "§c" + warn));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

}
