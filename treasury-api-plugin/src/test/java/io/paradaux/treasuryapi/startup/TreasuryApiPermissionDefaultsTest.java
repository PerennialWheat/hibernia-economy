package io.paradaux.treasuryapi;

import static org.assertj.core.api.Assertions.assertThat;

import io.paradaux.hibernia.framework.commander.annotations.Permission;
import io.paradaux.treasuryapi.commands.DeveloperAppCommand;
import io.paradaux.treasuryapi.commands.TreasuryAPICommand;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import io.paradaux.hibernia.framework.configurator.YamlConfig;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;

/** Compare the retained Paper descriptor with the actual NeoForge checker without LuckPerms. */
class TreasuryApiPermissionDefaultsTest implements io.paradaux.hibernia.testsupport.MinecraftTest {

    /** Privileged on purpose: grants any explorer role, for staff recovery. */
    private static final Set<String> OP_ONLY = Set.of("treasuryapi.ui.user");

    @Test
    void everyRoutePermissionIsDeclared() throws Exception {
        var plugin = YamlConfig.load(java.nio.file.Path.of("src/main/resources/plugin.yml"));
        var declared = (Map<?, ?>) plugin.get("permissions");
        for (String node : routePermissions()) {
            var entry = (Map<?, ?>) declared.get(node);
            assertThat(entry).as(node).isNotNull();
            String expected = explicit(node) ? "false" : OP_ONLY.contains(node) ? "op" : "true";
            assertThat(String.valueOf(entry.get("default"))).as(node).isEqualTo(expected);
        }
    }

    private static boolean explicit(String node) {
        return node.equals("treasuryapi.government.issue") || node.equals("treasuryapi.apps");
    }

    @Test
    void playerRoutesAreOpenByDefault() {
        var source = mock(CommandSourceStack.class);
        var player = mock(ServerPlayer.class);
        var id = java.util.UUID.randomUUID();
        when(player.getUUID()).thenReturn(id);
        when(source.getPlayer()).thenReturn(player);
        var checker = TreasuryApiPermissions.create(uuid -> false);
        for (boolean op : new boolean[] {false, true}) {
            when(source.hasPermission(2)).thenReturn(op);
            for (String node : routePermissions()) {
                assertThat(checker.has(source, node)).as("%s op=%s", node, op)
                        .isEqualTo(!explicit(node) && (op || !OP_ONLY.contains(node)));
            }
        }
        assertThat(TreasuryApiPermissions.create(id::equals).has(source, "treasuryapi.apps")).isTrue();
    }

    @Test
    void governmentMintRoutesRequireDedicatedIssuePermission() throws Exception {
        for (String method : new String[] {"governmentIssue", "governmentReissue"}) {
            assertThat(TreasuryAPICommand.class
                            .getMethod(method, ServerPlayer.class, int.class)
                            .getAnnotation(Permission.class)
                            .value())
                    .isEqualTo("treasuryapi.government.issue");
        }
    }

    /** The class-level nodes plus every method-level route node. */
    private static Set<String> routePermissions() {
        Set<String> nodes = new TreeSet<>();
        nodes.add(TreasuryAPICommand.class.getAnnotation(Permission.class).value());
        nodes.add(DeveloperAppCommand.class.getAnnotation(Permission.class).value());
        for (Method m : TreasuryAPICommand.class.getDeclaredMethods()) {
            Permission p = m.getAnnotation(Permission.class);
            if (p != null) nodes.add(p.value());
        }
        return nodes;
    }
}
