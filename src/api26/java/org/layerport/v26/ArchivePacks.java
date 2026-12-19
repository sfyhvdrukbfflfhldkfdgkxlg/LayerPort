package org.layerport.v26;

import io.layerport.Archives;
import io.layerport.Bridge;
import io.layerport.RuntimeHost;
import java.util.*;
import java.util.function.Consumer;
import net.minecraft.server.packs.*;
import net.minecraft.server.packs.repository.FolderRepositorySource;
import net.minecraft.server.packs.repository.RepositorySource;

/** Use actual resource locations and vanilla repository sources. The same
 * repository may reload packs often. Register sources only once per owner. */
public final class ArchivePacks {
    private static final Map<FolderRepositorySource,Providers> repositories=new WeakHashMap<>();
    private static final class Providers {
        final List<RepositorySource> sources;
        volatile Set<net.minecraft.server.packs.repository.Pack> contributed=Set.of();
        Providers(Event event) { sources=List.copyOf(event.sources); }
    }

    public static final class Pack extends PathPackResources {
        private final Archives.Contents contents;
        private final String prefix;
        public Pack(PackLocationInfo location,Archives.Contents contents,String prefix) {
            super(location,contents.resolve(prefix));
            this.contents=contents;
            this.prefix=prefix;
        }
    }

    public static final class Event extends Bridge.Event {
        private final PackType type;
        private final List<RepositorySource> sources=new ArrayList<>();
        private boolean open=true;
        Event(PackType type) { this.type=type; }
        public PackType getPackType() { return type; }
        public void addRepositorySource(RepositorySource source) {
            if (!open) throw new IllegalStateException("Pack registration closed");
            sources.add(Objects.requireNonNull(source));
        }
    }

    public static void load(FolderRepositorySource folder,boolean resources,
                            Consumer<net.minecraft.server.packs.repository.Pack> sink) {
        Providers providers;
        synchronized (repositories) {
            providers=repositories.get(folder);
            if (providers==null) {
                Event event=new Event(resources?PackType.CLIENT_RESOURCES:PackType.SERVER_DATA);
                try { RuntimeHost.discoverPacks(event); }
                finally { event.open=false; }
                providers=new Providers(event);
                repositories.put(folder,providers);
            }
        }
        Set<net.minecraft.server.packs.repository.Pack> current=Collections.newSetFromMap(new IdentityHashMap<>());
        for (RepositorySource source:providers.sources) source.loadPacks(pack->{
            current.add(pack);
            sink.accept(pack);
        });
        providers.contributed=current;
    }

    // The vanilla scan sorts ids in a TreeMap. Preserve explicit selection
    // order, but apply each contributed source's declared default position
    // while discovering newly enabled packs. Do not retain obsolete Pack objects.
    public static Collection<net.minecraft.server.packs.repository.Pack> initialOrder(
            Collection<net.minecraft.server.packs.repository.Pack> available) {
        Set<net.minecraft.server.packs.repository.Pack> supplied=Collections.newSetFromMap(new IdentityHashMap<>());
        synchronized (repositories) {
            for (Providers providers:repositories.values()) supplied.addAll(providers.contributed);
        }
        if (supplied.isEmpty()) return available;
        List<net.minecraft.server.packs.repository.Pack> result=new ArrayList<>(available.size());
        List<net.minecraft.server.packs.repository.Pack> regular=new ArrayList<>(),top=new ArrayList<>();
        for (var entry:available) {
            if (!supplied.contains(entry)) regular.add(entry);
            else if (entry.getDefaultPosition()==net.minecraft.server.packs.repository.Pack.Position.TOP) top.add(entry);
            else result.add(entry);
        }
        result.addAll(regular);
        result.addAll(top);
        return List.copyOf(result);
    }
}
