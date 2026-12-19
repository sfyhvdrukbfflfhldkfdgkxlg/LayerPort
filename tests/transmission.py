"""Create Ender Transmission. Two forced chunks on a flat world, 128 blocks apart."""
import json
import time

from behavior import expect
from extrusion import wait
from kinetics import put,block,number
import region
import server
import status


def speed(s,pos,rpm):
    val=number(block(s,pos),"Speed")
    if val!=rpm:
        raise AssertionError(f"Expected {rpm} RPM at {pos}, found {val}")
    return val


def nbt(version,command):
    if version!="1.20.1":
        return command
    import re
    cmd=command.replace("NeoForgeData","ForgeData")
    cmd=re.sub(r'\bcount:(\d+)',r'Count:\1b',cmd)
    cmd=re.sub(r'TankContent:\{Fluid:\{id:"minecraft:water",amount:(\d+)\}\}',
               r'TankContent:{FluidName:"minecraft:water",Amount:\1}',cmd)
    return cmd.replace("TankContent.Fluid",'{TankContent:{FluidName:"minecraft:water"}}')


def ready(s,boot,version):
    # A forced chunk may accept commands before its block entities begin ticking.
    if not boot:
        s.command("forceload add 128 0","Marked|forced|force loaded|already.*loaded")
        wait(s,version,35)
        put(s,"139 79 6","chest")
        put(s,"139 80 6","hopper[facing=down]")
    s.command(f"item replace block 139 80 6 container.0 with minecraft:stone")
    for _ in range(40):
        wait(s,version,20)
        if (f"Count: {boot+1}b" if version=="1.20.1" else f"count: {boot+1},") in block(s,"139 79 6"):
            expect(s,nbt(version,'if data block 139 79 6 Items[{id:"minecraft:stone",count:'+str(boot+1)+'}]'),"REMOTE_TICKING")
            return
        time.sleep(0.25)
    raise AssertionError("Remote block entities are not ticking")


def mount(s,version):
    for pos,b in [
        ("133 82 2","createendertransmission:energy_transmitter[facing=east]"),
        ("134 82 2","create:shaft[axis=x]"),
        ("135 82 2","create:mechanical_press[facing=east]"),
        ("135 80 2","create:depot"),
        ("4 82 2","create:shaft[axis=x]"),
        ("5 82 2","createendertransmission:energy_transmitter[facing=east]"),
        ("5 81 6","createendertransmission:item_transmitter"),
        ("5 82 6","hopper[facing=down]"),
        ("133 81 6","createendertransmission:item_transmitter"),
        ("133 80 6","hopper[facing=down]"),
        ("133 79 6","chest"),
        ("132 80 6","redstone_block"),
        ("135 81 6","createendertransmission:item_transmitter{NeoForgeData:{channel:1}}"),
        ("135 80 6","hopper[facing=down]"),
        ("135 79 6","chest"),
        ("3 80 11","create:cogwheel[axis=x]"),
        ("3 80 12","create:mechanical_pump[facing=east]"),
        ("2 80 12","create:fluid_tank"),
        ("4 80 12","createendertransmission:fluid_transmitter"),
        ("131 80 11","create:cogwheel[axis=x]"),
        ("131 80 12","create:mechanical_pump[facing=east]"),
        ("130 80 12","createendertransmission:fluid_transmitter"),
        ("132 80 12","create:fluid_tank")]:
        put(s,pos,nbt(version,b))
    wait(s,version,45)
    speed(s,"135 82 2",0)
    s.command("item replace block 5 82 6 container.0 with create:iron_sheet 9")
    s.command(nbt(version,'data merge block 2 80 12 {TankContent:{Fluid:{id:"minecraft:water",amount:6000}}}'),"Modified block data")
    s.command(nbt(version,'summon minecraft:item 135.5 81.2 2.5 {Item:{id:"minecraft:iron_ingot",count:1}}'),"Summoned")
    wait(s,version,65)
    expect(s,nbt(version,'if data block 135 80 2 {HeldItem:{Item:{id:"minecraft:iron_ingot",count:1}}}'),"NO_WIRELESS_POWER")
    put(s,"3 82 2","create:creative_motor[facing=east]{ScrollValue:128}")
    put(s,"2 80 11","create:creative_motor[facing=east]{ScrollValue:128}")
    wait(s,version,280)


def isolate(s,version):
    expect(s,nbt(version,'if data block 135 81 6 {NeoForgeData:{channel:1}}'),"DIFFERENT_CHANNEL")
    for pos in ("135 79 6","135 80 6","5 82 6","133 80 6"):
        expect(s,"unless data block "+pos+" Items[0]","TRANSMITTER_EMPTY_"+pos.replace(" ","_"))


def forced(world):
    import struct
    data=region.template((world/"data/chunks.dat").read_bytes())["data"]
    manual={(x,z) for z,x in struct.iter_unpack(">ii",data["Forced"])}
    machines=set()
    for controller in data.get("ModForced",[]):
        if controller["Controller"]!="createendertransmission:chunk_loader":
            raise AssertionError(controller)
        for ticket in controller["ModForced"]:
            z,x=struct.unpack(">ii",struct.pack(">q",ticket["Chunk"]))
            owners=ticket["TickingBlocks"]
            if owners!=[{"X":8,"Y":81,"Z":8}] or ticket.get("Blocks"):
                raise AssertionError(ticket)
            machines.add((x,z))
    return manual,machines


def chunks(s,version,boot):
    """Measure the exact forced set, including negative axes and an unrelated chunk."""
    server.write_marker(s,version,boot)
    if not boot:
        s.command("forceload add 128 0","Marked|forced|force loaded|already.*loaded")
        put(s,"8 81 8","createendertransmission:chunk_loader")
    rows=[]
    def observe(rpm,radius):
        wait(s,version,45)
        if radius>=0:
            speed(s,"8 81 8",rpm)
        s.command("save-all flush","Saved the game",timeout=90)
        manual,checked=forced(s.path/"world")
        want={(x,z) for x in range(-radius,radius+1) for z in range(-radius,radius+1)}
        if version=="1.20.1":
            if manual!=want|{(8,0)} or checked:
                raise AssertionError(("Shared chunk tickets",rpm,sorted(manual),sorted(want|{(8,0)})))
        elif manual!={(8,0),(0,0)} or checked!=want:
            raise AssertionError(("Machine tickets",rpm,radius,sorted(manual),sorted(checked^want)))
        rows.append(dict(rpm=rpm,radius=radius,manual=sorted(manual),forced=sorted(checked)))
    if not boot:
        observe(0,0)
        for rpm,radius in [(64,0),(128,1),(256,2)]:
            if rpm!=64: put(s,"8 80 8","air")
            put(s,"8 80 8","create:creative_motor[facing=up]{ScrollValue:"+str(rpm)+"}")
            observe(rpm,radius)
    else:
        observe(256,2)
        put(s,"8 80 8","air")
        observe(0,0)
        put(s,"8 80 8","create:creative_motor[facing=up]{ScrollValue:128}")
        observe(128,1)
        put(s,"8 81 8","air")
        observe(0,-1)
    status.check(s,version,boot)
    (s.path/f"forced-{boot}.json").write_text(json.dumps(rows,indent=2),encoding="ascii")


def probe(s,version,boot):
    server.write_marker(s,version,boot)
    machines(s,version,boot)


def gearwork(s,version,boot):
    """Manufacturing, energy, processing, storage and wireless transport in a single save."""
    import industry
    import extensions
    import digital
    industry.probe(s,version,boot)
    extensions.machines(s,version,boot)
    digital.machines(s,version,boot)
    machines(s,version,boot)


def machines(s,version,boot):
    ready(s,boot,version)
    if not boot:
        mount(s,version)
    else:
        wait(s,version,50)
    expect(s,nbt(version,'if data block 135 80 2 {HeldItem:{Item:{id:"create:iron_sheet",count:1}}}'),"REMOTE_IRON_SHEET")
    expect(s,"unless entity @e[type=item,x=135,y=80,z=2,distance=..3]","NO_REMOTE_OVERFLOW")
    isolate(s,version)
    report={"span":128,"drive":{}}
    for pos in ("5 82 2","133 82 2","135 82 2"):
        report["drive"][pos]=speed(s,pos,128)
    put(s,"4 82 2","air")
    wait(s,version,55)
    report["disconnected"]=speed(s,"135 82 2",0)
    put(s,"4 82 2","create:shaft[axis=x]")
    wait(s,version,65)
    report["restored"]=speed(s,"135 82 2",128)
    expect(s,nbt(version,'if data block 2 80 12 {TankContent:{Fluid:{id:"minecraft:water",amount:5000}}}'),"RESERVOIR_5000")
    expect(s,nbt(version,"unless data block 132 80 12 TankContent.Fluid"),"NO_REMOTE_FLOW")
    expect(s,"unless data block 133 79 6 Items[0]","NO_REMOTE_ITEMS")
    if boot:
        put(s,"132 80 6","air")
        put(s,"130 80 11","create:creative_motor[facing=east]{ScrollValue:128}")
        wait(s,version,420)
        expect(s,nbt(version,'if data block 133 79 6 Items[{id:"create:iron_sheet",count:9}]'),"TRANSFERRED_NINE")
        expect(s,"unless data block 133 79 6 Items[1]","ONLY_NINE")
        expect(s,nbt(version,'if data block 132 80 12 {TankContent:{Fluid:{id:"minecraft:water",amount:6000}}}'),"TRANSFERRED_6000")
        expect(s,nbt(version,"unless data block 2 80 12 TankContent.Fluid"),"NO_RESIDUAL_WATER")
        isolate(s,version)
    report["items"]=9 if boot else 0
    report["water_mb"]=6000 if boot else 0
    report["other_channel_items"]=0
    s.command("save-all flush","Saved the game")
    status.check(s,version,boot)
    (s.path/f"transmission-{boot}.json").write_text(json.dumps(report,indent=2),encoding="ascii")


def stored(lab,boot,version="1.21.1"):
    world=lab/"world"
    file=world/"data/ender_transmission_matter_transmission.dat"
    data=region.template(file.read_bytes())["data"]
    entities={(obj["x"],obj["y"],obj["z"]):obj for x in (0,8) for obj in region.chunk(world,x,0)["block_entities"]}
    def item(stacks):
        if not stacks:
            return 0
        stack,=stacks
        if stack["id"]!="create:iron_sheet":
            raise AssertionError(stack)
        return stack["Count" if version=="1.20.1" else "count"]
    def water(tank):
        if version=="1.20.1":
            if tank.get("FluidName","minecraft:empty") not in {"minecraft:water","minecraft:empty"} or (
                    tank.get("Amount",0) and tank.get("FluidName")!="minecraft:water"):
                raise AssertionError(tank)
            return tank.get("Amount",0)
        fluid=tank.get("Fluid")
        if not fluid:
            return 0
        if fluid["id"]!="minecraft:water":
            raise AssertionError(fluid)
        return fluid["amount"]
    items=[item(entities[(5,82,6)]["Items"]),item(data["item"]["0"][""]["Items"]),
           item(entities[(133,80,6)]["Items"]),item(entities[(133,79,6)]["Items"])]
    fluids=[water(entities[(2,80,12)]["TankContent"]),water(data["fluid"]["0"][""]),
            water(entities[(132,80,12)]["TankContent"])]
    pressed=entities[(135,80,2)]["HeldItem"]["Item"]
    if version=="1.20.1":
        pressed={"id":pressed["id"],"count":pressed["Count"]}
    if (items!=([0,0,0,9] if boot else [0,9,0,0]) or fluids!=([0,0,6000] if boot else [5000,1000,0]) or
            pressed!={"id":"create:iron_sheet","count":1} or entities[(135,82,2)]["Speed"]!=128 or
            entities[(135,79,6)]["Items"] or entities[(135,80,6)]["Items"] or data["item"]["1"][""]["Items"]):
        raise AssertionError((items,fluids,pressed))
    return dict(items=items,water_mb=fluids,pressed=pressed,network_sha256=server.sha(file),
                region_sha256=server.sha(world/"region/r.0.0.mca"))
