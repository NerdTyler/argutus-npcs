package com.argutus.npcs;

import com.argutus.npcs.hook.MarketHook;
import com.argutus.npcs.logic.CitizenInvestMath;
import com.argutus.npcs.model.NpcKind;
import com.argutus.npcs.model.NpcRecord;
import com.argutus.npcs.model.NpcState;
import com.argutus.npcs.model.OwnerType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The citizen investing pass (Companies SPEC 19.15, Tyler's ruling
 * "npcs can be investors"). Runs once per daily cycle, after wages,
 * spending and tax have settled every purse for the day.
 *
 * The rule is the whole strategy, kept simple on purpose: an adult
 * citizen in good standing whose purse exceeds the savings
 * threshold may spend a fraction of the EXCESS on shares of a
 * listed company, at the published close price, through Companies'
 * own trade path (same price, same spread, same caps as any
 * player). One purchase per citizen per day, into the listing they
 * hold least of. Buy-and-hold: citizens do not sell in v1 - their
 * exit is the purse waterfall / inheritance - and dividends land
 * back in the purse at the Companies close on the purse seam.
 * Config lives under `citizen-investing:` in this plugin.
 */
public final class CitizenInvestor {

    private final NpcManager mgr;
    private final MarketHook market;

    public CitizenInvestor(NpcManager mgr) {
        this.mgr = mgr;
        this.market = new MarketHook(mgr.plugin().getLogger());
    }

    /** §34 (1.4.2): the market hook, exposed for the retry driver. */
    public MarketHook market() { return market; }

    private boolean enabled() {
        return mgr.plugin().getConfig().getBoolean("citizen-investing.enabled", true);
    }

    private double cfg(String k, double d) {
        return mgr.plugin().getConfig().getDouble("citizen-investing." + k, d);
    }

    private int cfgi(String k, int d) {
        return mgr.plugin().getConfig().getInt("citizen-investing." + k, d);
    }

    public void dailyPass() {
        if (!enabled() || !market.available()) {
            return;
        }
        List<UUID> listed = market.listedCompanyIds();
        if (listed.isEmpty()) {
            return;
        }
        double threshold = cfg("min-purse", 500);
        double fraction = cfg("invest-fraction-of-excess", 0.25);
        double spread = cfg("spread-percent", 5);
        int maxShares = cfgi("max-shares-per-day", 25);
        int buyers = 0;
        int sharesTotal = 0;
        for (NpcRecord r : new ArrayList<>(mgr.records())) {
            if (r.kind() != NpcKind.CITIZEN || r.state() != NpcState.ACTIVE) {
                continue;
            }
            if (r.ownerType() == OwnerType.BAND) {
                continue; // band soldiers run on the mercenary cycle, like their wages
            }
            if (mgr.isChild(r)) {
                continue; // children do not invest; their purse is spoken for
            }
            double budget = CitizenInvestMath.investBudget(r.purseBalance(), threshold, fraction);
            if (budget <= 0) {
                continue;
            }
            Map<UUID, Integer> held = new HashMap<>();
            for (UUID id : listed) {
                held.put(id, market.citizenShares(r.id(), id));
            }
            for (UUID target : CitizenInvestMath.targetOrder(listed, held)) {
                double price = market.marketPrice(target);
                if (price <= 0) {
                    continue;
                }
                int want = Math.min(maxShares, CitizenInvestMath.sharesFor(budget, price, spread));
                if (want <= 0) {
                    continue;
                }
                if (market.citizenBuy(r.id(), target, want) == null) {
                    buyers++;
                    sharesTotal += want;
                    break; // one purchase per citizen per day
                }
            }
        }
        if (buyers > 0) {
            mgr.plugin().getLogger().info("Citizen investing: " + buyers
                    + " citizen(s) bought " + sharesTotal + " share(s) at the close price.");
        }
    }
}
