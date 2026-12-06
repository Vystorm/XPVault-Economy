package local.xpeconomy;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

final class LiteMode extends EconomyAccounts implements EconomyPlugin.Mode, Listener {
    static final String START_XP_KEY = "lite_start_xp";
    static final String NOTICE = "Running in Lite mode. Install Vystorm Core for menus, settings and more: https://www.spigotmc.org/resources/vystorm-core.139848/";
    private final JavaPlugin owner;

    LiteMode(JavaPlugin owner) { this.owner = owner; }

    @Override public void onEnable() {
        var server = owner.getServer();
        String problem = YamlCheck.problem(new java.io.File(owner.getDataFolder(), "config.yml"));
        if (problem != null) {
            owner.getLogger().severe("config.yml has a YAML error at " + problem + ". Economy startup stopped.");
            server.getPluginManager().disablePlugin(owner);
            return;
        }
        var services = server.getServicesManager();
        services.register(Economy.class, new XPEconomyProvider(this), owner, ServicePriority.Highest);
        services.register(net.milkbowl.vault2.economy.Economy.class, new XPEconomyProviderV2(this), owner, ServicePriority.Highest);
        server.getPluginManager().registerEvents(this, owner);
        server.getOnlinePlayers().forEach(this::rememberStartingBalance);
        owner.getLogger().info(NOTICE);
    }

    @Override public void onDisable() { owner.getServer().getServicesManager().unregisterAll(owner); }

    @EventHandler public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        rememberStartingBalance(player);
        if (player.isOp()) player.sendMessage(NOTICE);
    }

    private void rememberStartingBalance(Player player) {
        var key = new NamespacedKey(owner, START_XP_KEY);
        var data = player.getPersistentDataContainer();
        if (!data.has(key, PersistentDataType.LONG))
            data.set(key, PersistentDataType.LONG, points(player));
    }

    static long points(Player player) {
        long level = player.getLevel();
        if (level > 30_000) return Integer.MAX_VALUE;
        long base = level <= 16 ? level * (level + 6)
                : level <= 31 ? (5 * level * level - 81 * level + 720) / 2
                : (9 * level * level - 325 * level + 4440) / 2;
        return base + Math.round(player.getExp() * player.getExpToLevel());
    }

    @Override long balance(OfflinePlayer account) {
        Player player = account.getPlayer();
        return player == null ? 0 : points(player);
    }

    @Override TransactionResult withdraw(OfflinePlayer player, long amount) { return change(player, amount, false); }
    @Override TransactionResult deposit(OfflinePlayer player, long amount) { return change(player, amount, true); }

    private TransactionResult change(OfflinePlayer account, long amount, boolean deposit) {
        if (!Bukkit.isPrimaryThread()) return TransactionResult.failure(0, "XP changes require the server thread.");
        Player player = account.getPlayer();
        if (player == null) return TransactionResult.failure(0, "The player must be online.");
        long current = points(player);
        if (amount < 0 || amount > maxBalance()) return TransactionResult.failure(current, "Invalid XP amount.");
        long next = deposit ? current + amount : current - amount;
        if (next < 0) return TransactionResult.failure(current, "Not enough XP.");
        if (next > maxBalance()) return TransactionResult.failure(current, "Maximum balance exceeded.");
        if (amount > 0) {
            long[] progress = BalanceRanking.levelProgress(next);
            player.setLevel((int) progress[0]);
            player.setExp((float) progress[1] / progress[2]);
            player.setTotalExperience((int) next);
        }
        return TransactionResult.success(amount, next);
    }

    @Override boolean isEnabled() { return owner.isEnabled(); }
    @Override OfflinePlayer resolveKnownPlayer(String name) { return name == null ? null : Bukkit.getPlayerExact(name); }
    @Override boolean hasAccount(UUID id) { return Bukkit.getPlayer(id) != null; }
    @Override boolean createAccount(OfflinePlayer player) { return player.isOnline(); }
    @Override boolean createAccount(UUID id, String name) { return hasAccount(id); }
    @Override boolean renameAccount(UUID id, String name) { return false; }
    @Override Optional<String> accountName(UUID id) { return Optional.ofNullable(Bukkit.getPlayer(id)).map(Player::getName); }
    @Override Map<UUID, String> accountNames() {
        return Bukkit.getOnlinePlayers().stream().collect(Collectors.toMap(Player::getUniqueId, Player::getName));
    }
    @Override long maxBalance() { return 2_000_000_000L; }
    @Override String currencyPlural() { return "XP"; }
    @Override String currencySingular() { return "XP"; }
    @Override String formatPointsForApi(long points) { return points + " XP"; }
    @Override String apiLanguage() { return "en"; }
    @Override String errorText(String language, String key) { return key; }
    @Override String apiText(String key, Object... values) {
        return switch (key) {
            case "vault.invalid-amount", "vault.invalid-amount-value" -> "Use a whole, non-negative XP amount.";
            case "vault.unknown-account" -> "The player must be online.";
            case "vault.no-banks" -> "Banks require Vystorm Core.";
            default -> "Unsupported currency.";
        };
    }
    @Override BankLedger vaultBanks() { return null; }
    @Override Object transactionLock() { return this; }
}
