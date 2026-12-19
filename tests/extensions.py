"""Create add-on behavior with real machines, Farmer's Delight inputs and no test mod."""
import json
import re

from behavior import expect, wait_ticks
from kinetics import block, put, number
import server
import status


def extrusion(s):
    data = block(s,"3 110 4")
    if 'id: "minecraft:cobblestone"' not in data:
        raise AssertionError("Extruder did not produce cobblestone")
    out = re.search(r"OutputInventory: \{[^]]+]",data)
    if not out:
        raise AssertionError(data)
    return int(number(out[0],"count"))


def rpm(s, where, expected):
    speed = number(block(s,where),"Speed")
    if speed != expected:
        raise AssertionError(f"{where} expected {expected} rpm, found {speed}")
    return speed


def build(s):
    # Second floor in the same forced chunk. No overlap with the larger factory scenario.
    s.command("fill 1 109 3 5 111 5 stone",r"Successfully filled")
    # In 1.6.11 both stone and cobblestone match lava plus water. Select the
    # latter explicitly, with a filter. The dedicated test also runs unfiltered.
    select=('{Filter:{id:"minecraft:cobblestone",count:1}}'
            if (s.path/"mods/create_mecanical_extruder-1.20.1-1.6.11-6.0.6.jar").is_file() else "")
    for pos, part in (
        ("3 110 4","create_mechanical_extruder:mechanical_extruder[facing=south]"+select),
        ("2 110 4","water"), ("4 110 4","lava"),
        ("7 110 7","create:depot"), ("11 110 7","create:basin"),
        ("8 111 10","create_new_age:basic_motor[facing=east]"),
        ("9 111 10","create:shaft[axis=x]"),
        ("7 111 10","createaddition:alternator[facing=west]"),
    ):
        put(s,pos,part)
    for x in (7,11):
        put(s,f"{x} 112 7",'sliceanddice:slicer{HeldItem:{id:"farmersdelight:iron_knife",count:1}}')
        put(s,f"{x-1} 112 7","create:cogwheel[axis=y]")
        s.command(f"summon minecraft:item {x}.5 111.2 7.5 " +
                  '{Item:{id:"farmersdelight:cabbage",count:1}}',"Summoned")
    wait_ticks(s,80)
    expect(s, 'if data block 7 110 7 {HeldItem:{Item:{id:"farmersdelight:cabbage",count:1}}}',"UNSLICED_DEPOT")
    expect(s, 'if data block 11 110 7 {InputItems:{Items:[{id:"farmersdelight:cabbage",count:1}]}}',
           "UNSLICED_BASIN")
    expect(s, "unless data block 3 110 4 OutputInventory.Items[0]","EXTRUDER_IDLE")
    rpm(s,"9 111 10",0)
    for x in (6,10):
        put(s,f"{x} 113 7","create:creative_motor[facing=down]{ScrollValue:-128}")
    put(s,"3 110 3","create:creative_motor[facing=south]{ScrollValue:128}")
    put(s,"6 111 10","create:creative_motor[facing=east]{ScrollValue:128}")
    wait_ticks(s,360)


def check_slicing(s):
    results = {}
    expect(s, 'if data block 7 110 7 {HeldItem:{Item:{id:"farmersdelight:cabbage_leaf",count:2}}}',
           "DEPOT_LEAVES")
    expect(s, 'if data block 11 110 7 {OutputItems:{Items:[{id:"farmersdelight:cabbage_leaf",count:2}]}}',
           "BASIN_LEAVES")
    expect(s,"unless data block 11 110 7 InputItems.Items[0]","BASIN_DRAINED")
    for x,label in ((7,"depot"),(11,"basin")):
        pos = f"{x} 112 7"
        speed = rpm(s,pos,-128)
        expect(s, "if data block " + pos +
               ' {HeldItem:{id:"farmersdelight:iron_knife",components:{"minecraft:damage":1}}}',
               "TOOL_WEAR_"+label.upper())
        expect(s,f"unless entity @e[type=item,x={x},y=110,z=7,distance=..2]","NO_SPILL_"+label.upper())
        results[label] = {"leaves":2, "knife_damage":1, "rpm":speed}
    return results


def machines(s, version, boot):
    if not boot:
        build(s)
    else:
        wait_ticks(s,25)
    report = check_slicing(s)
    count = extrusion(s)
    if boot:
        previous = json.loads((s.path/f"extensions-{boot-1}.json").read_bytes())
        if count != previous["cobblestone"]:
            raise AssertionError("Output changed while the extruder was stopped")
    if not 0 < count <= 64:
        raise AssertionError(count)
    # Leave the extruder stopped until the next boot. Verify the count survives a full restart.
    if not boot:
        rpm(s,"3 110 4",128)
        put(s,"3 110 3","air")
        wait_ticks(s,50)
    rpm(s,"3 110 4",0)
    report["cobblestone"] = extrusion(s)
    report["alternator_rpm"] = rpm(s,"7 111 10",128)
    report["shaft_rpm"] = rpm(s,"9 111 10",16)
    report["capacity"] = number(block(s,"9 111 10"),"Capacity")
    motor = block(s,"8 111 10")
    report.update(energy=number(motor,"energy"), usage=number(motor,"eUse"))
    if report["capacity"] != 512 or min(report["energy"],report["usage"]) <= 0:
        raise AssertionError(report)
    # Disconnect only the generator. The consuming motor has a real buffer to run down.
    put(s,"7 111 10","air")
    wait_ticks(s,50)
    report["coasting_energy"] = number(block(s,"8 111 10"),"energy")
    if not 0 < report["coasting_energy"] < report["energy"]:
        raise AssertionError("Buffer not discharging")
    wait_ticks(s,1500)
    report["coast_rpm"] = rpm(s,"9 111 10",0)
    report["exhausted_energy"] = number(block(s,"8 111 10"),"energy")
    if report["exhausted_energy"] >= report["usage"] or extrusion(s) != report["cobblestone"]:
        raise AssertionError(report)
    put(s,"7 111 10","createaddition:alternator[facing=west]")
    wait_ticks(s,200)
    report["restarted_rpm"] = rpm(s,"9 111 10",16)
    report["recharged"] = number(block(s,"8 111 10"),"energy")
    if report["recharged"] <= report["exhausted_energy"]:
        raise AssertionError(report)
    status.check(s,version,boot)
    s.command("save-all flush","Saved the game")
    (s.path/f"extensions-{boot}.json").write_text(json.dumps(report,indent=2))


def probe(s, version, boot):
    server.write_marker(s,version,boot)
    machines(s,version,boot)


def expanded(s, version, boot):
    import industry
    industry.mixed(s,version,boot)
    machines(s,version,boot)
