package io.layerport;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.jar.*;
import java.util.zip.*;
import org.objectweb.asm.Type;
import org.objectweb.asm.Handle;
import static io.layerport.Data26.obj;
import static io.layerport.Data26.list;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

/** Pure regression tests run without any game distribution or external test runner. */
public final class Suite {
    private static int assertions;
    private static Path root;
    private static Game game;
    private interface Checked { void run() throws Exception; }

    private static void is(boolean value, String message) {
        assertions++;
        if (!value) throw new AssertionError(message);
    }

    private static void equal(Object expected, Object actual) {
        is(Objects.equals(expected,actual),"Expected " + expected + ", got " + actual);
    }

    private static void fails(Class<? extends Throwable> expected, Checked f) throws Exception {
        try {
            f.run();
        } catch (Exception problem) {
            if (!expected.isInstance(problem)) throw problem;
            assertions++;
            return;
        }
        throw new AssertionError("Expected failure " + expected.getName());
    }

    private static void versions() throws Exception {
        equal(9,Game.INDEX.size());
        equal("26.1.2",Versions.train("26.1",">=26.1 <26.2"));
        equal(null,Versions.train("26.1","[26.1,26.1.1)"));
        equal("26.4",Versions.infer("26.1.2",">=26.4",null,"test.jar",null));
        equal("26.1.2",Versions.infer("26.4","~26.1",null,"test.jar",null));
        equal("net/minecraft/world/level/block/RedStoneWireBlock",
              Symbols.modernClass("net/minecraft/world/level/block/RedStoneWireBlock","26.1.2"));
        equal("net/minecraft/world/level/block/RedstoneWireBlock",
              Symbols.modernClass("net/minecraft/world/level/block/RedStoneWireBlock","26.4"));
        is(PackSet.covers(obj("pack",obj("min_format",101,"max_format",101)),101,1),"major covers minors");
        is(!PackSet.covers(obj("pack",obj("min_format",101,"max_format",list(101,0))),101,1),"minor excluded");
        is(PackSet.covers(obj("pack",obj("min_format",list(101,1),"max_format",list(101,1))),101,1),"exact pair");
        is(!Hooks.defersClient(null),"API image must run side entrypoints during registration");
        for (String id : Game.versions()) {
            Game g = new Game(id,root,false);
            for (boolean clientSide:new boolean[]{false,true}) {
                Game side=clientSide ? new Game(id,root,true) : g;
                try (GameLoader loader=new GameLoader(Collections.emptyList())) {
                    Hooks hooks=new Hooks(side,loader);
                    boolean late=clientSide && "26.1.2".equals(id);
                    equal(late,Hooks.defersClient(hooks));
                    equal(late,loader.transform.contains("net.minecraft.client.Minecraft"));
                }
            }
            for (String key : Arrays.asList("client.jar","server.jar")) {
                JsonObject a = g.artifact(key);
                is(a.get("sha256").getAsString().matches("[0-9a-f]{64}"),"No digest " + id + " " + key);
                is(a.get("url").getAsString().startsWith("https://"), "Unpinned distribution " + id);
                is(a.get("size").getAsLong()>1000,"No file size " + id);
            }
        }
        fails(IllegalArgumentException.class, () -> new Game("not-a-game",root,false));
        String[][] yes = {
            {"1.12.2","[1.12.2]"},{"47.4.29","[47.1,48)"},{"36.2.42","(,37),[48,)"},
            {"0.18.6","^0.14.6"},{"1.21.1","1.21.x"},{"1.20.1",">=1.18.2 <1.21"},
            {"1.21.1","1.16.x || 1.21.1"},{"26.4","~26.4.0"},{"1.3.2+cafef00d",">=1.3.2+abcd"},
            {"1.0.0-beta.12",">1.0.0-beta.2"},{"1.2.0",">1.2.0-pre1"},{"1.2","=1.2.0"}
        };
        String[][] no = {
            {"1.12.2","[1.12]"},{"1.21.1","[1.21,1.21.1)"},{"1.3","~1.2.0"},
            {"1.2.0-alpha",">=1.2.0"},{"2.0","^1.2.4"},{"1.18.2","1.19.x"},
            {"1.20.1","(1.20.1,1.22)"},{"1.21.1","1.19.2 || >=26.4"}
        };
        for (String[] row : yes) is(Versions.accepts(row[0],row[1]),Arrays.toString(row));
        for (String[] row : no) is(!Versions.accepts(row[0],row[1]),Arrays.toString(row));
        for (String bad : Arrays.asList("[1.2,","(,)","[1.1],","1.x.2",">=1.x","(4,3]","1||"))
            fails(IllegalArgumentException.class, () -> Versions.accepts("1",bad));
        equal("1.12",Versions.infer("26.4","[1.12]","1.12","mod.jar",null));
        equal("1.18.2", Versions.infer("26.4",">=1.16",null,"test-1.18.2.jar",null));
        equal(null, Versions.train("1.21","[1.21,1.21.1)"));
        equal("1.21.1", Versions.train("1.21",">=1.21"));
    }

    private static Mod candidate(String id, String version, String parent) {
        String name = id + "-" + version + ".jar";
        Mod m = new Mod(root.resolve(name),IO.hash(name),name);
        m.kind = Mod.Kind.FABRIC;
        m.id = id;
        m.version = version;
        m.parent = parent;
        m.source = game.version;
        return m;
    }

    private static Mod loomModule(String entries, String marker, int data, boolean signature) throws Exception {
        String manifest = "Manifest-Version: 1.0\r\nFabric-Loom-Client-Only-Entries: " + entries
                + "\r\nImplementation-Title: " + marker + "\r\n\r\n";
        Map<String,byte[]> items = new HashMap<>();
        items.put("META-INF/MANIFEST.MF",manifest.getBytes(StandardCharsets.UTF_8));
        items.put("a",new byte[]{(byte)data});
        items.put("b",new byte[]{1});
        items.put("c",new byte[]{2});
        if (signature) items.put("META-INF/test.SF",new byte[]{0});
        byte[] bytes = jar(null,items);
        Path file = Files.write(Files.createTempFile(root,"loom",".jar"),bytes);
        Mod mod = new Mod(file,IO.hash(bytes),file.getFileName().toString());
        mod.kind=Mod.Kind.FABRIC;
        mod.id="module";
        mod.parent=mod.file;
        mod.source=game.version;
        mod.version="1.0";
        return mod;
    }

    private static void plan() throws Exception {
        Mod first = loomModule("a;\r\n b","api",1,false);
        Mod other = loomModule("b;\r\n a","api",1,false);
        Plan shared = new Plan(game,Arrays.asList(first,other));
        is(!shared.blocked() && shared.active.size()==1 && other.skipped,"Loom order treated as a conflict");
        for (Mod conflict : Arrays.asList(loomModule("b;\r\n c","api",1,false),
                loomModule("b;\r\n a","app",1,false), loomModule("b;\r\n a","api",0,false),
                loomModule("b;\r\n b","api",1,false))) {
            is(new Plan(game,Arrays.asList(first,conflict)).blocked(),"Different module was discarded");
        }
        is(new Plan(game,Arrays.asList(loomModule("a;b","api",1,true),
                loomModule("b;a","api",1,true))).blocked(),"Signature-bearing duplicates were merged");
        other.skipped=false;
        other.parent=null;
        is(new Plan(game,Arrays.asList(first,other)).blocked(),"Top-level manifest mismatch ignored");
        LoaderView.Record sample=new LoaderView.Record("sample","sample","1.0",null);
        sample.archive=new Mod(null,"","sample");
        String[] edges={"required","recommended","optional","warning","incompatible"};
        for (String type:edges) sample.archive.depends(type,">=1.20 <1.22 || =26.4",type,"NONE");
        int nDep=0;
        for (LoaderView.Dependency dep:sample.getDependencies()) {
            equal(edges[nDep],dep.getModId());
            equal(LoaderView.Dependency.Kind.values()[nDep],dep.getKind());
            equal(dep.getKind(),LoaderView.Dependency.Kind.parse(dep.getKind().getKey()));
            equal(nDep<3,dep.getKind().isPositive());
            equal(nDep>0&&nDep<4,dep.getKind().isSoft());
            is(dep.matches(new LoaderView.V("1.21.1")) && dep.matches(new LoaderView.V("26.4"))
                    && !dep.matches(new LoaderView.V("1.12.2")),"dependency predicate");
            equal(2,dep.getVersionRequirements().size());
            nDep++;
        }
        equal(5,nDep);
        fails(UnsupportedOperationException.class,()->sample.getDependencies().clear());
        Mod early = candidate("early","1",null);
        early.kind = Mod.Kind.NEOFORGE;
        early.loader = "javafml";
        early.loaderRange = "[4,)";
        early.depends("minecraft","[1.21,1.21.1)","required","NONE");
        early.depends("neoforge","[21.0.166]","required","NONE");
        is(new Plan(game,Collections.singletonList(early)).blocked(),"Matrix enabled without profile");
        early.errors.clear();
        early.named121 = true;
        Plan accepted = new Plan(game,Collections.singletonList(early));
        is(!accepted.blocked() && early.notes.size()==2,"Early 1.21 matrix mismatch");
        equal("[1.21,1.21.1)",early.minecraft);
        equal("1.21.1",early.source);
        equal(null,NeoProfile.alias(early,"26.4","minecraft","[1.21]"));
        equal(null,NeoProfile.alias(early,"1.21.1","minecraft","[1.20.1]"));
        equal(null,NeoProfile.alias(early,"1.21.1","neoforge","[21.0.167]"));
        equal(null,NeoProfile.alias(early,"1.21.1","custom","[21.0.166]"));
        early.depends("minecraft","[1.21]","incompatible","NONE");
        is(new Plan(game,Collections.singletonList(early)).blocked(),"Ignored matrix conflict");
        early.kind = Mod.Kind.FABRIC;
        equal(null,NeoProfile.alias(early,"1.21.1","minecraft","[1.21]"));
        Mod a = candidate("a","1",null);
        Mod b = candidate("b","2",null);
        a.depends("library",">=2","required","NONE");
        b.provided.put("library","2.1");
        Plan success = new Plan(game,Arrays.asList(a,b));
        is(!success.blocked(),"Alias provider missing");
        equal(Arrays.asList("b","a"),success.order);
        equal(success.digest,new Plan(game,Arrays.asList(b,a)).digest);
        b.depends("a","*","required","NONE");
        is(new Plan(game,Arrays.asList(a,b)).blocked(),"Cycle accepted");
        is(new Plan(game,Arrays.asList(candidate("dup","1",null),candidate("dup","2",null))).blocked(),"Duplicate accepted");
        Mod app = candidate("app","1",null);
        Mod old = candidate("lib","1.3.1+aaa","starter");
        Mod newest = candidate("lib","1.3.2+bbb","suite");
        Plan picked = new Plan(game,Arrays.asList(app,old,newest));
        is(!picked.blocked() && old.skipped && !newest.skipped,"Did not pick highest nested version");
        app.depends("lib","<1.3.2","required","NONE");
        old.skipped=false;
        Plan bounded = new Plan(game,Arrays.asList(newest,app,old));
        is(!bounded.blocked() && newest.skipped && !old.skipped,"Did not respect nested bound");
        is(new Plan(game,Arrays.asList(app,candidate("lib","1.5",null))).blocked(),"Mismatch accepted");
        Mod forbidden = candidate("parent","1",null);
        forbidden.depends("lib","*","incompatible","NONE");
        is(new Plan(game,Arrays.asList(forbidden,candidate("lib","2",null))).blocked(),"Mandatory conflict accepted");
        Mod p = candidate("nested","1.0.82","a"), q = candidate("nested","1.0.87","b");
        for (Mod m : Arrays.asList(p,q)) {
            m.kind = Mod.Kind.NEOFORGE;
            m.loader = "javafml";
            m.loaderRange = "[1,)";
            m.coordinate = "org.example:component";
            m.artifactVersion = m.version + "+mc1.21.1";
            m.artifactRange = "[1.0.82+mc1.21.1,)";
        }
        Mod copy = candidate("nested","1.0.82","c");
        copy.kind = p.kind;
        copy.loader = p.loader;
        copy.loaderRange = p.loaderRange;
        copy.coordinate = p.coordinate;
        copy.artifactVersion = p.artifactVersion;
        copy.artifactRange = p.artifactRange;
        Plan merged = new Plan(game,Arrays.asList(q,p,copy));
        is(!merged.blocked() && p.skipped && copy.skipped && !q.skipped,"Maven coordinate resolution failed");
        p.skipped=false;
        p.artifactRange = "[1.0.82+mc1.21.1]";
        Plan limited = new Plan(game,Arrays.asList(p,q));
        is(!limited.blocked() && !p.skipped && q.skipped,"JarJar constraint ignored");
        q.skipped=false;
        q.artifactRange = "[1.0.87+mc1.21.1]";
        is(new Plan(game,Arrays.asList(p,q)).blocked(),"Incompatible JarJar ranges accepted");
        q.coordinate = "com.different:component";
        is(new Plan(game,Arrays.asList(p,q)).blocked(),"Coalesced distinct Maven coordinates");
        Mod libA=candidate("embedded-1","0","one"), libB=candidate("embedded-2","0","two");
        for (Mod lib : Arrays.asList(libA,libB)) {
            lib.kind=Mod.Kind.LIBRARY;
            lib.coordinate="test:binary";
            lib.artifactVersion=lib==libA?"0.5.0":"0.5.3";
            lib.artifactRange="["+lib.artifactVersion+",)";
        }
        Plan unified=new Plan(game,Arrays.asList(libA,libB));
        is(!unified.blocked() && libA.skipped && !libB.skipped,"Generated library ids split the same coordinate");
        libA.skipped=false;
        libA.artifactRange="[0.5.0]";
        is(new Plan(game,Arrays.asList(libA,libB)).blocked(),"Incompatible library versions merged");
        libB.coordinate="another:binary";
        Plan apart=new Plan(game,Arrays.asList(libA,libB));
        is(!apart.blocked() && apart.active.size()==2,"Distinct library identities collapsed");
        Bridge.Container target=new Bridge.Container(app);
        int[] called={0};
        target.messages.add(new Bridge.Message("source","app","alpha",() -> ++called[0]));
        target.messages.add(new Bridge.Message("second","app","beta",() -> 19));
        Bridge.Process received=new Bridge.Process(target);
        Bridge.Message msg=received.getIMCStream("alpha"::equals).findFirst().get();
        equal(0,called[0]);
        equal("source",msg.senderModId());
        equal(1,msg.messageSupplier().get());
        equal(0L,received.getIMCStream("alpha"::equals).count());
        equal(19,received.getIMCStream().findFirst().get().getMessageSupplier().get());
        equal(0L,received.getIMCStream().count());
        Mod lang = candidate("kotlinExample","1",null);
        lang.kind = Mod.Kind.NEOFORGE;
        lang.loader = "kotlinforforge";
        lang.loaderRange = "[5,)";
        is(new Plan(game,Collections.singletonList(lang)).blocked(),"Uninstalled language accepted");
    }

    private static byte[] jar(String meta, Map<String,byte[]> entries) throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        try (JarOutputStream out = new JarOutputStream(data)) {
            Map<String,byte[]> files = new TreeMap<>(entries);
            if (meta != null) files.put("fabric.mod.json",meta.getBytes(StandardCharsets.UTF_8));
            for (Map.Entry<String,byte[]> e : files.entrySet()) {
                out.putNextEntry(new ZipEntry(e.getKey()));
                out.write(e.getValue());
                out.closeEntry();
            }
        }
        return data.toByteArray();
    }

    private static void embeddedLibraries() throws Exception {
        Path dir=Files.createDirectory(root.resolve("game-library"));
        Path folder=Files.createDirectory(dir.resolve("mods"));
        String index="{\"jars\":[{\"identifier\":{\"group\":\"fixture\",\"artifact\":\"shared\"},"
                +"\"version\":{\"range\":\"[1,2)\",\"artifactVersion\":\"1\"},\"path\":\"libs/shared.jar\"}]}";
        String toml="modLoader=\"lowcodefml\"\nloaderVersion=\"*\"\nlicense=\"MIT\"\n"
                +"[[mods]]\nmodId=\"platform\"\nversion=\"1\"\n";
        Map<String,byte[]> outer=new HashMap<>(),inside=new HashMap<>();
        outer.put(Discovery.NEO,toml.getBytes(StandardCharsets.UTF_8));
        outer.put("META-INF/jarjar/metadata.json",index.getBytes(StandardCharsets.UTF_8));
        byte[] forge=toml.replace("platform","alternative").getBytes(StandardCharsets.UTF_8);
        inside.put(Discovery.FORGE,forge);
        inside.put("META-INF/MANIFEST.MF",("Manifest-Version: 1.0\r\nFMLModType: GAMELIBRARY\r\n"
                +"MixinConfigs: init.mixins.json\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        inside.put("init.mixins.json","{\"package\":\"fixture\",\"mixins\":[]}".getBytes(StandardCharsets.UTF_8));
        Path file=folder.resolve("platform.jar");
        outer.put("libs/shared.jar",jar(null,inside));
        Files.write(file,jar(null,outer));
        Options named=new Options(new String[]{"scan","--neo-api","auto","--target","1.21.1","--dir",dir.toString()},root,root);
        Options plain=new Options(new String[]{"scan","--target","1.21.1","--dir",dir.toString()},root,root);
        Plan plan=new Plan(game,new Discovery(game).scan(named));
        is(!plan.blocked(),"Embedded game library rejected");
        equal(2,plan.active.size());
        Mod lib=plan.archives.get(1);
        equal(Mod.Kind.LIBRARY,lib.kind);
        equal("fixture:shared",lib.coordinate);
        equal(Collections.singletonList("init.mixins.json"),lib.mixins);
        is(!plan.byId.containsKey("alternative"),"Forge-only mod was constructed in a NeoForge game library");
        equal(Mod.Kind.FORGE,new Discovery(game).scan(plain).get(1).kind);
        inside.put(Discovery.NEO,toml.replace("platform","second").getBytes(StandardCharsets.UTF_8));
        outer.put("libs/shared.jar",jar(null,inside));
        Files.write(file,jar(null,outer));
        Mod dual=new Discovery(game).scan(named).get(1);
        equal(Mod.Kind.NEOFORGE,dual.kind);
        equal("second",dual.id);
        inside.remove(Discovery.NEO);
        inside.put("META-INF/coremods.json","{}".getBytes(StandardCharsets.UTF_8));
        outer.put("libs/shared.jar",jar(null,inside));
        Files.write(file,jar(null,outer));
        is(new Plan(game,new Discovery(game).scan(named)).blocked(),"Game library hid an unsupported coremod");
        inside.remove("META-INF/coremods.json");
        Files.write(file,jar(null,inside));
        equal(Mod.Kind.FORGE,new Discovery(game).scan(named).get(0).kind);
        inside.remove("META-INF/MANIFEST.MF");
        outer.put("libs/shared.jar",jar(null,inside));
        Files.write(file,jar(null,outer));
        equal(Mod.Kind.FORGE,new Discovery(game).scan(named).get(1).kind);
    }

    private static void discovery() throws Exception {
        Path dir = Files.createDirectory(root.resolve("scan"));
        Path mods = Files.createDirectory(dir.resolve("mods"));
        String header = "{\"schemaVersion\":1,\"version\":\"1\",\"id\":\"";
        String sub = header+"sub\",\"depends\":{\"minecraft\":\"1.21.1\"}}";
        byte[] lib = jar(sub,Collections.emptyMap());
        String host = header + "outer\",\"depends\":{\"sub\":[\"1\",\"3\"]},\"jars\":[{\"file\":\"lib/sub.jar\"}]}";
        byte[] outer = jar(host,Collections.singletonMap("lib/sub.jar",lib));
        Files.write(mods.resolve("outer.jar"),outer);
        Files.write(mods.resolve("skip.jar"),jar(header + "onlyclient\",\"environment\":\"client\"}",Collections.emptyMap()));
        Options options = new Options(new String[]{"scan","--target",game.version,"--dir",dir.toString()},root,root);
        Plan scan = new Plan(game,new Discovery(game).scan(options));
        equal(3,scan.archives.size());
        equal(Arrays.asList("sub","outer"),scan.order);
        is(!scan.blocked(),"Unexpected scan failure");
        equal(IO.hash(outer),IO.hash(mods.resolve("outer.jar")));
        equal(IO.hash(lib), IO.hash(scan.byId.get("sub").path));
        Path dist = Files.createDirectory(root.resolve("distribution"));
        Path bundles = Files.createDirectory(dist.resolve("mods"));
        Map<String,byte[]> packageFiles = new HashMap<>();
        packageFiles.put("META-INF/MANIFEST.MF",("Manifest-Version: 1.0\r\nFMLModType: GAMELIBRARY\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        packageFiles.put("mcmod.info","[{\"modid\":\"inner\",\"version\":\"1\"}]".getBytes(StandardCharsets.UTF_8));
        String metadata = "{\"jars\":[{\"identifier\":{\"group\":\"test\",\"artifact\":\"game\"},"
                + "\"version\":{\"range\":\"[1,2)\",\"artifactVersion\":\"1\"},\"path\":\"libs/game.jar\"}]}";
        packageFiles.put("META-INF/jarjar/metadata.json",metadata.getBytes(StandardCharsets.UTF_8));
        String nested = "modLoader=\"lowcodefml\"\nloaderVersion=\"[4,)\"\n[[mods]]\nmodId=\"inner\"\nversion=\"1\"\n"
                + "[[dependencies.inner]]\nmodId=\"minecraft\"\nversionRange=\"[1.21,1.21.1)\"\n";
        packageFiles.put("libs/game.jar",jar(null,Collections.singletonMap(Discovery.NEO,nested.getBytes(StandardCharsets.UTF_8))));
        Files.write(bundles.resolve("distribution.jar"),jar(null,packageFiles));
        Options strict = new Options(new String[]{"scan","--target",game.version,"--dir",dist.toString()},root,root);
        Options named = new Options(new String[]{"scan","--neo-api","auto","--target",game.version,"--dir",dist.toString()},root,root);
        is(new Plan(game,new Discovery(game).scan(strict)).blocked(),"Wrong profile accepted early dependency");
        Plan resolved = new Plan(game,new Discovery(game).scan(named));
        is(!resolved.blocked(),"Library wrapper rejected");
        equal(2,resolved.active.size());
        equal(Mod.Kind.LIBRARY,resolved.archives.get(0).kind);
        equal(Mod.Kind.NEOFORGE,resolved.byId.get("inner").kind);
        equal("1.21.1",resolved.byId.get("inner").source);
        equal("[1.21,1.21.1)",resolved.byId.get("inner").minecraft);
        is(resolved.byId.get("inner").notes.stream().anyMatch(x -> x.contains("VersionSupportMatrix")),"No provenance");
        packageFiles.put("META-INF/MANIFEST.MF",("Manifest-Version: 1.0\r\nFMLModType: LIBRARY\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        packageFiles.put(Discovery.NEO,nested.getBytes(StandardCharsets.UTF_8));
        Files.write(bundles.resolve("distribution.jar"),jar(null,packageFiles));
        is(new Plan(game,new Discovery(game).scan(named)).blocked(),"Duplicate module hidden without a locator");
        packageFiles.put(Discovery.LOCATOR,"test.Locator\n".getBytes(StandardCharsets.UTF_8));
        Files.write(bundles.resolve("distribution.jar"),jar(null,packageFiles));
        Plan wrapper=new Plan(game,new Discovery(game).scan(named));
        is(!wrapper.blocked(),"Same descriptor in a locator wrapper was treated as a second mod");
        equal(Mod.Kind.LIBRARY,wrapper.archives.get(0).kind);
        equal("inner",wrapper.archives.get(1).id);
        wrapper.archives.get(1).skipped=true;
        is(new Plan(game,wrapper.archives).blocked(),"Dropped the only implementation");
        packageFiles.put(Discovery.NEO,nested.replace("1.21,","1.18,").getBytes(StandardCharsets.UTF_8));
        Files.write(bundles.resolve("distribution.jar"),jar(null,packageFiles));
        is(new Plan(game,new Discovery(game).scan(named)).blocked(),"Wrapper ignored different dependency constraints");
        packageFiles.put(Discovery.NEO,nested.getBytes(StandardCharsets.UTF_8));
        packageFiles.put(Discovery.GRAPHICS,"# service\nmissing.Provider\n".getBytes(StandardCharsets.UTF_8));
        Files.write(bundles.resolve("distribution.jar"),jar(null,packageFiles));
        is(new Plan(game,new Discovery(game).scan(named)).blocked(),"Missing graphics service accepted");
        Files.write(mods.resolve("malformed.jar"),jar("{bad",Collections.emptyMap()));
        is(new Plan(game,new Discovery(game).scan(options)).blocked(),"Malformed JAR not blocked");
        Files.write(dir.resolve("layerport-sources.json"),("{\"" + IO.hash(lib) + "\":\"1.7.10\"}").getBytes(StandardCharsets.UTF_8));
        List<Mod> wrong = new Discovery(game).scan(options);
        is(wrong.stream().anyMatch(m -> "sub".equals(m.id) && !m.errors.isEmpty()),"Source override bypassed dependency");
    }

    private static MethodNode entitySave(ClassNode cls,boolean reading) {
        String old="net/minecraft/nbt/CompoundTag";
        String method=reading ? "readAdditionalSaveData" : "addAdditionalSaveData";
        MethodNode handler=new MethodNode(ACC_PRIVATE,"save","(L"+old+
                ";Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V",null,null);
        AnnotationNode inject=new AnnotationNode("Lorg/spongepowered/asm/mixin/injection/Inject;");
        inject.values=Arrays.<Object>asList("method",Collections.singletonList(method));
        handler.visibleAnnotations=Collections.singletonList(inject);
        handler.maxLocals=4;
        handler.maxStack=6;
        cls.methods.add(handler);
        return handler;
    }

    private static void entityValues() throws Exception {
        String old="net/minecraft/nbt/CompoundTag", entity="net/minecraft/world/entity/ExperienceOrb";
        String base="net/minecraft/world/level/storage/Value";
        equal("readAdditionalSaveData(L"+base+"Input;)V",
            ValueRules.selector("readAdditionalSaveData(L"+old+";)V"));
        equal("L"+entity+";addAdditionalSaveData(L"+base+"Output;)V",
            ValueRules.selector("L"+entity+";addAdditionalSaveData(L"+old+";)V"));
        String unrelated="Lother/Type;readAdditionalSaveData(L"+old+";)V";
        equal(unrelated,ValueRules.selector(unrelated));
        ClassNode cls=new ClassNode();
        cls.name="sample/EntityData";
        cls.fields.add(new FieldNode(ACC_PRIVATE,"value","I",null,null));
        MethodNode save=entitySave(cls,false);
        save.visitVarInsn(ALOAD,1);
        save.visitLdcInsn("extra");
        save.visitTypeInsn(NEW,old);
        save.visitInsn(DUP);
        save.visitMethodInsn(INVOKESPECIAL,old,"<init>","()V",false);
        save.visitInsn(DUP);
        save.visitLdcInsn("amount");
        save.visitInsn(ICONST_1);
        save.visitMethodInsn(INVOKEVIRTUAL,old,"putInt","(Ljava/lang/String;I)V",false);
        save.visitMethodInsn(INVOKEVIRTUAL,old,"put","(Ljava/lang/String;Lnet/minecraft/nbt/Tag;)Lnet/minecraft/nbt/Tag;",false);
        save.visitInsn(POP);
        save.visitInsn(RETURN);
        MethodNode read=entitySave(cls,true);
        read.visitVarInsn(ALOAD,1);
        read.visitLdcInsn("extra");
        read.visitMethodInsn(INVOKEVIRTUAL,old,"getCompound","(Ljava/lang/String;)L"+old+";",false);
        read.visitLdcInsn("amount");
        read.visitMethodInsn(INVOKEVIRTUAL,old,"getInt","(Ljava/lang/String;)I",false);
        read.visitInsn(POP);
        read.visitInsn(RETURN);
        is(ValueRules.adapt(cls,entity),"Save data was not migrated");
        equal(1,cls.fields.size());
        is(save.desc.startsWith("(L"+base+"Output;") && read.desc.startsWith("(L"+base+"Input;"),"Wrong save types");
        List<String> calls=new ArrayList<>();
        for (MethodNode m : cls.methods) for (AbstractInsnNode n : m.instructions) if (n instanceof MethodInsnNode) {
            MethodInsnNode call=(MethodInsnNode)n;
            calls.add(call.owner+"."+call.name);
            is(call.itf==call.owner.startsWith(base),"Wrong invocation kind "+call.name);
        }
        equal(Arrays.asList(old+".<init>",old+".putInt",base+"Output.store",base+"Input.read",old+".<init>",
                           "java/util/Optional.orElse",old+".getIntOr"),calls);
        is(!ValueRules.adapt(cls,entity),"Repeated migration changed modern descriptors");
        ClassNode omitted=new ClassNode();
        omitted.name="sample/Alias";
        MethodNode leaking=entitySave(omitted,true);
        leaking.visitVarInsn(ALOAD,1);
        leaking.visitVarInsn(ASTORE,3);
        leaking.visitInsn(RETURN);
        fails(UnsupportedOperationException.class,()->ValueRules.adapt(omitted,entity));
        ClassNode retained=new ClassNode();
        retained.name="sample/ReadsOldValue";
        MethodNode replacing=entitySave(retained,false);
        replacing.visitVarInsn(ALOAD,1);
        replacing.visitLdcInsn("extra");
        replacing.visitInsn(ACONST_NULL);
        replacing.visitMethodInsn(INVOKEVIRTUAL,old,"put","(Ljava/lang/String;Lnet/minecraft/nbt/Tag;)Lnet/minecraft/nbt/Tag;",false);
        replacing.visitVarInsn(ASTORE,3);
        replacing.visitInsn(RETURN);
        fails(UnsupportedOperationException.class,()->ValueRules.adapt(retained,entity));
        ClassNode dup=new ClassNode();
        dup.name="sample/TwoConsumers";
        MethodNode fork=entitySave(dup,true);
        fork.visitVarInsn(ALOAD,1);
        fork.visitInsn(DUP);
        fork.visitMethodInsn(INVOKESTATIC,dup.name,"take","(L"+old+";)V",false);
        fork.visitLdcInsn("value");
        fork.visitMethodInsn(INVOKEVIRTUAL,old,"getInt","(Ljava/lang/String;)I",false);
        fork.visitInsn(POP);
        fork.visitInsn(RETURN);
        fails(UnsupportedOperationException.class,()->ValueRules.adapt(dup,entity));
    }

    private static void mending() throws Exception {
        String entry="Ljava/util/Map$Entry;", optional="Ljava/util/Optional;";
        ClassNode node=new ClassNode();
        node.name="sample/Experience";
        for (int kind=0;kind<3;kind++) {
            MethodNode method=new MethodNode(ACC_PRIVATE,"choice","("+entry+")"+entry,null,null);
            method.visitVarInsn(ALOAD,0);
            method.visitVarInsn(ALOAD,1);
            method.visitFieldInsn(PUTFIELD,kind==1 ? "sample/Other" : node.name,"selected",entry);
            if (kind==2) method.visitInsn(ACONST_NULL);
            else method.visitVarInsn(ALOAD,1);
            method.visitInsn(ARETURN);
            if (kind==0) {
                MendingRules.liftCapture(node,method);
                equal("("+optional+")"+optional,method.desc);
                equal(6,method.instructions.size());
                MethodInsnNode adapt=(MethodInsnNode)method.instructions.get(2);
                equal(node.name,adapt.owner);
                equal("("+optional+")"+entry,adapt.desc);
                equal(ALOAD,method.instructions.get(4).getOpcode());
            } else {
                fails(UnsupportedOperationException.class,()->MendingRules.liftCapture(node,method));
                equal("("+entry+")"+entry,method.desc);
            }
        }
    }

    private static ClassNode factory(String id,String method,String gl,String operation) {
        ClassNode node=new ClassNode();
        node.nestHostClass="sample/BufferInterface";
        node.name=node.nestHostClass+"$"+id;
        node.interfaces.add(node.nestHostClass);
        MethodNode m=new MethodNode(ACC_PUBLIC,method,"()I",null,null);
        m.visitMethodInsn(INVOKESTATIC,"org/lwjgl/opengl/"+gl,operation,"()I",false);
        m.visitInsn(IRETURN);
        m.visitMaxs(1,1);
        node.methods.add(m);
        return node;
    }

    private static void graphics() throws Exception {
        ClassNode parent=new ClassNode();
        parent.name="sample/BufferInterface";
        parent.access=ACC_PUBLIC|ACC_INTERFACE|ACC_ABSTRACT;
        parent.methods.add(new MethodNode(ACC_PUBLIC|ACC_ABSTRACT,"allocate","()I",null,null));
        ClassNode legacy=factory("Bound","allocate","GL15","glGenBuffers");
        ClassNode direct=factory("Direct","allocate","GL45C","glCreateBuffers");
        parent.nestMembers=Arrays.asList(legacy.name,direct.name);
        is(!BufferRules.adapt(legacy,parent,null),"Rewrote a factory with no peer");
        is(!BufferRules.adapt(legacy,parent,factory("Direct","reserve","GL45C","glCreateBuffers")),
           "Unrelated peer method");
        is(!BufferRules.adapt(legacy,parent,factory("Direct","allocate","GL45C","glCreateTextures")),
           "Unrelated GL operation");
        ClassNode different=factory("Bound","allocate","GL15","glGenBuffers");
        different.methods.get(0).instructions.insert(new InsnNode(NOP));
        is(!BufferRules.adapt(different,parent,direct),"Complex factory changed");
        is(BufferRules.adapt(legacy,parent,direct),"Missing buffer initialization");
        is(!BufferRules.adapt(legacy,parent,direct),"Repeated buffer change");
        is(!BufferRules.adapt(direct,parent,legacy),"Rewrote the DSA branch");
        MethodNode m=legacy.methods.get(0);
        equal(2,m.maxLocals);
        List<String> operations=new ArrayList<>();
        for (AbstractInsnNode n : m.instructions) {
            if (n instanceof LdcInsnNode) equal(0x8F37,((LdcInsnNode)n).cst);
            if (n instanceof MethodInsnNode) operations.add(((MethodInsnNode)n).name);
        }
        equal(Arrays.asList("glGenBuffers","glGetInteger","glBindBuffer","glBindBuffer"),operations);
        new org.objectweb.asm.tree.analysis.Analyzer<>(new org.objectweb.asm.tree.analysis.BasicVerifier())
                .analyzeAndComputeMaxs(legacy.name,m);
        equal(3,m.maxStack);
    }

    private static byte[] pistonResolver(boolean reverse) {
        String state="net/minecraft/world/level/block/state/BlockState";
        org.objectweb.asm.ClassWriter out=new org.objectweb.asm.ClassWriter(org.objectweb.asm.ClassWriter.COMPUTE_FRAMES);
        out.visit(V1_8,ACC_PUBLIC,PistonRules.RESOLVER,null,"java/lang/Object",null);
        for (String name:Arrays.asList("addBlockLine","addBranchingBlocks")) {
            org.objectweb.asm.MethodVisitor m=out.visitMethod(ACC_PUBLIC|ACC_STATIC,name,
                    "(L"+state+";L"+state+";)Z",null,null);
            m.visitCode();
            for (int i=0;i<(name.equals("addBlockLine")?2:1);i++) {
                m.visitVarInsn(ALOAD,i);
                m.visitMethodInsn(INVOKEVIRTUAL,state,"isStickyBlock","()Z",false);
                m.visitInsn(POP);
            }
            org.objectweb.asm.Label no=new org.objectweb.asm.Label();
            for (int i=0;i<2;i++) {
                m.visitVarInsn(ALOAD,reverse?i:0);
                m.visitVarInsn(ALOAD,reverse?1-i:1);
                m.visitMethodInsn(INVOKEVIRTUAL,state,"canStickTo","(L"+state+";)Z",false);
                m.visitJumpInsn(IFEQ,no);
            }
            m.visitInsn(ICONST_1);
            m.visitInsn(IRETURN);
            m.visitLabel(no);
            m.visitInsn(ICONST_0);
            m.visitInsn(IRETURN);
            m.visitMaxs(0,0);
            m.visitEnd();
        }
        out.visitEnd();
        return out.toByteArray();
    }

    private static void pistonRules() throws Exception {
        String name=PistonRules.RESOLVER.replace('/','.');
        byte[] original=pistonResolver(true);
        Mod carpet=new Mod(root.resolve("carpet.jar"),
                "079fc8a4e073eb24b010ffcc588e59f93b984143e17d8ef19fbb0b6aff0f19d9","carpet.jar");
        Mod moon=new Mod(root.resolve("moon.jar"),
                "3cb653f1ff215ab01baedd55cf372c42b5b56a8118ea1d1c7b0d3d0ebb0e3683","moon.jar");
        carpet.id="carpet";
        moon.id="moonlight";
        for (List<Mod> mods:Arrays.asList(Collections.singletonList(carpet),
                Arrays.asList(candidate("carpet","other",null),moon),
                Arrays.asList(carpet,candidate("moonlight","other",null)),Arrays.asList(carpet,moon))) {
            boolean directional=mods.contains(carpet) && mods.contains(moon);
            try (GameLoader loader=new GameLoader(Collections.emptyList())) {
                PistonRules.install(loader,mods);
                equal(1,loader.passes.size());
                GameLoader.Pass pass=loader.passes.get(0);
                is(pass.apply("sample.Unrelated",original)==original,"Unexpected piston transform");
                fails(IllegalStateException.class,()->pass.apply(name,pistonResolver(false)));
                byte[] linked=pass.apply(name,original);
                fails(IllegalStateException.class,()->pass.apply(name,linked));
                ClassNode resolver=new ClassNode();
                new org.objectweb.asm.ClassReader(linked).accept(resolver,0);
                equal(4,resolver.methods.size());
                for (MethodNode method:resolver.methods) {
                    if (!method.name.startsWith("add")) continue;
                    int queries=method.name.equals("addBlockLine")?2:1;
                    List<String> calls=new ArrayList<>();
                    for (AbstractInsnNode n:method.instructions.toArray()) {
                        if (n instanceof MethodInsnNode) calls.add(((MethodInsnNode)n).name);
                        if (n instanceof MethodInsnNode && ((MethodInsnNode)n).name.equals("getBlock")
                                && n.getPrevious() instanceof VarInsnNode)
                            equal(method.name.equals("addBlockLine")?0:1,((VarInsnNode)n.getPrevious()).var);
                    }
                    equal(queries,Collections.frequency(calls,"isSticky"));
                    equal(1,Collections.frequency(calls,"canStickToEachOther"));
                    equal(directional?queries:0,Collections.frequency(calls,"isStickyBlock"));
                    equal(directional?2:0,Collections.frequency(calls,"canStickTo"));
                    equal(directional?queries+1:0,Collections.frequency(calls,"getBlock"));
                }
            }
        }
    }

    private static void mixinAudit() throws Exception {
        String target="net/minecraft/test/Entity";
        org.objectweb.asm.ClassWriter base=new org.objectweb.asm.ClassWriter(0);
        base.visit(V1_8,ACC_PUBLIC|ACC_ABSTRACT,target,null,"java/lang/Object",null);
        base.visitField(ACC_PRIVATE,"exists","I",null,null).visitEnd();
        base.visitMethod(ACC_PUBLIC|ACC_ABSTRACT,"alive","()Z",null,null).visitEnd();
        base.visitEnd();
        String origin="fixture/Injector";
        org.objectweb.asm.ClassWriter source=new org.objectweb.asm.ClassWriter(0);
        source.visit(V1_8,ACC_PUBLIC|ACC_ABSTRACT,origin,null,"java/lang/Object",null);
        org.objectweb.asm.AnnotationVisitor annotation=source.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;",false);
        org.objectweb.asm.AnnotationVisitor types=annotation.visitArray("value");
        types.visit(null,Type.getObjectType(target));
        types.visitEnd();
        annotation.visitEnd();
        for (String field : Arrays.asList("exists","gone")) {
            org.objectweb.asm.FieldVisitor f=source.visitField(ACC_PRIVATE,field,"I",null,null);
            f.visitAnnotation("Lorg/spongepowered/asm/mixin/Shadow;",true).visitEnd();
            f.visitEnd();
        }
        org.objectweb.asm.MethodVisitor body=source.visitMethod(ACC_PUBLIC,"handler","()V",null,null);
        body.visitCode();
        for (String call : Arrays.asList("helper","alive","oldIdentity")) {
            body.visitVarInsn(ALOAD,0);
            body.visitMethodInsn(INVOKEVIRTUAL,origin,call,"()Z",false);
            body.visitInsn(POP);
        }
        body.visitInsn(RETURN);
        body.visitMaxs(1,1);
        body.visitEnd();
        source.visitMethod(ACC_PUBLIC|ACC_ABSTRACT,"helper","()Z",null,null).visitEnd();
        source.visitEnd();
        Mod m=candidate("injector","1",null);
        m.mixins.add("fixture.mixins.json");
        try (GameLoader loader=new GameLoader(Collections.emptyList())) {
            loader.resources.put(target+".class",base.toByteArray());
            new LinkAudit(loader,true).inspect(m,source.toByteArray());
            equal(2,m.linkRisks.size());
            is(m.linkRisks.stream().anyMatch(x -> x.contains(".gone:I")),"Missing shadow diagnostic");
            is(m.linkRisks.stream().anyMatch(x -> x.contains(".oldIdentity()Z")),"Missing inherited diagnostic");
            is(m.errors.isEmpty() && !loader.loaded(target.replace('/','.')),"Static audit executed a game class");
        }
    }

    private static void resources() throws Exception {
        JsonObject universal=JsonParser.parseString("{\"pack\":{\"min_format\":48,\"max_format\":129.0}}").getAsJsonObject();
        is(PackSet.covers(universal,129),"explicit format at upper bound");
        is(!PackSet.covers(universal,130) && !PackSet.covers(universal,47),"format outside range");
        JsonObject range=universal.getAsJsonObject("pack");
        range.add("min_format",JsonParser.parseString("[129,1]"));
        is(!PackSet.covers(universal,129),"minimum minor too new");
        range.add("min_format",JsonParser.parseString("[129,0]"));
        is(PackSet.covers(universal,129),"exact lower version");
        range.addProperty("max_format",129.1);
        is(!PackSet.covers(universal,129),"reject fractional major");
        range.remove("max_format");
        is(!PackSet.covers(universal,129),"no implicit upper bound");
        JsonObject oldRange=obj("pack",obj("pack_format",48,"supported_formats",list(48,61)));
        is(Data121.covers(oldRange,48) && Data121.covers(oldRange,61) && !Data121.covers(oldRange,62),
                "format-48 interval includes both ends");
        is(!Data121.covers(obj("pack",obj("pack_format",49)),48),"distinct source format");
        is(!Data121.covers(obj("pack",obj("pack_format",7,"supported_formats",list(48,61))),48),
                "source header outside own interval");
        fails(ArithmeticException.class,()->Data121.covers(obj("pack",obj("pack_format",48.6)),48));
        fails(IllegalArgumentException.class,()->Data121.covers(obj("pack",obj("pack_format",48,
                "supported_formats",list(48,60,61))),48));
        equal("#minecraft:wool",Recipes.flatten("wool",32767));
        EditEngine.Pos zero=new EditEngine.Pos(0,0,0);
        equal(zero,new EditEngine.Pos(0,0,0));
        EditEngine.volume(zero,new EditEngine.Pos(31,31,31));
        fails(IllegalArgumentException.class,()->EditEngine.volume(zero,new EditEngine.Pos(31,32,31)));
        fails(IllegalArgumentException.class,()->EditEngine.volume(
                new EditEngine.Pos(Integer.MIN_VALUE,0,Integer.MIN_VALUE),
                new EditEngine.Pos(Integer.MAX_VALUE,0,Integer.MAX_VALUE)));
        fails(IllegalArgumentException.class,()->ClassicEditor.executeArgs(null,null,null,new String[]{"undo","extra"}));
        equal("minecraft:blue_wool",Recipes.flatten("minecraft:wool",11));
        equal("minecraft:sugar_cane",Recipes.flatten("reeds",0));
        equal("minecraft:lapis_lazuli",Recipes.flatten("dye",4));
        equal("minecraft:iron_ingot",Recipes.fallback("ingots/iron"));
        fails(IllegalArgumentException.class,()->Recipes.flatten("unmapped",8));
        JsonObject source = JsonParser.parseString("{\"type\":\"minecraft:crafting_shapeless\"," +
            "\"ingredients\":[{\"type\":\"forge:ore_dict\",\"ore\":\"ingotIron\"},{\"item\":\"minecraft:reeds\"}]," +
            "\"result\":{\"item\":\"minecraft:slime_ball\",\"count\":9}}").getAsJsonObject();
        Recipes modern = new Recipes("26.4");
        JsonObject smith=modern.adapt(obj("type","minecraft:smithing_transform","template",list(),
                "base",obj("item","minecraft:jigsaw"),"addition",obj("item","minecraft:elytra"),
                "result",obj("id","minecraft:elytra")));
        is(!smith.has("template") && smith.has("addition") && smith.has("base"),"optional smithing template");
        JsonObject migrated = modern.adapt(source);
        equal("#forge:ingots/iron",migrated.getAsJsonArray("ingredients").get(0).getAsString());
        equal("minecraft:sugar_cane",migrated.getAsJsonArray("ingredients").get(1).getAsString());
        equal("minecraft:slime_ball",migrated.getAsJsonObject("result").get("id").getAsString());
        equal(9,migrated.getAsJsonObject("result").get("count").getAsInt());
        is(source.getAsJsonObject("result").has("item"),"Original modified");
        JsonObject blocked = source.deepCopy();
        blocked.add("conditions",new JsonArray());
        fails(IllegalArgumentException.class,()->modern.adapt(blocked));
        PackSet p = new PackSet(game);
        equal("data/z/tags/block/test.json",p.migrate("data/z/tags/blocks/test.json"));
        equal("data/z/recipe/a.json",p.migrate("data/z/recipes/a.json"));
        p.register("z","recipe",source);
        fails(IllegalArgumentException.class,()->p.register("x","z:recipe",source));
        fails(IllegalArgumentException.class,()->p.register("z","../bad",source));
        String key = "assets/test/models/item/charcoal.json";
        is(AssetRules.migrate("assets/test/textures/item/desktop.ini",new byte[0],true).isEmpty(),"OS metadata not mounted");
        fails(IOException.class,()->AssetRules.migrate("assets/test/textures/item/other.ini",new byte[0],true));
        Map<String,byte[]> converted = AssetRules.migrate(key,"{\"parent\":\"item/generated\"}".getBytes(StandardCharsets.UTF_8),true);
        is(IO.utf8(converted.get("assets/test/items/charcoal.json")).contains("test:item/charcoal"),"Missing item definition");
        fails(IOException.class,()->AssetRules.migrate(key,"{\"overrides\":[]}".getBytes(StandardCharsets.UTF_8),true));
        JsonObject legacyModel=obj("parent","item/generated","overrides",list(
                obj("predicate",obj("custom_model_data",710),"model","test:item/original"),
                obj("predicate",obj("custom_model_data",715),"model","test:item/hidden"),
                obj("predicate",obj("custom_model_data",712),"model","test:item/second"),
                obj("predicate",obj("custom_model_data",712),"model","test:item/latest")));
        Map<String,byte[]> migratedModel=AssetRules.migrate(key,Data26.encode(legacyModel),true);
        JsonObject dispatch=JsonParser.parseString(IO.utf8(migratedModel.get("assets/test/items/charcoal.json")))
                .getAsJsonObject().getAsJsonObject("model");
        equal("minecraft:range_dispatch",dispatch.get("type").getAsString());
        equal("test:item/charcoal",dispatch.getAsJsonObject("fallback").get("model").getAsString());
        equal(2,dispatch.getAsJsonArray("entries").size());
        equal("test:item/latest",dispatch.getAsJsonArray("entries").get(1).getAsJsonObject()
                .getAsJsonObject("model").get("model").getAsString());
        equal(obj("parent","item/generated"),JsonParser.parseString(IO.utf8(migratedModel.get(key))));
        fails(IOException.class,()->AssetRules.migrate(key,Data26.encode(legacyModel),false));
        legacyModel.getAsJsonArray("overrides").get(0).getAsJsonObject().getAsJsonObject("predicate").addProperty("pull",1);
        fails(IOException.class,()->AssetRules.migrate(key,Data26.encode(legacyModel),true));
        equal("{\"a\":\"%1$s\"}", IO.utf8(AssetRules.migrate("assets/test/lang/en_US.lang",
            "a=%1$d".getBytes(StandardCharsets.UTF_8),true).get("assets/test/lang/en_us.json")));
        equal(Type.INT_TYPE, MixinArrays.component("I","[I"));
        equal(Type.getObjectType("n"), MixinArrays.component("n","[[Ln;"));
        equal(Type.getObjectType("I"), MixinArrays.component("I","[LI;"));
        byte[] mixin = IO.read(Suite.class.getResourceAsStream("/org/spongepowered/asm/mixin/transformer/MixinTargetContext.class"),IO.CLASS_LIMIT);
        is(MixinArrays.adapt(mixin).length>0,"Sponge descriptor adaptation failed");
    }

    private static void events() throws Exception {
        Bridge.Events bus = new Bridge.EventBus();
        StringBuilder sequence = new StringBuilder();
        bus.addListener(Bridge.Priority.LOW,false,Bridge.Pickup.class,e -> sequence.append("miss"));
        bus.addListener(Bridge.Priority.LOWEST,true,Bridge.Event.class,e -> sequence.append("after"));
        bus.addListener(Bridge.Priority.HIGHEST,false,Bridge.Pickup.class,e -> { sequence.append("first"); e.setCanceled(true); });
        is(bus.post(new Bridge.Pickup(1,2)),"Expected cancellation");
        equal("firstafter",sequence.toString());
        fails(UnsupportedOperationException.class,()->new Bridge.Event().setCanceled(true));
        Bridge.Setup event = new Bridge.Setup(new Bridge.Container(candidate("test","1",null)));
        CompletableFuture<Void> future = event.enqueueWork(() -> sequence.append("!"));
        is(!future.isDone(),"Enqueued task ran synchronously");
        new Bridge.EventBus().post(event);
        is(future.isDone() && sequence.toString().endsWith("!"),"Work queue not drained");
        Bridge.Setup error = new Bridge.Setup(event.owner);
        CompletableFuture<Void> failed = error.enqueueWork(() -> { throw new IllegalStateException("async error"); });
        fails(IllegalStateException.class,() -> new Bridge.EventBus().post(error));
        is(failed.isCompletedExceptionally(),"Lost work failure");
    }

    private static void guards() throws Exception {
        for (String illegal : Arrays.asList("../escape","a/../b","c:bad","a\\b","/a",""))
            fails(IOException.class,()->IO.safe(root,illegal));
        equal(root.resolve("a/b.jar"),IO.safe(root,"a/b.jar"));
        fails(IOException.class,()->IO.read(new ByteArrayInputStream(new byte[5]),4));
        byte[] sample = {0,127,-128};
        is(Arrays.equals(sample,IO.sized(new ByteArrayInputStream(sample),3,3)),"Exact class input");
        is(Arrays.equals(sample,IO.sized(new ByteArrayInputStream(sample),-1,3)),"Unknown size");
        equal(0,IO.sized(new ByteArrayInputStream(new byte[0]),0,0).length);
        fails(IOException.class,()->IO.sized(new ByteArrayInputStream(sample),3,2));
        fails(IOException.class,()->IO.sized(new ByteArrayInputStream(sample),2,3));
        fails(EOFException.class,()->IO.sized(new ByteArrayInputStream(sample),4,4));
        fails(IOException.class,()->IO.sized(new ByteArrayInputStream(sample),-2,3));
        fails(IOException.class,()->IO.sized(new ByteArrayInputStream(sample),Long.MAX_VALUE,4));
        Path file = root.resolve("immutable");
        IO.write(file,"intact");
        fails(IOException.class,()->IO.store(file,IO.hash("expected"),new ByteArrayInputStream(new byte[]{1}),10));
        is(IO.valid(file,IO.hash("intact")),"Invalid download replaced file");
        fails(IllegalArgumentException.class,()->new Options(new String[]{"scan","--target","1","--target","2"},root,root));
        fails(IllegalArgumentException.class,()->new Options(new String[]{"client","--","--gameDir",".","--quickPlaySingleplayer","test"},root,root));
        Path client = Files.createDirectory(root.resolve("client"));
        Options opts = new Options(new String[]{"--gameDir",client.toString(),"--layerportTarget","1.21.1"},root,root);
        Game clientGame = new Game(opts.version,root,true);
        Install.guardClient(opts,clientGame,"a");
        Files.createDirectories(client.resolve("saves/world"));
        Install.guardClient(opts,clientGame,"a");
        fails(IOException.class,()->Install.guardClient(opts,clientGame,"b"));
    }

    private static void commands26() {
        String mc="net/minecraft/",source=mc+"commands/CommandSourceStack";
        for (int level=0;level<=5;level++) {
            ClassNode type=new ClassNode();
            type.name="example/Permissions";
            MethodNode test=new MethodNode(ACC_STATIC|ACC_SYNTHETIC,"lambda$main$0","(L"+source+";)Z",null,null);
            test.instructions.add(new VarInsnNode(ALOAD,0));
            test.instructions.add(new InsnNode(ICONST_0+level));
            test.instructions.add(new MethodInsnNode(INVOKEVIRTUAL,source,"hasPermission","(I)Z",false));
            test.instructions.add(new InsnNode(IRETURN));
            MethodNode root=new MethodNode(ACC_PUBLIC|ACC_STATIC,"register","()V",null,null);
            Handle factory=new Handle(H_INVOKESTATIC,"java/lang/invoke/LambdaMetafactory","metafactory","()V",false);
            Handle implementation=new Handle(H_INVOKESTATIC,type.name,test.name,test.desc,false);
            root.instructions.add(new InvokeDynamicInsnNode("test","()Ljava/util/function/Predicate;",factory,
                    Type.getMethodType("(Ljava/lang/Object;)Z"),implementation,Type.getMethodType(test.desc)));
            root.instructions.add(new MethodInsnNode(INVOKEVIRTUAL,"com/mojang/brigadier/builder/LiteralArgumentBuilder",
                    "requires","(Ljava/util/function/Predicate;)Lcom/mojang/brigadier/builder/ArgumentBuilder;",false));
            type.methods.add(root);type.methods.add(test);
            boolean supported=1<=level && level<=4;
            equal(supported,CommandRules.predicates(type));
            equal(supported,CommandRules.adapt(test));
            if (supported) {
                equal(new String[]{"LEVEL_MODERATORS","LEVEL_GAMEMASTERS","LEVEL_ADMINS","LEVEL_OWNERS"}[level-1],
                        ((FieldInsnNode)root.instructions.getFirst()).name);
                equal("permissions",((MethodInsnNode)test.instructions.get(1)).name);
                equal(INVOKEINTERFACE,test.instructions.get(3).getOpcode());
            }
        }
        MethodNode dynamic=new MethodNode();
        dynamic.instructions.add(new VarInsnNode(ILOAD,1));
        dynamic.instructions.add(new MethodInsnNode(INVOKEVIRTUAL,source,"hasPermission","(I)Z",false));
        equal(false,CommandRules.adapt(dynamic));
        MethodNode max=new MethodNode();
        max.instructions.add(new MethodInsnNode(INVOKEVIRTUAL,mc+"server/level/ServerLevel","getMaxBuildHeight","()I",false));
        equal(true,CommandRules.adapt(max));
        equal("getMaxY",((MethodInsnNode)max.instructions.getFirst()).name);
        equal(ICONST_1,max.instructions.get(1).getOpcode());
        equal(IADD,max.instructions.get(2).getOpcode());
        MethodNode stored=new MethodNode();
        stored.instructions.add(new MethodInsnNode(INVOKESTATIC,"com/mojang/brigadier/arguments/IntegerArgumentType","integer",
                "()Lcom/mojang/brigadier/arguments/IntegerArgumentType;",false));
        stored.instructions.add(new VarInsnNode(ASTORE,1));
        equal(false,CommandRules.adapt(stored));
    }

    private static MethodNode injection(ClassNode c,String target,String params,String point,String at) {
        MethodNode m=new MethodNode(ACC_PRIVATE,"observe","("+params+CallbackShape.CALLBACK+")V",null,null);
        AnnotationNode inject=new AnnotationNode(CallbackShape.MIXIN+"injection/Inject;");
        AnnotationNode anchor=new AnnotationNode(CallbackShape.MIXIN+"injection/At;");
        anchor.visit("value",point);
        if (at!=null) anchor.visit("target",at);
        inject.visit("method",Arrays.asList(target));
        inject.visit("at",Arrays.asList(anchor));
        m.visibleAnnotations=Arrays.asList(inject);
        c.methods.add(m);
        return m;
    }

    private static void wires26() throws Exception {
        Map<String,String> none=Collections.emptyMap();
        String mc="net/minecraft/", level=mc+"world/level/", block=level+"block/";
        String state="L"+block+"state/BlockState;", world="L"+level+"Level;", pos="L"+mc+"core/BlockPos;";
        String args=world+pos+state, target="L"+WireRules.WIRE+";updatePowerStrength("+args+")V";
        ClassNode wire=new ClassNode();
        wire.name="sample/Power";
        MethodNode m=injection(wire,"method_0",args,"HEAD",null);
        m.visitVarInsn(ALOAD,4);
        m.visitInsn(POP);
        m.visitInsn(RETURN);
        equal(false,WireRules.callbacks(wire,none));
        equal(true,WireRules.callbacks(wire,Collections.singletonMap("method_0",target)));
        equal(6,((VarInsnNode)m.instructions.getFirst()).var);
        equal(7,m.maxLocals);
        equal(false,WireRules.callbacks(wire,none));
        ClassNode remove=new ClassNode();
        remove.name="sample/Removal";
        MethodNode gone=injection(remove,"onRemove",state+world+pos+state+"Z","INVOKE",target);
        gone.visitVarInsn(ILOAD,5);
        gone.visitInsn(POP);
        gone.visitVarInsn(ALOAD,6);
        gone.visitInsn(POP);
        gone.visitInsn(RETURN);
        equal(true,WireRules.callbacks(remove,none));
        equal(4,((VarInsnNode)gone.instructions.get(0)).var);
        equal(5,((VarInsnNode)gone.instructions.get(2)).var);
        CallbackShape migrated=CallbackShape.read(gone,WireRules.WIRE,none);
        is(migrated.selected.startsWith("affectNeighborsAfterRemoval(") &&
                migrated.invoke.endsWith("L"+level+"redstone/Orientation;Z)V"),"Incorrect removal injection");
        ClassNode lost=new ClassNode();
        lost.name="sample/Lost";
        MethodNode invalid=injection(lost,"onRemove",state+world+pos+state+"Z","INVOKE",target);
        invalid.visitVarInsn(ALOAD,4);
        invalid.visitInsn(POP);
        invalid.visitInsn(RETURN);
        fails(UnsupportedOperationException.class,()->WireRules.callbacks(lost,none));
        ClassNode escaped=new ClassNode();
        escaped.name="sample/Escaped";
        MethodNode bound=injection(escaped,"neighborChanged",state+world+pos+"L"+block+"Block;"+pos+"Z","HEAD",null);
        bound.visitLdcInsn(new Handle(H_INVOKESPECIAL,escaped.name,bound.name,bound.desc,false));
        bound.visitInsn(POP);
        bound.visitInsn(RETURN);
        fails(UnsupportedOperationException.class,()->WireRules.callbacks(escaped,none));
        RuntimeHost.requireClassicWires(false);
        fails(UnsupportedOperationException.class,()->RuntimeHost.requireClassicWires(true));
        String clientOwner="net/minecraft/client/Minecraft";
        MethodNode constructor=new MethodNode();
        constructor.instructions.add(new FieldInsnNode(PUTSTATIC,clientOwner,"instance","L"+clientOwner+";"));
        FieldInsnNode user=new FieldInsnNode(PUTFIELD,clientOwner,"user","Lnet/minecraft/client/User;");
        FieldInsnNode thread=new FieldInsnNode(PUTFIELD,clientOwner,"gameThread","Ljava/lang/Thread;");
        TypeInsnNode options=new TypeInsnNode(NEW,"net/minecraft/client/Options");
        constructor.instructions.add(thread);
        constructor.instructions.add(options);
        fails(IllegalStateException.class,()->Hooks.clientEntry(constructor,clientOwner));
        constructor.instructions.insertBefore(thread,user);
        constructor.instructions.add(new TypeInsnNode(NEW,"net/minecraft/client/Options"));
        fails(IllegalStateException.class,()->Hooks.clientEntry(constructor,clientOwner));
        constructor.instructions.remove(constructor.instructions.getLast());
        Hooks.clientEntry(constructor,clientOwner);
        equal("clientStarting",((MethodInsnNode)thread.getNext()).name);
        is(thread.getNext().getNext()==options,"Client phase before Options");
        constructor.instructions.remove(thread);
        fails(IllegalStateException.class,()->Hooks.clientEntry(constructor,clientOwner));
        WireRules rules=new WireRules();
        for (int bit=0;bit<=1;bit++) {
            MethodNode dirty=new MethodNode(ACC_PRIVATE,"save","()V",null,null);
            dirty.visitInsn(ICONST_0+bit);
            dirty.visitMethodInsn(INVOKEVIRTUAL,level+"chunk/ChunkAccess","setUnsaved","(Z)V",false);
            equal(bit==1,rules.calls(dirty));
            equal(bit==1?"markUnsaved":"setUnsaved",((MethodInsnNode)dirty.instructions.getLast()).name);
            equal(bit==1?1:2,dirty.instructions.size());
        }
        MethodNode clamp=new MethodNode(ACC_PRIVATE,"power","()I",null,null);
        clamp.visitInsn(ICONST_0);
        clamp.visitIntInsn(BIPUSH,15);
        clamp.visitMethodInsn(INVOKESTATIC,mc+"util/Mth","clamp","(III)I",false);
        equal(true,rules.calls(clamp));
        equal(I2L,clamp.instructions.get(0).getOpcode());
        equal("(JII)I",((MethodInsnNode)clamp.instructions.getLast()).desc);
        equal(false,rules.calls(clamp));
        MethodNode shape=new MethodNode(ACC_PRIVATE,"shape","()V",null,null);
        shape.maxLocals=8;
        shape.visitMethodInsn(INVOKEVIRTUAL,block+"state/BlockState","updateShape",
                "(L"+mc+"core/Direction;"+state+"L"+level+"LevelAccessor;"+pos+pos+")"+state,false);
        equal(true,rules.calls(shape));
        equal(13,shape.maxLocals);
        List<Integer> locals=new ArrayList<>();
        for (AbstractInsnNode n:shape.instructions) if (n instanceof VarInsnNode) locals.add(((VarInsnNode)n).var);
        equal(Arrays.asList(12,11,10,9,8,10,10,11,8,12,9,10),locals);
        equal(false,rules.classic);
        equal("21.0.166",Plan.fml("1.21",true));
        equal(null,Plan.fml("1.21",false));
    }

    private static void register26() throws Exception {
        String mc="net/minecraft/commands/", brig="com/mojang/brigadier/";
        String field="L"+brig+"CommandDispatcher;", args="L"+mc+"Commands$CommandSelection;";
        String call=field+"setConsumer(L"+brig+"ResultConsumer;)V";
        for (boolean shared:new boolean[]{false,true}) {
            ClassNode type=new ClassNode();
            type.name="sample/Registration";
            FieldNode dispatcher=new FieldNode(ACC_PRIVATE,"dispatcher",field,null,null);
            dispatcher.invisibleAnnotations=Collections.singletonList(new AnnotationNode(CallbackShape.MIXIN+"Shadow;"));
            type.fields.add(dispatcher);
            MethodNode method=injection(type,"<init>",args,"INVOKE",call);
            method.visitVarInsn(ALOAD,0);
            method.visitFieldInsn(GETFIELD,type.name,"dispatcher",field);
            method.visitMethodInsn(INVOKESTATIC,"sample/Commands","register","("+field+")V",false);
            method.visitInsn(RETURN);
            if (shared) {
                MethodNode read=new MethodNode(ACC_PRIVATE,"read","()"+field,null,null);
                read.visitVarInsn(ALOAD,0);
                read.visitFieldInsn(GETFIELD,type.name,"dispatcher",field);
                read.visitInsn(ARETURN);
                type.methods.add(read);
            }
            equal(!shared,Registration26.adapt(type,Collections.emptyMap()));
            equal(shared?1:0,type.fields.size());
            equal(!shared,(method.access&ACC_STATIC)!=0);
            if (!shared) {
                equal(3,method.instructions.size());
                equal("("+field+args+"L"+mc+"CommandBuildContext;"+CallbackShape.CALLBACK+")V",method.desc);
                equal(INVOKESTATIC,method.instructions.get(1).getOpcode());
            }
        }
        ClassNode type=new ClassNode();
        type.name="sample/Suggestions";
        String provider="L"+brig+"suggestion/SuggestionProvider;", builder=brig+"builder/RequiredArgumentBuilder";
        String desc="(L"+brig+"context/CommandContext;L"+brig+
                "suggestion/SuggestionsBuilder;)Ljava/util/concurrent/CompletableFuture;";
        MethodNode factory=new MethodNode(ACC_STATIC,"factory","()V",null,null);
        type.methods.add(factory);
        factory.visitInvokeDynamicInsn("getSuggestions","()"+provider,
                new Handle(H_INVOKESTATIC,"java/lang/invoke/LambdaMetafactory","metafactory","()V",false),
                Type.getMethodType(desc),new Handle(H_INVOKESTATIC,type.name,"complete",desc,false),Type.getMethodType(desc));
        factory.visitMethodInsn(INVOKEVIRTUAL,builder,"suggests","("+provider+")L"+builder+";",false);
        equal(true,Registration26.suggestions(type));
        equal(2,type.methods.size());
        equal("generate",((InvokeDynamicInsnNode)factory.instructions.get(0)).name);
        equal("serverOnly",((MethodInsnNode)factory.instructions.get(1)).name);
        equal("complete",((MethodInsnNode)type.methods.get(1).instructions.get(2)).name);
        equal(false,Registration26.suggestions(type));
    }

    private static void terrain26() throws Exception {
        Features26 features=new Features26();
        JsonObject scan=obj("type","environment_scan","direction_of_search","up","max_steps",32);
        JsonObject columns=obj("type","count_on_every_layer","count",30),filter=obj("type","biome");
        JsonObject ceiling=obj("feature",obj("type","dripstone_cluster","config",
                obj("radius",obj("type","biased_to_bottom","min_inclusive",1,"max_inclusive",2))),
                "placement",list(columns,scan,obj("type","in_square"),filter));
        JsonObject changed=features.convert(ceiling.deepCopy()).getAsJsonObject();
        equal(list(columns,scan,filter),changed.get("placement"));
        equal(1,features.retainedColumns);
        for (String type:Arrays.asList("other:dripstone_cluster","large_dripstone")) {
            JsonObject other=ceiling.deepCopy();
            other.getAsJsonObject("feature").addProperty("type",type);
            equal(ceiling.get("placement"),features.convert(other).getAsJsonObject().get("placement"));
        }
        scan=ceiling.getAsJsonArray("placement").get(1).getAsJsonObject();
        scan.addProperty("direction_of_search","down");
        equal(4,features.convert(ceiling).getAsJsonObject().getAsJsonArray("placement").size());
        equal(1,features.retainedColumns);
        JsonObject spawn=obj("type","minecraft:witch","minCount",2,"maxCount",4,"weight",3);
        Data26.world(spawn);
        JsonObject oldClock=obj("condition","minecraft:time_check","period",24000,"value",obj("min",0,"max",12000));
        JsonObject customClock=obj("condition","time_check","clock","example:moon");
        JsonObject repair=obj("type","damage_item","amount",-1);
        JsonObject speed=obj("type","minecraft:attribute","attribute","minecraft:generic.movement_speed",
                "operation","add_value","amount",0.2);
        JsonObject customEffect=obj("type","example:damage_item","amount",2);
        JsonObject customAttribute=obj("attribute","example:generic.value","operation","add_value","amount",4);
        JsonObject opaque=obj("type","minecraft:damage_item","amount",1);
        JsonObject effects=obj("minecraft:tick",list(obj("effect",obj("type","minecraft:all_of",
                "effects",list(repair,speed,customAttribute,customEffect)),
                "requirements",list(oldClock,customClock),"components",opaque)));
        Data2612.effects(effects,true);
        equal(obj("type","minecraft:change_item_damage","amount",-1),repair);
        equal("minecraft:movement_speed",speed.get("attribute").getAsString());
        equal("example:generic.value",customAttribute.get("attribute").getAsString());
        equal("example:damage_item",customEffect.get("type").getAsString());
        equal("minecraft:damage_item",opaque.get("type").getAsString());
        equal(obj("condition","minecraft:time_check","period",24000,"value",obj("min",0,"max",12000),
                "clock","minecraft:overworld"),oldClock);
        equal("example:moon",customClock.get("clock").getAsString());
        JsonObject unchanged=effects.deepCopy();
        Data2612.effects(effects,true);
        equal(unchanged,effects);
        String copySlot="data modify entity @s Offers.Recipes[0].sell merge from entity @s ";
        equal(copySlot+"equipment.mainhand\r\n",Data2612.function(copySlot+"HandItems[0]\r\n",null));
        equal(copySlot+"equipment.head.id",Data2612.function(copySlot+"ArmorItems[3].id",null));
        equal("# HandItems[0]",Data2612.function("# HandItems[0]",null));
        fails(IOException.class,()->Data2612.function(copySlot+"HandItems[3]",null));
        fails(IOException.class,()->Data2612.function("data modify entity @s ArmorItems set value []",null));
        fails(IOException.class,()->new Data121().queueComponentPatches("data/test/loot_table/example.json",
                Data26.encode(obj("functions",list(obj("function","minecraft:set_components","components",obj("x:y",1)))))));
        FeatureOrder order=new FeatureOrder();
        order.collect(list(list("minecraft:pumpkin","minecraft:sugar_cane")));
        JsonArray reversed=list(list("sugar_cane","minecraft:pumpkin","example:decoration"));
        equal(1,order.reconcile(reversed));
        equal(list(list("minecraft:pumpkin","sugar_cane","example:decoration")),reversed);
        equal(0,order.reconcile(reversed));
        equal(0,order.reconcile(list(list("sugar_cane","example:feature","pumpkin"))));
        equal(0,order.reconcile(list(list(),list("sugar_cane","pumpkin"))));
        JsonObject nestedRoll=obj("rolls",obj("min",1,"max",obj("min",9,"max",13)));
        Data26.modifiers(nestedRoll);
        equal("minecraft:uniform",nestedRoll.getAsJsonObject("rolls").getAsJsonObject("max").get("type").getAsString());
        JsonObject chest=obj("function","minecraft:set_loot_table","type","minecraft:shulker_box","name","a:b");
        Data26.modifiers(chest);
        equal(obj("type","minecraft:set_loot_table","loot_table_id","a:b"),chest);
        JsonObject recordTag=obj("type","minecraft:tag","name","minecraft:music_discs");
        Data26.modifiers(recordTag);
        is(Data26.legacyDiscs(recordTag),"1.16 music disc tag");
        equal("#layerport:music_discs_16",recordTag.get("items").getAsString());
        JsonObject oldAdvancement=obj("criteria",obj("x",obj("trigger","minecraft:location","conditions",
                obj("player",obj("location",obj("biomes","x:y"))))));
        Data26.advancement(oldAdvancement);
        JsonObject playerTest=oldAdvancement.getAsJsonObject("criteria").getAsJsonObject("x")
                .getAsJsonObject("conditions").getAsJsonObject("player");
        equal("minecraft:entity_properties",playerTest.get("type").getAsString());
        equal("x:y",playerTest.getAsJsonObject("predicate").getAsJsonObject("minecraft:location").get("biomes").getAsString());
        JsonObject cave=obj("type","minecraft:nether_cave","config",obj("yScale",.1,"probability",.00000005));
        Biome26.carver(cave);
        equal("minecraft:cave",cave.get("type").getAsString());
        equal(9,cave.getAsJsonObject("count").get("max_inclusive").getAsInt());
        equal(5.0,cave.get("start_vertical_radius_multiplier").getAsDouble());
        equal(.1,cave.get("room_vertical_radius_multiplier").getAsDouble());
        equal(.00000005,cave.get("probability").getAsDouble());
        equal(obj("type","minecraft:uniform","min_inclusive",2,"max_inclusive",4),spawn.get("count"));
        fails(IOException.class,()->Data26.uniform(5,2));
        fails(IOException.class,()->Data26.world(obj("minCount",1,"type","minecraft:pig")));
        JsonObject state=obj("Name","chain","Properties",obj("axis","z"));
        Data26.world(state);
        equal(obj("id","minecraft:iron_chain","properties",obj("axis","z")),state);
        JsonObject biome=obj("effects",obj("water_color",255,"sky_color",0),
                "spawners",obj("monster",list(spawn),"misc",list()),"spawn_costs",obj(),
                "carvers",obj("air",list("example:cave"),"liquid",list("example:pool")));
        Biome26.biome(biome,features);
        equal(1,features.generated.size());
        equal(2,biome.getAsJsonArray("carvers").size());
        equal("#0000ff",biome.getAsJsonObject("effects").get("water_color").getAsString());
        equal("#000000",biome.getAsJsonObject("attributes").get("minecraft:visual/sky_color").getAsString());
        for (String phase:Arrays.asList("air","liquid"))
            equal(obj("type","layerport:carved","liquid",phase.equals("liquid")),
                    features.convert(obj("type","minecraft:carving_mask","step",phase)));
        fails(IOException.class,()->features.convert(obj("type","minecraft:carving_mask","step","unknown")));
        JsonObject noise=obj("firstOctave",-7,"amplitudes",list(1,0,.7));
        Features26.noise(noise);
        equal(obj("base_octave",-7,"amplitude_modifiers",list(1,0,.7),"normalize","legacy","octave_count",3),noise);
        fails(IOException.class,()->Features26.noise(obj("firstOctave",-5,"amplitudes",list())));
        JsonObject graph=obj("type","minecraft:interpolated","argument",
                obj("type","mul","argument1",.5,"argument2",obj("type","minecraft:end_islands")));
        Noise26 transformer=new Noise26(obj("size_horizontal",1,"size_vertical",2));
        JsonObject sampled=transformer.graph(graph).getAsJsonObject();
        equal(8,sampled.getAsJsonObject("y").get("cell_size").getAsInt());
        equal(4,sampled.getAsJsonObject("z").get("cell_size").getAsInt());
        equal("minecraft:end/islands",sampled.getAsJsonObject("input").get("right").getAsString());
        JsonObject loot=obj("type","item","name","minecraft:arrow","functions",list(
                obj("function","set_count","count",obj("min",5,"max",20))));
        Data26.modifiers(loot);
        equal(obj("type","set_count","count",obj("type","minecraft:uniform","min",5,"max",20)),loot.get("modifier"));
        is(!loot.has("functions"),"Stale loot modifiers");
        fails(IOException.class,()->Data26.modifiers(obj("functions",list(),"modifier",obj())));
    }

    private static void downData() throws Exception {
        JsonObject one=obj("type","minecraft:pillager","count",1,"weight",5);
        JsonObject group=obj("type","minecraft:piglin","weight",6,"count",obj("type","minecraft:uniform",
                "min_inclusive",6,"max_inclusive",8));
        JsonObject data=obj("spawn_overrides",obj("monster",obj("spawns",list(one,group))));
        is(DownData.convert("data/test/worldgen/structure/outpost.json",data),"spawn conversion");
        equal(1,one.get("minCount").getAsInt());
        equal(1,one.get("maxCount").getAsInt());
        equal(6,group.get("minCount").getAsInt());
        equal(8,group.get("maxCount").getAsInt());
        fails(IOException.class,()->DownData.convert("data/test/worldgen/structure/outpost.json",data));
        JsonObject state=obj("id","minecraft:oak_log","properties",obj("axis","z"));
        DownData.convert("data/test/worldgen/processor_list/wall.json",obj("output_state",state));
        equal(obj("Name","minecraft:oak_log","Properties",obj("axis","z")),state);
        JsonObject loot=obj("name","minecraft:iron_chain","modifier",list(obj("type","minecraft:set_count","count",3),
                obj("type","minecraft:set_damage","damage",0)));
        DownData.convert("data/test/loot_table/chain.json",loot);
        equal("minecraft:chain",loot.get("name").getAsString());
        equal(list(obj("function","minecraft:set_count","count",3),obj("function","minecraft:set_damage","damage",0)),loot.get("functions"));
        fails(IOException.class,()->DownData.convert("data/test/loot_table/bad.json",obj("modifier",obj("type","mod:unknown"))));
        JsonObject horizontal=obj("type","minecraft:trapezoid","min",-7,"max",7,"plateau",0);
        JsonObject vertical=obj("type","minecraft:trapezoid","min",-3,"max",3,"plateau",0);
        JsonObject patch=obj("feature","minecraft:tall_grass","placement",list(obj("type","minecraft:count","count",10),
                obj("type","minecraft:count","count",96),obj("type","minecraft:offset","x",horizontal,"z",horizontal,"y",vertical),
                obj("type","minecraft:block_predicate_filter","predicate",obj("type","minecraft:matching_block_tag","tag","minecraft:air"))));
        JsonObject invalid=patch.deepCopy();
        invalid.getAsJsonArray("placement").get(2).getAsJsonObject().getAsJsonObject("x").addProperty("plateau",3);
        String path="data/test/worldgen/placed_feature/patch_tall_grass.json";
        fails(IOException.class,()->DownData.convert(path,invalid));
        JsonObject early=patch.deepCopy();
        DownData.convert(path,early,true);
        equal("minecraft:tall_grass",early.get("feature").getAsString());
        equal(4,early.getAsJsonArray("placement").size());
        equal(obj("type","minecraft:random_offset","xz_spread",horizontal,"y_spread",vertical),
                early.getAsJsonArray("placement").get(2));
        JsonObject chain=obj("name","minecraft:iron_chain","modifier",obj("type","minecraft:set_count","count",2));
        DownData.convert("data/test/loot_table/chain.json",chain,true);
        equal("minecraft:iron_chain",chain.get("name").getAsString());
        equal(list(obj("function","minecraft:set_count","count",2)),chain.get("functions"));
        fails(IOException.class,()->DownData.convert(path,invalid,true));
        DownData.convert(path,patch);
        equal(list(obj("type","minecraft:count","count",10)),patch.get("placement"));
        JsonObject config=patch.getAsJsonObject("feature").getAsJsonObject("config");
        equal(96,config.get("tries").getAsInt());
        equal(3,config.get("y_spread").getAsInt());
        equal(7,config.get("xz_spread").getAsInt());
        equal("minecraft:air",config.getAsJsonObject("feature").getAsJsonArray("placement").get(0)
                .getAsJsonObject().getAsJsonObject("predicate").get("tag").getAsString());
        Mod unverified=new Mod(root,"not a digest","untrusted.jar");
        unverified.named121=true;
        unverified.id="cristellib";
        unverified.kind=Mod.Kind.NEOFORGE;
        unverified.bytecode=69;
        unverified.classCount=96;
        unverified.source="26.4";
        unverified.mixins.addAll(Arrays.asList("a","b"));
        NeoBackport.select(unverified,null,"1.21.1");
        is(unverified.backport==null,"No downlevel route from version/name alone");
        unverified.named121=false;
        unverified.data=1203;
        NeoBackport.select(unverified,null,"26.1.2");
        is(unverified.backport==null,"No 101.1 downlevel route from file count alone");
    }

    private static void archives() throws Exception {
        org.objectweb.asm.ClassWriter writer=new org.objectweb.asm.ClassWriter(0);
        writer.visit(V1_8,ACC_PUBLIC,"trial/Plugin",null,"java/lang/Object",null);
        writer.visitAnnotation("Lexample/Service;",false).visitEnd();
        writer.visitField(ACC_PUBLIC,"flags","I",null,null).visitAnnotation("Lexample/Flag;",true).visitEnd();
        writer.visitMethod(ACC_PUBLIC|ACC_NATIVE,"start","(I)V",null,null)
                .visitAnnotation("Lexample/Start;",false).visitEnd();
        writer.visitEnd();
        Map<String,byte[]> files=new LinkedHashMap<>();
        files.put("trial/Plugin.class",writer.toByteArray());
        files.put("data/sample/b.txt",new byte[]{7});
        files.put("data/sample/a.txt",new byte[]{9});
        files.put("data/sample_b/sibling.txt",new byte[]{11});
        Path fixture=Files.write(root.resolve("archive-index.jar"),jar(null,files));
        Mod m=new Mod(fixture,IO.hash(fixture),"test");
        m.id="sample";m.version="1.2.3";m.displayName="Sample";m.classes.add("trial.Plugin");
        Archives.Group group=new Archives.Group(m);
        Loading.Info info=new Loading.Info("sample","1.2.3",null,group);
        group.mods.add(info);
        Archives.Scan scan=new Archives.Scan(group);
        equal(Collections.singletonList(group),scan.getIModInfoData());
        equal(3,scan.getAnnotations().size());
        List<String> entries=new ArrayList<>();
        for (Archives.Annotation a:scan.getAnnotations()) entries.add(a.clazz().getClassName()+"/"+
                a.annotationType().getClassName()+"/"+a.memberName()+"/"+a.targetType());
        equal(Arrays.asList("trial.Plugin/example.Service/trial.Plugin/TYPE","trial.Plugin/example.Flag/flags/FIELD",
                "trial.Plugin/example.Start/start(I)V/METHOD"),entries);
        equal(info,group.getMods().get(0));
        equal("Sample",((Archives.Descriptor)info).getDisplayName());
        equal("1.2.3",info.getVersion().toString());
        is(info.getVersion().compareTo(new org.apache.maven.artifact.versioning.DefaultArtifactVersion("1.2.10"))<0,
                "numeric version order");
        equal(group.getFile(),((Archives.Descriptor)info).getOwningFile().getFile());
        fails(UnsupportedOperationException.class,()->group.getMods().clear());
        fails(UnsupportedOperationException.class,()->scan.getAnnotations().clear());
        try (FileSystem fs=FileSystems.newFileSystem(fixture,(ClassLoader)null)) {
            Archives.Contents contents=new Archives.Root(fs.getPath("/"));
            List<String> visited=new ArrayList<>();
            contents.visitContent("data/sample",(key,resource)->{
                try { visited.add(key+"="+resource.readAllBytes()[0]); }
                catch (IOException e) { throw new UncheckedIOException(e); }
            });
            equal(Arrays.asList("data/sample/a.txt=9","data/sample/b.txt=7"),visited);
            equal(7,(int)contents.readFile("/data/sample/b.txt")[0]);
            is(!contents.containsFile("data/sample/empty"),"missing archive file");
            fails(NoSuchFileException.class,()->contents.openFile("data/sample/empty"));
            for (String bad:Arrays.asList("../secret","/data/../secret","D:/data","data\\unsafe","a/./b","a\0b"))
                fails(IllegalArgumentException.class,()->contents.resolve(bad));
        }
        Files.write(fixture,new byte[]{1},StandardOpenOption.APPEND);
        fails(IOException.class,()->new Archives.Scan(group));
    }

    private static JsonObject migration(String resource,String json) throws IOException {
        return JsonParser.parseString(IO.utf8(ForgeUpgrade.resource(resource,json.getBytes(StandardCharsets.UTF_8)))).getAsJsonObject();
    }

    private static ClassNode forgeClass(ClassNode c) throws Exception {
        org.objectweb.asm.ClassWriter w=new org.objectweb.asm.ClassWriter(org.objectweb.asm.ClassWriter.COMPUTE_MAXS);
        c.accept(w);
        byte[] converted=ForgeMethods.upgrade(w.toByteArray(),new org.objectweb.asm.commons.Remapper(ASM9){});
        ClassNode result=new ClassNode();
        new org.objectweb.asm.ClassReader(converted).accept(result,0);
        return result;
    }

    private static ClassNode heatSource(String key,String factory,boolean extra) {
        String property="net/minecraft/world/level/block/state/properties/EnumProperty";
        ClassNode node=new ClassNode();
        node.visit(V17,ACC_PUBLIC,"com/mrh0/createaddition/blocks/liquid_blaze_burner/LiquidBlazeBurnerBlock",
                null,"java/lang/Object",null);
        node.visitField(ACC_PUBLIC|ACC_STATIC|ACC_FINAL,"HEAT_LEVEL","L"+property+";",null,null).visitEnd();
        MethodNode m=new MethodNode(ACC_STATIC,"<clinit>","()V",null,null);
        m.visitLdcInsn(key);
        m.visitLdcInsn(Type.getObjectType("com/simibubi/create/content/processing/burner/BlazeBurnerBlock$HeatLevel"));
        m.visitMethodInsn(INVOKESTATIC,property,factory,
                "(Ljava/lang/String;Ljava/lang/Class;)L"+property+";",false);
        m.visitFieldInsn(PUTSTATIC,node.name,"HEAT_LEVEL","L"+property+";");
        if (extra) m.visitInsn(NOP);
        m.visitInsn(RETURN);
        node.methods.add(m);
        return node;
    }

    private static void creativeBuilders() throws Exception {
        String builders="com/tterrag/registrate/builders/";
        String index="com/mrh0/createaddition/index/";
        String result="L"+builders+"ItemBuilder;";
        MethodInsnNode item=new MethodInsnNode(INVOKEVIRTUAL,builders+"BlockBuilder","item","()"+result,false);
        is(ForgeMethods.generatedTabItem(index+"CABlocks",item),"Block item should be indexed once");
        is(!ForgeMethods.generatedTabItem(index+"OtherBlocks",item),"Foreign block builder changed");
        is(!ForgeMethods.generatedTabItem(index+"CAItems",item),"Wrong builder owner");
        item.desc="(Lcom/tterrag/registrate/util/nullness/NonNullBiFunction;)"+result;
        is(ForgeMethods.generatedTabItem(index+"CABlocks",item),"Custom block item not indexed");
        fails(IOException.class,()->ForgeMethods.generatedTabItem(
                "com/forsteri/createendertransmission/entry/TransmissionBlocks",item));
        item.desc="(Ljava/lang/String;)"+result;
        fails(IOException.class,()->ForgeMethods.generatedTabItem(index+"CABlocks",item));
        MethodInsnNode bucket=new MethodInsnNode(INVOKEVIRTUAL,builders+"FluidBuilder","bucket","()"+result,false);
        is(ForgeMethods.generatedTabItem(index+"CAFluids",bucket),"Fluid bucket not indexed");
        bucket.setOpcode(INVOKESTATIC);
        fails(IOException.class,()->ForgeMethods.generatedTabItem(index+"CAFluids",bucket));
        MethodInsnNode plain=new MethodInsnNode(INVOKEVIRTUAL,"com/simibubi/create/foundation/data/CreateRegistrate",
                "item","(Ljava/lang/String;Lcom/tterrag/registrate/util/nullness/NonNullFunction;)"+result,false);
        is(ForgeMethods.generatedTabItem(index+"CAItems",plain),"Ordinary item not indexed");
    }

    private static void heatProperty() throws Exception {
        creativeBuilders();
        ClassNode converted=forgeClass(heatSource("blaze","create",false));
        InsnList ops=converted.methods.get(0).instructions;
        equal(3,ops.size());
        equal(GETSTATIC,ops.get(0).getOpcode());
        equal(PUTSTATIC,ops.get(1).getOpcode());
        FieldInsnNode read=(FieldInsnNode)ops.get(0),write=(FieldInsnNode)ops.get(1);
        equal("com/simibubi/create/content/processing/burner/BlazeBurnerBlock",read.owner);
        equal("HEAT_LEVEL",read.name);
        equal(converted.name,write.owner);
        equal(read.desc,write.desc);
        fails(IOException.class,()->forgeClass(heatSource("other","create",false)));
        fails(IOException.class,()->forgeClass(heatSource("blaze","wrong",false)));
        fails(IOException.class,()->forgeClass(heatSource("blaze","create",true)));
    }

    /** A verifier-loaded fixture exercises both conditional arguments without a game JAR. */
    public static final class LocationFixture {
        public static LocationFixture parse(String name) { return new LocationFixture(name); }
        private final String value;
        public LocationFixture(String name) { value=name; }
        @Override public String toString() { return value; }
    }

    private static void conditionalLocation() throws Exception {
        String address=Type.getInternalName(LocationFixture.class);
        ClassNode node=new ClassNode();
        node.visit(V1_8,ACC_PUBLIC,"TestBranch",null,"java/lang/Object",null);
        String result="L"+address+";";
        MethodNode choose=new MethodNode(ACC_PUBLIC|ACC_STATIC,"choose","(Z)"+result,null,null);
        LabelNode init=new LabelNode(),otherwise=new LabelNode(),end=new LabelNode();
        InsnList list=choose.instructions;
        list.add(init);
        list.add(new TypeInsnNode(NEW,address));
        list.add(new InsnNode(DUP));
        list.add(new VarInsnNode(ILOAD,0));
        list.add(new JumpInsnNode(IFEQ,otherwise));
        list.add(new LdcInsnNode("on"));
        list.add(new JumpInsnNode(GOTO,end));
        list.add(otherwise);
        list.add(new FrameNode(F_NEW,1,new Object[]{INTEGER},2,new Object[]{init,init}));
        list.add(new LdcInsnNode("off"));
        list.add(end);
        list.add(new FrameNode(F_NEW,1,new Object[]{INTEGER},3,new Object[]{init,init,"java/lang/String"}));
        MethodInsnNode ctor=new MethodInsnNode(INVOKESPECIAL,address,"<init>","(Ljava/lang/String;)V",false);
        list.add(ctor);
        list.add(new InsnNode(ARETURN));
        node.methods.add(choose);
        ForgeMethods.resourceLocation(choose,ctor);
        org.objectweb.asm.ClassWriter writer=new org.objectweb.asm.ClassWriter(org.objectweb.asm.ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        byte[] bytes=writer.toByteArray();
        Class<?> fixture=new ClassLoader(Suite.class.getClassLoader()) {
            Class<?> verify() { return defineClass("TestBranch",bytes,0,bytes.length); }
        }.verify();
        java.lang.reflect.Method method=fixture.getMethod("choose",boolean.class);
        equal("on",method.invoke(null,true).toString());
        equal("off",method.invoke(null,false).toString());
        for (int kind=0;kind<4;kind++) {
            MethodNode broken=new MethodNode(ACC_STATIC,"bad","()V",null,null);
            LabelNode start=new LabelNode(),done=new LabelNode();
            broken.instructions.add(start);
            broken.instructions.add(new TypeInsnNode(NEW,address));
            broken.instructions.add(new InsnNode(DUP));
            broken.instructions.add(new JumpInsnNode(IFEQ,kind==0?start:done));
            broken.instructions.add(done);
            if (kind!=1) broken.instructions.add(new FrameNode(F_NEW,1,new Object[]{kind==2?start:INTEGER},2,
                    new Object[]{start,kind==3?TOP:start}));
            MethodInsnNode invalid=new MethodInsnNode(INVOKESPECIAL,address,"<init>","(Ljava/lang/String;)V",false);
            broken.instructions.add(invalid);
            fails(IOException.class,()->ForgeMethods.resourceLocation(broken,invalid));
        }
    }

    private static MethodNode vertexPattern(boolean texture) {
        MethodNode m=new MethodNode(ACC_STATIC,"chain","()V",null,null);
        String owner=ForgeVertices.CONSUMER;
        String ret="L"+owner+";";
        m.instructions.add(new MethodInsnNode(INVOKEINTERFACE,owner,"vertex","(Lorg/joml/Matrix4f;FFF)"+ret,true));
        m.instructions.add(new MethodInsnNode(INVOKEINTERFACE,owner,"color","(IIII)"+ret,true));
        if (texture) m.instructions.add(new MethodInsnNode(INVOKEINTERFACE,owner,"uv","(FF)"+ret,true));
        m.instructions.add(new MethodInsnNode(INVOKEINTERFACE,owner,"uv2","(I)"+ret,true));
        m.instructions.add(new LabelNode());
        m.instructions.add(new MethodInsnNode(INVOKEINTERFACE,owner,"endVertex","()V",true));
        return m;
    }

    private static void vertices() throws Exception {
        for (boolean uv:new boolean[]{false,true}) {
            MethodNode m=vertexPattern(uv);
            ForgeVertices.apply(m);
            List<String> calls=new ArrayList<>();
            for (AbstractInsnNode n:m.instructions) if (n instanceof MethodInsnNode)
                calls.add(((MethodInsnNode)n).name);
            equal(uv?Arrays.asList("addVertex","setColor","setUv","setLight"):
                    Arrays.asList("addVertex","setColor","setLight"),calls);
            equal(POP,m.instructions.getLast().getOpcode());
        }
        MethodNode incomplete=vertexPattern(true);
        incomplete.instructions.remove(incomplete.instructions.getLast());
        fails(IOException.class,()->ForgeVertices.apply(incomplete));
        MethodNode incorrect=vertexPattern(true);
        ((MethodInsnNode)incorrect.instructions.get(2)).desc="(II)L"+ForgeVertices.CONSUMER+";";
        fails(IOException.class,()->ForgeVertices.apply(incorrect));
        MethodNode missing=vertexPattern(false);
        missing.instructions.remove(missing.instructions.get(2));
        fails(IOException.class,()->ForgeVertices.apply(missing));
        MethodNode branched=vertexPattern(false);
        branched.instructions.insert(branched.instructions.get(1),new JumpInsnNode(GOTO,new LabelNode()));
        fails(IOException.class,()->ForgeVertices.apply(branched));
        MethodNode unrelated=vertexPattern(false);
        unrelated.instructions.insertBefore(unrelated.instructions.getLast(),new InsnNode(DUP));
        fails(IOException.class,()->ForgeVertices.apply(unrelated));
    }

    private static void namedPositions() throws Exception {
        String util="net/minecraft/nbt/NbtUtils", compound="net/minecraft/nbt/CompoundTag";
        String key="Ljava/lang/String;", tag="Lnet/minecraft/nbt/Tag;";
        String data="L"+compound+";", pos="Lnet/minecraft/core/BlockPos;";
        MethodNode m=new MethodNode(ACC_STATIC,"read","()V",null,null);
        MethodInsnNode getter=new MethodInsnNode(INVOKEVIRTUAL,compound,"getCompound","("+key+")"+data,false);
        MethodInsnNode read=new MethodInsnNode(INVOKESTATIC,util,"readBlockPos","("+data+")"+pos,false);
        m.instructions.add(getter);
        m.instructions.add(read);
        getter.name="getList";
        fails(IOException.class,()->ForgePositions.apply(m,read));
        getter.name="getCompound";
        ForgePositions.apply(m,read);
        equal(1,m.instructions.size());
        equal("org/layerport/v121/ForgeValues",read.owner);
        equal("("+data+key+")"+pos,read.desc);
        MethodInsnNode write=new MethodInsnNode(INVOKESTATIC,util,"writeBlockPos","("+pos+")"+data,false);
        m.instructions.add(write);
        fails(IOException.class,()->ForgePositions.apply(m,write));
        MethodInsnNode put=new MethodInsnNode(INVOKEVIRTUAL,compound,"put","("+key+tag+")"+tag,false);
        m.instructions.add(put);
        ForgePositions.apply(m,write);
        equal(util,write.owner);
        equal("("+pos+")"+tag,write.desc);
        equal(put,write.getNext());
    }

    private static void powerLoader() throws Exception {
        namedPositions();
        conditionalLocation();
        vertices();
        String old="net/minecraftforge/common/world/ForgeChunkManager";
        String current="org/layerport/v121/ForgeTickets";
        for (String suffix:Arrays.asList("","$LoadingValidationCallback","$TicketHelper"))
            equal(current+suffix,ForgeMethods.target(old+suffix));
        equal("net/neoforged/neoforge/server/command/EnumArgument",
                ForgeMethods.target("net/minecraftforge/server/command/EnumArgument"));
        String tick="net/neoforged/neoforge/event/tick/LevelTickEvent";
        String phase="net/minecraftforge/event/TickEvent$Phase";
        for (String which:Arrays.asList("START","END")) for (int op:new int[]{IF_ACMPEQ,IF_ACMPNE}) {
            MethodNode listener=new MethodNode(ACC_STATIC,"tick","(L"+tick+";)V",null,null);
            FieldInsnNode value=new FieldInsnNode(GETFIELD,tick,"phase","L"+phase+";");
            listener.instructions.add(value);
            listener.instructions.add(new FieldInsnNode(GETSTATIC,phase,which,"L"+phase+";"));
            JumpInsnNode jump=new JumpInsnNode(op,new LabelNode());
            listener.instructions.add(jump);
            ForgeTicks.field(listener,value);
            equal(2,listener.instructions.size());
            equal(INSTANCEOF,listener.instructions.getFirst().getOpcode());
            equal(tick+(which.equals("END")?"$Post":"$Pre"),((TypeInsnNode)listener.instructions.getFirst()).desc);
            equal(op==IF_ACMPEQ?IFNE:IFEQ,jump.getOpcode());
        }
        MethodNode broken=new MethodNode(ACC_STATIC,"invalid","(L"+tick+";)V",null,null);
        FieldInsnNode unpaired=new FieldInsnNode(GETFIELD,tick,"phase","L"+phase+";");
        broken.instructions.add(unpaired);
        fails(IOException.class,()->ForgeTicks.field(broken,unpaired));
        FieldInsnNode side=new FieldInsnNode(GETFIELD,tick,"side","Lnet/neoforged/fml/LogicalSide;");
        broken.instructions.add(side);
        ForgeTicks.field(broken,side);
        MethodInsnNode read=(MethodInsnNode)broken.instructions.getLast();
        equal(INVOKESTATIC,read.getOpcode());
        equal("org/layerport/v121/ForgeValues",read.owner);
        equal("(L"+tick+";)Lnet/neoforged/fml/LogicalSide;",read.desc);
        String provider="net/minecraft/core/HolderLookup$Provider";
        for (int access:new int[]{0,ACC_STATIC}) {
            MethodNode handler=new MethodNode(access,"onData","(Ljava/lang/String;I)V","(Ljava/lang/String;I)V",null);
            int slot=access==0?2:1;
            VarInsnNode load=new VarInsnNode(ILOAD,slot);
            IincInsnNode inc=new IincInsnNode(slot,1);
            Object[] locals=access==0?new Object[]{"Self","java/lang/String",INTEGER}:new Object[]{"java/lang/String",INTEGER};
            FrameNode frame=new FrameNode(F_NEW,locals.length,locals,0,null);
            handler.instructions.add(frame);
            handler.instructions.add(load);
            handler.instructions.add(inc);
            handler.maxLocals=locals.length;
            ForgeMethods.insertProvider(handler);
            equal("(Ljava/lang/String;L"+provider+";I)V",handler.desc);
            equal(handler.desc,handler.signature);
            equal(slot+1,inc.var);
            equal(slot+1,load.var);
            equal(provider,frame.local.get(slot));
            equal(INTEGER,frame.local.get(slot+1));
            equal(locals.length+1,handler.maxLocals);
        }
        MethodNode invalid=new MethodNode(0,"read","(JZ)V",null,null);
        fails(IOException.class,()->ForgeMethods.insertProvider(invalid));
        ClassNode unknown=new ClassNode();
        unknown.name=PowerUpgrade.ROOT+"mixin/TrainMixin";
        fails(IOException.class,()->PowerUpgrade.apply(unknown));
        unknown.name=PowerUpgrade.ROOT+"CPLRecipes";
        fails(IOException.class,()->PowerUpgrade.apply(unknown));
        unknown.name=PowerUpgrade.ROOT+"CreatePowerLoader";
        fails(IOException.class,()->PowerUpgrade.apply(unknown));
    }

    private static void forge20() throws Exception {
        powerLoader();
        heatProperty();
        String old="net/minecraftforge/",neo="net/neoforged/neoforge/";
        equal(neo+"common/ModConfigSpec$BooleanValue",ForgeMethods.target(old+"common/ForgeConfigSpec$BooleanValue"));
        equal(neo+"common/extensions/IBlockEntityExtension",ForgeMethods.target(old+"common/extensions/IForgeBlockEntity"));
        equal(neo+"event/level/LevelEvent$Load",ForgeMethods.target(old+"event/level/LevelEvent$Load"));
        equal("mezz/jei/api/neoforge/NeoForgeTypes",ForgeMethods.target("mezz/jei/api/forge/ForgeTypes"));
        equal(old+"unreviewed/NewOwner",ForgeMethods.target(old+"unreviewed/NewOwner"));
        equal("data/foo/tags/item/file.json",ForgeUpgrade.target("data/foo/tags/items/file.json"));
        equal("data/mod/recipe/a.json",ForgeUpgrade.target("data/mod/recipes/a.json"));
        equal("data/x/loot_table/blocks/mill.json",ForgeUpgrade.target("data/x/loot_tables/blocks/mill.json"));
        equal("assets/foo/recipes/c.png",ForgeUpgrade.target("assets/foo/recipes/c.png"));
        String recipe="data/demo/recipes/extruding/block.json", prefix="{\"type\":\"create_mechanical_extruder:extruding\"";
        equal("demo:extruding/block",migration(recipe,prefix+"}").get("layerport_recipe_id").getAsString());
        fails(IOException.class,()->migration(recipe,prefix+",\"layerport_recipe_id\":\"demo:wrong\"}"));
        fails(IOException.class,()->migration(recipe,"{\"type\":\"demo:unknown\"}"));
        String craft="{\"type\":\"create:mechanical_crafting\",\"result\":{\"item\":\"mod:machine\"},"+
                "\"acceptMirrored\":true,\"key\":{\"G\":{\"tag\":\"forge:glass\"}}";
        JsonObject moved=migration(recipe,craft+"}");
        equal("mod:machine",moved.getAsJsonObject("result").get("id").getAsString());
        equal("c:glass_blocks",moved.getAsJsonObject("key").getAsJsonObject("G").get("tag").getAsString());
        is(moved.get("accept_mirrored").getAsBoolean() && !moved.has("acceptMirrored"),"Lossy mirror flag");
        String noMirror=craft.replace("\"acceptMirrored\":true,","")+"}";
        is(migration(recipe,noMirror).get("accept_mirrored").getAsBoolean(),"Legacy default mirror");
        is(!migration(recipe,craft.replace("true","false")+"}").get("accept_mirrored").getAsBoolean(),"Explicit false");
        fails(IOException.class,()->migration(recipe,craft+",\"accept_mirrored\":false}"));
        fails(IOException.class,()->migration(recipe,craft.replace("true","1")+"}"));
        JsonObject electrical=JsonParser.parseString(IO.utf8(ForgeUpgrade.resource(recipe,
                noMirror.getBytes(StandardCharsets.UTF_8),true))).getAsJsonObject();
        is(electrical.get("accept_mirrored").getAsBoolean(),"Electrical recipe mirror");
        String plants="{\"values\":[\"minecraft:grass\",\"minecraft:tall_grass\",\"#forge:grass\"]}";
        JsonArray grass=JsonParser.parseString(IO.utf8(ForgeUpgrade.resource(
                "data/demo/tags/items/plants.json",plants.getBytes(StandardCharsets.UTF_8),true)))
                .getAsJsonObject().getAsJsonArray("values");
        equal("minecraft:short_grass",grass.get(0).getAsString());
        equal("minecraft:tall_grass",grass.get(1).getAsString());
        equal("#c:grass",grass.get(2).getAsString());
        String loader="data/createendertransmission/recipes/chunk_loader.json";
        String conditional=craft+",\"conditions\":[{\"type\":\"createendertransmission:allow_chunk_loader\"}]}";
        is(migration(loader,conditional).has("neoforge:conditions"),"Missing recipe condition");
        fails(IOException.class,()->migration(recipe,conditional));
        fails(IOException.class,()->migration(loader,conditional.replace("allow_chunk_loader","other")));
        fails(IOException.class,()->migration(recipe,craft.replace("\"item\":\"mod","\"id\":\"mod")+"}"));
        fails(IOException.class,()->migration("pack.mcmeta","{\"pack\":{\"pack_format\":14}}"));
        equal(48,migration("pack.mcmeta","{\"pack\":{\"pack_format\":15}}").getAsJsonObject("pack")
                .getAsJsonObject("supported_formats").get("max_inclusive").getAsInt());

        String entry="com.forsteri.createendertransmission.CreateEnderTransmission";
        Mod bad=new Mod(null,IO.hash("Different implementation"),"sample.jar");
        bad.kind=Mod.Kind.FORGE; bad.named121=true; bad.id="createendertransmission"; bad.source="1.20.1";
        bad.classes.add(entry); ForgeUpgrade.select(bad);
        equal(null,bad.forgeAdapter);
        String mod="com/forsteri/createendertransmission/";
        ClassNode c=new ClassNode();
        c.visit(V17,ACC_PUBLIC,"example/RemoteBlock",null,"java/lang/Object",null);
        String args="Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/Level;"+
                "Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/entity/player/Player;";
        String oldUse="("+args+"Lnet/minecraft/world/InteractionHand;Lnet/minecraft/world/phys/BlockHitResult;)"+
                "Lnet/minecraft/world/InteractionResult;";
        MethodNode use=new MethodNode(ACC_PUBLIC,"use",oldUse,null,null);
        use.instructions.add(new InsnNode(ACONST_NULL));use.instructions.add(new InsnNode(ARETURN));
        c.methods.add(use);
        ClassNode remote=forgeClass(c);
        equal(3,remote.methods.size());
        for (String name:Arrays.asList("useItemOn","useWithoutItem")) {
            MethodNode split=remote.methods.stream().filter(m->name.equals(m.name)).findFirst().get();
            int calls=0;
            for (AbstractInsnNode n:split.instructions.toArray()) if (n instanceof MethodInsnNode) {
                MethodInsnNode call=(MethodInsnNode)n;
                if (call.name.equals("use") && call.desc.equals(oldUse)) calls++;
            }
            equal(1,calls);
        }
        use.desc="("+args+")V";
        fails(IOException.class,()->forgeClass(c));
        ClassNode packet=new ClassNode();
        packet.visit(V17,ACC_PUBLIC,mod+"transmitUtil/ConfigureTransmitterPacket",null,"java/lang/Object",null);
        fails(IOException.class,()->forgeClass(packet));
        packet.superName="com/simibubi/create/foundation/networking/BlockEntityConfigurationPacket";
        ClassNode output=forgeClass(packet);
        equal(3,output.methods.size());
        equal(1L,output.methods.stream().filter(m->m.name.equals("type") &&
                m.desc.endsWith("/CustomPacketPayload$Type;") && (m.access&ACC_ABSTRACT)==0).count());
        ClassNode ticket=new ClassNode();
        ticket.visit(V17,ACC_PUBLIC,mod+"blocks/chunkLoader/LoaderBlockEntity",null,"java/lang/Object",null);
        MethodNode tick=new MethodNode(ACC_PUBLIC,"tick","()V",null,null);
        tick.instructions.add(new InsnNode(ACONST_NULL));
        for (int i=0;i<3;i++) tick.instructions.add(new InsnNode(ICONST_0));
        tick.instructions.add(new MethodInsnNode(INVOKEVIRTUAL,"net/minecraft/server/level/ServerLevel","setChunkForced","(IIZ)Z",false));
        tick.instructions.add(new InsnNode(POP)); tick.instructions.add(new InsnNode(RETURN));
        ticket.methods.add(tick);
        ClassNode block=forgeClass(ticket);
        is(Arrays.stream(block.methods.get(0).instructions.toArray()).anyMatch(n->n instanceof MethodInsnNode &&
                ((MethodInsnNode)n).owner.endsWith("/ForgeChunks") && ((MethodInsnNode)n).desc.endsWith("BlockPos;)Z")),
                "Chunk ticket missing owner");
        tick.name="other";
        fails(IOException.class,()->forgeClass(ticket));
    }

    public static void main(String[] args) throws Exception {
        root = Files.createTempDirectory(Paths.get(".build").toAbsolutePath(),"suite-");
        try {
            game = new Game("1.21.1",root,false);
            versions();
            plan();
            discovery();
            embeddedLibraries();
            entityValues();
            mending();
            graphics();
            pistonRules();
            mixinAudit();
            resources();
            commands26();
            wires26();
            register26();
            terrain26();
            downData();
            forge20();
            archives();
            events();
            guards();
            System.out.println("Pure JVM regression suite passed " + assertions + " checks");
        } finally {
            try (java.util.stream.Stream<Path> files = Files.walk(root)) {
                for (Path child : (Iterable<Path>)files.sorted(Comparator.reverseOrder())::iterator)
                    Files.delete(child);
            }
        }
    }
}
