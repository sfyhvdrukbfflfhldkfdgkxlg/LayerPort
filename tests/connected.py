"""Create: Connected transmission, clutch thresholds and wound battery.
Use the released blocks themselves. Only drive input shafts and redstone.
"""
import json
import re
from behavior import expect
from crafts import items
from extrusion import wait
from kinetics import block, number, put
import region
import server

ORIGIN="create_connected:"
SHAFT="create:shaft[axis=x]"
CLUTCH="4 110 5"
SHIFT="6 110 5"
BATTERY="5 116 5"
# input speed, lane. The centrifugal clutch defaults to a 64 RPM threshold.
LANES=((32,2),(64,5),(128,8),(-128,11))
COLORS=("amber","aqua","beige","coral","forest","ginger","indigo","maroon",
        "mint","navy","olive","rose","slate","tan","teal","verdant")
CATALYSTS=[ORIGIN+"dye_depot_"+c+"_fan_dyeing_catalyst" for c in COLORS]
BARREL="12 127 10"


def has_dyes(path):
    return any((path/"mods").glob("dye?depot-*.jar"))


def dye_drops(s,boot):
    # /loot ... mine uses the block's own loot table. Leave it in place for the restart.
    if not boot:
        put(s,BARREL,"minecraft:barrel")
    for index,key in enumerate(CATALYSTS):
        pos=f"{10+index%4} 126 {1+index//4}"
        if not boot:
            put(s,pos,key)
        expect(s,f"if block {pos} {key}",f"DYE_BLOCK_{index}")
        if boot:
            expect(s,"if data block "+BARREL+' Items[{id:"'+key+'",count:1}]',f"DYE_RELOADED_{index}")
        s.command(f"loot insert {BARREL} mine {pos} minecraft:diamond_pickaxe")
        stack='{id:"'+key+'",count:'+str(boot+1)+'}'
        expect(s,"if data block "+BARREL+" Items["+stack+"]",f"DYE_MINED_{index}")


def saved_drops(part,blocks,boot):
    barrel=blocks[12,127,10]
    contents=sorted(barrel["Items"],key=lambda it:it["Slot"])
    if (barrel["id"]!="minecraft:barrel" or len(contents)!=len(CATALYSTS) or
            any(it["id"]!=key or it["Slot"]!=i or it["count"]!=boot+1 or
                region.block_name(part,10+i%4,126,1+i//4)!=key
                for i,(it,key) in enumerate(zip(contents,CATALYSTS)))):
        raise AssertionError(("Saved catalyst blocks or drops changed",contents))
    return {it["id"]:it["count"] for it in contents}


def layout(s):
    for pos,kind in [
            ("8 108 5","create:depot"),("8 110 5","create:mechanical_press[facing=east]"),
            ("7 110 5",SHAFT),(SHIFT,ORIGIN+"inverted_gearshift[axis=x]"),("5 110 5",SHAFT),
            (CLUTCH,ORIGIN+"inverted_clutch[axis=x]"),("3 110 5",SHAFT),
            ("2 110 5","create:creative_motor[facing=east]{ScrollValue:128}"),
            (BATTERY,ORIGIN+"kinetic_battery[facing=east]"),("6 116 5",SHAFT),
            ("7 114 5","create:depot"),("7 116 5","create:mechanical_press[facing=east]"),
            ("9 116 5","create:creative_motor[facing=west]{ScrollValue:128}")]:
        put(s,pos,kind)
    for rpm,z in LANES:
        put(s,f"5 122 {z}",SHAFT)
        put(s,f"4 122 {z}",ORIGIN+"centrifugal_clutch[facing=east]")
        put(s,f"3 122 {z}",SHAFT)
        put(s,f"2 122 {z}",f"create:creative_motor[facing=east]{{ScrollValue:{rpm}}}")


def charge(data):
    value=re.search(r"\bbatteryLevel: (-?\d+(?:\.\d+)?(?:[Ee][-+]?\d+)?)",data)
    if not value:
        raise AssertionError(("No charge reading",data))
    return float(value[1])


def held(s,v,x,y,item,marker):
    expect(s,f"if data block {x} {y} 5 "+'{HeldItem:{Item:{id:"'+item+'",'+items(v,1)+'}}}',marker)


def feed(s,v,x,y):
    s.command(f"summon minecraft:item {x}.5 {y+1}.25 5.5 "+'{Item:{id:"minecraft:iron_ingot",'+items(v,1)+'}}',"Summoned")
    wait(s,v,45)
    held(s,v,x,y,"minecraft:iron_ingot","CONNECTED_IDLE_"+str(x))


def probe(s,v,boot):
    server.write_marker(s,v,boot)
    if not boot:
        layout(s)
    def rpm(pos):
        return number(block(s,pos),"Speed")
    def reading():
        return charge(block(s,BATTERY))
    wait(s,v,46)
    lanes=[]
    for speed,z in LANES:
        data=block(s,f"4 122 {z}")
        row=[rpm(f"3 122 {z}"),number(data,"ScrollValue"),rpm(f"5 122 {z}")]
        print("Centrifugal",row,flush=True)
        if row!=[speed,64,speed if abs(speed)>=64 else 0]:
            raise AssertionError((row,data))
        lanes.append(row)
    motions=[]
    def check(mid,end):
        wait(s,v,25)
        result=[rpm(f"{x} 110 5") for x in (3,5,7,8)]
        print("Gears",result,flush=True)
        if result!=[128,mid,end,end]:
            raise AssertionError(result)
        motions.append(result)
    if not boot:
        check(0,0)
        feed(s,v,8,108)
        put(s,"4 110 6","redstone_block")
        check(128,-128)
        wait(s,v,90)
        held(s,v,8,108,"create:iron_sheet","CONNECTED_PRESSED_8")
        put(s,"6 110 6","redstone_block")
        check(128,128)
        if reading()!=0:
            raise AssertionError("Battery charged without an input")
        put(s,"8 116 5",SHAFT)
        wait(s,v,160)
        first=reading()
        wait(s,v,250)
        put(s,"8 116 5","air")
        wait(s,v,30)
        stored=reading()
        print("Battery",first,stored,flush=True)
        if not 0<first<stored or rpm("6 116 5")!=0:
            raise AssertionError(("No mechanical charge",block(s,BATTERY)))
        feed(s,v,7,114)
        if reading()!=stored:
            raise AssertionError("Battery changed while isolated")
        energy=dict(first=first,stored=stored,rpm=0)
    else:
        check(128,128)
        held(s,v,8,108,"create:iron_sheet","CONNECTED_PRESSED_8")
        put(s,"4 110 6","air")
        check(0,0)
        put(s,"6 110 6","air")
        put(s,"4 110 6","redstone_block")
        check(128,-128)
        put(s,"4 110 6","air")
        check(0,0)
        previous=json.loads((s.path/"connected-0.json").read_bytes())["battery"]
        held(s,v,7,114,"minecraft:iron_ingot","CONNECTED_BATTERY_RELOAD")
        stored=reading()
        if stored!=previous["stored"] or rpm("6 116 5")!=0:
            raise AssertionError(("Mechanical charge lost on restart",stored,previous))
        put(s,"5 116 6","redstone_block")
        wait(s,v,38)
        drive=rpm("6 116 5")
        print("Discharge",drive,reading(),block(s,BATTERY),flush=True)
        if drive!=-64 or rpm("7 116 5")!=drive:
            raise AssertionError("Battery did not drive the press")
        wait(s,v,230)
        held(s,v,7,114,"create:iron_sheet","CONNECTED_PRESSED_7")
        put(s,"5 116 6","air")
        wait(s,v,32)
        end=reading()
        if not 0<=end<stored or rpm("7 116 5")!=0:
            raise AssertionError(("No draw or still moving",stored,end))
        energy=dict(stored=stored,end=end,rpm=drive)
    if has_dyes(s.path):
        dye_drops(s,boot)
    expect(s,"unless entity @e[type=item,x=1,y=105,z=0,dx=14,dy=24,dz=14]","CONNECTED_CLEAN")
    s.command("save-all flush","Saved the game")
    result=dict(lanes=lanes,rotation=motions,battery=energy)
    (s.path/f"connected-{boot}.json").write_text(json.dumps(result,indent=2),encoding="ascii")


def disk(path,v,boot):
    part=region.chunk(path/"world",0,0)
    blocks={(b["x"],b["y"],b["z"]):b for b in part["block_entities"]}
    if len(blocks)!=len(part["block_entities"]):
        raise AssertionError("Duplicate block entity")
    def state(pos):
        return region.block_name(part,*pos)
    rotation=[blocks[x,110,5]["Speed"] for x in (3,5,7,8)]
    if (state((4,110,5))!=ORIGIN+"inverted_clutch" or state((6,110,5))!=ORIGIN+"inverted_gearshift" or
            state((5,116,5))!=ORIGIN+"kinetic_battery" or state((8,116,5))!="minecraft:air" or
            any(blocks[x,116,5]["Speed"]!=0 for x in (6,7))):
        raise AssertionError("Battery or control blocks differ from the layout")
    for speed,z in LANES:
        if (state((4,122,z))!=ORIGIN+"centrifugal_clutch" or blocks[4,122,z]["ScrollValue"]!=64 or
                blocks[3,122,z]["Speed"]!=speed or blocks[5,122,z]["Speed"]!=(speed if abs(speed)>=64 else 0)):
            raise AssertionError(("Centrifugal lane",z))
    inventory=[]
    for pos in ((8,108,5),(7,114,5)):
        depot=blocks[pos]
        stack=depot["HeldItem"]["Item"]
        if (depot["id"]!="create:depot" or depot["OutputBuffer"]["Items"] or
                stack["Count" if v=="1.20.1" else "count"]!=1):
            raise AssertionError(("Invalid depot",depot))
        inventory.append(stack["id"])
    result=dict(rotation=rotation,stored=blocks[5,116,5]["batteryLevel"],items=inventory,
                region=server.sha(path/"world/region/r.0.0.mca"))
    if has_dyes(path):
        result["catalysts"]=saved_drops(part,blocks,boot)
    return result


def stored(path,v,boot):
    path_json=path/f"connected-{boot}.json"
    row=json.loads(path_json.read_bytes())
    saved=disk(path,v,boot)
    expected=["create:iron_sheet","create:iron_sheet" if boot else "minecraft:iron_ingot"]
    if (saved["items"]!=expected or saved["rotation"]!=row["rotation"][-1] or
            saved["stored"]!=row["battery"]["end" if boot else "stored"]):
        raise AssertionError(("Connected live and saved results differ",saved,row))
    row["disk"]=saved
    path_json.write_text(json.dumps(row,indent=2),encoding="ascii")
