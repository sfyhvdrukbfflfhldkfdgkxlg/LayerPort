"""Black-box XP orb tests. Assertions are based on entities serialized by the running game."""
import json
import math
import re
import time

import server
import region


def saved(path,modded):
    """Resolve the actual test cell after the server has closed all region files."""
    data=region.entities(path/"world",0,0)
    orbs=[e for e in data if e["id"]=="minecraft:experience_orb"
          and math.dist(e["Pos"],(12.5,71.2,12.5))<=3]
    wanted=[23] if modded else [3,7,13]
    if sorted(x["Value"] for x in orbs)!=wanted or not all(o["NoGravity"] for o in orbs):
        raise AssertionError(f"Incorrect persisted XP {orbs}")
    result={"values":wanted,"total":sum(wanted),
            "region_sha256":server.sha(region.overworld(path/"world")/"entities/r.0.0.mca")}
    if modded:
        orb,=orbs
        key,=(k for k in ("clumpedMap","ClumpsStoredValues") if k in orb)
        if orb[key]!={"3":1,"7":1,"13":1}:
            raise AssertionError("Wrong saved denomination map "+str(orb[key]))
        result.update(key=key,denominations=orb[key])
    return result


def summon(s):
    for value in (3, 7, 13):
        s.command("summon minecraft:experience_orb 12.5 71.2 12.5 "
                  f"{{Value:{value}s,Health:5s,NoGravity:1b,Motion:[0.0d,0.0d,0.0d]}}", "Summoned")


def check(s, version, boot, save_result=True):
    modded = any(p.name.lower().startswith("clumps-") for p in (s.path / "mods").glob("*.jar"))
    if not boot:
        s.command("setblock 12 70 12 stone", r"Changed the block|Successfully filled")
        summon(s)
    time.sleep(3)
    start = len(s.lines)
    # Other chunks can generate XP from ordinary mob deaths. Sample the full test cell
    # around the stationary inputs, including any extra or split orbs in that cell.
    selector = "@e[type=minecraft:experience_orb,x=12.5,y=71.2,z=12.5,distance=..3]"
    s.command("execute as "+selector+" run data get entity @s")
    count = s.command("execute if entity "+selector, r"Test passed|test failed")
    if not re.search(r"count: " + ("1" if modded else "3") + r"\b", count, re.I):
        raise AssertionError("Unexpected count " + count)
    orbs = [line for line in s.lines[start:] if "has the following entity data" in line]
    if any("NoGravity: 1b" not in line for line in orbs):
        raise AssertionError("Unexpected moving XP in test cell "+str(orbs))
    values = sorted(int(re.search(r"\bValue: (\d+)", line)[1]) for line in orbs)
    expected = [23] if modded else [3, 7, 13]
    if values != expected:
        raise AssertionError(f"XP conservation failed {values}, expected {expected}")
    if modded:
        table = re.search(r"(?:ClumpsStoredValues|clumpedMap): \{([^}]+)}", orbs[0])
        if not table or sorted(re.findall(r"(\d+): (\d+)", table[1])) != [("13","1"), ("3","1"), ("7","1")]:
            raise AssertionError("Missing denomination counts " + orbs[0])
    s.command("say LP_XP_OK_" + ("MERGED" if modded else "CONTROL") + "_23", r"\[Server\].*LP_XP_OK_")
    s.command("save-all flush", "Saved the game")
    if save_result:
        (s.path/f"orbs-{boot}.json").write_text(json.dumps({"values":values,"modded":modded},indent=2),encoding="ascii")


def probe(s, version, boot):
    server.write_marker(s, version, boot)
    check(s, version, boot)
