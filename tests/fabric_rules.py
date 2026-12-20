"""Scarpet execution and true/false controls for Carpet's fillUpdates injections."""
import json
import re
import server
import status
from behavior import expect,wait_ticks


def adhesion(s,version):
    results=[]
    pairs=[("false","chain[axis=z]","stone",False),
           ("stick_to_all","chain[axis=z]","stone",True),
           ("stick_to_all","chain[axis=y]","stone",False),
           ("false","slime_block","stone",True),
           ("false","slime_block","honey_block",False),
           ("false","honey_block","slime_block",False)]
    for i,(rule,center,side,joined) in enumerate(pairs):
        if version in ("26.1.2","26.4") and center.startswith("chain["):
            center="iron_"+center
        s.command("carpet chainStone "+rule,r"chainStone.*"+rule)
        s.command("fill 3 136 7 7 136 8 air")
        for pos,block in [("4 136 7","piston[facing=east]"),("5 136 7",center),
                          ("5 136 8",side),("3 136 7","redstone_block")]:
            s.command("setblock "+pos+" "+block,r"Changed the block")
        wait_ticks(s,12)
        moved=6 if joined else 5
        expect(s,"if block 4 136 7 piston[extended=true] if block 6 136 7 "+center+
               f" if block {moved} 136 8 {side} if block {11-moved} 136 8 air","ADHESION_"+str(i))
        results.append(moved)
    s.command("fill 3 136 7 7 136 8 air",r"Successfully filled")
    return results


def carried(s,boot):
    """Exercise both movers with distinct adjacent inventories, then read them back after restart."""
    rows=[]
    for z,rule in ((3,"false"),(10,"true")):
        cargo=[("copper_ingot",7),("iron_ingot",11)]
        if not boot:
            s.command("carpet movableBlockEntities "+rule,r"movableBlockEntities.*"+rule)
            s.command(f"setblock 4 137 {z} piston[facing=east]",r"Changed the block")
            for x,(item,count) in enumerate(cargo,5):
                s.command(f"setblock {x} 137 {z} barrel",r"Changed the block")
                s.command(f"item replace block {x} 137 {z} container.0 with minecraft:{item} {count}",r"Replaced a slot")
            s.command(f"setblock 3 137 {z} redstone_block",r"Changed the block")
            wait_ticks(s,16)
        expect(s,f"if block 4 137 {z} piston[extended=true] if block 5 137 {z} piston_head "
               f"unless entity @e[type=item,x=6,y=137,z={z},distance=..2]",f"PISTON_HEAD_{z}")
        for x,(item,count) in enumerate(cargo,6):
            at=f"{x} 137 {z}"
            expect(s,f'if block {at} barrel if data block {at} Items[{{id:"minecraft:{item}",count:{count}}}] '
                   f'unless data block {at} Items[1]',f"PISTON_CARGO_{x}_{z}")
            rows.append([x,z,item,count])
    if not boot:
        s.command("carpet movableBlockEntities false",r"movableBlockEntities.*false")
    return rows


def carried_disk(world):
    """Check the final barrel positions and complete inventories in the closed world."""
    import region
    part=region.chunk(world,0,0)
    rows=[]
    for z in (3,10):
        if region.block_name(part,5,137,z)!="minecraft:piston_head":
            raise ValueError("Missing saved piston head")
        for x in (6,7):
            if region.block_name(part,x,137,z)!="minecraft:barrel":
                raise ValueError("Missing moved barrel")
            barrel,=(e for e in part["block_entities"] if (e["x"],e["y"],e["z"])==(x,137,z))
            if barrel["id"]!="minecraft:barrel":
                raise ValueError("Mismatched barrel entity")
            item,=barrel["Items"]
            if item["Slot"]!=0 or not item["id"].startswith("minecraft:"):
                raise ValueError("Unexpected barrel contents")
            rows.append([x,z,item["id"].split(":")[1],item["count"]])
    return {"carried":rows,"region":server.sha(region.overworld(world)/"region/r.0.0.mca")}


def exercise(s,version,boot,gear=False):
    x,y,z=9,135,12
    pos=f"{x} {y} {z}"
    support=f"{x} {y-1} {z}"
    row={}
    s.command("script run print(123456+234567)",r"\b358023\b",20)
    row["arithmetic"]=358023
    if gear:
        # Force a real Fabric script to interact with the live NeoForge Create network.
        s.command("script run print(block(135,82,2))",r"create:mechanical_press")
        row["machine"]="create:mechanical_press"
        s.command("script run set(4,82,2,'air')")
        wait_ticks(s,45)
        expect(s,"if block 4 82 2 minecraft:air","SCARPET_BREAK")
        import transmission
        row["halt"]=transmission.speed(s,"135 82 2",0)
        s.command("script run set(4,82,2,'create:shaft','axis','x')")
        wait_ticks(s,65)
        expect(s,"if block 4 82 2 create:shaft[axis=x]","SCARPET_SHAFT")
        row["restart"]=transmission.speed(s,"135 82 2",128)
    s.command("carpet fillUpdates false",r"fillUpdates.*false")
    s.command("setblock "+support+" stone",r"Changed the block")
    s.command("setblock "+pos+" torch",r"Changed the block")
    s.command(f"fill {support} {support} air",r"Successfully filled")
    wait_ticks(s,20)
    expect(s,f"if block {support} air if block {pos} torch","TORCH_FLOATS")
    row["suppressed"]=True
    s.command("carpet fillUpdates true",r"fillUpdates.*true")
    s.command("setblock "+support+" stone",r"Changed the block")
    expect(s,f"if block {support} stone if block {pos} torch","TORCH_SUPPORTED")
    s.command(f"fill {support} {support} air",r"Successfully filled")
    wait_ticks(s,20)
    expect(s,f"if block {support} air if block {pos} air","TORCH_DROPS")
    row["notified"]=True
    row["piston_x"]=adhesion(s,version)
    if version=="1.21.1" and (s.path/"mods/supplementaries-1.21.1-4.1.8-neoforge.jar").is_file():
        row["carried"]=carried(s,boot)
    s.command("save-all flush","Saved the game",90)
    (s.path/f"scarpet-{boot}.json").write_text(json.dumps(row,indent=2),encoding="ascii")


def probe(s,version,boot):
    server.write_marker(s,version,boot)
    exercise(s,version,boot)
    status.check(s,version,boot)


def coupled(s,version,boot):
    import transmission
    transmission.probe(s,version,boot)
    exercise(s,version,boot,gear=True)
