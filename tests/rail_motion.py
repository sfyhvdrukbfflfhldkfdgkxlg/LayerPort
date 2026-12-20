"""Follow a real Create carriage on a test graph. Inspect NeoForge's saved UUID tickets."""
import json
import re
import struct
import uuid

from behavior import expect
from crafts import items
from kinetics import put
from power_loader import MOD, pos, unpack_chunk, wait_chunk
import region
import server

CENTRE=(648,193,-508)
AWAY=(728,193,-508)
BOX=(744,190,-508)
HOPPER=(744,191,-508)
ITEM="minecraft:copper_ingot"
CONTENTS={0:"create:small_bogey",1:"minecraft:slime_block",2:MOD+":brass_chunk_loader",
          (1<<38)+1:"create:controls"}
TRAIN=str(uuid.UUID(int=(23<<64)+9003))
STATION=str(uuid.UUID(int=(22<<64)+9002))


def tickets(world):
    data=region.template((world/"data/chunks.dat").read_bytes())["data"]
    manual=sorted([x,z] for z,x in struct.iter_unpack(">ii",data["Forced"]))
    if manual!=[[0,0]] or data.get("ForgeForced"):
        raise AssertionError(("Unexpected manual or legacy tickets",manual))
    by_chunk={}
    for controller in data.get("ModForced",[]):
        if controller["Controller"]!=MOD+":chunk_load_manager":
            raise AssertionError(("Unknown controller",controller))
        for row in controller["ModForced"]:
            xz=unpack_chunk(row["Chunk"])
            owners=sorted(str(uuid.UUID(bytes=v)) for v in row["TickingEntities"])
            if (xz in by_chunk or not owners or len(set(owners))!=len(owners) or
                    any(row.get(k) for k in ("Blocks","TickingBlocks","Entities"))):
                raise AssertionError(("Invalid train ticket",row))
            by_chunk[xz]=owners
    return [[x,z,by_chunk[x,z]] for x,z in sorted(by_chunk)]


def area(centre,shared=False):
    if centre is None:
        return []
    a,b=centre[0]>>4,centre[2]>>4
    owners=sorted([TRAIN,STATION]) if shared else [TRAIN]
    return [[x,z,owners.copy()] for x in range(a-1,a+2) for z in range(b-1,b+2)]


def run(s,step):
    line=s.command("lprail "+step,r"LP_MOTION_(OK|FAILED|DATA) ",125)
    if step=="read" and "LP_MOTION_DATA " in line:
        return json.loads(line.split("LP_MOTION_DATA ",1)[1])
    if not line.endswith("LP_MOTION_OK "+step):
        raise AssertionError(line)


def tick(s,n):
    s.command(f"tick sprint {n}",r"Sprint completed|sprinting is over|Stopped sprinting",140)


def check_freight(s,v,count):
    expect(s,'if data block '+pos(BOX)+' Items[{id:"'+ITEM+'",'+items(v,count,True)+'}]',"TRAIN_COPPER_"+str(count))
    expect(s,'unless data block '+pos(HOPPER)+' Items[0]',"TRAIN_DRAINED_"+str(count))


def steps(boot):
    if not boot:
        return [("andesite",CENTRE,True,True),("brass",CENTRE,True,True),
                ("depart",CENTRE,False,True),("forward",AWAY,False,True)]
    return [("restored",AWAY,False,True),("backward",CENTRE,False,True),
            ("dock",CENTRE,True,True),("detach",CENTRE,False,False),("dismantle",None,False,False)]


def validate_step(sample,expected):
    step,centre,docked,station=expected
    active=centre is not None
    shared=docked and step!="andesite"
    state=dict(ticksLeft=0,graph=active,train=active)
    if active:
        x=centre[0]*1000+500
        state.update(blocks=4,axis=x,front=x+1000,back=x-1000,station=station,
                     docked=docked,type="BRASS",trainTickets=9)
    if station:
        control=step=="andesite"
        state.update(attachments=1 if control else 2,stationType="ANDESITE" if control else "BRASS",
                     stationTickets=9 if shared else 0)
    want=dict(step=step,state=state,tickets=area(centre,shared))
    if sample!=want:
        raise AssertionError(("Carriage or chunk ownership mismatch",sample,want))


def probe(s,v,boot):
    server.write_marker(s,v,boot)
    if not boot:
        s.command("forceload add 648 -508","Marked|forced|force loaded",120)
        wait_chunk(s,CENTRE,True,"TRAIN_BUILD")
        run(s,"assemble")
        tick(s,60)
        s.command("forceload remove 648 -508","Unmarked|unforced|force load|removed")
    else:
        wait_chunk(s,AWAY,True,"TRAIN_RESTORED")
        wait_chunk(s,BOX,True,"TRAIN_EDGE_RESTORED")
        check_freight(s,v,5)
    records=[]
    for expected in steps(boot):
        step,centre,_,_=expected
        if step not in ("andesite","restored"):
            run(s,step)
        tick(s,198 if step in ("forward","backward") else 36)
        if centre:
            wait_chunk(s,centre,True,"TRAIN_"+step.upper())
        state=run(s,"read")
        s.command("save-all flush","Saved the game")
        sample=dict(step=step,state=state,tickets=tickets(s.path/"world"))
        print("Carriage",step,state,"chunks",len(sample["tickets"]),flush=True)
        validate_step(sample,expected)
        records.append(sample)
        if step in ("forward","restored"):
            wait_chunk(s,BOX,True,"TRAIN_EDGE")
            if not boot:
                put(s,pos(BOX),"minecraft:chest")
                put(s,pos(HOPPER),"minecraft:hopper[facing=down]")
            s.command(f"item replace block {pos(HOPPER)} container.0 with {ITEM} {7 if boot else 5}","Replaced")
            tick(s,98)
            check_freight(s,v,12 if boot else 5)
        if step in ("forward","backward","dismantle"):
            tick(s,340)
            sleeping=[CENTRE] if step=="forward" else [BOX,AWAY]
            if step=="dismantle":
                sleeping.append(CENTRE)
            for point in sleeping:
                wait_chunk(s,point,False,"TRAIN_SLEEP_"+step.upper()+"_"+str(point[0]))
    s.command("save-all flush","Saved the game")
    data=dict(steps=records,restart=bool(boot),freight=12 if boot else 5)
    (s.path/f"motion-{boot}.json").write_text(json.dumps(data,indent=2),encoding="ascii")


def railway_data(path,boot):
    payload=region.template(path.read_bytes())["data"]
    if boot:
        if any(payload[key] for key in ("Trains","RailGraphs","SignalBlocks")):
            raise AssertionError(("Retained railway after dismantling",payload))
        return dict(trains=0,stations=0,blocks=[],digest=server.sha(path))
    train,=payload["Trains"]
    graph,=payload["RailGraphs"]
    station,=graph["Points"]["create:station"]
    car,=train["Carriages"]
    entity=car["Entity"]
    anchor,=car["EntityPositioning"]
    check=[728.5,193.,-507.5]
    if (train["Id"]!=uuid.UUID(TRAIN).bytes or train["Owner"]!=struct.pack(">qq",24,9004) or
            graph["Id"]!=struct.pack(">qq",21,9001) or train["Graph"]!=graph["Id"] or
            train["Derailed"] or train["Speed"] or train["TargetSpeed"] or car["Stalled"] or
            train["CPLData"]["CarriageLoaders"]!=[dict(andesite=0,brass=1)] or
            entity["id"]!="create:carriage_contraption" or entity["TrainId"]!=train["Id"] or
            anchor["PositionAnchor"]!=check or entity["Pos"]!=check or
            [p["Position"] for p in car["FirstBogey"]["Points"]]!=[97.,95.]):
        raise AssertionError("Wrong railway ownership, position or attached loader on disk")
    if (station["Id"]!=uuid.UUID(STATION).bytes or station["Name"]!="Copper stop" or
            station["BlockEntityPos"]!=struct.pack(">iii",648,193,-506) or station["Position"]!=16):
        raise AssertionError("Wrong saved station or position")
    attachments=station["CPLData"]["Attachments"]
    if (len(attachments)!=2 or {a["Type"]:struct.unpack(">iii",a["Pos"]) for a in attachments}!=
            {"ANDESITE":(647,193,-506),"BRASS":(649,193,-506)}):
        raise AssertionError("Wrong saved station attachments")
    blocks=entity["Contraption"]["Blocks"]
    actual={b["Pos"]:blocks["Palette"][b["State"]]["Name"] for b in blocks["BlockList"]}
    if len(blocks["BlockList"])!=4 or actual!=CONTENTS:
        raise AssertionError(("Wrong saved carriage blocks",actual))
    return dict(trains=1,stations=1,blocks=sorted(actual.values()),digest=server.sha(path))


def disk(path,v,boot):
    world=path/"world"
    final=tickets(world)
    if final!=area(None if boot else AWAY):
        raise AssertionError(("Wrong saved UUID ownership",final))
    chunk=region.chunk(world,BOX[0]>>4,BOX[2]>>4)
    entities={(e["x"],e["y"],e["z"]):e for e in chunk["block_entities"]}
    stacks=entities[BOX]["Items"]
    if (entities[BOX]["id"]!="minecraft:chest" or entities[HOPPER]["id"]!="minecraft:hopper" or
            entities[HOPPER]["Items"] or len(stacks)!=1 or stacks[0]["Slot"]!=0 or stacks[0]["id"]!=ITEM):
        raise AssertionError(("Incorrect saved cargo",entities))
    return dict(tickets=final,freight=stacks[0]["count"],railway=railway_data(world/"data/create_tracks.dat",boot),
                chunks=server.sha(world/"data/chunks.dat"),region=server.sha(world/"region/r.1.-1.mca"))


def validate(data,boot):
    if data["restart"] is not bool(boot) or data["freight"]!=(12 if boot else 5):
        raise AssertionError("Incorrect railway restart or freight")
    for sample,expected in zip(data["steps"],steps(boot),strict=True):
        validate_step(sample,expected)
    saved=data["disk"]
    tracks=saved["railway"]
    if (tracks["trains"]!=1-boot or tracks["stations"]!=1-boot or
            tracks["blocks"]!=([] if boot else sorted(CONTENTS.values())) or
            not re.fullmatch(r"[a-f0-9]{64}",tracks["digest"])):
        raise AssertionError("Train contents do not match the active railway")
    if (saved["tickets"]!=data["steps"][-1]["tickets"] or saved["freight"]!=data["freight"] or
            not all(re.fullmatch(r"[a-f0-9]{64}",saved[k]) for k in ("region","chunks"))):
        raise AssertionError("Saved railway data mismatch")


def stored(path,v,boot):
    out=path/f"motion-{boot}.json"
    data=json.loads(out.read_bytes())
    data["disk"]=disk(path,v,boot)
    validate(data,boot)
    # Preserve the first shutdown before Create overwrites its railway after disassembly.
    with (path/f"tracks-{boot}.dat").open("xb") as snapshot:
        snapshot.write((path/"world/data/create_tracks.dat").read_bytes())
    out.write_text(json.dumps(data,indent=2),encoding="ascii")
