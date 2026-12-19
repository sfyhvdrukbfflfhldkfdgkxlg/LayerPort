"""Repeated production, datapack reload, durable checkpoints and load monitoring on 1.21.1."""
import json
import re
import statistics
import struct
import time

import benchmark
import industry
import kinetics
import persistence
import region
import server
import status
from behavior import expect,wait_ticks
from kinetics import put


def gc_metrics(path):
    """Heap occupancy after logged HotSpot pauses, without forcing a collection."""
    if not path.is_file():
        return None
    pattern=re.compile(r"GC\((\d+)\) Pause (.+?) \d+[KMGT]->(\d+)([KMGT])\(\d+[KMGT]\) ([\d.]+)ms")
    samples=[]
    for line in path.read_text(encoding="utf-8").splitlines():
        item=pattern.search(line)
        if item:
            mib=int(item[3])*1024**("KMGT".index(item[4])-1)
            samples.append((int(item[1]),mib,float(item[5]),item[2].startswith("Full")))
    if not samples:
        return None
    return {"last_id":samples[-1][0],"pauses":len(samples),"full":sum(row[3] for row in samples),
            "last_after_mib":samples[-1][1],"recent_median_after_mib":statistics.median(s[1] for s in samples[-5:]),
            "max_pause_ms":max(s[2] for s in samples)}


def speed_through(s, count):
    before=time.monotonic()
    line=s.command(f"tick sprint {count}","Sprint completed",180)
    delay=round(time.monotonic()-before,3)
    speed=re.search(r"(\d+) ticks per second",line)
    return {"ticks":count,"wall_s":delay,"tps":int(speed[1]) if speed else None}


def game_time(s):
    line=s.command("time query gametime",r"time is \d+")
    return int(re.search(r"time is (\d+)",line)[1])


def reload_recipes(s):
    s.command("reload","Reloading")
    line=s.await_line(r"Loaded \d+ recipes",90)
    recipes=int(re.search(r"Loaded (\d+) recipes",line)[1])
    line=s.await_line(r"Loaded \d+ advancements",90)
    advancements=int(re.search(r"Loaded (\d+) advancements",line)[1])
    wait_ticks(s,10)
    return {"recipes":recipes,"advancements":advancements}


def replace_sheet(s):
    expect(s,'if data block 5 70 3 {HeldItem:{Item:{id:"create:iron_sheet",count:1}}}',"PREVIOUS_SHEET")
    put(s,"5 70 3","air")
    wait_ticks(s,4)
    s.command("kill @e[type=item,x=5,y=70,z=3,distance=..3]")
    expect(s,"unless entity @e[type=item,x=5,y=70,z=3,distance=..3]","CLEAN_DEPOT")
    put(s,"5 70 3","create:depot")
    expect(s,"unless data block 5 70 3 HeldItem","EMPTY_DEPOT")
    s.command('summon minecraft:item 5.5 71.2 3.5 {Item:{id:"minecraft:iron_ingot",count:1}}',"Summoned")
    wait_ticks(s,150)
    expect(s,'if data block 5 70 3 {HeldItem:{Item:{id:"create:iron_sheet",count:1}}}',"FRESH_SHEET")
    expect(s,"unless entity @e[type=item,x=5,y=70,z=3,distance=..3]","NO_EXTRA_SHEET")


def forced(path):
    source=path/"world/data/chunks.dat"
    payload=region.template(source.read_bytes())["data"]["Forced"]
    # ChunkPos.toLong stores X in the low word. NBT writes the long big-endian.
    actual=sorted([x,z] for z,x in struct.iter_unpack(">ii",payload))
    if actual!=[[0,0],[8,0]]:
        raise AssertionError(("Forced chunk list changed on disk",actual))
    return {"positions":actual,"sha256":server.sha(source)}


def install_route(s,version):
    """Meter real batches in a sealed extruder, then allow an adjacent hopper
    to feed a wireless channel leading to a chest eight chunks away."""
    import extrusion
    extrusion.chamber(s,version,110,"water","stone","minecraft:cobblestone")
    for pos,state in [
            ("3 108 4","createendertransmission:item_transmitter{NeoForgeData:{channel:4}}"),
            ("131 108 4","createendertransmission:item_transmitter{NeoForgeData:{channel:4}}"),
            ("131 107 4","hopper[facing=down]"),("131 106 4","chest")]:
        put(s,pos,state)
    wait_ticks(s,40)


def send_batch(s,version):
    import extrusion
    expect(s,"unless data block 3 110 4 OutputInventory.Items[0]","EXTRUDER_EMPTY")
    put(s,"3 110 3","create:creative_motor[facing=south]{ScrollValue:128}")
    wait_ticks(s,240)
    if kinetics.number(kinetics.block(s,"3 110 4"),"Speed")!=128:
        raise AssertionError("Extruder is not spinning")
    put(s,"3 110 3","air")
    wait_ticks(s,25)
    quantity=extrusion.product(s,version,110,"minecraft:cobblestone")
    put(s,"3 109 4","hopper[facing=down]")
    wait_ticks(s,quantity*8+120)
    expect(s,"unless data block 3 110 4 OutputInventory.Items[0]","EXTRUDER_DRAINED")
    expect(s,"unless data block 3 109 4 Items[0]","SOURCE_HOPPER_DRAINED")
    expect(s,"unless data block 131 107 4 Items[0]","REMOTE_HOPPER_DRAINED")
    put(s,"3 109 4","stone")
    return quantity


def route_disk(path,total):
    world=path/"world"
    local={(x["x"],x["y"],x["z"]):x for x in region.chunk(world,0,0)["block_entities"]}
    remote={(x["x"],x["y"],x["z"]):x for x in region.chunk(world,8,0)["block_entities"]}
    network=world/"data/ender_transmission_matter_transmission.dat"
    stacks=remote[131,106,4]["Items"]
    if any(v["id"]!="minecraft:cobblestone" or not 1<=v["count"]<=64 for v in stacks) or \
            len({v["Slot"] for v in stacks})!=len(stacks) or sum(v["count"] for v in stacks)!=total:
        raise AssertionError(("Shipment lost or duplicated",total,stacks))
    for be in (local[3,108,4],remote[131,108,4]):
        if be["id"]!="createendertransmission:item_transmitter" or be["NeoForgeData"]["channel"]!=4:
            raise AssertionError("Lost wireless channel")
    if local[3,110,4]["OutputInventory"]["Items"] or remote[131,107,4]["Items"] or \
            region.template(network.read_bytes())["data"]["item"]["4"][""]["Items"]:
        raise AssertionError("Stock left in transit")
    return {"received":total,"slots":len(stacks),"channel":4,"network_sha256":server.sha(network)}


def check(s,version,boot,rounds,count,seconds=0,*,rooms=False):
    # A redundant 1.21.1 setChunkForced(true) calls setDirty(false) on
    # the whole saved-data object. The prepared rooms already hold tickets.
    server.write_marker(s,version,boot,loaded=rooms)
    if rooms:
        forced(s.path)
    path=s.path/f"endurance-{boot}.json"
    start=time.monotonic()
    route=rooms and (s.path/"mods/createendertransmission-2.1.1-1.20.1.jar").is_file()
    total=0
    if not boot:
        kinetics.machines(s,version,boot)
        industry.machines(s,version,boot)
        if route: install_route(s,version)
        baseline=None
    else:
        wait_ticks(s,20)
        previous=json.loads((s.path/f"endurance-{boot-1}.json").read_bytes())["rounds"][-1]
        baseline=previous["reload"]
        if route:
            total=previous["shipment"]["received"]
            route_disk(s.path,total)
        if game_time(s)<previous["game_time"] or industry.charge(s)<previous["industry"]["cube_j"]:
            raise AssertionError("Time or stored energy regressed across restart")
    report={"rounds":[],"requested":rounds,"sprint_per_round":count,"natural_seconds_per_round":seconds}
    for index in range(rounds):
        before=game_time(s)
        entry={"index":index,"reload":reload_recipes(s)}
        if baseline is None:
            baseline=entry["reload"]
        if entry["reload"]!=baseline or min(baseline.values())<1:
            raise AssertionError("Reload changed resource counts")
        replace_sheet(s)
        if route:
            produced=send_batch(s,version)
            total+=produced
        if count:
            entry["sprint"]=speed_through(s,count)
        if seconds:
            a=game_time(s)
            timer=time.monotonic()
            while time.monotonic()-timer<seconds:
                time.sleep(min(10,max(0,seconds-(time.monotonic()-timer))))
                # Check that the normal tick loop is responsive throughout.
                status.check(s,version,boot)
            natural=game_time(s)-a
            entry["natural_s"]=round(time.monotonic()-timer,3)
            entry["natural_ticks"]=natural
            entry["natural_tps"]=round(natural/entry["natural_s"],3)
            if natural<=0:
                raise AssertionError("Tick loop stopped")
        entry["game_time"]=game_time(s)
        if entry["game_time"]-before<count:
            raise AssertionError("Sprint incomplete")
        entry["rotation"]=kinetics.matrix(s,True,128)
        entry["industry"]=industry.validate(s)
        status.check(s,version,boot)
        entry["loopback"]=json.loads((s.path/f"status-{boot}.json").read_bytes())
        s.command("save-all flush","Saved the game",90)
        entry["disk"]=persistence.examine(s.path,True,True)
        if rooms:
            entry["forced"]=forced(s.path)
        if route:
            entry["shipment"]=dict(produced=produced,**route_disk(s.path,total))
        entry["process"]=benchmark.process_metrics(s.process)
        entry["gc"]=gc_metrics(s.path/f"gc-{boot}.log")
        entry["elapsed_s"]=round(time.monotonic()-start,3)
        report["rounds"].append(entry)
        path.write_text(json.dumps(report,indent=2),encoding="utf-8")
        print(s.path.name,boot,index,"ticks",entry["game_time"],entry["process"],entry["elapsed_s"],
              "heap",entry["gc"] and entry["gc"]["last_after_mib"],flush=True)
    s.command("say LP_SOAK_PASS",r"\[Server\].*LP_SOAK_PASS")


def probe(s,version,boot):
    check(s,version,boot,12 if boot==0 else 2,12000)


def continuous(s,version,boot):
    # 60 minutes at natural tick rate, split into monitored intervals, then a short second boot.
    check(s,version,boot,30 if boot==0 else 1,0,120 if boot==0 else 15)


def transfer(s,version,boot):
    pack(s,version,boot,short=True)


def pack(s,version,boot,short=False):
    """Same timed workload, including all server-side pack mods and natural terrain."""
    import gearwork
    import terrain_versions as terrain
    if not boot:
        gearwork.prepare_rooms(s)
    else:
        forced(s.path)
        terrain.loaded(s,{f"lab{x}":dict(dimension="overworld",x=x,z=0) for x in (0,128)})
    if short:
        check(s,version,boot,2 if not boot else 1,0,4,rooms=True)
    else:
        check(s,version,boot,30 if boot==0 else 1,0,120 if boot==0 else 15,rooms=True)
