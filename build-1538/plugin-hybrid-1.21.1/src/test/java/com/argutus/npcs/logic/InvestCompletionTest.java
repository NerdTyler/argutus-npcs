package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * §67 addendum 4 (1.5.29, re-audit 2 NEW-1) — /invest project-position
 * completion follows the FA-11 parser's remainder-join: the town the
 * completer resolves templates for is every complete token before
 * the project token being typed, on both the personal and company
 * paths, at any town word count.
 */
class InvestCompletionTest {

    // ---- personal path

    @Test
    void personalSingleWordTownResolvesAsBefore() {
        // The FA-8 position (arg 2): the join degenerates to arg 1 alone.
        assertEquals("Capital", InvestCompletion.projectTownName(new String[]{"Capital", ""}));
        assertEquals("Capital", InvestCompletion.projectTownName(new String[]{"Capital", "CIT"}));
    }

    @Test
    void personalMultiWordTownResolvesAtItsRealProjectPosition() {
        // "Collective Reach": the project sits at arg 3 — the position
        // 1.5.28 offered nothing at.
        assertEquals("Collective Reach",
                InvestCompletion.projectTownName(new String[]{"Collective", "Reach", ""}));
        assertEquals("Collective Reach",
                InvestCompletion.projectTownName(new String[]{"Collective", "Reach", "CITIZEN_HOUSE"}));
        // Three-word towns ride the same join.
        assertEquals("New Collective Reach",
                InvestCompletion.projectTownName(new String[]{"New", "Collective", "Reach", ""}));
    }

    // ---- company path

    @Test
    void companySingleWordTownResolvesAsBefore() {
        // The FA-8 position (arg 4): the join degenerates to arg 3 alone.
        assertEquals("Capital", InvestCompletion.projectTownName(
                new String[]{"company", "MecCorp", "Capital", ""}));
    }

    @Test
    void companyMultiWordTownResolvesAtItsRealProjectPosition() {
        assertEquals("Collective Reach", InvestCompletion.projectTownName(
                new String[]{"company", "MecCorp", "Collective", "Reach", ""}));
        assertEquals("Collective Reach", InvestCompletion.projectTownName(
                new String[]{"Company", "MecCorp", "Collective", "Reach", "BAKERY"}));
    }

    // ---- positions that are NOT the project position

    @Test
    void nonProjectPositionsOfferNoTown() {
        // The first token itself (town / info / company keywords complete there).
        assertNull(InvestCompletion.projectTownName(new String[]{"Cap"}));
        assertNull(InvestCompletion.projectTownName(new String[]{""}));
        assertNull(InvestCompletion.projectTownName(new String[]{}));
        assertNull(InvestCompletion.projectTownName(null));
        // The info form never reaches a project position.
        assertNull(InvestCompletion.projectTownName(new String[]{"info", ""}));
        assertNull(InvestCompletion.projectTownName(new String[]{"INFO", "x", "y"}));
        // Company path: the company-name position (arg 2) and the town
        // position (arg 3) keep their own completion branches.
        assertNull(InvestCompletion.projectTownName(new String[]{"company", "Mec"}));
        assertNull(InvestCompletion.projectTownName(new String[]{"company", "MecCorp", "Col"}));
    }
}
