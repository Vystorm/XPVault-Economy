package local.xpeconomy;

import java.util.logging.Logger;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.ServicesManager;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StandaloneStartupTest {
    @Test void brokenConfigStopsBeforeRegisteringVault(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Files.writeString(dir.resolve("config.yml"), "storage: [broken");
        EconomyPlugin host = mock(EconomyPlugin.class);
        when(host.getDataFolder()).thenReturn(dir.toFile());
        when(host.getLogger()).thenReturn(Logger.getAnonymousLogger());
        Server server = mock(Server.class);
        when(host.getServer()).thenReturn(server);
        PluginManager manager = mock(PluginManager.class);
        when(server.getPluginManager()).thenReturn(manager);
        new LiteMode(host).onEnable();
        verify(manager).disablePlugin(host);
        verify(server, never()).getServicesManager();
    }

    @Test void enablesBothVaultServicesWithoutCore() throws Exception {
        assertThrows(ClassNotFoundException.class, () -> Class.forName("Vystorm.vystorm_core.API"));
        Server server = mock(Server.class);
        EconomyPlugin plugin = mock(EconomyPlugin.class, CALLS_REAL_METHODS);
        PluginManager plugins = mock(PluginManager.class);
        ServicesManager services = mock(ServicesManager.class);
        Logger log = mock(Logger.class);
        doReturn(server).when(plugin).getServer();
        doReturn(log).when(plugin).getLogger();
        when(server.getPluginManager()).thenReturn(plugins);
        when(server.getServicesManager()).thenReturn(services);
        Plugin oldCore = mock(Plugin.class);
        when(oldCore.isEnabled()).thenReturn(true);
        when(oldCore.getDescription()).thenReturn(new PluginDescriptionFile("vystorm_core", "0.64.9", "example.Main"));
        when(plugins.getPlugin("vystorm_core")).thenReturn(null, oldCore);
        for (int attempt = 0; attempt < 2; attempt++) {
            plugin.onEnable();
            plugin.onDisable();
        }
        verify(plugins, times(2)).registerEvents(isA(LiteMode.class), same(plugin));
        verify(services, times(2)).register(eq(Economy.class), isA(XPEconomyProvider.class), same(plugin), eq(ServicePriority.Highest));
        verify(services, times(2)).register(eq(net.milkbowl.vault2.economy.Economy.class), isA(XPEconomyProviderV2.class), same(plugin), eq(ServicePriority.Highest));
        verify(log, times(2)).info(LiteMode.NOTICE);
    }
}
