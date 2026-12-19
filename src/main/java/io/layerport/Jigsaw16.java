package io.layerport;

import java.io.*;
import java.util.*;
import java.util.jar.*;
import java.nio.charset.StandardCharsets;
import com.google.gson.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

/**
 * Decode the registered WDA 2.1.47 graph from its original class files.
 * 1.16 kept the spacing map, jigsaw settings and biome conditions in Java.
 * They become target registry records, without instantiating the old Forge
 * registry or executing any of these classes during discovery.
 */
final class Jigsaw16 {
    private static final String BASE="net/aurelj/dungeons_arise/";
    private static final String CONFIG=BASE+"config/WDAConfig$WDAConfigValues";
    private static final String ROOT="data/dungeons_arise/";
    private static final String REG=ROOT+"worldgen/";
    private final Map<String,Integer> defaults=new HashMap<>();
    private final Map<String,JsonObject> rules=new LinkedHashMap<>();
    private final Map<String,byte[]> result=new LinkedHashMap<>();
    private final JarFile jar;

    private Jigsaw16(JarFile jar) { this.jar=jar; }

    private static void require(boolean value,String what) throws IOException {
        if (!value) throw new IOException("1.16 jigsaw: "+what);
    }
    private ClassNode read(String name) throws IOException {
        ClassNode node=new ClassNode();
        new ClassReader(IO.entry(jar,name+".class",IO.CLASS_LIMIT)).accept(node,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
        require(node.name.equals(name),"invalid class "+name);
        return node;
    }
    private static MethodNode method(ClassNode n,String key) throws IOException {
        for (MethodNode m:n.methods) if (m.name.equals(key)) return m;
        throw new IOException("Missing method "+n.name+"."+key);
    }
    private static int number(AbstractInsnNode insn) throws IOException {
        int op=insn.getOpcode();
        if (op>=ICONST_M1 && op<=ICONST_5) return op-ICONST_0;
        if (op==SIPUSH || op==BIPUSH) return ((IntInsnNode)insn).operand;
        if (op==LDC && ((LdcInsnNode)insn).cst instanceof Integer) return (Integer)((LdcInsnNode)insn).cst;
        throw new IOException("Unexpected numeric expression "+op);
    }
    private int value(String key) throws IOException {
        require(defaults.containsKey(key),"missing default "+key);
        return defaults.get(key);
    }
    private void readConfig() throws IOException {
        for (AbstractInsnNode n:method(read(CONFIG),"<init>").instructions) if (n.getOpcode()==PUTFIELD) {
            FieldInsnNode field=(FieldInsnNode)n;
            AbstractInsnNode call=n.getPrevious().getPrevious();
            require(call instanceof MethodInsnNode,"unexpected property "+field.name);
            String factory=((MethodInsnNode)call).name;
            require(factory.equals("defineInRange") || factory.equals("define"),"configuration factory "+factory);
            AbstractInsnNode arg=call.getPrevious();
            if (factory.equals("defineInRange")) arg=arg.getPrevious().getPrevious();
            require(defaults.put(field.name,number(arg))==null,"duplicate default "+field.name);
        }
        require(defaults.size()==245,"expected 245 config declarations");
    }

    private static String key(String name) { return name.toLowerCase(Locale.ROOT); }

    /**
     * Compile the original short-circuit branches into a truth table, including
     * expression precedence. Each branch has at most four input biome types.
     */
    private void biomes() throws IOException {
        ClassNode node=read(BASE+"DungeonsAriseMain");
        InsnList ins=method(node,"biomeModification").instructions;
        int from=0;
        List<String> categories=new ArrayList<>();
        for (int i=0;i<ins.size();i++) {
            AbstractInsnNode n=ins.get(i);
            if (n.getOpcode()==ASTORE && ((VarInsnNode)n).var==3) from=i+1;
            if (n instanceof FieldInsnNode) {
                FieldInsnNode field=(FieldInsnNode)n;
                if (field.owner.endsWith("/BiomeDictionary$Type") && !categories.contains(field.name)) categories.add(field.name);
            }
            if (!(n instanceof InvokeDynamicInsnNode)) continue;
            Handle lambda=(Handle)((InvokeDynamicInsnNode)n).bsmArgs[1];
            String id=null;
            for (AbstractInsnNode call:method(node,lambda.getName()).instructions) if (call.getOpcode()==GETSTATIC) {
                FieldInsnNode ref=(FieldInsnNode)call;
                require(ref.owner.equals(BASE+"WDAConfiguredStructures") && ref.name.startsWith("CONFIGURED_"),"biome supplier");
                id=key(ref.name.substring("CONFIGURED_".length()));
            }
            require(id!=null && !categories.isEmpty() && categories.size()<=6,"missing biome gate "+id);
            StringBuilder table=new StringBuilder();
            for (int combination=0;combination<(1<<categories.size());combination++) {
                boolean flag=false;
                int pc=from;
                while (pc<i) {
                    AbstractInsnNode instruction=ins.get(pc++);
                    if (instruction instanceof FieldInsnNode) {
                        FieldInsnNode field=(FieldInsnNode)instruction;
                        if (field.owner.endsWith("/BiomeDictionary$Type"))
                            flag=(combination & (1<<categories.indexOf(field.name)))!=0;
                        if (field.owner.equals(CONFIG)) flag=value(field.name)!=0;
                    } else if (instruction instanceof JumpInsnNode) {
                        int op=instruction.getOpcode();
                        require(op==IFEQ || op==IFNE,"unrecognized biome test");
                        int dest=ins.indexOf(((JumpInsnNode)instruction).label);
                        require(dest>=pc,"unexpected loop in biome test");
                        if (flag==(op==IFNE)) pc=dest;
                    }
                }
                table.append(pc==i?'1':'0');
            }
            JsonObject definition=new JsonObject();
            definition.addProperty("groups",String.join(",",categories));
            definition.addProperty("predicate",table.toString());
            require(rules.put(id,definition)==null,"duplicate biome rule "+id);
            categories.clear();
            require(ins.get(i+2).getOpcode()==POP,"expected biome insertion");
            from=i+3;
        }
        require(rules.size()==35,"incomplete biome graph");
    }

    private void emit(String path,JsonObject object) throws IOException {
        require(result.put(path,object.toString().getBytes(StandardCharsets.UTF_8))==null,"duplicate "+path);
    }

    private void placements() throws IOException {
        ClassNode node=read(BASE+"WDAStructures");
        String id=null;
        List<String> fields=new ArrayList<>();
        int salt=-1;
        for (AbstractInsnNode n:method(node,"setupStructures").instructions) {
            if (n instanceof FieldInsnNode) {
                FieldInsnNode f=(FieldInsnNode)n;
                if (f.owner.equals(node.name) && f.desc.endsWith("/RegistryObject;")) id=key(f.name);
                if (f.owner.equals(CONFIG)) fields.add(f.name);
            } else if (n instanceof LdcInsnNode && ((LdcInsnNode)n).cst instanceof Integer) salt=number(n);
            else if (n instanceof MethodInsnNode && ((MethodInsnNode)n).name.equals("setupMapSpacingAndLand")) {
                require(id!=null && fields.size()==3 && salt>=0,"incomplete placement "+id);
                JsonObject config=rules.get(id);
                require(config!=null,"missing biome rule "+id);
                config.addProperty("terrain_adaptation",value(fields.get(2))==0?"none":"beard_thin");
                JsonObject set=new JsonObject(),placement=new JsonObject(),entry=new JsonObject();
                JsonArray entries=new JsonArray();
                entry.addProperty("structure","dungeons_arise:"+id);
                entry.addProperty("weight",1);
                entries.add(entry);
                set.add("structures",entries);
                placement.addProperty("type","minecraft:random_spread");
                placement.addProperty("salt",salt);
                // The old names in this release are reversed relative to the
                // constructor's (spacing, separation) argument order.
                int spacing=value(fields.get(0)),minimum=value(fields.get(1));
                require(spacing>minimum && minimum>=0,"invalid separation "+id);
                placement.addProperty("spacing",spacing);
                placement.addProperty("separation",minimum);
                set.add("placement",placement);
                emit(REG+"structure_set/"+id+".json",set);
                id=null;
                salt=-1;
                fields.clear();
            }
        }
        require(result.size()==35,"incomplete placement map");
    }

    private void structure(ClassNode start) throws IOException {
        String pool=null;
        int y=Integer.MIN_VALUE,shift=0,depth=-1;
        boolean surface=false;
        for (MethodNode method:start.methods) for (AbstractInsnNode n:method.instructions) {
            if (n instanceof LdcInsnNode && ((LdcInsnNode)n).cst instanceof String) {
                String literal=(String)((LdcInsnNode)n).cst;
                if (literal.contains("/")) pool=literal;
            } else if (n instanceof FieldInsnNode) {
                FieldInsnNode f=(FieldInsnNode)n;
                if (f.owner.equals(CONFIG) && f.name.endsWith("Size")) depth=value(f.name);
            } else if (n instanceof MethodInsnNode) {
                MethodInsnNode invoke=(MethodInsnNode)n;
                if (invoke.name.equals("func_181138_a")) shift=number(n.getPrevious().getPrevious());
                if (invoke.name.equals("func_242837_a")) surface=number(n.getPrevious())!=0;
                if (invoke.name.equals("<init>") && invoke.owner.equals("net/minecraft/util/math/BlockPos"))
                    y=number(n.getPrevious().getPrevious());
            }
        }
        require(pool!=null && jar.getJarEntry(REG+"template_pool/"+pool+".json")!=null &&
                depth>0 && depth<=100 && y!=Integer.MIN_VALUE,"invalid start "+start.name);
        String id=pool.split("/")[1];
        JsonObject config=rules.get(id);
        require(config!=null && config.has("terrain_adaptation"),"undeclared "+id);
        ClassNode owner=read(start.name.substring(0,start.name.length()-6));
        String stage=null;
        int distance=-1,liquid=0,altitude=0;
        boolean villages=false;
        for (MethodNode method:owner.methods) for (AbstractInsnNode n:method.instructions) {
            if (n instanceof FieldInsnNode) {
                FieldInsnNode f=(FieldInsnNode)n;
                if (f.owner.endsWith("GenerationStage$Decoration")) stage=key(f.name);
                if (f.owner.equals(CONFIG) && f.name.endsWith("SpawnpointSeparation")) distance=value(f.name);
            } else if (n instanceof MethodInsnNode) {
                String name=((MethodInsnNode)n).name;
                if (name.equals("func_206888_e")) {
                    int op=n.getNext().getOpcode();
                    require(op==IFEQ || op==IFNE,"unknown fluid check");
                    liquid=op==IFEQ?-1:1;
                }
                if (name.equals("isNearVillage")) villages=true;
            } else if (n.getOpcode()==IF_ICMPGE && n.getPrevious() instanceof IntInsnNode)
                altitude=number(n.getPrevious());
        }
        require(stage!=null && distance>=0,"missing eligibility test "+id);
        config.addProperty("type","layerport:historical_jigsaw");
        config.addProperty("step",stage);
        config.addProperty("biomes",config.get("groups").getAsString().contains("END")?
                "#dungeons_arise:sky_regions":"#minecraft:is_overworld");
        config.add("spawn_overrides",new JsonObject());
        config.addProperty("start_pool","dungeons_arise:"+pool);
        config.addProperty("depth",depth);
        config.addProperty("surface",surface);
        config.addProperty("base_y",y);
        config.addProperty("offset_y",shift);
        config.addProperty("exclusion",distance);
        config.addProperty("fluid",liquid);
        config.addProperty("max_height",altitude);
        if (villages) {
            String path=REG+"structure_set/"+id+".json";
            JsonObject set=JsonParser.parseString(IO.utf8(result.remove(path))).getAsJsonObject();
            JsonObject exclude=new JsonObject();
            exclude.addProperty("other_set","minecraft:villages");
            exclude.addProperty("chunk_count",10);
            set.getAsJsonObject("placement").add("exclusion_zone",exclude);
            emit(path,set);
        }
        emit(REG+"structure/"+id+".json",config);
    }

    private Map<String,byte[]> decode() throws IOException {
        readConfig();
        biomes();
        placements();
        for (Enumeration<JarEntry> list=jar.entries();list.hasMoreElements();) {
            String name=list.nextElement().getName();
            if (!name.startsWith(BASE+"structures/") || !name.endsWith("Structure$Start.class")) continue;
            structure(read(name.substring(0,name.length()-6)));
        }
        require(result.size()==70,"incomplete generator graph");
        // Exploration maps used to take a structure ID. In the new codec
        // that same value denotes a tag. Preserve its singleton meaning.
        for (String id:rules.keySet()) {
            JsonObject singleton=new JsonObject();
            JsonArray members=new JsonArray();
            members.add("dungeons_arise:"+id);
            singleton.add("values",members);
            emit(ROOT+"tags/worldgen/structure/"+id+".json",singleton);
        }
        JsonObject tag=new JsonObject();
        JsonArray values=new JsonArray();
        values.add("#minecraft:is_overworld");
        values.add("#minecraft:is_end");
        tag.add("values",values);
        emit(ROOT+"tags/worldgen/biome/sky_regions.json",tag);
        Main.log("decoded 35 legacy jigsaw starts, %d config defaults and %d biome selectors",defaults.size(),rules.size());
        return result;
    }

    static Map<String,byte[]> generate(JarFile file) throws IOException { return new Jigsaw16(file).decode(); }
}
