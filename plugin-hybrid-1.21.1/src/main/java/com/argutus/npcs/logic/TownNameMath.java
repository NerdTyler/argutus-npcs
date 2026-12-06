package com.argutus.npcs.logic;

import java.util.Locale;

/**
 * Town naming rules (SPEC §48, Tyler ruling 2026-11-29): the pure
 * normalisation / validation / uniqueness comparisons behind
 * /town found and /town rename. Bukkit-free; TownManager wires the
 * live uniqueness check against the full town store (names are
 * unique across the WHOLE server — /town needs resolves town
 * names globally, so a duplicate in another faction is still a
 * collision).
 *
 * A proposed name is first NORMALISED (trim, collapse internal
 * whitespace runs to single spaces), then judged in declaration
 * order: length, characters, letter presence. The verdict enum is
 * distinct per failure so the command layer can give the exact
 * refusal instead of a generic "bad name".
 */
public final class TownNameMath {
    private TownNameMath() {}

    public static final int MIN_LENGTH = 3;
    public static final int MAX_LENGTH = 32;

    public enum Verdict { OK, TOO_SHORT, TOO_LONG, BAD_CHARS, NO_LETTER }

    /** Trim, and collapse every internal whitespace run to a single space. Null reads as "". */
    public static String normalize(String raw) {
        if (raw == null) return "";
        StringBuilder out = new StringBuilder();
        boolean pendingSpace = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (Character.isWhitespace(c)) {
                if (out.length() > 0) pendingSpace = true;
                continue;
            }
            if (pendingSpace) { out.append(' '); pendingSpace = false; }
            out.append(c);
        }
        return out.toString();
    }

    /** Letters and digits (any script), space, hyphen, apostrophe, period — nothing else. */
    public static boolean isAllowedChar(char c) {
        return Character.isLetter(c) || Character.isDigit(c)
                || c == ' ' || c == '-' || c == '\'' || c == '.';
    }

    /** Judge a PROPOSED name (raw input is normalised first). Length binds before characters. */
    public static Verdict validate(String raw) {
        String n = normalize(raw);
        if (n.length() < MIN_LENGTH) return Verdict.TOO_SHORT;
        if (n.length() > MAX_LENGTH) return Verdict.TOO_LONG;
        boolean hasLetter = false;
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (!isAllowedChar(c)) return Verdict.BAD_CHARS;
            if (Character.isLetter(c)) hasLetter = true;
        }
        return hasLetter ? Verdict.OK : Verdict.NO_LETTER;
    }

    public static boolean isValid(String raw) { return validate(raw) == Verdict.OK; }

    /**
     * Case-insensitive, normalisation-insensitive equality of two
     * town names — the comparison uniqueness is judged by, so
     * "Ash Ford", "ash ford" and "Ash  Ford" are the same name.
     */
    public static boolean sameName(String a, String b) {
        return normalize(a).toLowerCase(Locale.ROOT).equals(normalize(b).toLowerCase(Locale.ROOT));
    }

    /** True when `proposed` collides with any name in `existingNames` (sameName semantics). */
    public static boolean collides(String proposed, Iterable<String> existingNames) {
        if (existingNames == null) return false;
        for (String e : existingNames) if (sameName(proposed, e)) return true;
        return false;
    }
}
