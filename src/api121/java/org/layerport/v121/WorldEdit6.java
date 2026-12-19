package org.layerport.v121;

import io.layerport.EditEngine;
import io.layerport.EditEngine.Pos;
import java.util.*;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import static com.mojang.brigadier.arguments.IntegerArgumentType.*;
import static com.mojang.brigadier.arguments.StringArgumentType.*;
import net.minecraft.commands.CommandSourceStack;
import static net.minecraft.commands.Commands.*;
import static net.minecraft.commands.arguments.coordinates.BlockPosArgument.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import com.mojang.brigadier.CommandDispatcher;

/**
 * WorldEdit 6's platform-neutral EditSession, history, regions and patterns on
 * a 1.21.1 ServerLevel. The original engine is resolved from the user's JAR.
 * Changes are collected first. Never flatten a block entity or guess metadata.
 */
public final class WorldEdit6 {
    private final Map<Integer,BlockState> states=new HashMap<>();
    private final Map<BlockState,Integer> ids=new IdentityHashMap<>();
    private final EditEngine editor;

    public WorldEdit6() throws Exception {
        editor=new EditEngine(WorldEdit6.class.getClassLoader());
        for (var entry:EditEngine.TYPES.entrySet()) {
            var key=ResourceLocation.withDefaultNamespace(entry.getValue());
            var state=BuiltInRegistries.BLOCK.getOptional(key).orElseThrow().defaultBlockState();
            if (state.hasBlockEntity() || ids.put(state,entry.getKey())!=null)
                throw new IllegalStateException("Ambiguous block "+key);
            states.put(entry.getKey(),state);
        }
    }

    private static Pos pos(BlockPos p) { return new Pos(p.getX(),p.getY(),p.getZ()); }
    private static BlockPos blockPosOf(Pos p) { return new BlockPos(p.x,p.y,p.z); }

    private final class Access implements EditEngine.Target {
        private final ServerLevel level;
        Access(ServerLevel level) {
            if (!level.getServer().isSameThread()) throw new IllegalStateException("Server thread required");
            this.level=level;
        }
        @Override public Object world() { return level; }
        @Override public String name() { return level.dimension().location().toString(); }
        @Override public int maxY() { return level.getMaxBuildHeight()-1; }
        @Override public void check(Pos p) {
            BlockPos pos=blockPosOf(p);
            if (level.isOutsideBuildHeight(pos) || !level.getWorldBorder().isWithinBounds(pos) ||
                    !level.getChunkSource().hasChunk(p.x>>4,p.z>>4))
                throw new IllegalArgumentException("Unloaded or out-of-range "+pos);
        }
        @Override public int read(Pos p) {
            BlockState current=level.getBlockState(blockPosOf(p));
            Integer old=ids.get(current);
            if (old==null || current.hasBlockEntity()) throw new IllegalArgumentException("Protected block "+current+" at "+p);
            return old;
        }
        @Override public boolean write(Pos p,int id) {
            return level.setBlock(blockPosOf(p),states.get(id),3);
        }
    }

    private int execute(CommandContext<CommandSourceStack> context,String op) throws CommandSyntaxException {
        var source=context.getSource();
        String key=source.getEntity()==null ? "sender:"+source.getTextName() : "entity:"+source.getEntity().getStringUUID();
        try {
            var target=new Access(source.getLevel());
            boolean history=op.equals("undo") || op.equals("redo");
            boolean sphere=op.endsWith("sphere");
            int count=editor.execute(target,key,op,
                    history?null:pos(getLoadedBlockPos(context,sphere?"at":"from")),
                    history || sphere?null:pos(getLoadedBlockPos(context,"to")),
                    history?null:getString(context,"material"),
                    op.equals("replace")?getString(context,"old"):null,
                    sphere?getInteger(context,"radius"):0);
            source.sendSuccess(() -> Component.literal("WorldEdit6 changed="+count+" op="+op),true);
            return count;
        } catch (CommandSyntaxException ex) {
            throw ex;
        } catch (Exception ex) {
            source.sendFailure(Component.literal("WorldEdit6 refused "+EditEngine.cause(ex)));
            return 0;
        }
    }

    public void commands(CommandDispatcher<CommandSourceStack> dispatcher) {
        var root=literal("we6").requires(s -> s.hasPermission(2));
        for (String action : List.of("sphere","hsphere")) root.then(literal(action)
                .then(argument("material",word()).then(argument("radius",integer(1,14))
                .then(argument("at",blockPos()).executes(c -> execute(c,action))))));
        root.then(literal("set").then(argument("from",blockPos()).then(argument("to",blockPos())
                .then(argument("material",word()).executes(c -> execute(c,"set"))))));
        root.then(literal("replace").then(argument("from",blockPos()).then(argument("to",blockPos())
                .then(argument("old",word()).then(argument("material",word()).executes(c -> execute(c,"replace")))))));
        for (String action : List.of("undo","redo"))
            root.then(literal(action).executes(c -> execute(c,action)));
        if (dispatcher.getRoot().getChild("we6")!=null)
            throw new IllegalStateException("Command we6 already bound");
        dispatcher.register(root);
    }

    void clear() { editor.clear(); }
}
