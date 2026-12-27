package local.xpeconomy;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import java.util.*;
import java.util.function.LongSupplier;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.plugin.Plugin;

/**
 * Activity windows. The grace is an AFK threshold, independent of reconnect grace. On Folia move events arrive on
 * several region threads at once, so the map is concurrent.
 */
final class RewardActivity implements Listener {
    private record Window(long lastAction, long resumedAt) {}
    private final Map<UUID, Window> players = new java.util.concurrent.ConcurrentHashMap<>();
    private final LongSupplier clock, grace;
    RewardActivity(LongSupplier clock, LongSupplier grace) { this.clock = clock; this.grace = grace; }
    void action(UUID id) {
        long now = clock.getAsLong(), timeout = grace.getAsLong();
        players.compute(id, (key, before) -> new Window(now,
                before == null || (timeout > 0 && now - before.lastAction > timeout) ? now : before.resumedAt));
    }
    long eligible(UUID id, long from, long to) {
        long timeout = grace.getAsLong();
        if (timeout <= 0) return Math.max(0, to - from);
        Window w = players.get(id);
        if (w == null) return 0;
        return Math.max(0, Math.min(to, w.lastAction + timeout) - Math.max(from, w.resumedAt));
    }
    boolean afk(UUID id) {
        Window w = players.get(id); long timeout = grace.getAsLong();
        return timeout > 0 && w != null && clock.getAsLong() - w.lastAction >= timeout;
    }
    /**
     * Only a move into another block counts: head turns, small steps inside one block, drifting in water (unless the
     * player swims on purpose) and riding a vehicle do not, so water-stream or minecart AFK pools earn nothing.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void move(PlayerMoveEvent e) {
        org.bukkit.entity.Player player = e.getPlayer();
        if (e.getTo() == null || !crossesBlock(e.getFrom(), e.getTo())) return;
        // A minecart or boat can circle on its own; a mount (horse, pig, strider, camel) only walks when the rider steers.
        if (player.isInsideVehicle() && !(player.getVehicle() instanceof org.bukkit.entity.LivingEntity)) return;
        // Floating in a water stream or bubble column is an AFK pool; swimming or wading on the ground is the player moving.
        // isInWater() is plain Bukkit (a bubble column is water too); Paper's isInWaterOrBubbleColumn() is missing on Spigot.
        if (!player.isInsideVehicle() && player.isInWater() && !player.isSwimming() && !player.isOnGround()) return;
        action(player.getUniqueId());
    }
    static boolean crossesBlock(org.bukkit.Location from, org.bukkit.Location to) {
        return from.getBlockX() != to.getBlockX() || from.getBlockY() != to.getBlockY() || from.getBlockZ() != to.getBlockZ();
    }
    /**
     * Interactions and inventory clicks go through Core's stages like block break and place. Both only note that the
     * player is active: OBSERVE, never a cancelled event (so a click into the air, which the server delivers as
     * cancelled, does not count, as before).
     */
    void handleActivityEvents(Plugin owner, EventStages stages) {
        stages.handle(owner, PlayerInteractEvent.class, EventStage.OBSERVE, this::interact);
        stages.handle(owner, InventoryClickEvent.class, EventStage.OBSERVE, this::inventory);
    }
    /** Stage OBSERVE, registered in {@link #handleActivityEvents}. */
    public void interact(PlayerInteractEvent e) { action(e.getPlayer().getUniqueId()); }
    /** Stage OBSERVE, registered in {@link #handleActivityEvents}. */
    public void inventory(InventoryClickEvent e) { action(e.getWhoClicked().getUniqueId()); }
    /**
     * Block break and place go through Core's stages, so Core decides when they run among all Vystorm plugins. Both
     * only note that the player is active: OBSERVE, the final outcome, never a cancelled event.
     */
    void handleBlockEvents(Plugin owner, EventStages stages) {
        stages.handle(owner, BlockBreakEvent.class, EventStage.OBSERVE, this::breakBlock);
        stages.handle(owner, BlockPlaceEvent.class, EventStage.OBSERVE, this::place);
    }
    /** Stage OBSERVE, registered in {@link #handleBlockEvents}. */
    public void breakBlock(BlockBreakEvent e) { action(e.getPlayer().getUniqueId()); }
    /** Stage OBSERVE, registered in {@link #handleBlockEvents}. */
    public void place(BlockPlaceEvent e) { action(e.getPlayer().getUniqueId()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void command(PlayerCommandPreprocessEvent e) { action(e.getPlayer().getUniqueId()); }
    @EventHandler public void quit(PlayerQuitEvent e) { players.remove(e.getPlayer().getUniqueId()); }
}
