"""One disposable, naturally generated world for the cross-version pack."""
import json
import collections
import zipfile

import editor
import fabric_rules
import chunky
import region
import terrain_versions as terrain
import transmission
from behavior import expect


def prepare_rooms(s):
    # The world preset of a terrain mod can supersede a server flat setting.
    # Enclose the laboratories, including the air gap below every press.
    for x in (0,128):
        s.command(f"forceload add {x} 0")
        terrain.loaded(s,{f"lab{x}":{"dimension":"overworld","x":x,"z":0}})
        s.command(f"fill {x} 65 0 {x+15} 139 15 tinted_glass hollow",r"Successfully filled",90)
        expect(s,f"if block {x+5} 71 3 air if block {x+5} 81 6 air if block {x+5} 131 6 air",
               f"EMPTY_LAB_{x}",30)


def attribute_prefix(version):
    return {"1.21.1":"minecraft:generic.","26.4":"minecraft:","26.1.2":"minecraft:"}[version]


def old_mob(s,boot,version="1.21.1"):
    prefix=attribute_prefix(version)
    template="abandoned_temple/illusioner_normal_0"
    with zipfile.ZipFile(next((s.path/"mods").glob("*DungeonsArise*.jar"))) as jar:
        original=region.template(jar.read("data/dungeons_arise/structures/"+template+".nbt"))
    mob=original["entities"][0]["nbt"]
    stats={a["Name"]:a["Base"] for a in mob["Attributes"]}
    if original["DataVersion"]!=2586 or mob["id"]!="minecraft:illusioner" or stats!={
            "forge:entity_gravity":.08,"minecraft:generic.movement_speed":.5}:
        raise AssertionError(stats)
    if not any("Forge entity gravity attributes in dungeons_arise" in line for line in s.lines):
        raise AssertionError("Original template migration not reported")
    target="@e[tag=lp_gravity,type=minecraft:illusioner,limit=1]"
    if not boot:
        s.command("fill 6 148 6 10 154 10 tinted_glass hollow",r"Successfully filled")
        s.command("place template dungeons_arise:"+template+" 8 149 8","(?:Placed|Loaded) template",60)
        s.command("tag @e[type=minecraft:illusioner,x=8,y=149,z=8,distance=..4,limit=1] add lp_gravity",r"Added tag")
        s.command("data merge entity "+target+" {NoAI:1b,PersistenceRequired:1b,Silent:1b}",r"Modified entity")
        s.command("scoreboard objectives add lp_tmpl dummy",r"Created new objective")
    expect(s,"if entity "+target,"ORIGINAL_ILLUSIONER")
    for key,attr in [("gravity","gravity"),("movement","movement_speed")]:
        # Clear prior readings so an unsupported attribute cannot replay boot 0.
        s.command(f"scoreboard players set {key} lp_tmpl -1")
        s.command(f"execute store result score {key} lp_tmpl run attribute {target} {prefix}{attr} base get 1000")
    expect(s,"if score gravity lp_tmpl matches 80 if score movement lp_tmpl matches 500","TEMPLATE_GRAVITY")
    if any("Ignoring unknown attribute 'forge:entity_gravity'" in line for line in s.lines):
        raise AssertionError("Unconverted attribute in template")
    (s.path/f"illusioner-{boot}.json").write_text(json.dumps(dict(template=template,original=stats,
                      target={prefix+"gravity":.08,prefix+"movement_speed":.5}),indent=2))


def stored_mob(world,version="1.21.1"):
    mob,=(entity for entity in region.entities(world,0,0)
          if entity["id"]=="minecraft:illusioner" and "lp_gravity" in entity.get("Tags",[]))
    values={a["id"]:a["base"] for a in mob["attributes"]}
    if "forge:entity_gravity" in values or not mob["NoAI"] or not mob["PersistenceRequired"]:
        raise AssertionError(values)
    prefix=attribute_prefix(version)
    return {k:values[k] for k in (prefix+"gravity",prefix+"movement_speed")}


def stored_hive(world,version="1.21.1"):
    tiles=region.chunk(world,2,2)["block_entities"]
    bees=[]
    counts={}
    for tile in tiles:
        if tile["id"]!="minecraft:beehive" or tile["y"]!=191:
            continue
        stored=tile.get("bees",[])
        counts[str(tile["x"]-32)+","+str(tile["z"]-32)]=len(stored)
        for entry in stored:
            data=entry["entity_data"]
            values={a["id"]:a["base"] for a in data["attributes"]}
            if data["id"]!="minecraft:bee" or "forge:entity_gravity" in values:
                raise AssertionError(values)
            bees.append(values[attribute_prefix(version)+"gravity"])
    if bees!=[.08]*6 or counts!={"5,5":0,"5,7":1,"5,9":1,"7,5":2,"9,5":1,"11,5":0,"11,7":0,"11,9":1}:
        raise AssertionError((counts,bees))
    return dict(gravity=bees,hives=counts)


def hive(s,boot,version="1.21.1"):
    template="thornborn_towers/thornborn_towers_room_5"
    x,z=32,32
    if not boot:
        s.command("forceload add 32 32 48 48")
    terrain.loaded(s,{"hive"+str(i):dict(dimension="overworld",x=a,z=b)
                      for i,(a,b) in enumerate([(32,32),(48,32),(32,48),(48,48)])})
    if not boot:
        # Keep the six bees inside the original eight south-facing hives. Stop
        # ticks while closing the exits, including the three overdue bees.
        s.command("tick freeze","[Ff]rozen|[Ff]reez")
        try:
            s.command("place template dungeons_arise:"+template+" 32 190 32","(?:Placed|Loaded) template",60)
            for dx,dz in ((5,5),(5,7),(5,9),(7,5),(9,5),(11,5),(11,7),(11,9)):
                expect(s,f"if block {x+dx} 191 {z+dz} beehive[facing=south]",f"HIVE_{dx}_{dz}")
                s.command(f"setblock {x+dx} 191 {z+dz+1} stone")
        finally:
            s.command("tick unfreeze",r"game is running normally|resumed|unfrozen")
    s.command("save-all flush","Saved the game",90)
    (s.path/f"hives-{boot}.json").write_text(json.dumps(dict(template=template,**stored_hive(s.path/"world",version)),indent=2))


def dungeons(s,version,boot):
    terrain.dungeons(s,version,boot)
    if not boot:
        s.command("forceload add 0 0")
    terrain.loaded(s,{"lab0":{"dimension":"overworld","x":0,"z":0}})
    old_mob(s,boot,version)
    hive(s,boot,version)


def artifact(s,boot,version="1.21.1"):
    # In addition to the naturally selected 1.12 templates, force one large
    # original containing skulls, dispenser, chests and three spawners.
    if not boot:
        s.command("forceload add -64 -64 -33 -33")
    terrain.loaded(s,{f"temple{n}":{"dimension":"overworld","x":x,"z":z}
                      for n,(x,z) in enumerate([(-64,-64),(-64,-33),(-33,-64),(-33,-33)])})
    if not boot:
        s.command("place template additionalstructures:maya_temple_ -64 200 -64","(?:Placed|Loaded) template",90)
        s.command("setblock 12 86 5 chest","Changed the block")
        s.command("loot insert 12 86 5 loot dungeons_arise:chests/foundry/foundry_treasure",
                  r"(?:Dropped|Given|Inserted|item|stack)",30)
    expect(s,"if data block 12 86 5 Items[0]","FOUNDRY_TREASURE")
    old_mob(s,boot,version)
    if not any("migrated 35 Forge entity gravity attributes in dungeons_arise" in line for line in s.lines):
        raise AssertionError("Expected 29 standalone and 6 nested gravity attributes")
    hive(s,boot,version)
    expect(s,"if block -51 200 -64 mossy_stone_bricks if block -49 208 -52 spawner if block -45 201 -49 trapped_chest",
           "ANCIENT_TEMPLE",30)
    s.command("save-all flush","Saved the game",150)
    observed=artifacts(s.path)
    (s.path/f"excavation-{boot}.json").write_text(json.dumps(observed,indent=2))
    if boot and json.loads((s.path/"excavation-0.json").read_bytes())!=observed:
        raise AssertionError("Temple state or generated loot changed")


def excavation(s,version,boot):
    if not boot:
        s.command("forceload add 0 0")
    terrain.loaded(s,{"lab0":{"dimension":"overworld","x":0,"z":0}})
    artifact(s,boot,version)
    terrain.check(s,version,boot,(terrain.REX,terrain.FOUNDRY))


def artifacts(lab):
    world=lab/"world"
    chest=next(tile for tile in region.chunk(world,0,0)["block_entities"] if
               (tile["x"],tile["y"],tile["z"])==(12,86,5))
    stacks=[(v["id"],v["count"])for v in chest["Items"]]
    if not stacks or any(not item or count<=0 for item,count in stacks):
        raise AssertionError(stacks)
    tiles=collections.Counter()
    tables=[]
    for cx in (-4,-3):
        for cz in (-4,-3):
            part=region.chunk(world,cx,cz)
            for tile in part["block_entities"]:
                x,y,z=tile["x"],tile["y"],tile["z"]
                if 200<=y<216:
                    tiles[tile["id"]]+=1
                    if tile.get("LootTable"):
                        tables.append(tile["LootTable"])
                    name=region.block_name(part,x,y,z)
                    if tile["id"]=="minecraft:skull" and not name.endswith(("_skull","_head")):
                        raise AssertionError(name)
    if tiles!={"minecraft:skull":5,"minecraft:dispenser":1,"minecraft:mob_spawner":3,
               "minecraft:chest":4,"minecraft:trapped_chest":2}:
        raise AssertionError(tiles)
    if sorted(tables)!=["minecraft:chests/buried_treasure"]+3*["minecraft:chests/jungle_temple"]:
        raise AssertionError(tables)
    return dict(block_entities=dict(tiles),loot_tables=sorted(tables),treasure=sorted([list(row)for row in stacks]))


def probe(s,version,boot):
    if not boot:
        prepare_rooms(s)
    else:
        terrain.loaded(s,{"lab0":{"dimension":"overworld","x":0,"z":0},
                          "lab128":{"dimension":"overworld","x":128,"z":0}})
    transmission.gearwork(s,version,boot)
    if any((s.path/"mods").glob("fabric-carpet-*.jar")):
        fabric_rules.exercise(s,version,boot,gear=True)
    editor.run(s,version,boot)
    artifact(s,boot)
    import towns
    targets=terrain.GROUP+(terrain.REX,terrain.FOUNDRY)
    if (s.path/"mods"/towns.PACK).is_file():
        towns.exercise(s,boot)
        targets+=(terrain.TOWN,)
    if (s.path/"mods/Incendium_1.21.x_v5.4.4.jar").is_file():
        import inferno
        inferno.behavior(s,boot)
        targets+=(terrain.TOWER,)
    terrain.check(s,version,boot,targets)
    if any((s.path/"mods").glob("Chunky-*.jar")):
        chunky.probe(s,version,boot)
