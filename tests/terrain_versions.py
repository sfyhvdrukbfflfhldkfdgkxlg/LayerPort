"""Locate real starts and biomes without /place, then reopen their region files."""
import hashlib
import functools
from pathlib import Path
import zipfile
import json
import re
import struct
import time

import region
import status


MVS = ("mvs", "structure", "mvs:small_tower_well", "overworld")
TAVERN = ("nova_structures","structure","#nova_structures:taverns","overworld")
TOWN = ("towns_and_towers","structure","#towns_and_towers:town","overworld")
GROUP = (MVS, ("ctov","structure","#ctov:small_village","overworld"),
         ("terralith","biome","#terralith:skylands","overworld"),
         ("nullscape","biome","#nullscape:all_nullscape_biomes","the_end"))
REX = ("additionalstructures","structure","additionalstructures:landmarks","overworld")
FOUNDRY = ("dungeons_arise","structure","dungeons_arise:foundry","overworld")
TOWER = ("incendium","structure","incendium:abandoned_tower","the_nether")


def discover(s, targets):
    points={}
    for namespace,kind,selector,dimension in targets:
        prefix=f"execute in minecraft:{dimension} positioned 0 90 0 run "
        line=s.command(prefix+f"locate {kind} {selector}",
                       r"nearest .* is at \[|could not find|unknown (?:structure|biome)|does not exist|not a valid|can't find",120)
        hit=re.search(r"is at \[(-?\d+), (~|-?\d+), (-?\d+)\]",line)
        if not hit:
            raise AssertionError(line)
        x,y,z=hit.groups()
        points[namespace]={"x":int(x),"y":None if y=="~" else int(y),"z":int(z),
                           "kind":kind,"selector":selector,"dimension":dimension}
        if namespace in ("dungeons_arise","nova_structures","incendium","towns_and_towers"):
            s.command(prefix+f"forceload add {int(x)-32} {int(z)-32} {int(x)+32} {int(z)+32}")
        else:
            s.command(prefix+f"forceload add {x} {z}")
        if len(targets)>1:
            # Minecraft drains queued console commands in a single tick. An
            # unpaced batch of locate calls can exhaust the tick watchdog.
            # Wait for the previous area to be accessible and the game clock
            # to advance before issuing the next expensive request.
            loaded(s,{"first_"+namespace:points[namespace]})
            previous=None
            limit=time.monotonic()+120
            while time.monotonic()<limit:
                line=s.command("time query gametime",r"time is \d+",90)
                now=int(re.search(r"time is (\d+)",line)[1])
                if previous is not None and now>previous:
                    break
                previous=now
                time.sleep(.15)
            else:
                raise TimeoutError("World clock stopped after "+namespace)
    return points


def loaded(s, points):
    for ns,pt in points.items():
        cmd=(f"execute in minecraft:{pt['dimension']} if loaded {pt['x']} 64 {pt['z']} "
             f"run say LP_CHUNK_{ns}")
        deadline=time.monotonic()+150
        while True:
            try:
                s.command(cmd,rf"\[Server\].*LP_CHUNK_{ns}\b",3)
                break
            except TimeoutError:
                if time.monotonic()>deadline:
                    raise


@functools.lru_cache(maxsize=384)
def source(world,location):
    namespace,name=location.split(":",1)
    key={"ctov":"ctov18","mvs":"mvs","dungeons_arise":"arise16","additionalstructures":"rex12",
         "nova_structures":"tav26","incendium":"incend21","kaisyn":"tt26"}[namespace]
    lock=json.loads(Path(__file__).with_name("mods.lock.json").read_bytes())
    candidates={"tt26":("tt26","tt612","tt21"),"tav26":("tav26","tav612","dnt")}.get(key,(key,))
    key,=(k for k in candidates if k in lock and (world.parent/"mods"/lock[k]["filename"]).is_file())
    release=lock[key]
    prefix=("assets/" if key=="rex12" else "data/")+namespace+("/structure/" if key in ("mvs","tav26","tav612","dnt","incend21","tt26","tt612","tt21") else "/structures/")
    with zipfile.ZipFile(world.parent/"mods"/release["filename"]) as jar:
        return region.template(jar.read(prefix+name+".nbt"))


def flattened(state):
    """Independent expected states for the legacy natural placement samples."""
    name=state["Name"].split(":")[-1]
    props=state.get("Properties",{})
    variant=props.get("variant")
    if name in ("log","log2"):
        name=variant+("_wood" if props["axis"]=="none" else "_log")
    elif name in ("leaves","leaves2"):
        name=variant+"_leaves"
    elif name in ("planks","double_wooden_slab","wooden_slab"):
        name=variant+("_planks" if name=="planks" else "_slab")
    elif name=="stonebrick":
        name=variant.replace("stonebrick","stone_bricks")
    elif name=="stone" and variant:
        name=variant.replace("smooth_","polished_")
    elif name in ("wool","stained_glass","stained_hardened_clay","carpet","concrete"):
        name=props["color"].replace("silver","light_gray")+"_"+name.replace("stained_hardened_clay","terracotta")
    elif name=="dirt" and variant:
        name=variant
    elif name=="stone_slab":
        name={"stone":"smooth_stone_slab"}.get(variant,variant+"_slab")
    return "minecraft:"+name


def materialized(world,part,piece,dimension_root=None):
    """Check transformed coordinates against the actual placed blocks, not just keys."""
    location=piece["pool_element"]["location"]
    data=source(world,location)
    rotation=piece["rotation"]
    matched=0
    names=set()
    chunks={(part["xPos"],part["zPos"]):part}
    for cell in data["blocks"]:
        state=data["palette"][cell["state"]]
        expected=state["Name"] if "Name" in state else state["id"]
        if location.startswith("additionalstructures:"):
            expected=flattened(state)
        if expected in ("minecraft:air","minecraft:structure_void","minecraft:jigsaw","minecraft:structure_block"):
            continue
        if location.startswith("dungeons_arise:") and expected not in {
            "minecraft:crying_obsidian","minecraft:polished_blackstone_bricks","minecraft:red_terracotta",
            "minecraft:cyan_terracotta","minecraft:nether_bricks","minecraft:polished_blackstone"}:
            continue
        dx,dy,dz=cell["pos"]
        dx,dz={"NONE":(dx,dz),"CLOCKWISE_90":(-dz,dx),"COUNTERCLOCKWISE_90":(dz,-dx),
               "CLOCKWISE_180":(-dx,-dz)}[rotation]
        x,y,z=piece["PosX"]+dx,piece["PosY"]+dy,piece["PosZ"]+dz
        key=(x//16,z//16)
        if key not in chunks:
            chunks[key]=region.chunk(dimension_root or world,*key)
        actual=region.block_name(chunks[key],x,y,z)
        if actual==expected:
            matched+=1
            names.add(actual)
    if matched<(250 if location.startswith(("dungeons_arise:","nova_structures:","incendium:")) else 3):
        raise AssertionError((location,matched,sorted(names)))
    return {"matched":matched,"materials":sorted(names)}


def snapshot(world,points,verify_legacy=False):
    result={}
    for ns,pt in points.items():
        dimension=pt["dimension"]
        base=world/{"overworld":".","the_nether":"DIM-1","the_end":"DIM1"}[dimension]
        modern_path=world/"dimensions/minecraft"/dimension
        if (modern_path/"region").is_dir():
            base=modern_path
        part=region.chunk(base,pt["x"]//16,pt["z"]//16)
        modern="status" in part
        state=part["status" if modern else "Status"]
        if state!="minecraft:full":
            raise AssertionError((ns,pt,state))
        biomes=sorted({b for sec in part["sections"] for b in sec.get("biomes",{}).get("palette",[]) if b.startswith(ns+":")})
        row=dict(**pt,status=state,biomes=biomes)
        if pt["kind"]=="structure":
            starts={k:v for k,v in part["structures"]["starts"].items()
                    if k.startswith(ns+":") and v.get("id",k if modern else None) not in (None,"INVALID")}
            wanted=pt["selector"]
            if not wanted.startswith("#"):
                starts={k:v for k,v in starts.items() if k==wanted}
            if ns=="nova_structures":
                starts={k:v for k,v in starts.items() if k.startswith(("nova_structures:tavern_","nova_structures:remnant_tavern_"))}
            if not starts:
                raise AssertionError((ns,pt,list(part["structures"]["starts"])))
            entries={}
            for key, start in starts.items():
                pieces=start["Children"]
                if (start.get("id",key)!=key or (start["ChunkX"],start["ChunkZ"])!=(pt["x"]//16,pt["z"]//16)
                        or not pieces or any(len(c.get("BB",b""))!=24 for c in pieces)):
                    raise AssertionError((key,start.get("id"),len(pieces)))
                boxes=[struct.unpack(">6i",c["BB"]) for c in pieces]
                if any(b[i]>b[i+3] for b in boxes for i in range(3)):
                    raise AssertionError("Inverted bounding box")
                # The village expansion setting reserves headroom for roads.
                # Vanilla reconstructs the exact template BB at reload. Verify
                # each CTOV template against original NBT. The four vanilla
                # cat and golem pieces must match without normalization.
                heights=[]
                if ns in ("ctov","towns_and_towers"):
                    for index,(piece,box) in enumerate(zip(pieces,boxes)):
                        element=piece["pool_element"]
                        if element["element_type"]=="minecraft:feature_pool_element":
                            # A placed feature has a single anchor, no NBT
                            # template location. Retain all of it in the hash.
                            anchor=(piece["PosX"],piece["PosY"],piece["PosZ"])
                            if not element.get("feature") or box!=anchor+anchor:
                                raise AssertionError(("Invalid jigsaw feature",index,box,element))
                            continue
                        location=element["location"]
                        if location.startswith("minecraft:"):
                            continue
                        size=source(world,location)["size"]
                        width,height,depth=size
                        if piece["rotation"].endswith("_90"):
                            width,depth=depth,width
                        if box[3]-box[0]+1!=width or box[5]-box[2]+1!=depth or box[4]-box[1]+1<height:
                            raise AssertionError((index,size,box))
                        if box[4]-box[1]+1!=height:
                            heights.append([index,box[4]-box[1]+1,height])
                            piece["BB"]=struct.pack(">6i",*box[:4],box[1]+height-1,box[5])
                material=json.dumps(pieces,sort_keys=True,separators=(",",":"),default=list).encode()
                entries[key]={"pieces":len(pieces),"layout_sha256":hashlib.sha256(material).hexdigest(),
                              "bounds":list(boxes[0]),
                              "first":pieces[0].get("pool_element",{}).get("location",pieces[0]["id"])}
                if ns in ("ctov","towns_and_towers"):
                    entries[key]["expanded"]=heights
                if ns in ("mvs","ctov","dungeons_arise","nova_structures","incendium","towns_and_towers") or (verify_legacy and ns=="additionalstructures"):
                    entries[key]["blocks"]=materialized(world,part,pieces[0],base)
                if ns=="incendium" and "incendium:quartz_flats" not in biomes:
                    raise AssertionError(("Nether tower outside quartz flats",biomes))
                if ns=="dungeons_arise" and len(pieces)<2:
                    raise AssertionError("The foundry has no attached corridors")
            row["starts"]=entries
        elif not biomes:
            raise AssertionError((ns,pt))
        result[ns]=row
    return result


def compare(original,observed):
    for ns in ("ctov","towns_and_towers"):
        for key,entry in original.get(ns,{}).get("starts",{}).items():
            fresh=observed[ns]["starts"][key]
            if fresh["expanded"] and fresh["expanded"]!=entry["expanded"]:
                raise AssertionError("Unexpected change to reserved village headroom")
            entry["expanded"]=fresh["expanded"]
    if original!=observed:
        raise AssertionError("Natural structure pieces, actual blocks or biomes changed on restart")


def check(s,version,boot,targets):
    record=s.path/"locations.json"
    if not boot:
        points=discover(s,targets)
        record.write_text(json.dumps(points,indent=2))
    else:
        points=json.loads(record.read_bytes())
        if set(points)!={row[0] for row in targets}:
            raise ValueError("Unexpected location set")
    loaded(s,points)
    status.check(s,version,boot)
    s.command("save-all flush","Saved the game",150)
    observed=snapshot(s.path/"world",points,verify_legacy=True)
    (s.path/f"locations-{boot}.json").write_text(json.dumps(observed,indent=2))
    if boot:
        compare(json.loads((s.path/"locations-0.json").read_bytes()),observed)
    s.command("say LP_WORLDGEN_VERIFIED",r"\[Server\].*LP_WORLDGEN_VERIFIED")


def treasure(s,boot,loaded_origin=False):
    """Individual rolls expose losing an old set_count modifier during conversion."""
    from collections import Counter
    if not boot and not loaded_origin:
        s.command("forceload add 15 15")
    loaded(s,{"outpost_loot":{"dimension":"overworld","x":15,"z":15}})
    if not boot:
        s.command("setblock 15 210 15 chest","Changed the block")
        s.command("loot insert 15 210 15 loot ctov:pillager_outpost/beach/smith",
                  r"(?:Dropped|Given|Inserted|item|stack)",30)
    s.command("save-all flush","Saved the game",150)
    part=region.chunk(s.path/"world",0,0)
    chest,=(b for b in part["block_entities"] if b["id"]=="minecraft:chest"
            and (b["x"],b["y"],b["z"])==(15,210,15))
    counts=Counter()
    for stack in chest["Items"]:
        counts[stack["id"]]+=stack.get("count",1)
    if not 15<=counts["minecraft:arrow"]<=60 or {k:v for k,v in counts.items() if k!="minecraft:arrow"}!={
            "minecraft:bow":2,"minecraft:crossbow":2,"minecraft:iron_sword":2}:
        raise AssertionError(("CTOV beach smith loot changed",counts))
    (s.path/f"treasure-{boot}.json").write_text(json.dumps(counts,indent=2))
    if boot and counts!=json.loads((s.path/"treasure-0.json").read_bytes()):
        raise AssertionError("Village loot changed on restart")
    s.command("say LP_CTOV_LOOT_VERIFIED",r"\[Server\].*LP_CTOV_LOOT_VERIFIED")


def village(s,version,boot):
    s.command("reload","Reloading")
    s.await_line(r"Loaded \d+ advancements",90)
    treasure(s,boot)
    check(s,version,boot,(GROUP[1],))


def end(s,version,boot):
    check(s,version,boot,(GROUP[3],))


def skylands(s,version,boot):
    check(s,version,boot,(GROUP[2],))


def probe(s,version,boot):
    if version in ("26.1.2","26.4"):
        treasure(s,boot)
    check(s,version,boot,GROUP)


def voyager(s,version,boot):
    check(s,version,boot,(MVS,))


def tavern(s,version,boot):
    check(s,version,boot,(TAVERN,))


def town(s,version,boot):
    check(s,version,boot,(TOWN,))


def legacy(s,version,boot):
    check(s,version,boot,(REX,))


def dungeons(s,version,boot):
    check(s,version,boot,(FOUNDRY,))
