package com.argutus.npcs.logic;

import java.util.Arrays;

/**
 * §67 addendum 4 (1.5.29, re-audit 2 NEW-1) — /invest project-position
 * completion: WHICH town the completer resolves templates for, as a
 * pure function of the argument array, so the rule is testable
 * without a server.
 *
 * FA-11 (1.5.28) widened the /invest PARSER to remainder-joined town
 * names (the town is every token before the project), but the FA-8
 * completion still fired only at the single-token positions —
 * personal arg 2, company arg 4 — so a multi-word town ("Collective
 * Reach") had no usable project completion on either path. The
 * parser reads the project as the token before the amount, so at
 * completion time the project is the token being typed and the town
 * is EVERY complete token before it. This helper returns exactly
 * that join:
 *
 *   personal — args.length >= 2 and args[0] is neither "info" nor
 *              "company": join(args[0 .. len-2]).
 *   company  — args[0] is "company" and args.length >= 4:
 *              join(args[2 .. len-2]) (args[1] is the company name,
 *              a single token by the parser's own rule).
 *
 * At the old single-token positions the join degenerates to the one
 * token the FA-8 code read, so single-word-town behaviour is
 * unchanged. Every other position (the town positions themselves,
 * the company-name position, the info form) returns null — those
 * positions keep their own completion branches.
 */
public final class InvestCompletion {

    private InvestCompletion() {}

    /** The town name whose project templates the current position
     *  completes, or null when the current position is not a
     *  project position. */
    public static String projectTownName(String[] args) {
        if (args == null || args.length == 0) return null;
        if (args[0].equalsIgnoreCase("company")) {
            if (args.length < 4) return null;
            return String.join(" ", Arrays.copyOfRange(args, 2, args.length - 1));
        }
        if (args[0].equalsIgnoreCase("info")) return null;
        if (args.length < 2) return null;
        return String.join(" ", Arrays.copyOfRange(args, 0, args.length - 1));
    }
}
