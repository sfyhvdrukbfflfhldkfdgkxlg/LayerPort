package io.layerport;

import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.*;
import static io.layerport.Registers.Key;

/** Small, descriptor-checked native surface. Keep reflection out of the game tick path. */
final class RegistryHost {
    final RuntimeHost runtime;
    final boolean current, twenty;
    final List<Registers.Deferred> declarations = new ArrayList<>();
    final Map<String,Integer> constantFuel = new ConcurrentHashMap<>();
    final Set<String> dynamicFuel = ConcurrentHashMap.newKeySet();
    final Map<Object,Integer> fuelItems = new IdentityHashMap<>();
    final Map<String,Object> registered = new LinkedHashMap<>();
    private final ThreadLocal<Scope> active = new ThreadLocal<>();
    private final Map<String,Class<?>> cache = new HashMap<>();
    volatile boolean hasTabListeners, closed;
    private static final String MC = "net.minecraft.";
    private static final String ITEM = MC + "world.item.";
    private static final String BLOCK = MC + "world.level.block.";
    private static final String REG = MC + "core.registries.";
    private static final String ID = MC + "resources.";
    private static final String NUMBER = MC + "world.level.storage.loot.providers.number.";

    RegistryHost(RuntimeHost runtime) {
        this.runtime = runtime;
        current = runtime.game.version.equals("26.4");
        twenty = runtime.game.version.equals("1.20.1");
    }

    private static final class Scope {
        final Key key;
        final Object resourceKey;
        Scope(Key key, Object resourceKey) { this.key = key; this.resourceKey = resourceKey; }
    }

    void declare(Registers.Deferred set) {
        if (closed || (!twenty && !current && !runtime.game.version.equals("1.21.1")))
            throw new UnsupportedOperationException("没有开启注册窗口 " + runtime.game.version);
        declarations.add(set);
    }

    boolean modBus(Bridge.Events bus) {
        for (Bridge.Container container : runtime.containers.values()) if (container.bus == bus) return true;
        return false;
    }

    boolean open() throws ReflectiveOperationException {
        Field flag = type("hm","ju",MC+"core.MappedRegistry").getDeclaredField(name("l","l","frozen"));
        flag.setAccessible(true);
        for (Key key : Key.values()) if (flag.getBoolean(registry(key))) return false;
        return true;
    }

    void fire() {
        if (closed) throw new IllegalStateException("注册窗口已关闭");
        for (Key key : Key.values()) {
            for (Bridge.Container c : runtime.containers.values()) c.bus.post(new Registers.Registration(key));
        }
        closed = true;
        for (Registers.Deferred set : declarations) {
            if (set.size() > 0 && !set.fired) throw new IllegalStateException("未绑定的非空注册表 " + set.namespace + " " + set.key);
        }
        if (!registered.isEmpty()) Main.log("registered %d game objects, %d custom fuels", registered.size(),fuelItems.size());
    }

    private String name(String a, String b, String c) { return current || runtime.game.api != null ? c : twenty ? a : b; }
    private synchronized Class<?> type(String a, String b, String c) {
        String key = name(a,b,c);
        return cache.computeIfAbsent(key, id -> {
            try { return Class.forName(id, false, runtime.loader); }
            catch (ClassNotFoundException e) { throw new IllegalStateException("注册表缺少游戏类型 " + id, e); }
        });
    }
    private Class<?> modern(String name) { return type(name,name,name); }
    private Class<?> registry() { return type("hr","jz",MC+"core.Registry"); }
    private Class<?> builtins() { return type("jb","lt",REG+"BuiltInRegistries"); }
    private Class<?> item() { return type("cfu","cul",ITEM+"Item"); }
    private Class<?> block() { return type("cpn","dfy",BLOCK+"Block"); }
    private Class<?> stack() { return type("cfz","cuq",ITEM+"ItemStack"); }
    private Class<?> blockItem() { return type("cds","cso",ITEM+"BlockItem"); }
    private Class<?> resourceKey() { return type("acp","akq",ID+"ResourceKey"); }
    private Class<?> identifier() { return type("acq","akr",ID+(current ? "Identifier" : "ResourceLocation")); }

    private static Object field(Class<?> owner, String name) {
        try {
            Field f = owner.getDeclaredField(name);
            f.setAccessible(true);
            return Objects.requireNonNull(f.get(null));
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(owner.getName() + "." + name, e); }
    }
    private static Object call(Class<?> owner, Object instance, String name, Class<?>[] params, Object... args) {
        try {
            Method method = owner.getMethod(name,params);
            method.setAccessible(true);
            return method.invoke(instance,args);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(owner.getName() + "." + name, e); }
    }
    private static Object create(Class<?> owner, Class<?>[] params, Object... args) {
        try {
            Constructor<?> constructor = owner.getConstructor(params);
            constructor.setAccessible(true);
            return constructor.newInstance(args);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(owner.getName() + " constructor", e); }
    }

    Object location(String id) {
        if (twenty) return create(identifier(),new Class<?>[]{String.class},id);
        return call(identifier(),null,name("a","a","parse"),new Class<?>[]{String.class},id);
    }

    Object key(Key key) {
        return field(type("jc","lu",REG+"Registries"),key == Key.ITEMS ? name("D","K","ITEM") : name("e","f","BLOCK"));
    }

    Key match(Object key) {
        for (Key candidate : Key.values()) if (key(candidate).equals(key)) return candidate;
        throw new UnsupportedOperationException("暂不支持该注册表 " + key);
    }

    <T> T make(Key key, Object location, Function<Object,T> factory) {
        if (active.get() != null) throw new IllegalStateException("不支持递归注册 " + location);
        Object resource = call(resourceKey(),null,name("a","a","create"),
            new Class<?>[]{resourceKey(),identifier()},key(key),location);
        active.set(new Scope(key,resource));
        try { return Objects.requireNonNull(factory.apply(location), "空的注册对象 " + location); }
        finally { active.remove(); }
    }

    private Object registry(Key key) {
        return field(builtins(),key == Key.BLOCKS ? name("f","e","BLOCK") : name("i","g","ITEM"));
    }
    void add(Key key, String id, Object value) {
        (key == Key.BLOCKS ? block() : item()).cast(value);
        String identity = key + "/" + id;
        if (registered.putIfAbsent(identity,value) != null) throw new IllegalStateException("重复注册 " + identity);
        Object table = registry(key);
        Object actual = call(registry(),null,name("a","a","register"),
            new Class<?>[]{registry(),String.class,Object.class},table,id,value);
        Object resolved = call(registry(),table,name("b","b","getKey"),new Class<?>[]{Object.class},value);
        if (actual != value || !id.equals(String.valueOf(resolved))) throw new IllegalStateException("注册结果不一致 " + id);
        if (key == Key.BLOCKS) indexBlock(value);
        else {
            if (blockItem().isInstance(value))
                call(blockItem(),value,name("a","a","registerBlocks"),new Class<?>[]{Map.class,item()},
                    field(item(),name("l","d","BY_BLOCK")),value);
            // The patched 1.21.1 furnace calls IItemExtension.getBurnTime on the actual
            // stack and recipe. Avoid precomputing it against a synthetic default stack.
            if (!current && runtime.game.api == null) rememberFuel(value);
        }
        Main.log("registry %s %s -> %s", key,id,value.getClass().getName());
    }

    void indexBlock(Object value) {
        Object mapper = field(block(), name("o","q","BLOCK_STATE_REGISTRY"));
        Object definition = call(block(),value,name("l","l","getStateDefinition"),new Class<?>[0]);
        Iterable<?> states = (Iterable<?>)call(type("dcc","dtd",BLOCK+"state.StateDefinition"),definition,
            name("a","a","getPossibleStates"),new Class<?>[0]);
        Class<?> map = type("hk","js",MC+"core.IdMapper");
        for (Object state : states) {
            if ((Integer)call(map,mapper,name("a","a","getId"),new Class<?>[]{Object.class},state) >= 0) continue;
            call(map,mapper,name("b","b","add"),new Class<?>[]{Object.class},state);
            call(type("dca$a","dtb$a",BLOCK+"state.BlockBehaviour$BlockStateBase"), state,
                name("a","a","initCache"),new Class<?>[0]);
        }
    }

    Object newBlock(Object props) {
        Class<?> type = type("dca$d","dtb$d",BLOCK+"state.BlockBehaviour$Properties");
        return create(block(),new Class<?>[]{type},props);
    }
    Object newItem(Object props) {
        return create(item(),new Class<?>[]{properties()},props);
    }
    private Class<?> properties() { return type("cfu$a","cul$a",ITEM+"Item$Properties"); }
    Object newBlockItem(Object block) {
        Object props = create(properties(),new Class<?>[0]);
        if (current) call(properties(),props,"useBlockDescriptionPrefix",new Class<?>[0]);
        return create(blockItem(),new Class<?>[]{block(),properties()},block,props);
    }
    private void setId(Scope context, Object props) {
        call(props.getClass(),props,"setId",new Class<?>[]{resourceKey()},context.resourceKey);
    }
    void prepareBlock(Object props) {
        Scope context = active.get();
        if (context != null && context.key == Key.BLOCKS) setId(context, props);
    }

    void prepareItem(Object value, Object props) {
        Scope context = active.get();
        if (context == null || context.key != Key.ITEMS) return;
        setId(context, props);
        if (blockItem().isInstance(value)) call(properties(),props,"useBlockDescriptionPrefix",new Class<?>[0]);
        String owner = value.getClass().getName();
        if (dynamicFuel.contains(owner))
            throw new UnsupportedOperationException("动态燃料时长不能无损转换为 26.4 组件 " + owner);
        Integer duration = constantFuel.get(owner);
        if (duration == null || duration < 0) return;
        String ri = NUMBER + "ints.ResolvableInt", rf = NUMBER + "floats.ResolvableFloat";
        Object ticks = create(modern(ri+"$Constant"),new Class<?>[]{int.class},duration);
        Object speed = create(modern(rf+"$Constant"),new Class<?>[]{float.class},1f);
        Object fuel = create(modern(ITEM+"component.CookingFuel"),new Class<?>[]{modern(ri),modern(rf)},ticks,speed);
        Object component = field(modern(MC+"core.component.DataComponents"),"COOKING_FUEL");
        call(properties(),props,"component",new Class<?>[]{modern(MC+"core.component.DataComponentType"),Object.class},
            component,fuel);
        fuelItems.put(value,duration);
        Main.log("converted constant cooking fuel %s ticks=%d", context.resourceKey,duration);
    }

    private void rememberFuel(Object value) {
        Class<?> rt = type("cjf","czf",ITEM+"crafting.RecipeType");
        Method burn;
        try { burn = value.getClass().getMethod("getBurnTime",stack(),rt); }
        catch (NoSuchMethodException absent) { return; }
        try {
            if (dynamicFuel.contains(value.getClass().getName()))
                throw new UnsupportedOperationException("燃料值依赖物品栈或配方，不能简化为固定时长 " + value.getClass());
            Object stack = call(item(), value, name("ae_","w","getDefaultInstance"), new Class<?>[0]);
            burn.setAccessible(true);
            int ticks = (Integer)burn.invoke(value,stack,field(rt,"b"));
            if (ticks > 0) fuelItems.put(value,ticks);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException("燃料接口 " + value.getClass(),e); }
    }
    void fuels(Map<Object,Integer> map) {
        if (!fuelItems.isEmpty()) map.putAll(fuelItems);
    }

    void tab(Object tab, Object output) {
        Object table = field(builtins(),name("ao","am","CREATIVE_MODE_TAB"));
        Optional<?> key = (Optional<?>)call(registry(),table,name("c","d","getResourceKey"),
            new Class<?>[]{Object.class},tab);
        Registers.Tab event = new Registers.Tab(tab, key.orElseThrow(() -> new IllegalStateException("未注册的创造栏")), output);
        for (Bridge.Container c : runtime.containers.values()) c.bus.post(event);
    }
    void accept(Object output, Object value) {
        Class<?> face = type("cef$e","cta$e",ITEM+"CreativeModeTab$Output");
        Class<?> arg = stack().isInstance(value) ? stack() : type("cml","dcv",MC+"world.level.ItemLike");
        call(face,output,name("a","a","accept"),new Class<?>[]{arg},value);
    }
    float ratio(Object value, float fallback) {
        Object item = call(stack(), value, name("d","g","getItem"),new Class<?>[0]);
        try {
            Method ratio = item.getClass().getMethod("getXpRepairRatio", stack());
            ratio.setAccessible(true);
            return (Float)ratio.invoke(item,value);
        } catch (NoSuchMethodException absent) { return fallback; }
        catch (ReflectiveOperationException e) { throw new IllegalStateException("修补经验倍率查询失败", e); }
    }
}
