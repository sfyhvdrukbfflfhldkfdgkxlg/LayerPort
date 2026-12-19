"""Black-box Create 6 on 1.21.1. Read block entities and real machine output in the running server."""
import json
import re
import time

from behavior import expect, wait_ticks
import server
import status


def put(s, pos, block):
    s.command(f"setblock {pos} {block}", r"Changed the block", 10)


def block(s, pos):
    return s.command("data get block "+pos, re.escape(pos.replace(" ",", ")) + r" has the following block data:")


def number(nbt, field):
    match = re.search(r"\b" + field + r": (-?\d+(?:\.\d+)?)",nbt)
    if not match:
        raise AssertionError(f"Missing field {field} in {nbt}")
    return float(match[1])


def matrix(s, addition, velocity):
    actual = {}
    pieces = {"3 72 3":velocity, "4 72 3":velocity, "5 72 3":velocity,
              "6 72 3":velocity, "6 72 4":-velocity}
    if addition:
        pieces["7 72 4"] = -velocity
    for where, rpm in pieces.items():
        data = block(s,where)
        actual[where] = number(data,"Speed")
        if actual[where] != rpm:
            raise AssertionError(f"{where} expected {rpm} RPM, found {actual[where]}")
    return actual


def energy(s):
    return int(number(block(s,"8 72 4"),"energy"))


def machines(s, version, boot):
    addition = any(p.name.lower().startswith("createaddition-") for p in (s.path/"mods").glob("*.jar"))
    report = {}
    if not boot:
        put(s,"3 72 3","create:creative_motor[facing=east]{ScrollValue:128}")
        put(s,"4 72 3","create:shaft[axis=x]")
        put(s,"5 72 3","create:mechanical_press[facing=east]")
        put(s,"5 70 3","create:depot")
        put(s,"6 72 3","create:cogwheel[axis=x]")
        put(s,"6 72 4","create:cogwheel[axis=x]")
        if addition:
            put(s,"7 72 4","createaddition:alternator[facing=west]")
            put(s,"8 72 4","createaddition:modular_accumulator")
        wait_ticks(s,15)
        report["before"] = matrix(s,addition,128)
        if addition:
            report["initial_fe"] = energy(s)
        s.command('summon minecraft:item 5.5 71.2 3.5 {Item:{id:"minecraft:iron_ingot",count:1}}',"Summoned")
        wait_ticks(s,160)
    else:
        wait_ticks(s,20)
        prior = json.loads((s.path/"kinetics-0.json").read_bytes())
        if addition and energy(s) < prior["final_fe"]:
            raise AssertionError("Stored energy lost on restart")
    report["rotation"] = matrix(s,addition,128)
    drive = block(s,"3 72 3")
    report["capacity"] = number(drive,"Capacity")
    report["stress"] = number(drive,"Stress")
    if report["capacity"] != 2097152 or report["stress"] != (9216 if addition else 1024):
        raise AssertionError("Kinetic network stress mismatch "+drive)
    expect(s, 'if data block 5 70 3 {HeldItem:{Item:{id:"create:iron_sheet",count:1}}}',
           "CREATE_SHEET_RELOADED" if boot else "CREATE_SHEET_PRESSED")
    expect(s, "unless entity @e[type=item,x=5,y=70,z=3,distance=..2]", "CREATE_NO_OVERFLOW")
    if addition:
        report["running_fe"] = energy(s)
        if report["running_fe"] <= report.get("initial_fe",0):
            raise AssertionError("Alternator did not charge the accumulator")
    # Disconnect the drive shaft, wait for the pending network recalculation and measure the load.
    put(s,"4 72 3","air")
    wait_ticks(s,35)
    report["coast_rpm"] = number(block(s,"5 72 3"),"Speed")
    if report["coast_rpm"] != 0:
        raise AssertionError("Press still driven after shaft removal")
    if addition:
        paused = energy(s)
        wait_ticks(s,35)
        if energy(s) != paused:
            raise AssertionError("Accumulator still charging after shaft removal")
        report["paused_fe"] = paused
    put(s,"4 72 3","create:shaft[axis=x]")
    wait_ticks(s,45)
    report["reconnected"] = matrix(s,addition,128)
    if addition:
        report["final_fe"] = energy(s)
        if report["final_fe"] <= report["paused_fe"]:
            raise AssertionError("Alternator did not resume")
    status.check(s,version,boot)
    s.command("say LP_CREATE_DRIVE_OK",r"\[Server\].*LP_CREATE_DRIVE_OK")
    s.command("save-all flush","Saved the game")
    (s.path/f"kinetics-{boot}.json").write_text(json.dumps(report,indent=2))


def probe(s, version, boot):
    server.write_marker(s, version, boot)
    machines(s, version, boot)
