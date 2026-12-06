package com.argutus.npcs.logic;
/** Population caps (SPEC). Returns a reason string, or null when the hire is allowed. */
public final class CapChecks {
    public record Caps(int perPlayer, int perCompany, int perFaction, int perServer){}
    private CapChecks(){}
    public static String checkWorker(int playerWorkers, int companyWorkers, int factionWorkers, int serverNpcs, Caps caps, String ownerKind){
        if (serverNpcs >= caps.perServer()) return "server-cap";
        return switch(ownerKind){
            case "PLAYER" -> playerWorkers >= caps.perPlayer() ? "player-cap" : null;
            case "COMPANY" -> companyWorkers >= caps.perCompany() ? "company-cap" : null;
            case "FACTION" -> factionWorkers >= caps.perFaction() ? "faction-cap" : null;
            default -> "unknown-owner";
        };
    }
    public static String checkCitizen(int ownerCitizens, int serverNpcs, int ownerCap, int serverCap){
        if (serverNpcs >= serverCap) return "server-cap";
        if (ownerCitizens >= ownerCap) return "owner-cap";
        return null;
    }
}
