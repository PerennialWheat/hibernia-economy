package io.paradaux.treasury.commands;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import io.paradaux.hibernia.framework.commander.annotations.Command;
import io.paradaux.hibernia.framework.commander.annotations.Permission;
import io.paradaux.hibernia.framework.commander.annotations.Route;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Test helper: every {@code @Route} method of the Treasury command classes, and the declared {@code plugin.yml} nodes. */
final class CommandRoutes {
    /** One routed method; {@code key} is {@code Class: route[|alias route]} and is unique. */
    record RouteMethod(String key, Class<?> type, Method method, String rootNode, String routeNode) {}

    private CommandRoutes() {}

    static List<RouteMethod> all() {
        List<RouteMethod> routes = new ArrayList<>();
        var imported = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("io.paradaux.treasury.commands");
        for (JavaClass javaClass : imported) {
            Class<?> type = javaClass.reflect();
            if (!type.isAnnotationPresent(Command.class)) continue;
            Permission root = type.getAnnotation(Permission.class);
            for (Method method : type.getDeclaredMethods()) {
                Route[] declared = method.getAnnotationsByType(Route.class);
                if (declared.length == 0) continue;
                Permission own = method.getAnnotation(Permission.class);
                String route =
                        java.util.Arrays.stream(declared).map(Route::value).collect(Collectors.joining("|"));
                routes.add(new RouteMethod(
                        type.getSimpleName() + ": " + route,
                        type,
                        method,
                        root == null ? null : root.value(),
                        own == null ? null : own.value()));
            }
        }
        routes.sort(Comparator.comparing(RouteMethod::key));
        return routes;
    }

    enum PermissionDefault { TRUE, FALSE, OP }
    record Declaration(String getName, PermissionDefault getDefault) {}

    // Paper metadata is retained as a reference, outside the mod runtime classpath.
    static Map<String, Declaration> declaredPermissions() throws Exception {
        var yaml = io.paradaux.hibernia.framework.configurator.YamlConfig.load(
                java.nio.file.Path.of("src/main/resources/plugin.yml"));
        var nodes = (Map<?, ?>) yaml.get("permissions");
        Map<String, Declaration> result = new java.util.HashMap<>();
        nodes.forEach((name, value) -> {
            Object setting = ((Map<?, ?>) value).get("default");
            var mode = setting == null ? PermissionDefault.OP
                    : PermissionDefault.valueOf(setting.toString().toUpperCase(java.util.Locale.ROOT));
            result.put(name.toString(), new Declaration(name.toString(), mode));
        });
        // The NeoForge integration owns /find. It is outside the Paper Treasury descriptor.
        result.put("ChestShop.find", new Declaration("ChestShop.find", PermissionDefault.TRUE));
        return result;
    }
}
