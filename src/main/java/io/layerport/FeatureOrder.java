package io.layerport;

import java.io.*;
import java.util.*;
import java.util.jar.*;
import com.google.gson.*;

/** Normalise directly inverted neighbouring feature references to the order
 * imposed by target biomes. Do not remove, clone or move a modded feature. */
final class FeatureOrder {
    private final Map<Integer,Map<String,Set<String>>> predecessors=new HashMap<>();

    private static String key(JsonElement e) {
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) return null;
        String id=e.getAsString();
        if (id.startsWith("#")) return null;
        if (id.indexOf(':')<0) return id;
        return id.startsWith("minecraft:") ? id.substring(10) : null;
    }

    void collect(JsonArray steps) {
        int stage=0;
        for (JsonElement step:steps) {
            Map<String,Set<String>> earlier=predecessors.computeIfAbsent(stage++,k->new HashMap<>());
            if (!step.isJsonArray()) continue;
            Set<String> seen=new LinkedHashSet<>();
            for (JsonElement feature:step.getAsJsonArray()) {
                String name=key(feature);
                if (name==null) continue;
                earlier.computeIfAbsent(name,k->new HashSet<>()).addAll(seen);
                seen.add(name);
            }
        }
    }

    int reconcile(JsonArray steps) throws IOException {
        int stage=0,swaps=0;
        for (JsonElement step:steps) {
            Map<String,Set<String>> earlier=predecessors.get(stage++);
            if (earlier==null || !step.isJsonArray()) continue;
            JsonArray row=step.getAsJsonArray();
            for (int i=1;i<row.size();i++) for (int j=i;j>0;j--) {
                JsonElement first=row.get(j-1),second=row.get(j);
                String a=key(first),b=key(second);
                if (a==null || b==null || a.equals(b) || !earlier.getOrDefault(a,Collections.emptySet()).contains(b))
                    break;
                if (earlier.getOrDefault(b,Collections.emptySet()).contains(a))
                    throw new IOException("Conflicting target feature order "+a+" / "+b);
                row.set(j-1,second);
                row.set(j,first);
                swaps++;
            }
        }
        return swaps;
    }

    static void align(Game game,Map<String,byte[]> files) throws IOException {
        String biome="data/[^/]+/worldgen/biome/.+\\.json";
        if (files.keySet().stream().noneMatch(n->n.matches(biome))) return;
        FeatureOrder order=new FeatureOrder();
        try (JarFile vanilla=new JarFile(game.gameJar.toFile())) {
            for (Enumeration<JarEntry> list=vanilla.entries();list.hasMoreElements();) {
                String path=list.nextElement().getName();
                if (path.matches(biome) && !files.containsKey(path))
                    order.collect(IO.object(vanilla,path).getAsJsonArray("features"));
            }
        }
        int swaps=0,changed=0;
        for (Map.Entry<String,byte[]> row:files.entrySet()) if (row.getKey().matches(biome)) {
            JsonObject o=JsonParser.parseString(IO.utf8(row.getValue())).getAsJsonObject();
            int n=order.reconcile(o.getAsJsonArray("features"));
            if (n>0) {
                row.setValue(Data26.encode(o));
                changed++;
                swaps+=n;
            }
        }
        if (changed>0) Main.log("aligned %d adjacent vanilla feature pairs in %d imported biomes",swaps,changed);
    }
}
