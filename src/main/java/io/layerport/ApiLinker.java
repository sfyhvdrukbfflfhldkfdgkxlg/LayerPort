package io.layerport;

import java.io.*;
import java.util.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.*;
import org.objectweb.asm.tree.*;

/** Rebind only implemented contracts. Unsupported loader calls are reported with the original owner and descriptor. */
final class ApiLinker extends Remapper implements Opcodes {
    private static final String B = "io/layerport/Bridge";
    private static final String L = "io/layerport/Legacy";
    private static final String R = "io/layerport/Registers";
    private static final Map<String,String> TYPES = new HashMap<>();
    private static final Map<String,String> OLD = new HashMap<>();
    private static final Map<String,String> FILES = new HashMap<>();
    static {
        String neo="net/neoforged/",spi=neo+"neoforgespi/",language=spi+"language/";
        String archive="io/layerport/Archives",modern=EngineAdapters.ARCHIVES.replace('.','/');
        FILES.put(neo+"fml/loading/FMLLoader",archive);
        FILES.put(neo+"fml/ModLoadingContext",B+"$Container");
        FILES.put(neo+"fml/IExtensionPoint",B+"$Extension");
        FILES.put(neo+"fml/event/lifecycle/FMLLoadCompleteEvent",B+"$Complete");
        FILES.put(neo+"neoforge/client/gui/IConfigScreenFactory",B+"$ScreenFactory");
        FILES.put(neo+"fml/loading/FMLEnvironment",archive);
        FILES.put(neo+"api/distmarker/Dist",archive+"$Side");
        FILES.put(language+"IModInfo",archive+"$Descriptor");
        FILES.put(language+"IModFileInfo",archive+"$FileInfo");
        FILES.put(spi+"locating/IModFile",archive+"$FileHandle");
        FILES.put(neo+"fml/loading/moddiscovery/ModFileInfo",archive+"$Group");
        FILES.put(neo+"fml/loading/moddiscovery/ModFile",archive+"$Archive");
        FILES.put(language+"ModFileScanData",archive+"$Scan");
        FILES.put(language+"ModFileScanData$AnnotationData",archive+"$Annotation");
        FILES.put(neo+"fml/jarcontents/JarContents",archive+"$Contents");
        FILES.put(neo+"fml/jarcontents/JarResourceVisitor",archive+"$Visitor");
        FILES.put(neo+"fml/jarcontents/JarResource",archive+"$Resource");
        FILES.put(neo+"neoforge/resource/JarContentsPackResources",modern+"$Pack");
        FILES.put(neo+"neoforge/event/AddPackFindersEvent",modern+"$Event");
        TYPES.put("net/fabricmc/api/ModInitializer", B + "$Common");
        String api = "net/fabricmc/loader/api/", view = "io/layerport/LoaderView";
        TYPES.put(api + "FabricLoader", view);
        TYPES.put(api + "ModContainer", view + "$Container");
        TYPES.put(api + "Version", view + "$Version");
        TYPES.put(api + "SemanticVersion", view + "$Version");
        TYPES.put(api + "VersionParsingException", view + "$VersionError");
        TYPES.put(api + "MappingResolver", view + "$Resolver");
        TYPES.put(api + "metadata/ModMetadata", view + "$Metadata");
        TYPES.put(api + "metadata/ModDependency", view + "$Dependency");
        TYPES.put(api + "metadata/ModDependency$Kind", view + "$Dependency$Kind");
        TYPES.put(api + "metadata/version/VersionPredicate", view + "$Test");
        TYPES.put(api + "metadata/CustomValue", view + "$Value");
        TYPES.put(api + "metadata/CustomValue$CvObject", view + "$ValueObject");
        TYPES.put(api + "metadata/CustomValue$CvArray", view + "$ValueArray");
        TYPES.put(api + "entrypoint/EntrypointContainer", view + "$Entry");
        TYPES.put("net/fabricmc/loader/impl/util/version/VersionPredicateParser", view + "$PredicateParser");
        TYPES.put(api + "metadata/CustomValue$CvType", view + "$ValueType");
        TYPES.put("net/fabricmc/api/EnvType", view + "$Env");
        TYPES.put("net/fabricmc/api/DedicatedServerModInitializer", B + "$Dedicated");
        TYPES.put("net/fabricmc/api/ClientModInitializer", B + "$Client");
        TYPES.put("net/fabricmc/loader/api/entrypoint/PreLaunchEntrypoint", B + "$PreLaunch");
        TYPES.put("net/minecraftforge/eventbus/api/IEventBus", B + "$Events");
        TYPES.put("net/neoforged/bus/api/IEventBus", B + "$Events");
        for (String root : Arrays.asList("net/minecraftforge/eventbus/api/", "net/neoforged/bus/api/")) {
            TYPES.put(root + "Event", B + "$Event");
            TYPES.put(root + "EventPriority", B + "$Priority");
        }
        TYPES.put("net/neoforged/bus/api/ICancellableEvent", B + "$Cancellable");
        for (String root : Arrays.asList("net/minecraftforge/", "net/neoforged/neoforge/")) {
            TYPES.put(root + "event/entity/player/PlayerXpEvent$PickupXp", B + "$Pickup");
            TYPES.put(root + "event/BuildCreativeModeTabContentsEvent", R + "$Tab");
            String pkg = root + "registries/";
            TYPES.put(pkg + "DeferredRegister", R + "$Deferred");
            TYPES.put(pkg + "DeferredRegister$Blocks", R + "$Deferred");
            TYPES.put(pkg + "DeferredRegister$Items", R + "$Deferred");
            for (String holder : Arrays.asList("RegistryObject","DeferredHolder","DeferredBlock","DeferredItem"))
                TYPES.put(pkg + holder, R + "$Holder");
            TYPES.put(pkg + "RegisterEvent", R + "$Registration");
        }
        TYPES.put("net/minecraftforge/registries/ForgeRegistries", R);
        TYPES.put("net/minecraftforge/registries/IForgeRegistry", R + "$Key");
        TYPES.put("net/minecraftforge/common/MinecraftForge", B);
        TYPES.put("net/neoforged/neoforge/common/NeoForge", B);
        TYPES.put("net/minecraftforge/event/RegisterCommandsEvent", B + "$RegisterCommands");
        TYPES.put("net/neoforged/neoforge/event/RegisterCommandsEvent", B + "$RegisterCommands");
        for (String root : Arrays.asList("net/minecraftforge/","net/neoforged/")) {
            String loading = "io/layerport/Loading";
            TYPES.put(root + "fml/loading/FMLPaths", loading + "$Paths");
            TYPES.put(root + "fml/loading/FMLLoader", loading);
            TYPES.put(root + "fml/loading/LoadingModList", loading);
            TYPES.put(root + "fml/loading/moddiscovery/ModInfo", loading + "$Info");
            TYPES.put(root + "fml/ModList", loading);
            TYPES.put(root + "fml/ModContainer", B + "$Container");
            TYPES.put(root + "fml/javafmlmod/FMLJavaModLoadingContext", B + "$Container");
            TYPES.put(root + "fml/event/lifecycle/FMLCommonSetupEvent", B + "$Setup");
            TYPES.put(root + "fml/event/lifecycle/InterModEnqueueEvent", B + "$Enqueue");
            TYPES.put(root + "fml/event/lifecycle/InterModProcessEvent", B + "$Process");
            TYPES.put(root + "fml/InterModComms", B + "$Messages");
            TYPES.put(root + "fml/InterModComms$IMCMessage", B + "$Message");
            TYPES.put(root + "fml/event/lifecycle/FMLClientSetupEvent", B + "$ClientSetup");
            TYPES.put(root + "fml/event/lifecycle/FMLDedicatedServerSetupEvent", B + "$ServerSetup");
        }
        for (String root : Arrays.asList("cpw/mods/fml/","net/minecraftforge/fml/")) {
            OLD.put(root + "common/registry/GameRegistry", L);
            for (String stage : Arrays.asList("PreInitialization","Initialization","PostInitialization","LoadComplete"))
                OLD.put(root + "common/event/FML" + stage + "Event", L + "$Stage");
        }
        OLD.put("net/minecraft/item/Item", L + "$Key");
        OLD.put("net/minecraft/block/Block", L + "$Key");
        OLD.put("net/minecraft/item/ItemStack", L + "$Stack");
        OLD.put("net/minecraft/item/crafting/IRecipe", L + "$Recipe");
    }

    final RuntimeHost runtime;
    final Mod mod;
    final Set<String> missing = new TreeSet<>();
    private final boolean legacy;
    private final boolean archives;
    private InjectionNames injections;
    private LinkAudit apiAudit;
    private Symbols symbols;

    ApiLinker(RuntimeHost runtime, Mod mod) {
        super(ASM9);
        this.runtime = runtime;
        this.mod = mod;
        legacy = mod.kind == Mod.Kind.LEGACY;
        archives=runtime!=null && runtime.game!=null && mod.kind==Mod.Kind.NEOFORGE &&
                "26.4".equals(mod.source) && "26.4".equals(runtime.game.version);
    }

    @Override public String map(String name) {
        if (archives && FILES.containsKey(name)) return FILES.get(name);
        if (legacy && OLD.containsKey(name)) return OLD.get(name);
        if ((runtime.game.api!=null || runtime.game.version.equals("26.4"))
                && name.equals("net/minecraftforge/event/server/ServerStartingEvent"))
            return B+"$ServerStarting";
        return TYPES.getOrDefault(name, name);
    }

    @Override public String mapMethodName(String owner, String name, String desc) {
        if (legacy && owner.equals("net/minecraft/item/crafting/IRecipe") && name.equals("func_77571_b"))
            return "getRecipeOutput";
        return injections == null ? name : injections.method(owner, name, desc);
    }

    @Override public String mapFieldName(String owner, String name, String desc) {
        return injections == null ? name : injections.field(owner, name);
    }

    static boolean foreign(String owner) {
        return owner.startsWith("net/minecraftforge/") || owner.startsWith("net/neoforged/") ||
               owner.startsWith("net/fabricmc/") || owner.startsWith("cpw/mods/");
    }

    private boolean supplied(String owner) {
        return runtime.classes.containsKey(owner.replace('/', '.')) || !map(owner).equals(owner);
    }

    private void inspect(String owner, String symbol) {
        if (foreign(owner) && !supplied(owner)) missing.add(owner + "." + symbol);
    }

    // Platform classes live on the verified API classpath, outside the user's
    // mod graph. A name match alone is insufficient for a relocated operation.
    private void inspect(String owner, String symbol, boolean isStatic) {
        if (apiAudit!=null && owner.startsWith("net/neoforged/") &&
                runtime.game.api.declares(owner) && map(owner).equals(owner)) {
            if (!apiAudit.publicMember(owner,symbol,isStatic)) missing.add(owner+"."+symbol);
            return;
        }
        inspect(owner,symbol);
    }

    private void rewrite(ClassNode node, MethodNode method) {
        for (AnnotationNode ann : FmlMetadata.both(method.visibleAnnotations, method.invisibleAnnotations)) {
            if (ann.desc.endsWith("/SubscribeEvent;")) {
                String[] priority = (String[])FmlMetadata.value(ann, "priority");
                boolean receive = Boolean.TRUE.equals(FmlMetadata.value(ann, "receiveCanceled"));
                Bridge.Subscription s = new Bridge.Subscription(priority == null ? Bridge.Priority.NORMAL :
                    Bridge.Priority.valueOf(priority[1]), receive);
                String desc = mapMethodDesc(method.desc);
                if (symbols != null) desc = symbols.mapMethodDesc(desc);
                runtime.subscribers.computeIfAbsent(node.name.replace('/', '.'), k -> new LinkedHashMap<>())
                    .put(method.name + desc, s);
            }
        }
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (archives && insn instanceof InvokeDynamicInsnNode) {
                InvokeDynamicInsnNode lambda=(InvokeDynamicInsnNode)insn;
                String screen="Lnet/minecraft/client/gui/screens/Screen;";
                String sam="(Lnet/neoforged/fml/ModContainer;"+screen+")"+screen;
                if (lambda.name.equals("createScreen") && lambda.bsm.getOwner().equals("java/lang/invoke/LambdaMetafactory") &&
                        lambda.bsm.getName().equals("metafactory") && lambda.bsmArgs.length==3 &&
                        lambda.desc.endsWith(")Lnet/neoforged/neoforge/client/gui/IConfigScreenFactory;") &&
                        Type.getMethodType(sam).equals(lambda.bsmArgs[0]) && lambda.bsmArgs[0].equals(lambda.bsmArgs[2])) {
                    // Specialization stays typed. Only erase the generic SAM.
                    lambda.bsmArgs[0]=Type.getMethodType("(L"+B+"$Container;Ljava/lang/Object;)Ljava/lang/Object;");
                }
            } else if (insn instanceof FieldInsnNode) {
                FieldInsnNode f = (FieldInsnNode)insn;
                if (runtime.registry.current && f.owner.equals("net/minecraft/world/level/block/SoundType") &&
                        f.getOpcode() == GETSTATIC && symbols != null && !symbols.same) {
                    f.name = symbols.mapFieldName(f.owner, f.name, f.desc);
                    f.owner = "net/minecraft/world/level/block/sounds/BlockSoundSets";
                }
                if (legacy && f.getOpcode() == GETSTATIC &&
                        (f.owner.equals("net/minecraft/init/Items") || f.owner.equals("net/minecraft/init/Blocks"))) {
                    if (!Legacy.FIELDS.containsKey(f.name)) missing.add(f.owner + "." + f.name);
                    method.instructions.insertBefore(insn, new LdcInsnNode(f.name));
                    method.instructions.set(insn, new MethodInsnNode(INVOKESTATIC, L, "resolve",
                        "(Ljava/lang/String;)L" + L + "$Key;", false));
                } else inspect(f.owner, f.name + ":" + f.desc,f.getOpcode()==GETSTATIC || f.getOpcode()==PUTSTATIC);
            } else if (insn instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode)insn;
                inspect(call.owner, call.name + call.desc,call.getOpcode()==INVOKESTATIC);
                String rebound = map(call.owner);
                if (rebound.equals(B+"$ScreenFactory") && call.name.equals("createScreen") &&
                        call.desc.equals("(Lnet/neoforged/fml/ModContainer;Lnet/minecraft/client/gui/screens/Screen;)Lnet/minecraft/client/gui/screens/Screen;")) {
                    call.desc="(L"+B+"$Container;Ljava/lang/Object;)Ljava/lang/Object;";
                    method.instructions.insert(call,new TypeInsnNode(CHECKCAST,"net/minecraft/client/gui/screens/Screen"));
                } else if (rebound.equals(B+"$ServerStarting") && call.name.equals("getServer"))
                    objectResult(method,call);
                else if (rebound.equals(R + "$Tab")) {
                    runtime.registry.hasTabListeners = true;
                    if (call.name.equals("getTabKey") || call.name.equals("getTab")) objectResult(method,call);
                    else if ((call.name.equals("accept") || call.name.equals("m_246342_") || call.name.equals("m_246326_")) &&
                            Type.getArgumentCount(call.desc) == 1 && !call.desc.equals("(Ljava/util/function/Supplier;)V")) {
                        call.name = "accept";
                        call.desc = "(Ljava/lang/Object;)V";
                    }
                } else if (rebound.equals(R + "$Holder") && call.name.equals("getId")) {
                    objectResult(method,call);
                } else if (rebound.equals(R + "$Registration") && call.name.equals("getRegistryKey")) {
                    objectResult(method,call);
                } else if (rebound.equals(R + "$Deferred")) {
                    if (call.name.equals("create") && call.desc.startsWith("(Lnet/minecraft/resources/ResourceKey;"))
                        call.desc = "(Ljava/lang/Object;Ljava/lang/String;)L" + R + "$Deferred;";
                    else if ((call.name.equals("registerSimpleBlock") || call.name.equals("registerSimpleItem"))
                            && Type.getArgumentCount(call.desc) == 2)
                        call.desc = "(Ljava/lang/String;Ljava/lang/Object;)L" + R + "$Holder;";
                } else if (call.owner.equals("net/minecraft/world/item/ItemStack") &&
                        call.name.equals("getXpRepairRatio") && call.desc.equals("()F") && mod.isFml()) {
                    call.setOpcode(INVOKESTATIC);
                    call.owner = R;
                    call.itf = false;
                    call.name = mod.kind == Mod.Kind.FORGE ? "xpRepairForge" : "xpRepairNeo";
                    call.desc = "(Ljava/lang/Object;)F";
                } else if (rebound.equals(B + "$Pickup") && call.name.equals("<init>") && Type.getArgumentTypes(call.desc).length == 2) {
                    call.desc = "(Ljava/lang/Object;Ljava/lang/Object;)V";
                } else if (rebound.equals(B + "$Events") && call.name.equals("post") &&
                        mapMethodDesc(call.desc).equals("(L" + B + "$Event;)L" + B + "$Event;")) {
                    call.name = "postNeo";
                } else if ((rebound.equals(B + "$RegisterCommands") && call.name.equals("getDispatcher")) ||
                        (rebound.equals(B + "$Pickup") && (call.name.equals("getOrb") || call.name.equals("getEntity")))) {
                    objectResult(method,call);
                } else if (rebound.equals(B + "$Events") && call.name.equals("addListener")
                        && call.desc.endsWith("Ljava/util/function/Consumer;)V") && !call.desc.contains("Ljava/lang/Class;")) {
                    AbstractInsnNode prev = call.getPrevious();
                    while (prev != null && prev.getOpcode() < 0) prev = prev.getPrevious();
                    if (!(prev instanceof InvokeDynamicInsnNode)) { missing.add("无法推断事件类型 " + node.name); continue; }
                    InvokeDynamicInsnNode factory = (InvokeDynamicInsnNode)prev;
                    if (factory.bsmArgs.length < 3 || !(factory.bsmArgs[2] instanceof Type) ||
                            ((Type)factory.bsmArgs[2]).getArgumentTypes().length != 1) {
                        missing.add("事件 Lambda 签名错误 " + node.name);
                        continue;
                    }
                    Type event = ((Type)factory.bsmArgs[2]).getArgumentTypes()[0];
                    method.instructions.insertBefore(call, new LdcInsnNode(event));
                    call.name = "addInferred";
                    call.desc = call.desc.substring(0, call.desc.length()-2) + "Ljava/lang/Class;)V";
                }
            } else if (insn instanceof TypeInsnNode) {
                TypeInsnNode type = (TypeInsnNode)insn;
                inspect(type.desc, "<type>");
            }
        }
    }

    private static void objectResult(MethodNode method, MethodInsnNode call) {
        String ret = Type.getReturnType(call.desc).getInternalName();
        call.desc = "()Ljava/lang/Object;";
        method.instructions.insert(call, new TypeInsnNode(CHECKCAST, ret));
    }

    byte[] convert(byte[] raw) {
        ClassNode node = new ClassNode();
        new ClassReader(raw).accept(node, ClassReader.EXPAND_FRAMES);
        // A family of foreign nested specializations can share one implementation.
        // The JVM forbids a self-referential InnerClasses edge or duplicate records.
        Set<String> nesting = new HashSet<>();
        node.innerClasses.removeIf(inner -> {
            String mapped = map(inner.name);
            return (inner.outerName != null && mapped.equals(map(inner.outerName))) || !nesting.add(mapped);
        });
        if (injections != null) injections.rewrite(node);
        for (AnnotationNode a : FmlMetadata.both(node.visibleAnnotations, node.invisibleAnnotations)) {
            if (a.desc.equals("Lnet/minecraftforge/eventbus/api/Cancelable;") && !node.interfaces.contains(B + "$Cancellable"))
                node.interfaces.add(B + "$Cancellable");
        }
        for (String face : node.interfaces) inspect(face, "<interface>");
        if (node.superName != null) inspect(node.superName, "<super>");
        for (MethodNode m : node.methods) rewrite(node, m);
        ClassWriter mapped = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        ClassVisitor tail = symbols == null ? mapped : new ClassRemapper(mapped, symbols);
        node.accept(new ClassRemapper(tail, this));
        return mapped.toByteArray();
    }

    void link(Symbols.Pool pool, LinkAudit audit) throws IOException {
        apiAudit=runtime.game.api==null?null:audit;
        EraRules eras = new EraRules(runtime,mod,audit);
        try (JarFile jar = new JarFile(mod.path.toFile())) {
            if (!legacy && mod.kind != Mod.Kind.LIBRARY && (!mod.mixins.isEmpty() || mod.aw != null || !mod.accessTransformers.isEmpty())) {
                symbols = pool.forMod(mod);
                injections = new InjectionNames(symbols);
                injections.resources(mod, jar, runtime.loader);
            }
            if (symbols != null && mod.kind == Mod.Kind.NEOFORGE) {
                for (String name : mod.classes)
                    symbols.hierarchy(new ClassReader(IO.entry(jar, name.replace('.', '/') + ".class", IO.CLASS_LIMIT)));
            }
            for (String name : mod.classes) {
                if (!runtime.game.client && name.contains(".client.") && !name.contains(".mixin.")) continue;
                String path = name.replace('.', '/') + ".class";
                byte[] raw = runtime.loader.prepared.get(name);
                if (raw == null || runtime.classes.get(name) != mod) raw = IO.entry(jar, path, IO.CLASS_LIMIT);
                String poolText = new String(raw, java.nio.charset.StandardCharsets.ISO_8859_1);
                if (archives) {
                    if (poolText.contains("org/apache/maven/artifact/versioning/") ||
                            poolText.contains("net/neoforged/neoforgespi/language/IModInfo"))
                        runtime.loader.archiveVersioning=true;
                    if (poolText.contains("net/neoforged/neoforge/event/AddPackFindersEvent") ||
                            poolText.contains("net/neoforged/neoforge/resource/JarContentsPackResources"))
                        EngineAdapters.bindArchives(runtime,mod);
                }
                if (poolText.contains("com/electronwill/nightconfig/") &&
                        !runtime.classes.containsKey("com.electronwill.nightconfig.core.Config")) {
                    runtime.loader.library(runtime.game, "com.electronwill.night-config:core:3.8.2");
                    runtime.loader.library(runtime.game, "com.electronwill.night-config:toml:3.8.2");
                }
                if (!legacy && mod.kind != Mod.Kind.LIBRARY && symbols == null && poolText.contains("net/minecraft/"))
                    symbols = pool.forMod(mod);
                if (symbols != null && mod.kind != Mod.Kind.NEOFORGE) symbols.hierarchy(new ClassReader(raw));
                else if (symbols != null && injections == null) symbols.hierarchy(new ClassReader(raw));
                byte[] linked = convert(raw);
                if (symbols != null) linked = eras.migrate(linked,symbols,injections);
                if (runtime.game.version.equals("26.4") && !mod.source.equals(runtime.game.version) &&
                        new String(linked,java.nio.charset.StandardCharsets.ISO_8859_1)
                                .contains(EngineAdapters.DENIED.replace('.','/')))
                    EngineAdapters.denied(runtime,mod);
                if (runtime.options.command.equals("check") ||
                        new String(linked, java.nio.charset.StandardCharsets.ISO_8859_1).contains("io/layerport/"))
                    audit.inspect(mod, linked);
                runtime.loader.prepared.put(name, linked);
                runtime.loader.transform.add(name);
            }
        }
        if (!missing.isEmpty()) {
            int index = 0;
            for (String sym : missing) if (index++ < 10) mod.errors.add("未实现调用 " + sym);
            if (missing.size() > 10) mod.errors.add("共 " + missing.size() + " 个未解析加载器符号");
        }
    }
}
