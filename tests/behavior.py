"""World probes for the pinned mixed release set. Run against an empty control with identical commands."""
import json
import re
import time
import server


def expect(s, predicate, marker, seconds=9):
    return s.command("execute " + predicate + " run say LP_" + marker,
                     r"\[Server\].*\bLP_" + re.escape(marker) + r"\b", seconds)


def wait_ticks(s, n=10):
    s.command(f"tick sprint {n}", r"Sprint completed|sprinting is over|Stopped sprinting", 24)


def craft(s, inputs):
    # The north-facing crafter ejects directly into the chest. A new rising edge is required each time.
    for z in (9, 8, 7):
        s.command(f"setblock 8 70 {z} air")
    s.command("setblock 8 70 7 minecraft:chest")
    s.command("setblock 8 70 8 minecraft:crafter[orientation=north_up]")
    for num, item in enumerate(inputs):
        if item:
            s.command(f"item replace block 8 70 8 container.{num} with minecraft:{item} 1")
    s.command("data get block 8 70 8")
    s.command("setblock 8 70 9 minecraft:redstone_block")
    wait_ticks(s, 15)
    s.command("data get block 8 70 7")


def delivery(s, item, marker, yes=True, count=None):
    raw = {"id": "minecraft:"+item}
    if count:
        raw["count"] = count
    test = "if" if yes else "unless"
    expect(s, f"{test} data block 8 70 7 Items[{json.dumps(raw, separators=(',',':'))}]", marker)


def compare(s, enabled, test, marker):
    expect(s, ("if " if enabled else "unless ") + test, marker + ("_MOD" if enabled else "_CONTROL"))


def probe(s, version, boot):
    if version not in ("26.4", "1.21.1"):
        raise ValueError("This scenario requires a native Crafter and the tick command")
    names = [p.name.lower() for p in (s.path / "mods").glob("*.jar")]
    has = lambda token: any(token in name for name in names)
    ac, farm, creeper = has("alternate"), has("nofarmgriefing"), has("nocreeperexplosions")
    saddle, slime, leather = has("saddles"), has("craftableslimeballs"), has("leather")
    hold = has("no-enderman-grief")
    server.write_marker(s, version, boot)
    s.command("datapack list enabled")
    if boot:
        if leather:
            expect(s, 'if data block 6 70 6 Items[{id:"minecraft:leather"}]', "LEATHER_RELOADED")
        if slime:
            delivery(s, "slime_ball", "SLIME_RELOADED", count=9)
        if ac:
            s.command("alternatecurrent", r"Alternate Current is currently disabled")
        compare(s, farm, "block 5 70 5 farmland", "FARM_RELOADED")
    if ac:
        s.command("alternatecurrent on", r"Alternate Current (?:has been|is (?:already|currently)) enabled")
        s.command("alternatecurrent", r"Alternate Current is currently enabled")
    s.command("fill 1 69 11 5 69 11 stone")
    s.command("fill 1 70 11 5 70 11 air")
    s.command("fill 2 70 11 5 70 11 redstone_wire")
    s.command("setblock 1 70 11 redstone_block")
    wait_ticks(s)
    expect(s, "if block 5 70 11 redstone_wire[power=12]", "WIRE_POWER_12")
    s.command("setblock 1 70 11 air")
    wait_ticks(s)
    expect(s, "if block 5 70 11 redstone_wire[power=0]", "WIRE_OFF")
    if ac:
        s.command("alternatecurrent off", r"Alternate Current has been disabled")
        s.command("alternatecurrent", r"Alternate Current is currently disabled")
    s.command("setblock 5 71 5 air")
    s.command("setblock 5 70 5 farmland[moisture=0]")
    s.command("setblock 5 71 5 stone")
    wait_ticks(s, 15)
    compare(s, farm, "block 5 70 5 farmland", "FARM_PROTECTED")
    if not farm:
        expect(s, "if block 5 70 5 dirt", "FARM_DIRT")
    s.command("setblock 3 70 3 dirt")
    expect(s, ("unless" if hold else "if") + " block 3 70 3 #minecraft:enderman_holdable",
           "ENDERMAN_BLOCKED" if hold else "ENDERMAN_VANILLA")
    # Keep the mob test in its own loaded chunk, clear any leftovers before the next boot.
    s.command("forceload add 32 32")
    time.sleep(1)
    s.command("fill 37 69 37 43 69 43 stone")
    s.command("fill 37 70 37 43 70 43 glass")
    s.command("summon minecraft:creeper 40.5 71 40.5 {ignited:1b,Fuse:5s,fuse:5,Tags:[\"lp_probe\"]}",
              r"Summoned new|Summoned a new|Summoned .*Creeper")
    wait_ticks(s, 65)
    expect(s, "unless entity @e[type=creeper,tag=lp_probe]", "CREEPER_GONE")
    compare(s, creeper, "block 40 70 40 glass", "GLASS_PRESERVED")
    craft(s, ["leather", "leather", "leather", "leather", "iron_ingot", "leather", "string", None, "string"])
    delivery(s, "saddle", "CRAFT_SADDLE" if saddle else "NO_SADDLE_PATTERN", saddle)
    if saddle:
        craft(s, [None, None, "iron_ingot", "iron_ingot", "blue_wool", "iron_ingot",
                  "iron_ingot", "iron_ingot", "iron_ingot"])
        delivery(s, "iron_horse_armor", "HORSE_ARMOR")
    craft(s, ["sugar_cane"]*4 + ["water_bucket"] + ["sugar_cane"]*4)
    delivery(s, "slime_ball", "NINE_SLIME" if slime else "NO_SLIME", slime, count=9)
    for x, block in ((6, "furnace"), (7, "smoker")):
        s.command(f"setblock {x} 70 6 air")
        s.command(f"setblock {x} 70 6 {block}")
        s.command(f"item replace block {x} 70 6 container.0 with rotten_flesh")
        s.command(f"item replace block {x} 70 6 container.1 with coal")
    wait_ticks(s, 250)
    for x, block in ((6, "furnace"), (7, "smoker")):
        s.command(f"data get block {x} 70 6")
        compare(s, leather, 'data block %d 70 6 Items[{id:"minecraft:leather"}]' % x, block.upper())
    s.command("save-all flush", "Saved the game")
