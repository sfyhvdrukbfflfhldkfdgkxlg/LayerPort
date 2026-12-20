"""Pulse sparse 3x3 and 5x5 loader recipes on an actual 25-crafter chain."""
from collections import Counter
import json

import crafter_grid as grid
from behavior import expect
from extrusion import power_source, wait
from kinetics import block, number, put
import region
import server

BASE=grid.BASE
PULSE=f"4 {BASE+5} 5"
PRODUCTS=["create_power_loader:empty_"+kind+"_chunk_loader" for kind in ("andesite","brass")]
CELLS=tuple(grid.recipe(0))


def recipe(cycle):
    if cycle not in (0,1,2):
        raise ValueError(cycle)
    pattern=("GGGGG","G   G","G R G","CPPPC","CCSCC") if cycle else ("GGG","GRG","CSC")
    items={"G":"minecraft:glass","R":"minecraft:obsidian" if cycle==2 else "minecraft:respawn_anchor",
           "C":"create:brass_casing" if cycle else "create:andesite_casing",
           "P":"create:precision_mechanism","S":"create:shaft"}
    return {(x+4,BASE+len(pattern)-1-y,5):items[c] for y,line in enumerate(pattern)
            for x,c in enumerate(line) if c!=" "}


def check(s,v,inputs,outputs,running=False):
    speeds=[]
    for pos in CELLS:
        x,y,z=pos
        data=block(s,f"{x} {y} {z}")
        expected=[inputs[pos]] if pos in inputs else []
        rpm=number(data,"Speed")
        if ('id: "create:mechanical_crafter"' not in data or 'Phase: "IDLE"' not in data or
                'Grid: []' not in data or grid.stacks(data,v)!=expected or
                rpm!=((-128 if (x+y)%2==0 else 128) if running else 0)):
            raise AssertionError((pos,expected,running,data))
        speeds.append(int(rpm))
    contents=grid.stacks(block(s,grid.BOX),v)
    if contents!=PRODUCTS[:outputs]:
        raise AssertionError((outputs,contents))
    return speeds


def feed(s,v,cycle):
    inputs=recipe(cycle)
    for (x,y,z),item in inputs.items():
        pos,direction=grid.feeder(x,y)
        put(s,pos,f"hopper[facing={direction}]")
        s.command(f"item replace block {pos} container.0 with {item} 1")
    wait(s,v,40)
    for x,y,z in inputs:
        pos,_=grid.feeder(x,y)
        if grid.stacks(block(s,pos),v):
            raise AssertionError((pos,"Blocked feeder"))
        put(s,pos,"air")
    check(s,v,inputs,cycle)
    expect(s,"unless entity "+grid.AREA,f"SPARSE_FED_{cycle}")


def craft(s,v,cycle):
    put(s,grid.MOTOR,"create:creative_motor[facing=south]{ScrollValue:128}")
    wait(s,v,30)
    inputs=recipe(cycle)
    rpm=check(s,v,inputs,cycle,True)
    expect(s,"unless entity "+grid.AREA,f"SPARSE_WAIT_{cycle}")
    put(s,PULSE,"redstone_block")
    wait(s,v,10)
    put(s,PULSE,"air")
    wait(s,v,160)
    put(s,grid.MOTOR,"air")
    wait(s,v,24)
    outputs=min(2,cycle+1)
    check(s,v,{},outputs)
    expect(s,("if" if cycle==2 else "unless")+" entity "+grid.AREA,f"SPARSE_RESULT_{cycle}")
    print("Sparse pulse",cycle,len(inputs),PRODUCTS[:outputs],flush=True)
    return {"cycle":cycle,"rpm":rpm,"ingredients":dict(Counter(inputs.values())),"chest":PRODUCTS[:outputs]}


def probe(s,v,boot):
    server.write_marker(s,v,boot)
    row={"original":power_source(s.path),"cycles":[]}
    if not boot:
        grid.install(s)
        feed(s,v,0)
        row["cycles"].append(craft(s,v,0))
        feed(s,v,1)
    else:
        check(s,v,recipe(1),1)
        expect(s,"unless entity "+grid.AREA,"SPARSE_RESTORED")
        row["cycles"].append(craft(s,v,1))
        feed(s,v,2)
        row["cycles"].append(craft(s,v,2))
    s.command("save-all flush","Saved the game")
    (s.path/f"sparse-{boot}.json").write_text(json.dumps(row,indent=2),encoding="ascii")


def disk(path,v,boot):
    world=path/"world"
    chunk=region.chunk(world,0,0)
    blocks={(b["x"],b["y"],b["z"]):b for b in chunk["block_entities"]}
    if len(blocks)!=len(chunk["block_entities"]):
        raise AssertionError("Duplicate block entities")
    chest=blocks[9,BASE,5]
    result=PRODUCTS[:boot+1]
    if (chest["id"]!="minecraft:chest" or [item["id"] for item in chest["Items"]]!=result or
            any(item[grid.count(v)]!=1 or item["Slot"]!=i for i,item in enumerate(chest["Items"]))):
        raise AssertionError(chest)
    inputs={} if boot else recipe(1)
    loaded=[]
    for pos in CELLS:
        machine=blocks[pos]
        items=machine["Inventory"].get("Items",[])
        if (machine["id"]!="create:mechanical_crafter" or machine["Phase"]!="IDLE" or
                machine["Speed"]!=0 or machine["GroupedItems"].get("Grid") or len(items)!=int(pos in inputs)):
            raise AssertionError((pos,machine))
        if items:
            if items[0]["id"]!=inputs[pos] or items[0][grid.count(v)]!=1:
                raise AssertionError((pos,items))
            loaded.append([*pos,items[0]["id"]])
    drops=Counter()
    saved={"region":server.sha(world/"region/r.0.0.mca"),"idle":len(CELLS),"chest":result,"loaded":loaded}
    if boot:
        for entity in region.entities(world,0,0):
            x,y,z=entity["Pos"]
            if entity["id"]=="minecraft:item" and 1<=x<14 and BASE-5<=y<BASE+8 and 1<=z<13:
                item=entity["Item"]
                drops[item["id"]]+=item[grid.count(v)]
        if drops!=Counter(recipe(2).values()):
            raise AssertionError(("Incorrect sparse return",drops))
        saved["entities"]=server.sha(world/"entities/r.0.0.mca")
    saved["returned"]=dict(drops)
    return saved


def stored(path,v,boot):
    file=path/f"sparse-{boot}.json"
    row=json.loads(file.read_bytes())
    row["disk"]=disk(path,v,boot)
    file.write_text(json.dumps(row,indent=2),encoding="ascii")
