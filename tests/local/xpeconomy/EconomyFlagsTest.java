package local.xpeconomy;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.region.AreaFlag;
import Vystorm.vystorm_core.region.AreaFlags;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EconomyFlagsTest {
    @Test void missingCapabilityNeedsNoCoreServices() {
        EconomyFlags flags = EconomyFlags.register(false, null, null, null);
        assertTrue(flags.onlineRewards(null));
        assertTrue(flags.redeemCheque(null, null));
    }

    @Test void registeredPlayerFlagsUseBundledTextsAndQueryTheActionLocation() throws Exception {
        API core = mock(API.class, RETURNS_DEEP_STUBS);
        AreaFlags registry = core.area().flags();
        Plugin owner = mock(Plugin.class);
        Lang lang = mock(Lang.class);
        when(lang.ref(anyString())).thenAnswer(call -> call.getArgument(0));
        AreaFlag rewards = mock(AreaFlag.class), cheques = mock(AreaFlag.class);
        var keys = new HashSet<String>();
        for (String id : List.of("online-rewards", "cheques")) {
            String key = "area-flag." + id;
            keys.add(id);
            keys.add(id + "-desc");
            when(registry.register(owner, id, AreaFlag.Kind.PLAYER, key, key + "-desc"))
                    .thenReturn(id.equals("online-rewards") ? rewards : cheques);
        }
        EconomyFlags flags = EconomyFlags.register(true, core, owner, lang);
        Player player = mock(Player.class);
        Location standing = new Location(null, 1, 2, 3), clicked = new Location(null, 3, 2, 1);
        when(player.getLocation()).thenReturn(standing);
        assertFalse(flags.onlineRewards(player));
        verify(rewards).allowed(player, standing);
        assertFalse(flags.redeemCheque(player, clicked));
        verify(cheques).allowedOrTell(player, clicked);

        try (var files = Files.newDirectoryStream(Path.of("lang"), "*.yml")) {
            for (Path file : files) {
                var yaml = new YamlConfiguration();
                yaml.loadFromString(Files.readString(file));
                Set<String> localized = yaml.getConfigurationSection("area-flag").getKeys(false);
                assertEquals(keys, localized, file.toString());
            }
        }
    }
}
