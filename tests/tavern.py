"""Original format-48 vault loot and in-game enchantments on an early 26.x server."""
import json
import re
import time

import region
import terrain_versions


def chest(world):
    chunk=region.chunk(world,0,0)
    box,=(b for b in chunk["block_entities"] if b["id"]=="minecraft:chest" and
          (b["x"],b["y"],b["z"])==(12,247,12))
    keys=[]
    for item in box["Items"]:
        components=item.get("components",{})
        model=components.get("minecraft:custom_model_data")
        name=components.get("minecraft:item_name")
        if model is None:
            if name is not None: raise AssertionError(("Unexpected plain key name",item))
            value=0
        else:
            if not isinstance(name,dict) or not name.get("translate","").startswith("item.dnt.") or not name.get("fallback"):
                raise AssertionError(("Missing translatable key name",item))
            value,=model["floats"]
            if int(value)!=value: raise AssertionError(("Imprecise model value",model))
        keys.append(dict(id=item["id"],model=int(value),name=name,count=item.get("count",1)))
    check(keys)
    return sorted(keys,key=lambda k:(k["id"],k["model"]))


def check(keys):
    expected={"minecraft:trial_key":[0,711,712,713,715,717,718,719,721,722],
              "minecraft:ominous_trial_key":[0,711,712,714,716,720,723]}
    if len(keys)!=17 or any(k["count"]!=1 for k in keys) or any(
            sorted(k["model"] for k in keys if k["id"]==item)!=numbers for item,numbers in expected.items()):
        raise AssertionError(("Original key table did not survive",keys))
    if len({k["name"]["translate"] for k in keys if k["model"]})!=15:
        raise AssertionError("Duplicate translated key names")


def loot(s,boot):
    if not boot:
        s.command("setblock 12 247 12 chest","Changed the block",60)
        s.command("loot insert 12 247 12 loot nova_structures:keys/all_keys",r"(?:Dropped|Given|Inserted|item|stack)",60)
    s.command("save-all flush","Saved the game",150)
    keys=chest(s.path/"world")
    if boot and keys!=json.loads((s.path/"keys-0.json").read_bytes()):
        raise AssertionError("Vault keys changed across server processes")
    (s.path/f"keys-{boot}.json").write_text(json.dumps(keys,indent=2),encoding="utf8")


def probe(s,version,boot):
    if version!="26.1.2": raise ValueError(version)
    if not boot: s.command("forceload add 0 0")
    terrain_versions.loaded(s,{"tavern":{"x":0,"z":0,"dimension":"overworld"}})
    s.command("reload","Reloading",60)
    s.await_line(r"Loaded \d+ advancements",120)
    loot(s,boot)
    if boot: return
    subject="@e[tag=lp_sun,limit=1]"
    guard="@e[type=minecraft:guardian,tag=guardian_minion,limit=1]"
    s.command("summon cow 8 256 8 {NoAI:1b,NoGravity:1b,PersistenceRequired:1b,Silent:1b,Tags:[\"lp_sun\"]}",
              "Summoned",45)
    s.command(f"execute as {subject} at @s run function nova_structures:spawn_guardian_minion")
    s.command('execute if entity @e[type=guardian,tag=guardian_minion,nbt={equipment:{mainhand:{id:"minecraft:stick",'
              'components:{"minecraft:enchantments":{"nova_structures:boss_behaviour":1}}}}}] run say LP_GUARDIAN_GEAR',
              "LP_GUARDIAN_GEAR")
    for key,expected in [("max_health",10),("scale",0.5),("attack_damage",3)]:
        line=s.command(f"attribute {guard} minecraft:{key} base get",r"base value of attribute|has no attribute")
        if not line.endswith(" is "+str(float(expected))): raise AssertionError((key,line))
    s.command("kill "+guard,"Killed")
    s.command("weather clear")
    s.command("time of minecraft:overworld pause")
    s.command("time of minecraft:overworld set 18000","Set minecraft:overworld to 18000 tick")
    s.command("item replace entity "+subject+' armor.chest with iron_chestplate[damage=100,'
              'enchantments={"nova_structures:photosynthesis":1}]',"Replaced")
    def damage():
        line=s.command(f'data get entity {subject} equipment.chest.components."minecraft:damage"',
                       "following entity data|No elements|Found no")
        return int(re.search(r": (\d+)$",line).group(1))
    def ticks():
        line=s.command("time query gametime",r"game time is")
        return int(re.search(r"time is (\d+)",line).group(1))
    start=ticks()
    limit=time.monotonic()+150
    while ticks()-start<120:
        if time.monotonic()>limit: raise TimeoutError("Night control timed out")
        time.sleep(0.5)
    night=damage()
    if night!=100: raise AssertionError(("Repaired at night",night))
    s.command("time of minecraft:overworld set 3000","Set minecraft:overworld to 3000 tick")
    start=ticks()
    limit=time.monotonic()+240
    while (day:=damage())>=night:
        if time.monotonic()>limit or ticks()-start>2100: raise AssertionError("No repair in sunlight")
        time.sleep(0.5)
    s.command("time of minecraft:overworld resume")
    s.command("say LP_SUN_REPAIRED","LP_SUN_REPAIRED")
    (s.path/"sunlight-0.json").write_text(json.dumps(dict(night=night,day=day,ticks=ticks()-start)),encoding="ascii")
    s.command("save-all flush","Saved the game",120)
