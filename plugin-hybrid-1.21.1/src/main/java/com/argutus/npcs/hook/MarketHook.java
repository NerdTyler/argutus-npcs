package com.argutus.npcs.hook;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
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
public final class MarketHook {

    private final Logger logger;
    private boolean resolved;
    private boolean ok;
    private Object market;
    private Method listedM, priceM, sharesM, buyM;

    public MarketHook(Logger logger) {
        this.logger = logger;
    }

    private boolean resolve() {
        if (resolved) {
            return ok;
        }
        resolved = true;
        try {
            Plugin plugin = Bukkit.getPluginManager().getPlugin("ArgutusCompanies");
            if (plugin == null) {
                logger.info("ArgutusCompanies not present - citizen investing is OFF.");
                return false;
            }
            market = plugin.getClass().getMethod("market").invoke(plugin);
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
}
