package local.xpeconomy;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Balances of another economy plugin, read once for {@code /economy admin import} (1.32.0, EssentialsX #3099):
 * EssentialsX keeps one {@code userdata/<uuid>.yml} per player with {@code money}, CMI keeps a {@code users} table in
 * {@code cmi.sqlite.db}. Nothing is written to their files. Money becomes whole XP points at a rate (XP per 1 money),
 * rounded down; accounts with nothing to import are skipped. Each player is imported once per source.
 */
final class ForeignBalances {
    enum Source {
        ESSENTIALS("Essentials/userdata"), CMI("CMI/cmi.sqlite.db");
        final String path;
        Source(String path) { this.path = path; }
        static Source of(String text) {
            if (text == null) return null;
            return switch (text.toLowerCase(Locale.ROOT)) {
                case "essentials", "essentialsx", "ess" -> ESSENTIALS;
                case "cmi" -> CMI;
                default -> null;
            };
        }
        String key() { return name().toLowerCase(Locale.ROOT); }
    }

    record Entry(UUID id, String name, BigDecimal money) {}

    /** What an import would do: accounts that get XP, their sum, players skipped (empty, broken or imported before). */
    record Plan(List<Entry> entries, long total, int skipped) {}

    static final BigDecimal MAX_RATE = BigDecimal.valueOf(1_000_000);

    private ForeignBalances() {}

    /** XP per 1 money; null when the text is no positive number up to {@link #MAX_RATE}. */
    static BigDecimal rate(String text) {
        if (text == null || text.isBlank()) return BigDecimal.ONE;
        try {
            BigDecimal rate = new BigDecimal(text.strip().replace(',', '.'));
            return rate.signum() > 0 && rate.compareTo(MAX_RATE) <= 0 ? rate : null;
        } catch (NumberFormatException notANumber) { return null; }
    }

    /** Whole XP points for {@code money} at {@code rate}, rounded down, never below 0 or above Integer.MAX_VALUE. */
    static long points(BigDecimal money, BigDecimal rate) {
        if (money == null || money.signum() <= 0) return 0;
        BigDecimal points = money.multiply(rate).setScale(0, RoundingMode.DOWN);
        return points.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) > 0 ? Integer.MAX_VALUE : points.longValue();
    }

    static Plan plan(List<Entry> found, BigDecimal rate, Set<UUID> importedBefore) {
        List<Entry> entries = new ArrayList<>();
        long total = 0;
        int skipped = 0;
        Set<UUID> seen = new HashSet<>();
        for (Entry entry : found) {
            long points = points(entry.money(), rate);
            if (points <= 0 || importedBefore.contains(entry.id()) || !seen.add(entry.id())) { skipped++; continue; }
            entries.add(entry);
            total = Math.addExact(total, points);
        }
        return new Plan(List.copyOf(entries), total, skipped);
    }

    /** EssentialsX: every {@code <uuid>.yml} in {@code userdata}; files that are not a player or cannot be read are left out. */
    static List<Entry> essentials(Path userdata) throws IOException {
        if (!Files.isDirectory(userdata)) throw new IOException("missing " + userdata.getFileName());
        List<Entry> entries = new ArrayList<>();
        try (var files = Files.list(userdata)) {
            for (Path file : files.sorted().toList()) {
                String fileName = file.getFileName().toString();
                if (!fileName.endsWith(".yml")) continue;
                UUID id;
                try { id = UUID.fromString(fileName.substring(0, fileName.length() - 4)); }
                catch (IllegalArgumentException notAPlayer) { continue; }
                YamlConfiguration yaml = new YamlConfiguration();
                try { yaml.loadFromString(Files.readString(file)); }
                catch (Exception broken) { continue; }
                BigDecimal money = money(yaml.get("money"));
                if (money == null) continue;
                String name = yaml.getString("last-account-name", yaml.getString("lastAccountName", ""));
                entries.add(new Entry(id, name, money));
            }
        }
        return entries;
    }

    /** CMI: rows of the {@code users} table; the uuid, name and balance columns are found by their names. */
    static List<Entry> cmi(Path database) throws Exception {
        if (!Files.isRegularFile(database)) throw new IOException("missing " + database.getFileName());
        try { Class.forName("org.sqlite.JDBC"); }
        catch (ClassNotFoundException missing) { throw new IOException("this server has no SQLite driver"); }
        List<Map<String, Object>> rows = new ArrayList<>();
        try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + database.toAbsolutePath());
             var statement = connection.createStatement();
             var result = statement.executeQuery("SELECT * FROM users")) {
            var meta = result.getMetaData();
            while (result.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int column = 1; column <= meta.getColumnCount(); column++)
                    row.put(meta.getColumnLabel(column), result.getObject(column));
                rows.add(row);
            }
        }
        return rows(rows);
    }

    /** Table rows to entries: uuid column (player_uuid/uuid), name column (username/name), balance column (balance/money). */
    static List<Entry> rows(List<Map<String, Object>> rows) {
        List<Entry> entries = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Object id = column(row, "player_uuid", "uuid"), name = column(row, "username", "name", "player_name"),
                    money = column(row, "balance", "money");
            if (id == null) continue;
            UUID uuid;
            try { uuid = UUID.fromString(id.toString().strip()); }
            catch (IllegalArgumentException notAPlayer) { continue; }
            BigDecimal amount = money(money);
            if (amount != null) entries.add(new Entry(uuid, name == null ? "" : name.toString(), amount));
        }
        return entries;
    }

    private static Object column(Map<String, Object> row, String... names) {
        for (String wanted : names)
            for (var cell : row.entrySet())
                if (cell.getKey() != null && cell.getKey().equalsIgnoreCase(wanted)) return cell.getValue();
        return null;
    }

    private static BigDecimal money(Object value) {
        if (value == null) return null;
        try { return new BigDecimal(value.toString().strip()); }
        catch (NumberFormatException notANumber) { return null; }
    }

    /** Players imported from {@code source} before, kept in {@code data/imported-<source>.txt} (one uuid per line). */
    static Set<UUID> importedBefore(Path file) throws IOException {
        Set<UUID> ids = new HashSet<>();
        if (!Files.isRegularFile(file)) return ids;
        for (String line : Files.readAllLines(file)) {
            try { if (!line.isBlank()) ids.add(UUID.fromString(line.strip())); }
            catch (IllegalArgumentException ignored) { /* hand-edited line */ }
        }
        return ids;
    }

    static byte[] encode(Collection<UUID> ids) {
        StringBuilder text = new StringBuilder();
        ids.stream().map(UUID::toString).sorted().forEach(id -> text.append(id).append('\n'));
        return text.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }
}
