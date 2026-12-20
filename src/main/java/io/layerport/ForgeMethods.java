package io.layerport;

import java.io.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.*;
import org.objectweb.asm.tree.*;

/** Resolve Forge SRG identifiers first. Only names with a corresponding
 * target API are rebound. ForgeUpgrade audits the resulting descriptors. */
final class ForgeMethods implements Opcodes {
    private static final String FORGE="net/minecraftforge/";
    private static final String NEO="net/neoforged/";
    private static final String MC="net/minecraft/";
    private static final String ADAPTER="org/layerport/v121/ForgeAccess";
    private static final String RECIPES="org/layerport/v121/ForgeRecipes";
    private static final String NETWORK="org/layerport/v121/ForgeNetwork";
    private static final String CRAFT=MC+"world/item/crafting/";
    private static final String INPUT=CRAFT+"RecipeInput";
    private static final String PROVIDER=MC+"core/HolderLookup$Provider";
    private static final String CONTAINER=MC+"world/SimpleContainer";
    private static final String OUT="com/simibubi/create/content/processing/recipe/ProcessingOutput";
    private static final String EXTRUDE="com/oierbravo/createmechanicalextruder/components/extruder/";
    private static final String LEGACY=EXTRUDE+"recipe/ExtrudingRecipe";
    private static final String JSON="Lcom/google/gson/JsonObject;";
    private static final String TAG="Lnet/minecraft/nbt/CompoundTag;";
    private static final String RND=MC+"util/RandomSource";
    private static final String OBJECT="Ljava/lang/Object;";
    private static final String CREATE="com/simibubi/create/";
    private static final String CONFIG=NEO+"neoforge/common/ModConfigSpec";
    private static final Map<String,String> names=new HashMap<>();
    static {
        names.put("common/ForgeConfigSpec",CONFIG);
        names.put("common/MinecraftForge",NEO+"neoforge/common/NeoForge");
        names.put("common/util/NonNullSupplier","java/util/function/Supplier");
        names.put("common/util/NonNullFunction","java/util/function/Function");
        names.put("common/util/NonNullConsumer","java/util/function/Consumer");
        names.put("common/capabilities/ForgeCapabilities","org/layerport/v121/ForgePower");
        names.put("common/ForgeHooks",ADAPTER);
        names.put("common/world/ForgeChunkManager","org/layerport/v121/ForgeTickets");
        names.put("server/command/EnumArgument",NEO+"neoforge/server/command/EnumArgument");
        names.put("common/IForgeShearable",NEO+"neoforge/common/IShearable");
        names.put("common/util/ForgeSoundType",NEO+"neoforge/common/util/DeferredSoundType");
        names.put("fluids/ForgeFlowingFluid",NEO+"neoforge/fluids/BaseFlowingFluid");
        names.put("event/entity/player/PlayerInteractEvent",NEO+"neoforge/event/entity/player/PlayerInteractEvent");
        names.put("event/TickEvent$LevelTickEvent",NEO+"neoforge/event/tick/LevelTickEvent");
        names.put("event/TickEvent$ServerTickEvent",NEO+"neoforge/event/tick/ServerTickEvent");
        names.put("event/TickEvent$ClientTickEvent",NEO+"neoforge/client/event/ClientTickEvent");
        names.put("event/RegisterCommandsEvent",NEO+"neoforge/event/RegisterCommandsEvent");
        names.put("event/AddPackFindersEvent",NEO+"neoforge/event/AddPackFindersEvent");
        names.put("client/event/RegisterClientReloadListenersEvent",NEO+"neoforge/client/event/RegisterClientReloadListenersEvent");
        names.put("client/extensions/common/IClientItemExtensions",NEO+"neoforge/client/extensions/common/IClientItemExtensions");
        names.put("common/util/LazyOptional",ADAPTER+"$Lazy");
        names.put("common/capabilities/Capability",NEO+"neoforge/capabilities/BlockCapability");
        names.put("registries/RegistryObject",NEO+"neoforge/registries/DeferredHolder");
        names.put("registries/IForgeRegistry",MC+"core/Registry");
        names.put("registries/ForgeRegistries",MC+"core/registries/BuiltInRegistries");
        names.put("registries/ForgeRegistries$Keys",MC+"core/registries/Registries");
        names.put("event/entity/player/PlayerEvent",NEO+"neoforge/event/entity/player/PlayerEvent");
        names.put("event/level/LevelEvent",NEO+"neoforge/event/level/LevelEvent");
        names.put("common/util/INBTSerializable",NEO+"neoforge/common/util/INBTSerializable");
        names.put("common/extensions/IForgeBlockEntity",NEO+"neoforge/common/extensions/IBlockEntityExtension");
        names.put("common/crafting/conditions/IConditionSerializer",ADAPTER+"$ConditionSerializer");
        names.put("network/simple/SimpleChannel",NETWORK+"$Channel");
        names.put("network/simple/IndexedMessageCodec$MessageHandler",NETWORK+"$Channel$MessageBuilder");
        names.put("network/NetworkDirection",NETWORK+"$Direction");
        names.put("network/NetworkRegistry$ChannelBuilder",NETWORK+"$ChannelBuilder");
        names.put("network/NetworkEvent$Context",NETWORK+"$Context");
        names.put("network/PacketDistributor",NETWORK+"$Distributor");
        names.put("fml/javafmlmod/FMLJavaModLoadingContext",NEO+"fml/ModLoadingContext");
        names.put("fml/common/Mod$EventBusSubscriber",NEO+"fml/common/EventBusSubscriber");
        names.put("fml/DistExecutor",ADAPTER);
        names.put("data/event/GatherDataEvent",NEO+"neoforge/data/event/GatherDataEvent");
        names.put("common/crafting/CraftingHelper",ADAPTER);
        for (String type:Arrays.asList("ModLoadedCondition","ICondition","NotCondition"))
            names.put("common/crafting/conditions/"+type,NEO+"neoforge/common/conditions/"+type);
    }

    static String target(String raw) {
        if (raw.equals("mezz/jei/api/forge/ForgeTypes")) return "mezz/jei/api/neoforge/NeoForgeTypes";
        if (raw.equals(CREATE+"foundation/networking/SimplePacketBase")) return NETWORK+"$Configuration";
        if (raw.equals(CREATE+"foundation/fluid/FluidIngredient")) return RECIPES+"$FluidIngredient";
        String processing=CREATE+"content/processing/recipe/";
        if (raw.equals(processing+"ProcessingRecipeBuilder$ProcessingRecipeParams")) return processing+"ProcessingRecipeParams";
        if (raw.equals(processing+"ProcessingRecipeBuilder$ProcessingRecipeFactory")) return processing+"ProcessingRecipe$Factory";
        if (raw.equals(processing+"ProcessingRecipeSerializer")) return RECIPES+"$RollingBase";
        if (raw.equals(MC+"data/recipes/FinishedRecipe")) return RECIPES+"$Export";
        if (raw.equals(MC+"data/worldgen/BootstapContext")) return MC+"data/worldgen/BootstrapContext";
        if (!raw.startsWith(FORGE)) return raw;
        String suffix=raw.substring(FORGE.length());
        for (String parent=suffix;!parent.isEmpty();) {
            String direct=names.get(parent);
            if (direct!=null) return direct+suffix.substring(parent.length());
            int at=parent.lastIndexOf('$');
            if (at<0) break;
            parent=parent.substring(0,at);
        }
        if (suffix.startsWith("api/distmarker/") || suffix.startsWith("fml/")) return NEO+suffix;
        if (suffix.startsWith("eventbus/api/")) return NEO+"bus/"+suffix.substring(9);
        if (suffix.startsWith("client/model/generators/") || suffix.startsWith("energy/") || suffix.startsWith("items/") || suffix.startsWith("fluids/") || suffix.startsWith("common/") ||
                suffix.startsWith("registries/")) return NEO+"neoforge/"+suffix;
        return raw;
    }

    /** Forge's RegistryObject<T> describes the registered value. Its new
     * representation is DeferredHolder<R,T>, where R may equal T. An old
     * block Capability<T> also requires the queried side as generic context.
     * Parse the complete nested argument (including RecipeSerializer<T>). */
    private static String generic(String signature,String owner,String second) {
        String prefix="L"+owner+"<";
        int at=0;
        while ((at=signature.indexOf(prefix,at))>=0) {
            int start=at+prefix.length();
            int end=start,depth=1;
            while (depth>0 && end<signature.length()) {
                char ch=signature.charAt(end++);
                if (ch=='<') depth++;
                if (ch=='>') depth--;
            }
            if (depth!=0) throw new IllegalArgumentException("Unbalanced Forge signature "+signature);
            String argument=signature.substring(start,end-1);
            String addition=second==null?argument:second;
            signature=signature.substring(0,end-1)+addition+signature.substring(end-1);
            at=end+addition.length();
        }
        return signature;
    }

    private static final Remapper PLATFORM=new Remapper(ASM9) {
        @Override public String map(String n) { return target(n); }
        @Override public String mapSignature(String raw,boolean typeSignature) {
            String mapped=super.mapSignature(raw,typeSignature);
            if (mapped==null) return null;
            if (raw.contains("L"+FORGE+"registries/RegistryObject<"))
                mapped=generic(mapped,NEO+"neoforge/registries/DeferredHolder",null);
            if (raw.contains("L"+FORGE+"common/capabilities/Capability<"))
                mapped=generic(mapped,NEO+"neoforge/capabilities/BlockCapability",ref(MC+"core/Direction"));
            if (raw.contains("ProcessingRecipeBuilder$ProcessingRecipeFactory<")) {
                String base=CREATE+"content/processing/recipe/ProcessingRecipe";
                mapped=mapped.replace("L"+base+"$Factory<","L"+base+"$Factory<"+ref(base+"Params"));
            }
            if (raw.contains("Lcom/tterrag/registrate/util/entry/RegistryEntry<Lcom/mrh0/createaddition/blocks/")) {
                String base="Lcom/tterrag/registrate/util/entry/RegistryEntry<";
                mapped=mapped.replace(base,base+ref(CREATE+"api/behaviour/display/DisplaySource"));
            }
            return mapped;
        }
        @Override public Object mapValue(Object value) {
            Object mapped=super.mapValue(value);
            if (mapped instanceof Handle) {
                Handle h=(Handle)mapped;
                if (h.getOwner().equals(NETWORK+"$Configuration") && h.getTag()==H_INVOKEVIRTUAL)
                    return new Handle(H_INVOKEINTERFACE,h.getOwner(),h.getName(),h.getDesc(),true);
            }
            return mapped;
        }
        @Override public String mapFieldName(String owner,String name,String desc) {
            if ((owner.equals(FORGE+"registries/ForgeRegistries") || owner.equals(FORGE+"registries/ForgeRegistries$Keys"))
                    && Arrays.asList("RECIPE_SERIALIZERS","RECIPE_TYPES","MOB_EFFECTS","SOUND_EVENTS","FLUIDS",
                            "BLOCKS","ITEMS","ENTITY_TYPES","BLOCK_ENTITY_TYPES").contains(name))
                return name.substring(0,name.length()-1);
            if (owner.equals(FORGE+"common/Tags$Items") && name.equals("GLASS")) return "GLASS_BLOCKS";
            return name;
        }
    };

    private static String ref(String name) { return "L"+name+";"; }
    private static MethodInsnNode call(String owner,String name,String desc) {
        return new MethodInsnNode(INVOKESTATIC,owner,name,desc,false);
    }

    private static void redirect(MethodInsnNode c,String owner,String name,String receiver) {
        if (c.getOpcode()!=INVOKESTATIC) c.desc="("+ref(receiver)+c.desc.substring(1);
        c.setOpcode(INVOKESTATIC);
        c.owner=owner;
        c.name=name;
        c.itf=false;
    }

    // javac keeps both copies of the uninitialized value in the stack map
    // while evaluating a conditional argument. Remove just that pair when
    // replacing NEW/DUP/<init> with a factory. Reject paths leaving the call.
    private static void conditionalAllocation(MethodNode method,AbstractInsnNode allocation,
                                              MethodInsnNode ctor) throws IOException {
        Set<LabelNode> starts=new HashSet<>();
        for (AbstractInsnNode n=allocation.getPrevious(); n!=null && n.getOpcode()<0; n=n.getPrevious())
            if (n instanceof LabelNode) starts.add((LabelNode)n);
        AbstractInsnNode first=allocation.getNext().getNext();
        Set<LabelNode> labels=new HashSet<>();
        List<FrameNode> frames=new ArrayList<>();
        for (AbstractInsnNode n=first;n!=ctor;n=n.getNext()) {
            if (n instanceof LabelNode) labels.add((LabelNode)n);
            if (n instanceof FrameNode) frames.add((FrameNode)n);
            if (n instanceof TableSwitchInsnNode || n instanceof LookupSwitchInsnNode)
                throw new IOException("Unexpected constructor switch in "+method.name);
        }
        if (starts.isEmpty() || frames.isEmpty()) throw new IOException("Missing allocation frame in "+method.name);
        for (AbstractInsnNode n=first;n!=ctor;n=n.getNext()) {
            if (!(n instanceof JumpInsnNode)) continue;
            LabelNode dest=((JumpInsnNode)n).label;
            if (!labels.contains(dest) || method.instructions.indexOf(dest)<=method.instructions.indexOf(n))
                throw new IOException("Unverified constructor branch in "+method.name);
        }
        for (FrameNode frame:frames) {
            if (frame.type!=F_NEW || frame.stack==null ||
                    frame.local!=null && !Collections.disjoint(frame.local,starts))
                throw new IOException("Unverified constructor locals in "+method.name);
            int pos=-1;
            for (int i=0;i<frame.stack.size();i++) {
                if (!starts.contains(frame.stack.get(i))) continue;
                if (pos>=0 || i+1>=frame.stack.size() || frame.stack.get(i)!=frame.stack.get(i+1))
                    throw new IOException("Unexpected uninitialized stack in "+method.name);
                pos=i++;
            }
            if (pos<0) throw new IOException("Mismatched constructor branch in "+method.name);
            frame.stack.subList(pos,pos+2).clear();
        }
    }

    static void resourceLocation(MethodNode method,MethodInsnNode ctor) throws IOException {
        String factory;
        if (ctor.desc.equals("(Ljava/lang/String;Ljava/lang/String;)V")) factory="fromNamespaceAndPath";
        else if (ctor.desc.equals("(Ljava/lang/String;)V")) factory="parse";
        else throw new IOException("Unknown ResourceLocation constructor "+ctor.desc);
        AbstractInsnNode allocation=ctor.getPrevious();
        boolean conditional=false;
        while (allocation!=null && !(allocation.getOpcode()==NEW && ((TypeInsnNode)allocation).desc.equals(ctor.owner))) {
            if (allocation instanceof JumpInsnNode || allocation instanceof FrameNode ||
                    allocation instanceof TableSwitchInsnNode || allocation instanceof LookupSwitchInsnNode)
                conditional=true;
            allocation=allocation.getPrevious();
        }
        if (allocation==null || allocation.getNext().getOpcode()!=DUP)
            throw new IOException("Unpaired ResourceLocation allocation in "+method.name);
        if (conditional) conditionalAllocation(method,allocation,ctor);
        method.instructions.remove(allocation.getNext());
        method.instructions.remove(allocation);
        method.instructions.set(ctor,call(ctor.owner,factory,ctor.desc.substring(0,ctor.desc.length()-1)+ref(ctor.owner)));
    }

    /** Insert a registry context after one reference parameter. The legacy
     * callback may be static. Preserve debug slots and expanded stack frames. */
    static void insertProvider(MethodNode m) throws IOException {
        if (!m.desc.startsWith("(L") || m.desc.indexOf(';')<0 || m.visibleParameterAnnotations!=null ||
                m.invisibleParameterAnnotations!=null || m.visibleLocalVariableAnnotations!=null ||
                m.invisibleLocalVariableAnnotations!=null || m.visibleTypeAnnotations!=null ||
                m.invisibleTypeAnnotations!=null)
            throw new IOException("Unsupported registry callback "+m.name+m.desc);
        int slot=(m.access&ACC_STATIC)==0?2:1;
        int offset=m.desc.indexOf(';')+1;
        String prefix=m.desc.substring(0,offset);
        m.desc=prefix+ref(PROVIDER)+m.desc.substring(offset);
        if (m.signature!=null) {
            if (!m.signature.startsWith(prefix)) throw new IOException("Unknown registry callback signature "+m.signature);
            m.signature=prefix+ref(PROVIDER)+m.signature.substring(offset);
        }
        m.maxLocals++;
        if (m.parameters!=null) m.parameters.add(1,new ParameterNode("registries",ACC_SYNTHETIC));
        if (m.localVariables!=null)
            for (LocalVariableNode l:m.localVariables) if (l.index>=slot) l.index++;
        for (AbstractInsnNode n:m.instructions.toArray()) {
            if (n instanceof VarInsnNode && ((VarInsnNode)n).var>=slot) ((VarInsnNode)n).var++;
            if (n instanceof IincInsnNode && ((IincInsnNode)n).var>=slot) ((IincInsnNode)n).var++;
            if (n instanceof FrameNode) {
                FrameNode frame=(FrameNode)n;
                if (frame.type!=F_NEW || frame.local.size()<slot) throw new IOException("Unexpected registry frame");
                frame.local.add(slot,PROVIDER);
            }
        }
    }

    private static void persistence(MethodNode m) throws IOException {
        if ((m.access&ACC_STATIC)!=0 || m.signature!=null)
            throw new IOException("Unrecognized Forge persistence callback "+m.name);
        insertProvider(m);
        for (AbstractInsnNode n:m.instructions.toArray()) {
            if (!(n instanceof MethodInsnNode)) continue;
            MethodInsnNode c=(MethodInsnNode)n;
            boolean swap;
            if ((c.owner.startsWith(CREATE) || c.owner.startsWith("com/mrh0/createaddition/")) &&
                    c.name.equals(m.name) && c.desc.equals("("+TAG+"Z)V")) {
                c.desc=m.desc;
                swap=true;
            } else if (c.owner.equals(NEO+"neoforge/items/ItemStackHandler") &&
                    (c.name.equals("serializeNBT") || c.name.equals("deserializeNBT"))) {
                swap=c.name.equals("deserializeNBT");
                c.desc="("+ref(PROVIDER)+c.desc.substring(1);
            } else if (c.owner.equals(NEO+"neoforge/fluids/capability/templates/FluidTank") &&
                    (c.name.equals("writeToNBT") || c.name.equals("readFromNBT"))) {
                swap=true;
                c.desc="("+ref(PROVIDER)+c.desc.substring(1);
            } else continue;
            m.instructions.insertBefore(n,new VarInsnNode(ALOAD,2));
            if (swap) m.instructions.insertBefore(n,new InsnNode(SWAP));
        }
    }

    private static void codec(MethodNode m,MethodInsnNode c) {
        boolean stream=c.name.equals("read") || c.name.equals("write");
        String type=stream?"Lnet/minecraft/network/codec/StreamCodec;":"Lcom/mojang/serialization/Codec;";
        String field=stream?"STREAM_CODEC":"CODEC";
        m.instructions.insertBefore(c,new FieldInsnNode(GETSTATIC,c.owner,field,type));
        boolean returnsOutput=Type.getReturnType(c.desc).getDescriptor().equals(ref(OUT));
        redirect(c,RECIPES,c.name,"java/lang/Object");
        c.desc=c.desc.replace(")",type+")").replace(ref(OUT),OBJECT);
        if (returnsOutput) m.instructions.insert(c,new TypeInsnNode(CHECKCAST,OUT));
    }

    private static void serializer(ClassNode node) {
        node.interfaces.add(RECIPES+"$LegacySerializer");
        if (node.signature!=null) node.signature+=ref(RECIPES+"$LegacySerializer");
        MethodNode bridge=new MethodNode(ACC_PUBLIC|ACC_BRIDGE|ACC_SYNTHETIC,"layerport$recipeJson",
                "("+JSON+ref(CRAFT+"Recipe")+")"+JSON,null,null);
        for (int i=0;i<3;i++) bridge.instructions.add(new VarInsnNode(ALOAD,i));
        bridge.instructions.add(new TypeInsnNode(CHECKCAST,LEGACY));
        bridge.instructions.add(new MethodInsnNode(INVOKEVIRTUAL,node.name,"toJson",
                "("+JSON+ref(LEGACY)+")"+JSON,false));
        bridge.instructions.add(new InsnNode(ARETURN));
        node.methods.add(bridge);
    }

    private static String recipeArgs(String desc) {
        return desc.replace(ref(MC+"core/RegistryAccess"),ref(PROVIDER))
                .replace(ref(MC+"world/Container"),ref(INPUT));
    }

    static void recipe(ClassNode node) {
        node.interfaces.add(RECIPES+"$Identified");
        if (node.signature!=null)
            node.signature=node.signature.replace(ref(CONTAINER),ref(INPUT))+ref(RECIPES+"$Identified");
        for (MethodNode m:node.methods) {
            if (!m.name.matches("getResultItem|assemble|matches")) continue;
            m.desc=recipeArgs(m.desc);
            if (m.localVariables!=null) for (LocalVariableNode l:m.localVariables) l.desc=recipeArgs(l.desc);
            if ((m.access&ACC_BRIDGE)==0) continue;
            for (AbstractInsnNode n:m.instructions.toArray()) {
                if (n.getOpcode()==CHECKCAST && ((TypeInsnNode)n).desc.equals(CONTAINER))
                    m.instructions.set(n,call(RECIPES,"container","("+ref(INPUT)+")"+ref(CONTAINER)));
            }
        }
    }

    /** Split the original Forge block use hook at the 1.21 hand boundary. */
    private static void use(ClassNode node,MethodNode old) throws IOException {
        String state=ref(MC+"world/level/block/state/BlockState");
        String hand=ref(MC+"world/InteractionHand");
        String args=state+ref(MC+"world/level/Level")+ref(MC+"core/BlockPos")+ref(MC+"world/entity/player/Player");
        String hit=ref(MC+"world/phys/BlockHitResult");
        String result=ref(MC+"world/InteractionResult"), item=ref(MC+"world/ItemInteractionResult");
        if (!old.desc.equals("("+args+hand+hit+")"+result)) throw new IOException("Unexpected use "+old.desc);
        for (boolean hasItem:new boolean[]{false,true}) {
            MethodNode method=new MethodNode(ACC_PUBLIC|ACC_SYNTHETIC,hasItem?"useItemOn":"useWithoutItem",
                    hasItem?"("+ref(MC+"world/item/ItemStack")+args+hand+hit+")"+item:"("+args+hit+")"+result,null,null);
            InsnList ins=method.instructions;
            ins.add(new VarInsnNode(ALOAD,0));
            for (int i=1;i<=4;i++) ins.add(new VarInsnNode(ALOAD,hasItem?i+1:i));
            if (hasItem) ins.add(new VarInsnNode(ALOAD,6));
            else ins.add(new FieldInsnNode(GETSTATIC,MC+"world/InteractionHand","MAIN_HAND",hand));
            ins.add(new VarInsnNode(ALOAD,hasItem?7:5));
            ins.add(new MethodInsnNode(INVOKEVIRTUAL,node.name,old.name,old.desc,false));
            if (hasItem) ins.add(call(ADAPTER,"itemResult","("+result+")"+item));
            ins.add(new InsnNode(ARETURN));
            node.methods.add(method);
        }
    }

    private static void callbacks(ClassNode node) throws IOException {
        if (node.name.equals(LEGACY)) recipe(node);
        if (node.name.equals(LEGACY+"$Serializer")) serializer(node);
        if (node.name.equals(EXTRUDE+"ExtruderBlockEntity")) {
            node.interfaces.add(ADAPTER+"$Source");
            if (node.signature!=null) node.signature+=ref(ADAPTER+"$Source");
        }
        for (MethodNode m:new ArrayList<>(node.methods)) {
            if (m.desc.equals("("+TAG+"Z)V") && (m.name.equals("read") || m.name.equals("write"))) persistence(m);
            if (m.name.equals("use") && m.desc.startsWith("("+ref(MC+"world/level/block/state/BlockState")) &&
                    (m.access&(ACC_ABSTRACT|ACC_STATIC|ACC_PRIVATE))==0) use(node,m);
            if (!node.name.equals(EXTRUDE+"ExtruderBlock")) continue;
            if (m.name.equals("isPathfindable")) {
                for (AbstractInsnNode n:m.instructions.toArray())
                    if (n.getOpcode()>=0 && n.getOpcode()!=ICONST_0 && n.getOpcode()!=IRETURN)
                        throw new IOException("Position-dependent pathfinding in Forge block");
                m.desc=m.desc.replace(ref(MC+"world/level/BlockGetter")+ref(MC+"core/BlockPos"),"");
                if (m.localVariables!=null) {
                    m.localVariables.removeIf(v->v.index==2 || v.index==3);
                    for (LocalVariableNode l:m.localVariables) if (l.index>=4) l.index-=2;
                }
                if (m.parameters!=null) m.parameters.subList(1,3).clear();
            }
        }
    }

    private static final String EXTRUDER_JEI="com/oierbravo/createmechanicalextruder/compat/jei/CreateMechanicalExtruderJEI";
    private static final String CRAFTS_JEI="com/mrh0/createaddition/compat/jei/CreateAdditionJEI";

    // Modern Create categories own the erased Object -> RecipeHolder bridges.
    // Their typed callbacks operate on Recipe. Retarget the compiler-generated
    // casts of the old subclass, preserving its actual drawing and slot methods.
    private static void recipeCategory(ClassNode node) throws IOException {
        if (node.superName.equals(CREATE+"compat/jei/category/CreateRecipeCategory") ||
                node.superName.equals("com/mrh0/createaddition/compat/jei/CARecipeCategory")) {
            int count=0;
            for (MethodNode m:node.methods) if ((m.access&ACC_BRIDGE)!=0 &&
                    (m.name.equals("draw") || m.name.equals("setRecipe")) && m.desc.contains("Ljava/lang/Object;")) {
                m.desc=m.desc.replace("Ljava/lang/Object;",ref(CRAFT+"Recipe"));
                count++;
            }
            if (count!=2 && !(count==0 && (node.access&ACC_ABSTRACT)!=0))
                throw new IOException("Unexpected legacy Create category callbacks "+node.name);
        }
        if (node.name.equals(EXTRUDER_JEI) || node.name.equals(CRAFTS_JEI)) {
            boolean crafts=node.name.equals(CRAFTS_JEI);
            int count=0;
            for (MethodNode m:node.methods) for (AbstractInsnNode n:m.instructions.toArray()) {
                if (!(n instanceof MethodInsnNode)) continue;
                MethodInsnNode c=(MethodInsnNode)n;
                if (!c.owner.equals(node.name) || !c.name.equals("builder")) continue;
                if (!(c.getPrevious() instanceof LdcInsnNode)) throw new IOException("Unexpected category builder");
                LdcInsnNode recipe=(LdcInsnNode)c.getPrevious();
                if (!(recipe.cst instanceof Type)) throw new IOException("Unknown JEI recipe class");
                String name=((Type)recipe.cst).getInternalName();
                if (crafts?!CraftsRecipes.isRecipe(name):!name.equals(LEGACY))
                    throw new IOException("Unexpected JEI recipe class "+name);
                recipe.cst=Type.getObjectType(CRAFT+"RecipeHolder");
                count++;
            }
            if (count!=(crafts?3:1)) throw new IOException("Unexpected JEI category count for "+node.name);
        }
        if (node.name.equals(CRAFTS_JEI+"$CategoryBuilder")) {
            // CreateJEI.consumeTypedRecipes now supplies holders. A raw List
            // accepts them, but the original metafactory inserts a Recipe cast.
            int changed=0;
            for (MethodNode m:node.methods) for (AbstractInsnNode n:m.instructions.toArray()) {
                if (!(n instanceof InvokeDynamicInsnNode) || !m.name.startsWith("lambda$addTypedRecipes$")) continue;
                InvokeDynamicInsnNode op=(InvokeDynamicInsnNode)n;
                if (!op.name.equals("accept") || op.bsmArgs.length!=3 ||
                        !(op.bsmArgs[1] instanceof Handle)) continue;
                Handle handle=(Handle)op.bsmArgs[1];
                if (!handle.getOwner().equals("java/util/List") || !handle.getName().equals("add") ||
                        !Type.getMethodType("("+ref(CRAFT+"Recipe")+")V").equals(op.bsmArgs[2])) continue;
                op.bsmArgs[2]=Type.getMethodType("("+ref(CRAFT+"RecipeHolder")+")V");
                changed++;
            }
            if (changed!=1) throw new IOException("Unknown JEI list consumer");
        }
    }

    private static final String BUILDERS="com/tterrag/registrate/builders/";
    private static final String ITEM_BUILDER=BUILDERS+"ItemBuilder";
    private static final String ADDITION_INDEX="com/mrh0/createaddition/index/";

    // These pinned builds already generate their own complete display lists.
    // Remove only the extra Registrate SEARCH callback on their item builders.
    // Keep the mod-owned tab, its predicates and vanilla's indexing untouched.
    static boolean generatedTabItem(String owner,MethodInsnNode call) throws IOException {
        String args;
        if (owner.equals("com/oierbravo/createmechanicalextruder/register/ModBlocks") ||
                owner.equals("com/forsteri/createendertransmission/entry/TransmissionBlocks") ||
                owner.equals(PowerUpgrade.ROOT+"CPLBlocks") ||
                owner.equals(ADDITION_INDEX+"CABlocks")) {
            if (!call.owner.equals(BUILDERS+"BlockBuilder") || !call.name.equals("item")) return false;
            args=(owner.equals(ADDITION_INDEX+"CABlocks") || owner.equals(PowerUpgrade.ROOT+"CPLBlocks")) && !call.desc.startsWith("()")
                    ? "(Lcom/tterrag/registrate/util/nullness/NonNullBiFunction;)" : "()";
        } else if (owner.equals(ADDITION_INDEX+"CAItems")) {
            if (!call.owner.equals("com/simibubi/create/foundation/data/CreateRegistrate") ||
                    !call.name.equals("item")) return false;
            args="(Ljava/lang/String;Lcom/tterrag/registrate/util/nullness/NonNullFunction;)";
        } else if (owner.equals(ADDITION_INDEX+"CAFluids")) {
            if (!call.owner.equals(BUILDERS+"FluidBuilder") || !call.name.equals("bucket")) return false;
            args="()";
        } else return false;
        if (call.getOpcode()!=INVOKEVIRTUAL || call.itf || !call.desc.equals(args+ref(ITEM_BUILDER)))
            throw new IOException("Unexpected creative item builder in "+owner+": "+call.name+call.desc);
        return true;
    }

    static byte[] upgrade(byte[] input,Remapper symbols) throws IOException {
        ClassNode node=new ClassNode();
        new ClassReader(input).accept(new ClassRemapper(new ClassRemapper(node,PLATFORM),symbols),ClassReader.EXPAND_FRAMES);
        callbacks(node);
        recipeCategory(node);
        if (node.name.startsWith("com/forsteri/createendertransmission/")) TransmissionUpgrade.apply(node);
        if (node.name.startsWith("com/mrh0/createaddition/")) CraftsUpgrade.apply(node);
        if (node.name.startsWith(PowerUpgrade.ROOT)) PowerUpgrade.apply(node);
        for (MethodNode m:node.methods) for (AbstractInsnNode n:m.instructions.toArray()) {
            if (!(n instanceof MethodInsnNode)) continue;
            MethodInsnNode c=(MethodInsnNode)n;
            if (generatedTabItem(node.name,c)) {
                String key=ref(MC+"resources/ResourceKey");
                String item=ITEM_BUILDER;
                InsnList ins=new InsnList();
                ins.add(call(ADAPTER,"searchTab","()"+key));
                ins.add(new MethodInsnNode(INVOKEVIRTUAL,item,"removeTab","("+key+")"+ref(item),false));
                m.instructions.insert(c,ins);
            } else if (c.owner.equals(MC+"resources/ResourceLocation") && c.name.equals("<init>")) {
                resourceLocation(m,c);
            } else if ((c.owner.equals(LEGACY) || CraftsRecipes.isRecipe(c.owner)) && c.name.matches("assemble|getResultItem|matches")) {
                c.desc=recipeArgs(c.desc);
            } else if (((c.owner.equals(OUT) && c.name.equals("rollOutput")) ||
                    (CraftsRecipes.isRecipe(c.owner) && c.name.equals("rollResults"))) && c.desc.startsWith("()")) {
                m.instructions.insertBefore(c,new FieldInsnNode(GETSTATIC,RECIPES,"PROCESSING_RANDOM",ref(RND)));
                c.desc="("+ref(RND)+c.desc.substring(1);
            } else if (c.owner.equals(OUT) && c.name.matches("serialize|deserialize|read|write")) {
                codec(m,c);
            } else if (c.owner.equals(CRAFT+"RecipeManager") && c.name.equals("getAllRecipesFor")) {
                if (!node.name.equals(EXTRUDER_JEI))
                    m.instructions.insert(c,call(RECIPES,"values","(Ljava/util/List;)Ljava/util/List;"));
            } else if ((c.owner.equals(CRAFT+"Ingredient") && c.name.matches("fromJson|toJson|fromNetwork|toNetwork")) ||
                    (c.owner.equals(CRAFT+"ShapedRecipe") && c.name.equals("itemStackFromJson")) ||
                    (c.owner.equals(MC+"network/FriendlyByteBuf") && c.name.matches("readItem|writeItemStack|writeItem"))) {
                redirect(c,RECIPES,c.name,c.owner);
            } else if (c.owner.equals(MC+"world/level/block/LiquidBlock") && c.name.equals("getFluid")) {
                redirect(c,ADAPTER,c.name,c.owner);
            } else if (c.owner.equals(NEO+"bus/api/IEventBus") && c.name.equals("register") &&
                    c.desc.equals("(Ljava/lang/Object;)V")) {
                redirect(c,ADAPTER,c.name,c.owner);
            } else if (c.owner.equals(CONFIG) && c.name.equals("setConfig")) {
                redirect(c,ADAPTER,"loadConfig",c.owner);
            } else if (c.owner.equals(EXTRUDE+"ExtruderBlockEntity") && c.name.equals("isItemHandlerCap")) {
                redirect(c,ADAPTER,c.name,MC+"world/level/block/entity/BlockEntity");
            } else if (c.owner.equals(CREATE+"content/kinetics/base/KineticBlockEntity") && c.name.equals("getCapability")) {
                redirect(c,ADAPTER,"inherited",MC+"world/level/block/entity/BlockEntity");
            } else if (c.owner.equals(NEO+"fml/ModLoadingContext") &&
                    (c.name.equals("getModEventBus") || c.name.equals("registerConfig"))) {
                String container=NEO+"fml/ModContainer";
                if (c.name.equals("getModEventBus")) {
                    m.instructions.insertBefore(n,new MethodInsnNode(INVOKEVIRTUAL,c.owner,"getActiveContainer","()L"+container+";",false));
                    c.owner=container;
                    c.name="getEventBus";
                } else {
                    c.desc="(L"+c.owner+";"+c.desc.substring(1);
                    c.owner=ADAPTER;
                    c.setOpcode(INVOKESTATIC);
                }
            }
        }
        ClassWriter writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }
}
