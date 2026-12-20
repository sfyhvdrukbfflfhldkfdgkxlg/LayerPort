"""Drive 25 real Mechanical Crafters with vanilla hoppers and a single motor.
No helper mod, recipe injection or direct writes to machine inventory.
"""
import collections
import json
import re
import zipfile

from behavior import expect
from extrusion import wait
from kinetics import block, number, put
import region
import server

BASE = 296
BOX = f"9 {BASE} 5"
MOTOR = f"3 {BASE} 4"
ADDON = "createendertransmission:"
PRODUCTS = [ADDON + role + "_transmitter" for role in ("energy", "fluid", "item")]
PATTERN = ("OOSOO", "OMPMO", "OMEMO", "OMPMO", "OOSOO")
MATERIALS = {"O":"minecraft:obsidian", "M":"minecraft:ender_pearl",
             "P":"create:precision_mechanism", "E":"minecraft:ender_eye"}
PARTS = ["create:shaft", "create:mechanical_pump", "create:chute"]
AREA = f"@e[type=minecraft:item,x=1,y={BASE-5},z=1,dx=12,dy=12,dz=11]"


def recipe(n,base=BASE):
    key = dict(MATERIALS, S=PARTS[n % 3])
    if n == 3:
        key["E"] = "minecraft:ender_pearl"
    return {(x+4,base+4-y,5):key[c] for y,row in enumerate(PATTERN) for x,c in enumerate(row)}


def originals(path):
    jar, = (path/"mods").glob("createendertransmission-2.1.1-1.20.1.jar")
    with zipfile.ZipFile(jar) as source:
        for i,product in enumerate(PRODUCTS):
            data = json.loads(source.read("data/" + product.replace(":", "/recipes/") + ".json"))
            if (data["type"] != "create:mechanical_crafting" or tuple(data["pattern"]) != PATTERN or
                    data["result"] != {"item":product} or
                    data["key"] != {c:{"item":item} for c,item in dict(MATERIALS, S=PARTS[i]).items()}):
                raise AssertionError(data)
    return server.sha(jar)


def feeder(x,y):
    # Stagger the hoppers so an upper cell can never feed a lower cell.
    return (f"{x} {y} 6","north") if (x+y)%2 == 0 else (f"{x} {y} 4","south")


def install(s):
    # Structure packs may build high above a flat world. Never clear their loot
    # or let a pre-existing item mask an invalid recipe's return accounting.
    s.command("save-all flush","Saved the game",90)
    chunk=region.chunk(s.path/"world",0,0)
    for y in range(BASE-6,BASE+9):
        for x in range(15):
            for z in range(14):
                if region.block_name(chunk,x,y,z)!="minecraft:air":
                    raise AssertionError(("Occupied grid test volume",x,y,z))
    expect(s,"unless entity "+AREA,"GRID_EMPTY")
    s.command(f"fill 0 {BASE-6} 0 14 {BASE+8} 13 glass hollow", "Successfully filled", 60)
    put(s, BOX, "chest")
    put(s, f"3 {BASE} 5", "create:cogwheel[axis=z]")
    for x,y,z in recipe(0):
        arrow = "right" if y==BASE else "down"
        put(s, f"{x} {y} {z}", f"create:mechanical_crafter[facing=south,pointing={arrow}]")


def count(v):
    return "Count" if v=="1.20.1" else "count"


def stacks(data,v):
    found = re.search(r"\bItems: \[([^\]]*)\]",data)
    if not found:
        raise AssertionError(data)
    items = re.findall(r'\bid: "([a-z0-9_:/.-]+)"',found[1])
    counts = re.findall(r"\b"+count(v)+r": (\d+)b?\b",found[1])
    if len(items)!=len(counts) or len(items)!=found[1].count("{") or any(int(n)!=1 for n in counts):
        raise AssertionError(data)
    return items


def output(s,v,n):
    contents = stacks(block(s,BOX),v)
    if contents != PRODUCTS[:n]:
        raise AssertionError((n,contents))
    return contents


def grid(s,v,n):
    for (x,y,z),material in recipe(0 if n is None else n).items():
        data = block(s,f"{x} {y} {z}")
        if ('id: "create:mechanical_crafter"' not in data or 'Phase: "IDLE"' not in data or
                'Grid: []' not in data or number(data,"Speed")!=0 or
                stacks(data,v) != ([] if n is None else [material])):
            raise AssertionError((n,x,y,data))


def load(s,v,n):
    for (x,y,z),item in recipe(n).items():
        pos,face = feeder(x,y)
        put(s,pos,f"hopper[facing={face}]")
        s.command(f"item replace block {pos} container.0 with {item} 1")
    wait(s,v,40)
    for x,y,z in recipe(n):
        pos,_ = feeder(x,y)
        if stacks(block(s,pos),v):
            raise AssertionError(("Hopper blocked", pos))
        put(s,pos,"air")
    grid(s,v,n)
    output(s,v,min(3,n))
    expect(s,"unless entity "+AREA,f"GRID_LOADED_{n}")


def run(s,v,n):
    put(s,MOTOR,"create:creative_motor[facing=south]{ScrollValue:128}")
    wait(s,v,160)
    rpm = []
    for x,y,z in recipe(n):
        data = block(s,f"{x} {y} {z}")
        speed = number(data,"Speed")
        if speed != (-128 if (x+y)%2==0 else 128):
            raise AssertionError((x,y,speed))
        rpm.append(int(speed))
    put(s,MOTOR,"air")
    wait(s,v,24)
    grid(s,v,None)
    contents = output(s,v,min(3,n+1))
    expect(s,("if" if n==3 else "unless")+" entity "+AREA,f"GRID_RESULT_{n}")
    return {"cycle":n,"rpm":rpm,"chest":contents}


def probe(s,v,boot):
    server.write_marker(s,v,boot)
    trace = {"original":originals(s.path),"base":BASE,"cycles":[]}
    if boot==0:
        install(s)
        load(s,v,0)
        trace["cycles"].append(run(s,v,0))
        load(s,v,1)
    else:
        grid(s,v,1)
        output(s,v,1)
        expect(s,"unless entity "+AREA,"GRID_RELOADED")
        trace["cycles"].append(run(s,v,1))
        for n in (2,3):
            load(s,v,n)
            trace["cycles"].append(run(s,v,n))
    s.command("save-all flush","Saved the game")
    (s.path/f"grid-{boot}.json").write_text(json.dumps(trace,indent=2),encoding="ascii")


def disk(path,v,boot,base=BASE):
    world = path/"world"
    chunk = region.chunk(world,0,0)
    blocks = {(b["x"],b["y"],b["z"]):b for b in chunk["block_entities"]}
    if len(blocks)!=len(chunk["block_entities"]):
        raise AssertionError("Repeated block entity")
    chest = blocks[9,base,5]
    contents = chest["Items"]
    expected = PRODUCTS if boot else PRODUCTS[:1]
    if (chest["id"]!="minecraft:chest" or [row["id"] for row in contents]!=expected or
            any(row[count(v)]!=1 or row["Slot"]!=i for i,row in enumerate(contents))):
        raise AssertionError(chest)
    inputs = []
    for pos,item in recipe(1,base).items():
        machine = blocks[pos]
        inventory = machine["Inventory"].get("Items",[])
        if (machine["id"]!="create:mechanical_crafter" or machine["Phase"]!="IDLE" or
                machine["Speed"]!=0 or machine["GroupedItems"].get("Grid") or
                len(inventory)!=(0 if boot else 1)):
            raise AssertionError(machine)
        if inventory:
            if inventory[0]["id"]!=item or inventory[0][count(v)]!=1:
                raise AssertionError(machine)
            inputs.append(inventory[0]["id"])
    drops = collections.Counter()
    record = {"chest":[a["id"] for a in contents],"loaded":inputs,"idle":25,
              "region":server.sha(world/"region/r.0.0.mca")}
    if boot:
        for entity in region.entities(world,0,0):
            if entity["id"]!="minecraft:item":
                continue
            x,y,z = entity["Pos"]
            if 1<=x<14 and base-5<=y<base+8 and 1<=z<13:
                item = entity["Item"]
                drops[item["id"]] += item[count(v)]
        if drops != collections.Counter(recipe(3).values()):
            raise AssertionError(("Rejected recipe did not return all ingredients",drops))
        record["entities"] = server.sha(world/"entities/r.0.0.mca")
    record["returned"] = dict(drops)
    return record


def stored(path,v,boot):
    file = path/f"grid-{boot}.json"
    data = json.loads(file.read_bytes())
    data["disk"] = disk(path,v,boot)
    file.write_text(json.dumps(data,indent=2),encoding="ascii")
