package com.argutus.npcs.hook;

import com.argutus.npcs.logic.DeliveryGuard;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Reflective hook into ArgutusCompanies (softdepend), house pattern.
 * NPC companies are REAL Companies records: the CEO is an NPC citizen's
 * record UUID and founding goes through CompanyManager#createCompanyOffline,
 * the same offline founding path RCON/admin flows use. Contracts are
 * created by constructing Companies' public Contract model and inserting
 * it into the manager's contract map with escrow withdrawn up front —
 * the one place a Player actor does not exist for Companies' own
 * postContract(Player,...) flow (documented deviation, SPEC §18).
 *
 * If Companies is absent: no NPC companies, no flavor contracts; the
 * rest of ArgutusNpcs is unaffected.
 */
public final class CompaniesHook implements RetryableHook {

    public record CompanyInfo(UUID id, String name, UUID ceo, String industry, double treasury, int memberCount,
                              String hqClaimKey) {
        /** Pre-§71 shape: no HQ claim key read (reads as homeless). */
        public CompanyInfo(UUID id, String name, UUID ceo, String industry, double treasury, int memberCount) {
            this(id, name, ceo, industry, treasury, memberCount, null);
        }
    }

    public record ContractInfo(UUID id, String posterType, UUID posterId, String kind, String item,
                               int amount, int delivered, double reward, String state,
                               UUID acceptorCompany, long createdAt, long expiresAt, String description,
                               String deliveryPoint) {
        /** Pre-§70 shape: no delivery point read (reads as unstamped). */
        public ContractInfo(UUID id, String posterType, UUID posterId, String kind, String item,
                            int amount, int delivered, double reward, String state,
                            UUID acceptorCompany, long createdAt, long expiresAt, String description) {
            this(id, posterType, posterId, kind, item, amount, delivered, reward, state,
                    acceptorCompany, createdAt, expiresAt, description, null);
        }
    }

    private final Logger logger;
    private boolean resolved;
    private boolean ok;
    private Object manager;
    private Method createOffline, companyOfM, byIdM, companiesM, contractsM, disbandM, saveM;
    private Method cId, cName, cCeo, cIndustry, cSetIndustry, cTreasury, cTreasuryDeposit, cTreasuryWithdraw,
            cEmployees, cMemberCount, cSetHome;
    private Method ctState, ctSetState, ctSetDelivered, ctSetAcceptorCompany, ctSetAcceptedAt;
    private Method ctAmount, ctReward, ctAcceptorCompany;
    private Method ctStampDelivery; // §67 (1.5.25): Companies 1.3.4 delivery rail — resolved SEPARATELY (see stampMethod)
    private boolean stampResolved;
    private Method stateLevyM, companyHqClaimKeyM, cHqClaimKey; // §71 (1.5.34): Companies 1.3.14 donation seams — resolved SEPARATELY
    private boolean donationResolved;
    private Method hqLawVerdictM; // §80 (1.5.39): Companies 1.3.17 HQ-law seam — resolved SEPARATELY
    private boolean hqLawResolved;
    private Class<?> contractClass, posterTypeClass, kindClass, stateClass;
    private Constructor<?> contractCtor;

    public CompaniesHook(Logger logger) { this.logger = logger; }

    private boolean absentWarned;
    private boolean notReadyWarned;

    private boolean resolve() {
        if (resolved) return ok;
        try {
            Plugin plugin = Bukkit.getPluginManager().getPlugin("ArgutusCompanies");
            if (plugin == null) {
                // Transient (plugin load order) until proven absent: do NOT
                // cache this outcome - a later call must retry. Log once only.
                if (!absentWarned) {
                    absentWarned = true;
                    logger.info("ArgutusCompanies not present (yet) - NPC companies and flavor contracts are OFF.");
                }
                return false;
            }
            // Load-order race: Companies may be loaded but not yet enabled, so
            // its manager (created in onEnable) is still null. TRANSIENT, not a
            // failure - return false WITHOUT setting resolved so the next call
            // retries. (1.3.3 fix, same pattern as FactionsHook.)
            Object mgrObj = plugin.isEnabled() ? plugin.getClass().getMethod("manager").invoke(plugin) : null;
            if (mgrObj == null) {
                if (!notReadyWarned) {
                    notReadyWarned = true;
                    logger.info("ArgutusCompanies present but not enabled yet - companies hook will retry.");
                }
                return false;
            }
            manager = mgrObj;
            Class<?> mgr = manager.getClass();
            createOffline = mgr.getMethod("createCompanyOffline", UUID.class, String.class);
            companyOfM = mgr.getMethod("companyOf", UUID.class);
            byIdM = mgr.getMethod("byId", UUID.class);
            companiesM = mgr.getMethod("companies");
            contractsM = mgr.getMethod("contracts");
            disbandM = mgr.getMethod("disbandCompany", Class.forName("com.argutus.companies.model.Company"), String.class, String.class);
            saveM = mgr.getMethod("save");
            Class<?> companyClass = Class.forName("com.argutus.companies.model.Company");
            cId = companyClass.getMethod("id");
            cName = companyClass.getMethod("name");
            cCeo = companyClass.getMethod("ceo");
            cIndustry = companyClass.getMethod("industry");
            cSetIndustry = companyClass.getMethod("setIndustry", String.class);
            cTreasury = companyClass.getMethod("treasury");
            cTreasuryDeposit = companyClass.getMethod("treasuryDeposit", double.class);
            cTreasuryWithdraw = companyClass.getMethod("treasuryWithdraw", double.class);
            cEmployees = companyClass.getMethod("employees");
            cMemberCount = companyClass.getMethod("memberCount");
            cSetHome = companyClass.getMethod("setHome", String.class, double.class, double.class, double.class, float.class, float.class);
            contractClass = Class.forName("com.argutus.companies.model.Contract");
            posterTypeClass = Class.forName("com.argutus.companies.model.Contract$PosterType");
            kindClass = Class.forName("com.argutus.companies.model.Contract$Kind");
            stateClass = Class.forName("com.argutus.companies.model.Contract$State");
            contractCtor = contractClass.getConstructor(UUID.class, posterTypeClass, UUID.class, String.class, String.class,
                    kindClass, String.class, int.class, String.class, double.class, boolean.class, long.class, long.class);
            ctState = contractClass.getMethod("state");
            ctSetState = contractClass.getMethod("setState", stateClass);
            ctSetDelivered = contractClass.getMethod("setDelivered", int.class);
            ctSetAcceptorCompany = contractClass.getMethod("setAcceptorCompany", UUID.class);
            ctSetAcceptedAt = contractClass.getMethod("setAcceptedAt", long.class);
            ctAmount = contractClass.getMethod("amount");
            ctReward = contractClass.getMethod("reward");
            ctAcceptorCompany = contractClass.getMethod("acceptorCompany");
            resolved = true;
            ok = true;
            logger.info("ArgutusCompanies hooked - NPC companies and contracts live.");
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            // Genuine failure with a non-null manager in hand (real signature
            // problem) - this outcome IS cached.
            logger.warning("ArgutusCompanies hook failed (" + e.getMessage() + ") - NPC companies OFF.");
            resolved = true;
            ok = false;
            return false;
        }
    }

    public boolean available() { return resolve(); }

    // §34 (1.4.2): RetryableHook — same lazy semantics as FactionsHook.
    @Override public String hookName() { return "ArgutusCompanies"; }
    @Override public boolean attemptConnect() { return available(); }
    @Override public boolean isConnected() { return resolved && ok; }
    @Override public boolean isHardFailed() { return resolved && !ok; }

    private CompanyInfo info(Object co) {
        if (co == null) return null;
        try {
            return new CompanyInfo((UUID) cId.invoke(co), (String) cName.invoke(co), (UUID) cCeo.invoke(co),
                    (String) cIndustry.invoke(co), ((Number) cTreasury.invoke(co)).doubleValue(),
                    ((Number) cMemberCount.invoke(co)).intValue(), hqClaimKeyOf(co));
        } catch (ReflectiveOperationException e) { return null; }
    }

    // ------------------------------------------------------------ §71 donation seams (Companies 1.3.14)

    /**
     * §71: resolve the 1.3.14 donation seams in their OWN try/catch
     * (the stampDelivery pattern) — a pre-1.3.14 jar must never
     * hard-fail the whole hook; missing seams read as homeless /
     * levy-refused, never as a hook failure.
     */
    private boolean resolveDonation() {
        if (!resolve()) return false;
        if (!donationResolved) {
            donationResolved = true;
            try { stateLevyM = manager.getClass().getMethod("stateLevy", UUID.class, String.class, double.class); }
            catch (ReflectiveOperationException e) { stateLevyM = null; }
            try { companyHqClaimKeyM = manager.getClass().getMethod("companyHqClaimKey", UUID.class); }
            catch (ReflectiveOperationException e) { companyHqClaimKeyM = null; }
            try { cHqClaimKey = Class.forName("com.argutus.companies.model.Company").getMethod("hqClaimKey"); }
            catch (ReflectiveOperationException e) { cHqClaimKey = null; }
            if (stateLevyM == null || companyHqClaimKeyM == null)
                logger.info("ArgutusCompanies predates 1.3.14 (no §71 donation seams) — company donations run voluntary-only.");
        }
        return true;
    }

    private String hqClaimKeyOf(Object co) {
        if (!resolveDonation() || co == null) return null;
        try {
            if (cHqClaimKey != null) {
                Object v = cHqClaimKey.invoke(co);
                return v == null ? null : String.valueOf(v);
            }
            if (companyHqClaimKeyM != null) {
                Object v = companyHqClaimKeyM.invoke(manager, cId.invoke(co));
                return v == null ? null : String.valueOf(v);
            }
        } catch (ReflectiveOperationException ignored) {}
        return null;
    }

    /** §71: a company's HQ claim key ("world:x:z"), or null when it has none (homeless for §71). */
    public String companyHqClaimKey(UUID companyId) {
        if (!resolveDonation() || companyId == null) return null;
        try {
            Object co = byIdM.invoke(manager, companyId);
            if (co != null) return hqClaimKeyOf(co);
            if (companyHqClaimKeyM != null) {
                Object v = companyHqClaimKeyM.invoke(manager, companyId);
                return v == null ? null : String.valueOf(v);
            }
        } catch (ReflectiveOperationException ignored) {}
        return null;
    }

    /**
     * §71: the Companies state-levy seam — withdraws an assessed
     * amount honouring ONLY collective/technocracy (Companies
     * enforces the gate). False ⇒ nothing moved (old jar, wrong
     * government, or uncovered amount).
     */
    public boolean stateLevy(UUID companyId, String governmentId, double amount) {
        if (!resolveDonation() || stateLevyM == null || companyId == null || amount <= 0) return false;
        try {
            Object r = stateLevyM.invoke(manager, companyId, governmentId, amount);
            return r instanceof Boolean b && b;
        } catch (ReflectiveOperationException e) { return false; }
    }

    /**
     * §80 (1.5.39): the Companies 1.3.17 HQ-law seam, resolved in its
     * OWN try/catch like the §71 seams — a pre-1.3.17 Companies jar
     * simply has no placement law to consult, and site builds proceed
     * ungated (fail-soft) rather than hard-failing the hook.
     */
    private boolean resolveHqLaw() {
        if (!resolve()) return false;
        if (!hqLawResolved) {
            hqLawResolved = true;
            try { hqLawVerdictM = manager.getClass().getMethod("hqLawVerdict", UUID.class); }
            catch (ReflectiveOperationException e) { hqLawVerdictM = null; }
            if (hqLawVerdictM == null)
                logger.info("ArgutusCompanies predates 1.3.17 (no §80 HQ-law seam) — industry sites build ungated.");
        }
        return hqLawVerdictM != null;
    }

    /**
     * §80: Companies' standing verdict over a company's current HQ
     * (SPEC Companies §21). Returns null when the HQ is lawful (or the
     * seam is absent — pre-1.3.17 jar), else the refusal text.
     */
    public String hqLawVerdict(UUID companyId) {
        if (!resolveHqLaw() || companyId == null) return null;
        try {
            Object v = hqLawVerdictM.invoke(manager, companyId);
            return v == null ? null : String.valueOf(v);
        } catch (ReflectiveOperationException e) { return null; }
    }

    public CompanyInfo companyOf(UUID member) {
        if (!resolve()) return null;
        try { return info(companyOfM.invoke(manager, member)); }
        catch (ReflectiveOperationException e) { return null; }
    }

    public CompanyInfo byId(UUID id) {
        if (!resolve() || id == null) return null;
        try { return info(byIdM.invoke(manager, id)); }
        catch (ReflectiveOperationException e) { return null; }
    }

    public List<CompanyInfo> allCompanies() {
        List<CompanyInfo> out = new ArrayList<>();
        if (!resolve()) return out;
        try {
            Map<?, ?> map = (Map<?, ?>) companiesM.invoke(manager);
            for (Object co : map.values()) {
                CompanyInfo i = info(co);
                if (i != null) out.add(i);
            }
        } catch (ReflectiveOperationException ignored) {}
        return out;
    }

    /** Found a real Companies record with an NPC citizen UUID as CEO. Returns null on success, else the error. */
    public String foundNpcCompany(UUID ceoNpcId, String name, String industry,
                                  String homeWorld, double hx, double hy, double hz) {
        if (!resolve()) return "ArgutusCompanies not available";
        try {
            Object err = createOffline.invoke(manager, ceoNpcId, name);
            if (err != null) return String.valueOf(err);
            Object co = companyOfM.invoke(manager, ceoNpcId);
            if (co == null) return "company not found after founding";
            if (industry != null) cSetIndustry.invoke(co, industry);
            if (homeWorld != null && !homeWorld.isBlank()) cSetHome.invoke(co, homeWorld, hx, hy, hz, 0f, 0f);
            saveM.invoke(manager);
            return null;
        } catch (ReflectiveOperationException e) { return "hook failure: " + e.getMessage(); }
    }

    public boolean companyTreasuryDeposit(UUID companyId, double amount) {
        if (!resolve() || amount <= 0) return false;
        try {
            Object co = byIdM.invoke(manager, companyId);
            if (co == null) return false;
            Object r = cTreasuryDeposit.invoke(co, amount);
            saveM.invoke(manager);
            return !(r instanceof Boolean b) || b;
        } catch (ReflectiveOperationException e) { return false; }
    }

    public boolean companyTreasuryWithdraw(UUID companyId, double amount) {
        if (!resolve() || amount <= 0) return false;
        try {
            Object co = byIdM.invoke(manager, companyId);
            if (co == null) return false;
            Object r = cTreasuryWithdraw.invoke(co, amount);
            if (r instanceof Boolean b && !b) return false;
            saveM.invoke(manager);
            return true;
        } catch (ReflectiveOperationException e) { return false; }
    }

    /** Add an NPC worker UUID to a company's employee roster (Companies stores members by UUID). */
    public boolean addEmployee(UUID companyId, UUID npcId) {
        if (!resolve()) return false;
        try {
            Object co = byIdM.invoke(manager, companyId);
            if (co == null) return false;
            @SuppressWarnings("unchecked")
            Map<UUID, Long> employees = (Map<UUID, Long>) cEmployees.invoke(co);
            employees.put(npcId, System.currentTimeMillis());
            // membership index lives in the manager; founding CEO is indexed by createCompanyOffline.
            // Employee NPCs are tracked authoritatively in ArgutusNpcs' own records; the roster entry
            // here is Companies-side visibility (documented deviation, SPEC §18).
            saveM.invoke(manager);
            return true;
        } catch (ReflectiveOperationException e) { return false; }
    }

    /**
     * §76 (1.5.38): the mirror of {@link #addEmployee} — remove an NPC
     * worker UUID from a company's employee roster (the player-company
     * door's release path). Same documented deviation shape: the
     * record's ownership in ArgutusNpcs is authoritative; this roster
     * entry is Companies-side visibility, so the release removes it
     * exactly where the hire put it.
     */
    public boolean removeEmployee(UUID companyId, UUID npcId) {
        if (!resolve()) return false;
        try {
            Object co = byIdM.invoke(manager, companyId);
            if (co == null) return false;
            @SuppressWarnings("unchecked")
            Map<UUID, Long> employees = (Map<UUID, Long>) cEmployees.invoke(co);
            employees.remove(npcId);
            saveM.invoke(manager);
            return true;
        } catch (ReflectiveOperationException e) { return false; }
    }

    /**
     * §78 (1.5.38): when an NPC employee was hired into a company —
     * the roster value {@link #addEmployee} stamps (epoch millis),
     * or 0 when the roster holds no stamp for them. The player-company
     * Director sheds most-recently-hired first and reads the order
     * here; no other hook surface exposes the roster's stamps.
     */
    public long employeeHiredAt(UUID companyId, UUID npcId) {
        if (!resolve()) return 0;
        try {
            Object co = byIdM.invoke(manager, companyId);
            if (co == null) return 0;
            @SuppressWarnings("unchecked")
            Map<UUID, Long> employees = (Map<UUID, Long>) cEmployees.invoke(co);
            Long at = employees.get(npcId);
            return at == null ? 0L : at;
        } catch (ReflectiveOperationException e) { return 0; }
    }

    public boolean disband(UUID companyId, String how) {        if (!resolve()) return false;
        try {
            Object co = byIdM.invoke(manager, companyId);
            if (co == null) return false;
            disbandM.invoke(manager, co, how, "ArgutusNpcs");
            return true;
        } catch (ReflectiveOperationException e) { return false; }
    }

    /**
     * Post a DELIVERY contract directly into Companies' board. Escrow must
     * already have been withdrawn by the caller from the poster's treasury.
     * posterType: "FACTION" or "COMPANY".
     */
    public UUID postDeliveryContract(String posterType, UUID posterId, String posterName, String posterGov,
                                     String item, int amount, String description, double reward, long expiryHours) {
        if (!resolve()) return null;
        try {
            Object pt = Enum.valueOf((Class<Enum>) posterTypeClass, posterType);
            Object kind = Enum.valueOf((Class<Enum>) kindClass, "DELIVERY");
            long now = System.currentTimeMillis();
            Object ct = contractCtor.newInstance(UUID.randomUUID(), pt, posterId, posterName, posterGov,
                    kind, item, amount, description, reward, true, now, now + expiryHours * 3_600_000L);
            @SuppressWarnings("unchecked")
            Map<UUID, Object> map = (Map<UUID, Object>) contractsM.invoke(manager);
            map.put((UUID) contractClass.getMethod("id").invoke(ct), ct);
            saveM.invoke(manager);
            return (UUID) contractClass.getMethod("id").invoke(ct);
        } catch (ReflectiveOperationException e) {
            logger.warning("postDeliveryContract failed: " + e.getMessage());
            return null;
        }
    }

    /**
     * §M/IA-1 (1.5.36, N-1): post a SERVICE contract — the objective-quest
     * kind. Mirrors postDeliveryContract exactly (same ctor / insert /
     * save pattern); escrow must already have been withdrawn by the
     * caller from the poster's treasury, as on the delivery rail.
     * Item/amount are the ctor's neutral values ("" / 0): a SERVICE
     * contract's objective lives in the judging module's records,
     * keyed by the returned contract id.
     */
    public UUID postServiceContract(String posterType, UUID posterId, String posterName, String posterGov,
                                    String description, double reward, long expiryHours) {
        if (!resolve()) return null;
        try {
            Object pt = Enum.valueOf((Class<Enum>) posterTypeClass, posterType);
            Object kind = Enum.valueOf((Class<Enum>) kindClass, "SERVICE");
            long now = System.currentTimeMillis();
            Object ct = contractCtor.newInstance(UUID.randomUUID(), pt, posterId, posterName, posterGov,
                    kind, "", 0, description, reward, true, now, now + expiryHours * 3_600_000L);
            @SuppressWarnings("unchecked")
            Map<UUID, Object> map = (Map<UUID, Object>) contractsM.invoke(manager);
            map.put((UUID) contractClass.getMethod("id").invoke(ct), ct);
            saveM.invoke(manager);
            return (UUID) contractClass.getMethod("id").invoke(ct);
        } catch (ReflectiveOperationException e) {
            logger.warning("postServiceContract failed: " + e.getMessage());
            return null;
        }
    }

    /**
     * §67 (1.5.25) — the Companies 1.3.4 delivery rail: resolve
     * Contract.stampDelivery(String, String) in its OWN try/catch,
     * NEVER as part of resolve()'s cached chain — a hard lookup
     * there would kill the whole hook against a pre-1.3.4 jar.
     * A missing method means the stamp silently does not happen
     * (old-jar tolerance), never a hook failure.
     */
    static Method findStampDelivery(Class<?> contractClass) {
        if (contractClass == null) return null;
        try { return contractClass.getMethod("stampDelivery", String.class, String.class); }
        catch (ReflectiveOperationException e) { return null; }
    }

    /** Invoke a resolved stamp method; a null method (old jar) is a silent no-op. */
    static boolean applyStamp(Method stamp, Object contract, String originTown, String deliveryPoint) {
        if (stamp == null || contract == null) return false;
        try { stamp.invoke(contract, originTown, deliveryPoint); return true; }
        catch (ReflectiveOperationException e) { return false; }
    }

    private Method stampMethod() {
        if (!resolve()) return null;
        if (!stampResolved) {
            stampResolved = true;
            ctStampDelivery = findStampDelivery(contractClass);
            if (ctStampDelivery == null)
                logger.info("ArgutusCompanies predates 1.3.4 (no Contract.stampDelivery) — Director contracts post unstamped.");
        }
        return ctStampDelivery;
    }

    /**
     * Stamp a posted contract with its origin town + delivery point
     * ("world;x;y;z" store string, passed through as-is; Companies
     * parses for display and arms its deposit-only chest guard).
     * No-ops silently against pre-1.3.4 Companies.
     */
    public void stampDelivery(UUID contractId, String originTown, String deliveryPoint) {
        Method stamp = stampMethod();
        if (stamp == null || contractId == null) return;
        try {
            Map<?, ?> map = (Map<?, ?>) contractsM.invoke(manager);
            Object ct = map.get(contractId);
            if (ct == null) return;
            if (applyStamp(stamp, ct, originTown, deliveryPoint)) saveM.invoke(manager);
        } catch (ReflectiveOperationException ignored) {}
    }

    /** Remove a still-OPEN contract from the board (Director undo path). Escrow refund is the caller's job. */
    public boolean cancelOpenContract(UUID contractId) {
        if (!resolve()) return false;
        try {
            Map<?, ?> map = (Map<?, ?>) contractsM.invoke(manager);
            Object ct = map.get(contractId);
            if (ct == null) return false;
            if (!"OPEN".equals(String.valueOf(ctState.invoke(ct)))) return false;
            map.remove(contractId);
            saveM.invoke(manager);
            return true;
        } catch (ReflectiveOperationException e) { return false; }
    }

    public List<ContractInfo> openContracts() {
        List<ContractInfo> out = new ArrayList<>();
        if (!resolve()) return out;
        try {
            Map<?, ?> map = (Map<?, ?>) contractsM.invoke(manager);
            Method id = contractClass.getMethod("id"), posterType = contractClass.getMethod("posterType"),
                    posterId = contractClass.getMethod("posterId"), kind = contractClass.getMethod("kind"),
                    item = contractClass.getMethod("item"), amount = contractClass.getMethod("amount"),
                    delivered = contractClass.getMethod("delivered"), reward = contractClass.getMethod("reward"),
                    acceptorCompany = contractClass.getMethod("acceptorCompany"),
                    createdAt = contractClass.getMethod("createdAt"), expiresAt = contractClass.getMethod("expiresAt"),
                    description = contractClass.getMethod("description");
            // §70 GAP-3 (1.5.34): the §67 delivery point rides along when the
            // Companies build carries it (1.3.4+); older builds read as unstamped.
            Method deliveryPoint = null;
            try { deliveryPoint = contractClass.getMethod("deliveryPoint"); } catch (NoSuchMethodException ignored) {}
            for (Object ct : map.values()) {
                String state = String.valueOf(ctState.invoke(ct));
                if (!"OPEN".equals(state) && !"ACCEPTED".equals(state)) continue;
                out.add(new ContractInfo((UUID) id.invoke(ct), String.valueOf(posterType.invoke(ct)),
                        (UUID) posterId.invoke(ct), String.valueOf(kind.invoke(ct)), (String) item.invoke(ct),
                        ((Number) amount.invoke(ct)).intValue(), ((Number) delivered.invoke(ct)).intValue(),
                        ((Number) reward.invoke(ct)).doubleValue(), state,
                        (UUID) acceptorCompany.invoke(ct),
                        ((Number) createdAt.invoke(ct)).longValue(), ((Number) expiresAt.invoke(ct)).longValue(),
                        (String) description.invoke(ct),
                        deliveryPoint == null ? null : (String) deliveryPoint.invoke(ct)));
            }
        } catch (ReflectiveOperationException ignored) {}
        return out;
    }

    /**
     * §70 GAP-2 (1.5.34): is there a LIVE contract on the board for
     * this poster + description + item — OPEN or ACCEPTED (the two
     * states openContracts reads)? The build engine's stall path
     * verifies the board before honouring its posted-flag dedupe:
     * no live contract means the flag is stale (filled or expired)
     * and the stock-out re-posts with a fresh clock.
     */
    public boolean liveSupplyContractExists(UUID posterId, String description, String item) {
        if (posterId == null || description == null || item == null) return false;
        for (ContractInfo ct : openContracts()) {
            if (!"FACTION".equals(ct.posterType()) || !posterId.equals(ct.posterId())) continue;
            if (!"DELIVERY".equals(ct.kind())) continue;
            if (!description.equals(ct.description()) || !item.equals(ct.item())) continue;
            return true;
        }
        return false;
    }

    /** NPC company accepts a contract (no Player actor exists; SPEC §18 deviation). */
    public boolean npcAcceptContract(UUID contractId, UUID companyId) {
        if (!resolve()) return false;
        try {
            Map<?, ?> map = (Map<?, ?>) contractsM.invoke(manager);
            Object ct = map.get(contractId);
            if (ct == null) return false;
            if (!"OPEN".equals(String.valueOf(ctState.invoke(ct)))) return false;
            ctSetAcceptorCompany.invoke(ct, companyId);
            ctSetAcceptedAt.invoke(ct, System.currentTimeMillis());
            ctSetState.invoke(ct, Enum.valueOf((Class<Enum>) stateClass, "ACCEPTED"));
            saveM.invoke(manager);
            return true;
        } catch (ReflectiveOperationException e) { return false; }
    }

    /**
     * Settle an accepted delivery contract in full: delivered=amount,
     * state COMPLETED, reward to company treasury.
     *
     * §39 (1.5.4, audit MED-15): the settlement is guarded by the LIVE
     * contract record, not the caller's snapshot — the record must be
     * in state ACCEPTED with acceptorCompany == companyId
     * (DeliveryGuard), and the amount/reward paid are read from the
     * live record. The {@code amount}/{@code reward} parameters are
     * kept for signature compatibility and are IGNORED. Any other
     * live state refuses: no state change, no deposit. Exactly-once
     * no longer rests on one caller's sequencing.
     *
     * Noted residual (assessed 1.5.4, deliberately NOT changed): this
     * path pays the live record's full reward with none of Companies'
     * own completion adjustments (contract tax to the HQ faction,
     * Junta/state premium funding, discount-refund to the poster).
     * Routing through Companies' guarded completion is not cleanly
     * possible via the existing reflective seam: CompanyManager's
     * completeContract is private and every public completion entry
     * point requires a Player actor, which the NPC path by design
     * does not have (SPEC §18 deviation). Amounts paid are unchanged.
     */
    public boolean npcCompleteDelivery(UUID contractId, UUID companyId, int amount, double reward) {
        if (!resolve()) return false;
        try {
            Map<?, ?> map = (Map<?, ?>) contractsM.invoke(manager);
            Object ct = map.get(contractId);
            if (ct == null) return false;
            String liveState = String.valueOf(ctState.invoke(ct));
            UUID liveAcceptor = (UUID) ctAcceptorCompany.invoke(ct);
            if (!DeliveryGuard.completable(liveState, liveAcceptor, companyId)) {
                logger.warning("npcCompleteDelivery refused for contract " + contractId
                        + ": live state=" + liveState + ", live acceptor=" + liveAcceptor
                        + ", settling company=" + companyId + " (no state change, no payment).");
                return false;
            }
            int liveAmount = ((Number) ctAmount.invoke(ct)).intValue();
            double liveReward = ((Number) ctReward.invoke(ct)).doubleValue();
            ctSetDelivered.invoke(ct, liveAmount);
            ctSetState.invoke(ct, Enum.valueOf((Class<Enum>) stateClass, "COMPLETED"));
            saveM.invoke(manager);
            return companyTreasuryDeposit(companyId, liveReward);
        } catch (ReflectiveOperationException e) { return false; }
    }
}
