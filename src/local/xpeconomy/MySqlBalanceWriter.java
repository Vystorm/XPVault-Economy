package local.xpeconomy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** Writes a complete snapshot atomically without Connector/J's executeBatch cleanup path. */
final class MySqlBalanceWriter {
    private MySqlBalanceWriter() { }

    static void save(Connection connection, String table, Collection<StoredAccount> dirty,
                     Map<UUID, StoredAccount> baseline) throws SQLException {
        if (dirty.isEmpty()) return;
        if (!table.matches("[A-Za-z0-9_]+")) throw new IllegalArgumentException("Invalid balance table");
        connection.setAutoCommit(false);
        try {
            for (StoredAccount account : dirty) {
                StoredAccount previous = baseline.get(account.uuid());
                String sql = previous == null
                        ? "INSERT INTO `" + table + "` (player_name,balance,initialized,uuid) VALUES (?,?,?,?)"
                        : "UPDATE `" + table + "` SET player_name=?,balance=?,initialized=? WHERE uuid=?"
                                + " AND BINARY player_name=? AND balance=? AND initialized=?";
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    statement.setString(1, account.name() == null ? "" : account.name());
                    statement.setLong(2, account.balance());
                    statement.setBoolean(3, account.initialized());
                    statement.setString(4, account.uuid().toString());
                    if (previous != null) {
                        statement.setString(5, previous.name());
                        statement.setLong(6, previous.balance());
                        statement.setBoolean(7, previous.initialized());
                    }
                    if (statement.executeUpdate() != 1)
                        throw new SQLException("Balance conflict for " + account.uuid() + "; transaction rolled back.");
                }
            }
            connection.commit();
        } catch (SQLException | RuntimeException failure) {
            try {
                connection.rollback();
            } catch (SQLException rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
            }
            throw failure;
        }
    }
}
