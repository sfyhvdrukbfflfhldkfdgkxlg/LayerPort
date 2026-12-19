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
    if any((s.path/"mods").glob("createendertransmission-2.1.1-1.20.1*.jar")):
        if not any("LP_TRANSMITTER_PACKET " in line for line in s.lines):
            raise AssertionError("Missing transmitter packet result")
        dest=s.path/f"transmitter-packet-{boot}.json"
        (s.path/"transmitter-packet.json").rename(dest)
        validate_transmitter(json.loads(dest.read_bytes()),boot)


def validate_transmitter(data,boot):
    expect={key+"_transmitter":"5x5 valid-and-invalid" for key in ("item","fluid","energy")}
    if not boot:
        expect["chunk_loader"]="3x3 valid-and-invalid"
    if data["bytes"]<=0 or data["chunk_loader"]!=(not boot) or data["recipes"]!=expect or data["tab_checks"]!=8:
        raise AssertionError("Wrong transmitted recipes "+str(data))
