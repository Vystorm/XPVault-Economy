package local.xpeconomy;

import org.bukkit.OfflinePlayer;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Account operations used by both Vault adapters. */
abstract class EconomyAccounts {
    abstract boolean isEnabled();
    abstract boolean hasAccount(UUID uuid);
    abstract boolean createAccount(OfflinePlayer player);
    abstract boolean createAccount(UUID uuid, String name);
    abstract boolean renameAccount(UUID uuid, String newName);
    abstract Map<UUID, String> accountNames();
    abstract Optional<String> accountName(UUID uuid);
    abstract long balance(OfflinePlayer player);
    abstract TransactionResult withdraw(OfflinePlayer player, long amount);
    abstract TransactionResult deposit(OfflinePlayer player, long amount);
    abstract OfflinePlayer resolveKnownPlayer(String name);
    abstract String currencySingular();
    abstract String currencyPlural();
    abstract long maxBalance();
    abstract String apiLanguage();
    abstract String apiText(String key, Object... placeholders);
    abstract String errorText(String language, String key);
    abstract String formatPointsForApi(long points);
    abstract Object transactionLock();
    boolean bankDepositsEnabled() { return true; }
    abstract BankLedger vaultBanks();
}
