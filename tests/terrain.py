"""Terralith generation and Structory template, persisted location and region checks."""
import json
import re
import time

from behavior import expect
from region import chunk
import status


def locate(s, command):
    line = s.command(command, r"nearest .* is at \[|could not find|unknown (?:structure|biome)", 95)
    position = re.search(r"is at \[(-?\d+), (?:~|-?\d+), (-?\d+)\]",line)
    if not position:
        raise AssertionError(line)
    x,z = map(int,position.groups())
    s.command(f"forceload add {x} {z}")
    return x,z


def probe(s, version, boot):
    if not boot:
        s.command("forceload add 0 0 31 31")
        time.sleep(2)
        s.command("setblock 0 200 0 gold_block", "Changed the block")
        s.command("place template structory:harvest/ruined_mossy_spruce_house 0 201 0","(?:Placed|Loaded) template", 45)
        biome = locate(s, "locate biome #terralith:skylands")
        structure = locate(s,"locate structure structory:ruin_grassy")
        (s.path/"points.json").write_text(json.dumps([biome,structure]))
        time.sleep(2)
    else:
        biome,structure = json.loads((s.path/"points.json").read_bytes())
    expect(s, "if block 0 200 0 gold_block", "TERRAIN_ANCHOR", 30)
    expect(s, "if block 2 201 3 mossy_cobblestone", "STRUCTORY_TEMPLATE", 30)
    status.check(s, version, boot)
    s.command("save-all flush","Saved the game", 90)
    result = {}
    for key, (x,z) in {"terralith":biome,"structory":structure}.items():
        part = chunk(s.path/"world",x//16,z//16)
        result[key] = {"x":x, "z":z, "status":part["Status"], "biomes": sorted({
            name for sec in part["sections"] for name in sec.get("biomes",{}).get("palette",[])}),
            "starts":sorted(part["structures"]["starts"].keys())}
    (s.path/f"terrain-{boot}.json").write_text(json.dumps(result,indent=2))
    if not any(k.startswith("terralith:") for k in result["terralith"]["biomes"]):
        raise AssertionError(result)
    if "structory:ruin_grassy" not in result["structory"]["starts"]:
        raise AssertionError(result)
    s.command("say LP_NATURAL_CHUNKS",r"\[Server\].*LP_NATURAL_CHUNKS")
