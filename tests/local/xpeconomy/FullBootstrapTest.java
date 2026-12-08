package local.xpeconomy;

import Vystorm.vystorm_core.CoreApi;
import org.bukkit.Server;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FullBootstrapTest {
    @Test void exposesTheActiveImplementation(@org.junit.jupiter.api.io.TempDir java.nio.file.Path folder) {
        var host = mock(EconomyPlugin.class, CALLS_REAL_METHODS);
        var server = mock(Server.class);
        var plugins = mock(PluginManager.class);
        doReturn(folder.toFile()).when(host).getDataFolder();
        doReturn(java.util.logging.Logger.getAnonymousLogger()).when(host).getLogger();
        doReturn("Fixture").when(host).getName();
        doReturn(server).when(host).getServer();
        when(server.getPluginManager()).thenReturn(plugins);
        try (var api = mockStatic(CoreApi.class); var full = mockConstruction(XPVaultEconomy.class)) {
            api.when(() -> CoreApi.atLeast(XPVaultEconomy.MIN_CORE)).thenReturn(true);
            host.onEnable();
            assertSame(full.constructed().getFirst(), host.fullPlugin());
            host.onDisable();
            assertNull(host.fullPlugin());
        }
    }

    @Test void disablesItselfWhenCoreIsTooOld() {
        var host = mock(EconomyPlugin.class, CALLS_REAL_METHODS);
        var server = mock(Server.class);
        var plugins = mock(PluginManager.class);
        doReturn(java.util.logging.Logger.getAnonymousLogger()).when(host).getLogger();
        doReturn(server).when(host).getServer();
        when(server.getPluginManager()).thenReturn(plugins);
        try (var api = mockStatic(CoreApi.class); var full = mockConstruction(XPVaultEconomy.class)) {
            api.when(() -> CoreApi.atLeast(XPVaultEconomy.MIN_CORE)).thenReturn(false);
            host.onEnable();
            assertTrue(full.constructed().isEmpty());
            assertNull(host.fullPlugin());
            verify(plugins).disablePlugin(host);
        }
    }
}
