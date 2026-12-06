package com.argutus.npcs.hook;

import org.bukkit.plugin.java.JavaPlugin;

/**
 * Structured theater log lines for the MC Bridge, same pattern as
 * ArgutusFactions' FACTION_EVENT and ArgutusCompanies' COMPANY_EVENT:
 *   NPC_EVENT|type=<type>|npc=<name>|actor=<player or ->|detail=<text, no pipes>
 * The bridge parses these and posts them to the community channel.
 * Types: hired, fired, company_founded, project_started,
 * project_completed, road_completed, strike, quit, died, citizen_joined,
 * released (§38: a household worker released to the town).
 */
public final class NpcEvents {
    private NpcEvents() {}

    /** Optional sink for the on-demand Gazette (SPEC §24.1): receives {type, npc, actor, detail}. */
    public static java.util.function.Consumer<String[]> EVENT_SINK;

    private static String clean(String s) {
        if (s == null || s.isBlank()) return "-";
        return s.replace('|', '/').replace('\n', ' ').trim();
    }

    public static void emit(JavaPlugin plugin, String type, String npc, String actor, String detail) {
        plugin.getLogger().info("NPC_EVENT|type=" + clean(type)
                + "|npc=" + clean(npc)
                + "|actor=" + clean(actor)
                + "|detail=" + clean(detail));
        if (EVENT_SINK != null) {
            try { EVENT_SINK.accept(new String[]{clean(type), clean(npc), clean(actor), clean(detail)}); }
            catch (RuntimeException ignored) {}
        }
    }

    public static void hired(JavaPlugin p, String npc, String actor, String detail) { emit(p, "hired", npc, actor, detail); }
    public static void fired(JavaPlugin p, String npc, String actor, String detail) { emit(p, "fired", npc, actor, detail); }
    public static void companyFounded(JavaPlugin p, String npc, String detail) { emit(p, "company_founded", npc, "-", detail); }
    public static void projectStarted(JavaPlugin p, String npc, String detail) { emit(p, "project_started", npc, "-", detail); }
    public static void projectCompleted(JavaPlugin p, String npc, String detail) { emit(p, "project_completed", npc, "-", detail); }
    public static void roadCompleted(JavaPlugin p, String npc, String detail) { emit(p, "road_completed", npc, "-", detail); }
    public static void strike(JavaPlugin p, String npc, String detail) { emit(p, "strike", npc, "-", detail); }
    public static void quit(JavaPlugin p, String npc, String detail) { emit(p, "quit", npc, "-", detail); }
    public static void died(JavaPlugin p, String npc, String detail) { emit(p, "died", npc, "-", detail); }
    public static void citizenJoined(JavaPlugin p, String npc, String actor, String detail) { emit(p, "citizen_joined", npc, actor, detail); }
    public static void released(JavaPlugin p, String npc, String actor, String detail) { emit(p, "released", npc, actor, detail); }
}
