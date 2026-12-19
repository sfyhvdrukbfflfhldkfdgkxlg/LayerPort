"""Craft, dispense, move, burn, mine and reload registered mod objects on real vanilla machines."""
import re
import time

import server
from behavior import expect, wait_ticks


def inventory(s, where, key, label, count=None, slot=None):
    s.command(f"data get block {where}")
    snbt = 'id:"' + key + '"'
    if count is not None:
        snbt += ",count:" + str(count)
    if slot is not None:
        snbt += ",Slot:" + str(slot) + "b"
    expect(s, f"if data block {where} Items[{{{snbt}}}]", label)


def machines(s, version, boot):
    block = "charcoalblock:charcoal_block"
    tiny = "tinycoal:tinycharcoal"
    if boot:
        expect(s, f"if block 10 70 3 {block}", "COAL_BLOCK_RELOAD")
        inventory(s, "10 70 4", block, "COAL_LOOT_RELOAD")
        inventory(s, "12 70 9", tiny, "TINY_FUEL_RELOAD", 7, 1)
        for x in (10,12):
            inventory(s, f"{x} 68 9", "minecraft:iron_ingot", f"AUTO_RELOAD_{x}")
        return
    s.command(f"setblock 10 70 3 {block}")
    expect(s, f"if block 10 70 3 {block}", "COAL_BLOCK_PLACED")
    s.command("setblock 10 70 4 chest")
    s.command("loot insert 10 70 4 mine 10 70 3 minecraft:diamond_pickaxe")
    inventory(s, "10 70 4", block, "COAL_LOOT")
    # Use the block's own loot in its reverse recipe, then feed the result into the other mod.
    s.command("setblock 12 70 3 chest")
    s.command("setblock 12 70 4 crafter[orientation=north_up]")
    s.command("item replace block 12 70 4 container.0 from block 10 70 4 container.0")
    s.command("setblock 12 70 5 redstone_block")
    wait_ticks(s, 15)
    inventory(s, "12 70 3", "minecraft:charcoal", "BLOCK_TO_CHARCOAL", 9)
    for x in (10, 12):
        # A north-facing crafter feeds a side hopper. Only valid furnace fuel can go in
        # through a horizontal face. The output hopper pulls the ingot into a chest.
        for y, z, kind in ((68, 9, "chest"), (69, 9, "hopper[facing=down]"), (70, 9, "furnace"),
                           (70, 10, "hopper[facing=north]"), (70, 11, "crafter[orientation=north_up]")):
            s.command(f"setblock {x} {y} {z} {kind}")
        s.command(f"item replace block {x} 70 9 container.0 with minecraft:raw_iron")
    for slot in range(9):
        s.command(f"item replace block 10 70 11 container.{slot} with minecraft:charcoal")
    s.command("item replace block 12 70 11 container.0 from block 12 70 3 container.0")
    s.command("setblock 10 70 12 redstone_block")
    s.command("setblock 12 70 12 redstone_block")
    wait_ticks(s, 245)
    for x in (10,12):
        s.command(f"data get block {x} 70 10")
        s.command(f"data get block {x} 70 9")
        inventory(s, f"{x} 68 9", "minecraft:iron_ingot", f"AUTO_SMELT_{x}", slot=0)
        expect(s, f"unless data block {x} 70 10 Items[0]", f"HOPPER_EMPTY_{x}")
    expect(s, "if block 10 70 9 furnace[lit=true]", "LONG_FUEL_BURNING")
    expect(s, "if block 12 70 9 furnace[lit=false]", "TINY_FUEL_SPENT")
    inventory(s, "12 70 9", tiny, "TINY_FUEL_LEFT", 7, 1)
    s.command("save-all flush", "Saved the game")


def legacy(s, version, boot):
    if not boot:
        s.command("setblock 10 70 3 charcoalblock:charcoal_block")
        for x, key in [(10, "charcoalblock:charcoal_block"), (12, "tinycoal:tinycharcoal")]:
            s.command(f"setblock {x} 70 9 furnace")
            s.command(f"item replace block {x} 70 9 container.0 with raw_iron")
            s.command(f"item replace block {x} 70 9 container.1 with {key}")
        time.sleep(11)
    expect(s, "if block 10 70 3 charcoalblock:charcoal_block", "COAL_BLOCK_PERSIST")
    for x in (10,12):
        inventory(s, f"{x} 70 9", "minecraft:iron_ingot", f"IRON_{x}")
    s.command("save-all flush", "Saved the game")


def probe(s, version, boot):
    server.write_marker(s,version,boot)
    if version == "1.20.1":
        legacy(s, version, boot)
    else:
        machines(s, version, boot)
