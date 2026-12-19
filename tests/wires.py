"""Alternate Current exercise with a wire, a repeater, an observer lamp and a power cut."""
import json
import time
import region
from behavior import expect, wait_ticks
import server


def exercise(s, version, boot, *, transient=False):
    def wait(n=10):
        if version=="1.20.1":
            # Forge 47 predates tick sprint. Require the actual game clock to advance.
            import re
            def clock():
                line=s.command("time query gametime",r"The time is \d+")
                return int(re.search(r"The time is (\d+)",line)[1])
            end=clock()+n
            deadline=time.monotonic()+15
            while clock()<end:
                if time.monotonic()>deadline: raise TimeoutError("Forge ticks did not progress")
                time.sleep(0.1)
        else:
            wait_ticks(s,n)
    if boot:
        s.command("alternatecurrent", "Alternate Current is currently "+("enabled" if transient else "disabled"))
        expect(s, "if block 5 70 11 redstone_wire[power=0]", "WIRE_RELOAD")
    s.command("alternatecurrent on", r"Alternate Current (?:has been|is (?:already|currently)) enabled")
    s.command("alternatecurrent", r"Alternate Current is currently enabled")
    heights = (-25, 70, 281)
    if boot:
        for y in heights:
            expect(s, f"if block 4 {y} 13 redstone_wire[power=0]", f"Y_RELOAD_{y}")
        expect(s, "if block 4 6 13 diamond_block", "Y_SENTINEL_RELOADED")
    else:
        # In a -64 dimension a legacy section index for y=70 points at y=6.
        s.command("fill 2 6 13 5 6 13 diamond_block")
        for y in heights:
            s.command(f"fill 1 {y-1} 13 6 {y-1} 13 stone")
            s.command(f"fill 2 {y} 13 5 {y} 13 redstone_wire")
    for y in heights:
        s.command(f"setblock 1 {y} 13 redstone_block")
    wait()
    for y in heights:
        expect(s, f"if block 4 {y} 13 redstone_wire[power=13]", f"Y_ON_{y}")
        s.command(f"setblock 1 {y} 13 air")
    wait()
    for y in heights:
        expect(s, f"if block 4 {y} 13 redstone_wire[power=0]", f"Y_OFF_{y}")
    expect(s, "if block 4 6 13 diamond_block", "Y_SENTINEL_UNCHANGED")
    if not boot:
        s.command("fill 1 69 11 8 69 11 stone")
        s.command("fill 2 70 11 5 70 11 redstone_wire")
        s.command("setblock 6 70 11 repeater[facing=west]")
        s.command("setblock 7 70 11 redstone_lamp")
    for step in range(3):
        s.command("setblock 1 70 11 redstone_block")
        wait(10)
        expect(s, "if block 5 70 11 redstone_wire[power=12]", f"WIRE_POWER_12_{step}")
        expect(s, "if block 7 70 11 redstone_lamp[lit=true]", f"REPEATER_ON_{step}")
        s.command("setblock 1 70 11 air")
        wait(15)
        expect(s, "if block 5 70 11 redstone_wire[power=0]", f"WIRE_OFF_{step}")
        expect(s, "if block 7 70 11 redstone_lamp[lit=false]", f"REPEATER_OFF_{step}")
    if version=="26.4" or transient:
        # A powered removal invokes affectNeighborsAfterRemoval. Reconnecting with
        # the source still present also exercises the injection inside onPlace.
        s.command("setblock 1 70 11 redstone_block")
        wait()
        s.command("setblock 3 70 11 air")
        wait(15)
        expect(s, "if block 2 70 11 redstone_wire[power=15]", "GAP_SOURCE")
        expect(s, "if block 5 70 11 redstone_wire[power=0]", "GAP_OPEN")
        expect(s, "if block 7 70 11 redstone_lamp[lit=false]", "GAP_DARK")
        s.command("setblock 3 70 11 redstone_wire")
        wait()
        expect(s, "if block 5 70 11 redstone_wire[power=12]", "GAP_CLOSED")
        expect(s, "if block 7 70 11 redstone_lamp[lit=true]", "GAP_LIGHT")
        s.command("setblock 1 70 11 air")
        wait(15)
    s.command("alternatecurrent off", r"Alternate Current has been disabled")
    s.command("alternatecurrent", r"Alternate Current is currently disabled")
    s.command("save-all flush", "Saved the game")


def probe(s, version, boot):
    server.write_marker(s,version,boot)
    exercise(s,version,boot)


def forge17(s, version, boot):
    # 1.7.0 (Forge) has a static toggle, no config file. Both runtimes must
    # come back enabled while retaining the same unpowered blocks.
    server.write_marker(s,version,boot)
    exercise(s,version,boot,transient=True)
    if (s.path/"world/alternate-current.conf").exists():
        raise AssertionError("Unexpected persistent configuration in 1.7.0")


FEEDS=((10,72,5,"east","iron_ingot"),(12,72,5,"west","gold_ingot"),
       (11,72,4,"south","copper_ingot"),(11,72,6,"north","emerald"),
       (11,71,5,"up","diamond"))
ORDERS=("horizontal_first_outward","horizontal_first_inward",
        "vertical_first_outward","vertical_first_inward")


def slots(s):
    s.command("save-all flush","Saved the game")
    tiles=region.chunk(s.path/"world",0,0)["block_entities"]
    barrel,=(b for b in tiles if (b["x"],b["y"],b["z"])==(11,72,5))
    stacks=sorted(barrel["Items"],key=lambda x:x["Slot"])
    if [v["Slot"] for v in stacks]!=list(range(5)) or any(v["count"]!=1 for v in stacks):
        raise AssertionError(("Not five consecutive items",stacks))
    items=[v["id"].removeprefix("minecraft:") for v in stacks]
    if sorted(items)!=sorted(f[4] for f in FEEDS):
        raise AssertionError(("Unexpected dropper inputs",items))
    return items


def order(s,version,boot):
    server.write_marker(s,version,boot)
    if any("alternate" in f.name and "mc26" not in f.name for f in (s.path/"mods").glob("*.jar")):
        # This build's profiler sub-command uses a constant-false predicate.
        # It must remain unavailable even to the dedicated server console.
        s.command("alternatecurrent resetProfiler",
                  r"Unknown or incomplete command|Incorrect argument|Unknown command|Expected whitespace|Invalid argument")
    if boot:
        before=json.loads((s.path/f"wire-order-{boot-1}.json").read_bytes())
        if slots(s)!=before[ORDERS[-1]]:
            raise AssertionError("Dropper sequence changed on disk")
        s.command("alternatecurrent updateOrder","update order is currently "+ORDERS[-1])
    else:
        s.command("setblock 11 72 5 barrel")
        for x,y,z,face,item in FEEDS:
            s.command(f"setblock {x} {y} {z} dropper[facing={face}]")
        s.command("fill 7 72 5 9 72 5 stone")
        s.command("fill 8 73 5 11 73 5 redstone_wire")
    exercise(s,version,boot)
    result={}
    for mode in ("vanilla",*ORDERS):
        if mode!="vanilla":
            s.command("alternatecurrent on",r"Alternate Current (?:has been|is (?:already|currently)) enabled")
            s.command("alternatecurrent updateOrder "+mode)
            s.command("alternatecurrent updateOrder","update order is currently "+mode)
        s.command("data modify block 11 72 5 Items set value []")
        for x,y,z,_,item in FEEDS:
            s.command(f"item replace block {x} {y} {z} container.0 with {item} 1")
        s.command("setblock 7 73 5 redstone_block")
        wait_ticks(s,12)
        expect(s,"if block 11 73 5 redstone_wire[power=12]","DROPPER_POWER_"+mode)
        s.command("setblock 7 73 5 air")
        wait_ticks(s)
        result[mode]=slots(s)
        print("dropper order",mode,result[mode],flush=True)
    s.command("alternatecurrent off", r"Alternate Current has been disabled")
    s.command("save-all flush","Saved the game")
    (s.path/f"wire-order-{boot}.json").write_text(json.dumps(result,indent=2),encoding="utf-8")
    if len(set(map(tuple,result.values())))<2:
        raise AssertionError("No differential signal from the circuit")
    if boot and result!=before:
        raise AssertionError(("Dropper order changed between boots",result,before))
