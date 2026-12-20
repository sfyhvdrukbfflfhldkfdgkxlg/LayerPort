"""Black-box Forge 47 electrical add-on comparison. All machines, inventory
transactions and power transfer are performed by the unmodified add-on jar."""
import json
import re
from behavior import expect
from extrusion import wait
from kinetics import block, put, number
import server
import region

# Each layer processes two items, one of every non-optional rolling recipe.
ROLL=(
    ("minecraft:iron_ingot","iron_rod",2),
    ("minecraft:gold_ingot","gold_rod",2),
    ("minecraft:copper_ingot","copper_rod",2),
    ("create:brass_ingot","brass_rod",2),
    ("createaddition:electrum_ingot","electrum_rod",2),
    ("create:iron_sheet","iron_wire",2),
    ("create:golden_sheet","gold_wire",2),
    ("create:copper_sheet","copper_wire",2),
    ("createaddition:electrum_sheet","electrum_wire",2),
    ("minecraft:bamboo","straw",1),
)
STATIONS=tuple((100+6*i,item,"createaddition:"+result,2*amount) for i,(item,result,amount) in enumerate(ROLL))
MOTOR="create:creative_motor[facing=east]{ScrollValue:128}"
CELL="6 86 5"
COIL="11 92 11"
DEPOT="11 90 11"

def energy(s):
    data=block(s,CELL)
    if "EnergyContent:" not in data: raise AssertionError(data)
    return int(number(data,"energy"))

def items(v,n,slot=False):
    return ("Slot:0b," if slot else "")+("Count:"+str(n)+"b" if v=="1.20.1" else "count:"+str(n))

def build(s,v):
    put(s,"3 86 5",MOTOR)
    put(s,"4 86 5","create:shaft[axis=x]")
    put(s,"5 86 5","createaddition:alternator[facing=west]")
    put(s,CELL,"createaddition:modular_accumulator")
    for y,material,_,_ in STATIONS:
        put(s,f"6 {y} 6","createaddition:rolling_mill[facing=west]")
        put(s,f"6 {y+1} 6",'hopper[facing=down]{Items:[{id:"'+material+'",'+items(v,2,True)+'}]}')
    put(s,DEPOT,"create:depot")
    put(s,COIL,"createaddition:tesla_coil[facing=up]")
    put(s,"11 93 11","createaddition:creative_energy")
    wait(s,v,48)
    for y,_,_,_ in STATIONS:
        expect(s,f"unless data block 6 {y} 6 OutputInventory.Items[0]",f"ROLLER_IDLE_{y}")
        put(s,f"5 {y} 6",MOTOR)
    s.command('summon minecraft:item 11.5 91.25 11.5 {Item:{id:"minecraft:exposed_copper",'+items(v,1)+'}}',"Summoned")

def verify_stack(data,material,count,v):
    if data.count('id: "'+material+'"')!=1 or number(data,"Count" if v=="1.20.1" else "count")!=count:
        raise AssertionError((material,count,data))
    return count

def probe(s,version,boot):
    server.write_marker(s,version,boot)
    if boot:
        previous=json.loads((s.path/"crafts-0.json").read_bytes())
        wait(s,version,12)
        if energy(s)!=previous["paused_fe"]: raise AssertionError("Battery changed across reboot")
        put(s,"4 86 5","create:shaft[axis=x]")
    else:
        build(s,version)
    initial=energy(s)
    wait(s,version,250 if not boot else 65)
    running=energy(s)
    gen=block(s,"5 86 5")
    if running<=initial or number(gen,"Speed")!=128: raise AssertionError(("generation",initial,running,gen))
    put(s,"4 86 5","air")
    wait(s,version,35)
    paused=energy(s)
    wait(s,version,35)
    if energy(s)!=paused or number(block(s,"5 86 5"),"Speed")!=0:
        raise AssertionError("Generation after disconnection")
    outputs={}
    for y,raw,product,n in STATIONS:
        machine=block(s,f"6 {y} 6")
        if number(machine,"Speed")!=128: raise AssertionError((raw,machine))
        m=re.search(r"OutputInventory: \{[^]]+]",machine)
        if not m: raise AssertionError(machine)
        outputs[product]=verify_stack(m[0],product,n,version)
        expect(s,f"unless data block 6 {y} 6 InputInventory.Items[0]",f"ROLLER_CONSUMED_{y}")
        expect(s,f"unless data block 6 {y+1} 6 Items[0]",f"FEEDER_CLEAR_{y}")
    print("Forge rolling",boot,outputs,"FE",initial,running,paused,flush=True)
    coil=block(s,COIL)
    depot=block(s,DEPOT)
    print("Tesla",coil[:300],depot[:350],flush=True)
    verify_stack(depot,"minecraft:copper_block",1,version)
    if boot:
        for y,_,_,_ in STATIONS: put(s,f"6 {y-1} 6","hopper")
        wait(s,version,80)
        for y,_,product,n in STATIONS:
            expect(s,f"unless data block 6 {y} 6 OutputInventory.Items[0]",f"ROLLER_CLEAR_{y}")
            verify_stack(block(s,f"6 {y-1} 6"),product,n,version)
    expect(s,"unless entity @e[type=item,x=0,y=80,z=0,dx=15,dy=80,dz=15]","CRAFTS_NO_OVERFLOW")
    s.command("save-all flush","Saved the game")
    result={"rpm":128,"initial_fe":initial,"running_fe":running,"paused_fe":paused,
            "outputs":outputs,"tesla":"minecraft:copper_block","extracted":bool(boot)}
    (s.path/f"crafts-{boot}.json").write_text(json.dumps(result,indent=2),encoding="ascii")

def disk(path,v,boot,observed):
    chunk=region.chunk(path/"world",0,0)
    blocks={(b["x"],b["y"],b["z"]):b for b in chunk["block_entities"]}
    if len(blocks)!=len(chunk["block_entities"]): raise AssertionError("Duplicate block entity")
    fe=blocks[6,86,5]["EnergyContent"]["energy"]
    if fe!=observed["paused_fe"] or fe<=0: raise AssertionError(("battery",fe,observed))
    count="Count" if v=="1.20.1" else "count"
    charged=blocks[11,90,11]["HeldItem"]["Item"]
    if charged["id"]!=observed["tesla"] or charged[count]!=1: raise AssertionError(charged)
    outputs={}
    for y,_,product,n in STATIONS:
        machine=blocks[6,y,6]
        if machine["Speed"]!=128 or machine["InputInventory"].get("Items") or blocks[6,y+1,6].get("Items"):
            raise AssertionError(machine)
        inv=machine["OutputInventory"]
        if boot and inv.get("Items"): raise AssertionError(inv)
        row,=(blocks[6,y-1,6] if boot else inv)["Items"]
        if row["id"]!=product or row[count]!=n: raise AssertionError(row)
        outputs[product]=n
    if outputs!=observed["outputs"]: raise AssertionError(outputs)
    return {"outputs":outputs,"fe":fe,"tesla":charged["id"],
            "sha256":server.sha(path/"world/region/r.0.0.mca")}


def stored(path,v,boot):
    result=path/f"crafts-{boot}.json"
    observed=json.loads(result.read_bytes())
    observed["disk"]=disk(path,v,boot,observed)
    result.write_text(json.dumps(observed,indent=2),encoding="ascii")
