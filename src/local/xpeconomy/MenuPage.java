package local.xpeconomy;

import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.lang.Lang;
import org.bukkit.entity.Player;
import java.util.List;
import java.util.function.IntConsumer;

/** One-based page shared by dialog rows and their actions. */
record MenuPage(int number, int size, int width) {
    MenuPage {
        number = Math.clamp(number, 1, Math.max(1, Math.ceilDiv(size, width)));
    }

    int pages() { return Math.max(1, Math.ceilDiv(size, width)); }

    <T> List<T> rows(List<T> rows) {
        return rows.subList((number - 1) * width, Math.min(number * width, size));
    }

    void navigate(List<DialogButton> buttons, Lang lang, Player viewer, IntConsumer open) {
        if (number > 1) buttons.add(new DialogButton(lang.component(viewer, "top.previous"), (p, r) -> open.accept(number - 1)));
        if (number * width < size) buttons.add(new DialogButton(lang.component(viewer, "top.next"), (p, r) -> open.accept(number + 1)));
    }
}
