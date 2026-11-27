package com.argutus.npcs.logic;
import java.util.Random;
/** Citizen flavor contracts: small, treasury-funded (transfer not faucet), deterministic per seed. */
public final class ContractGen {
    public record FlavorContract(String item, int quantity, double reward){}
    private static final String[] ITEMS={"BREAD","TORCH","OAK_LOG","COBBLESTONE","IRON_INGOT","CARROT","PAPER","GLASS"};
    private ContractGen(){}
    public static FlavorContract generate(long seed, double treasury, double minReward, double maxReward, double treasuryCapPercent){
        Random r=new Random(seed);
        String item=ITEMS[r.nextInt(ITEMS.length)];
        int qty=8 + r.nextInt(57); // 8..64
        double cap=treasury * treasuryCapPercent/100.0;
        double hi=Math.min(maxReward, Math.max(minReward, cap));
        double reward=minReward + r.nextDouble()*Math.max(0, hi-minReward);
        return new FlavorContract(item, qty, Math.round(reward*100.0)/100.0);
    }
    public static boolean treasuryCanFund(double treasury, double reward){ return treasury >= reward; }
}
