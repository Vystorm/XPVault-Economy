package local.xpeconomy;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.region.AreaFlag;
import Vystorm.vystorm_core.region.AreaFlags;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

interface EconomyFlags {
    default boolean onlineRewards(Player player) { return true; }
    default boolean redeemCheque(Player player, Location at) { return true; }

    EconomyFlags NONE = new EconomyFlags() {};

    static EconomyFlags register(boolean supported, API core, Plugin owner, Lang lang) {
        return supported ? new Registered(core, owner, lang) : NONE;
    }

    final class Registered implements EconomyFlags {
        private final AreaFlag rewards, cheques;

        private Registered(API core, Plugin owner, Lang lang) {
            AreaFlags flags = core.area().flags();
            rewards = register(flags, owner, lang, "online-rewards");
            cheques = register(flags, owner, lang, "cheques");
        }

        private static AreaFlag register(AreaFlags flags, Plugin owner, Lang lang, String id) {
            String key = "area-flag." + id;
            return flags.register(owner, id, AreaFlag.Kind.PLAYER, lang.ref(key), lang.ref(key + "-desc"));
        }

        @Override public boolean onlineRewards(Player player) {
            return rewards.allowed(player, player.getLocation());
        }

        @Override public boolean redeemCheque(Player player, Location at) {
            return cheques.allowedOrTell(player, at);
        }
    }
}
