package local.xpeconomy;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._uiMethods.settings.SetupDefinition;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * T-364 (1.31.0): the setup.yml gameplay section parses with Core's own parser against the shipped config.yml (both in
 * the project root), lists every gameplay switch of the audit, and a fresh install starts with all of them off. The XP
 * economy itself (Vault provider, payments, requests, standing orders) stays on (owner-approved audit, borderline 1).
 */
class SetupGameplayTest {
    private static final List<String> GAMEPLAY = List.of("online-rewards.enabled", "online-rewards.afk.enabled",
            "banks.enabled", "term-deposits.enabled", "funds.enabled", "cheques.enabled");

    private static SetupDefinition.Target t(String path) { return new SetupDefinition.Target("config.yml", path); }

    @Test void givenShippedSetup_whenParsedByCore_thenEveryGameplaySwitchIsDeclaredAndStartsOff() throws Exception {
        var gameplay = SetupDefinition.fromResources(Path.of(".")).gameplay();
        assertTrue(gameplay.declared());
        for (String path : GAMEPLAY) assertTrue(gameplay.switches().contains(t(path)), path);
        assertEquals(GAMEPLAY.size(), gameplay.switches().size(), "no switch outside the audit row");
        var inert = gameplay.inertValues();
        for (String path : GAMEPLAY) assertEquals(false, inert.get(t(path)), path);
        for (String stays : List.of("payments.enabled", "requests.enabled", "standing-orders.enabled", "account-menu.enabled", "top.enabled"))
            assertFalse(inert.containsKey(t(stays)), stays + " stays on: the economy itself is not switched off");
    }

    @Test void givenEveryGroup_whenRead_thenItHasAllSevenLanguagesAndTheChoicesResolve() throws Exception {
        var gameplay = SetupDefinition.fromResources(Path.of(".")).gameplay();
        for (var group : gameplay.groups())
            for (String code : List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el")) {
                assertFalse(group.label().getOrDefault(code, "").isBlank(), group.id() + " label " + code);
                assertFalse(group.description().getOrDefault(code, "").isBlank(), group.id() + " description " + code);
            }
        assertEquals(Set.of("online-rewards", "banks", "term-deposits", "funds", "cheques"), gameplay.groupsOf("all"));
        assertEquals(Set.of("banks", "funds", "cheques"), gameplay.groupsOf("no-new-xp"));
        var preset = gameplay.values(gameplay.groupsOf("no-new-xp"), target -> Boolean.TRUE);
        assertEquals(false, preset.get(t("online-rewards.enabled")));
        assertEquals(false, preset.get(t("term-deposits.enabled")));
        assertEquals(true, preset.get(t("banks.enabled")));
    }
}
