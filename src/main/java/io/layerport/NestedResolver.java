package io.layerport;

import java.util.*;

/** Fabric and JarJar nested modules are candidates. Top-level installs are mandatory.
 * Bound the search to leaf modules, keeping the complete dependency graph for Plan to verify.
 * Ambiguous binaries with identical version identifiers stay visible as duplicate-ID errors.
 */
final class NestedResolver {
    private final Map<String,List<Mod>> choices = new TreeMap<>();
    private final Map<String,Mod> chosen = new HashMap<>();
    private final List<Mod> fixed = new ArrayList<>();
    private int attempts;

    // A plain library has no public mod id. Its generated embedded-... id is
    // content-addressed, so two releases must meet by Maven coordinate first.
    private static String key(Mod mod) {
        return mod.kind==Mod.Kind.LIBRARY && mod.parent!=null && mod.coordinate!=null
                ? "@jarjar:"+mod.coordinate : mod.id;
    }

    private static String version(Mod m) {
        return m.version.split("\\+", 2)[0];
    }

    private boolean eligible(List<Mod> group) {
        if (group.size() < 2) return false;
        if (group.get(0).coordinate != null) return jarJar(group);
        int roots = 0;
        Set<String> seen = new TreeSet<>(Versions::compareFabric);
        for (Mod m : group) {
            if (m.kind != Mod.Kind.FABRIC || !m.errors.isEmpty() || m.version == null ||
                !m.nestedNames.isEmpty() || !seen.add(version(m))) return false;
            if (m.parent == null && ++roots > 1) return false;
        }
        // Never silently downgrade a user's explicit installation.
        if (roots == 1) group.removeIf(m -> m.parent != null);
        group.sort((a,b) -> Versions.compareFabric(version(b),version(a)));
        return true;
    }

    // A mod's public version can differ from its Maven artifact version. All embedding
    // parents constrain the artifact. Dependency checks below still use the public version.
    private boolean jarJar(List<Mod> group) {
        Mod first = group.get(0);
        Map<String,Mod> distinct = new TreeMap<>(Versions::compare);
        List<String> ranges = new ArrayList<>();
        for (Mod m : group) {
            if (m.parent == null || m.kind != first.kind || !Objects.equals(first.source,m.source)
                    || !first.coordinate.equals(m.coordinate) || !m.errors.isEmpty() || m.version == null
                    || m.artifactVersion == null || m.artifactRange == null || !m.nestedNames.isEmpty()) return false;
            Mod earlier = distinct.putIfAbsent(m.artifactVersion,m);
            if (earlier != null && !m.sha256.equals(earlier.sha256)) return false;
            ranges.add(m.artifactRange);
        }
        group.removeIf(m -> distinct.get(m.artifactVersion) != m ||
            ranges.stream().anyMatch(r -> !Versions.accepts(m.artifactVersion,r)));
        group.sort((a,b) -> Versions.compare(b.artifactVersion,a.artifactVersion));
        return true;
    }

    private boolean matches(Mod consumer) {
        for (Mod.Dependency dep : consumer.dependencies) {
            Mod provider = chosen.get(dep.id);
            if (provider == null) continue;
            boolean found = Versions.accepts(provider.version,dep.range);
            if ((dep.type.equals("required") && !found) || (dep.type.equals("incompatible") && found))
                return false;
        }
        return true;
    }

    private boolean search(List<String> ids, int index) {
        if (index == ids.size()) return true;
        String id = ids.get(index);
        for (Mod m : choices.get(id)) {
            if (++attempts > 4096) throw new IllegalArgumentException("嵌套模块版本组合超过 4096 个候选");
            chosen.put(id,m);
            if (fixed.stream().allMatch(this::matches) && chosen.values().stream().allMatch(this::matches)
                    && search(ids,index+1)) return true;
            chosen.remove(id);
        }
        return false;
    }

    void resolve(List<Mod> archives, List<String> errors) {
        for (Mod m : archives) if (m.id != null && !m.skipped)
            choices.computeIfAbsent(key(m), k -> new ArrayList<>()).add(m);
        choices.entrySet().removeIf(row -> {
            List<Mod> group=row.getValue();
            if (eligible(group)) return false;
            if (row.getKey().startsWith("@jarjar:") && group.size()>1 &&
                    group.stream().map(m -> m.sha256).distinct().count()>1)
                errors.add("无法合并 JarJar 库 "+row.getKey());
            return true;
        });
        if (choices.isEmpty()) return;
        for (Mod m : archives) if (!m.skipped && !choices.containsKey(m.id == null ? "" : key(m))) fixed.add(m);
        try {
            if (choices.size() > 128 || !search(new ArrayList<>(choices.keySet()),0)) {
                errors.add("无法为嵌套模块选择满足依赖的版本组合 " + choices.keySet());
                return;
            }
        } catch (IllegalArgumentException ex) {
            errors.add("嵌套模块依赖求解失败 " + ex.getMessage());
            return;
        }
        for (Mod m : archives) {
            Mod winner = chosen.get(key(m));
            if (m.skipped || winner == null || m == winner) continue;
            m.skipped = true;
            m.notes.add("嵌套模块按依赖约束选择了 " +
                    (winner.artifactVersion==null ? winner.version : winner.artifactVersion) + " " + winner.file);
            winner.notes.add("同名候选 " + m.version + " " + m.file);
        }
    }
}
