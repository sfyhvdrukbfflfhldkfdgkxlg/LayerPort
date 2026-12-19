package org.layerport.v121;

import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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

    /** A pack-48 set_components payload is already JSON. In particular it is
     * not the legacy item tag used by set_nbt, nor a complete saved stack.
     * Give the game its enclosing item id so that the correct item-specific
     * fixes run, and return only the patch this loot function should apply. */
    public static String patch(String id,String components,int sourceVersion) {
        id=net.minecraft.resources.ResourceLocation.parse(id).toString();
        JsonObject stack=new JsonObject();
        stack.addProperty("id",id);
        stack.addProperty("count",1);
        stack.add("components",JsonParser.parseString(components).getAsJsonObject());
        var migrated=DataFixers.getDataFixer().update(References.ITEM_STACK,new Dynamic<>(JsonOps.INSTANCE,stack),
                sourceVersion,SharedConstants.getCurrentVersion().getDataVersion().getVersion())
                .getValue().getAsJsonObject();
        if (!migrated.has("components") || !migrated.get("components").isJsonObject() ||
                (migrated.getAsJsonObject("components").size()==0 && stack.getAsJsonObject("components").size()!=0))
            throw new IllegalStateException("No components after migration for "+id);
        return migrated.getAsJsonObject("components").toString();
    }

    public static String summon(String id,String data,int sourceVersion) throws Exception {
        CompoundTag root=TagParser.parseTag(data);
        if (root.contains("id") || root.contains("equipment"))
            throw new IllegalArgumentException("Conflicting id or equipment in summon data");
        root.putString("id",net.minecraft.resources.ResourceLocation.parse(id).toString());
        var original=new Dynamic<>(NbtOps.INSTANCE,root);
        var entity=DataFixers.getDataFixer().update(References.ENTITY,original,
                sourceVersion,SharedConstants.getCurrentVersion().getDataVersion().getVersion());
        // The 26.1.2 data fixer keeps the two obsolete lists as well as
        // equipment. Check each occupied slot before dropping either list.
        var equipment=entity.get("equipment").result().orElseThrow(
                ()->new IllegalStateException("Unable to migrate summoned entity equipment for "+id));
        for (String field:new String[]{"HandItems","ArmorItems"}) {
            if (!root.contains(field)) continue;
            String[] slots=field.equals("HandItems")?new String[]{"mainhand","offhand"}:
                    new String[]{"feet","legs","chest","head"};
            var entries=original.get(field).asStreamOpt().getOrThrow().toList();
            if (entries.size()>slots.length) throw new IllegalArgumentException("Extra slots in "+field);
            for (int i=0;i<entries.size();i++) {
                var before=entries.get(i);
                if (before.get("id").result().isEmpty()) {
                    if (before.getMapValues().getOrThrow().isEmpty()) continue;
                    throw new IllegalArgumentException("Malformed slot in "+field);
                }
                String expected=net.minecraft.resources.ResourceLocation.parse(before.get("id").asString("")).toString();
                var now=equipment.get(slots[i]).result().orElseThrow();
                if (!expected.equals(now.get("id").asString("")))
                    throw new IllegalStateException("Unexpected item after migration in "+slots[i]);
                if (now.get("Count").result().isPresent()) {
                    int count=now.get("Count").asInt(-1);
                    if (count<1 || count>99 || now.get("count").result().isPresent())
                        throw new IllegalArgumentException("Ambiguous stack count in "+slots[i]);
                    now=now.remove("Count").set("count",now.createInt(count));
                    equipment=equipment.set(slots[i],now);
                }
            }
        }
        return entity.set("equipment",equipment).remove("HandItems").remove("ArmorItems")
                .remove("id").getValue().toString();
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
