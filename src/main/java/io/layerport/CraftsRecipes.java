package io.layerport;

import java.io.IOException;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Retarget the audited charging, fuel and rolling recipe implementations.
 * Keep their matching, construction, ordering and binary callbacks. */
final class CraftsRecipes implements Opcodes {
    private static final String MC="net/minecraft/";
    private static final String NEO="net/neoforged/neoforge/";
    private static final String CRAFT=MC+"world/item/crafting/";
    private static final String PROCESS="com/simibubi/create/content/processing/recipe/ProcessingRecipe";
    private static final String ROOT="com/mrh0/createaddition/";
    private static final String MODULE=ROOT+"recipe/";
    private static final String CHARGE=MODULE+"charging/ChargingRecipe";
    private static final String BURN=MODULE+"liquid_burning/LiquidBurningRecipe";
    private static final String ROLL=MODULE+"rolling/RollingRecipe";
    private static final String API="org/layerport/v121/ForgeRecipes";
    private static final String ACCESS="org/layerport/v121/ForgeAccess";
    private static final String ID="Lnet/minecraft/resources/ResourceLocation;";
    private static final String JSON="Lcom/google/gson/JsonObject;";
    private static final String BUFFER="Lnet/minecraft/network/FriendlyByteBuf;";

    static boolean isRecipe(String type) {
        return type.equals(CHARGE) || type.equals(BURN) || type.equals(ROLL);
    }

    private static String ref(String name) { return "L"+name+";"; }
    private static MethodInsnNode invoke(String owner,String name,String desc) {
        return new MethodInsnNode(INVOKEVIRTUAL,owner,name,desc,false);
    }
    private static void implement(ClassNode node,String type) {
        node.interfaces.add(type);
        if (node.signature!=null) node.signature+=ref(type);
    }
    private static void size(ClassNode node) {
        implement(node,CRAFT+"RecipeInput");
        MethodNode m=new MethodNode(ACC_PUBLIC|ACC_SYNTHETIC,"size","()I",null,null);
        m.instructions.add(new VarInsnNode(ALOAD,0));
        m.instructions.add(invoke(node.name,"getContainerSize","()I"));
        m.instructions.add(new InsnNode(IRETURN));
        node.methods.add(m);
    }
    private static void chargeIngredient(ClassNode node) {
        String ingredient=ref(CRAFT+"Ingredient");
        MethodNode m=new MethodNode(ACC_PUBLIC|ACC_SYNTHETIC,"getIngredient","()"+ingredient,null,null);
        m.instructions.add(new VarInsnNode(ALOAD,0));
        m.instructions.add(new FieldInsnNode(GETFIELD,node.name,"ingredient",ingredient));
        m.instructions.add(new InsnNode(ARETURN));
        node.methods.add(m);
    }
    private static void callback(ClassNode node,String entry,String name,String args,boolean writes) {
        String signature=writes?"("+args+ref(CRAFT+"Recipe")+")V":"("+args+")"+ref(CRAFT+"Recipe");
        String implementation=writes?"("+args+ref(ROLL)+")V":"("+args+")"+ref(ROLL);
        MethodNode m=new MethodNode(ACC_PUBLIC|ACC_BRIDGE|ACC_SYNTHETIC,entry,signature,null,null);
        for (int i=0;i<3;i++) m.instructions.add(new VarInsnNode(ALOAD,i));
        if (writes) m.instructions.add(new TypeInsnNode(CHECKCAST,ROLL));
        m.instructions.add(invoke(node.name,name,implementation));
        m.instructions.add(new InsnNode(writes?RETURN:ARETURN));
        node.methods.add(m);
    }
    private static void params(ClassNode node) throws IOException {
        if (!node.superName.equals(PROCESS+"Params")) throw new IOException("Unexpected processing parameters");
        node.fields.add(new FieldNode(ACC_PROTECTED|ACC_FINAL,"id",ID,null,null));
        node.fields.add(new FieldNode(ACC_PROTECTED,"keepHeldItem","Z",null,null));
        int count=0;
        for (MethodNode m:node.methods) if (m.name.equals("<init>"))
            for (AbstractInsnNode n:m.instructions.toArray()) if (n instanceof MethodInsnNode) {
                MethodInsnNode c=(MethodInsnNode)n;
                if (!c.name.equals("<init>") || !c.owner.equals(node.superName)) continue;
                if (!c.desc.equals("("+ID+")V")) throw new IOException("Unexpected rolling constructor "+c.desc);
                m.instructions.insertBefore(c,new InsnNode(POP));
                c.desc="()V";
                InsnList save=new InsnList();
                save.add(new VarInsnNode(ALOAD,0));
                save.add(new VarInsnNode(ALOAD,1));
                save.add(new FieldInsnNode(PUTFIELD,node.name,"id",ID));
                m.instructions.insert(c,save);
                count++;
            }
        if (count!=1) throw new IOException("Expected one rolling parameter initialization");
    }
    static void apply(ClassNode node) throws IOException {
        if (isRecipe(node.name)) {
            ForgeMethods.recipe(node);
            if (node.name.equals(CHARGE)) {
                implement(node,API+"$Charging");
                chargeIngredient(node);
            } else if (node.name.equals(BURN)) implement(node,API+"$Burning");
            else {
                implement(node,API+"$Rolling");
                if (node.signature!=null) node.signature=node.signature.replace(
                        ref(NEO+"items/wrapper/RecipeWrapper")+">;",ref(NEO+"items/wrapper/RecipeWrapper")+
                        ref(MODULE+"rolling/RollingMillRecipeParams")+">;");
            }
        } else if (node.name.equals(MODULE+"CARecipeSerializer")) implement(node,API+"$ConditionalSerializer");
        else if (node.name.equals(MODULE+"FluidRecipeWrapper")) size(node);
        else if (node.name.equals(MODULE+"rolling/RollingMillRecipeParams")) params(node);
        else if (node.name.equals(MODULE+"rolling/SequencedAssemblyRollingRecipeSerializer")) {
            if (!node.superName.equals(API+"$RollingBase")) throw new IOException("Unexpected rolling serializer");
            callback(node,"fromJson","readFromJson",ID+JSON,false);
            callback(node,"fromNetwork","readFromBuffer",ID+BUFFER,false);
            callback(node,"toNetwork","writeToBuffer",BUFFER,true);
        } else if (node.name.equals(MODULE+"conditions/HasFluidTagCondition")) {
            if (!node.interfaces.remove(NEO+"common/conditions/ICondition"))
                throw new IOException("Unexpected tag condition");
            implement(node,ACCESS+"$Condition");
        }
        for (MethodNode m:node.methods) for (AbstractInsnNode n:m.instructions.toArray()) {
            if (!(n instanceof MethodInsnNode)) continue;
            MethodInsnNode c=(MethodInsnNode)n;
            if (c.owner.equals(CRAFT+"RecipeManager") && c.name.equals("getRecipeFor")) {
                c.setOpcode(INVOKESTATIC);
                c.desc="("+ref(c.owner)+c.desc.substring(1).replace(ref(MC+"world/Container"),ref(CRAFT+"RecipeInput"));
                c.name="find";
                c.owner=API;
            } else if (c.owner.equals(NEO+"items/wrapper/RecipeWrapper") && c.name.equals("<init>")) {
                c.desc=c.desc.replace(ref(NEO+"items/IItemHandlerModifiable"),ref(NEO+"items/IItemHandler"));
            } else if (c.owner.equals(API+"$RollingBase") && c.name.equals("<init>")) {
                c.desc=c.desc.replace(ref(PROCESS+"$Factory"),"Ljava/lang/Object;");
            } else if (c.owner.equals(API+"$RollingBase") && c.name.equals("writeToJson")) {
                c.desc=c.desc.replace(ref(PROCESS),ref(CRAFT+"Recipe"));
            } else if (c.owner.equals(API+"$FluidIngredient") && c.name.matches("write|read")) {
                c.name+="Fuel";
            } else if (c.name.equals("containedFluidTooltip") && c.desc.contains(ref(ACCESS+"$Lazy"))) {
                String handler=NEO+"fluids/capability/IFluidHandler";
                m.instructions.insertBefore(c,new InsnNode(ACONST_NULL));
                m.instructions.insertBefore(c,invoke(ACCESS+"$Lazy","orElse","(Ljava/lang/Object;)Ljava/lang/Object;"));
                m.instructions.insertBefore(c,new TypeInsnNode(CHECKCAST,handler));
                c.desc=c.desc.replace(ref(ACCESS+"$Lazy"),ref(handler));
            } else if (c.name.equals("addFluidSlot") && c.desc.contains(ref(API+"$FluidIngredient"))) {
                String sized=ref(NEO+"fluids/crafting/SizedFluidIngredient");
                m.instructions.insertBefore(c,invoke(API+"$FluidIngredient","sized","()"+sized));
                c.desc=c.desc.replace(ref(API+"$FluidIngredient"),sized);
            } else if (c.owner.equals(ACCESS) && c.name.equals("register") && node.name.equals(ROOT+"index/CARecipes")) {
                String bus=ref("net/neoforged/bus/api/IEventBus");
                if (!m.desc.equals("("+bus+")V")) throw new IOException("Missing recipe registration bus");
                m.instructions.insertBefore(c,new VarInsnNode(ALOAD,0));
                c.name="fluidCondition";
                c.desc=c.desc.replace(")",bus+")");
            }
        }
    }
}
