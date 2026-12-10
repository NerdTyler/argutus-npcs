package com.argutus.npcs.logic;

/**
 * §18.4 naming (1.5.50 — Tyler's order 2026-12-10: "start naming the
 * ceos and stuff so people can see names for rivals"). One display
 * shape for a company everywhere players meet the competition:
 * "Company Name — CEO <Name>". Pure formatting; resolution of the
 * names themselves is the manager's job.
 */
public final class CompanyNaming {
    private CompanyNaming() {}

    /** "Company — CEO Name"; degrades to whichever half is known, never blank. */
    public static String display(String companyName, String ceoName) {
        String co = companyName == null ? "" : companyName.trim();
        String ceo = ceoName == null ? "" : ceoName.trim();
        if (!co.isEmpty() && !ceo.isEmpty()) return co + " — CEO " + ceo;
        if (!co.isEmpty()) return co;
        if (!ceo.isEmpty()) return "CEO " + ceo;
        return "Unnamed company";
    }
}
