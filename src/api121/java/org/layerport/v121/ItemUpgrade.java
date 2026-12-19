package org.layerport.v121;

import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import com.google.gson.JsonObject;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.TagParser;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.datafix.fixes.References;

/** Convert a legacy stack at the game data version of the input pack. */
public final class ItemUpgrade {
    private ItemUpgrade() {}

    private static void flag(JsonObject object,String field) {
        if (!object.has(field) || object.get(field).getAsJsonPrimitive().isBoolean()) return;
        int value=object.get(field).getAsInt();
        if (value!=0 && value!=1) throw new IllegalStateException("Invalid flag "+field+"="+value);
        object.addProperty(field,value==1);
    }

    public static String components(String id,String tag,int sourceVersion) throws Exception {
        id=net.minecraft.resources.ResourceLocation.parse(id).toString();
        CompoundTag root=new CompoundTag();
        root.putString("id",id);
        root.putByte("Count",(byte)1);
        root.put("tag",TagParser.parseTag(tag));
        var item=DataFixers.getDataFixer().update(References.ITEM_STACK,new Dynamic<>(NbtOps.INSTANCE,root),
                sourceVersion,SharedConstants.getCurrentVersion().getDataVersion().getVersion()).convert(JsonOps.INSTANCE)
                .getValue().getAsJsonObject();
        if (!id.equals(item.get("id").getAsString()) || item.has("tag") || !item.has("components"))
            throw new IllegalStateException("Item migration could not preserve "+id+" content "+item);
        // NBT stores booleans as bytes. Dynamic.convert cannot distinguish
        // them from numeric fields. Coerce only the corresponding codec keys.
        JsonObject components=item.getAsJsonObject("components");
        for (String idKey:components.keySet()) {
            if (!components.get(idKey).isJsonObject() || idKey.equals("minecraft:custom_data")) continue;
            JsonObject component=components.getAsJsonObject(idKey);
            flag(component,"show_in_tooltip");
            if (idKey.equals("minecraft:tooltip_display")) flag(component,"hide_tooltip");
            if (idKey.equals("minecraft:fireworks") && component.has("explosions")) {
                for (var entry:component.getAsJsonArray("explosions")) {
                    flag(entry.getAsJsonObject(),"has_trail");
                    flag(entry.getAsJsonObject(),"has_twinkle");
                }
            }
        }
        return components.toString();
    }
}
