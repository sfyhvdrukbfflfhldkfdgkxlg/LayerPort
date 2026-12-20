"""Drive the Forge motor through CC:Tweaked Lua, never by setting its NBT."""
import json
import time
from behavior import expect
from crafts import items
from extrusion import wait
from kinetics import block, number, put
import region
import server

PROGRAM = """
local function log(line)
  local f = assert(fs.open("drive.log", "a"))
  f.writeLine(line)
  f.close()
end
local function main()
  sleep(0.5)
  local motor = assert(peripheral.wrap("left"),"missing motor")
  local cell = assert(peripheral.wrap("right"),"missing cell")
  log("devices "..peripheral.getType("left").." "..peripheral.getType("right"))
  local last
  while true do
    local target = 0
    if redstone.getInput("back") then target = 128 end
    if redstone.getInput("front") then target = -64 end
    if target ~= last then
      if target == 0 then motor.stop() else motor.setSpeed(target) end
      sleep(0.5)
      log(string.format("state %d %d %d %d",target,motor.getSpeed(),cell.getEnergy(),cell.getCapacity()))
      last = target
    end
    sleep(0.1)
  end
end
local ok,reason = pcall(main)
if not ok then log("error "..tostring(reason)) error(reason) end
"""
CELL="5 140 6"
SHAFT="7 140 5"
PRESS="7 140 4"
DEPOT="7 138 4"
COMPUTER="6 140 6"
DEVICES="devices electric_motor modular_accumulator"
COMMANDS=(0,128,0,-64,0)
CAPACITY=2000000


def log_path(path):
    return path/"world/computercraft/computer/318/drive.log"


def sample(s,v,history,rpm):
    path=log_path(s.path)
    end=time.monotonic()+25
    lines=[]
    while time.monotonic()<end:
        if path.is_file():
            lines=path.read_text(encoding="utf-8").splitlines()
            if any(l.startswith("error ") for l in lines):
                raise AssertionError(lines)
            if len(lines)>len(history) and lines[-1].startswith(f"state {rpm} "):
                break
        time.sleep(.15)
    else:
        raise AssertionError((rpm,history,lines))
    expected=history+([DEVICES] if len(history)%(len(COMMANDS)+1)==0 else [])
    if lines[:-1]!=expected:
        raise AssertionError(("Lost computer history",lines))
    history[:]=lines
    _,target,actual,energy,capacity=lines[-1].split()
    if int(target)!=rpm or int(actual)!=rpm or int(capacity)!=CAPACITY or not 0<=int(energy)<=CAPACITY:
        raise AssertionError(lines)
    wait(s,v,35)
    speed=number(block(s,SHAFT),"Speed")
    driven=number(block(s,PRESS),"Speed")
    print(lines[-1],"shaft",speed,"press",driven,flush=True)
    if speed!=-rpm or driven!=speed:
        raise AssertionError((rpm,speed,driven))
    return dict(command=rpm,reported=int(actual),shaft=speed,press=driven,energy=int(energy),capacity=int(capacity))


def install(s):
    folder=log_path(s.path).parent
    folder.mkdir(parents=True,exist_ok=False)
    (folder/"startup.lua").write_text(PROGRAM,encoding="ascii",newline="\n")
    for pos,name in [
        ("2 140 6","create:creative_motor[facing=east]{ScrollValue:128}"),
        ("4 140 6","createaddition:alternator[facing=west]"),
        (CELL,"createaddition:modular_accumulator"),
        (DEPOT,"create:depot"),(PRESS,"create:mechanical_press[facing=north]"),
        (SHAFT,"create:shaft[axis=z]"),
        ("7 140 6","createaddition:electric_motor[facing=north]"),
        ("7 140 7","createaddition:creative_energy"),
        (COMPUTER,'computercraft:computer_normal[facing=north]{ComputerId:318,On:1b,Label:"Drive"}')]:
        put(s,pos,name)


def probe(s,v,boot):
    server.write_marker(s,v,boot)
    if not boot:
        install(s)
        history=[]
    else:
        history=json.loads((s.path/"drive-0.json").read_bytes())["history"]
    states=[sample(s,v,history,0)]
    def cell():
        return int(number(block(s,CELL),"energy"))
    before=cell()
    if states[0]["energy"]!=before or (boot and before!=json.loads((s.path/"drive-0.json").read_bytes())["end_fe"]):
        raise AssertionError(("Battery changed",before,states))
    if not boot:
        s.command('summon minecraft:item 7.5 139.25 4.5 {Item:{id:"minecraft:iron_ingot",'+items(v,1)+'}}',"Summoned")
        wait(s,v,40)
        expect(s,'if data block 7 138 4 {HeldItem:{Item:{id:"minecraft:iron_ingot",'+items(v,1)+'}}}',"DRIVE_IDLE")
    else:
        expect(s,'if data block 7 138 4 {HeldItem:{Item:{id:"create:iron_sheet",'+items(v,1)+'}}}',"DRIVE_RELOAD")
    put(s,"3 140 6","create:shaft[axis=x]")
    put(s,"6 140 7","redstone_block")
    states.append(sample(s,v,history,128))
    wait(s,v,90)
    put(s,"3 140 6","air")
    put(s,"6 140 7","air")
    states.append(sample(s,v,history,0))
    expect(s,'if data block 7 138 4 {HeldItem:{Item:{id:"create:iron_sheet",'+items(v,1)+'}}}',"DRIVE_SHEET")
    put(s,"6 140 5","redstone_block")
    states.append(sample(s,v,history,-64))
    put(s,"6 140 5","air")
    states.append(sample(s,v,history,0))
    end=cell()
    if not before<end or any(st["energy"]!=end for st in states[2:]):
        raise AssertionError((before,end,states))
    s.command("save-all flush","Saved the game")
    data=dict(history=history,states=states,start_fe=before,end_fe=end)
    (s.path/f"drive-{boot}.json").write_text(json.dumps(data,indent=2),encoding="utf-8")


def disk(path,v):
    chunk=region.chunk(path/"world",0,0)
    blocks={(b["x"],b["y"],b["z"]):b for b in chunk["block_entities"]}
    if len(blocks)!=len(chunk["block_entities"]):
        raise AssertionError("Duplicate block entity")
    ids={(7,138,4):"create:depot",(7,140,4):"create:mechanical_press",(7,140,5):"create:simple_kinetic",
         (7,140,6):"createaddition:electric_motor",(6,140,6):"computercraft:computer_normal",
         (5,140,6):"createaddition:modular_accumulator",(4,140,6):"createaddition:alternator"}
    if any(blocks.get(pos,{}).get("id")!=kind for pos,kind in ids.items()):
        raise AssertionError("Missing or replaced drive block entity")
    held=blocks[7,138,4]["HeldItem"]["Item"]
    count="Count" if v=="1.20.1" else "count"
    if (held["id"]!="create:iron_sheet" or held[count]!=1 or blocks[6,140,6]["ComputerId"]!=318 or
            blocks[6,140,6]["On"]!=1 or blocks[5,140,6]["EnergyCapacity"]!=CAPACITY or
            blocks[7,140,6]["ScrollValue"]!=0 or any(blocks[pos]["Speed"]!=0 for pos in (
                (7,140,4),(7,140,5),(7,140,6),(4,140,6)))):
        raise AssertionError("Incorrect drive save")
    script=log_path(path).with_name("startup.lua")
    if script.read_bytes()!=PROGRAM.encode("ascii"):
        raise AssertionError("Drive program changed on disk")
    return {"fe":blocks[5,140,6]["EnergyContent"]["energy"],"sheet":held[count],
            "program":server.sha(script),"region":server.sha(path/"world/region/r.0.0.mca"),
            "log":server.sha(log_path(path))}


def stored(path,v,boot):
    file=path/f"drive-{boot}.json"
    data=json.loads(file.read_bytes())
    data["disk"]=disk(path,v)
    if data["disk"]["fe"]!=data["end_fe"] or log_path(path).read_text().splitlines()!=data["history"]:
        raise AssertionError("Live results differ from disk")
    file.write_text(json.dumps(data,indent=2),encoding="utf-8")
