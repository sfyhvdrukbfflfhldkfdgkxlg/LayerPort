package io.layerport;

import java.io.IOException;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Create Ender Transmission 2.1.1. Retain the original channel maps, machine
 * callbacks, packet settings, filters and configuration recipe condition. */
final class TransmissionUpgrade implements Opcodes {
    private static final String MOD="com/forsteri/createendertransmission/";
    private static final String MC="net/minecraft/";
    private static final String NEO="net/neoforged/neoforge/";
    private static final String CORE="org/layerport/v121/";
    private static final String ACCESS=CORE+"ForgeAccess";
    private static final String STORAGE=CORE+"ForgeStorage";
    private static final String CONFIG=CORE+"ForgeNetwork$Configuration";
    private static final String CONFIG_BASE="com/simibubi/create/foundation/networking/BlockEntityConfigurationPacket";
    private static final String BE="com/simibubi/create/foundation/blockEntity/SyncedBlockEntity";
    private static final String PLAYER=MC+"server/level/ServerPlayer";
    private static final String BUFFER=MC+"network/FriendlyByteBuf";
    private static final String POSITION=MC+"core/BlockPos";
    private static final String FLUID=NEO+"fluids/FluidStack";
    private static final String SERIAL=NEO+"common/util/INBTSerializable";
    private static final String PROVIDER=MC+"core/HolderLookup$Provider";
    private static final String TAG="Lnet/minecraft/nbt/Tag;";
    private static final String COMPOUND="Lnet/minecraft/nbt/CompoundTag;";
    private static String ref(String name) { return "L"+name+";"; }
    private static MethodInsnNode virtual(String owner,String name,String desc) {
        return new MethodInsnNode(INVOKEVIRTUAL,owner,name,desc,false);
    }

    private static void implement(ClassNode node,String type) {
        node.interfaces.add(type);
        if (node.signature!=null) node.signature+=ref(type);
    }

    private static void statik(MethodInsnNode c,String owner,String name,String receiver) {
        c.setOpcode(INVOKESTATIC);
        c.itf=false;
        c.owner=owner;
        c.name=name;
        c.desc="("+ref(receiver)+c.desc.substring(1);
    }

    private static void insertLookup(MethodNode m,int slot) throws IOException {
        if (m.signature!=null || (m.access&ACC_STATIC)!=0 || slot<1)
            throw new IOException("Unexpected storage method "+m.name+m.desc);
        m.maxLocals++;
        if (m.parameters!=null) m.parameters.add(slot-1,new ParameterNode("registries",ACC_SYNTHETIC));
        if (m.localVariables!=null)
            for (LocalVariableNode l:m.localVariables) if (l.index>=slot) l.index++;
        for (AbstractInsnNode n:m.instructions.toArray()) {
            if (n instanceof VarInsnNode && ((VarInsnNode)n).var>=slot) ((VarInsnNode)n).var++;
            if (n instanceof IincInsnNode && ((IincInsnNode)n).var>=slot) ((IincInsnNode)n).var++;
            if (n instanceof FrameNode) {
                FrameNode frame=(FrameNode)n;
                if (frame.type!=F_NEW || frame.local.size()<slot) throw new IOException("Unrecognized Forge storage frame");
                frame.local.add(slot,PROVIDER);
            }
        }
        m.desc=slot==2?m.desc.replace(")",ref(PROVIDER)+")"):"("+ref(PROVIDER)+m.desc.substring(1);
    }

    private static void beforeArgument(MethodNode method,MethodInsnNode call,int slot,boolean swap) {
        method.instructions.insertBefore(call,new VarInsnNode(ALOAD,slot));
        if (swap) method.instructions.insertBefore(call,new InsnNode(SWAP));
        call.desc="("+ref(PROVIDER)+call.desc.substring(1);
    }

    private static void saved(MethodNode m,MethodInsnNode c,boolean save,boolean inventory) throws IOException {
        if (c.owner.equals(MOD+"blocks/MatterWorldSavedData") && c.name.equals("setDirty") && c.desc.equals("()V")) {
            statik(c,STORAGE,"markChanged",MC+"world/level/saveddata/SavedData");
        } else if (c.owner.equals(SERIAL) && c.name.equals("serializeNBT")) {
            if (!save) throw new IOException("No registry provider in "+m.name);
            beforeArgument(m,c,2,false);
        } else if (c.owner.equals(SERIAL) && c.name.equals("deserializeNBT")) {
            statik(c,STORAGE,"loadInventory",SERIAL);
        } else if (c.owner.equals(MC+"world/level/storage/DimensionDataStorage") && c.name.equals("computeIfAbsent")) {
            statik(c,STORAGE,c.name,c.owner);
        } else if (inventory) {
            if (c.name.equals("serializeNBT")) beforeArgument(m,c,1,false);
            if (c.name.equals("deserializeNBT") || c.name.equals("writeToNBT")) beforeArgument(m,c,1,true);
            if (c.owner.equals(FLUID) && c.name.equals("loadFluidStackFromNBT")) {
                beforeArgument(m,c,1,true);
                c.owner=STORAGE;
                c.name="loadFluid";
            }
        }
    }

    private static void configuration(ClassNode node) throws IOException {
        if (!node.superName.equals(CONFIG_BASE)) throw new IOException("Unexpected packet superclass");
        implement(node,CONFIG);
        // Create's server payload hierarchy also supplies type(). Emit a
        // concrete implementation to disambiguate the unrelated interfaces.
        String payload=MC+"network/protocol/common/custom/CustomPacketPayload";
        MethodNode type=new MethodNode(ACC_PUBLIC|ACC_SYNTHETIC,"type","()"+ref(payload+"$Type"),null,null);
        type.instructions.add(new VarInsnNode(ALOAD,0));
        type.instructions.add(new MethodInsnNode(INVOKESTATIC,CORE+"ForgeNetwork","typeOf",
                "("+ref(payload)+")"+ref(payload+"$Type"),false));
        type.instructions.add(new InsnNode(ARETURN));
        node.methods.add(type);
        // Emit the old writing convention and use the new Create range/permission
        // checks before delegating settings to the original typed implementation.
        MethodNode write=new MethodNode(ACC_PUBLIC|ACC_SYNTHETIC,"write","("+ref(BUFFER)+")V",null,null);
        InsnList ins=write.instructions;
        ins.add(new VarInsnNode(ALOAD,1));
        ins.add(new VarInsnNode(ALOAD,0));
        ins.add(new FieldInsnNode(GETFIELD,CONFIG_BASE,"pos",ref(POSITION)));
        ins.add(virtual(BUFFER,"writeBlockPos","("+ref(POSITION)+")"+ref(BUFFER)));
        ins.add(new InsnNode(POP));
        ins.add(new VarInsnNode(ALOAD,0));
        ins.add(new VarInsnNode(ALOAD,1));
        ins.add(virtual(node.name,"writeSettings",write.desc));
        ins.add(new InsnNode(RETURN));
        node.methods.add(write);
        MethodNode apply=new MethodNode(ACC_PROTECTED|ACC_SYNTHETIC,"applySettings","("+ref(PLAYER)+ref(BE)+")V",null,null);
        ins=apply.instructions;
        LabelNode end=new LabelNode();
        ins.add(new VarInsnNode(ALOAD,2));
        ins.add(new TypeInsnNode(INSTANCEOF,MOD+"transmitUtil/ITransmitter"));
        ins.add(new JumpInsnNode(IFEQ,end));
        ins.add(new VarInsnNode(ALOAD,0));
        ins.add(new VarInsnNode(ALOAD,2));
        ins.add(virtual(node.name,"applySettings","("+ref(BE)+")V"));
        ins.add(end);
        ins.add(new FrameNode(F_NEW,3,new Object[]{node.name,PLAYER,BE},0,null));
        ins.add(new InsnNode(RETURN));
        node.methods.add(apply);
    }

    private static void packetConstructor(MethodNode m,MethodInsnNode ctor) {
        m.instructions.insertBefore(ctor,virtual(BUFFER,"readBlockPos","()"+ref(POSITION)));
        ctor.desc="("+ref(POSITION)+")V";
        InsnList read=new InsnList();
        read.add(new VarInsnNode(ALOAD,0));
        read.add(new VarInsnNode(ALOAD,1));
        read.add(virtual(MOD+"transmitUtil/ConfigureTransmitterPacket","readSettings","("+ref(BUFFER)+")V"));
        read.add(new VarInsnNode(ALOAD,0));
        read.add(new FieldInsnNode(GETFIELD,MOD+"transmitUtil/ConfigureTransmitterPacket","channel","I"));
        read.add(new MethodInsnNode(INVOKESTATIC,CORE+"ForgeNetwork","checkChannel","(I)V",false));
        m.instructions.insert(ctor,read);
    }

    private static void fluidConstructor(MethodInsnNode c) throws IOException {
        MethodInsnNode source=null, components=null;
        for (AbstractInsnNode n=c.getPrevious();n!=null;n=n.getPrevious()) {
            if (n.getOpcode()==NEW || n instanceof FrameNode || n instanceof JumpInsnNode) break;
            if (!(n instanceof MethodInsnNode)) continue;
            MethodInsnNode call=(MethodInsnNode)n;
            if (call.owner.equals(FLUID) && call.name.equals("getFluid")) source=call;
            if (call.owner.equals(FLUID) && call.name.equals("getTag")) components=call;
        }
        if (source==null || components==null) throw new IOException("Unsupported legacy fluid copy");
        String holder=ref(MC+"core/Holder"), patch=ref(MC+"core/component/DataComponentPatch");
        source.name="getFluidHolder";
        source.desc="()"+holder;
        components.name="getComponentsPatch";
        components.desc="()"+patch;
        c.desc="("+holder+"I"+patch+")V";
    }

    private static void session(ClassNode node) {
        implement(node,STORAGE+"$Session");
        MethodNode clear=new MethodNode(ACC_PUBLIC|ACC_SYNTHETIC,"layerport$releaseChannels","()V",null,null);
        for (String part:new String[]{"ITEM","FLUID","ENERGY"}) {
            String owner=MOD+"blocks/"+(part.equals("ENERGY")?"energyTransmitter/EnergyNetwork":"MatterTransmitterNetwork");
            clear.instructions.add(new FieldInsnNode(GETSTATIC,owner,part,ref(owner)));
            clear.instructions.add(new FieldInsnNode(GETFIELD,owner,"channels","Ljava/util/List;"));
            clear.instructions.add(new MethodInsnNode(INVOKESTATIC,STORAGE,"clearChannels","(Ljava/util/List;)V",false));
        }
        clear.instructions.add(new InsnNode(ACONST_NULL));
        clear.instructions.add(new FieldInsnNode(PUTSTATIC,node.name,"savedData",ref(MOD+"blocks/MatterWorldSavedData")));
        clear.instructions.add(new InsnNode(RETURN));
        node.methods.add(clear);
    }

    static void apply(ClassNode node) throws IOException {
        if (node.name.equals(MOD+"CreateEnderTransmission")) session(node);
        if (node.name.equals(MOD+"blocks/AbstractMatterTransmitterBlockEntity")) implement(node,ACCESS+"$Source");
        if (node.name.equals(MOD+"entry/ChunkLoaderRecipeCondition")) {
            if (!node.interfaces.remove(NEO+"common/conditions/ICondition"))
                throw new IOException("Missing recipe condition");
            implement(node,ACCESS+"$Condition");
        }
        if (node.name.equals(MOD+"transmitUtil/ConfigureTransmitterPacket")) configuration(node);
        for (MethodNode m:node.methods) {
            boolean save=m.name.equals("save") && node.name.endsWith("/MatterWorldSavedData");
            boolean inventory=m.name.equals("serializeNBT") || m.name.equals("deserializeNBT");
            if (save || inventory) insertLookup(m,save?2:1);
            for (AbstractInsnNode n:m.instructions.toArray()) {
                if (n instanceof FieldInsnNode) {
                    FieldInsnNode f=(FieldInsnNode)n;
                    if (f.owner.equals(MC+"core/registries/Registries") && f.name.equals("RECIPE_SERIALIZER")
                            && m.name.equals("registerRecipeSerializers")) {
                        f.owner=NEO+"registries/NeoForgeRegistries$Keys";
                        f.name="CONDITION_CODECS";
                    } else if (f.owner.equals(NEO+"items/wrapper/EmptyHandler") && f.name.equals("INSTANCE")) {
                        f.owner=NEO+"fluids/capability/templates/EmptyFluidHandler";
                        f.desc=ref(f.owner);
                    }
                }
                if (!(n instanceof MethodInsnNode)) continue;
                MethodInsnNode c=(MethodInsnNode)n;
                saved(m,c,save,inventory);
                if (c.owner.equals(MC+"server/level/ServerLevel") && c.name.equals("setChunkForced") && c.desc.equals("(IIZ)Z")) {
                    String block=MOD+"blocks/chunkLoader/LoaderBlock";
                    InsnList owner=new InsnList();
                    if (node.name.equals(block+"Entity") && m.name.equals("tick")) {
                        owner.add(new VarInsnNode(ALOAD,0));
                        owner.add(virtual(node.name,"getBlockPos","()"+ref(POSITION)));
                    } else if (node.name.equals(block) && m.name.equals("onRemove")) {
                        owner.add(new VarInsnNode(ALOAD,3));
                    } else throw new IOException("Missing chunk ticket owner "+node.name+"."+m.name);
                    m.instructions.insertBefore(c,owner);
                    c.desc="(IIZ"+ref(POSITION)+")Z";
                    statik(c,CORE+"ForgeChunks","force",c.owner);
                }
                if (c.owner.equals(CONFIG)) {
                    c.setOpcode(INVOKEINTERFACE);
                    c.itf=true;
                } else if (c.owner.equals(CONFIG_BASE) && c.name.equals("<init>") && c.desc.equals("("+ref(BUFFER)+")V")) {
                    packetConstructor(m,c);
                } else if (c.owner.equals(BUFFER) && c.name.equals("writeNbt")) {
                    c.desc=c.desc.replace(COMPOUND,TAG);
                } else if (c.owner.equals(MC+"resources/ResourceLocation") && c.name.equals("of")) {
                    c.name="bySeparator";
                } else if (c.owner.equals(FLUID) && c.name.equals("isFluidEqual")) {
                    statik(c,FLUID,"isSameFluidSameComponents",FLUID);
                } else if (c.owner.equals(FLUID) && c.name.equals("<init>") && c.desc.contains(COMPOUND)) {
                    fluidConstructor(c);
                } else if (c.name.equals("isItemHandlerCap") || c.name.equals("isFluidHandlerCap")) {
                    statik(c,ACCESS,c.name,MC+"world/level/block/entity/BlockEntity");
                }
            }
        }
    }
}
