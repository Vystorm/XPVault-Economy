package local.xpeconomy;

import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/**
 * Chat counts as online-reward activity. Paper servers get Paper's chat event; Spigot, which has no Paper chat API,
 * keeps the old Bukkit event. Each listener sits in its own class, so the class of the other platform is never loaded.
 */
final class RewardChat {
    private RewardChat() {}

    static Listener create(Consumer<UUID> chatted) {
        return paperChat() ? new Paper(chatted) : new Legacy(chatted);
    }

    static boolean paperChat() {
        try {
            Class.forName("io.papermc.paper.event.player.AsyncChatEvent");
            return true;
        } catch (ClassNotFoundException | LinkageError missing) {
            return false;
        }
    }

    static final class Paper implements Listener {
        private final Consumer<UUID> chatted;
        Paper(Consumer<UUID> chatted) { this.chatted = chatted; }
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void chat(io.papermc.paper.event.player.AsyncChatEvent event) {
            chatted.accept(event.getPlayer().getUniqueId());
        }
    }

    static final class Legacy implements Listener {
        private final Consumer<UUID> chatted;
        Legacy(Consumer<UUID> chatted) { this.chatted = chatted; }
        @SuppressWarnings("deprecation")
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void chat(org.bukkit.event.player.AsyncPlayerChatEvent event) {
            chatted.accept(event.getPlayer().getUniqueId());
        }
    }
}
