package local.xpeconomy;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Import of EssentialsX and CMI balances (1.32.0). */
class ForeignBalancesTest {
    private static final UUID A = UUID.fromString("00000000-0000-0000-0000-00000000000a"),
            B = UUID.fromString("00000000-0000-0000-0000-00000000000b"),
            C = UUID.fromString("00000000-0000-0000-0000-00000000000c");

    @Test void essentialsUserdataIsReadAndBrokenFilesAreLeftOut(@TempDir Path folder) throws Exception {
        Path userdata = Files.createDirectories(folder.resolve("Essentials/userdata"));
        Files.writeString(userdata.resolve(A + ".yml"), "money: '1234.56'\nlast-account-name: Alex\n");
        Files.writeString(userdata.resolve(B + ".yml"), "money: 7\nlastAccountName: Bea\n");
        Files.writeString(userdata.resolve(C + ".yml"), "money: [broken\n");
        Files.writeString(userdata.resolve("npc_shop.yml"), "money: '99'\n");
        Files.writeString(userdata.resolve("notes.txt"), "money: 5");
        List<ForeignBalances.Entry> found = ForeignBalances.essentials(userdata);
        assertEquals(List.of(new ForeignBalances.Entry(A, "Alex", new BigDecimal("1234.56")),
                new ForeignBalances.Entry(B, "Bea", new BigDecimal("7"))), found);
        assertThrows(java.io.IOException.class, () -> ForeignBalances.essentials(folder.resolve("missing")));
    }

    @Test void cmiRowsAreFoundByColumnNames() {
        Map<String, Object> alex = new LinkedHashMap<>(), bea = new LinkedHashMap<>(), broken = new LinkedHashMap<>();
        alex.put("id", 1); alex.put("player_uuid", A.toString()); alex.put("username", "Alex"); alex.put("Balance", 250.75d);
        bea.put("PLAYER_UUID", B.toString()); bea.put("UserName", "Bea"); bea.put("balance", "12");
        broken.put("player_uuid", "not-a-uuid"); broken.put("Balance", 5);
        assertEquals(List.of(new ForeignBalances.Entry(A, "Alex", new BigDecimal("250.75")),
                new ForeignBalances.Entry(B, "Bea", new BigDecimal("12"))), ForeignBalances.rows(List.of(alex, bea, broken)));
    }

    @Test void moneyBecomesWholePointsRoundedDown() {
        assertEquals(1234, ForeignBalances.points(new BigDecimal("1234.99"), BigDecimal.ONE));
        assertEquals(2469, ForeignBalances.points(new BigDecimal("1234.56"), new BigDecimal("2")));
        assertEquals(0, ForeignBalances.points(new BigDecimal("-5"), BigDecimal.ONE), "debts are not imported");
        assertEquals(Integer.MAX_VALUE, ForeignBalances.points(new BigDecimal("1e30"), BigDecimal.ONE));
        assertEquals(new BigDecimal("0.5"), ForeignBalances.rate("0,5"));
        assertEquals(BigDecimal.ONE, ForeignBalances.rate(null));
        assertNull(ForeignBalances.rate("0"));
        assertNull(ForeignBalances.rate("-1"));
        assertNull(ForeignBalances.rate("lots"));
        assertNull(ForeignBalances.rate("2000000"));
    }

    @Test void aPlayerIsImportedOnlyOnce(@TempDir Path folder) throws Exception {
        List<ForeignBalances.Entry> found = List.of(new ForeignBalances.Entry(A, "Alex", new BigDecimal("100")),
                new ForeignBalances.Entry(B, "Bea", new BigDecimal("0.4")),
                new ForeignBalances.Entry(C, "Cid", new BigDecimal("50")),
                new ForeignBalances.Entry(A, "Alex", new BigDecimal("100")));
        ForeignBalances.Plan first = ForeignBalances.plan(found, BigDecimal.ONE, Set.of());
        assertEquals(2, first.entries().size());
        assertEquals(150, first.total());
        assertEquals(2, first.skipped(), "under one point and the duplicate row");

        Path marker = folder.resolve("imported-essentials.txt");
        assertTrue(ForeignBalances.importedBefore(marker).isEmpty());
        Files.write(marker, ForeignBalances.encode(List.of(A)));
        Set<UUID> before = ForeignBalances.importedBefore(marker);
        assertEquals(Set.of(A), before);
        ForeignBalances.Plan second = ForeignBalances.plan(found, BigDecimal.ONE, before);
        assertEquals(List.of(C), second.entries().stream().map(ForeignBalances.Entry::id).toList());
        assertEquals(50, second.total());
    }

    @Test void sourcesByName() {
        assertEquals(ForeignBalances.Source.ESSENTIALS, ForeignBalances.Source.of("EssentialsX"));
        assertEquals(ForeignBalances.Source.CMI, ForeignBalances.Source.of("cmi"));
        assertNull(ForeignBalances.Source.of("iconomy"));
    }
}
