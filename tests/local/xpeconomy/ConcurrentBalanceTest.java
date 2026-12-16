package local.xpeconomy;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * /pay race safety (ExcellentEconomy #78): many threads (other plugins call Vault from async tasks) withdraw and
 * deposit at once. Check and change of a balance must be one step: no balance goes below zero, no money appears.
 */
class ConcurrentBalanceTest {
    @BeforeAll static void server() throws Exception {
        if (Bukkit.getServer() == null) {
            Server server = mock(Server.class);
            when(server.getLogger()).thenReturn(java.util.logging.Logger.getLogger("test"));
            when(server.getPlayer(any(UUID.class))).thenReturn(null);
            // Bukkit.setServer asks for build info a test has not got; the field is enough here
            var field = Bukkit.class.getDeclaredField("server");
            field.setAccessible(true);
            field.set(null, server);
        }
    }

    private static XPVaultEconomy economy() throws Exception {
        XPVaultEconomy economy = new XPVaultEconomy(mock(JavaPlugin.class));
        var maximum = XPVaultEconomy.class.getDeclaredField("maximumBalance");
        maximum.setAccessible(true);
        maximum.setLong(economy, Integer.MAX_VALUE);
        return economy;
    }

    private static OfflinePlayer player(String name) {
        OfflinePlayer player = mock(OfflinePlayer.class);
        UUID id = UUID.nameUUIDFromBytes(name.getBytes());
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn(name);
        return player;
    }

    @Test void parallelWithdrawalsNeverSpendMoreThanTheBalance() throws Exception {
        XPVaultEconomy economy = economy();
        OfflinePlayer payer = player("Payer");
        assertTrue(economy.deposit(payer, 1_000).success());
        AtomicInteger successes = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        for (int i = 0; i < 3_000; i++) pool.execute(() -> {
            try { start.await(); } catch (InterruptedException stop) { return; }
            if (economy.withdraw(payer, 1).success()) successes.incrementAndGet();
        });
        start.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
        assertEquals(1_000, successes.get(), "exactly the balance could be spent");
        assertEquals(0, economy.balance(payer));
    }

    @Test void parallelPaymentsKeepTheTotal() throws Exception {
        XPVaultEconomy economy = economy();
        OfflinePlayer[] players = {player("A"), player("B"), player("C"), player("D")};
        for (OfflinePlayer player : players) economy.deposit(player, 500);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        for (int i = 0; i < 4_000; i++) {
            OfflinePlayer from = players[i % 4], to = players[(i * 7 + 1) % 4];
            long amount = 1 + i % 13;
            pool.execute(() -> {
                try { start.await(); } catch (InterruptedException stop) { return; }
                // a Vault payment as plugins do it: withdraw, then deposit what was withdrawn
                if (economy.withdraw(from, amount).success()) assertTrue(economy.deposit(to, amount).success());
            });
        }
        start.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
        long total = 0;
        for (OfflinePlayer player : players) {
            long balance = economy.balance(player);
            assertTrue(balance >= 0);
            total += balance;
        }
        assertEquals(2_000, total, "no XP appeared or vanished");
    }
}
