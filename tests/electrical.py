"""Physical, sparse mechanical crafting for the Forge electrical add-on."""
import json
import zipfile

from behavior import expect
from crafter_grid import feeder, stacks, count
from extrusion import wait
from kinetics import block, number, put
import region
import server

ROOT = "createaddition:"
PATTERNS = {
    "alternator": ("  A  ", " ISI ", "ISRSI", " ICI "),
    "electric_motor": ("  A  ", " BSB ", "BSRSB", " BCB "),
    "tesla_coil": ("SSS", " A ", "CBC", "PEP")
}
PARTS = dict(A="create:andesite_alloy", I="create:iron_sheet", R=ROOT+"iron_rod",
             C=ROOT+"capacitor", S=ROOT+"copper_spool", B="create:brass_sheet",
             P="create:brass_sheet", E="create:electron_tube")
AREA = "@e[type=minecraft:item,x=1,y=195,z=1,dx=12,dy=31,dz=11]"


def layout():
    for i,(product,rows) in enumerate(PATTERNS.items()):
        base = 200+10*i
        items = dict(PARTS)
        if product=="tesla_coil":
            items["B"]="create:brass_casing"
        grid = {(x+4,base+3-y,5):items.get(c) for y,row in enumerate(rows) for x,c in enumerate(row)}
        yield product,base,(4+len(rows[0]),base,5),grid


def inspect_recipes(path):
    jar, = (path/"mods").glob("createaddition-1.20.1-1.3.3.jar")
    with zipfile.ZipFile(jar) as z:
        for product,rows in PATTERNS.items():
            data=json.loads(z.read(f"data/createaddition/recipes/mechanical_crafting/{product}.json"))
            keys = {c:{"item":PARTS[c]} for c in set("".join(rows)) - {" "}}
            for c,tag in {"I":"plates/iron", "B":"plates/brass", "R":"rods/iron", "P":"plates/brass"}.items():
                if c in keys:
                    keys[c]={"tag":"forge:"+tag}
            if product=="tesla_coil":
                keys["B"]={"item":"create:brass_casing"}
            if (data["key"]!=keys or data["type"]!="create:mechanical_crafting" or data["result"]!={"item":ROOT+product}
                    or tuple(data["pattern"])!=rows or "acceptMirrored" in data):
                raise AssertionError(data)
    return server.sha(jar)


def coords(pos):
    return " ".join(map(str,pos))


def prepare(s):
    s.command("fill 0 194 0 14 227 13 glass hollow","Successfully filled",60)
    for product,y,box,grid in layout():
        put(s,coords(box),"chest")
        put(s,f"3 {y} 5","create:cogwheel[axis=z]")
        for x,h,z in grid:
            arrow="right" if h==y else "down"
            put(s,f"{x} {h} {z}",f"create:mechanical_crafter[facing=south,pointing={arrow}]")


def contents(s,v,product,box,amount):
    data=block(s,coords(box))
    if not amount:
        if stacks(data,v): raise AssertionError(data)
    elif (data.count('id: "'+ROOT+product+'"')!=1 or number(data,count(v))!=amount or
          data.count("Slot:")!=1):
        raise AssertionError((product,amount,data))


def check(s,v,loaded,amount):
    for product,y,box,grid in layout():
        contents(s,v,product,box,amount)
        for pos,item in grid.items():
            data=block(s,coords(pos))
            if ('Phase: "IDLE"' not in data or "Grid: []" not in data or number(data,"Speed")!=0 or
                    stacks(data,v)!=([item] if item and loaded else [])):
                raise AssertionError((product,loaded,pos,data))


def probe(s,v,boot):
    source=inspect_recipes(s.path)
    server.write_marker(s,v,boot)
    if not boot:
        prepare(s)
    else:
        check(s,v,False,1)
    for product,y,box,grid in layout():
        for (x,h,z),item in grid.items():
            if item:
                pos,face=feeder(x,h)
                put(s,pos,f"hopper[facing={face}]")
                s.command(f"item replace block {pos} container.0 with {item} 1")
    wait(s,v,40)
    for product,y,box,grid in layout():
        for (x,h,z),item in grid.items():
            if item:
                pos,_=feeder(x,h)
                if stacks(block(s,pos),v): raise AssertionError(("Unconsumed input",pos))
                put(s,pos,"air")
    check(s,v,True,boot)
    expect(s,"unless entity "+AREA,"ELECTRICAL_LOADED")
    for product,y,box,grid in layout():
        put(s,f"3 {y} 4","create:creative_motor[facing=south]{ScrollValue:128}")
    # Sparse recipes must wait for a rising redstone edge.
    wait(s,v,100)
    for product,y,box,grid in layout():
        contents(s,v,product,box,boot)
        data=block(s,f"4 {y} 5")
        if number(data,"Speed")!=-128 or 'Phase: "IDLE"' not in data:
            raise AssertionError(data)
        put(s,f"4 {y} 4","redstone_block")
    wait(s,v,220)
    for product,y,box,grid in layout():
        put(s,f"4 {y} 4","air")
        put(s,f"3 {y} 4","air")
    wait(s,v,28)
    check(s,v,False,boot+1)
    expect(s,"unless entity "+AREA,"ELECTRICAL_CRAFTED")
    s.command("save-all flush","Saved the game")
    trace={"original":source,"before":boot,"after":boot+1,"rpm":-128,
           "loaded":{k:[i for i in g.values() if i] for k,y,b,g in layout()}}
    (s.path/f"electrical-{boot}.json").write_text(json.dumps(trace,indent=2),encoding="ascii")


def disk(path,v,boot):
    world=path/"world"
    chunk=region.chunk(world,0,0)
    blocks={(b["x"],b["y"],b["z"]):b for b in chunk["block_entities"]}
    if len(blocks)!=len(chunk["block_entities"]):
        raise AssertionError("Duplicate block entity")
    result={}
    for product,y,box,grid in layout():
        chest=blocks[box]
        stack,=chest["Items"]
        if (chest["id"]!="minecraft:chest" or stack["id"]!=ROOT+product or
                stack[count(v)]!=boot+1 or stack["Slot"]!=0):
            raise AssertionError(chest)
        result[stack["id"]]=stack[count(v)]
        for pos in grid:
            row=blocks[pos]
            if (row["id"]!="create:mechanical_crafter" or row["Speed"]!=0 or row["Phase"]!="IDLE" or
                    row["Inventory"].get("Items") or row["GroupedItems"].get("Grid")):
                raise AssertionError(row)
    return dict(chests=result,region=server.sha(world/"region/r.0.0.mca"))


def stored(path,v,boot):
    file=path/f"electrical-{boot}.json"
    trace=json.loads(file.read_bytes())
    trace["disk"]=disk(path,v,boot)
    file.write_text(json.dumps(trace,indent=2),encoding="ascii")
