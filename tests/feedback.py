"""An in-world computer controls a Forge motor and a separate Create speed controller.
The test only manipulates physical supplies and redstone. No private fields or commands in Lua.
"""
import json
import time
from behavior import expect
from crafts import items
from extrusion import wait
from kinetics import block, number, put
import region
import server

PROGRAM = """
local function log(text)
  local result = assert(fs.open("feedback.log", "a"))
  result.writeLine(text)
  result.close()
end
local function main()
  sleep(1)
  local adapter = assert(peripheral.wrap("front"),"missing adapter")
  local motor = assert(peripheral.wrap("left"),"missing motor")
  local last
  local pulse = redstone.getInput("bottom")
  log("online "..os.getComputerID().." "..peripheral.getType("left").." "..peripheral.getType("front"))
  local function read(name)
    log(string.format("%s %d %d %d %d %d",name,motor.getSpeed(),adapter.getKineticSpeed("east"),
      adapter.getTargetSpeed("west"),motor.getEnergyConsumption(),adapter.getKineticTopSpeed()))
  end
  read("loaded")
  while true do
    local event,side = os.pullEvent()
    if event == "peripheral_detach" and side == "left" then
      assert(not peripheral.isPresent("left"),"stale peripheral")
      motor = nil
      last = nil
      log("detached "..adapter.getKineticSpeed("east"))
    elseif event == "peripheral" and side == "left" and not motor then
      motor = assert(peripheral.wrap("left"),"cannot reattach motor")
      log("attached "..peripheral.getType("left"))
    elseif event == "redstone" and redstone.getInput("bottom") ~= pulse then
      pulse = not pulse
      local rpm,output = 0,0
      if redstone.getInput("back") then rpm,output = 128,32 end
      if redstone.getInput("top") then rpm,output = -64,-48 end
      if last ~= rpm then
        if rpm == 0 then motor.stop() else motor.setSpeed(rpm) end
        adapter.setTargetSpeed("west",output)
        last = rpm
        log(string.format("set %d %d",rpm,output))
      end
      sleep(1)
      read("read")
    end
  end
end
local ok,why = pcall(main)
if not ok then log("error "..tostring(why)) error(why) end
"""
MOTOR="7 160 6"
MOTOR_BLOCK="createaddition:electric_motor[facing=north]"
GENERATOR="7 160 7"
AXLE="7 160 8"
GAUGE="7 160 5"
PRESS="7 160 4"
DEPOT="7 158 4"
CONTROLLER="5 160 5"
OUTPUT="5 160 4"
CLOCK="6 159 6"
BACK="6 160 7"
TOP="6 161 6"
HOPPER="7 157 4"
LOCK="8 157 4"
POWER="create:shaft[axis=z]"
ONLINE="online 319 electric_motor digital_adapter"


def folder(path):
    return path/"world/computercraft/computer/319"


def install(s):
    p=folder(s.path)
    p.mkdir(parents=True,exist_ok=False)
    (p/"startup.lua").write_text(PROGRAM,encoding="ascii",newline="\n")
    for pos,name in [
        (LOCK,"redstone_block"),(HOPPER,"hopper"),(DEPOT,"create:depot"),
        (PRESS,"create:mechanical_press[facing=north]"),
        (GAUGE,"create:speedometer[facing=east,axis_along_first=false]"),
        (MOTOR,MOTOR_BLOCK),(GENERATOR,"createaddition:alternator[facing=south]"),
        ("7 160 9","create:creative_motor[facing=north]{ScrollValue:256}"),
        (OUTPUT,"create:shaft[axis=z]"),(CONTROLLER,"create:rotation_speed_controller[axis=z]"),
        ("5 161 5","create:large_cogwheel[axis=x]"),
        ("4 161 5","create:creative_motor[facing=east]{ScrollValue:128}"),
        ("6 160 5","createaddition:digital_adapter"),
        ("6 160 6",'computercraft:computer_normal[facing=north]{ComputerId:319,On:1b,Label:"Feedback"}')]:
        put(s,pos,name)


def observe(path,history,prefix):
    end=time.monotonic()+35
    lines=[]
    log=folder(path)/"feedback.log"
    while time.monotonic()<end:
        if log.exists():
            lines=log.read_text(encoding="utf-8").splitlines()
            if lines[:len(history)]!=history or any(l.startswith("error ") for l in lines):
                raise AssertionError(lines)
            if len(lines)>len(history) and lines[-1].startswith(prefix):
                result=lines[len(history):]
                history[:]=lines
                return result
        time.sleep(.1)
    raise AssertionError(("No Lua response",prefix,lines))


def probe(s,v,boot):
    server.write_marker(s,v,boot)
    if boot:
        prior=json.loads((s.path/"feedback-0.json").read_bytes())
        history=prior["history"][:]
    else:
        history=[]
        install(s)
    online,loaded=observe(s.path,history,"loaded ")
    print(online,loaded,flush=True)
    if online!=ONLINE:
        raise AssertionError(online)
    clock=prior["clock"] if boot else False
    states=[]

    def sample(label,rpm,speed,target):
        nonlocal clock
        clock=not clock
        put(s,CLOCK,"redstone_block" if clock else "air")
        lines=observe(s.path,history,"read ")
        line=lines[-1]
        _,requested,gauge,setting,rate,maximum=line.split()
        motor=block(s,MOTOR)
        motion={key:number(block(s,pos),"Speed") for key,pos in (
            ("gauge",GAUGE),("press",PRESS),("output",OUTPUT),("generator",GENERATOR))}
        values=list(map(int,(requested,gauge,setting,rate,maximum)))
        energy=int(number(motor,"energy"))
        print(label,lines,motion,"FE",energy,flush=True)
        if values!=[rpm,speed,target,abs(rpm)*480//256,256]:
            raise AssertionError((label,values,rpm,speed,target))
        if (number(motor,"Speed")!=speed or number(motor,"ScrollValue")!=rpm or
                motion["gauge"]!=speed or motion["press"]!=speed or motion["output"]!=target):
            raise AssertionError((label,motor,motion))
        powered=label not in ("no-input","drained","restart-drained","stopped","fresh")
        if motion["generator"]!=(-256 if powered else 0) or not (
                0<energy<=5000 if powered else energy==0):
            raise AssertionError(("Inconsistent electrical supply",label,motor,motion))
        states.append(dict(label=label,command=rpm,setting=target,rate=int(rate),energy=energy,**motion))

    def supply(on):
        put(s,AXLE,POWER if on else "air")
        # Both the alternator and motor have 5000 FE buffers. Drain both
        # at the lower reverse rate before replacing the motor.
        wait(s,v,64 if on else 110)

    def feed():
        s.command('summon minecraft:item 7.5 159.25 4.5 {Item:{id:"minecraft:iron_ingot",'+items(v,1)+'}}',"Summoned")
        wait(s,v,45)
        expect(s,'if data block '+DEPOT+' {HeldItem:{Item:{id:"minecraft:iron_ingot",'+items(v,1)+'}}}',"FEEDBACK_IDLE")

    def collect(n):
        wait(s,v,105)
        expect(s,'if data block '+DEPOT+' {HeldItem:{Item:{id:"create:iron_sheet",'+items(v,1)+'}}}',"FEEDBACK_SHEET")
        put(s,LOCK,"air")
        wait(s,v,22)
        put(s,LOCK,"redstone_block")
        expect(s,'unless data block '+DEPOT+' HeldItem.Item',"FEEDBACK_EMPTY")
        expect(s,'if data block '+HOPPER+' Items[{id:"create:iron_sheet",'+items(v,n)+'}]',"FEEDBACK_COLLECTED")

    if not boot:
        put(s,BACK,"redstone_block")
        sample("no-input",128,0,32)
        feed()
        supply(True)
        sample("powered",128,-128,32)
        collect(1)
        supply(False)
        sample("drained",128,0,32)
        supply(True)
        sample("recovered",128,-128,32)
        put(s,BACK,"air")
        put(s,TOP,"redstone_block")
        sample("reverse",-64,64,-48)
    else:
        expect(s,'if data block '+HOPPER+' Items[{id:"create:iron_sheet",'+items(v,1)+'}]',"FEEDBACK_RELOADED")
        if loaded!="loaded -64 64 -48 120 256":
            raise AssertionError(("Lost running machine",loaded))
        supply(False)
        sample("restart-drained",-64,0,-48)
        put(s,TOP,"air")
        sample("stopped",0,0,0)
        feed()
        put(s,MOTOR,"air")
        if observe(s.path,history,"detached ")!=["detached 0"]:
            raise AssertionError("Unexpected peripheral_detach event")
        wait(s,v,20)
        if number(block(s,GAUGE),"Speed") or number(block(s,PRESS),"Speed"):
            raise AssertionError("Motor removed but press still moving")
        put(s,MOTOR,MOTOR_BLOCK)
        if observe(s.path,history,"attached ")!=["attached electric_motor"]:
            raise AssertionError("Unexpected peripheral event")
        put(s,TOP,"redstone_block")
        sample("fresh",-64,0,-48)
        expect(s,'if data block '+DEPOT+' {HeldItem:{Item:{id:"minecraft:iron_ingot",'+items(v,1)+'}}}',"FEEDBACK_UNPOWERED")
        supply(True)
        sample("replaced",-64,64,-48)
        collect(2)
        put(s,TOP,"air")
        sample("idle",0,0,0)
    expect(s,"unless entity @e[type=item,x=4,y=156,z=3,dx=5,dy=7,dz=7]","FEEDBACK_NO_LOSS")
    s.command("save-all flush","Saved the game")
    data=dict(history=history,states=states,clock=clock)
    (s.path/f"feedback-{boot}.json").write_text(json.dumps(data,indent=2),encoding="ascii")


def disk(path,v,boot):
    chunk=region.chunk(path/"world",0,0)
    blocks={(b["x"],b["y"],b["z"]):b for b in chunk["block_entities"]}
    if len(blocks)!=len(chunk["block_entities"]):
        raise AssertionError("Duplicate block entity")

    def read(pos,kind):
        b=blocks[tuple(map(int,pos.split()))]
        if b["id"]!=kind:
            raise AssertionError((pos,kind,b["id"]))
        return b

    drive=read(MOTOR,"createaddition:electric_motor")
    controller=read(CONTROLLER,"create:rotation_speed_controller")
    depot=read(DEPOT,"create:depot")
    press=read(PRESS,"create:mechanical_press")
    gauge=read(GAUGE,"create:speedometer")
    output=read(OUTPUT,"create:simple_kinetic")
    alternator=read(GENERATOR,"createaddition:alternator")
    computer=read("6 160 6","computercraft:computer_normal")
    read("6 160 5","createaddition:digital_adapter")
    item,=read(HOPPER,"minecraft:hopper")["Items"]
    count=item["Count" if v=="1.20.1" else "count"]
    if (item["id"]!="create:iron_sheet" or count!=boot+1 or depot.get("HeldItem") or
            depot["OutputBuffer"]["Items"] or press["Running"] or computer["ComputerId"]!=319 or
            computer["On"]!=1 or not 0<drive["energy"]<=5000):
        raise AssertionError(("Unexpected inventory or motor state",item,depot,computer,drive))
    rpm=0 if boot else 64
    target=0 if boot else -48
    if (any(b["Speed"]!=rpm for b in (drive,gauge,press)) or drive["ScrollValue"]!=-rpm or
            controller["ScrollValue"]!=target or controller["Speed"]!=target or
            output["Speed"]!=target or alternator["Speed"]!=-256):
        raise AssertionError(("Inconsistent saved motion",drive,controller,gauge,press,output,alternator))
    p=folder(path)
    if (p/"startup.lua").read_bytes()!=PROGRAM.encode("ascii"):
        raise AssertionError("Feedback program changed on disk")
    return dict(sheets=count,rpm=drive["Speed"],output=output["Speed"],energy=drive["energy"],
                log=server.sha(p/"feedback.log"),program=server.sha(p/"startup.lua"),
                region=server.sha(path/"world/region/r.0.0.mca"))


def stored(path,v,boot):
    file=path/f"feedback-{boot}.json"
    data=json.loads(file.read_bytes())
    data["disk"]=disk(path,v,boot)
    if (folder(path)/"feedback.log").read_text(encoding="utf-8").splitlines()!=data["history"]:
        raise AssertionError("Computer history lost after exit")
    file.write_text(json.dumps(data,indent=2),encoding="ascii")
