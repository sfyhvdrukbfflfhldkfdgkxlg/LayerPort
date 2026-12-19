"""Create press, CC:Tweaked inventory peripheral and durable Refined Storage transfer."""
import json
import time
import uuid

import region
import server
import status
from behavior import expect, wait_ticks
from kinetics import block, put

# Runs inside the mod's actual in-world computer. Block the drive until Lua has seen
# the unprocessed input. The observer only reads inventories and writes two signals.
PROGRAM = """
local function log(line)
  local f = assert(fs.open("probe.log","a"))
  f.writeLine(line)
  f.close()
end
while not peripheral.isPresent("left") do sleep(0.1) end
local p = assert(peripheral.wrap("left"))
assert(peripheral.hasType("left","inventory"))
log("online "..os.getComputerID().." "..peripheral.getType("left"))
local last = ""
while true do
  local found = "empty"
  for _,stack in pairs(p.list()) do
    found = stack.name.." "..stack.count
  end
  if last ~= found then
    redstone.setOutput("right",found=="minecraft:iron_ingot 1")
    redstone.setOutput("back",found=="create:iron_sheet 1")
    last = found
    log(last)
  end
  sleep(0.1)
end
"""

SHEET = "create:iron_sheet"
ONLINE = "online 317 create:depot"


def stored(world, expected):
    """Match the block's UUID to the persistent storage object, including quantity."""
    entries = region.chunk(world,0,0)["block_entities"]
    disk, = (b for b in entries if (b["x"],b["y"],b["z"]) == (8,130,6))
    if disk["id"] != "refinedstorage:1k_storage_block":
        raise AssertionError(disk)
    key = str(uuid.UUID(bytes=disk["sid"]))
    path = world/"data/refinedstorage_storages.dat"
    data = region.template(path.read_bytes())["data"][key]
    if data["capacity"] != 1024 or data["type"] != "refinedstorage:item":
        raise AssertionError(data)
    desired = [{"amount":expected,"resource":{"item":SHEET,"components":{}}}] if expected else []
    if data["resources"] != desired:
        raise AssertionError(f"Expected {desired} in RS storage, got {data}")
    return {"id":key,"stored":expected,"storage_sha256":server.sha(path)}


def observe(path, event, count=1):
    end = time.monotonic()+14
    lines = []
    while time.monotonic()<end:
        if path.exists():
            lines = path.read_text(encoding="ascii").splitlines()
            if lines.count(event)==count and lines[-1]==event:
                return lines
        time.sleep(0.1)
    raise AssertionError(f"Computer did not observe {event!r} #{count}: {lines}")


def exporter(item):
    # ResourceCodecs.AMOUNT_CODEC and the slot keys from ResourceContainerImpl.
    return ('refinedstorage:exporter[direction=east]{rf:{s0:{resource:{type:"refinedstorage:item",'
            'item:"'+item+'",components:{}},amount:1L}}}')


def verify_empty(s):
    if "Items: []" not in block(s,"10 130 6"):
        raise AssertionError("Unexpected export")


def machines(s, version, boot):
    if boot not in (0,1):
        raise ValueError("This fixture needs two boots")
    world = s.path/"world"
    computer = world/"computercraft/computer/317"
    log = computer/"probe.log"
    report = {}
    if not boot:
        computer.mkdir(parents=True,exist_ok=False)
        (computer/"startup.lua").write_text(PROGRAM,encoding="ascii",newline="\n")
        for where,kind in [
            ("5 130 6","create:depot"),("5 132 6","create:mechanical_press[facing=east]"),
            ("3 130 6","redstone_lamp"),("4 130 7","redstone_lamp"),
            ("4 130 6",'computercraft:computer_normal[facing=north]{ComputerId:317,On:1b,Label:"Press"}'),
            ("8 130 6","refinedstorage:1k_storage_block"),("10 130 6","chest"),
            ("9 130 6",exporter("minecraft:copper_ingot")),
        ]:
            put(s,where,kind)
        observe(log,"empty")
        s.command('summon minecraft:item 5.5 131.2 6.5 {Item:{id:"minecraft:iron_ingot",count:1}}',"Summoned")
        observe(log,"minecraft:iron_ingot 1")
        expect(s,"if block 3 130 6 redstone_lamp[lit=true]","CC_RAW")
        expect(s,"if block 4 130 7 redstone_lamp[lit=false]","CC_WAITING")
        put(s,"4 132 6","create:creative_motor[facing=east]{ScrollValue:128}")
        observe(log,SHEET+" 1")
        wait_ticks(s,15)
        expect(s,"if block 3 130 6 redstone_lamp[lit=false]","CC_PROCESSED")
        expect(s,"if block 4 130 7 redstone_lamp[lit=true]","CC_SHEET")
        put(s,"6 130 6","refinedstorage:importer[direction=west]")
        wait_ticks(s,100)
        expect(s,'if data block 5 130 6 {HeldItem:{Item:{id:"create:iron_sheet",count:1}}}',"RS_UNPOWERED")
        put(s,"7 130 6","refinedstorage:creative_controller")
        wait_ticks(s,200)
        report["events"] = observe(log,"empty",2)
        if report["events"] != [ONLINE,"empty","minecraft:iron_ingot 1",SHEET+" 1","empty"]:
            raise AssertionError(report)
        verify_empty(s)
        report["exported"] = 0
    else:
        prior = json.loads((s.path/"digital-0.json").read_bytes())
        report["events"] = observe(log,"empty",3)
        if report["events"] != prior["events"]+[ONLINE,"empty"]:
            raise AssertionError(report)
        disk = stored(world,1)
        if disk["id"] != prior["id"]:
            raise AssertionError("Storage ID changed")
        verify_empty(s)
        expect(s,'if data block 9 130 6 {rf:{s0:{resource:{item:"minecraft:copper_ingot"}}}}',"RS_WRONG_FILTER")
        put(s,"9 130 6","air")
        put(s,"9 130 6",exporter(SHEET))
        wait_ticks(s,220)
        expect(s,'if data block 10 130 6 Items[{id:"create:iron_sheet",count:1}]',"RS_SHEET_DELIVERED")
        report["exported"] = 1
    wait_ticks(s,35)
    expect(s,"if block 4 130 7 redstone_lamp[lit=false]","CC_EMPTY")
    expect(s,"unless data block 5 130 6 HeldItem","RS_REMOVED")
    expect(s,"unless entity @e[type=item,x=5,y=130,z=6,distance=..6]","RS_NO_OVERFLOW")
    status.check(s,version,boot)
    s.command("save-all flush","Saved the game")
    report.update(stored(world,1-boot))
    (s.path/f"digital-{boot}.json").write_text(json.dumps(report,indent=2),encoding="ascii")


def probe(s, version, boot):
    server.write_marker(s,version,boot)
    machines(s,version,boot)


def expanded(s, version, boot):
    import extensions
    extensions.expanded(s,version,boot)
    machines(s,version,boot)
