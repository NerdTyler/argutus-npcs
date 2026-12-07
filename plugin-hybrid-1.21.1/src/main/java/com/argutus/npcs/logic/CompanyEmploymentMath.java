package com.argutus.npcs.logic;

/**
 * Player companies employ NPCs (SPEC §76, NPCs 1.5.38 — Tyler's
 * order 2026-12-06: "let npcs go on player companies to work as
 * employees for them"). Pure logic: the gate matrix for the
 * PLAYER-company employment door. The runtime (NpcManager) gathers
 * the facts; this class judges them and returns a short refusal
 * code in the CapChecks / ReleaseMath style, or null when the act
 * may proceed. NpcManager maps codes to player-facing sentences.
 *
 * THE SHAPE OF THE LAW: this door adds NO new employment machine.
 * NPC companies already hire faction citizens onto the company
 * rails (ownerType COMPANY, wages drawn from the company treasury
 * through ownerWithdraw, produce feeding company storage); this
 * door lets a PLAYER-founded company's CEO hire onto those same
 * rails, by hand, through the hub and /npc company. Two pools are
 * eligible, mirroring the pools the existing system already knows:
 * (a) the CEO's own household workers (ownerType PLAYER, kind
 * WORKER), and (b) the CEO's faction's own people (ownerType
 * FACTION — kind CITIZEN or WORKER, any role: the faction's
 * working crew holds trade roles under both kinds, and the CEO
 * is hiring his own people, not staffing an industry slot from
 * the unemployed pool — verification fix 2026-12-06, Gord: the
 * as-built CITIZEN+RESIDENT predicate matched the NPC-company
 * HIRE pool, but a player CEO's actual crew is trade-holding
 * faction workers and citizens, so the door as first built
 * could hire almost nobody it was built for). The hired NPC
 * keeps its role and kind: a farmer stays a farmer. Living state
 * for the door is ACTIVE or UNPAID_WARNING (StrikeMath.willWork
 * treats both as working; a CEO may hire his own unpaid people
 * and put them on the company payroll — that is often the
 * point).
 * (NPC-company hiring re-roles to the company's industry; the
 * player door deliberately does not — the CEO is hiring a person,
 * not staffing an industry slot.)
 *
 * NPC companies and state companies never hire through this door:
 * their CEO is a citizen record, never a player, and their books
 * live in the town's NPC-company ledger (state companies are NPC
 * companies with a state tag — §54). The verdict takes both flags
 * anyway, so the refusal names the real reason instead of a bare
 * not-ceo when a book is somehow in a player's hands.
 *
 * GATE ORDER is part of the contract (tests pin it): hook, CEO
 * standing, NPC-company book, state-company book, the pool gates
 * (ownership / faction membership, then the pool's shape), living
 * state, company worker cap. The cap counts COMPANY-owned records
 * of the company — every record the company owns, the CEO citizen
 * of an NPC company included in its own count's shape — against
 * caps.workers-per-company, the same config the NPC-company
 * Director judges its hires by.
 */
public final class CompanyEmploymentMath {
    private CompanyEmploymentMath() {}

    /**
     * Judge a hire through the player-company door.
     *
     * @param companiesAvailable ArgutusCompanies is hooked
     * @param isCeo              the actor is CEO of a company (CompaniesHook.companyOf + ceo)
     * @param npcCompany         that company carries an NPC-company book (town ledger)
     * @param stateCompany       that company is tagged a state company (phase-9 ledger)
     * @param ownerType          the candidate record's owner type name (PLAYER/FACTION/COMPANY/BAND)
     * @param ownerIsCeo         the record's owner id is the CEO's own UUID (household pool)
     * @param ownerIsCeoFaction  the record's owner id is the CEO's faction id (citizen pool)
     * @param kind               the record's kind name (WORKER/CITIZEN)
     * @param role               the record's role name (any role for the faction pool; the trade is kept)
     * @param state              the record's state name (ACTIVE or UNPAID_WARNING — the working states)
     * @param companyWorkers     current COMPANY-owned record count of the company
     * @param cap                caps.workers-per-company
     * @return a refusal code, or null when the hire may proceed
     */
    public static String hireCheck(boolean companiesAvailable, boolean isCeo, boolean npcCompany, boolean stateCompany,
                                   String ownerType, boolean ownerIsCeo, boolean ownerIsCeoFaction,
                                   String kind, String role, String state, int companyWorkers, int cap) {
        return hireCheck(companiesAvailable, isCeo, npcCompany, stateCompany,
                ownerType, ownerIsCeo, ownerIsCeoFaction, kind, role, state, companyWorkers, cap, false);
    }

    /**
     * The §84 form (1.5.46): the cap gate takes the CEO exemption.
     * When the hiring company's CEO is on caps.unlimited-ceos, the
     * worker cap does not bind this door for his company — every
     * other gate is judged exactly as before, in the same order.
     *
     * @param capExempt          the hiring CEO is on caps.unlimited-ceos (§84)
     */
    public static String hireCheck(boolean companiesAvailable, boolean isCeo, boolean npcCompany, boolean stateCompany,
                                   String ownerType, boolean ownerIsCeo, boolean ownerIsCeoFaction,
                                   String kind, String role, String state, int companyWorkers, int cap,
                                   boolean capExempt) {
        if (!companiesAvailable) return "companies-off";
        if (!isCeo) return "not-ceo";
        if (npcCompany) return "npc-company";
        if (stateCompany) return "state-company";
        if ("PLAYER".equals(ownerType)) {
            if (!ownerIsCeo) return "not-owner";
            if (!"WORKER".equals(kind)) return "not-eligible";
        } else if ("FACTION".equals(ownerType)) {
            if (!ownerIsCeoFaction) return "not-your-faction";
            if (!"CITIZEN".equals(kind) && !"WORKER".equals(kind)) return "not-eligible";
        } else {
            return "not-eligible";
        }
        if (!"ACTIVE".equals(state) && !"UNPAID_WARNING".equals(state)) return "not-active";
        if (!capExempt && companyWorkers >= cap) return "company-cap";
        return null;
    }

    /**
     * Judge a release (fire) through the player-company door. The
     * record returns to the CEO's faction WITH ITS KIND AND ROLE
     * INTACT (the mirror of this door's hire, which also flips
     * ownership only — a fired farmer goes home a farmer;
     * verification fix 2026-12-06, Gord: the NPC-company FIRE
     * re-roles to RESIDENT because its hires were residents; this
     * door hires trade-holders, so it must not demolish the trade
     * on the way out).
     * A CEO with no faction has nowhere for the released employee to
     * land as a citizen, so the release refuses rather than guess —
     * the employee simply stays employed (no record is stranded).
     *
     * @param companiesAvailable ArgutusCompanies is hooked
     * @param isCeo              the actor is CEO of the record's company
     * @param npcCompany         that company carries an NPC-company book
     * @param stateCompany       that company is tagged a state company
     * @param ownerType          the record's owner type name
     * @param ownedByCeoCompany  the record's owner id is the CEO's company id
     * @param ceoHasFaction      the CEO belongs to a faction (the landing pool)
     * @param state              the record's state name (DEAD/QUIT records are gone)
     * @return a refusal code, or null when the release may proceed
     */
    public static String fireCheck(boolean companiesAvailable, boolean isCeo, boolean npcCompany, boolean stateCompany,
                                   String ownerType, boolean ownedByCeoCompany, boolean ceoHasFaction, String state) {
        if (!companiesAvailable) return "companies-off";
        if (!"COMPANY".equals(ownerType)) return "not-employed";
        if (!ownedByCeoCompany) return "not-your-company";
        if (!isCeo) return "not-ceo";
        if (npcCompany) return "npc-company";
        if (stateCompany) return "state-company";
        if ("DEAD".equals(state) || "QUIT".equals(state)) return "gone";
        if (!ceoHasFaction) return "no-faction";
        return null;
    }
}
