package local.xpeconomy;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.compat.dialog.DialogBody;
import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogInput;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.lang.Lang;
import java.io.IOException;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /economy fund}: public donation goals. The owner sets a title, a target and a deadline; anyone donates XP.
 * When the target is reached the XP goes to the owner at once; when the deadline passes first, or the owner cancels,
 * every donor gets their XP back. All bookings hold the economy's transaction lock across the balance change and the
 * {@link FundBook} write. Expired goals are checked every 30 seconds on the server thread.
 */
final class Funds {
    private final XPVaultEconomy plugin;
    private final API core;
    private final FundBook book;
    private final BankTransfers.Wallet wallet;
    private final Lang lang;

    Funds(XPVaultEconomy plugin, API core, FundBook book, BankTransfers.Wallet wallet) {
        this.plugin = plugin; this.core = core; this.book = book; this.wallet = wallet; this.lang = plugin.lang();
    }

    FundBook book() { return book; }
    boolean enabled() { return plugin.owner().getConfig().getBoolean("funds.enabled", true); }
    int maxPerPlayer() { return Math.clamp(plugin.owner().getConfig().getInt("funds.max-per-player", 2), 0, 20); }
    int maxDays() { return Math.clamp(plugin.owner().getConfig().getInt("funds.max-days", 30), 1, 365); }
    long minTarget() { return Math.max(1, plugin.owner().getConfig().getLong("funds.min-target", 100)); }

    // ---- bookings ----

    String create(Player player, String title, long target, int days) {
        if (!enabled() || !book.readable()) return "fund.error.storage";
        String clean = title == null ? "" : title.replace('§', '&').strip();
        if (clean.isEmpty() || clean.length() > 48) return "fund.error.title";
        if (target < minTarget()) return "fund.error.target";
        if (days < 1 || days > maxDays()) return "fund.error.days";
        try { book.open(player.getUniqueId(), clean, target, System.currentTimeMillis() + days * FundBook.DAY, maxPerPlayer()); }
        catch (IOException failure) { return "capacity".equals(failure.getMessage()) ? "fund.error.capacity" : "fund.error.storage"; }
        return null;
    }

    private final Map<Integer, Long> recentDonations = new java.util.concurrent.ConcurrentHashMap<>();

    private void notifyContribution(FundBook.Fund fund, long amount) {
        if (recentDonations.merge(fund.id(), amount, Long::sum) != amount) return;
        plugin.tasks().later(200L, () -> {
            Long total = recentDonations.remove(fund.id());
            if (total == null || book.get(fund.id()).isEmpty()) return;
            Player owner = Bukkit.getPlayer(fund.owner());
            if (owner != null) lang.send(owner, "fund.digest", "title", fund.title(), "amount", plugin.formatPoints(owner, total));
        });
    }

    String donate(Player player, int id, long amount) {
        if (!enabled() || !book.readable()) return "fund.error.storage";
        var fund = book.get(id).orElse(null);
        if (fund == null) return "fund.error.unknown";
        if (amount <= 0) return "fund.error.amount";
        long take = Math.min(amount, fund.missing());
        if (take <= 0) return "fund.error.unknown";
        UUID donor = player.getUniqueId();
        FundBook.Fund updated;
        synchronized (plugin.transactionLock()) {
            long before = plugin.balance(player);
            if (before < take) return "fund.error.insufficient";
            TransactionResult taken = wallet.take(donor, take);
            if (!taken.success()) return "fund.error.insufficient";
            try { updated = book.donate(id, donor, take, System.currentTimeMillis(), wallet.intent(donor, before, taken.balance())); }
            catch (IOException failure) {
                TransactionResult refund = wallet.refund(donor, take, taken.balance());
                if (!refund.success()) plugin.owner().getLogger().severe("Donation of " + take + " by " + donor + " not saved and refund failed; manual review required.");
                return "closed".equals(failure.getMessage()) ? "fund.error.closed" : "invalid".equals(failure.getMessage()) ? "fund.error.unknown" : "fund.error.storage";
            }
        }
        plugin.changed();
        lang.send(player, "fund.donated", "amount", plugin.formatPoints(player, take), "title", fund.title());
        Player owner = Bukkit.getPlayer(fund.owner());
        if (updated.missing() == 0) {
            recentDonations.remove(fund.id());
            payout(updated);
        } else if (owner != null && !owner.equals(player)) notifyContribution(fund, take);
        return null;
    }

    /** Pays a reached goal to its owner; returns false when it has to wait (owner's balance full, storage). */
    private final Map<Integer, Set<UUID>> refundNotices = new HashMap<>();

    boolean payout(FundBook.Fund fund) {
        long raised = fund.raised();
        synchronized (plugin.transactionLock()) {
            if (book.get(fund.id()).isEmpty()) return true;
            long before = plugin.balance(plugin.player(fund.owner()));
            TransactionResult given = wallet.give(fund.owner(), raised);
            if (!given.success()) {
                long space = raised + before - plugin.maxBalance();
                if (space > 0 && !fund.payoutNotified()) {
                    tell(fund.owner(), "fund.awaiting", "fund.awaiting", "title", fund.title(), "space", space);
                    try { book.payoutNotified(fund.id()); }
                    catch (IOException failure) { plugin.owner().getLogger().warning("Could not save payout notice for goal " + fund.id()); }
                }
                return false;
            }
            try { book.close(fund.id(), List.of(wallet.intent(fund.owner(), before, given.balance()))); }
            catch (IOException failure) {
                if (!wallet.take(fund.owner(), raised).success()) plugin.owner().getLogger().severe("Fund #" + fund.id() + " paid but not closed, and taking it back failed; manual review required.");
                return false;
            }
        }
        plugin.changed();
        tell(fund.owner(), "fund.reached", "fund.reached-inbox", "title", fund.title(), "amount", raised);
        return true;
    }

    boolean refundAll(FundBook.Fund fund, String reasonKey) {
        synchronized (plugin.transactionLock()) {
            try {
                if (book.get(fund.id()).isEmpty()) return true;
                if (reasonKey.equals("fund.cancelled")) fund = book.cancel(fund.id());
                if (fund.donations().isEmpty()) book.close(fund.id(), List.of());
                for (var entry : fund.donations().entrySet()) {
                    UUID donor = UUID.fromString(entry.getKey());
                    long amount = entry.getValue();
                    long before = plugin.balance(plugin.player(donor));
                    long space = amount + before - plugin.maxBalance();
                    if (space > 0) {
                        if (refundNotices.computeIfAbsent(fund.id(), k -> new HashSet<>()).add(donor))
                            tell(donor, "fund.refund-wait", "fund.refund-wait", "space", space, "title", fund.title());
                        continue;
                    }
                    TransactionResult result = wallet.give(donor, amount);
                    if (!result.success()) return false;
                    try { book.refund(fund.id(), donor, wallet.intent(donor, before, result.balance())); }
                    catch (IOException failure) {
                        if (!wallet.take(donor, amount).success())
                            plugin.owner().getLogger().severe("Fund refund rollback failed for " + donor + "; manual review required.");
                        throw failure;
                    }
                    plugin.changed();
                    tell(donor, reasonKey, reasonKey + "-inbox", "title", fund.title(), "amount", amount);
                }
                if (book.get(fund.id()).isEmpty()) {
                    refundNotices.remove(fund.id());
                }
                return true;
            } catch (IOException failure) { return false; }
        }
    }

    private void tell(UUID player, String chatKey, String inboxKey, Object... placeholders) {
        Player online = Bukkit.getPlayer(player);
        if (online != null) { lang.send(online, chatKey, placeholders); return; }
        core.message().inbox().send(plugin.owner(), player, inboxKey, placeholders);
    }

    /**
     * Timer: refunds goals whose deadline passed and retries waiting payouts. Runs also while funds.enabled is off, so
     * no donated XP waits for the switch: an expired goal is refunded and a reached goal is paid as before.
     */
    void runDue() {
        if (!book.readable() || !plugin.owner().isEnabled()) return;
        for (FundBook.Fund fund : book.all()) {
            try {
                if (fund.cancelling()) refundAll(fund, "fund.cancelled");
                else if (fund.missing() == 0) payout(fund);
                else if (fund.deadline() <= System.currentTimeMillis()) refundAll(fund, "fund.expired");
            } catch (RuntimeException failure) { plugin.owner().getLogger().severe("Fund #" + fund.id() + ": " + failure); }
        }
    }

    // ---- commands and dialogs ----

    boolean command(CommandSender sender, String[] args) {
        if (!enabled()) { lang.send(sender, "feature-off"); return true; }
        if (!book.readable()) { lang.send(sender, "fund.error.storage"); return true; }
        if (!(sender instanceof Player player)) { lang.send(sender, "common.players-only"); return true; }
        String action = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (action) {
            case "", "list" -> openList(player, null);
            case "create" -> openCreate(player, null);
            case "cancel" -> {
                Integer id = args.length == 2 && args[1].replace("#", "").matches("\\d{1,9}") ? Integer.valueOf(args[1].replace("#", "")) : null;
                var fund = id == null ? null : book.get(id).orElse(null);
                if (fund == null || !fund.owner().equals(player.getUniqueId()) && !player.hasPermission("xpeconomy.admin")) { lang.send(player, "fund.error.unknown"); return true; }
                confirmCancel(player, fund, 1);
            }
            default -> lang.send(player, "fund.usage");
        }
        return true;
    }

    private Component describe(Player viewer, FundBook.Fund f) {
        long left = Math.max(0, f.deadline() - System.currentTimeMillis());
        int percent = (int) Math.min(100, f.raised() * 100 / Math.max(1, f.target()));
        Component row = lang.component(viewer, "fund.row", "id", f.id(), "title", f.title(), "owner", plugin.displayName(plugin.player(f.owner())),
                "raised", plugin.formatPoints(viewer, f.raised()), "target", plugin.formatPoints(viewer, f.target()), "percent", percent,
                "time", StandingOrders.remaining(left));
        if (f.cancelling()) return row.append(Component.space()).append(lang.component(viewer, "fund.refunding"));
        if (f.missing() == 0) {
            if (f.owner().equals(viewer.getUniqueId())) return row.append(Component.space()).append(lang.component(viewer,
                    "fund.awaiting", "space", Math.max(0L, f.raised() + plugin.balance(viewer) - plugin.maxBalance()), "title", f.title()));
            return row.append(Component.space()).append(lang.component(viewer, "fund.waiting"));
        }
        return row;
    }

    void openList(Player player, Component notice) {
        openList(player, notice, 1);
    }

    private void confirmCancel(Player player, FundBook.Fund fund, int page) {
        var summary = lang.component(player, "qol.refund", "title", fund.title(), "count", fund.donations().size(),
                "amount", plugin.formatPoints(player, fund.raised()));
        var keep = new DialogButton(lang.component(player, "qol.keep"), (p, r) -> openList(p, null, page));
        var cancel = new DialogButton(lang.component(player, "qol.cancel"), (p, r) -> {
            if (!enabled() || !p.hasPermission("xpeconomy.fund") || !(fund.owner().equals(p.getUniqueId()) || p.hasPermission("xpeconomy.admin"))) {
                lang.send(p, "common.no-permission");
                return;
            }
            var current = book.get(fund.id()).orElse(null);
            if (current == null) { openList(p, lang.component(p, "fund.error.unknown"), page); return; }
            if (!current.equals(fund)) { confirmCancel(p, current, page); return; }
            openList(p, lang.component(p, refundAll(current, "fund.cancelled")
                    ? book.get(current.id()).isPresent() ? "fund.refunding" : "fund.cancel-done" : "fund.error.storage",
                    "title", current.title()), page);
        });
        core.dialogs().open(plugin.owner(), player, new DialogRequest(lang.component(player, "qol.cancel"),
                List.of(DialogBody.plainMessage(summary)), List.of(), List.of(keep, cancel),
                p -> p.isOnline() && plugin.owner().isEnabled(), () -> {}));
    }

    private void openList(Player player, Component notice, int requested) {
        List<DialogBody> body = new ArrayList<>();
        if (notice != null) body.add(DialogBody.plainMessage(notice));
        body.add(DialogBody.plainMessage(lang.component(player, "fund.intro")));
        List<FundBook.Fund> funds = book.all();
        MenuPage page = new MenuPage(requested, funds.size(), 6);
        if (funds.isEmpty()) body.add(DialogBody.plainMessage(lang.component(player, "fund.none")));
        for (var fund : page.rows(funds)) body.add(DialogBody.plainMessage(describe(player, fund)));
        List<DialogButton> buttons = new ArrayList<>();
        if (book.of(player.getUniqueId()).size() < maxPerPlayer())
            buttons.add(new DialogButton(lang.component(player, "fund.button-create"), (p, r) -> openCreate(p, null)));
        for (var f : page.rows(funds)) {
            buttons.add(new DialogButton(lang.component(player, "fund.button-donate", "id", f.id(), "title", f.title()), (p, r) -> openDonate(p, f.id(), page.number(), null)));
            if (f.owner().equals(player.getUniqueId()))
                buttons.add(new DialogButton(lang.component(player, "fund.button-cancel", "id", f.id()), (p, r) -> confirmCancel(p, f, page.number())));
        }
        page.navigate(buttons, lang, player, n -> openList(player, null, n));
        buttons.add(MenuButtons.back(core, plugin::openAccount));
        core.dialogs().open(plugin.owner(), player, new DialogRequest(lang.component(player, "fund.title"), body, List.of(), buttons,
                p -> p.isOnline() && plugin.owner().isEnabled(), () -> {}, lang.plain(player, "fund.close"), 2));
    }

    void openCreate(Player player, Component error) {
        openCreate(player, "", "", "7", error);
    }

    private void openCreate(Player player, String titleText, String targetText, String daysText, Component error) {
        List<DialogBody> body = new ArrayList<>();
        if (error != null) body.add(DialogBody.plainMessage(error.colorIfAbsent(NamedTextColor.RED)));
        body.add(DialogBody.plainMessage(lang.component(player, "fund.create-intro", "min", plugin.formatPoints(player, minTarget()), "days", maxDays())));
        List<DialogInput> inputs = List.of(
                DialogInput.text("title", lang.component(player, "fund.input-title")).initial(titleText).maxLength(48).build(),
                DialogInput.text("target", lang.component(player, "fund.input-target")).initial(targetText).maxLength(12).build(),
                DialogInput.text("days", lang.component(player, "fund.input-days")).initial(daysText).maxLength(3).build());
        var save = new DialogButton(lang.component(player, "fund.button-open"), (p, r) -> {
            Long target = plugin.parsePoints(String.valueOf(r.getText("target")).trim());
            int days;
            try { days = Integer.parseInt(String.valueOf(r.getText("days")).trim()); } catch (NumberFormatException bad) { days = -1; }
            String problem = target == null ? "fund.error.target" : create(p, r.getText("title"), target, days);
            if (problem != null) openCreate(p, r.getText("title"), r.getText("target"), r.getText("days"), lang.component(p, problem, "min", plugin.formatPoints(p, minTarget()), "days", maxDays(), "max", maxPerPlayer()));
            else openList(p, lang.component(p, "fund.opened"));
        });
        core.dialogs().open(plugin.owner(), player, new DialogRequest(lang.component(player, "fund.create-title"), body, inputs,
                List.of(save, MenuButtons.back(core, p -> openList(p, null))), p -> p.isOnline() && plugin.owner().isEnabled(), () -> {}, lang.plain(player, "fund.close"), 2));
    }

    private void openDonate(Player player, int id, int page, Component error) {
        var fund = book.get(id).orElse(null);
        if (fund == null) { openList(player, lang.component(player, "fund.error.unknown"), page); return; }
        List<DialogBody> body = new ArrayList<>();
        if (error != null) body.add(DialogBody.plainMessage(error.colorIfAbsent(NamedTextColor.RED)));
        body.add(DialogBody.plainMessage(describe(player, fund)));
        List<DialogInput> inputs = List.of(DialogInput.text("amount", lang.component(player, "transfer.amount",
                "currency", plugin.currencyName(lang.language(player), false))).maxLength(12).build());
        var give = new DialogButton(lang.component(player, "fund.button-give"), (p, r) -> {
            Long amount = plugin.parsePoints(String.valueOf(r.getText("amount")).trim());
            String problem = amount == null ? "fund.error.amount" : donate(p, id, amount);
            if (problem != null) openDonate(p, id, page, lang.component(p, problem));
            else openList(p, null, page);
        });
        core.dialogs().open(plugin.owner(), player, new DialogRequest(lang.component(player, "fund.donate-title", "title", fund.title()), body, inputs,
                List.of(give, MenuButtons.back(core, p -> openList(p, null, page))), p -> p.isOnline() && plugin.owner().isEnabled(), () -> {}, lang.plain(player, "fund.close"), 2));
    }
}
