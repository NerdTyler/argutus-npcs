package com.argutus.npcs.logic;

/** Pure codec for persisted location references: "world;x;y;z" (block coords). Bukkit-free, tested. */
public final class LocRef {
    private LocRef() {}

    public static String encode(String world, int x, int y, int z) {
        return world + ";" + x + ";" + y + ";" + z;
    }

    /** Returns {world, x, y, z} as strings, or null when malformed/empty. */
    public static String[] decode(String ref) {
        if (ref == null || ref.isBlank()) return null;
        String[] p = ref.split(";");
        if (p.length != 4) return null;
        try {
            Integer.parseInt(p[1]); Integer.parseInt(p[2]); Integer.parseInt(p[3]);
        } catch (NumberFormatException e) { return null; }
        return p;
    }

    public static boolean valid(String ref) { return decode(ref) != null; }

    public static double distance(String a, String b) {
        String[] x = decode(a), y = decode(b);
        if (x == null || y == null || !x[0].equals(y[0])) return Double.MAX_VALUE;
        double dx = Integer.parseInt(x[1]) - Integer.parseInt(y[1]);
        double dy = Integer.parseInt(x[2]) - Integer.parseInt(y[2]);
        double dz = Integer.parseInt(x[3]) - Integer.parseInt(y[3]);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** Chunk key "world;cx;cz" for a location ref. */
    public static String chunkKey(String ref) {
        String[] p = decode(ref);
        if (p == null) return "";
        return p[0] + ";" + Math.floorDiv(Integer.parseInt(p[1]), 16) + ";" + Math.floorDiv(Integer.parseInt(p[3]), 16);
    }
}
