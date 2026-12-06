package local.xpeconomy;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;

/** Inventory and verify an exact backup of a saved local wallet file before switching storage. */
record MigrationPreview(int accounts, long xp, Path backup) {
    static MigrationPreview inspect(Path source, boolean legacy, Path backups) throws Exception {
        byte[] bytes = Files.readAllBytes(source);
        String contents = new String(bytes, StandardCharsets.UTF_8);
        int accounts = 0;
        long total = 0;
        if (legacy) {
            var yaml = new YamlConfiguration();
            yaml.loadFromString(contents);
            var rows = yaml.getConfigurationSection("accounts");
            if (rows == null) throw new IOException("Missing accounts in " + source.getFileName());
            for (String id : rows.getKeys(false)) {
                UUID.fromString(id);
                Object value = rows.get(id + ".balance");
                if (!(value instanceof Long || value instanceof Integer)) throw new IOException("Invalid balance for " + id);
                total = add(total, ((Number) value).longValue());
                accounts++;
            }
        } else {
            var root = JsonParser.parseString(contents).getAsJsonObject();
            if (root.get("schema").getAsInt() != LocalBalanceStore.SCHEMA) throw new IOException("Unknown wallet schema");
            var rows = root.getAsJsonObject("data").getAsJsonObject("accounts");
            for (var entry : rows.entrySet()) {
                UUID.fromString(entry.getKey());
                total = add(total, entry.getValue().getAsJsonObject().get("balance").getAsBigDecimal().longValueExact());
                accounts++;
            }
        }
        Files.createDirectories(backups);
        byte[] digest = digest(bytes);
        String name = (legacy ? "legacy-" : "local-") + HexFormat.of().formatHex(digest) + ".yml";
        Path backup = backups.resolve(name);
        if (!Files.exists(backup)) {
            Path temp = Files.createTempFile(backups, "wallet-", ".tmp");
            try {
                Files.write(temp, bytes);
                Files.move(temp, backup, StandardCopyOption.ATOMIC_MOVE);
            } finally { Files.deleteIfExists(temp); }
        }
        if (!MessageDigest.isEqual(digest, digest(Files.readAllBytes(backup)))) throw new IOException("Backup verification failed");
        return new MigrationPreview(accounts, total, backup);
    }

    private static long add(long total, long amount) throws IOException {
        if (amount < 0 || amount > Integer.MAX_VALUE) throw new IOException("Balance outside wallet range");
        return Math.addExact(total, amount);
    }

    private static byte[] digest(byte[] bytes) throws NoSuchAlgorithmException {
        return MessageDigest.getInstance("SHA-256").digest(bytes);
    }
}
