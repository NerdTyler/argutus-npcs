package com.argutus.npcs;

import com.argutus.npcs.gui.HousingBoard;
import com.argutus.npcs.logic.InvestCompletion;
import com.argutus.npcs.model.Town;
import com.argutus.npcs.store.PropertyData;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * §52 (1.5.15) — /property and /invest: the text-parity doors of
 * the property market (the HousingBoard GUI is the primary face;
 * every action here reaches the same NpcManager transactions).
 *
 *   /property list            — the board as text
 *   /property board           — the board as a chest GUI
 *   /property buy <unit>      — buy a listed unit (sets bed spawn)
 *   /property sell <unit> <price> — list your unit (0 = delist)
 *   /property rent <unit> <amount|default> — set your unit's rent (§53, government law applies)
 *   /property buyback <unit>  — town buyback at appraisal × 0.8
 *   /property info <unit>     — owner / tenant / town / appraisal / rent
 *   /property mine            — your units
 *   /property bnb <unit> [on|off] — §69 (1.5.34): run your unit as a B&B
 *                             (2 guest rooms; citizen units are flagged
 *                             by their faction leader for the householder)
 *   /invest <town> <project> <amount> — escrow development funding
 *   /invest info              — your contributions + positions
 *   /invest company <company> <town> <project> <amount>
 *                             — §56 (1.5.18): fund from a company
 *                               treasury you lead; the position
 *                               forms as a COMPANY position and
 *                               its payouts return to the treasury
 *
 * Investments carry town risk — the /invest confirmation says so,
 * and §52 documents it: escrow refunds are pro-rata on
 * dissolution, and position principal is only as safe as the
 * town treasury.
 */
public final class PropertyCommands implements CommandExecutor, TabCompleter {

    private final NpcManager manager;
    private final HousingBoard board;

    public PropertyCommands(NpcManager manager, HousingBoard board) {
        this.manager = manager;
        this.board = board;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("§cProperty and investment are player-only.");
            return true;
        }
        if (command.getName().equalsIgnoreCase("invest")) return invest(p, args);
        if (command.getName().equalsIgnoreCase("donate")) return donate(p, args);
        return property(p, args);
    }

    // ------------------------------------------------------------ /property

    private boolean property(Player p, String[] args) {
        String sub = args.length == 0 ? "list" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "board" -> board.openBoard(p);
            case "list" -> {
                boolean any = false;
                for (Map<String, Object> u : manager.town().propertyUnits) {
                    Double price = PropertyData.listedPrice(u);
                    if (price == null) continue;
                    any = true;
                    p.sendMessage("§f" + PropertyData.unitId(u) + " §7— " + templateOf(u) + " in " + townNameOf(u)
                            + " · " + String.valueOf(u.getOrDefault("ownerType", "TOWN")) + " · §a" + (long) Math.ceil(price));
                }
                if (!any) p.sendMessage("§7No homes are listed right now.");
            }
            case "mine" -> {
                boolean any = false;
                for (Map<String, Object> u : manager.town().propertyUnits) {
                    if (!"PLAYER".equals(u.get("ownerType")) || !p.getUniqueId().toString().equals(String.valueOf(u.get("ownerId")))) continue;
                    any = true;
                    Double price = PropertyData.listedPrice(u);
                    Double set = PropertyData.ownerRent(u);
                    p.sendMessage("§f" + PropertyData.unitId(u) + " §7— " + templateOf(u) + " in " + townNameOf(u)
                            + " · appraisal " + (long) Math.ceil(manager.appraisalOf(u))
                            + " · rent " + (long) Math.ceil(manager.effectiveRentOf(u)) + "/day"
                            + (set != null ? " (you set " + (long) Math.ceil(set) + ")" : " (default)")
                            + (price != null ? " · listed at " + (long) Math.ceil(price) : " · not listed")
                            + (PropertyData.isBnb(u) ? " · §aB&B (2 guest rooms · " + PropertyData.bnbGuestNights(u) + " guest-night(s) so far)" : ""));
                }
                if (!any) p.sendMessage("§7You own no home units yet.");
            }
            case "buy" -> {
                if (args.length < 2) { p.sendMessage("§eUsage: /property buy <unit>"); return true; }
                p.sendMessage("§e" + manager.propertyBuy(p, args[1]));
            }
            case "sell" -> {
                if (args.length < 3) { p.sendMessage("§eUsage: /property sell <unit> <price> (0 delists)"); return true; }
                double price;
                try { price = Double.parseDouble(args[2]); } catch (NumberFormatException e) { p.sendMessage("§cPrice must be a number."); return true; }
                p.sendMessage("§e" + manager.propertySetListing(p, args[1], price));
            }
            case "rent" -> {
                if (args.length < 3) { p.sendMessage("§eUsage: /property rent <unit> <amount|default> — the town's government law applies (caps, taxes, regimes)."); return true; }
                if (args[2].equalsIgnoreCase("default")) {
                    p.sendMessage("§e" + manager.propertySetRent(p, args[1], null));
                } else {
                    double amount;
                    try { amount = Double.parseDouble(args[2]); } catch (NumberFormatException e) { p.sendMessage("§cAmount must be a number (or 'default' to clear)."); return true; }
                    p.sendMessage("§e" + manager.propertySetRent(p, args[1], amount));
                }
            }
            case "bnb" -> {
                // §69 (1.5.34): the text leg of the HousingBoard's B&B row
                // action — one manager call, the same refusal sentences.
                if (args.length < 2) { p.sendMessage("§eUsage: /property bnb <unit> [on|off]"); return true; }
                boolean on = args.length < 3 || !args[2].equalsIgnoreCase("off");
                p.sendMessage("§e" + manager.propertySetBnb(p, args[1], on));
            }
            case "buyback" -> {
                if (args.length < 2) { p.sendMessage("§eUsage: /property buyback <unit>"); return true; }
                p.sendMessage("§e" + manager.propertyBuyback(p, args[1]));
            }
            case "info" -> {
                if (args.length < 2) { p.sendMessage("§eUsage: /property info <unit>"); return true; }
                var u = PropertyData.findUnit(manager.town().propertyUnits, args[1]);
                if (u == null) { p.sendMessage("§cNo such unit: " + args[1]); return true; }
                Double price = PropertyData.listedPrice(u);
                Double set = PropertyData.ownerRent(u);
                String tenant = String.valueOf(u.getOrDefault("tenant", ""));
                p.sendMessage("§6" + args[1] + " §7— " + templateOf(u) + " in " + townNameOf(u));
                p.sendMessage("§7Owner: " + String.valueOf(u.getOrDefault("ownerType", "TOWN"))
                        + (tenant.isBlank() ? " · untenanted" : " · tenanted by a citizen")
                        + " · Appraisal: " + (long) Math.ceil(manager.appraisalOf(u))
                        + " · Rent: " + (long) Math.ceil(manager.effectiveRentOf(u)) + "/day"
                        + (set != null ? " (owner-set " + (long) Math.ceil(set) + ")" : " (default)")
                        + (price != null ? " · Listed: " + (long) Math.ceil(price) : " · Not listed")
                        + (PropertyData.isBnb(u) ? " · B&B: running (2 guest rooms, " + PropertyData.bnbGuestNights(u) + " guest-night(s) so far)" : ""));
            }
            default -> p.sendMessage("§eUsage: /property list|board|buy|sell|rent|buyback|info|mine|bnb");
        }
        return true;
    }

    // ------------------------------------------------------------ /invest

    private boolean invest(Player p, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("info")) {
            boolean any = false;
            for (Map<String, Object> e : manager.town().propertyEscrows) {
                var c = PropertyData.contributions(e);
                if (c.get(p.getUniqueId().toString()) instanceof Number n && n.doubleValue() > 0) {
                    any = true;
                    p.sendMessage("§7Escrow: " + (long) Math.ceil(n.doubleValue()) + " into "
                            + String.valueOf(e.getOrDefault("template", "?")) + " (town project, unspent balance "
                            + (long) Math.ceil(PropertyData.escrowBalance(e)) + " of " + (long) Math.ceil(PropertyData.escrowTotal(e)) + " contributed)");
                }
                // §56: company escrows held by companies this player leads.
                for (var company : myCompanies(p)) {
                    if (c.get(PropertyData.companyKey(company.id().toString())) instanceof Number n && n.doubleValue() > 0) {
                        any = true;
                        p.sendMessage("§7Company escrow (" + company.name() + "): " + (long) Math.ceil(n.doubleValue()) + " into "
                                + String.valueOf(e.getOrDefault("template", "?")) + " (town project, unspent balance "
                                + (long) Math.ceil(PropertyData.escrowBalance(e)) + " of " + (long) Math.ceil(PropertyData.escrowTotal(e)) + " contributed)");
                    }
                }
            }
            for (Map<String, Object> pos : manager.town().propertyPositions) {
                boolean mine = "COMPANY".equals(PropertyData.investorType(pos))
                        ? myCompanies(p).stream().anyMatch(c -> c.id().toString().equals(PropertyData.investorId(pos)))
                        : p.getUniqueId().toString().equals(PropertyData.investorId(pos));
                if (!mine) continue;
                any = true;
                p.sendMessage("§7Position" + ("COMPANY".equals(PropertyData.investorType(pos)) ? " (company)" : "") + ": "
                        + String.valueOf(pos.getOrDefault("template", "?"))
                        + " · principal " + (long) Math.ceil(PropertyData.posDouble(pos, "principal"))
                        + " · returned " + (long) Math.ceil(PropertyData.posDouble(pos, "returned"))
                        + (Boolean.TRUE.equals(pos.get("retired")) ? " · RETIRED" : " · active"));
            }
            if (!any) p.sendMessage("§7No investments yet. /invest <town> <project> <amount> funds a queued build.");
            return true;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("company")) {
            if (args.length < 5) { p.sendMessage("§eUsage: /invest company <company> <town> <project> <amount>"); return true; }
            var company = myCompanies(p).stream().filter(c -> c.name().equalsIgnoreCase(args[1])).findFirst().orElse(null);
            if (company == null) { p.sendMessage("§cNo company you lead named '" + args[1] + "'."); return true; }
            // §67 addendum 3 (1.5.28, FA-11): the town is every token between the
            // company and the project — multi-word town names resolve, exactly
            // as the personal path below (project is second-to-last, amount last).
            String townName = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length - 2));
            Town t = townByInvestName(townName);
            if (t == null) { p.sendMessage("§cNo town named '" + townName + "'."); return true; }
            double amount;
            try { amount = Double.parseDouble(args[args.length - 1]); } catch (NumberFormatException e) { p.sendMessage("§cAmount must be a number."); return true; }
            p.sendMessage("§e" + manager.investCompany(p, company, t, args[args.length - 2], amount));
            return true;
        }
        if (args.length < 3) { p.sendMessage("§eUsage: /invest <town> <project> <amount> | /invest company <company> <town> <project> <amount> | /invest info"); return true; }
        // §67 addendum 3 (1.5.28, FA-11): the town is every token before the
        // project — "Collective Reach" is two tokens and now resolves
        // (exact match first, then the house partial match, as townByName).
        String townName = String.join(" ", java.util.Arrays.copyOfRange(args, 0, args.length - 2));
        Town t = townByInvestName(townName);
        if (t == null) { p.sendMessage("§cNo town named '" + townName + "'."); return true; }
        double amount;
        try { amount = Double.parseDouble(args[args.length - 1]); } catch (NumberFormatException e) { p.sendMessage("§cAmount must be a number."); return true; }
        p.sendMessage("§e" + manager.invest(p, t, args[args.length - 2], amount));
        return true;
    }

    // ------------------------------------------------------------ /donate (§71)

    /**
     * §71 (1.5.34): /donate &lt;town&gt; &lt;amount&gt; — the text leg
     * of NpcManager.donateCompany (the HousingBoard Give action is
     * the GUI leg; same manager call, same refusals). The verb acts
     * for the company the caller CEOs: when they lead several, the
     * first token may name the company
     * (/donate company &lt;company&gt; &lt;town&gt; &lt;amount&gt;).
     * Paying a faction the company owes arrears to cures them.
     */
    private boolean donate(Player p, String[] args) {
        var mine = myCompanies(p);
        if (mine.isEmpty()) { p.sendMessage("§cYou lead no company — a company gift is signed by its CEO."); return true; }
        var company = mine.get(0);
        int from = 0;
        if (args.length >= 1 && args[0].equalsIgnoreCase("company")) {
            if (args.length < 4) { p.sendMessage("§eUsage: /donate company <company> <town> <amount>"); return true; }
            var named = mine.stream().filter(c -> c.name().equalsIgnoreCase(args[1])).findFirst().orElse(null);
            if (named == null) { p.sendMessage("§cNo company you lead named '" + args[1] + "'."); return true; }
            company = named;
            from = 2;
        }
        if (args.length - from < 2) { p.sendMessage("§eUsage: /donate <town> <amount> | /donate company <company> <town> <amount>"); return true; }
        String townName = String.join(" ", java.util.Arrays.copyOfRange(args, from, args.length - 1));
        Town t = townByInvestName(townName);
        if (t == null) { p.sendMessage("§cNo town named '" + townName + "'."); return true; }
        double amount;
        try { amount = Double.parseDouble(args[args.length - 1]); } catch (NumberFormatException e) { p.sendMessage("§cAmount must be a number."); return true; }
        p.sendMessage("§e" + manager.donateCompany(p, company, t, amount));
        return true;
    }

    /** §67 addendum 3 (1.5.28, FA-11): invest's town resolution across ALL
     *  standing towns — exact name first, else the first partial (contains)
     *  match, mirroring TownManager.townByName's semantics. */
    private Town townByInvestName(String name) {
        if (name == null || name.isBlank()) return null;
        Town partial = null;
        for (Town cand : manager.town().towns) {
            if (cand.name.equalsIgnoreCase(name)) return cand;
            if (partial == null && cand.name.toLowerCase(Locale.ROOT).contains(name.toLowerCase(Locale.ROOT))) partial = cand;
        }
        return partial;
    }

    /** §67 addendum 3 (1.5.28, FA-8): the project templates a town's invest
     *  parser accepts — the same needs-report set the GUI picker lists. */
    private List<String> projectTemplatesOf(Town t) {
        List<String> out = new ArrayList<>();
        if (t == null) return out;
        for (var pn : manager.townNeedsReport(t).allProjects())
            if (!out.contains(pn.template())) out.add(pn.template());
        return out;
    }

    /** Companies this player leads (the CompaniesHook CEO is the owner of record). */
    private List<com.argutus.npcs.hook.CompaniesHook.CompanyInfo> myCompanies(Player p) {
        if (!manager.companies().available()) return List.of();
        List<com.argutus.npcs.hook.CompaniesHook.CompanyInfo> out = new ArrayList<>();
        for (var c : manager.companies().allCompanies()) if (p.getUniqueId().equals(c.ceo())) out.add(c);
        return out;
    }

    // ------------------------------------------------------------ helpers

    private String townNameOf(Map<String, Object> u) {
        String tid = String.valueOf(u.getOrDefault("townId", ""));
        if (!tid.isBlank()) {
            var t = manager.towns().townById(tid);
            if (t != null) return t.name;
        }
        var cap = manager.town().capitalOf(String.valueOf(u.getOrDefault("factionId", "")));
        return cap != null ? cap.name : "Unknown town";
    }

    private String templateOf(Map<String, Object> u) {
        for (Map<String, Object> pr : manager.town().projects)
            if (String.valueOf(u.get("projectId")).equals(String.valueOf(pr.get("id"))))
                return String.valueOf(pr.getOrDefault("template", "HOME"));
        return "HOME";
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (command.getName().equalsIgnoreCase("property") && args.length == 1) {
            for (String s : List.of("list", "board", "buy", "sell", "rent", "buyback", "info", "mine", "bnb"))
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) out.add(s);
        } else if (command.getName().equalsIgnoreCase("property") && args.length == 2
                && List.of("buy", "sell", "rent", "buyback", "info", "bnb").contains(args[0].toLowerCase(Locale.ROOT))) {
            // §67 addendum 3 (1.5.28, FA-8): sell/rent/buyback are own-units-only
            // acts — completion offers only the sender's own units for them;
            // buy/info address any unit and keep the full set. §69: bnb offers
            // the units that could carry the flag (citizen- or player-owned).
            boolean ownOnly = List.of("sell", "rent", "buyback").contains(args[0].toLowerCase(Locale.ROOT));
            boolean bnbPick = args[0].equalsIgnoreCase("bnb");
            for (Map<String, Object> u : manager.town().propertyUnits) {
                if (bnbPick && "TOWN".equals(u.get("ownerType"))) continue;
                if (ownOnly && !(sender instanceof Player pl
                        && "PLAYER".equals(u.get("ownerType"))
                        && pl.getUniqueId().toString().equals(String.valueOf(u.get("ownerId"))))) continue;
                String id = PropertyData.unitId(u);
                if (id.startsWith(args[1])) out.add(id);
            }
        } else if (command.getName().equalsIgnoreCase("invest")
                && InvestCompletion.projectTownName(args) != null) {
            // §67 addendum 3 (1.5.28, FA-8) + addendum 4 (1.5.29, re-audit 2
            // NEW-1): the project position on BOTH paths — the templates of
            // the town named by every token before the one being typed.
            // FA-11 made the parser read the town as that remainder-join;
            // completion now follows it to any word count instead of
            // firing only at the single-token positions.
            out.addAll(projectTemplatesOf(townByInvestName(InvestCompletion.projectTownName(args))));
        } else if (command.getName().equalsIgnoreCase("invest") && args.length == 1) {
            for (Town t : manager.town().towns) if (t.name.toLowerCase(Locale.ROOT).startsWith(args[0].toLowerCase(Locale.ROOT))) out.add(t.name);
            if ("info".startsWith(args[0].toLowerCase(Locale.ROOT))) out.add("info");
            if ("company".startsWith(args[0].toLowerCase(Locale.ROOT))) out.add("company");
        } else if (command.getName().equalsIgnoreCase("invest") && args.length == 2 && args[0].equalsIgnoreCase("company")
                && sender instanceof Player pl) {
            for (var c : myCompanies(pl)) if (c.name().toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))) out.add(c.name());
        } else if (command.getName().equalsIgnoreCase("invest") && args.length == 3 && args[0].equalsIgnoreCase("company")) {
            for (Town t : manager.town().towns) if (t.name.toLowerCase(Locale.ROOT).startsWith(args[2].toLowerCase(Locale.ROOT))) out.add(t.name);
        } else if (command.getName().equalsIgnoreCase("donate") && args.length == 1) {
            for (Town t : manager.town().towns) if (t.name.toLowerCase(Locale.ROOT).startsWith(args[0].toLowerCase(Locale.ROOT))) out.add(t.name);
            if ("company".startsWith(args[0].toLowerCase(Locale.ROOT))) out.add("company");
        } else if (command.getName().equalsIgnoreCase("donate") && args.length == 2 && args[0].equalsIgnoreCase("company")
                && sender instanceof Player pl) {
            for (var c : myCompanies(pl)) if (c.name().toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))) out.add(c.name());
        } else if (command.getName().equalsIgnoreCase("donate") && args.length == 3 && args[0].equalsIgnoreCase("company")) {
            for (Town t : manager.town().towns) if (t.name.toLowerCase(Locale.ROOT).startsWith(args[2].toLowerCase(Locale.ROOT))) out.add(t.name);
        }
        // §69: /property bnb <unit> completes its on|off argument.
        if (command.getName().equalsIgnoreCase("property") && args.length == 3 && args[0].equalsIgnoreCase("bnb")) {
            for (String s : List.of("on", "off")) if (s.startsWith(args[2].toLowerCase(Locale.ROOT))) out.add(s);
        }
        return out;
    }
}
