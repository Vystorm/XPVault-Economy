package local.xpeconomy;

import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

public final class EconomyPlugin extends JavaPlugin {
    interface Mode {
        void onEnable();
        void onDisable();
    }

    private Mode mode;

    /** Returns the Core-backed implementation, or null in Lite mode or after shutdown. */
    public Object fullPlugin() {
        return mode instanceof LiteMode ? null : mode;
    }

    @Override public void onEnable() {
        Plugin core = getServer().getPluginManager().getPlugin("vystorm_core");
        mode = select(this, core);
        mode.onEnable();
    }

    static Mode select(JavaPlugin owner, Plugin core) {
        if (core != null && core.isEnabled() && supported(core.getDescription().getVersion()))
            return new XPVaultEconomy(owner);
        return new LiteMode(owner);
    }

    static boolean supported(String version) {
        if (version == null) return false;
        String[] parts = version.split("[-+]", 2)[0].split("\\.", -1);
        if (parts.length < 2 || parts.length > 3) return false;
        for (String part : parts) if (!part.matches("[0-9]+")) return false;
        try {
            return Integer.parseInt(parts[0]) > 0 || Integer.parseInt(parts[1]) >= 65;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    @Override public void onDisable() {
        if (mode != null) mode.onDisable();
        mode = null;
    }
}
