package com.argutus.npcs;

import com.argutus.npcs.logic.ContributionChestMath;
import com.argutus.npcs.logic.LocRef;
import com.argutus.npcs.model.Town;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * §72.3 (1.5.34) THE GOODS RAIL — an NPCs listener on the towns'
 * designated store chests, crediting the placing PLAYER at the
 * moment of the act (Companies' DeliveryChestListener precedent,
 * moved to the other side of the counter). Fail-closed, via
 * {@link ContributionChestMath}: any flow the classifier does
 * not recognize credits NOTHING.
 *
 * Protection is untouched: the listener observes at HIGHEST
 * with ignoreCancelled=true and NEVER un-cancels — Factions'
 * claim protection decides who may open the chest at all, and
 * §72 credits only deposits the world already allowed.
 *
 * Hoppers, droppers, other plugins and the Director's own
 * hauls have no player and credit nothing: InventoryMoveItemEvent
 * is never read (this class registers click + drag handlers
 * only — pinned in Section72Test). A citizen's hand is not a
 * player's hand: only a real Player's hand books.
 */
public final class ContributionChestListener implements Listener {

    private final NpcManager manager;

    public ContributionChestListener(NpcManager manager) { this.manager = manager; }

    /** The town whose designated MATERIAL or FOOD store is this inventory's location, or null. Household stores are not town stores. */
    private Town townStoreAt(Inventory top) {
        if (top == null) return null;
        Location loc = top.getLocation();
        if (loc == null || loc.getWorld() == null) return null;
        String ref = LocRef.encode(loc.getWorld().getName(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
        for (Town t : manager.town().towns) {
            if (t.dissolved || t.village) continue;
            var store = manager.towns().storeFor(t);
            if (ref.equals(store.getOrDefault("material", "")) || ref.equals(store.getOrDefault("food", ""))) return t;
        }
        return null;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onStoreClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return; // no player, no credit — ever
        Inventory top = e.getView().getTopInventory();
        Town t = townStoreAt(top);
        if (t == null) return;
        boolean clickedTop = e.getClickedInventory() != null && e.getClickedInventory().equals(top);
        var flow = ContributionChestMath.classify(e.getAction().name(), clickedTop);
        ItemStack current = e.getCurrentItem();
        switch (flow) {
            case DEPOSIT_CURSOR -> {
                ItemStack cursor = e.getCursor();
                if (cursor == null || cursor.getType().isAir()) return;
                int placed = ContributionChestMath.cursorPlaced(e.getAction().name(), cursor.getAmount(),
                        current == null ? 0 : current.getAmount(), cursor.getType().getMaxStackSize());
                if (placed > 0) manager.recordGoodsDeposit(p, t, cursor.getType().name(), placed);
            }
            case DEPOSIT_SHIFT -> {
                ItemStack moving = e.getCurrentItem(); // the stack in the player's own inventory
                if (moving == null || moving.getType().isAir()) return;
                List<ContributionChestMath.Stack> slots = new ArrayList<>();
                for (ItemStack s : top.getContents())
                    slots.add(s == null || s.getType().isAir() ? null
                            : new ContributionChestMath.Stack(s.getType().name(), s.getAmount(), s.getType().getMaxStackSize()));
                int landed = ContributionChestMath.shiftLanded(slots, moving.getType().name(),
                        moving.getType().getMaxStackSize(), moving.getAmount());
                if (landed > 0) manager.recordGoodsDeposit(p, t, moving.getType().name(), landed);
            }
            case SWAP -> {
                ItemStack cursor = e.getCursor();
                if (cursor != null && !cursor.getType().isAir())
                    manager.recordGoodsDeposit(p, t, cursor.getType().name(), cursor.getAmount());
                if (current != null && !current.getType().isAir())
                    manager.recordGoodsWithdrawal(p, t, current.getType().name(), current.getAmount());
            }
            case HOTBAR_SWAP -> {
                ItemStack hot = p.getInventory().getItem(e.getHotbarButton());
                if (hot != null && !hot.getType().isAir())
                    manager.recordGoodsDeposit(p, t, hot.getType().name(), hot.getAmount());
                if (current != null && !current.getType().isAir())
                    manager.recordGoodsWithdrawal(p, t, current.getType().name(), current.getAmount());
            }
            case WITHDRAWAL -> {
                if (current == null || current.getType().isAir()) return;
                if (e.getAction().name().equals("COLLECT_TO_CURSOR")) {
                    int total = 0;
                    for (ItemStack s : top.getContents())
                        if (s != null && s.getType() == current.getType()) total += s.getAmount();
                    if (total > 0) manager.recordGoodsWithdrawal(p, t, current.getType().name(), total);
                } else if (e.getAction().name().equals("MOVE_TO_OTHER_INVENTORY")) {
                    manager.recordGoodsWithdrawal(p, t, current.getType().name(), current.getAmount());
                } else {
                    int taken = ContributionChestMath.pickupTaken(e.getAction().name(), current.getAmount());
                    if (taken > 0) manager.recordGoodsWithdrawal(p, t, current.getType().name(), taken);
                }
            }
            case NONE -> { /* fail-closed: unnamed flows don't count */ }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onStoreDrag(InventoryDragEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        Inventory top = e.getView().getTopInventory();
        Town t = townStoreAt(top);
        if (t == null) return;
        // A town store is the town's everyday chest and cannot be made deposit-only like a
        // contract chest, so drags are credited, not refused — per-slot deltas, exact by construction.
        java.util.Map<String, Integer> deltas = new java.util.LinkedHashMap<>();
        for (var en : e.getNewItems().entrySet()) {
            int raw = en.getKey();
            if (raw >= top.getSize()) continue; // only the store's own raw slots
            ItemStack oldStack = top.getItem(raw);
            ItemStack newStack = en.getValue();
            String material = newStack != null && !newStack.getType().isAir() ? newStack.getType().name()
                    : oldStack != null && !oldStack.getType().isAir() ? oldStack.getType().name() : null;
            if (material == null) continue;
            int delta = ContributionChestMath.dragDelta(
                    oldStack == null || oldStack.getType().isAir() ? 0 : oldStack.getAmount(),
                    newStack == null || newStack.getType().isAir() ? 0 : newStack.getAmount());
            if (delta != 0) deltas.merge(material, delta, Integer::sum);
        }
        deltas.forEach((material, delta) -> {
            if (delta > 0) manager.recordGoodsDeposit(p, t, material, delta);
            else manager.recordGoodsWithdrawal(p, t, material, -delta);
        });
    }
}
