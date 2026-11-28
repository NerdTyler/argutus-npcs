package com.argutus.npcs.hook;

import java.lang.reflect.Method;
import java.util.UUID;

/**
 * Files a Great Project triumph into Crown's legitimacy ledger
 * (SPEC §30.10; audit F-8 fix).
 *
 * Crown's plugin class (argutus-crown ArgutusCrown, ≈line 118) offers
 * ONLY priced appends of the shape (UUID factionId, String eventClass,
 * String context): the FIRST string is the event kind/category (Crown
 * prices the class from its own config), the SECOND is the free-text
 * context. The pre-fix probe looked for (UUID,int,String)/(UUID,String)
 * on that class, matched nothing, and every triumph sat
 * TRIUMPH-LEDGERED forever.
 *
 * Filing order:
 *  1. The plugin-class priced append (recordLegitimacyEvent /
 *     appendLegitimacyEvent / recordCrownEvent) with the triumph
 *     class {@link #TRIUMPH_CLASS} and the label as context. A false
 *     return means Crown refused the class (its closed known-class
 *     set does not price it yet) — never treated as filed.
 *  2. Crown's sized ledger door on the manager object
 *     (ArgutusCrown#manager() → CrownManager.fileLegitimacyEvent
 *     (UUID, String, double)), which files the NPCs-configured delta
 *     exactly. This is the door that lands the triumph on the current
 *     Crown build, whose priced class set has no triumph class.
 * False from both = not filed; the caller keeps its ledger line.
 */
public final class CrownTriumphFiler {
    private CrownTriumphFiler() {}

    /** Event class filed on Crown's priced append door. */
    public static final String TRIUMPH_CLASS = "GREAT_PROJECT";

    private static final String[] APPEND_NAMES = {"recordLegitimacyEvent", "appendLegitimacyEvent", "recordCrownEvent"};

    /** File against any Crown-shaped plugin object. True only when a Crown door accepted the filing. */
    public static boolean file(Object crownPlugin, UUID factionId, int delta, String label) {
        if (crownPlugin == null || factionId == null) return false;
        String context = (label == null ? "" : label) + " (+" + delta + ")";
        // 1) Plugin-class priced append: (UUID, String eventClass, String context).
        for (String name : APPEND_NAMES) {
            Method m = find(crownPlugin.getClass(), name, UUID.class, String.class, String.class);
            if (m == null) continue;
            try {
                Object res = m.invoke(crownPlugin, factionId, TRIUMPH_CLASS, context);
                if (res == null || Boolean.TRUE.equals(res)) return true;
                // Boolean false = Crown refused the class; fall through to the sized door.
            } catch (ReflectiveOperationException | RuntimeException ignored) { /* try the next door */ }
        }
        // 2) Sized door via the manager object: fileLegitimacyEvent(UUID, String, double).
        try {
            Method mgrMethod = find(crownPlugin.getClass(), "manager");
            Object manager = mgrMethod == null ? null : mgrMethod.invoke(crownPlugin);
            if (manager != null) {
                Method sized = find(manager.getClass(), "fileLegitimacyEvent", UUID.class, String.class, double.class);
                if (sized == null) sized = find(manager.getClass(), "addLegitimacyEvent", UUID.class, String.class, double.class);
                if (sized != null) {
                    Object res = sized.invoke(manager, factionId, TRIUMPH_CLASS, (double) delta);
                    if (res == null || Boolean.TRUE.equals(res)) return true;
                }
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) { /* no manager door */ }
        return false;
    }

    private static Method find(Class<?> cls, String name, Class<?>... params) {
        try { return cls.getMethod(name, params); }
        catch (NoSuchMethodException e) { return null; }
    }
}
