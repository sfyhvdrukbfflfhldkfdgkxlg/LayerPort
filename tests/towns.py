"""Distinguish a real 26.4 archive and runtime config from the 1.21.1 release."""
import hashlib
import json
import re
import zipfile

import region
import terrain_versions as terrain

RARITY="structure_rarity_new.json5"
ENABLE="structure_enable_or_disable_new.json5"
FIXED="kaisyn:village/birch_forest_romanian/houses/birch_forest_small_house_6"
CHEST="minecraft:chests/village/village_plains_house"
HOUSE="kaisyn:village/exclusives/mediterranean/houses/regular/med_small_house_1"
ROTATIONS=("none","clockwise_90","180","counterclockwise_90")
PACK="t_and_t-fabric-neoforge-1.13.13.jar"
OVERRIDE=dict(spacing=34,separation=14,salt=9321785)
DEFAULT=dict(spacing=51,separation=12,salt=213742069)


def configure(path):
    # Executed exclusively in a newly created trial, before the first launch.
    base=path/"config/towns_and_towers"
    base.mkdir(parents=True,exist_ok=False)
    # Cristel Lib validates complete structure sets. Derive their contents from
    # the exact same archive as the native control, without copying a config.
    placement,toggles={},{}
    with zipfile.ZipFile(path/"mods"/PACK) as jar:
        for key in ("other","towers","towns"):
            table=json.loads(jar.read(f"data/towns_and_towers/worldgen/structure_set/{key}.json"))
            placement[key]={k:v for k,v in table["placement"].items()
                            if k in ("frequency","salt","spacing","separation")}
            toggles[key]={}
            for entry in table["structures"]:
                names=entry["structure"].split(":",1)[1].split("/")
                node=toggles[key]
                for part in names[:-1]:
                    node=node.setdefault(part,{})
                node[names[-1]]=True
    placement["towns"]=OVERRIDE
    toggles["towns"]["village_forest"]=False
    (base/RARITY).write_text(json.dumps(placement,indent=2),encoding="utf-8")
    (base/ENABLE).write_text(json.dumps(toggles,indent=2),encoding="utf-8")


def settings(path,changed):
    base=path/"config/towns_and_towers"
    if list(base.glob("*had-error*")):
        raise AssertionError("Structure configuration was rejected by the mod")
    def parsed(name):
        text=(base/name).read_text(encoding="utf-8-sig")
        body=re.sub(r"/\*.*?\*/","",text,flags=re.S)
        return json.loads(re.sub(r"(?m)^\s*//.*$","",body))
    settings=parsed(RARITY)
    toggles=parsed(ENABLE)
    if not all(settings["towns"].get(k)==v for k,v in (OVERRIDE if changed else DEFAULT).items()):
        raise AssertionError(("placement",settings))
    if toggles["towns"]["village_forest"] is not (not changed):
        raise AssertionError(("toggle",toggles))
    if not all(k in settings and k in toggles for k in ("towns","other","towers")):
        raise AssertionError("Structure config did not initialize all three sets")
    return dict(placement=settings["towns"],forest=toggles["towns"]["village_forest"],
                settings_sha256=hashlib.sha256(json.dumps([settings,toggles],sort_keys=True).encode()).hexdigest())


def anchors(s,boot):
    with zipfile.ZipFile(s.path/"mods"/PACK) as jar:
        original=region.template(jar.read("data/"+HOUSE.replace(":","/structure/")+".nbt"))
    frame,=original["entities"]
    nbt=frame["nbt"]
    if frame["blockPos"]!=[2,3,3] or nbt["id"]!="minecraft:item_frame" or nbt["Facing"]!=2 or (
            nbt["Item"]["id"]!="minecraft:clock" or [nbt["Tile"+k] for k in "XYZ"]!=[-81,-56,2188]):
        raise AssertionError("Unexpected upstream frame")
    if not boot:
        for i,angle in enumerate(ROTATIONS):
            s.command(f"place template {HOUSE} 71 {214+i*8} 71 {angle}","(?:Placed|Loaded) template",60)
    s.command("save-all flush","Saved the game",150)
    observed=frames(s.path/"world")
    if boot and json.loads((s.path/"anchors-0.json").read_bytes())!=observed:
        raise AssertionError("Frame orientation or anchor changed")
    (s.path/f"anchors-{boot}.json").write_text(json.dumps(observed,indent=2),encoding="utf-8")
    s.command("say LP_ANCHORS_VERIFIED",r"\[Server\].*LP_ANCHORS_VERIFIED")


def expected_frames():
    return [dict(facing=f,anchor=[71+x,217+i*8,71+z],item="minecraft:clock")
            for i,(x,z,f) in enumerate(((2,3,2),(-3,2,5),(-2,-3,3),(3,-2,4)))]


def frames(world):
    import math
    expected=expected_frames()
    observed=[]
    part=region.chunk(world,4,4)
    for entity in region.entities(world,4,4):
        if entity["id"]!="minecraft:item_frame" or not 214<=entity["Pos"][1]<246:
            continue
        if "block_pos" in entity:
            import struct
            raw=entity["block_pos"]
            anchor=list(struct.unpack(">iii",raw)) if isinstance(raw,bytes) else list(raw)
        else:
            anchor=[entity["Tile"+k] for k in "XYZ"]
        x,y,z=anchor
        if anchor!=[math.floor(n) for n in entity["Pos"]]:
            raise AssertionError((anchor,entity["Pos"]))
        facing=entity["Facing"]
        dx,dz={2:(0,1),3:(0,-1),4:(1,0),5:(-1,0)}[facing]
        if region.block_name(part,x+dx,y,z+dz)!="minecraft:quartz_bricks":
            raise AssertionError(("Missing frame support",anchor,facing))
        observed.append(dict(anchor=anchor,facing=facing,item=entity["Item"]["id"]))
    observed.sort(key=lambda row:row["anchor"][1])
    if expected!=observed:
        raise AssertionError(("Rotated item frames",observed))
    return observed


def exercise(s,boot,changed=False):
    """The actual 26.4 template fixes a nonexistent loot key in its 1.21.1 counterpart."""
    observed=settings(s.path,changed)
    with zipfile.ZipFile(s.path/"mods"/PACK) as jar:
        blob=jar.read("data/"+FIXED.replace(":","/structure/")+".nbt")
    data=region.template(blob)
    tile,=(b["nbt"] for b in data["blocks"] if b["pos"]==[4,4,2])
    if data["size"]!=[7,7,7] or tile.get("LootTable")!=CHEST:
        raise AssertionError((data["size"],tile))
    observed["template_sha256"]=hashlib.sha256(blob).hexdigest()
    if not boot:
        s.command("forceload add 64 64")
    terrain.loaded(s,{"town_house":dict(dimension="overworld",x=64,z=64)})
    if any("structure attachment anchors use" in l for l in s.lines):
        anchors(s,boot)
    if not boot:
        s.command("place template "+FIXED+" 66 251 66","(?:Placed|Loaded) template",60)
        # Each barrel invokes the same post-1.21.1 modifier representation.
        for i in range(8):
            pos=f"{65+i} 248 76"
            s.command("setblock "+pos+" barrel","Changed the block")
            s.command("loot insert "+pos+" loot kaisyn:outpost/exclusives/outpost_beach_barrel",
                      r"(?:Dropped|Given|Inserted|item|stack)",30)
    s.command("save-all flush","Saved the game",150)
    observed.update(stored(s.path/"world"))
    if boot and json.loads((s.path/"towns-0.json").read_bytes())!=observed:
        raise AssertionError("Towns and Towers config, loot or template changed at restart")
    (s.path/f"towns-{boot}.json").write_text(json.dumps(observed,indent=2),encoding="utf-8")
    s.command("say LP_TOWNS_26_VERIFIED",r"\[Server\].*LP_TOWNS_26_VERIFIED")


def stored(world):
    part=region.chunk(world,4,4)
    tiles={(e["x"],e["y"],e["z"]):e for e in part["block_entities"]}
    chest=tiles[70,255,68]
    loot=chest.get("LootTable",chest.get("loot_table"))
    if loot!=CHEST or region.block_name(part,70,255,68)!="minecraft:chest":
        raise AssertionError(("1.13.13 loot key not retained",chest))
    drops=[]
    limits={"minecraft:cocoa_beans":7,"minecraft:dried_kelp":4,"minecraft:salmon":5,"minecraft:cod":4}
    for i in range(8):
        barrel=tiles[65+i,248,76]
        if barrel["id"]!="minecraft:barrel":
            raise AssertionError(barrel)
        stacks=barrel.get("Items",barrel.get("items",[]))
        amounts=sorted([[item["id"],item.get("count",1)] for item in stacks])
        total=sum(v for _,v in amounts)
        if not 3<=total<=56 or any(k not in limits or v<1 or v>limits[k]*8 for k,v in amounts):
            raise AssertionError(("Invalid barrel loot",amounts))
        drops.append(amounts)
    # Loss of set_count leaves at most eight items in every barrel.
    if max(sum(v for _,v in items) for items in drops)<=8:
        raise AssertionError("Could not establish that the stack-count modifiers took effect")
    return dict(table=loot,barrels=drops)


def probe(s,version,boot):
    exercise(s,boot)
    terrain.town(s,version,boot)


def changed(s,version,boot):
    exercise(s,boot,True)
    terrain.town(s,version,boot)
    town=json.loads((s.path/f"locations-{boot}.json").read_bytes())["towns_and_towers"]
    if (town["x"],town["z"])==(128,224) or "towns_and_towers:village_forest" in town["starts"]:
        raise AssertionError(("Ignored custom placement or toggle",town))
