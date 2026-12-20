"""Compare pumped liquid fuel, Create heat state and real heated mixing across two boots."""
import json
from behavior import expect
from crafter_grid import count
from extrusion import wait
from kinetics import block, number, put
import region
import server

BURNER="createaddition:liquid_blaze_burner"
INPUTS={"minecraft:copper_ingot":1, "create:zinc_ingot":1}
BRASS="create:brass_ingot"
# y, fluid, expected heat, fuel code, unburnt mB after 100 mB portions
LINES=((80,"minecraft:lava","kindled",1,400),
       (90,"createaddition:bioethanol","seething",2,500),
       (100,"minecraft:water","smouldering",0,0))


def install(s):
    for y,*_ in LINES:
        for x,dy,z,device in (
            (3,0,11,"create:cogwheel[axis=x]"),
            (3,0,12,"create:mechanical_pump[facing=east]"),
            (2,0,12,"create:fluid_tank"),(4,0,12,BURNER),
            (4,1,12,"create:basin"),(4,3,12,"create:mechanical_mixer"),
            (5,3,12,"create:cogwheel[axis=y]"),
            (5,4,12,"create:creative_motor[facing=down]{ScrollValue:128}")):
            put(s,f"{x} {y+dy} {z}",device)


def probe(s,v,boot):
    server.write_marker(s,v,boot)
    if not boot:
        install(s)
    wait(s,v,40)
    for y,fluid,heat,level,left in LINES:
        if boot and not level:
            continue  # The cold basin must retain its original pair.
        for item in INPUTS:
            amount="Count:1b" if v=="1.20.1" else "count:1"
            s.command(f'summon minecraft:item 4.5 {y+2}.25 12.5 '+ '{Item:{id:"'+item+'",'+amount+'}}',"Summoned")
    if not boot:
        wait(s,v,80)
        for y,fluid,*_ in LINES:
            for item in INPUTS:
                expect(s,f'if data block 4 {y+1} 12 InputItems.Items[{{id:"{item}"}}]',f"COLD_{y}_{item.split(':')[1].upper()}")
            expect(s,f"unless data block 4 {y+1} 12 OutputItems.Items[0]",f"COLD_{y}_EMPTY")
            tag='FluidName:"'+fluid+'",Amount:1000' if v=="1.20.1" else 'Fluid:{id:"'+fluid+'",amount:1000}'
            s.command(f"data merge block 2 {y} 12 "+'{TankContent:{'+tag+'}}',"Modified block data")
            put(s,f"2 {y} 11","create:creative_motor[facing=east]{ScrollValue:128}")
    wait(s,v,180)
    for y,fluid,heat,level,left in LINES:
        expect(s,f"if block 4 {y} 12 {BURNER}[blaze={heat}]",f"HEAT_{heat.upper()}")
        if number(block(s,f"3 {y} 12"),"Speed")!=-128 or number(block(s,f"4 {y+3} 12"),"Speed")!=128:
            raise AssertionError("Unexpected pump or mixer speed")
        if level:
            expect(s,f'if data block 4 {y+1} 12 OutputItems.Items[{{id:"{BRASS}"}}]',f"BRASS_{y}")
        else:
            expect(s,f"unless data block 4 {y+1} 12 OutputItems.Items[0]","NO_WATER_HEAT")
    expect(s,"unless entity @e[type=item,x=1,y=79,z=10,dx=6,dy=27,dz=5]","MIX_NO_DROPS")
    s.command("save-all flush","Saved the game")


def fluid_content(tank,v,fluid,amount):
    if v=="1.20.1":
        actual=tank["FluidName"],tank["Amount"]
    else:
        row=tank.get("Fluid",{})
        actual=row.get("id","minecraft:empty"),row.get("amount",0)
    if actual!=(fluid if amount else "minecraft:empty",amount):
        raise AssertionError((fluid,amount,tank))
    return amount


def disk(path,v,boot):
    world=path/"world"
    chunk=region.chunk(world,0,0)
    blocks={(b["x"],b["y"],b["z"]):b for b in chunk["block_entities"]}
    if len(blocks)!=len(chunk["block_entities"]):
        raise AssertionError("Duplicate block entity")
    results={}
    for y,fluid,heat,level,left in LINES:
        state=region.block_state(chunk,4,y,12)
        machine=blocks[4,y,12]
        ticks=machine["burnTimeRemaining"]
        if (state["Name"]!=BURNER or state["Properties"]["blaze"]!=heat or machine["id"]!=BURNER
                or machine["fuelLevel"]!=level or not (10000<ticks<12000 if level else ticks==0)):
            raise AssertionError((state,machine))
        reservoir=blocks[2,y,12]
        source=fluid_content(reservoir["TankContent"],v,fluid,0 if level else 1000)
        tank=fluid_content(machine["TankContent"],v,fluid,left)
        basin=blocks[4,y+1,12]
        def inventory(field):
            rows=basin[field]["Items"]
            result={item["id"]:item[count(v)] for item in rows}
            if len(rows)!=len(result): raise AssertionError(rows)
            return result
        inputs,outputs=inventory("InputItems"),inventory("OutputItems")
        if (basin["id"]!="create:basin" or basin.get("Overflow") or
                inputs!=({} if level else INPUTS) or outputs!=({BRASS:2*(boot+1)} if level else {})):
            raise AssertionError(basin)
        results[fluid]=dict(source_mb=source,tank_mb=tank,heat=heat,ticks=ticks,inputs=inputs,outputs=outputs)
    return dict(lines=results,region=server.sha(world/"region/r.0.0.mca"))


def stored(path,v,boot):
    data=disk(path,v,boot)
    if boot:
        previous=json.loads((path/"burner-0.json").read_bytes())
        for fluid,line in data["lines"].items():
            if line["ticks"] and line["ticks"]>=previous["lines"][fluid]["ticks"]:
                raise AssertionError(("Fuel clock did not advance",fluid,line))
    (path/f"burner-{boot}.json").write_text(json.dumps(data,indent=2),encoding="ascii")
