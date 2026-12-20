"""Run real shaft-driven loaders away from spawn and account for every ticket.

An independent hopper two chunks east is ticked only by the brass loader.
Read the game's own saved data, preserving coordinates and block ownership.
"""
import json
import struct
import time

from behavior import expect
from crafts import items
from extrusion import wait
from kinetics import block, number, put
import region
import server

MOD="create_power_loader"
CENTER=(40,-32)
ANDESITE=(646,172,-508)
BRASS=(650,172,-508)
BOX=(680,170,-508)
HOPPER=(680,171,-508)
MATERIAL="minecraft:copper_ingot"


def pos(point):
    return " ".join(map(str,point))


def unpack_chunk(value):
    z,x=struct.unpack(">ii",struct.pack(">q",value))
    return x,z


def tickets(world,v):
    data=region.template((world/"data/chunks.dat").read_bytes())["data"]
    manual=sorted([x,z] for z,x in struct.iter_unpack(">ii",data["Forced"]))
    loaded={}
    groups="ForgeForced" if v=="1.20.1" else "ModForced"
    if data.get("ModForced" if v=="1.20.1" else "ForgeForced"):
        raise AssertionError("Unknown ticket storage version")
    for group in data.get(groups,[]):
        field,key=("Mod",MOD) if v=="1.20.1" else ("Controller",MOD+":chunk_load_manager")
        if group.get(field)!=key:
            raise AssertionError(("Unexpected controller",group))
        for ticket in group["ModForced"]:
            x,z=unpack_chunk(ticket["Chunk"])
            if any(ticket.get(k) for k in ("Blocks","Entities","TickingEntities")):
                raise AssertionError(("Unexpected owner or non-ticking ticket",ticket))
            owners=ticket["TickingBlocks"]
            if not owners or (x,z) in loaded:
                raise AssertionError(("Empty or duplicate chunk entry",ticket))
            loaded[x,z]=sorted([owner[k] for k in "XYZ"] for owner in owners)
    return dict(manual=manual,entries=[[x,z,owners] for (x,z),owners in sorted(loaded.items())])


def wait_chunk(s,point,loaded,label):
    # force-load only enqueues generation. Sprinting ticks can finish before
    # the chunk worker. A command reply fences each check on the main thread.
    deadline=time.monotonic()+100
    verb="if" if loaded else "unless"
    key="LP_TICKET_"+label
    while time.monotonic()<deadline:
        start=len(s.lines)
        s.command(f"execute {verb} loaded {pos(point)} run say {key}")
        s.command("time query gametime",r"The time is \d+",30)
        if any("[Server]" in line and line.endswith(key) for line in s.lines[start:]):
            return
        time.sleep(.35)
    raise AssertionError((label,point,loaded))


def layout(s,v):
    s.command("forceload add 646 -508","Marked|forced|force loaded",90)
    wait(s,v,75)
    wait_chunk(s,ANDESITE,True,"SETUP_LOADED")
    put(s,pos(ANDESITE),MOD+":andesite_chunk_loader[facing=up]")
    put(s,pos(BRASS),MOD+":brass_chunk_loader[facing=up]{ScrollValue:2}")


def motor(s,point,rpm):
    x,y,z=point
    put(s,f"{x} {y-1} {z}","air" if rpm==0 else "create:creative_motor[facing=up]{ScrollValue:"+str(rpm)+"}")


def expected(manual,andesite,brass):
    x,z=CENTER
    active={}
    if andesite:
        active[x,z]=[list(ANDESITE)]
    if brass:
        for dx in range(-2,3):
            for dz in range(-2,3):
                active.setdefault((x+dx,z+dz),[]).append(list(BRASS))
    return dict(manual=[[0,0],list(CENTER)] if manual else [[0,0]],
                entries=[[a,b,owners] for (a,b),owners in sorted(active.items())])


def copper(s,v,count,label):
    expect(s,'if data block '+pos(BOX)+' Items[{id:"'+MATERIAL+'",'+items(v,count,True)+'}]',
           'TICKET_'+label)
    expect(s,'unless data block '+pos(HOPPER)+' Items[0]','TICKET_DRAINED_'+label)


def probe(s,v,boot):
    server.write_marker(s,v,boot)
    if not boot:
        layout(s,v)
    rows=[]
    def sample(name,rpms,manual,andesite,brass):
        wait(s,v,68)
        actual=[]
        for point,rpm in zip((ANDESITE,BRASS),rpms):
            if rpm is None:
                expect(s,"if block "+pos(point)+" minecraft:air","TICKET_REMOVED")
                actual.append(None)
            else:
                data=block(s,pos(point))
                if point==BRASS and number(data,"ScrollValue")!=2:
                    raise AssertionError(("Changed brass range",data))
                actual.append(number(data,"Speed"))
        if actual!=rpms:
            raise AssertionError((name,"shaft speed",actual,rpms))
        s.command("save-all flush","Saved the game")
        record=tickets(s.path/"world",v)
        check=expected(manual,andesite,brass)
        print("Tickets",name,actual,record["manual"],len(record["entries"]),
              sum(len(r[2]) for r in record["entries"]),flush=True)
        if record!=check:
            raise AssertionError((name,record,check))
        rows.append(dict(step=name,rpm=actual,**record))
    if not boot:
        sample("idle",[0,0],True,False,False)
        motor(s,ANDESITE,16)
        motor(s,BRASS,128)
        sample("slow",[16,128],True,False,False)
        motor(s,ANDESITE,0)
        motor(s,BRASS,0)
        motor(s,ANDESITE,64)
        sample("andesite",[64,0],True,True,False)
        motor(s,BRASS,256)
        sample("both",[64,256],True,True,True)
        s.command("forceload remove 646 -508","Unmarked|unforced|force load|removed")
        sample("independent",[64,256],False,True,True)
        wait_chunk(s,BOX,True,"REMOTE_READY")
        put(s,pos(BOX),"minecraft:chest")
        put(s,pos(HOPPER),"minecraft:hopper[facing=down]")
    else:
        wait_chunk(s,ANDESITE,True,"CENTER_RESTORED")
        wait_chunk(s,BOX,True,"EDGE_RESTORED")
        sample("restored",[64,256],False,True,True)
        copper(s,v,5,"RELOADED")
    expect(s,"if loaded "+pos(BOX),"TICKET_EDGE_LOADED")
    s.command("powerloader summary minecraft:overworld",r"Total chunks: 25\b")
    s.command(f"item replace block {pos(HOPPER)} container.0 with {MATERIAL} {7 if boot else 5}","Replaced")
    wait(s,v,102)
    copper(s,v,12 if boot else 5,"OUTPUT")
    if boot:
        motor(s,BRASS,0)
        sample("released",[64,0],False,True,False)
        s.command("forceload add 646 -508","Marked|forced|force loaded",90)
        motor(s,BRASS,256)
        sample("renewed",[64,256],True,True,True)
        put(s,pos(BRASS),"air")
        sample("destroyed",[64,None],True,True,False)
        motor(s,ANDESITE,0)
        sample("stopped",[0,None],True,False,False)
        s.command("forceload remove 646 -508","Unmarked|unforced|force load|removed")
        wait(s,v,330)
        wait_chunk(s,BOX,False,"EDGE_SLEEP")
        wait_chunk(s,ANDESITE,False,"CENTER_SLEEP")
    s.command("save-all flush","Saved the game")
    row=dict(states=rows,copper=12 if boot else 5)
    (s.path/f"power-{boot}.json").write_text(json.dumps(row,indent=2),encoding="ascii")


def disk(path,v,boot):
    world=path/"world"
    status=tickets(world,v)
    if status!=expected(False,not boot,not boot):
        raise AssertionError(("Incorrect tickets after shutdown",status))
    data=region.chunk(world,*CENTER)
    other=region.chunk(world,BOX[0]>>4,BOX[2]>>4)
    def entities(part):
        content={(e["x"],e["y"],e["z"]):e for e in part["block_entities"]}
        if len(content)!=len(part["block_entities"]):
            raise AssertionError("Repeated block entity")
        return content
    main=entities(data)
    remote=entities(other)
    if (region.block_name(data,*ANDESITE)!=MOD+":andesite_chunk_loader" or
            main[ANDESITE]["Speed"]!=(0 if boot else 64) or
            region.block_name(data,*BRASS)!=("minecraft:air" if boot else MOD+":brass_chunk_loader") or
            (BRASS in main)==bool(boot) or
            not boot and (main[BRASS]["ScrollValue"]!=2 or main[BRASS]["Speed"]!=256)):
        raise AssertionError(("Inconsistent saved machines",main))
    chest=remote[BOX]
    hopper=remote[HOPPER]
    stacks=chest["Items"]
    if (chest["id"]!="minecraft:chest" or hopper["id"]!="minecraft:hopper" or hopper["Items"] or
            len(stacks)!=1 or stacks[0]["Slot"]!=0 or stacks[0]["id"]!=MATERIAL):
        raise AssertionError((chest,hopper))
    return dict(tickets=status,copper=stacks[0]["Count" if v=="1.20.1" else "count"],
                andesite=main[ANDESITE]["Speed"],brass=main.get(BRASS,{}).get("Speed"),
                chunks=server.sha(world/"data/chunks.dat"),
                region=server.sha(world/"region/r.1.-1.mca"))


def stored(path,v,boot):
    f=path/f"power-{boot}.json"
    row=json.loads(f.read_bytes())
    row["disk"]=disk(path,v,boot)
    if row["disk"]["copper"]!=row["copper"]:
        raise AssertionError(("Lost remote output",row["disk"]))
    f.write_text(json.dumps(row,indent=2),encoding="ascii")
