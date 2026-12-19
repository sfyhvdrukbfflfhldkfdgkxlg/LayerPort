import java.nio.file.*;
import java.util.*;
import org.jackhuang.hmcl.game.*;

/** Exercises HMCL's own file discovery and inheritance resolver without logging in. */
public final class HmclLayout extends DefaultGameRepository {
    HmclLayout(Path game) { super(game); }
    @Override protected DefaultGameRepositoryLayout createLayout(Path path) {
        return new DefaultGameRepositoryLayout(path);
    }
    @Override protected DefaultGameInstance createInstance(DefaultGameRepositorySnapshot snapshot,
            GameInstanceID id, GameInstanceManifest manifest, Path root) {
        return new Entry(snapshot,id,manifest,root);
    }
    static final class Entry extends DefaultGameInstance {
        Entry(DefaultGameRepositorySnapshot s,GameInstanceID id,GameInstanceManifest m,Path p) {
            super(s,id,m,p);
        }
        @Override protected Entry withNewSnapshot(DefaultGameRepositorySnapshot s) {
            return new Entry(s,getId(),getManifest(),getInstanceRoot());
        }
        @Override protected Entry withManifest(DefaultGameRepositorySnapshot s,GameInstanceManifest m) {
            return new Entry(s,m.id(),m,getInstanceRoot());
        }
    }

    public static void main(String[] args) throws Exception {
        Path mc=Path.of(args[0]).resolve(".minecraft").toRealPath();
        HmclLayout repository=new HmclLayout(mc);
        repository.refresh();
        GameInstanceID id=new GameInstanceID(args[1]);
        GameInstance entry=repository.getInstance(id);
        GameInstanceManifest resolved=entry.getResolvedManifest();
        if (!"io.layerport.boot.Boot".equals(resolved.mainClass())) throw new AssertionError(resolved.mainClass());
        String version=args.length>2?args[2]:"1.21.1";
        if (!Files.isSameFile(entry.getInstanceJarFile(),mc.resolve("versions/"+version+"/"+version+".jar")))
            throw new AssertionError(entry.getInstanceJarFile());
        List<String> options=Arguments.parseArguments(resolved.arguments().game(),Map.of(),Map.of("is_demo_user",true));
        var requiredOptions=new ArrayList<>(List.of("--gameDir","--assetsDir","--assetIndex","--layerportTarget","--demo"));
        if ("1.21.1".equals(version)) {
            requiredOptions.add("--layerportNeoApi");
            requiredOptions.add("--layerportPortable");
        } else {
            List<String> flags=Arguments.parseArguments(resolved.arguments().jvm(),Map.of(),Map.of());
            for (String flag:List.of("-Dlayerport.cache=../../../cache","-Dlayerport.offline=true"))
                if (Collections.frequency(flags,flag)!=1) throw new AssertionError(flag+" "+flags);
            if (options.contains("--layerportNeoApi") || options.contains("--layerportPortable"))
                throw new AssertionError(options);
        }
        for (String required:requiredOptions)
            if (Collections.frequency(options,required)!=1) throw new AssertionError(required+" "+options);
        if (!options.get(options.indexOf("--layerportTarget")+1).equals(version)) throw new AssertionError(options);
        int loader=0;
        for (Library lib:resolved.getLibraries()) {
            if (!lib.getPath().startsWith("io/layerport/")) continue;
            if (!Files.isRegularFile(repository.getLayout().getLibraryFile(id,lib))) throw new AssertionError(lib.getPath());
            loader++;
        }
        if (loader!=1 || resolved.getAssetIndex()==null) throw new AssertionError("loader or assets");
        System.out.println("LP_HMCL_RESOLVED versions="+repository.getInstanceCount()+" entry="+resolved.mainClass()
                +" game="+version+" libraries="+resolved.getLibraries().size()+" layerport="+loader);
    }
}
