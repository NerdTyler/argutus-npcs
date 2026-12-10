package com.argutus.npcs.hook;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Reflective hook into ArgutusCompanies' stock market (softdepend),
 * house pattern - the citizen investor's side of Companies SPEC
 * 19.15. NPCs owns the citizen and the purse; Companies owns the
 * registry and the trade. Calls land on MarketManager's public
 * citizen API, which runs the SAME core trade path as every other
 * holder - same close price, same spread burned, same daily cap,
 * same redemption floor. There is no citizen lane.
 *   ArgutusCompanies#market() -> MarketManager
 *   listedCompanyIds() -> List&lt;UUID&gt;
 *   marketPrice(UUID) -> double
 *   citizenShares(UUID citizenId, UUID companyId) -> int
 *   citizenBuy(UUID, UUID, int) -> String (null = success)
 *
 * If Companies is absent: citizen investing is OFF and the rest of
 * ArgutusNpcs is unaffected.
 */
public final class MarketHook implements RetryableHook {

    private final Logger logger;
    private boolean resolved;
    private boolean ok;
    private boolean absentWarned, notReadyWarned, nullMarketWarned;
    private Object market;
    private Method listedM, priceM, sharesM, buyM;

    public MarketHook(Logger logger) {
        this.logger = logger;
    }

    private boolean resolve() {
        if (resolved) {
            return ok;
        }
        // §34 (1.4.2): unified semantics — transient outcomes (absent /
        // not yet enabled, or a null market() from the enable race)
        // never cached; genuine failure against enabled Companies cached.
        Plugin plugin = Bukkit.getPluginManager().getPlugin("ArgutusCompanies");
        if (plugin == null) {
            if (!absentWarned) { absentWarned = true; logger.info("ArgutusCompanies not present (yet) - citizen investing is OFF."); }
            return false;
        }
        if (!plugin.isEnabled()) {
            if (!notReadyWarned) { notReadyWarned = true; logger.info("ArgutusCompanies present but not enabled yet - market hook will retry."); }
            return false;
        }
        try {
            Object mkt = plugin.getClass().getMethod("market").invoke(plugin);
            if (mkt == null) {
                // §39 (1.5.4, audit MED-1): Companies is ENABLED but its
                // market is not built yet — the enable race the §34 header
                // always said must never be cached. TRANSIENT: return
                // false WITHOUT setting resolved, so the next call (or
                // the retry driver) retries. Pre-1.5.4 this latched
                // FAILED-terminal and citizen investing died silently.
                if (!nullMarketWarned) {
                    nullMarketWarned = true;
                    logger.info("ArgutusCompanies enabled but market() returned null (market not built yet) - market hook will retry.");
                }
                return false;
            }
            market = mkt;
            resolved = true;
            Class<?> mc = market.getClass();
            listedM = mc.getMethod("listedCompanyIds");
            priceM = mc.getMethod("marketPrice", UUID.class);
            sharesM = mc.getMethod("citizenShares", UUID.class, UUID.class);
            buyM = mc.getMethod("citizenBuy", UUID.class, UUID.class, int.class);
            ok = true;
            logger.info("ArgutusCompanies market hooked - citizen investors live (SPEC 19.15).");
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("ArgutusCompanies market hook failed (" + e.getMessage()
                    + ") - citizen investing OFF.");
            ok = false;
            return false;
        }
    }

    public boolean available() {
        return resolve();
    }

    @Override public String hookName() { return "ArgutusCompanies-Market"; }
    @Override public boolean attemptConnect() { return available(); }
    @Override public boolean isConnected() { return resolved && ok; }
    @Override public boolean isHardFailed() { return resolved && !ok; }

    @SuppressWarnings("unchecked")
    public List<UUID> listedCompanyIds() {
        if (!resolve()) {
            return List.of();
        }
        try {
            return new ArrayList<>((List<UUID>) listedM.invoke(market));
        } catch (ReflectiveOperationException e) {
            return List.of();
        }
    }

    /** The published close price, 0 when unlisted/unknown/unavailable. */
    public double marketPrice(UUID companyId) {
        if (!resolve() || companyId == null) {
            return 0;
        }
        try {
            return ((Number) priceM.invoke(market, companyId)).doubleValue();
        } catch (ReflectiveOperationException e) {
            return 0;
        }
    }

    public int citizenShares(UUID citizenId, UUID companyId) {
        if (!resolve() || citizenId == null || companyId == null) {
            return 0;
        }
        try {
            return ((Number) sharesM.invoke(market, citizenId, companyId)).intValue();
        } catch (ReflectiveOperationException e) {
            return 0;
        }
    }

    /** Null on success; an error string otherwise (Companies' house style). */
    public String citizenBuy(UUID citizenId, UUID companyId, int shares) {
        if (!resolve()) {
            return "The stock market is unavailable.";
        }
        try {
            return (String) buyM.invoke(market, citizenId, companyId, shares);
        } catch (ReflectiveOperationException e) {
            return "The stock market call failed.";
        }
    }

    // ------------------------------------------------------------ §92 governance seam (Companies 1.3.21)
    // Resolved SEPARATELY (the stampDelivery pattern): a pre-1.3.21
    // Companies jar keeps citizen investing and loses only governance
    // acts, never the whole hook. Holdings reads use the public
    // freshListing surface that predates 1.3.21.
    private boolean govResolved;
    private Method freshListingM, companyBuyM, factionBuyM, installCeoM, poisonPillM,
            setPayoutM, setParentM;

    private boolean resolveGovernance() {
        if (!resolve()) return false;
        if (!govResolved) {
            govResolved = true;
            Class<?> mc = market.getClass();
            try { freshListingM = mc.getMethod("freshListing", UUID.class); }
            catch (ReflectiveOperationException e) { freshListingM = null; }
            try { companyBuyM = mc.getMethod("companyBuy", UUID.class, UUID.class, int.class); }
            catch (ReflectiveOperationException e) { companyBuyM = null; }
            try { factionBuyM = mc.getMethod("factionBuy", UUID.class, UUID.class, int.class); }
            catch (ReflectiveOperationException e) { factionBuyM = null; }
            try { installCeoM = mc.getMethod("governanceInstallCeo", UUID.class, UUID.class,
                    boolean.class, String.class); }
            catch (ReflectiveOperationException e) { installCeoM = null; }
            try { poisonPillM = mc.getMethod("poisonPillDilute", UUID.class, String.class, double.class); }
            catch (ReflectiveOperationException e) { poisonPillM = null; }
            try { setPayoutM = mc.getMethod("setPayoutRatioSystem", UUID.class, double.class); }
            catch (ReflectiveOperationException e) { setPayoutM = null; }
            try { setParentM = mc.getMethod("setParentCompanySystem", UUID.class, UUID.class); }
            catch (ReflectiveOperationException e) { setParentM = null; }
            if (companyBuyM == null)
                logger.info("ArgutusCompanies predates 1.3.21 (no section 23 governance seam) - shareholder acts read-only.");
        }
        return freshListingM != null;
    }

    public boolean governanceAvailable() {
        return resolveGovernance() && companyBuyM != null;
    }

    private Object listingOf(UUID companyId) {
        if (!resolveGovernance() || companyId == null) return null;
        try { return freshListingM.invoke(market, companyId); }
        catch (ReflectiveOperationException e) { return null; }
    }

    /** Free holdings snapshot: holder key ("PLAYER:/COMPANY:/FACTION:/CITIZEN:<uuid>") -> shares. */
    @SuppressWarnings("unchecked")
    public Map<String, Integer> holdings(UUID companyId) {
        Object l = listingOf(companyId);
        if (l == null) return Map.of();
        try {
            Object listed = l.getClass().getMethod("listed").invoke(l);
            if (!Boolean.TRUE.equals(listed)) return Map.of();
            Map<String, Integer> h = (Map<String, Integer>) l.getClass().getMethod("holdings").invoke(l);
            return new java.util.LinkedHashMap<>(h);
        } catch (ReflectiveOperationException e) { return Map.of(); }
    }

    public int outstanding(UUID companyId) {
        Object l = listingOf(companyId);
        if (l == null) return 0;
        try { return ((Number) l.getClass().getMethod("outstanding").invoke(l)).intValue(); }
        catch (ReflectiveOperationException e) { return 0; }
    }

    public double payoutRatio(UUID companyId) {
        Object l = listingOf(companyId);
        if (l == null) return 0;
        try { return ((Number) l.getClass().getMethod("payoutRatio").invoke(l)).doubleValue(); }
        catch (ReflectiveOperationException e) { return 0; }
    }

    public boolean isListed(UUID companyId) {
        Object l = listingOf(companyId);
        if (l == null) return false;
        try { return Boolean.TRUE.equals(l.getClass().getMethod("listed").invoke(l)); }
        catch (ReflectiveOperationException e) { return false; }
    }

    private String govAct(Method m, Object... args) {
        if (!resolveGovernance() || m == null) return "The Companies governance seam is unavailable (needs 1.3.21).";
        try { return (String) m.invoke(market, args); }
        catch (ReflectiveOperationException e) { return "The governance call failed."; }
    }

    /** A company holder accumulates (hostile takeover rail). Null = success. */
    public String companyBuy(UUID buyerCompanyId, UUID targetId, int shares) {
        return govAct(companyBuyM, buyerCompanyId, targetId, shares);
    }

    /** The state takes its golden share. Null = success. */
    public String factionBuy(UUID factionId, UUID targetId, int shares) {
        return govAct(factionBuyM, factionId, targetId, shares);
    }

    public String governanceInstallCeo(UUID targetId, UUID appointee, boolean stateApproved, String reason) {
        return govAct(installCeoM, targetId, appointee, stateApproved, reason);
    }

    /** Poison-pill dilution; returns shares issued (0 = pill could not fire). */
    public int poisonPillDilute(UUID targetId, String raiderKey, double dilutionFraction) {
        if (!resolveGovernance() || poisonPillM == null) return 0;
        try { return ((Number) poisonPillM.invoke(market, targetId, raiderKey, dilutionFraction)).intValue(); }
        catch (ReflectiveOperationException e) { return 0; }
    }

    public String setPayoutRatioSystem(UUID targetId, double ratio) {
        return govAct(setPayoutM, targetId, ratio);
    }

    public String setParentCompanySystem(UUID targetId, UUID parentId) {
        return govAct(setParentM, targetId, parentId);
    }
}
