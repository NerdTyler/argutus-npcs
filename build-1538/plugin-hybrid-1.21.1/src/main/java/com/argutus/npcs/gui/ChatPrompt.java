package com.argutus.npcs.gui;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * §67 (1.5.25) — the shared chat-prompt seam for GUI flows that
 * need one line of free text (a town name under §48, a project
 * rededication, a band name, a mercenary band charter). The GUI
 * asks in chat, the player's next chat line is consumed (never
 * broadcast) and handed to the callback on the main thread;
 * "cancel" abandons the prompt. One prompt per player at a time —
 * asking again replaces the old one.
 *
 * §67 addendum 5 (1.5.30, GUI-flow S-2/S-3) — the prompt is a
 * VISIBLE, EXPIRING state with a way back:
 *  - ARMED STATE IS PRINTED: the prompt footer says an answer is
 *    being waited for, how to cancel, and when it expires.
 *  - CANCEL RETURNS YOU: callers pass an onCancel that reopens
 *    the panel the player came from — cancelling used to strand
 *    the player in the world with no way back to the screen.
 *  - EXPIRY: a prompt lives {@link #TTL_MILLIS}; past that it is
 *    disarmed (a sweep tells the player it expired; a late chat
 *    line is NOT consumed). Expiry is passive by design — only an
 *    explicit cancel reopens a panel; yanking one open under a
 *    player who walked away would be its own flow bug.
 *  - REPLACEMENT SUPERSEDES: asking again replaces the pending
 *    prompt; the replaced prompt's onCancel does not run — the
 *    new prompt owns the flow and its own cancel returns the
 *    player. Quit disarms (onQuit), so nothing survives relog.
 */
public final class ChatPrompt implements Listener {
    /** How long a prompt stays armed, in milliseconds (printed on the prompt). */
    public static final long TTL_MILLIS = 60_000L;

    private record Entry(Consumer<String> callback, Runnable onCancel, long deadlineMillis) {}

    private static final Map<UUID, Entry> PENDING = new ConcurrentHashMap<>();
    private static Plugin plugin;

    public ChatPrompt(Plugin plugin) {
        ChatPrompt.plugin = plugin;
        // The expiry sweep: disarm stale prompts and tell their owners.
        plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            long now = System.currentTimeMillis();
            PENDING.entrySet().removeIf(e -> {
                if (e.getValue().deadlineMillis() > now) return false;
                var p = plugin.getServer().getPlayer(e.getKey());
                if (p != null) p.sendMessage("§7That prompt expired — nothing was entered.");
                return true;
            });
        }, 100L, 100L);
    }

    public static void ask(Player p, String prompt, Consumer<String> callback) {
        ask(p, prompt, callback, null);
    }

    /**
     * Ask with a way back: {@code onCancel} runs when the player
     * types "cancel" — callers pass the reopen of the panel the
     * prompt was launched from.
     */
    public static void ask(Player p, String prompt, Consumer<String> callback, Runnable onCancel) {
        PENDING.put(p.getUniqueId(), new Entry(callback, onCancel,
                System.currentTimeMillis() + TTL_MILLIS));
        p.closeInventory();
        p.sendMessage(prompt);
        p.sendMessage("§e⏳ Waiting for your answer — type it in chat, or §fcancel§e to abandon"
                + " (cancel returns you to the panel). This prompt expires in " + (TTL_MILLIS / 1000) + " seconds.");
    }

    public static boolean pending(Player p) { return PENDING.containsKey(p.getUniqueId()); }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(io.papermc.paper.event.player.AsyncChatEvent e) {
        Entry entry = PENDING.remove(e.getPlayer().getUniqueId());
        if (entry == null) return;
        if (entry.deadlineMillis() < System.currentTimeMillis()) {
            // Expired before this line arrived: the line is ordinary
            // chat, not an answer — do not consume it.
            if (plugin != null) plugin.getServer().getScheduler().runTask(plugin, () ->
                    e.getPlayer().sendMessage("§7That prompt expired — nothing was entered."));
            return;
        }
        e.setCancelled(true);
        String text = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(e.message()).trim();
        if (plugin != null) plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!e.getPlayer().isOnline()) return;
            if (text.equalsIgnoreCase("cancel")) {
                e.getPlayer().sendMessage("§7Cancelled.");
                if (entry.onCancel() != null) entry.onCancel().run();
                return;
            }
            entry.callback().accept(text);
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) { PENDING.remove(e.getPlayer().getUniqueId()); }
}
