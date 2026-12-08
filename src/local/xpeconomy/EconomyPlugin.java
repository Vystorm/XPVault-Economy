package local.xpeconomy;

import org.bukkit.plugin.java.JavaPlugin;

/** Bukkit entry point. Checks the Core version and starts the Core-backed implementation. */
public final class EconomyPlugin extends JavaPlugin {
    interface Mode {
        void onEnable();
        void onDisable();
    }

    private Mode mode;

    /** Returns the Core-backed implementation, or null before it started or after shutdown. */
    public Object fullPlugin() {
        return mode;
    }

    @Override public void onEnable() {
        if (!Vystorm.vystorm_core.CoreApi.atLeast(XPVaultEconomy.MIN_CORE)) {
            getLogger().severe("Vystorm Core " + XPVaultEconomy.MIN_CORE + " or newer is required; please update Core first.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        mode = new XPVaultEconomy(this);
        mode.onEnable();
    }

    @Override public void onDisable() {
        if (mode != null) mode.onDisable();
        mode = null;
    }
}
