package com.argutus.npcs.logic;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Themed names for NPC-founded towns (SPEC §48, Tyler ruling
 * 2026-11-29). Pre-§48 the Director named its towns
 * "&lt;Faction&gt; 2", "&lt;Faction&gt; 3" — a placeholder, not a
 * name. Now an NPC town draws from a pool keyed by its faction's
 * government (the eleven ArgutusFactions ids, lowercase as the
 * code carries them; lookup is case-insensitive, unknown ids fall
 * back to the generic pool).
 *
 * Selection is DETERMINISTIC: the starting index is a stable hash
 * of (government, faction id, town count, founded day) — no
 * Random at call time, so the same founding always gets the same
 * name and the choice is unit-testable. Collision handling walks
 * the pool from that index for the first free name, then the
 * generic pool, then faction-prefixed pool entries, and only as a
 * last resort appends a Roman numeral (II, III, …) to the
 * original pick. An NPC town therefore never ends up numbered by
 * faction position again.
 */
public final class NpcTownNameMath {
    private NpcTownNameMath() {}

    private static final List<String> GENERIC = List.of(
            "Duskmere", "Thornvale", "Ashford", "Grimhold", "Raven Hollow",
            "Stonewatch", "Ember Vale", "Wolfmere", "Black Ford", "Mistral Rest");

    private static final Map<String, List<String>> POOLS = Map.ofEntries(
            Map.entry("monarchy", List.of(
                    "Kingsmere", "Crownwatch", "Regalith", "Aldenroy", "Thronehold",
                    "Scepter Vale", "Crownmere", "Giltspire", "High Regal", "Dusken Crown")),
            Map.entry("republic", List.of(
                    "Commonhold", "Charter Vale", "Forumstone", "Liberty Ford", "Assembly Hollow",
                    "Civicmere", "Free Charter", "Senate Watch", "Commonwealth Ford", "Ashen Forum")),
            Map.entry("warband", List.of(
                    "Bloodford", "Wolfhold", "Axemere", "Wargrith", "Skull Ford",
                    "Ironhowl", "Battle Vale", "Fanghold", "Red Camp", "Stormreave")),
            Map.entry("theocracy", List.of(
                    "Saint Veral", "Temple of Dusk", "Sanctum Vale", "Prayerhold", "Relic Ford",
                    "Censer Hollow", "Holy Ash", "Martyr's Rest", "Bell Sanctum", "Shrine of Thorns")),
            Map.entry("oligarchy", List.of(
                    "Gilt Vault", "Coinmere", "Ledgerhold", "Velvet Ford", "Syndicate Rest",
                    "Auric Hollow", "Plutarch Vale", "Hoardwatch", "Silver Covenant", "Merchant's Crown")),
            Map.entry("collective", List.of(
                    "Common Hearth", "Shared Vale", "Collective Ford", "Hearthhold", "Grain Commons",
                    "Allhands", "Unity Hollow", "Harvest Rest", "Common Table", "Fieldshare")),
            Map.entry("fascist", List.of(
                    "Iron Column", "Monument Vale", "Steelfront", "Orderhold", "Granite Will",
                    "Vigilspire", "Marchstone", "Iron Covenant", "Discipline Ford", "Eternal Watch")),
            Map.entry("junta", List.of(
                    "Fort Dusk", "Barracks Vale", "Command Hold", "Rifle Ford", "Garrison Stone",
                    "War Council Rest", "Iron Barracks", "Sentinel Post", "Martial Hollow", "Coupwatch")),
            Map.entry("anarchist", List.of(
                    "Free Hollow", "No Kings", "Unruled Ford", "Flagless Vale", "Broken Chain",
                    "Wildhold", "Nobody's Rest", "Ashen Liberty", "Thornfree", "The Unclaimed")),
            Map.entry("feudal", List.of(
                    "Vassalhold", "Oathmere", "Fief Vale", "Manor Ford", "Liegewood",
                    "Tribute Hollow", "Knight's Fief", "Demesne Watch", "Oathstone", "Serf's Rest")),
            Map.entry("technocracy", List.of(
                    "Engine Vale", "Coghold", "Loomspire", "Calculus Ford", "Meridian Works",
                    "Brass Logic", "Theorem Hollow", "Artifice Rest", "Dynamo Vale", "Precision"))
    );

    /** The pool for a government id (case-insensitive); unknown/null ids get the generic pool. */
    public static List<String> poolFor(String governmentId) {
        if (governmentId == null) return GENERIC;
        return POOLS.getOrDefault(governmentId.trim().toLowerCase(Locale.ROOT), GENERIC);
    }

    public static List<String> genericPool() { return GENERIC; }

    /** Stable start index into a pool of `poolSize` for these founding inputs. */
    public static int startIndex(String governmentId, String factionId, int townCount, long foundedDay, int poolSize) {
        if (poolSize <= 0) return 0;
        String key = (governmentId == null ? "" : governmentId.toLowerCase(Locale.ROOT))
                + "|" + (factionId == null ? "" : factionId) + "|" + townCount + "|" + foundedDay;
        long h = 1125899906842597L;
        for (int i = 0; i < key.length(); i++) h = 31 * h + key.charAt(i);
        return (int) Math.floorMod(h, (long) poolSize);
    }

    /**
     * Pick the name for an NPC-founded town. `existingNames` is every
     * live town name on the server (collision semantics are
     * TownNameMath's). Never returns null or a "&lt;Faction&gt; N" name.
     */
    public static String pick(String governmentId, String factionId, String factionName,
                              int townCount, long foundedDay, Iterable<String> existingNames) {
        List<String> pool = poolFor(governmentId);
        int start = startIndex(governmentId, factionId, townCount, foundedDay, pool.size());
        String firstPick = pool.get(start);
        // 1) walk the government pool from the deterministic start.
        for (int i = 0; i < pool.size(); i++) {
            String cand = pool.get((start + i) % pool.size());
            if (!TownNameMath.collides(cand, existingNames)) return cand;
        }
        // 2) walk the generic pool (when it isn't the pool just exhausted).
        if (pool != GENERIC) {
            int gStart = startIndex(governmentId, factionId, townCount, foundedDay, GENERIC.size());
            for (int i = 0; i < GENERIC.size(); i++) {
                String cand = GENERIC.get((gStart + i) % GENERIC.size());
                if (!TownNameMath.collides(cand, existingNames)) return cand;
            }
        }
        // 3) faction-prefixed pool entries ("<Faction> — <pool name>" would break
        //    the charset/length law; the prefix form is "<Faction> <pool name>",
        //    skipped when it would exceed the 32-char name law).
        String prefix = TownNameMath.normalize(factionName);
        if (!prefix.isEmpty()) {
            for (int i = 0; i < pool.size(); i++) {
                String cand = prefix + " " + pool.get((start + i) % pool.size());
                if (cand.length() > TownNameMath.MAX_LENGTH) continue;
                if (!TownNameMath.collides(cand, existingNames)) return cand;
            }
        }
        // 4) last resort: Roman-numeral suffix on the original pick.
        for (int n = 2; ; n++) {
            String cand = firstPick + " " + roman(n);
            if (!TownNameMath.collides(cand, existingNames)) return cand;
        }
    }

    /** Roman numerals for the suffix walk (II, III, IV, …); beyond 39 falls back to the number itself. */
    public static String roman(int n) {
        if (n <= 0 || n >= 40) return Integer.toString(n);
        String[] tens = {"", "X", "XX", "XXX"};
        String[] ones = {"", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX"};
        return tens[n / 10] + ones[n % 10];
    }
}
