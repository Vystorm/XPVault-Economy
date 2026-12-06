package local.xpeconomy;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import Vystorm.vystorm_core.compat.dialog.*;
import Vystorm.vystorm_core.lang.Lang;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EconomyDialogTest {
    @TempDir Path dir;
    final API core = mock(API.class, RETURNS_DEEP_STUBS);
    final JavaPlugin owner = mock(JavaPlugin.class);
    final Player viewer = mock(Player.class, RETURNS_DEEP_STUBS);
    final UUID self = UUID.randomUUID();
    final XPVaultEconomy plugin = spy(new XPVaultEconomy(owner));
    DialogRequest screen;

    void field(String name, Object value) throws Exception {
        var field = XPVaultEconomy.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(plugin, value);
    }

    @BeforeEach void setup() throws Exception {
        field("ready", true);
        field("maximumBalance", 10000L);
        field("core", core);
        field("lang", Lang.create("xpvaulteconomy", Map.of("en", java.nio.file.Files.readString(Path.of("lang/en.yml")))));
        when(owner.getConfig()).thenReturn(new YamlConfiguration());
        when(owner.getName()).thenReturn("XPVaultEconomy");
        when(owner.namespace()).thenReturn("xpvaulteconomy");
        when(viewer.getUniqueId()).thenReturn(self);
        when(viewer.isOnline()).thenReturn(true);
        when(viewer.locale()).thenReturn(Locale.US);
        when(viewer.hasPermission(anyString())).thenReturn(true);
        doNothing().when(plugin).changed();
        doReturn(100L).when(plugin).balance(any());
        doAnswer(call -> call.getArgument(1) + " XP").when(plugin).formatPoints(any(org.bukkit.command.CommandSender.class), anyLong());
        doReturn(Component.empty()).when(plugin).onlineRewardStatus(any(), any());
        doReturn(Component.empty()).when(plugin).savingGoalStatus(any());
        doReturn(false).when(plugin).playerPickerAvailable();
        when(core.lang().core().translatable("menu.back")).thenReturn(Component.text("Back"));
        var dialogs = core.dialogs();
        doAnswer(call -> { screen = call.getArgument(2); return null; })
                .when(dialogs).open(eq(owner), eq(viewer), any(DialogRequest.class));
        player(self, "Owner");
    }

    OfflinePlayer player(UUID id, String name) {
        var target = mock(OfflinePlayer.class);
        when(target.getUniqueId()).thenReturn(id);
        when(target.getName()).thenReturn(name);
        doReturn(target).when(plugin).player(id);
        doReturn(target).when(plugin).resolveKnownPlayer(name);
        doReturn(true).when(plugin).hasAccount(id);
        return target;
    }

    static String plain(Component text) { return PlainTextComponentSerializer.plainText().serialize(text); }
    DialogButton button(String text) {
        return screen.buttons().stream().filter(b -> plain(b.label()).contains(text)).findFirst().orElseThrow(
                () -> new AssertionError(screen.buttons().stream().map(b -> plain(b.label())).toList()));
    }
    void click(String text) { button(text).action().accept(viewer, null); }
    List<Object> inputs() { return screen.inputs().stream().map(DialogInput::initial).toList(); }

    @Test void changingFavouriteKeepsTypedAmount() {
        var favorite = new PersonalEconomyPrefs.Payee(UUID.randomUUID(), "Alex");
        doReturn(List.of(favorite)).when(plugin).favorites(viewer);
        new AccountMenu(plugin, core).openTransferTo(viewer, "");
        var values = mock(DialogResponseView.class);
        when(values.getText("amount")).thenReturn("2.5k");
        button("Alex").action().accept(viewer, values);
        assertEquals(List.of("Alex", "2.5k"), inputs());
    }

    @Test void rejectedFundTargetKeepsAllFields() {
        var funds = new Funds(plugin, core, new FundBook(dir.resolve("funds.json"), AtomicFilesInterface.DEFAULT),
                mock(BankTransfers.Wallet.class));
        funds.openCreate(viewer, null);
        var response = mock(DialogResponseView.class);
        when(response.getText("title")).thenReturn("Bridge");
        when(response.getText("target")).thenReturn("oops");
        when(response.getText("days")).thenReturn("14");
        screen.buttons().getFirst().action().accept(viewer, response);
        assertEquals(List.of("Bridge", "oops", "14"), inputs());
    }

    @Test void invalidOfferReloadKeepsLastListAndPreventsImpossiblePayout() {
        when(owner.getLogger()).thenReturn(java.util.logging.Logger.getAnonymousLogger());
        owner.getConfig().set("term-deposits.terms", List.of("7:5"));
        var wallet = mock(BankTransfers.Wallet.class);
        var terms = new TermDeposits(plugin, core, new TermDepositBook(dir.resolve("terms.json"), AtomicFilesInterface.DEFAULT), wallet);
        owner.getConfig().set("term-deposits.terms", List.of("7:8", "7:1", "broken"));
        terms.reloadTerms();
        assertEquals(List.of(new TermDepositBook.Term(7, 500)), terms.terms());
        assertEquals("term.error.full", terms.open(viewer, 10000, terms.terms().getFirst(), 0));
        verifyNoInteractions(wallet);
    }

    @Test void firstJoinImportsSeedExperienceAndOneTimeGrant() throws Exception {
        owner.getConfig().set("economy.first-join-grant", 30);
        when(core.player().experience(viewer)).thenReturn(50);
        var method = XPVaultEconomy.class.getDeclaredMethod("firstWallet", Player.class, long.class);
        method.setAccessible(true);
        assertEquals(90L, method.invoke(plugin, viewer, 10L));
        when(viewer.hasPlayedBefore()).thenReturn(true);
        assertEquals(60L, method.invoke(plugin, viewer, 10L));
    }

    @Test void shortPayFormsPreserveRecipient() throws Exception {
        var menu = mock(AccountMenu.class);
        field("accountMenu", menu);
        plugin.dispatch(viewer, "pay", new String[0]);
        verify(menu).openTransferTo(viewer, "");
        plugin.dispatch(viewer, "pay", new String[]{"Offline"});
        verify(menu).openTransferTo(viewer, "Offline");
    }

    @Test void adminReviewsUpdatedBalanceBeforeApplyingOnce() {
        var target = player(UUID.randomUUID(), "Target");
        doReturn(TransactionResult.success(5, 95)).when(plugin).adminChange("take", target, 5);
        plugin.dispatch(viewer, "economy", new String[]{"admin","take","Target","5"});
        assertTrue(plain(screen.body().getFirst().contents()).contains("95"));
        doReturn(80L).when(plugin).balance(target);
        click("Confirm");
        verify(plugin, never()).adminChange(anyString(), any(), anyLong());
        assertTrue(plain(screen.body().getFirst().contents()).contains("75"));
        click("Confirm");
        verify(plugin).adminChange("take", target, 5);
    }

    @Test void issueFromAccountAndCommandWaitsForConfirmation() throws Exception {
        var ledger = new ChequeLedger(dir.resolve("cheques.json"), AtomicFilesInterface.DEFAULT);
        field("cheques", new Cheques(plugin, core.compat().platform(), ledger));
        new AccountMenu(plugin, core).open(viewer);
        when(viewer.getInventory().getStorageContents()).thenReturn(new org.bukkit.inventory.ItemStack[4]);
        click("Issue cheques");
        var values = mock(DialogResponseView.class);
        when(values.getText("amount")).thenReturn("20");
        when(values.getText("count")).thenReturn("2");
        button("Preview").action().accept(viewer, values);
        assertTrue(plain(screen.body().getFirst().contents()).contains("40 XP"));
        verify(plugin, never()).withdraw(any(), anyLong());
        doReturn(TransactionResult.failure(0, "error.insufficient")).when(plugin).withdraw(viewer, 40);
        click("Confirm");
        verify(plugin).withdraw(viewer, 40);
    }

    @Test void everyGoalHasDonateAndCancellationRequiresExplicitChoice() throws Exception {
        var book = new FundBook(dir.resolve("funds.json"), AtomicFilesInterface.DEFAULT);
        for (int i = 0; i < 13; i++) book.open(self, "Goal " + i, 500, Long.MAX_VALUE, 20);
        var funds = new Funds(plugin, core, book, mock(BankTransfers.Wallet.class));
        funds.openList(viewer, null);
        Set<String> donate = new HashSet<>();
        for (int i = 0; i < 3; i++) {
            screen.buttons().stream().map(b -> plain(b.label())).filter(t -> t.contains("Donate")).forEach(donate::add);
            if (i < 2) click("Next");
        }
        assertEquals(13, donate.size());
        var goal = book.all().getFirst();
        String[] cancel = {"cancel", Integer.toString(goal.id())};
        funds.command(viewer, cancel);
        click("Keep goal");
        assertEquals(13, book.size());
        funds.command(viewer, cancel);
        assertEquals(13, book.size());
        click("Confirm cancellation");
        assertEquals(12, book.size());
    }

    @Test void bankPolicyAndHistoryReturnToSelectedBank() throws Exception {
        var ledger = new BankLedger(dir.resolve("banks.json"), AtomicFilesInterface.DEFAULT);
        ledger.create("Guild", self, 1, 2);
        var member = UUID.randomUUID();
        player(member, "Member");
        ledger.invite("Guild", ledger.get("Guild").orElseThrow().owner(), member, 10, BankLedger.Allowance.LEGACY, false, 1);
        var saved = new BankLedger.Allowance(false, true, 23, 45);
        ledger.allowance("Guild", self, member, saved, 4, false);
        for (int i = 0; i < 12; i++) ledger.change("Guild", 1, self, "deposit", i, 1000);
        var banks = new Banks(plugin, core, ledger);
        banks.openBank(viewer, "Guild", null);
        screen.buttons().get(3).action().accept(viewer, null);
        click("Member");
        assertEquals(List.of(false, true, "23", "45"), inputs());
        click("Back");
        assertTrue(plain(screen.title()).contains("Guild"));
        screen.buttons().get(3).action().accept(viewer, null);
        click("Member");
        var update = mock(DialogResponseView.class);
        when(update.getBoolean("deposit")).thenReturn(false);
        when(update.getBoolean("withdraw")).thenReturn(true);
        when(update.getText("single")).thenReturn("28");
        when(update.getText("daily")).thenReturn("45");
        button("Save").action().accept(viewer, update);
        assertEquals(new BankLedger.Allowance(false, true, 28, 45), ledger.get("Guild").orElseThrow().allowance(member));
        assertTrue(plain(screen.title()).contains("Guild"));
        banks.history(viewer, "Guild", 1);
        click("Next");
        assertTrue(plain(screen.title()).contains("2/2"));
        click("Back");
        assertTrue(plain(screen.title()).contains("1/2"));
        screen.buttons().getLast().action().accept(viewer, null);
        assertTrue(plain(screen.title()).contains("Guild"));
    }

    @Test void splitPickerRestoresChosenAccountsAndRetainsThemOnBack() {
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        List<List<UUID>> returned = new ArrayList<>();
        EconomyPicks.split(core, plugin, viewer, List.of(a), ids -> returned.add(List.copyOf(ids)));
        var pick = org.mockito.ArgumentCaptor.forClass(Vystorm.vystorm_core.picker.PlayerPick.class);
        var back = org.mockito.ArgumentCaptor.forClass(Vystorm.vystorm_core.picker.PickReturn.class);
        verify(core.gui().pickers()).players(eq(owner), eq(viewer), pick.capture(), back.capture());
        var spec = pick.getValue();
        assertTrue(spec.multiple());
        assertFalse(spec.includeSelf());
        assertEquals(16, spec.max());
        assertEquals(Set.of(a), spec.preselected());
        back.getValue().go(viewer, Vystorm.vystorm_core.panel.Result.ok());
        assertEquals(List.of(a), returned.getFirst());
        var chosen = new Vystorm.vystorm_core.picker.PickedPlayer(b, "Bob", false, 0);
        spec.onPick().picked(viewer, new Vystorm.vystorm_core.picker.PlayerPicks(List.of(chosen), Set.of(b), Set.of(a), mock(Vystorm.vystorm_core.panel.PanelSession.class)));
        back.getValue().go(viewer, Vystorm.vystorm_core.panel.Result.ok());
        assertEquals(List.of(b), returned.getLast());
    }

    @Test void accountInboxSplitAndSettingsUseStoredRequestsAndPreferences() throws Exception {
        var desk = new PaymentDesk(dir.resolve("requests.json"), Clock.systemUTC(), AtomicFilesInterface.DEFAULT);
        field("paymentCommands", new PaymentCommands(plugin, core, desk));
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        player(a, "Alice");
        player(b, "Bob");
        desk.block(self, a, true);
        desk.block(self, b, true);
        desk.limits(self, 15, 50);
        desk.reserve(self, 7);
        new AccountMenu(plugin, core).open(viewer);
        click("Payment settings");
        assertTrue(screen.body().stream().map(row -> plain(row.contents())).anyMatch(text -> text.contains("43 XP")));
        assertEquals(List.of("15", "50", ""), inputs());
        var search = mock(DialogResponseView.class);
        when(search.getText("query")).thenReturn("ali");
        button("Search blocked").action().accept(viewer, search);
        assertTrue(screen.buttons().stream().noneMatch(btn -> plain(btn.label()).contains("Bob")));
        click("Unblock Alice");
        assertEquals(Set.of(b), desk.blocked(self));
        new AccountMenu(plugin, core).open(viewer);
        click("Payment requests");
        click("Split bill");
        var values = mock(DialogResponseView.class);
        when(values.getText("total")).thenReturn("9");
        when(values.getText("players")).thenReturn("Alice,Bob");
        when(values.getText("purpose")).thenReturn("Tools");
        button("Preview").action().accept(viewer, values);
        assertEquals(3, screen.body().size());
        assertTrue(desk.requests(self).isEmpty());
        assertTrue(screen.body().stream().anyMatch(row -> plain(row.contents()).contains("4 XP")));
        assertTrue(screen.body().stream().anyMatch(row -> plain(row.contents()).contains("5 XP")));
        click("Send request");
        assertEquals(9, desk.requests(self).stream().mapToLong(PaymentDesk.Request::amount).sum());
        click("Cancel");
        assertEquals(1, desk.openOutgoing(self).size());

        var incoming = desk.split(a, List.of(self), 2, "Bread").getFirst();
        plugin.dispatch(viewer, "economy", new String[]{"requests"});
        var accept = button("Review payment");
        assertTrue(plain(accept.label()).contains("Alice"));
        doReturn(null).when(plugin).checkTransfer(eq(viewer), any(), eq(2L));
        accept.action().accept(viewer, null);
        assertEquals(PaymentDesk.Status.OPEN, desk.incoming(self, incoming.id()).orElseThrow().status());
        verify(plugin, never()).transfer(any(), any(), anyLong());
        plugin.dispatch(viewer, "economy", new String[]{"requests"});
        click("Decline");
        assertEquals(PaymentDesk.Status.DECLINED, desk.incoming(self, incoming.id()).orElseThrow().status());
    }
}
