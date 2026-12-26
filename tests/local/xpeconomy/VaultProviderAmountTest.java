package local.xpeconomy;

import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/** Vault amounts with decimals: costs round up to whole XP points, payouts round down, so rounding never creates XP. */
class VaultProviderAmountTest {
    private static final UUID ID = UUID.fromString("00000000-0000-0000-0000-000000000042");

    /** In-memory account with one balance; records every change the adapters ask for. */
    static final class Accounts extends EconomyAccounts {
        long balance;
        long lastWithdraw = -1, lastDeposit = -1;
        final long max;
        Accounts(long balance, long max) { this.balance = balance; this.max = max; }
        @Override boolean isEnabled() { return true; }
        @Override boolean hasAccount(UUID uuid) { return true; }
        @Override boolean createAccount(OfflinePlayer player) { return true; }
        @Override boolean createAccount(UUID uuid, String name) { return true; }
        @Override boolean renameAccount(UUID uuid, String newName) { return true; }
        @Override Map<UUID, String> accountNames() { return Map.of(); }
        @Override Optional<String> accountName(UUID uuid) { return Optional.empty(); }
        @Override long balance(OfflinePlayer player) { return balance; }
        @Override TransactionResult withdraw(OfflinePlayer player, long amount) {
            lastWithdraw = amount;
            if (amount > balance) return TransactionResult.failure(balance, "error.insufficient");
            balance -= amount;
            return TransactionResult.success(amount, balance);
        }
        @Override TransactionResult deposit(OfflinePlayer player, long amount) {
            lastDeposit = amount;
            if (amount > max - balance) return TransactionResult.failure(balance, "error.maximum-exceeded");
            balance += amount;
            return TransactionResult.success(amount, balance);
        }
        @Override OfflinePlayer resolveKnownPlayer(String name) { return null; }
        @Override String currencySingular() { return "XP"; }
        @Override String currencyPlural() { return "XP"; }
        @Override long maxBalance() { return max; }
        @Override String apiLanguage() { return "en"; }
        @Override String apiText(String key, Object... placeholders) { return key; }
        @Override String errorText(String language, String key) { return key; }
        @Override String formatPointsForApi(long points) { return points + " XP"; }
        @Override Object transactionLock() { return this; }
        @Override BankLedger vaultBanks() { return null; }
    }

    private static OfflinePlayer player() {
        OfflinePlayer player = mock(OfflinePlayer.class);
        when(player.getUniqueId()).thenReturn(ID);
        return player;
    }

    @Test
    void legacyWithdrawRoundsCostUp() {
        Accounts accounts = new Accounts(20, 1_000);
        XPEconomyProvider vault = new XPEconomyProvider(accounts);
        EconomyResponse response = vault.withdrawPlayer(player(), 9.99);
        assertTrue(response.transactionSuccess(), response.errorMessage);
        assertEquals(10, accounts.lastWithdraw);
        assertEquals(10, accounts.balance);
        assertTrue(vault.withdrawPlayer(player(), 0.01).transactionSuccess());
        assertEquals(1, accounts.lastWithdraw);
        assertEquals(9, accounts.balance);
    }

    @Test
    void legacyWholeAmountsStayExact() {
        Accounts accounts = new Accounts(20, 1_000);
        XPEconomyProvider vault = new XPEconomyProvider(accounts);
        assertTrue(vault.withdrawPlayer(player(), 5.0).transactionSuccess());
        assertEquals(15, accounts.balance);
        assertTrue(vault.depositPlayer(player(), 5.0).transactionSuccess());
        assertEquals(20, accounts.balance);
    }

    @Test
    void legacyDepositRoundsDown() {
        Accounts accounts = new Accounts(0, 1_000);
        XPEconomyProvider vault = new XPEconomyProvider(accounts);
        EconomyResponse response = vault.depositPlayer(player(), 12.5);
        assertTrue(response.transactionSuccess(), response.errorMessage);
        assertEquals(12, accounts.balance);
        assertTrue(vault.depositPlayer(player(), 0.99).transactionSuccess());
        assertEquals(12, accounts.balance);
    }

    @Test
    void legacyHasComparesWithRoundedUpCost() {
        Accounts accounts = new Accounts(12, 1_000);
        XPEconomyProvider vault = new XPEconomyProvider(accounts);
        assertTrue(vault.has(player(), 12.0));
        assertTrue(vault.has(player(), 11.5));
        assertFalse(vault.has(player(), 12.5));
        assertFalse(vault.withdrawPlayer(player(), 12.5).transactionSuccess());
        assertEquals(12, accounts.balance);
    }

    @Test
    void legacyStillRejectsNegativeAndNonFiniteAmounts() {
        Accounts accounts = new Accounts(12, 1_000);
        XPEconomyProvider vault = new XPEconomyProvider(accounts);
        assertFalse(vault.has(player(), -1.0));
        assertFalse(vault.withdrawPlayer(player(), Double.NaN).transactionSuccess());
        assertFalse(vault.depositPlayer(player(), Double.POSITIVE_INFINITY).transactionSuccess());
        assertFalse(vault.depositPlayer(player(), -0.5).transactionSuccess());
        assertFalse(vault.depositPlayer(player(), 1_000.5).transactionSuccess());
        assertEquals(12, accounts.balance);
        assertEquals(-1, accounts.lastWithdraw);
        assertEquals(-1, accounts.lastDeposit);
    }

    @Test
    void vault2RoundsTheSameWay() {
        Accounts accounts = new Accounts(20, 1_000);
        XPEconomyProviderV2 vault = new XPEconomyProviderV2(accounts);
        OfflinePlayer player = player();
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getOfflinePlayer(ID)).thenReturn(player);
            assertTrue(vault.has("Test", ID, new BigDecimal("19.01")));
            assertFalse(vault.has("Test", ID, new BigDecimal("20.01")));
            assertTrue(vault.withdraw("Test", ID, new BigDecimal("9.99")).transactionSuccess());
            assertEquals(10, accounts.balance);
            assertTrue(vault.deposit("Test", ID, new BigDecimal("12.5")).transactionSuccess());
            assertEquals(22, accounts.balance);
            assertTrue(vault.deposit("Test", ID, new BigDecimal("3")).transactionSuccess());
            assertEquals(25, accounts.balance);
            assertFalse(vault.withdraw("Test", ID, new BigDecimal("-1")).transactionSuccess());
            assertFalse(vault.deposit("Test", ID, null).transactionSuccess());
            assertFalse(vault.deposit("Test", ID, new BigDecimal("1000.5")).transactionSuccess());
            assertEquals(25, accounts.balance);
        }
    }
}
