package com.argutus.npcs.hook;

/**
 * §39 (1.5.4, audit MED-3 + MED-4) — driver adapter for the
 * FactionsHook SUB-seams (wave-2 membership/rank seam, wave-2
 * military sub-hook, tradition seam). The retry driver only ever
 * re-ran FactionsHook's base resolve(), which is already cached-ok
 * by the time a sub-seam loses its own enable race, so a sub-seam
 * failure could never heal. This adapter gives the driver a slot
 * whose attempt re-runs the sub-seam resolutions themselves; it
 * settles CONNECTED only when every sub-seam is live, and FAILED
 * only when every unresolved sub-seam has hard-failed (a genuine
 * signature failure) — transient nulls keep it PENDING.
 */
public final class FactionsSubSeams implements RetryableHook {

    private final FactionsHook factions;

    public FactionsSubSeams(FactionsHook factions) { this.factions = factions; }

    @Override public String hookName() { return "ArgutusFactions-SubSeams"; }

    @Override public boolean attemptConnect() {
        if (!factions.available()) return false;
        boolean wave2 = factions.retryWave2();
        boolean military = factions.militaryAvailable();
        boolean tradition = factions.retryTraditionSeam();
        return wave2 && military && tradition;
    }

    @Override public boolean isConnected() {
        return factions.isConnected()
                && factions.wave2Connected()
                && factions.wave2MilitaryConnected()
                && factions.traditionSeamConnected();
    }

    @Override public boolean isHardFailed() {
        if (!factions.isConnected()) return factions.isHardFailed();
        boolean wave2Done = factions.wave2Connected() || factions.wave2HardFailed();
        boolean militaryDone = factions.wave2MilitaryConnected() || factions.wave2MilitaryHardFailed();
        boolean traditionDone = factions.traditionSeamConnected() || factions.traditionSeamHardFailed();
        boolean anyFailed = factions.wave2HardFailed()
                || factions.wave2MilitaryHardFailed()
                || factions.traditionSeamHardFailed();
        return wave2Done && militaryDone && traditionDone && anyFailed;
    }
}
