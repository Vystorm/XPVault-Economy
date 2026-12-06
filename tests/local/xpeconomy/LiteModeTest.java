package local.xpeconomy;

import org.bukkit.entity.Player;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.mockito.MockedStatic;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LiteModeTest {
    private final XPEconomyProvider vault = new XPEconomyProvider(new LiteMode(null));

    @Test void withdrawalUsesCurrentLevelAndProgress() {
        Player player = mock(Player.class);
        when(player.getLevel()).thenReturn(16);
        when(player.getExp()).thenReturn(0.5f);
        when(player.getExpToLevel()).thenReturn(42);
        assertEquals(373, LiteMode.points(player));
        when(player.getPlayer()).thenReturn(player);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            assertTrue(vault.withdrawPlayer(player, 22).transactionSuccess());
            assertTrue(vault.depositPlayer(player, 21).transactionSuccess());
        }
        verify(player).setLevel(15);
        verify(player).setExp(36f / 37);
        verify(player).setTotalExperience(351);
    }

    @Test void rejectsInvalidBookingsWithoutTouchingTheBar() {
        Player player = mock(Player.class);
        when(player.getPlayer()).thenReturn(player);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            for (double amount : new double[]{1, -1, 0.1, Double.NaN, Double.POSITIVE_INFINITY})
                assertFalse(vault.withdrawPlayer(player, amount).transactionSuccess());
            assertFalse(vault.depositPlayer(mock(OfflinePlayer.class), 1).transactionSuccess());
        }
        verify(player, never()).setExp(anyFloat());
    }
}
