package com.argutus.npcs.hook;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

/**
 * §56 (1.5.18) — the DivinityEconomy TRANSACTION seam: the sell
 * side of the market §50 only ever read.
 *
 * ACCESS ROUTE (verified 2026-11-29 by javap against the live
 * DivinityEconomy v4.0.0 jar; the NPCs tree takes no compile
 * dependency on third-party plugins, so every call is reflective,
 * in the house hook pattern):
 *
 *   Bukkit plugin "DivinityEconomy" (the DEPlugin instance)
 *     .getMarkMan()                       → MarketManager
 *     .getItem(String name)               → MarketableMaterial (the token)
 *   token.getAllowed() / getPrice() / getQuantity() / getElasticity()
 *   token.getMaterial()                   → the Bukkit Material
 *   token.getManager()                    → MaterialManager (a TokenManager)
 *   MarketManager.getSellValue(ItemStack[]) → MaterialValueResponse
 *        — Divinity's OWN sell valuation of those stacks: the V2
 *          pricing model walks the quantity curve and the
 *          manager's sellScale is applied inside, exactly as the
 *          player Sell command is priced. We mirror nothing; we
 *          ask. Response.isSuccess() + getValue() give the result.
 *   manager.editQuantityOnTransaction(token, +qty)
 *        — registers the sale in the REAL market: the token's
 *          quantity rises by qty, so the V2 price genuinely
 *          adjusts for the next buyer (Tyler 12:40: "selling to
 *          divinity? And adjusting"). PricingModel.
 *          updatesQuantityOnTransaction() defaults true and the
 *          V2 model does not override it, so this is the same
 *          quantity edit Divinity's own Sell command performs.
 *
 * The seller here is a FACTION treasury (factions hold no Vault
 * account), so the caller credits the treasury with the returned
 * value — the mirror of Divinity's player payout (EconomyManager
 * .addCash in its Sell command).
 *
 * LIVENESS is the plugin's state, like §50's hook: absent or
 * disabled DivinityEconomy = DOWN, and the caller falls back to
 * the §51 shadow market. DivinityEconomy's files are never
 * touched — read-only data (§50) plus this in-game API only.
 */
public final class DivinityTradeHook implements RetryableHook {

    /** A token's live market state for the §56.3 guardrail anchor. */
    public record Quote(double price, int quantity, double elasticity, boolean allowed) {}

    public enum SaleStatus { SOLD, DOWN, NOT_ALLOWED, FAILED }

    /** The outcome of one sale attempt: proceeds are Divinity's own valuation, credited by the caller on SOLD only. */
    public record SaleResult(SaleStatus status, double proceeds) {
        static SaleResult of(SaleStatus s) { return new SaleResult(s, 0); }
    }

    private final Logger logger;
    private Method getMarkManM, getItemM, getSellValueM, getAllowedM, getPriceM, getQuantityM,
            getElasticityM, getMaterialM, getManagerM, editQuantityM, getValueM, isSuccessM;
    private boolean resolved;

    public DivinityTradeHook(JavaPlugin host) {
        this.logger = host.getLogger();
    }

    private Plugin divinityPlugin() {
        Plugin p = Bukkit.getPluginManager().getPlugin("DivinityEconomy");
        return p != null && p.isEnabled() ? p : null;
    }

    public boolean marketLive() { return divinityPlugin() != null; }

    /** Resolve (and cache) the reflective method set against the live plugin's classes. */
    private Object markMan() {
        Plugin p = divinityPlugin();
        if (p == null) return null;
        try {
            if (!resolved) {
                Class<?> de = p.getClass();
                getMarkManM = de.getMethod("getMarkMan");
                Object mm = getMarkManM.invoke(p);
                if (mm == null) return null;
                getItemM = mm.getClass().getMethod("getItem", String.class);
                getSellValueM = mm.getClass().getMethod("getSellValue", ItemStack[].class);
                resolved = true;
                return mm;
            }
            return getMarkManM.invoke(p);
        } catch (ReflectiveOperationException | RuntimeException e) {
            resolved = false;
            logger.warning("DivinityTradeHook: MarketManager resolution failed: " + e.getMessage());
            return null;
        }
    }

    private Object token(Object markMan, String item) {
        try {
            return getItemM.invoke(markMan, item);
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("DivinityTradeHook: getItem(" + item + ") failed: " + e.getMessage());
            return null;
        }
    }

    /** Resolve the token-side methods once, against the token's own class hierarchy. */
    private boolean tokenMethods(Object token) {
        if (getAllowedM != null) return true;
        try {
            Class<?> tc = token.getClass();
            getAllowedM = tc.getMethod("getAllowed");
            getPriceM = tc.getMethod("getPrice");
            getQuantityM = tc.getMethod("getQuantity");
            getElasticityM = tc.getMethod("getElasticity");
            getMaterialM = tc.getMethod("getMaterial");
            getManagerM = tc.getMethod("getManager");
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("DivinityTradeHook: token method resolution failed: " + e.getMessage());
            return false;
        }
    }

    /** The token's live state, or null while Divinity is down or the item has no market token. */
    public Quote quote(String item) {
        Object mm = markMan();
        if (mm == null) return null;
        Object token = token(mm, item);
        if (token == null || !tokenMethods(token)) return null;
        try {
            return new Quote(((Number) getPriceM.invoke(token)).doubleValue(),
                    ((Number) getQuantityM.invoke(token)).intValue(),
                    ((Number) getElasticityM.invoke(token)).doubleValue(),
                    Boolean.TRUE.equals(getAllowedM.invoke(token)));
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("DivinityTradeHook: quote(" + item + ") failed: " + e.getMessage());
            return null;
        }
    }

    /**
     * Sell qty units of an item into the live market at Divinity's
     * own valuation, registering the quantity change so the real
     * price adjusts. The caller credits the proceeds — nothing is
     * paid out here, and on any non-SOLD status the market is
     * untouched (valuation is read-only; the quantity edit runs
     * only after a successful valuation).
     */
    public SaleResult sell(String item, int qty) {
        if (qty <= 0) return SaleResult.of(SaleStatus.FAILED);
        Plugin p = divinityPlugin();
        if (p == null) return SaleResult.of(SaleStatus.DOWN);
        Object mm = markMan();
        if (mm == null) return SaleResult.of(SaleStatus.DOWN);
        Object token = token(mm, item);
        if (token == null || !tokenMethods(token)) return SaleResult.of(SaleStatus.NOT_ALLOWED);
        try {
            if (!Boolean.TRUE.equals(getAllowedM.invoke(token))) return SaleResult.of(SaleStatus.NOT_ALLOWED);
            Material mat = (Material) getMaterialM.invoke(token);
            if (mat == null) return SaleResult.of(SaleStatus.FAILED);
            List<ItemStack> stacks = new ArrayList<>();
            int left = qty;
            int max = Math.max(1, mat.getMaxStackSize());
            while (left > 0) {
                int chunk = Math.min(max, left);
                stacks.add(new ItemStack(mat, chunk));
                left -= chunk;
            }
            Object response = getSellValueM.invoke(mm, (Object) stacks.toArray(new ItemStack[0]));
            if (response == null) return SaleResult.of(SaleStatus.FAILED);
            if (isSuccessM == null) {
                isSuccessM = response.getClass().getMethod("isSuccess");
                getValueM = response.getClass().getMethod("getValue");
            }
            if (!Boolean.TRUE.equals(isSuccessM.invoke(response))) return SaleResult.of(SaleStatus.FAILED);
            double value = ((Number) getValueM.invoke(response)).doubleValue();
            if (value <= 0) return SaleResult.of(SaleStatus.FAILED);
            Object manager = getManagerM.invoke(token);
            if (manager == null) return SaleResult.of(SaleStatus.FAILED);
            // editQuantityOnTransaction(MarketableToken, int) is declared on TokenManager;
            // resolve it by walking the manager's hierarchy rather than naming the token class.
            if (editQuantityM == null) editQuantityM = findEditQuantity(manager.getClass());
            if (editQuantityM == null) return SaleResult.of(SaleStatus.FAILED);
            editQuantityM.invoke(manager, token, qty);
            return new SaleResult(SaleStatus.SOLD, value);
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("DivinityTradeHook: sell(" + item + ", " + qty + ") failed: " + e.getMessage());
            return SaleResult.of(SaleStatus.FAILED);
        }
    }

    /** TokenManager.editQuantityOnTransaction(MarketableToken, int) — found by walking the manager's class hierarchy. */
    private static Method findEditQuantity(Class<?> managerClass) {
        for (Class<?> c = managerClass; c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (m.getName().equals("editQuantityOnTransaction") && m.getParameterCount() == 2) {
                    m.setAccessible(true);
                    return m;
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------ RetryableHook

    @Override public String hookName() { return "DivinityEconomy-Trade"; }

    @Override public boolean attemptConnect() {
        return markMan() != null;
    }

    @Override public boolean isConnected() { return resolved && marketLive(); }

    @Override public boolean isHardFailed() { return false; }
}
