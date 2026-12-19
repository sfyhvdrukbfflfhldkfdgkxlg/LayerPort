"""Verify functions, custom item payloads and a naturally generated Nether structure."""
import json
import struct
import region
import terrain_versions as terrain
from behavior import expect

TOOLS=("infernal_wings","hefty_pickaxe")
EXPECTED={"infernal_wings":("minecraft:elytra",1450201),"hefty_pickaxe":("minecraft:diamond_pickaxe",1450500)}


def items(world):
    part=region.chunk(world,0,0)
    chest,=(t for t in part["block_entities"] if (t["x"],t["y"],t["z"])==(14,234,14))
    if chest["id"]!="minecraft:chest" or len(chest["Items"])!=2:
        raise AssertionError(chest)
    result={}
    for stack in chest["Items"]:
        c=stack["components"]
        artifact=c["minecraft:custom_data"]["incendium"]["item"]
        model=c["minecraft:custom_model_data"]
        if isinstance(model,dict):
            model,=model["floats"]
        if (stack["id"],model)!=EXPECTED[artifact] or stack.get("count",1)!=1:
            raise AssertionError(stack)
        if artifact not in str(c["minecraft:custom_name"]) or not c.get("minecraft:lore"):
            raise AssertionError("Lost artifact name or lore")
        result[artifact]={"item":stack["id"],"model":model,"lore":len(c["minecraft:lore"])}
        if artifact=="infernal_wings":
            modifiers=c["minecraft:attribute_modifiers"]
            if isinstance(modifiers,dict):
                modifiers=modifiers["modifiers"]
            fields={m["type"].replace("minecraft:generic.","minecraft:"):[m["amount"],m["operation"],m["slot"]]
                    for m in modifiers}
            # The old loot number provider supplies a Java float before the
            # attribute record widens the amount to double.
            speed=struct.unpack(">f",struct.pack(">f",-.05))[0]
            if fields!={"minecraft:armor":[6,"add_value","chest"],
                        "minecraft:armor_toughness":[1,"add_value","chest"],
                        "minecraft:movement_speed":[speed,"add_multiplied_base","chest"]}:
                raise AssertionError(fields)
            if not c.get("minecraft:enchantment_glint_override") or not (
                    "minecraft:fire_resistant" in c or "minecraft:damage_resistant" in c):
                raise AssertionError("Lost protections or glint")
            result[artifact]["modifiers"]=fields
    if set(result)!=set(TOOLS):
        raise AssertionError(result)
    return result


def behavior(s,boot):
    # The mod itself holds chunk 0 for its vector math marker.
    terrain.loaded(s,{"nether_helper":{"dimension":"overworld","x":0,"z":0}})
    expect(s,"if score incendium load.status matches 1 if score #1000 in.constants matches 1000",
           "INFERNO_ACTIVE",20)
    marker="@e[type=minecraft:marker,tag=in.helper_entity]"
    s.command("kill "+marker,"Killed",15)
    s.command("function incendium:technical/summon_helper",r"[Ff]unction|[Ee]xecuted",15)
    expect(s,"if entity "+marker,"HELPER_REBUILT")
    s.command("function incendium:technical/summon_helper",r"[Ff]unction|[Ee]xecuted",15)
    expect(s,"if score $count in.dummy matches 1","SINGLE_HELPER")
    if not boot:
        s.command("setblock 14 234 14 chest","Changed the block")
        for key in TOOLS:
            s.command("loot insert 14 234 14 loot incendium:artifact/tool/"+key,
                      r"(?:Dropped|Given|Inserted|item|stack)",30)
    s.command("save-all flush","Saved the game",120)
    data={"artifacts":items(s.path/"world"),"helper_count":1,"constant":1000}
    (s.path/f"inferno-{boot}.json").write_text(json.dumps(data,indent=2))
    if boot and data!=json.loads((s.path/"inferno-0.json").read_bytes()):
        raise AssertionError("Nether item components changed on disk")
    s.command("say LP_INFERNO_VERIFIED",r"\[Server\].*LP_INFERNO_VERIFIED")


def probe(s,version,boot):
    s.command("reload","Reloading")
    s.await_line(r"Loaded \d+ advancements",120)
    behavior(s,boot)
    terrain.check(s,version,boot,(terrain.TOWER,))
