package com.argutus.npcs.model;
/** Citizen roles are social/service; worker roles are single narrow jobs (SPEC). */
public enum NpcRole {
    RESIDENT(false), BANKER(false), BROKER(false), SHOPKEEPER(false), HEALER(false), PRIEST(false), TEACHER(true), AMBASSADOR(true),
    FARMER(true), BAKER(true), WOODCUTTER(true), FISHER(true), GUARD(true), MINER(true), DIGGER(true), HAULER(true), BUILDER(true);
    private final boolean workerRole;
    NpcRole(boolean w){ this.workerRole=w; }
    public boolean isWorkerRole(){ return workerRole; }
}
