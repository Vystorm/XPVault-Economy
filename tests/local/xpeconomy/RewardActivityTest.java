package local.xpeconomy;
import static org.junit.jupiter.api.Assertions.*;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
class RewardActivityTest {
    @Test void givenAfkGap_whenActivityResumes_thenIdleTimeIsNotPaidBack() {
        AtomicLong now = new AtomicLong(1000); UUID id = UUID.randomUUID();
        RewardActivity activity = new RewardActivity(now::get, () -> 10_000L);
        activity.action(id); now.set(21_000);
        assertTrue(activity.afk(id)); assertEquals(10_000, activity.eligible(id, 1000, now.get()));
        activity.action(id); now.set(22_000);
        assertEquals(1000, activity.eligible(id, 11_000, now.get()));
    }
    @Test void givenBlockBreakAndPlace_whenCalledByCoresStages_thenOnlyAnActionThatWasNotDeniedCountsAsActivity() {
        AtomicLong now = new AtomicLong(1000); UUID id = UUID.randomUUID();
        RewardActivity activity = new RewardActivity(now::get, () -> 10_000L);
        org.bukkit.plugin.Plugin economy = EventStageTesting.plugin("XPVaultEconomy"), other = EventStageTesting.plugin("AProtectionPlugin");
        boolean[] deny = {true};
        EventStageTesting harness = EventStageTesting.detached();
        {
            Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages stages = harness.stages();
            activity.handleBlockEvents(economy, stages);
            stages.handle(other, org.bukkit.event.block.BlockBreakEvent.class, Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.PROTECT, event -> event.setCancelled(deny[0]));
            stages.handle(other, org.bukkit.event.block.BlockPlaceEvent.class, Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.PROTECT, event -> event.setCancelled(deny[0]));
        }
        org.bukkit.entity.Player player = org.mockito.Mockito.mock(org.bukkit.entity.Player.class);
        org.mockito.Mockito.when(player.getUniqueId()).thenReturn(id);
        org.bukkit.block.Block block = org.mockito.Mockito.mock(org.bukkit.block.Block.class);
        java.util.function.Supplier<org.bukkit.event.block.BlockPlaceEvent> placing = () -> new org.bukkit.event.block.BlockPlaceEvent(block,
                org.mockito.Mockito.mock(org.bukkit.block.BlockState.class), block, org.mockito.Mockito.mock(org.bukkit.inventory.ItemStack.class),
                player, true, org.bukkit.inventory.EquipmentSlot.HAND);
        harness.fire(new org.bukkit.event.block.BlockBreakEvent(block, player));
        harness.fire(placing.get());
        assertEquals(0, activity.eligible(id, 0, 5000), "denied actions are no activity");
        deny[0] = false;
        harness.fire(new org.bukkit.event.block.BlockBreakEvent(block, player));
        now.set(3000);
        assertEquals(2000, activity.eligible(id, 1000, 3000));
        now.set(20_000);
        assertTrue(activity.afk(id));
        harness.fire(placing.get());
        assertFalse(activity.afk(id));
    }
    @Test void givenMoves_whenOnlyTheHeadTurnsOrWaterPushes_thenThePlayerStaysAfk() {
        AtomicLong now = new AtomicLong(1000); UUID id = UUID.randomUUID();
        RewardActivity activity = new RewardActivity(now::get, () -> 10_000L);
        org.bukkit.entity.Player player = org.mockito.Mockito.mock(org.bukkit.entity.Player.class);
        org.mockito.Mockito.when(player.getUniqueId()).thenReturn(id);
        org.bukkit.Location from = new org.bukkit.Location(null, 0.5, 64, 0.5, 0f, 0f);
        activity.action(id); now.set(30_000);
        activity.move(new org.bukkit.event.player.PlayerMoveEvent(player, from, new org.bukkit.Location(null, 0.5, 64, 0.5, 90f, 30f)));
        activity.move(new org.bukkit.event.player.PlayerMoveEvent(player, from, new org.bukkit.Location(null, 0.9, 64, 0.9, 0f, 0f)));
        assertTrue(activity.afk(id), "head turns and moves inside the same block are no activity");
        org.mockito.Mockito.when(player.isInWater()).thenReturn(true);
        activity.move(new org.bukkit.event.player.PlayerMoveEvent(player, from, new org.bukkit.Location(null, 1.5, 64, 0.5)));
        assertTrue(activity.afk(id), "drifting in water is no activity");
        org.mockito.Mockito.when(player.isSwimming()).thenReturn(true);
        activity.move(new org.bukkit.event.player.PlayerMoveEvent(player, from, new org.bukkit.Location(null, 1.5, 64, 0.5)));
        assertFalse(activity.afk(id), "swimming on purpose counts");
        now.set(60_000);
        org.mockito.Mockito.when(player.isInWater()).thenReturn(false);
        org.mockito.Mockito.when(player.isInsideVehicle()).thenReturn(true);
        activity.move(new org.bukkit.event.player.PlayerMoveEvent(player, from, new org.bukkit.Location(null, 1.5, 64, 0.5)));
        assertTrue(activity.afk(id), "riding a vehicle is no activity");
        org.mockito.Mockito.when(player.isInsideVehicle()).thenReturn(false);
        activity.move(new org.bukkit.event.player.PlayerMoveEvent(player, from, new org.bukkit.Location(null, 0.5, 65, 0.5)));
        assertFalse(activity.afk(id), "walking into the next block counts");
    }
    @Test void givenRidingOrWading_whenThePlayerSteersOrWalks_thenItCountsButMinecartsAndDriftingDoNot() {
        AtomicLong now = new AtomicLong(1000); UUID id = UUID.randomUUID();
        RewardActivity activity = new RewardActivity(now::get, () -> 10_000L);
        org.bukkit.entity.Player player = org.mockito.Mockito.mock(org.bukkit.entity.Player.class);
        org.mockito.Mockito.when(player.getUniqueId()).thenReturn(id);
        org.bukkit.Location from = new org.bukkit.Location(null, 0.5, 64, 0.5);
        org.bukkit.Location next = new org.bukkit.Location(null, 1.5, 64, 0.5);
        activity.action(id); now.set(30_000);
        org.mockito.Mockito.when(player.isInsideVehicle()).thenReturn(true);
        org.mockito.Mockito.when(player.getVehicle()).thenReturn(org.mockito.Mockito.mock(org.bukkit.entity.minecart.RideableMinecart.class));
        activity.move(new org.bukkit.event.player.PlayerMoveEvent(player, from, next));
        assertTrue(activity.afk(id), "a minecart on a loop moves without the player");
        org.mockito.Mockito.when(player.getVehicle()).thenReturn(org.mockito.Mockito.mock(org.bukkit.entity.Horse.class));
        activity.move(new org.bukkit.event.player.PlayerMoveEvent(player, from, next));
        assertFalse(activity.afk(id), "a horse only walks when the rider steers it");
        now.set(60_000);
        org.mockito.Mockito.when(player.isInsideVehicle()).thenReturn(false);
        org.mockito.Mockito.when(player.getVehicle()).thenReturn(null);
        org.mockito.Mockito.when(player.isInWater()).thenReturn(true);
        activity.move(new org.bukkit.event.player.PlayerMoveEvent(player, from, next));
        assertTrue(activity.afk(id), "floating in a water stream is no activity");
        org.mockito.Mockito.when(player.isOnGround()).thenReturn(true);
        activity.move(new org.bukkit.event.player.PlayerMoveEvent(player, from, next));
        assertFalse(activity.afk(id), "wading through a river on the ground counts");
    }
    @Test void givenPaperChatApi_whenChatListenerIsCreated_thenPapersEventIsUsed() {
        java.util.List<UUID> seen = new java.util.ArrayList<>(); UUID id = UUID.randomUUID();
        org.bukkit.event.Listener listener = RewardChat.create(seen::add);
        assertInstanceOf(RewardChat.Paper.class, listener);
        org.bukkit.entity.Player player = org.mockito.Mockito.mock(org.bukkit.entity.Player.class);
        org.mockito.Mockito.when(player.getUniqueId()).thenReturn(id);
        io.papermc.paper.event.player.AsyncChatEvent event = org.mockito.Mockito.mock(io.papermc.paper.event.player.AsyncChatEvent.class);
        org.mockito.Mockito.when(event.getPlayer()).thenReturn(player);
        ((RewardChat.Paper) listener).chat(event);
        assertEquals(java.util.List.of(id), seen);
    }
    @Test void givenFoliaRegionThreads_whenManyPlayersActAtOnce_thenNoActivityIsLost() throws Exception {
        // On Folia move events for players in different regions run on different threads at the same time.
        RewardActivity activity = new RewardActivity(() -> 1000, () -> 10_000L);
        int threads = 8, perThread = 20_000;
        UUID[][] ids = new UUID[threads][perThread];
        for (UUID[] row : ids) for (int i = 0; i < perThread; i++) row[i] = UUID.randomUUID();
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        java.util.List<java.util.concurrent.Future<?>> done = new java.util.ArrayList<>();
        for (UUID[] row : ids) done.add(pool.submit(() -> { start.await(); for (UUID id : row) activity.action(id); return null; }));
        start.countDown();
        for (java.util.concurrent.Future<?> f : done) f.get(30, java.util.concurrent.TimeUnit.SECONDS);
        pool.shutdown();
        long lost = java.util.Arrays.stream(ids).flatMap(java.util.Arrays::stream).filter(id -> activity.eligible(id, 1000, 2000) == 0).count();
        assertEquals(0, lost, "every player's activity is kept");
    }
    @Test void givenDisabledPolicy_whenIdle_thenExistingAccrualIsPreserved() {
        assertEquals(50_000, new RewardActivity(() -> 0, () -> 0).eligible(UUID.randomUUID(), 1, 50_001));
    }
}
