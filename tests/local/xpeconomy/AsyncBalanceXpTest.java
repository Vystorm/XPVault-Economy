package local.xpeconomy;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Wave 2 follow-up: another plugin changes an online player's balance from an async task. The change reaches the XP
 * as a difference on the server thread, so XP the player gained after the last sync is kept.
 */
class AsyncBalanceXpTest {
    private Server server;
    private final List<Runnable> mainThreadTasks = new ArrayList<>();

    private Server server() throws Exception {
        if (Bukkit.getServer() == null) {
            Server fresh = mock(Server.class);
            when(fresh.getLogger()).thenReturn(java.util.logging.Logger.getLogger("test"));
            var field = Bukkit.class.getDeclaredField("server");
            field.setAccessible(true);
            field.set(null, fresh);
        }
        return Bukkit.getServer();
    }

    @AfterEach void quiet() {
        if (server != null && mockingDetails(server).isMock()) when(server.isPrimaryThread()).thenReturn(false);
    }

    @Test void differenceTargetKeepsBounds() {
        assertEquals(150, XPVaultEconomy.differenceTarget(100, 50, 1_000));
        assertEquals(0, XPVaultEconomy.differenceTarget(30, -50, 1_000), "never below zero");
        assertEquals(1_000, XPVaultEconomy.differenceTarget(990, 50, 1_000), "gains stop at the maximum");
        assertEquals(1_200, XPVaultEconomy.differenceTarget(1_250, -50, 1_000), "a loss above the maximum stays a loss");
        assertEquals(Integer.MAX_VALUE, XPVaultEconomy.differenceTarget(Integer.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE));
    }

    @Test void asyncDepositAddsToTheLiveXpOnTheServerThread() throws Exception {
        server = server();
        org.junit.jupiter.api.Assumptions.assumeTrue(mockingDetails(server).isMock(), "needs the mocked test server");
        Thread testThread = Thread.currentThread();
        when(server.isPrimaryThread()).thenAnswer(call -> Thread.currentThread() == testThread);
        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        when(server.getScheduler()).thenReturn(scheduler);
        when(scheduler.runTask(any(org.bukkit.plugin.Plugin.class), any(Runnable.class))).thenAnswer(call -> {
            synchronized (mainThreadTasks) { mainThreadTasks.add(call.getArgument(1)); }
            return mock(org.bukkit.scheduler.BukkitTask.class); // a scheduled task, as on a server
        });

        UUID id = UUID.nameUUIDFromBytes("AsyncXp".getBytes());
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn("AsyncXp");
        when(player.isOnline()).thenReturn(true);
        when(server.getPlayer(id)).thenReturn(player);

        AtomicInteger liveXp = new AtomicInteger(1_000);
        var core = mock(Vystorm.vystorm_core.API.class, RETURNS_DEEP_STUBS);
        // Core's real task parts: "owns" asks the (mocked) server thread, player work goes through the test scheduler
        when(core.tasks()).thenReturn(Vystorm.vystorm_core.schedule.TaskGroupInterface.DEFAULT);
        var players = core.player();
        when(players.experience(player)).thenAnswer(call -> liveXp.get());
        doAnswer(call -> { liveXp.set(call.getArgument(1)); return null; }).when(players).setExperience(eq(player), anyInt());

        XPVaultEconomy economy = new XPVaultEconomy(mock(JavaPlugin.class));
        set(economy, "maximumBalance", (long) Integer.MAX_VALUE);
        set(economy, "core", core);
        // first contact on the server thread: the account starts at the live 1000 XP
        assertEquals(1_000, economy.balance(player));

        // the player picks up 200 XP; no sync has run yet
        liveXp.addAndGet(200);
        // another plugin pays 500 from an async task
        Thread async = new Thread(() -> assertTrue(economy.deposit(player, 500).success()));
        async.start();
        async.join();
        assertEquals(1_200, liveXp.get(), "nothing is set from the other thread");
        assertEquals(1, mainThreadTasks.size(), "the change waits for the server thread");

        mainThreadTasks.removeFirst().run();
        assertEquals(1_700, liveXp.get(), "1000 + 200 picked up + 500 paid: the payment is added, the orbs are kept");
        assertEquals(1_700, economy.balance(player));

        // an async withdrawal works the same way
        Thread take = new Thread(() -> assertTrue(economy.withdraw(player, 300).success()));
        take.start();
        take.join();
        liveXp.addAndGet(-100); // the player enchants meanwhile
        mainThreadTasks.removeFirst().run();
        assertEquals(1_300, liveXp.get(), "1700 - 100 spent - 300 withdrawn");
    }

    @Test void playerLeftBeforeTheServerThreadRan() throws Exception {
        server = server();
        org.junit.jupiter.api.Assumptions.assumeTrue(mockingDetails(server).isMock(), "needs the mocked test server");
        when(server.isPrimaryThread()).thenReturn(false);
        UUID id = UUID.nameUUIDFromBytes("LeftXp".getBytes());
        when(server.getPlayer(id)).thenReturn(null);
        var core = mock(Vystorm.vystorm_core.API.class, RETURNS_DEEP_STUBS);
        XPVaultEconomy economy = new XPVaultEconomy(mock(JavaPlugin.class));
        set(economy, "maximumBalance", (long) Integer.MAX_VALUE);
        set(economy, "core", core);
        org.bukkit.OfflinePlayer offline = mock(org.bukkit.OfflinePlayer.class);
        when(offline.getUniqueId()).thenReturn(id);
        when(offline.getName()).thenReturn("LeftXp");
        assertTrue(economy.deposit(offline, 800).success());
        // the quit stored 800; a delta queued before the quit arrives afterwards
        economy.applyDifference(id, 250);
        assertEquals(1_050, economy.balance(offline));
    }

    private static void set(Object target, String name, Object value) throws Exception {
        var field = XPVaultEconomy.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
