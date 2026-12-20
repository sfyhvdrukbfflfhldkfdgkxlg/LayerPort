package io.layerport;

import java.io.IOException;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** The 1.20.1 Power Loader retains its own range, grace period, attachment
 * and ticket reclamation logic. Only its platform and Create ABI change. */
final class PowerUpgrade implements Opcodes {
    static final String ROOT="com/hlysine/create_power_loader/";
    private static final String MC="net/minecraft/";
    private static final String CREATE="com/simibubi/create/";
    private static final String REG=MC+"core/Registry";
    private static final String ID="L"+MC+"resources/ResourceLocation;";
    private static final String TAG="L"+MC+"nbt/CompoundTag;";
    private static final String BUS="net/neoforged/bus/api/IEventBus";
    private static final String TICK="net/neoforged/neoforge/event/tick/LevelTickEvent";
    private static final String VALUES="org/layerport/v121/ForgeValues";
    private static final String PROVIDER="Lnet/minecraft/core/HolderLookup$Provider;";
    private static final String PALETTE="L"+CREATE+"content/trains/graph/DimensionPalette;";
    private static final String TRAIN="L"+CREATE+"content/trains/entity/Train;";
    private static final String CONVERSION="L"+CREATE+"compat/jei/ConversionRecipe;";
    private static final String HOLDER="L"+MC+"world/item/crafting/RecipeHolder;";

    private static void bridge(MethodInsnNode c,String name,String desc) {
        c.setOpcode(INVOKESTATIC);
        c.itf=false;
        c.owner=VALUES;
        c.name=name;
        c.desc=desc;
    }

    // Only change the four NBT targets. FriendlyByteBuf overloads still
    // serialize their section immediately before the original station name.
    private static int inject(ClassNode node,MethodNode method) throws IOException {
        boolean train=node.name.equals(ROOT+"mixin/TrainMixin");
        if (!train && !node.name.equals(ROOT+"mixin/GlobalStationMixin")) return 0;
        if (!method.name.equals("cpl$read") && !method.name.equals("cpl$write")) return 0;
        if (method.desc.startsWith("(Lnet/minecraft/network/FriendlyByteBuf;")) return 0;
        boolean read=method.name.equals("cpl$read");
        String first=train && !read?PALETTE:TAG;
        String after=train?(read?"Ljava/util/Map;"+PALETTE:""):(read?"Z":"")+PALETTE;
        String suffix=train?(read?TRAIN:TAG):"V";
        String target=(read?"read(":"write(")+first;
        String callback="Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo"+(train?"Returnable":"")+";";
        if (!method.desc.equals("("+first+after+callback+")V") ||
                ((method.access&ACC_STATIC)!=0)!=(train && read))
            throw new IOException("Unknown train or station callback "+method.name+method.desc);
        int count=0;
        for (AnnotationNode a:FmlMetadata.both(method.visibleAnnotations,method.invisibleAnnotations)) {
            if (!a.desc.equals("Lorg/spongepowered/asm/mixin/injection/Inject;")) continue;
            if (!Collections.singletonList(target+after+")"+suffix).equals(FmlMetadata.value(a,"method")))
                throw new IOException("Unexpected Create injection selector in "+node.name+"."+method.name);
            for (int i=0;i<a.values.size();i+=2) if ("method".equals(a.values.get(i))) {
                a.values.set(i+1,Collections.singletonList(target+PROVIDER+after+")"+suffix));
                count++;
            }
        }
        if (count!=1) throw new IOException("Missing Create selector for "+method.name);
        ForgeMethods.insertProvider(method);
        return count;
    }

    private static boolean listener(MethodInsnNode call) {
        if (!call.owner.equals(BUS) || !call.name.equals("addListener") ||
                !call.desc.equals("(Ljava/util/function/Consumer;)V")) return false;
        AbstractInsnNode prior=call.getPrevious();
        if (!(prior instanceof InvokeDynamicInsnNode)) return false;
        InvokeDynamicInsnNode lambda=(InvokeDynamicInsnNode)prior;
        if (lambda.bsmArgs.length!=3 || !(lambda.bsmArgs[1] instanceof Handle)) return false;
        Handle ref=(Handle)lambda.bsmArgs[1];
        return ref.getTag()==H_INVOKESTATIC && ref.getOwner().equals(ROOT+"content/ChunkLoadManager") &&
                ref.getName().equals("onServerWorldTick") && ref.getDesc().equals("(L"+TICK+";)V");
    }

    static void apply(ClassNode node) throws IOException {
        boolean recipes=node.name.equals(ROOT+"CPLRecipes");
        int selectors=0,handlers=0,fields=0,conversions=0;
        if (recipes) for (FieldNode field:node.fields) if (field.desc.equals(CONVERSION)) {
            if (field.signature!=null || (field.access&ACC_PRIVATE)==0)
                throw new IOException("Unrecognized JEI conversion field "+field.name);
            field.desc=HOLDER;
            fields++;
        }
        for (MethodNode method:node.methods) {
            ForgeVertices.apply(method);
            selectors+=inject(node,method);
            boolean tags=node.name.equals(ROOT+"CPLTags") && method.name.equals("optionalTag");
            MethodInsnNode receiver=null;
            for (AbstractInsnNode n:method.instructions.toArray()) {
                if (n instanceof FieldInsnNode) {
                    FieldInsnNode f=(FieldInsnNode)n;
                    if (f.owner.equals(MC+"core/registries/BuiltInRegistries") && f.desc.equals("L"+REG+";") &&
                            f.getOpcode()==GETSTATIC && Arrays.asList("ITEM","BLOCK","FLUID","ENTITY_TYPE").contains(f.name))
                        f.desc="L"+MC+"core/DefaultedRegistry;";
                    if (recipes && f.owner.equals(node.name) && f.desc.equals(CONVERSION)) f.desc=HOLDER;
                    ForgeTicks.field(method,f);
                }
                if (n instanceof LdcInsnNode && node.name.equals(ROOT+"CPLTags") && method.name.equals("forgeTag")
                        && "forge".equals(((LdcInsnNode)n).cst)) ((LdcInsnNode)n).cst="c";
                if (!(n instanceof MethodInsnNode)) continue;
                MethodInsnNode c=(MethodInsnNode)n;
                if (listener(c)) {
                    bridge(c,"listenLevel","(L"+BUS+";Ljava/util/function/Consumer;)V");
                    handlers++;
                } else if (c.owner.equals(REG) && c.name.equals("getValue") && c.desc.equals("("+ID+")Ljava/lang/Object;")) {
                    c.name="get";
                } else if (tags && c.owner.equals(REG) && c.name.equals("tags") && c.getOpcode()==INVOKEINTERFACE) {
                    if (receiver!=null) throw new IOException("Repeated registry tag access");
                    receiver=c;
                } else if (tags && c.owner.equals("net/neoforged/neoforge/registries/tags/ITagManager") &&
                        c.name.equals("createOptionalTagKey") && c.desc.equals("("+ID+"Ljava/util/Set;)Lnet/minecraft/tags/TagKey;")) {
                    if (receiver==null || !receiver.desc.equals("()L"+c.owner+";"))
                        throw new IOException("Missing registry receiver");
                    method.instructions.remove(receiver);
                    receiver=null;
                    bridge(c,"optionalTag","(L"+REG+";"+c.desc.substring(1));
                } else if (c.owner.equals(MC+"nbt/NbtUtils") &&
                        (c.name.equals("readBlockPos") || c.name.equals("writeBlockPos"))) {
                    ForgePositions.apply(method,c);
                } else if (c.owner.equals(MC+"network/FriendlyByteBuf")) {
                    if (c.name.equals("readAnySizeNbt") && c.desc.equals("()"+TAG)) c.name="readNbt";
                    if (c.name.equals("writeNbt") && c.desc.equals("("+TAG+")L"+c.owner+";"))
                        c.desc="(Lnet/minecraft/nbt/Tag;)L"+c.owner+";";
                } else if (recipes && c.owner.equals(CREATE+"compat/jei/ConversionRecipe") && c.name.equals("create")
                        && c.desc.equals("(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;)"+CONVERSION)) {
                    c.desc=c.desc.replace(CONVERSION,HOLDER);
                    conversions++;
                }
            }
            if (receiver!=null) throw new IOException("Unused Forge tag manager in "+method.name);
        }
        if ((node.name.equals(ROOT+"mixin/GlobalStationMixin") || node.name.equals(ROOT+"mixin/TrainMixin"))
                && selectors!=2) throw new IOException("Incomplete Create NBT handlers "+node.name);
        if (node.name.equals(ROOT+"CreatePowerLoader") && handlers!=1)
            throw new IOException("Missing chunk tick listener");
        if (recipes && (fields!=2 || conversions!=2)) throw new IOException("Unknown JEI conversion table");
    }
}
