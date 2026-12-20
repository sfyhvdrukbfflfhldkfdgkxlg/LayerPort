package io.layerport;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.jar.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.*;

/** Named 1.21.1 API image. Translate only builds for which the registration,
 * serialization, configuration and game callbacks have been reviewed. */
final class ForgeUpgrade {
    private static final String CREATE="ef87fe5709f1ba1f5b8bb20a2925b5afb4669e178fd6d8bf10c167759eefe37a";
    private static final String EXTRUDER="5e7e84a46c136e6f9b742e68b77407ce59257e4658017eaf8702aad6d43893e4";
    private static final String ENDER="f70e2a8f1170fe87d212588ccf5a96d2a2aa21d6c01f5d584c53b226203bc57e";
    private static final String CRAFTS="9bf3ae15d86ec95d128542caf10e4b5498e49ca02f725b9302d6daecd5eae1db";
    private static final String POWER="749b9cf51715f3db110f026db3fb2d004a4dc6b5301691ae53b8196a5dff6766";
    static void select(Mod m) {
        if (!m.named121 || m.kind!=Mod.Kind.FORGE || !"1.20.1".equals(m.source) || !m.errors.isEmpty()) return;
        if ("create_mechanical_extruder".equals(m.id) && EXTRUDER.equals(m.sha256) &&
                m.classes.contains("com.oierbravo.createmechanicalextruder.CreateMechanicalExtruder")) {
            m.forgeAdapter="extruder20";
            m.notes.add("1.20.1 Forge 机械挤出机，原声明与原依赖按 Forge 47 解析，使用 1.21.1 游戏接口进行二进制和配方迁移");
        }
        if ("createendertransmission".equals(m.id) && ENDER.equals(m.sha256) &&
                m.classes.contains("com.forsteri.createendertransmission.CreateEnderTransmission")) {
            m.forgeAdapter="ender20";
            m.notes.add("1.20.1 Forge 末影传动，使用 1.21.1 机械动力注册表、库存、流体和网络接口");
        }
        if ("createaddition".equals(m.id) && CRAFTS.equals(m.sha256) &&
                m.classes.contains("com.mrh0.createaddition.CreateAddition")) {
            m.forgeAdapter="crafts20";
            m.notes.add("1.20.1 Forge 工艺与附加，使用 1.21.1 机械动力、能量、流体、配方和网络接口");
        }
        if ("create_power_loader".equals(m.id) && POWER.equals(m.sha256) &&
                m.classes.contains("com.hlysine.create_power_loader.CreatePowerLoader")) {
            m.forgeAdapter="power20";
            m.notes.add("1.20.1 Forge 动力区块加载器，由目标游戏按模组和所有者保存区块票，原模组负责重启校验");
        }
    }

    static void audit(Mod m,GameLoader loader,boolean client) throws Exception {
        LinkAudit audit=new LinkAudit(loader,true).forgeUpgrade(client);
        for (String name:m.classes) audit.inspect(m,loader.read(name));
        m.notes.add("Forge 对照目标游戏、NeoForge 和机械动力接口检查 "+m.classes.size()+" 个类");
        int blocking=0;
        for (String risk:m.linkRisks) if (!outOfScope(m,risk)) blocking++;
        if (blocking!=m.linkRisks.size())
            m.notes.add("保留 "+(m.linkRisks.size()-blocking)+" 条仅涉及离线数据生成和未安装的 KubeJS 的链接诊断，未提供这两项功能");
        if (blocking!=0) m.errors.add("Forge 适配仍有 "+blocking+" 项运行时符号未核实");
    }

    // Keep diagnostics for the original authoring tools. These call sites are not
    // game callbacks. Only this audited artifact and these owner/site pairs qualify.
    private static boolean outOfScope(Mod m,String risk) {
        if (!EXTRUDER.equals(m.sha256)) return false;
        String base="com/oierbravo/createmechanicalextruder/";
        String kube=base+"compat/kubejs/ExtrudingRecipeSchema$ExtrudingRecipe";
        if (risk.startsWith("缺成员 "+kube+".setValue(Ldev/latvian/mods/kubejs/recipe/RecipeKey;"))
            for (String method:Arrays.asList("withCatalyst","minHeight","maxHeight","minSpeed"))
                if (risk.endsWith(" ← "+kube+"."+method)) return true;
        if (risk.endsWith(" ← "+base+"foundation/data/ExtrudingRecipeGen.<init>"))
            return risk.startsWith("缺成员 net/minecraft/data/recipes/RecipeProvider.<init>(Lnet/minecraft/data/PackOutput;)V ");
        if (!risk.endsWith(" ← "+base+"register/ModBlocks.lambda$static$2")) return false;
        return risk.startsWith("缺成员 com/tterrag/registrate/providers/RegistrateRecipeProvider.has(Lnet/minecraft/tags/TagKey;") ||
                risk.startsWith("缺成员 net/minecraft/data/recipes/ShapedRecipeBuilder.unlockedBy(Ljava/lang/String;Lnet/minecraft/advancements/CriterionTriggerInstance;") ||
                risk.startsWith("缺成员 net/minecraft/data/recipes/ShapedRecipeBuilder.save(Ljava/util/function/Consumer;");
    }

    private static JsonObject object(byte[] raw) throws IOException {
        return JsonParser.parseString(IO.utf8(raw)).getAsJsonObject();
    }

    static byte[] resource(String key,byte[] content) throws IOException {
        return resource(key,content,false);
    }

    static byte[] resource(String key,byte[] content,boolean crafts) throws IOException {
        if (key.equals("pack.mcmeta")) {
            JsonObject root=object(content);
            JsonObject pack=root.getAsJsonObject("pack");
            if (pack.get("pack_format").getAsInt()!=(crafts?6:15)) throw new IOException("Unexpected source pack format");
            pack.addProperty("pack_format",34);
            JsonObject range=new JsonObject();
            range.addProperty("min_inclusive",34);
            range.addProperty("max_inclusive",48);
            pack.add("supported_formats",range);
            return root.toString().getBytes(StandardCharsets.UTF_8);
        }
        if (!key.startsWith("data/") || !key.endsWith(".json")) return content;
        String[] parts=key.split("/",4);
        if (parts.length!=4) throw new IOException(key);
        JsonObject row=object(content);
        if ("recipes".equals(parts[2]) && "create:mechanical_crafting".equals(row.get("type").getAsString())) {
            // Create 6.0.8 uses GsonHelper.getAsBoolean(..., true). 6.0.10's
            // MapCodec instead requires the snake-case flag even when omitted.
            JsonElement flag=row.remove("acceptMirrored");
            if (row.has("accept_mirrored") || (flag!=null &&
                    (!flag.isJsonPrimitive() || !flag.getAsJsonPrimitive().isBoolean())))
                throw new IOException("Ambiguous or invalid mechanical mirror flag "+key);
            row.addProperty("accept_mirrored",flag==null || flag.getAsBoolean());
        }
        if (crafts) CraftsResources.apply(parts,row);
        else if ("recipes".equals(parts[2])) {
            String type=row.get("type").getAsString();
            if ("minecraft:crafting_shaped".equals(type) || "create:mechanical_crafting".equals(type)) {
                JsonObject result=row.getAsJsonObject("result");
                if (!result.has("item") || result.has("id")) throw new IOException("Invalid legacy result "+key);
                result.add("id",result.remove("item"));
                if (row.has("conditions")) {
                    if (!key.equals("data/createendertransmission/recipes/chunk_loader.json"))
                        throw new IOException("Unexpected conditional recipe "+key);
                    JsonArray conditions=row.remove("conditions").getAsJsonArray();
                    if (conditions.size()!=1 || !"createendertransmission:allow_chunk_loader".equals(
                            conditions.get(0).getAsJsonObject().get("type").getAsString()))
                        throw new IOException("Unexpected conditional recipe "+key);
                    row.add("neoforge:conditions",conditions);
                }
                for (JsonElement v:row.getAsJsonObject("key").asMap().values()) {
                    JsonObject part=v.getAsJsonObject();
                    if (part.has("tag") && "forge:glass".equals(part.get("tag").getAsString()))
                        part.addProperty("tag","c:glass_blocks");
                }
            } else if ("create_mechanical_extruder:extruding".equals(type)) {
                if (row.has("layerport_recipe_id")) throw new IOException(key);
                row.addProperty("layerport_recipe_id",parts[1]+":"+parts[3].substring(0,parts[3].length()-5));
            } else throw new IOException("Unmigrated Forge recipe "+key);
        } else if ("advancements".equals(parts[2])) {
            for (JsonElement criterion:row.getAsJsonObject("criteria").asMap().values()) {
                JsonObject c=criterion.getAsJsonObject();
                if (!"minecraft:inventory_changed".equals(c.get("trigger").getAsString())) continue;
                for (JsonElement item:c.getAsJsonObject("conditions").getAsJsonArray("items")) {
                    JsonObject rule=item.getAsJsonObject();
                    if (!rule.has("tag")) continue;
                    if (rule.has("items")) throw new IOException("Tag intersection needs a dedicated predicate "+key);
                    rule.addProperty("items","#"+rule.remove("tag").getAsString());
                }
            }
        }
        return row.toString().getBytes(StandardCharsets.UTF_8);
    }

    static String target(String key) {
        if (!key.startsWith("data/")) return key;
        return key.replaceFirst("^(data/[^/]+/)(recipe|advancement|loot_table)s/","$1$2/")
                .replaceFirst("^(data/[^/]+/tags/)(block|item|fluid|entity_type)s/","$1$2/");
    }

    static byte[] translate(Mod mod,Plan plan,Symbols symbols) throws IOException {
        if (EXTRUDER.equals(mod.sha256) && plan.byId.containsKey("kubejs"))
            throw new IOException("此 1.20.1 Forge 挤出机组合尚未适配 KubeJS 或离线数据生成");
        Mod create=plan.byId.get("create");
        boolean crafts=CRAFTS.equals(mod.sha256);
        if (create==null || !CREATE.equals(create.sha256) ||
                !(EXTRUDER.equals(mod.sha256) || ENDER.equals(mod.sha256) || crafts || POWER.equals(mod.sha256)))
            throw new IOException("此 Forge 组合需要已核实的机械动力 1.21.1 6.0.10 原件");
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        int classes=0,resources=0;
        long total=0;
        try (JarFile jf=new JarFile(mod.path.toFile()); ZipOutputStream out=new ZipOutputStream(data)) {
            Set<String> refmaps=new HashSet<>();
            InjectionNames injections=new InjectionNames(symbols);
            for (String config:mod.mixins) {
                JsonObject spec=IO.object(jf,config);
                if (!spec.has("refmap")) continue;
                String refmap=spec.get("refmap").getAsString();
                if (jf.getJarEntry(refmap)!=null) refmaps.add(refmap);
            }
            for (Enumeration<JarEntry> list=jf.entries();list.hasMoreElements();) {
                JarEntry entry=list.nextElement();
                if (entry.isDirectory()) continue;
                String key=entry.getName();
                if (key.matches("(?i)META-INF/[^/]+\\.(RSA|SF|EC|DSA)") || key.startsWith("META-INF/versions/"))
                    throw new IOException("Signed or versioned Forge class "+key);
                if (entry.getSize()<0 || (total+=entry.getSize())>128L<<20)
                    throw new IOException("Archive too large "+mod.file);
                byte[] original=IO.entry(jf,key,IO.NESTED_LIMIT);
                byte[] result;
                if (key.endsWith(".class")) {
                    result=ForgeMethods.upgrade(original,symbols);
                    classes++;
                } else if (refmaps.contains(key)) {
                    result=injections.referenceMap(object(original));
                    mod.notes.add("Mixin 引用映射 SRG → 1.21.1 "+key);
                } else {
                    result=resource(key,original,crafts);
                    if (key.startsWith("data/")) resources++;
                }
                String path=target(key);
                if (crafts && path.startsWith("data/forge/tags/")) path="data/c/"+path.substring("data/forge/".length());
                ZipEntry next=new ZipEntry(path);
                next.setTime(0L);
                out.putNextEntry(next);
                out.write(result);
                out.closeEntry();
            }
        }
        if (classes!=mod.classes.size()) throw new IOException("Incomplete Forge class transfer "+mod.id);
        mod.notes.add("Forge 类 "+classes+"，数据资源 "+resources+"，原文件未变更");
        return data.toByteArray();
    }
}
