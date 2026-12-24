package io.paradaux.treasuryapi.tasks;

import net.luckperms.api.model.group.Group;
import net.luckperms.api.node.Node;
import net.luckperms.api.node.NodeType;
import net.luckperms.api.node.matcher.NodeMatcher;
import net.luckperms.api.node.matcher.NodeMatcherFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;

/**
 * Works out which LuckPerms users could possibly satisfy each Explorer rule, so a
 * reconciliation run loads and resolves those users only, not every user LP has seen.
 * NeoForge port: no Bukkit child permissions or defaults exist, so only direct,
 * wildcard/implicit-parent, regex and shorthand nodes (direct or inherited) count.
 */
final class MembershipCandidates {
    private static final String GROUP_PREFIX = "group.";

    private final Map<String, Set<String>> holderGroups = new HashMap<>();
    private final Map<String, Set<String>> grantingKeys = new HashMap<>();
    private final Set<String> unbounded = new LinkedHashSet<>();

    private MembershipCandidates() {}

    static MembershipCandidates analyse(Collection<String> rules, Collection<? extends Group> groups) {
        MembershipCandidates result = new MembershipCandidates();
        Map<String, List<String>> heirs = heirsByGroup(groups);
        for (String rule : rules) {
            if (rule.startsWith(GROUP_PREFIX)) {
                result.holderGroups.put(rule, closure(Set.of(rule.substring(GROUP_PREFIX.length())), heirs));
                continue;
            }
            result.grantingKeys.put(rule, grantingKeys(rule));
        }
        if (result.grantingKeys.isEmpty()) return result;
        Map<String, Set<String>> roots = new HashMap<>();
        for (Group group : groups) {
            Collection<Node> nodes = group.getNodes();
            for (var entry : result.grantingKeys.entrySet()) {
                for (Node node : nodes) {
                    if (mayGrant(node, entry.getValue())) {
                        roots.computeIfAbsent(entry.getKey(), k -> new HashSet<>())
                                .add(group.getName().toLowerCase(Locale.ROOT));
                        break;
                    }
                }
            }
        }
        for (String rule : result.grantingKeys.keySet()) {
            result.holderGroups.put(rule, closure(roots.getOrDefault(rule, Set.of()), heirs));
        }
        return result;
    }

    Set<String> unboundedRules() {
        return unbounded;
    }

    List<NodeMatcher<?>> userSearches(NodeMatcherFactory factory) {
        Set<String> exactKeys = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        Set<String> prefixes = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (Set<String> groupsForRule : holderGroups.values()) {
            for (String group : groupsForRule) exactKeys.add(GROUP_PREFIX + group);
        }
        for (var entry : grantingKeys.entrySet()) {
            String rule = entry.getKey();
            String root = rule.substring(0, rule.indexOf('.'));
            prefixes.add(root);
            for (String key : entry.getValue()) {
                if (!startsWithIgnoreCase(key, root)) exactKeys.add(key);
            }
        }
        List<NodeMatcher<?>> searches = new ArrayList<>(exactKeys.size() + prefixes.size() + 1);
        for (String prefix : prefixes) searches.add(factory.keyStartsWith(prefix));
        for (String key : exactKeys) {
            if (!coveredByPrefix(key, prefixes)) searches.add(factory.key(key));
        }
        if (!grantingKeys.isEmpty()) searches.add(factory.type(NodeType.REGEX_PERMISSION));
        return searches;
    }

    boolean mayGrant(String rule, Set<String> inheritedGroups, Supplier<? extends Collection<Node>> ownNodes) {
        if (unbounded.contains(rule)) return true;
        Set<String> holders = holderGroups.get(rule);
        if (holders != null) {
            for (String group : inheritedGroups) {
                if (holders.contains(group)) return true;
            }
        }
        Set<String> keys = grantingKeys.get(rule);
        if (keys == null) return false;
        for (Node node : ownNodes.get()) {
            if (mayGrant(node, keys)) return true;
        }
        return false;
    }

    private static boolean mayGrant(Node node, Set<String> keys) {
        if (NodeType.REGEX_PERMISSION.equals(node.getType())) return true;
        String key = node.getKey();
        return keys.contains(key) || key.indexOf('(') >= 0;
    }

    static Set<String> grantingKeys(String rule) {
        Set<String> keys = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        keys.add(rule);
        keys.add("*");
        keys.add("'*'");
        for (int dot = rule.indexOf('.'); dot >= 0; dot = rule.indexOf('.', dot + 1)) {
            String parent = rule.substring(0, dot);
            keys.add(parent);
            keys.add(parent + ".*");
        }
        return keys;
    }

    private static Map<String, List<String>> heirsByGroup(Collection<? extends Group> groups) {
        Map<String, List<String>> heirs = new HashMap<>();
        for (Group group : groups) {
            String name = group.getName().toLowerCase(Locale.ROOT);
            for (var parent : group.getNodes(NodeType.INHERITANCE)) {
                heirs.computeIfAbsent(parent.getGroupName().toLowerCase(Locale.ROOT), k -> new ArrayList<>(2))
                        .add(name);
            }
        }
        return heirs;
    }

    private static Set<String> closure(Set<String> roots, Map<String, List<String>> heirs) {
        Set<String> result = new HashSet<>(roots);
        ArrayDeque<String> pending = new ArrayDeque<>(roots);
        while (!pending.isEmpty()) {
            for (String heir : heirs.getOrDefault(pending.pop(), List.of())) {
                if (result.add(heir)) pending.push(heir);
            }
        }
        return result;
    }

    private static boolean coveredByPrefix(String key, Set<String> prefixes) {
        for (String prefix : prefixes) {
            if (startsWithIgnoreCase(key, prefix)) return true;
        }
        return false;
    }

    private static boolean startsWithIgnoreCase(String value, String prefix) {
        return value.regionMatches(true, 0, prefix, 0, prefix.length());
    }
}
