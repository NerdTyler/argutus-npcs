package com.argutus.npcs.hook;

/**
 * §39 (1.5.4, audit LOW-1) — driver adapter for the CrownHook
 * pretender sub-seam. CrownHook's base resolve() settles CONNECTED
 * on the legitimacy/exhaustion/prestige methods alone, so the
 * driver would never re-attempt a pretender seam whose manager/data
 * was still null at first resolve. This slot keeps retrying until
 * the pretender seam genuinely connects or hard-fails.
 */
public final class CrownSubSeams implements RetryableHook {

    private final CrownHook crown;

    public CrownSubSeams(CrownHook crown) { this.crown = crown; }

    @Override public String hookName() { return "ArgutusCrown-Pretender"; }

    @Override public boolean attemptConnect() { return crown.retryPretender(); }

    @Override public boolean isConnected() { return crown.pretenderConnected(); }

    @Override public boolean isHardFailed() {
        return crown.pretenderHardFailed() || crown.isHardFailed();
    }
}
