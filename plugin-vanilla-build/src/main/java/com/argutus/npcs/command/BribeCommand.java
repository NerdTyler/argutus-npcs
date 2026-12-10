package com.argutus.npcs.command;

import com.argutus.npcs.NpcManager;
import com.argutus.npcs.gui.BribeHub;
import com.argutus.npcs.logic.BribeMath;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/**
 * §89.9 (1.5.51) — /bribe text parity for the BribeHub GUI. Same manager
 * calls, same confirmation law: an offer names official, favour, price,
 * and exposure risk before coin moves (add "confirm" to send it).
 */
public final class BribeCommand implements CommandExecutor, TabCompleter {
    private final BribeHub hub;
    private final NpcManager manager;

    public BribeCommand(BribeHub hub, NpcManager manager) {
        this.hub = hub;
        this.manager = manager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
        if (args.length == 0) { hub.openMain(p); return true; }
        switch (args[0].toLowerCase()) {
            case "officials" -> {
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                if (f == null) { p.sendMessage("You are in no faction."); return true; }
                p.sendMessage("Officials in " + f.name() + " (rumour-tier hints only):");
                for (String[] o : manager.bribeOfficials(f))
                    p.sendMessage("  " + o[1] + " — " + o[2] + " · " + BribeMath.susceptibilityHint(BribeMath.susceptibility(o[3])));
            }
            case "favours" -> {
                p.sendMessage("Favours a bribe can buy (base prices; asking price scales with power, susceptibility, legitimacy):");
                BribeMath.favours().forEach((k, v) -> p.sendMessage("  " + k + " — " + (long) v.doubleValue() + " coin"));
                p.sendMessage("A bribe buys a decision, never a government type, referendum outcome, or rival deletion.");
            }
            case "offers" -> manager.bribeOfferLines(p).forEach(p::sendMessage);
            case "ledger" -> manager.bribeLedgerLines(p).forEach(p::sendMessage);
            case "accept", "decline", "report" -> {
                if (args.length < 2) { p.sendMessage("Usage: /bribe " + args[0] + " <id>"); return true; }
                String err = manager.answerBribe(p, args[1], args[0]);
                p.sendMessage(err == null ? "Done: " + args[0] + "." : err);
            }
            default -> {
                // /bribe <official> <favour> [amount] [confirm]
                if (args.length < 2) {
                    p.sendMessage("Usage: /bribe [officials|favours|offers|ledger|accept|decline|report <id>|<official> <favour> [amount] confirm]");
                    return true;
                }
                String official = args[0];
                String favour = args[1].toLowerCase();
                double amount = 0;
                boolean confirm = false;
                for (int i = 2; i < args.length; i++) {
                    if (args[i].equalsIgnoreCase("confirm")) confirm = true;
                    else try { amount = Double.parseDouble(args[i]); } catch (NumberFormatException ignored) {}
                }
                if (!confirm) {
                    p.sendMessage("Offer to " + official + " for " + favour + " at "
                            + (amount > 0 ? (long) amount + " coin" : "the asking price")
                            + ", paid from your company treasury. Exposure: daily discovery rolls; "
                            + "a scandal names your company, you, and the official, and costs legitimacy. "
                            + "Re-run with 'confirm' to send it.");
                    return true;
                }
                String err = manager.offerBribe(p, official, favour, amount);
                p.sendMessage(err == null ? "Offer made to " + official + " for " + favour + "." : err);
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            out.addAll(List.of("officials", "favours", "offers", "ledger", "accept", "decline", "report"));
            if (sender instanceof Player p && manager.factions().available()) {
                var f = manager.factions().factionOf(p.getUniqueId());
                if (f != null) for (String[] o : manager.bribeOfficials(f)) out.add(o[1]);
            }
        } else if (args.length == 2) {
            out.addAll(BribeMath.favours().keySet());
        }
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase();
        out.removeIf(s -> !s.toLowerCase().startsWith(last));
        return out;
    }
}
