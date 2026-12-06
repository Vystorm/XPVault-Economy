package local.xpeconomy;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.compat.dialog.DialogBody;
import Vystorm.vystorm_core.compat.dialog.DialogInput;
import net.kyori.adventure.text.Component;

import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import java.io.IOException;
import java.util.*;

/** Explicit payer-confirmed requests. Request IDs are durably claimed before any transfer. */
final class PaymentCommands {
    private final XPVaultEconomy plugin;
    private final API core;
    private final PaymentDesk desk;
    private final Lang lang;
    PaymentCommands(XPVaultEconomy plugin, API core, PaymentDesk desk) {
        this.plugin = plugin; this.core = core; this.desk = desk; this.lang = plugin.lang();
    }
    boolean command(CommandSender sender, String action, String[] args) {
        if (!(sender instanceof Player p)) { lang.send(sender, "common.players-only"); return true; }
        if (!desk.readable()) { lang.send(p, "requests.error.storage"); return true; }
        if (needsPayments(action, args) && !XPVaultEconomy.enabled(plugin, Feature.PAYMENTS)) {
            lang.send(p, "feature-needs", "switch", Feature.PAYMENTS.path, "name", lang.plain(p, Feature.PAYMENTS.label()));
            return true;
        }
        try {
            switch (action) {
                case "request", "split" -> {
                    if (args.length < 3) throw new IOException("usage");
                    boolean split = action.equals("split");
                    long total = amount(args[split ? 0 : 1]);
                    String[] names = args[split ? 1 : 0].split(",", -1);
                    if (names.length > 16 || (!split && names.length != 1)) throw new IOException("invalid");
                    List<UUID> ids = new ArrayList<>();
                    for (String name : names) {
                        OfflinePlayer target = plugin.resolveKnownPlayer(name);
                        if (target == null || !plugin.hasAccount(target.getUniqueId())) throw new IOException("account");
                        ids.add(target.getUniqueId());
                    }
                    int count = create(p, ids, total, String.join(" ", Arrays.copyOfRange(args, 2, args.length)));
                    lang.send(p, "requests.created", "count", count, "amount", plugin.formatPoints(p, total));
                }
                case "requests" -> {
                    if (listsRequests(args)) list(p, 1);
                    else if (args.length == 2 && args[0].equalsIgnoreCase("accept")) confirm(p, UUID.fromString(args[1]));
                    else if (args.length == 2 && args[0].equalsIgnoreCase("decline")) {
                        desk.decline(p.getUniqueId(), UUID.fromString(args[1])); lang.send(p, "requests.declined");
                    } else if (args.length == 2 && args[0].equalsIgnoreCase("cancel")) {
                        desk.cancel(p.getUniqueId(), UUID.fromString(args[1])); lang.send(p, "requests.cancelled");
                    } else throw new IOException("usage");
                }
                case "requestblock" -> {
                    if (args.length != 2 || !(args[1].equalsIgnoreCase("on") || args[1].equalsIgnoreCase("off"))) throw new IOException("usage");
                    OfflinePlayer target = plugin.resolveKnownPlayer(args[0]);
                    if (target == null) throw new IOException("account");
                    desk.block(p.getUniqueId(), target.getUniqueId(), args[1].equalsIgnoreCase("on")); lang.send(p, "requests.saved");
                }
                case "limits" -> {
                    if (args.length == 2) desk.limits(p.getUniqueId(), amount(args[0]), amount(args[1]));
                    else if (args.length != 0) throw new IOException("usage");
                    var limit = desk.limit(p.getUniqueId());
                    lang.send(p, "requests.limits", "single", limit.single(), "daily", limit.daily(), "spent", limit.spent());
                }
                default -> { return false; }
            }
        } catch (IOException ex) { error(p, ex); }
        catch (IllegalArgumentException ex) { lang.send(p, "requests.error.invalid"); }
        return true;
    }
    /** Stores the requests and tells the online payers; the number of requests created. */
    private int create(Player payee, List<UUID> payers, long total, String purpose) throws IOException {
        var rows = desk.split(payee.getUniqueId(), payers, total, purpose);
        for (var row : rows) {
            Player recipient = plugin.player(row.payer()).getPlayer();
            if (recipient != null) lang.send(recipient, "requests.received", "player", payee.getName(),
                    "amount", plugin.formatPoints(recipient, row.amount()), "purpose", row.purpose());
        }
        return rows.size();
    }

    /** What a menu shows after "Send request": the same text as the chat line of /economy request. */
    record Outcome(boolean ok, String key, Object... placeholders) { }

    /**
     * "Request XP" of the account menu (1.28.0): the same checks, storage and messages as
     * {@code /economy request <player> <XP> <purpose>}, for a player the menu already knows (picker) or by name.
     */
    Outcome request(Player payee, UUID targetId, String targetName, String rawAmount, String purpose) {
        if (!payee.hasPermission("xpeconomy.pay")) return new Outcome(false, "common.no-permission");
        if (!XPVaultEconomy.enabled(plugin, Feature.REQUESTS))
            return new Outcome(false, "feature-off");
        if (!desk.readable()) return new Outcome(false, "requests.error.storage");
        if (!XPVaultEconomy.enabled(plugin, Feature.PAYMENTS))
            return new Outcome(false, "feature-needs", "switch", Feature.PAYMENTS.path, "name", lang.plain(payee, Feature.PAYMENTS.label()));
        try {
            long total = amount(rawAmount == null ? "" : rawAmount.trim());
            OfflinePlayer target = targetId != null ? plugin.player(targetId)
                    : targetName == null || targetName.isBlank() ? null : plugin.resolveKnownPlayer(targetName.trim());
            if (target == null || !plugin.hasAccount(target.getUniqueId())) throw new IOException("account");
            int count = create(payee, List.of(target.getUniqueId()), total, purpose == null ? "" : purpose.trim());
            return new Outcome(true, "requests.created", "count", count, "amount", plugin.formatPoints(payee, total));
        } catch (IOException ex) {
            return new Outcome(false, errorKey(known(ex.getMessage())));
        } catch (IllegalArgumentException ex) {
            return new Outcome(false, "requests.error.invalid");
        }
    }

    /** Player menu: asks for amount and purpose, then runs the same logic as /economy request &lt;target&gt; &lt;XP&gt; &lt;purpose&gt;. */
    void openRequest(Player player, String target) {
        List<DialogBody> body = List.of(DialogBody.plainMessage(lang.component(player, "requests.dialog-intro", "player", target)));
        List<DialogInput> inputs = List.of(
                DialogInput.text("amount", lang.component(player, "transfer.amount",
                        "currency", plugin.currencyName(lang.language(player), false))).maxLength(16).build(),
                DialogInput.text("purpose", lang.component(player, "requests.dialog-purpose")).maxLength(80).build());
        var send = new DialogButton(lang.component(player, "requests.dialog-send"), (p, response) -> {
            if (!p.hasPermission("xpeconomy.pay")) { lang.send(p, "common.no-permission"); return; }
            String amount = String.valueOf(response.getText("amount")).trim();
            String purpose = String.valueOf(response.getText("purpose")).trim();
            command(p, "request", new String[] {target, amount, purpose});
        });
        core.dialogs().open(plugin.owner(), player, new DialogRequest(lang.component(player, "requests.dialog-title", "player", target),
                body, inputs, List.of(send), p -> p.isOnline() && plugin.owner().isEnabled(), () -> {}));
    }
    /**
     * Asking for XP and accepting a request move XP, so they need payments.enabled; listing, declining, cancelling and
     * blocking work without it, and open requests stay stored either way.
     */
    static boolean needsPayments(String action, String[] args) {
        return action.equals("request") || action.equals("split")
                || action.equals("requests") && args.length >= 1 && args[0].equalsIgnoreCase("accept");
    }

    /** "/economy requests" and "/economy requests list" (any case) both show the request list. */
    static boolean listsRequests(String[] args) {
        return args.length == 0 || (args.length == 1 && args[0].equalsIgnoreCase("list"));
    }
    private static long amount(String raw) throws IOException {
        Long value = EconomySettings.parseCommandAmount(raw, Integer.MAX_VALUE);
        if (value == null) throw new IOException("invalid");
        return value;
    }
    private void list(Player player, int requested) {
        if (!allowed(player, Feature.REQUESTS)) return;
        var rows = desk.requests(player.getUniqueId());
        var page = new MenuPage(requested, rows.size(), 5);
        List<DialogBody> body = new ArrayList<>();
        List<DialogButton> buttons = new ArrayList<>();
        if (rows.isEmpty()) body.add(DialogBody.plainMessage(lang.component(player, "requests.empty")));
        for (var row : page.rows(rows)) {
            String state = row.status() == PaymentDesk.Status.OPEN && System.currentTimeMillis() >= row.expires()
                    ? "expired" : row.status().name().toLowerCase(Locale.ROOT);
            Component line = lang.component(player, "requests.row", "payer", plugin.displayName(plugin.player(row.payer())),
                    "payee", plugin.displayName(plugin.player(row.payee())), "amount", plugin.formatPoints(player, row.amount()),
                    "purpose", row.purpose(), "state", lang.component(player, stateKey(state)));
            body.add(DialogBody.plainMessage(line));
            if (!state.equals("open")) continue;
            if (row.payer().equals(player.getUniqueId())) {
                if (plugin.on(Feature.PAYMENTS)) requestButton(player, buttons, row, "accept", page.number());
                requestButton(player, buttons, row, "decline", page.number());
            } else requestButton(player, buttons, row, "cancel", page.number());
        }
        page.navigate(buttons, lang, player, n -> list(player, n));
        if (plugin.on(Feature.PAYMENTS))
            buttons.add(new DialogButton(lang.component(player, "qol.split"), (p, r) -> splitForm(p, List.of(), "", "")));
        buttons.add(MenuButtons.back(core, plugin::openAccount));
        dialog(player, "client.panel-more-requests", body, List.of(), buttons);
    }

    private void requestButton(Player player, List<DialogButton> buttons, PaymentDesk.Request row, String action, int page) {
        UUID other = row.payer().equals(player.getUniqueId()) ? row.payee() : row.payer();
        var label = lang.component(player, "requests." + action).append(Component.space())
                .append(Component.text(plugin.displayName(plugin.player(other)) + " · " + row.purpose() + " · " + plugin.formatPoints(player, row.amount())));
        buttons.add(new DialogButton(label, (p, r) -> {
            plugin.dispatch(p, "economy", new String[]{"requests", action, row.id().toString()});
            if (!action.equals("accept")) list(p, page);
        }));
    }

    private void dialog(Player player, String title, List<DialogBody> body, List<DialogInput> inputs, List<DialogButton> buttons) {
        core.dialogs().open(plugin.owner(), player, new DialogRequest(lang.component(player, title), body, inputs, buttons,
                p -> p.isOnline() && plugin.owner().isEnabled(), () -> {}));
    }

    private boolean allowed(Player player, Feature feature) {
        if (!player.hasPermission("xpeconomy.pay")) { lang.send(player, "common.no-permission"); return false; }
        if (!plugin.on(feature)) { lang.send(player, "feature-off"); return false; }
        return true;
    }

    private void splitForm(Player player, List<UUID> selected, String total, String purpose) {
        if (!allowed(player, Feature.REQUESTS) || !allowed(player, Feature.PAYMENTS)) return;
        List<DialogInput> inputs = new ArrayList<>();
        inputs.add(DialogInput.text("total", lang.component(player, "qol.total")).initial(total).maxLength(16).build());
        inputs.add(DialogInput.text("purpose", lang.component(player, "requests.dialog-purpose")).initial(purpose).maxLength(80).build());
        var names = selected.stream().map(id -> plugin.displayName(plugin.player(id))).toList();
        List<DialogBody> body = new ArrayList<>();
        List<DialogButton> buttons = new ArrayList<>();
        boolean picker = plugin.playerPickerAvailable();
        if (picker) {
            if (!names.isEmpty()) body.add(DialogBody.plainMessage(Component.text(String.join(", ", names))));
            buttons.add(new DialogButton(lang.component(player, "qol.players"), (p, r) -> {
                String enteredTotal = r.getText("total"), enteredPurpose = r.getText("purpose");
                EconomyPicks.split(core, plugin, p, selected, ids -> splitForm(p, ids, enteredTotal, enteredPurpose));
            }));
        } else inputs.add(DialogInput.text("players", lang.component(player, "qol.payer-names")).initial(String.join(",", names)).maxLength(271).build());
        buttons.add(new DialogButton(lang.component(player, "qol.preview"), (p, r) -> {
            try {
                List<UUID> ids = new ArrayList<>(selected);
                if (!picker) for (String name : r.getText("players").split(",", -1)) {
                    var target = plugin.resolveKnownPlayer(name.trim());
                    if (target == null || !plugin.hasAccount(target.getUniqueId())) throw new IOException("account");
                    ids.add(target.getUniqueId());
                }
                splitPreview(p, ids, amount(r.getText("total")), r.getText("purpose"));
            } catch (IOException ex) { error(p, ex); }
        }));
        buttons.add(MenuButtons.back(core, p -> list(p, 1)));
        dialog(player, "qol.split", body, inputs, buttons);
    }

    private void splitPreview(Player player, List<UUID> ids, long total, String purpose) throws IOException {
        var shares = PaymentDesk.shares(player.getUniqueId(), ids, total);
        if (purpose == null || purpose.isBlank()) throw new IOException("purpose");
        List<DialogBody> body = new ArrayList<>();
        body.add(DialogBody.plainMessage(Component.text(purpose)));
        shares.forEach((id, share) -> body.add(DialogBody.plainMessage(Component.text(
                plugin.displayName(plugin.player(id)) + " · " + plugin.formatPoints(player, share)))));
        var send = new DialogButton(lang.component(player, "requests.dialog-send"), (p, r) -> {
            if (!allowed(p, Feature.REQUESTS) || !allowed(p, Feature.PAYMENTS)) return;
            try {
                for (UUID id : ids) if (!plugin.hasAccount(id)) throw new IOException("account");
                int count = create(p, ids, total, purpose);
                lang.send(p, "requests.created", "count", count, "amount", plugin.formatPoints(p, total));
                list(p, 1);
            } catch (IOException ex) { error(p, ex); }
        });
        dialog(player, "qol.split", body, List.of(), List.of(send,
                MenuButtons.back(core, p -> splitForm(p, ids, Long.toString(total), purpose))));
    }

    void settings(Player player, String search, int requested) {
        if (!player.hasPermission("xpeconomy.pay")) { lang.send(player, "common.no-permission"); return; }
        if (!desk.readable()) { lang.send(player, "requests.error.storage"); return; }
        List<DialogBody> body = new ArrayList<>();
        List<DialogInput> inputs = new ArrayList<>();
        List<DialogButton> buttons = new ArrayList<>();
        if (plugin.on(Feature.LIMITS)) {
            var limit = desk.limit(player.getUniqueId());
            body.add(DialogBody.plainMessage(lang.component(player, "requests.limits", "single", limit.single(), "daily", limit.daily(), "spent", limit.spent())));
            body.add(DialogBody.plainMessage(lang.component(player, "qol.remaining", "amount", limit.daily() == 0
                    ? "∞" : plugin.formatPoints(player, Math.max(0, limit.daily() - limit.spent())))));
            inputs.add(DialogInput.text("single", lang.component(player, "qol.single")).initial(Long.toString(limit.single())).maxLength(10).build());
            inputs.add(DialogInput.text("daily", lang.component(player, "treasury.daily")).initial(Long.toString(limit.daily())).maxLength(10).build());
            buttons.add(new DialogButton(lang.component(player, "qol.save-limits"), (p, r) -> {
                plugin.dispatch(p, "economy", new String[]{"limits", r.getText("single"), r.getText("daily")});
                settings(p, search, requested);
            }));
        }
        if (plugin.on(Feature.REQUESTS)) {
            inputs.add(DialogInput.text("query", lang.component(player, "qol.block-name")).initial(search).maxLength(36).build());
            buttons.add(new DialogButton(lang.component(player, "qol.search"), (p, r) -> settings(p, r.getText("query").trim(), 1)));
            buttons.add(new DialogButton(lang.component(player, "qol.block"), (p, r) -> {
                plugin.dispatch(p, "economy", new String[]{"requestblock", r.getText("query").trim(), "on"});
                settings(p, "", 1);
            }));
            var blocked = desk.blocked(player.getUniqueId()).stream().map(plugin::player)
                    .filter(target -> plugin.displayName(target).toLowerCase(Locale.ROOT).contains(search.toLowerCase(Locale.ROOT)))
                    .sorted(Comparator.comparing(plugin::displayName, String.CASE_INSENSITIVE_ORDER)).toList();
            var page = new MenuPage(requested, blocked.size(), 6);
            for (var target : page.rows(blocked)) buttons.add(new DialogButton(lang.component(player, "qol.unblock", "player", plugin.displayName(target)), (p, r) -> {
                if (!allowed(p, Feature.REQUESTS)) return;
                try { desk.block(p.getUniqueId(), target.getUniqueId(), false); settings(p, search, requested); }
                catch (IOException ex) { error(p, ex); }
            }));
            page.navigate(buttons, lang, player, n -> settings(player, search, n));
        }
        buttons.add(MenuButtons.back(core, plugin::openAccount));
        dialog(player, "qol.settings", body, inputs, buttons);
    }

    private void confirm(Player player, UUID id) throws IOException {
        var row = desk.incoming(player.getUniqueId(), id).orElseThrow(() -> new IOException("not-open"));
        if (row.status() != PaymentDesk.Status.OPEN || System.currentTimeMillis() >= row.expires()) throw new IOException("not-open");
        long before = plugin.balance(player);
        OfflinePlayer target = plugin.player(row.payee());
        Component problem = plugin.checkTransfer(player, target, row.amount());
        if (problem != null) { core.compat().platform().sendMessage(player, problem); return; }
        if (before < row.amount()) { lang.send(player, "error.insufficient"); return; }
        var preview = XpPaymentPreview.of(before, row.amount());
        List<DialogBody> body = List.of(
                DialogBody.plainMessage(lang.component(player, "requests.confirm", "player", plugin.displayName(target),
                        "amount", plugin.formatPoints(player, row.amount()), "purpose", row.purpose())),
                DialogBody.plainMessage(lang.component(player, "requests.preview", "before", before, "after", preview.after(),
                        "levelBefore", preview.currentLevel(), "levelAfter", preview.projectedLevel())));
        var button = new DialogButton(lang.component(player, "transfer.confirm"), (payer, response) -> {
            if (!allowed(payer, Feature.REQUESTS) || !allowed(payer, Feature.PAYMENTS)) return;
            try {
                // Checked at the click; a balance change while the dialog is open does not reopen it.
                if (plugin.balance(payer) < row.amount()) { lang.send(payer, "error.insufficient"); return; }
                desk.claim(payer.getUniqueId(), id);
                Component failure = plugin.transfer(payer, target, row.amount(), lang.language(payer), id);
                try { desk.finish(id, failure == null); }
                catch (IOException saveFailure) {
                    plugin.owner().getLogger().warning("Payment request " + id + " remains PROCESSING; verify the transfer before any manual resolution.");
                    lang.send(payer, "requests.review"); return;
                }
                if (failure != null) {
                    core.compat().platform().sendMessage(payer, failure);
                    if (System.currentTimeMillis() < row.expires()) lang.send(payer, "requests.retry");
                }
                else lang.send(payer, "requests.paid");
            } catch (IOException ex) { error(payer, ex); }
            catch (RuntimeException failure) {
                plugin.owner().getLogger().warning("Payment request " + id + " requires manual review after " + failure.getClass().getSimpleName());
                lang.send(payer, "requests.review");
            }
        });
        core.dialogs().open(plugin.owner(), player, new DialogRequest(lang.component(player, "transfer.confirm-title"), body,
                List.of(), List.of(button), p -> p.isOnline() && plugin.owner().isEnabled(), () -> {}));
    }
    static String errorKey(String code) {
        return switch (code) {
            case "usage" -> "requests.error.usage";
            case "invalid" -> "requests.error.invalid";
            case "account" -> "requests.error.account";
            case "purpose" -> "requests.error.purpose";
            case "inbox-full" -> "requests.inbox-full";
            case "server-capacity" -> "requests.server-capacity";
            case "capacity" -> "requests.error.capacity";
            case "rate" -> "requests.error.rate";
            case "blocked" -> "requests.error.blocked";
            case "not-open" -> "requests.error.not-open";
            case "single" -> "requests.error.single";
            case "daily" -> "requests.error.daily";
            default -> "requests.error.storage";
        };
    }
    private static String stateKey(String state) {
        return switch (state) {
            case "open" -> "requests.state.open";
            case "paid" -> "requests.state.paid";
            case "declined" -> "requests.state.declined";
            case "cancelled" -> "requests.state.cancelled";
            case "failed" -> "requests.state.failed";
            case "expired" -> "requests.state.expired";
            default -> "requests.state.processing";
        };
    }
    private void error(Player p, IOException ex) {
        lang.send(p, errorKey(known(ex.getMessage())));
    }
    private static String known(String code) {
        return Set.of("usage", "invalid", "account", "purpose", "capacity", "inbox-full", "server-capacity", "rate", "blocked", "not-open", "single", "daily")
                .contains(code == null ? "" : code) ? code : "storage";
    }
}
