"""Forge 47 add-on case. The same original JAR runs on a stock 1.20.1 Forge
server with matching Create and on the LayerPort 1.21.1 API image. No test mod."""
from pathlib import Path
import json
import re
import time

from behavior import expect, wait_ticks
from kinetics import block, put, number
import server
import region

MACHINE="create_mechanical_extruder:mechanical_extruder"
# station, west, product, support, filter
LINES=((110,"water","minecraft:cobblestone","stone",True),
       (116,"water","minecraft:stone","stone",True),
       (122,"create:honey","create:limestone","stone",False),
       (128,"create:chocolate","create:scoria","stone",False),
       (134,"blue_ice","minecraft:basalt","soul_soil",False))
BAD=140
OPEN=146

def wait(s,v,ticks):
    if v!="1.20.1":
        wait_ticks(s,ticks)
        return
    def clock():
        line=s.command("time query gametime",r"The time is \d+")
        return int(re.search(r"The time is (\d+)",line)[1])
    end=clock()+ticks
    deadline=time.monotonic()+max(30,ticks/6)
    while True:
        n=end-clock()
        if n<=0: return
        if time.monotonic()>deadline: raise TimeoutError("Forge ticks did not progress")
        time.sleep(min(2,n/20))

def product(s,v,y,item):
    data=block(s,f"3 {y} 4")
    out=re.search(r"OutputInventory: \{[^]]+]",data)
    if not out or f'id: "{item}"' not in out[0]:
        raise AssertionError((y,item,data))
    count=int(number(out[0],"Count" if v=="1.20.1" else "count"))
    if not 1<=count<=64: raise AssertionError(count)
    return count

def chamber(s,v,y,west,support,filter_item):
    s.command(f"fill 1 {y-1} 3 5 {y+1} 5 stone","Successfully filled")
    if support!="stone": put(s,f"3 {y-1} 4",support)
    field="Count:1b" if v=="1.20.1" else "count:1"
    recipe_filter='{Filter:{id:"'+filter_item+'",'+field+'}}' if filter_item else ""
    put(s,f"3 {y} 4",MACHINE+"[facing=south]"+recipe_filter)
    put(s,f"2 {y} 4",west)
    put(s,f"4 {y} 4","lava")

def probe(s,version,boot):
    server.write_marker(s,version,boot)
    if not boot:
        for y,west,item,support,selected in LINES: chamber(s,version,y,west,support,item if selected else None)
        chamber(s,version,BAD,"blue_ice","stone",False)
        chamber(s,version,OPEN,"water","stone",None)
        wait(s,version,50)
        for y in (*[row[0] for row in LINES],BAD,OPEN):
            expect(s,f"unless data block 3 {y} 4 OutputInventory.Items[0]",f"IDLE_{y}")
            put(s,f"3 {y} 3","create:creative_motor[facing=south]{ScrollValue:128}")
        wait(s,version,360)
        for y in (*[row[0] for row in LINES],BAD,OPEN):
            if number(block(s,f"3 {y} 4"),"Speed")!=128: raise AssertionError(("RPM",y))
            put(s,f"3 {y} 3","air")
        wait(s,version,45)
    expect(s,f"unless data block 3 {BAD} 4 OutputInventory.Items[0]","MISSING_SOUL_SOIL")
    default=block(s,f"3 {OPEN} 4")
    chosen=re.search(r'OutputInventory: \{[^]]+id: "(minecraft:(?:stone|cobblestone))"',default)
    if not chosen: raise AssertionError(("Unfiltered water and lava",default))
    results={}
    for y,west,item,support,selected in LINES:
        results[item]=product(s,version,y,item)
        if number(block(s,f"3 {y} 4"),"Speed")!=0: raise AssertionError(("still running",y))
    print("Extruder",boot,results,flush=True)
    if boot:
        before=json.loads((s.path/"extrusion-0.json").read_bytes())
        if before["default"]!=chosen[1]: raise AssertionError("Default selection changed")
        if before["items"]!=results: raise AssertionError(("Reload changed output",before,results))
        # Place a real hopper underneath the first machine. It must pull the items
        # through the registered capability without altering the other four lines.
        put(s,"3 109 4","hopper")
        wait(s,version,64*8+32)
        h=block(s,"3 109 4")
        expect(s,"unless data block 3 110 4 OutputInventory.Items[0]","HOPPER_DRAINED")
        if 'id: "minecraft:cobblestone"' not in h or number(h,"Count" if version=="1.20.1" else "count")!=results["minecraft:cobblestone"]:
            raise AssertionError(h)
        for y,west,item,support,selected in LINES[1:]:
            if product(s,version,y,item)!=results[item]: raise AssertionError("Unexpected extraction")
    s.command("save-all flush","Saved the game")
    (s.path/f"extrusion-{boot}.json").write_text(json.dumps({
        "items":results,"rpm":128,"stopped":True,"no_catalyst":True,"default":chosen[1],
        "extracted":results["minecraft:cobblestone"] if boot else 0},indent=2),encoding="ascii")

def stored(path,v,boot):
    record=path/f"extrusion-{boot}.json"
    observed=json.loads(record.read_bytes())
    chunk=region.chunk(path/"world",0,0)
    entities={(b["x"],b["y"],b["z"]):b for b in chunk["block_entities"]}
    if len(entities)!=len(chunk["block_entities"]): raise AssertionError("Duplicate block entity")
    def check(items,item):
        row,=items
        count=row["Count" if v=="1.20.1" else "count"]
        if row["id"]!=item or count!=observed["items"][item]: raise AssertionError((item,row))
        return count
    saved={}
    for y,west,item,support,selected in LINES:
        entity=entities[3,y,4]
        if entity["id"]!=MACHINE or entity["Speed"]!=0: raise AssertionError((y,entity))
        if selected and entity["Filter"]["id"]!=item: raise AssertionError(entity["Filter"])
        output=entity["OutputInventory"]["Items"]
        if boot and y==110:
            if output: raise AssertionError(output)
            hopper=entities[3,109,4]
            if hopper["id"]!="minecraft:hopper": raise AssertionError(hopper)
            output=hopper["Items"]
        saved[item]=check(output,item)
    if entities[3,BAD,4]["OutputInventory"]["Items"]: raise AssertionError("Unexpected basalt")
    entry,=entities[3,OPEN,4]["OutputInventory"]["Items"]
    if entry["id"]!=observed["default"]: raise AssertionError(entry)
    observed["disk"]=saved
    record.write_text(json.dumps(observed,indent=2),encoding="ascii")


def packets(s,version,boot):
    server.write_marker(s,version,boot)
    if not any("LP_EXTRUSION_PACKET " in line for line in s.lines):
        raise AssertionError("ServerStarted did not confirm the recipe packet")
    output=s.path/f"recipe-packet-{boot}.json"
    (s.path/"recipe-packet.json").rename(output)
    data=json.loads(output.read_bytes())
    if len(data["recipes"])!=6 or data["bytes"]<=0:
        raise AssertionError(data)
    if boot and data!=json.loads((s.path/"recipe-packet-0.json").read_bytes()):
        raise AssertionError("Recipe packet changed on reload")
    print("Packet round trip",data["bytes"],len(data["recipes"]),flush=True)
    if (s.path/"mods/create_power_loader-2.0.3-mc1.20.1.jar").is_file():
        dest=s.path/f"power-packet-{boot}.json"
        (s.path/"power-packet.json").rename(dest)
        data=json.loads(dest.read_bytes())
        validate_power_packet(data)
        power_source(s.path)
        marker=f"LP_POWER_PACKET {data['bytes']} {len(data['recipes'])}"
        if sum(marker in line for line in s.lines)!=1:
            raise AssertionError("Missing or duplicate Power Loader packet result")
        if boot and data!=json.loads((s.path/"power-packet-0.json").read_bytes()):
            raise AssertionError("Power recipes, tabs or capture changed on restart")
    if (s.path/"mods/createaddition-1.20.1-1.3.3.jar").is_file():
        dest=s.path/f"electrical-packet-{boot}.json"
        (s.path/"electrical-packet.json").rename(dest)
        data=json.loads(dest.read_bytes())
        validate_electrical(data,any((s.path/"mods").glob("cc-tweaked-*.jar")))
        electrical_source(s.path,data)
        marker=f"LP_ELECTRICAL_PACKET {data['bytes']} {len(data['recipes'])}"
        if not any(marker in line for line in s.lines):
            raise AssertionError("Missing electrical packet result")
        if boot and data!=json.loads((s.path/"electrical-packet-0.json").read_bytes()):
            raise AssertionError("Electrical recipes changed on restart")
    if any((s.path/"mods").glob("createendertransmission-2.1.1-1.20.1*.jar")):
        if not any("LP_TRANSMITTER_PACKET " in line for line in s.lines):
            raise AssertionError("Missing transmitter packet result")
        dest=s.path/f"transmitter-packet-{boot}.json"
        (s.path/"transmitter-packet.json").rename(dest)
        validate_transmitter(json.loads(dest.read_bytes()),boot)


def power_source(path):
    import zipfile
    jar=path/"mods/create_power_loader-2.0.3-mc1.20.1.jar"
    with zipfile.ZipFile(jar) as source:
        base="data/create_power_loader/"
        tag=json.loads(source.read(base+"tags/entity_types/chunk_loader_capturable.json"))
        if tag!={"values":["minecraft:ghast"]}:
            raise AssertionError(tag)
        for material in ("andesite","brass"):
            brass=material=="brass"
            name=f"empty_{material}_chunk_loader"
            data=json.loads(source.read(base+"recipes/crafting/"+name+".json"))
            key={"G":{"tag":"forge:glass"},"R":{"item":"minecraft:respawn_anchor"},
                 "C":{"item":f"create:{material}_casing"},"S":{"item":"create:shaft"}}
            expected={"key":key,"result":{"item":"create_power_loader:"+name}}
            if brass:
                key["P"]={"item":"create:precision_mechanism"}
                expected.update(type="create:mechanical_crafting",acceptMirrored=False,
                                pattern=["GGGGG","G   G","G R G","CPPPC","CCSCC"])
            else:
                expected.update(type="minecraft:crafting_shaped",pattern=["GGG","GRG","CSC"])
            if data!=expected:
                raise AssertionError(data)
    return server.sha(jar)


def validate_power_packet(data):
    prefix="create_power_loader:"
    expected={"tabs":{},"recipes":{},"bytes":data["bytes"]}
    if type(data["bytes"]) is not int or data["bytes"]<=0:
        raise AssertionError("No Power recipe bytes")
    for material in ("andesite","brass"):
        brass=material=="brass"
        path=material+"_chunk_loader"
        name="empty_"+path
        for item in (name,path):
            expected["tabs"][item]={"main":1,"search":1}
        recipe=dict(id=prefix+"crafting/"+name,product=prefix+name,count=1,
                    shape="5x5" if brass else "3x3",filled=20 if brass else 9)
        if brass:
            recipe["mirrored"]=False
        expected["recipes"][material]=recipe
        expected[material]=dict(hand="OFF_HAND" if brass else "MAIN_HAND",cow="PASS",ghast="FAIL",
                                removed=True,empty_left=int(brass),reward=1,held=prefix+(name if brass else path))
    if json.dumps(data,sort_keys=True)!=json.dumps(expected,sort_keys=True):
        raise AssertionError(("Incorrect tabs, captures or recipe",data))


def validate_transmitter(data,boot):
    expect={key+"_transmitter":"5x5 valid-and-invalid" for key in ("item","fluid","energy")}
    if not boot:
        expect["chunk_loader"]="3x3 valid-and-invalid"
    if data["bytes"]<=0 or data["chunk_loader"]!=(not boot) or data["recipes"]!=expect or data["tab_checks"]!=8:
        raise AssertionError("Wrong transmitted recipes "+str(data))

def validate_electrical(data,computer=False):
    import crafts
    recipes=data["recipes"]
    visible=data["visible"]
    # The two pinned pack variants differ only by the optional digital adapter.
    expected=set("""alternator barbed_wire bioethanol_bucket biomass biomass_pellet biomass_pellet_block
        brass_rod capacitor chocolate_cake connector copper_rod copper_spool copper_wire creative_energy
        diamond_grit diamond_grit_sandpaper electric_motor electrum_amulet electrum_block electrum_ingot
        electrum_nugget electrum_rod electrum_sheet electrum_spool electrum_wire festive_spool gold_rod
        gold_spool gold_wire honey_cake iron_rod iron_wire large_connector modular_accumulator
        portable_energy_interface redstone_relay rolling_mill seed_oil_bucket small_light_connector spool
        straw tesla_coil zinc_sheet""".split())
    if computer:
        expected.add("digital_adapter")
    if visible!=sorted(expected):
        raise AssertionError(visible)
    if len(visible)!=43+int(computer) or data["bytes"]<=0:
        raise AssertionError("Incomplete tab or empty packet")
    import collections
    if collections.Counter(k.split("/")[0] for k in recipes)!={"rolling":10,"charging":22,"liquid_burning":3}:
        raise AssertionError("Unexpected active recipe set")
    channel=recipes["charging/channeling"]
    if (channel["input"]!=["minecraft:book"] or channel["result"]!={"item":"minecraft:enchanted_book","count":1,
            "components":{"minecraft:stored_enchantments":{"levels":{"minecraft:channeling":1}}}} or
            channel["energy"]!=10000000 or channel["maxChargeRate"]!=1000):
        raise AssertionError(channel)
    for key,row in recipes.items():
        if (row["layerport_recipe_id"]!="createaddition:"+key or
                row["type"]!="createaddition:"+key.split("/")[0]):
            raise AssertionError(row)
    for raw,product,n in crafts.ROLL:
        found=[row for key,row in recipes.items() if key.startswith("rolling/") and row["input"]==[raw]]
        if len(found)!=1 or found[0]["result"]!={"item":"createaddition:"+product,"count":n}:
            raise AssertionError((raw,found))
    for prefix,oxidation in (("","exposed_"),("exposed_","weathered_"),("weathered_","oxidized_")):
        for form in ("copper","cut_copper","cut_copper_slab","cut_copper_stairs",
                     "copper_shingles","copper_shingle_slab","copper_shingle_stairs"):
            namespace="create:" if "shingle" in form else "minecraft:"
            suffix="_block" if not prefix and form in ("copper","cut_copper") else ""
            copper=recipes.get("charging/"+prefix+form+suffix)
            output="copper_block" if not prefix and form=="copper" else prefix+form
            if (not copper or copper["input"]!=[namespace+oxidation+form] or
                    copper["result"]!={"item":namespace+output,"count":1} or
                    copper["energy"]!=4000 or copper["maxChargeRate"]!=200):
                raise AssertionError((prefix,form,copper))
    for key,tag,ticks,superheat in (("lava","minecraft:lava",20000,False),("biofuel","c:biofuel",24000,True),
                                   ("plantoil","c:plantoil",4800,False)):
        fuel=recipes["liquid_burning/"+key]
        if fuel["input"]!={"fluidTag":tag,"amount":1000} or fuel["burnTime"]!=ticks or fuel["superheated"] is not superheat:
            raise AssertionError(fuel)


def electrical_source(path,data):
    # Compare every enabled row against the original jar. Conditional mod
    # integrations need not be enabled in these two pack variants.
    import zipfile
    with zipfile.ZipFile(path/"mods/createaddition-1.20.1-1.3.3.jar") as archive:
        for key,row in data["recipes"].items():
            legacy=json.loads(archive.read("data/createaddition/recipes/"+key+".json"))
            if row["type"]!=legacy["type"]:
                raise AssertionError((key,legacy,row))
            if key.startswith("liquid_burning/"):
                tag=legacy["input"]["fluidTag"].replace("forge:","c:",1)
                if (row["input"]!={"fluidTag":tag,"amount":legacy["input"]["amount"]} or
                        row["burnTime"]!=legacy["burnTime"] or row["superheated"]!=legacy.get("superheated",False)):
                    raise AssertionError((key,legacy,row))
                continue
            source=legacy["input"]
            if "item" in source and row["input"]!=[source["item"]]:
                raise AssertionError((key,legacy,row))
            result=legacy["result"]
            expected={"item":result["item"],"count":result.get("count",1)}
            if "nbt" in result:
                levels={r["id"]:r["lvl"] for r in result["nbt"]["StoredEnchantments"]}
                expected["components"]={"minecraft:stored_enchantments":{"levels":levels}}
            if row["result"]!=expected:
                raise AssertionError((key,expected,row))
            if key.startswith("charging/") and any(row[k]!=legacy[k] for k in ("energy","maxChargeRate")):
                raise AssertionError((key,legacy,row))
