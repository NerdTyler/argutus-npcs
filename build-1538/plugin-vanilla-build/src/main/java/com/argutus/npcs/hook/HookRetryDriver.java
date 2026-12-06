package com.argutus.npcs.hook;

import com.argutus.npcs.logic.HookRetryMath;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.logging.Logger;

/**
 * §34 (1.4.2) — the ACTIVE hook retry driver. The 1.3.3 fix made hook
 * resolution lazy (transient outcomes uncached), but on a quiet server
 * nothing guaranteed a later call, so a hook that lost the enable race
 * by two seconds stayed disconnected indefinitely. This driver is the
 * guaranteed caller: starting shortly after enable, it attempts every
 * PENDING hook on an interval until each reaches a terminal state
 * (CONNECTED / FAILED / EXHAUSTED — see HookRetryMath), then cancels
 * itself. A hook that connects LATE fires the late-connect callback so
 * enable-time work that was deferred (Phase 9 seeding, faction-tier
 * recalculation) re-runs; subsystems that read available() dynamically
 * need nothing — they simply start succeeding.
 */
public final class HookRetryDriver {

    private static final class Slot {
        final RetryableHook hook;
        HookRetryMath.State state = HookRetryMath.State.PENDING;
        int attempts = 0;
        long lastAttemptTick = -1;
        Slot(RetryableHook hook) { this.hook = hook; }
    }

    private final JavaPlugin plugin;
    private final Logger logger;
    private final List<Slot> slots = new ArrayList<>();
    private final long intervalTicks;
    private final int maxAttempts;
    private final Consumer<String> onLateConnect;
    private BukkitTask task;
    private long startTick;

    /**
     * @param hooks         hooks to drive (already-connected ones are
     *                      classified terminal on the first pass and
     *                      never re-attempted)
     * @param intervalTicks attempt interval per hook (config
     *                      hooks.retry-interval-ticks, default 300 = ~15s)
     * @param maxAttempts   per-hook attempt budget before EXHAUSTED
     *                      (config hooks.retry-max-attempts, default 40
     *                      = ~10 minutes at the default interval)
     * @param onLateConnect called with the hook name when a hook that
     *                      was NOT connected at enable connects later
     */
    public HookRetryDriver(JavaPlugin plugin, List<RetryableHook> hooks, long intervalTicks,
                           int maxAttempts, Consumer<String> onLateConnect) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
        this.intervalTicks = Math.max(1, intervalTicks);
        this.maxAttempts = Math.max(1, maxAttempts);
        this.onLateConnect = onLateConnect;
        for (RetryableHook h : hooks) slots.add(new Slot(h));
    }

    /** Start the repeating task (first pass after a short delay). */
    public void start(long initialDelayTicks) {
        startTick = currentTick();
        // Pre-classify hooks already settled at enable (connected or
        // hard-failed before the driver existed): terminal, no attempt,
        // and NO late-connect callback — they were never late.
        for (Slot s : slots) {
            if (s.hook.isConnected()) s.state = HookRetryMath.State.CONNECTED;
            else if (s.hook.isHardFailed()) s.state = HookRetryMath.State.FAILED;
        }
        if (HookRetryMath.allDone(states())) { stop(); return; }
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::pass,
                Math.max(1, initialDelayTicks), intervalTicks);
    }

    private List<HookRetryMath.State> states() {
        List<HookRetryMath.State> out = new ArrayList<>();
        for (Slot s : slots) out.add(s.state);
        return out;
    }

    public void stop() {
        if (task != null) { task.cancel(); task = null; }
    }

    private long currentTick() {
        return plugin.getServer().getCurrentTick();
    }

    /** One driver pass: attempt every due PENDING hook once. */
    void pass() {
        long now = currentTick();
        for (Slot s : slots) {
            if (!HookRetryMath.attemptDue(s.state, s.lastAttemptTick, now, intervalTicks)) continue;
            s.lastAttemptTick = now;
            s.attempts++;
            boolean connected = s.hook.attemptConnect();
            HookRetryMath.State next = HookRetryMath.afterAttempt(
                    connected, s.hook.isHardFailed(), s.attempts, maxAttempts);
            if (next != s.state) {
                s.state = next;
                switch (next) {
                    case CONNECTED -> {
                        long elapsedTicks = now - startTick;
                        logger.info("Hook retry driver: " + s.hook.hookName()
                                + " connected after " + s.attempts + " attempt(s), ~"
                                + (elapsedTicks / 20) + "s after enable (late connect).");
                        if (onLateConnect != null) {
                            try { onLateConnect.accept(s.hook.hookName()); }
                            catch (RuntimeException e) {
                                logger.warning("Hook late-connect callback failed for "
                                        + s.hook.hookName() + ": " + e.getMessage());
                            }
                        }
                    }
                    case FAILED -> logger.warning("Hook retry driver: " + s.hook.hookName()
                            + " hard-failed (cached genuine failure) - driver stops retrying it.");
                    case EXHAUSTED -> logger.warning("Hook retry driver: " + s.hook.hookName()
                            + " never connected after " + s.attempts + " attempts - driver stops retrying it "
                            + "(target absent or never enabled; the hook stays off).");
                    default -> { }
                }
            }
        }
        Map<String, HookRetryMath.State> states = new LinkedHashMap<>();
        for (Slot s : slots) states.put(s.hook.hookName(), s.state);
        if (HookRetryMath.allDone(states.values())) {
            logger.info("Hook retry driver: all hooks settled " + states + " - driver done.");
            stop();
        }
        // (states map kept for the settle log line above)
    }
}
