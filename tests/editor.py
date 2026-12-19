"""WorldEdit 6 on a real named world, using the original EditSession and undo history."""
import json
import re
import region
import server
import status
from behavior import expect


def run(s,version,boot):
    def edit(command,count):
        response=s.command("we6 "+command,r"WorldEdit6 (changed|refused).*",15)
        if not re.search(r"WorldEdit6 changed="+str(count)+r"\b",response):
            raise AssertionError(response)

    if not boot:
        edit("sphere iron_block 2 6 95 6",81)
        expect(s,"if block 6 95 6 iron_block if block 8 95 6 iron_block if block 8 97 8 air","WE6_SHAPE")
        edit("undo",81)
        expect(s,"if block 6 95 6 air if block 8 95 6 air","WE6_UNDO")
        edit("redo",81)
        expect(s,"if block 6 95 6 iron_block if block 8 95 6 iron_block","WE6_REDO")
        edit("set 3 99 3 8 99 8 glass",36)
        edit("replace 3 99 3 8 99 8 glass gold_block",36)
        expect(s,"if block 3 99 3 gold_block if block 8 99 8 gold_block","WE6_REPLACE")
        s.command("setblock 11 99 11 chest","Changed the block")
        s.command("we6 set 9 99 9 12 99 12 stone","WorldEdit6 refused")
        expect(s,"if block 11 99 11 chest if block 9 99 9 air if block 12 99 12 air","WE6_PROTECTED")
    else:
        expect(s,"if block 6 95 6 iron_block if block 8 95 6 iron_block if block 8 97 8 air","WE6_REOPEN")
        expect(s,"if block 3 99 3 gold_block if block 8 99 8 gold_block if block 11 99 11 chest","WE6_PERSISTED")
        edit("set 3 99 3 8 99 8 emerald_block",36)
        edit("undo",36)
        expect(s,"if block 3 99 3 gold_block if block 8 99 8 gold_block","WE6_NEW_UNDO")
    status.check(s,version,boot)
    s.command("save-all flush","Saved the game")
    (s.path/f"editor-{boot}.json").write_text(json.dumps({"sphere":81,"plate":36,"undo":True,
        "redo":not boot,"restart":bool(boot),"protected":"chest"},indent=2),encoding="ascii")


def classic_snapshot(world,x,z):
    part=region.chunk(world,x//16,z//16)
    sections={section["Y"]:section for section in part["Sections"]}
    def at(a,y,c):
        section=sections[y//16]
        index=((y&15)<<8)|((c&15)<<4)|(a&15)
        hi=(section.get("Add",bytes(2048))[index//2]>>(4*(index&1)))&15
        meta=(section["Data"][index//2]>>(4*(index&1)))&15
        return (section["Blocks"][index]|(hi<<8),meta)
    positions=[[i,j,k] for i in range(-2,3) for j in range(-2,3) for k in range(-2,3)
               if at(x+6+i,95+j,z+6+k)==(42,0)]
    if len(positions)!=81 or [0,0,0] not in positions or [2,0,0] not in positions or [2,2,2] in positions:
        raise AssertionError(("Iron sphere",len(positions)))
    if any(at(x+i,99,z+j)!=(41,0) for i in range(3,9) for j in range(3,9)):
        raise AssertionError("Plate changed")
    if (at(x+11,99,z+11)[0]!=54 or at(x+9,99,z+9)!=(0,0) or at(x+12,99,z+12)!=(0,0) or
            not any((t["x"],t["y"],t["z"])==(x+11,99,z+11) and t["id"].lower() in ("chest","minecraft:chest")
                    for t in part["TileEntities"])):
        raise AssertionError("Protected chest changed")
    return {"origin":[x,z],"iron":positions,"gold":36,"chest_id":54}


def classic(s,version,boot):
    level=region.template((s.path/"world/level.dat").read_bytes())["Data"]
    x,z=level["SpawnX"]//16*16,level["SpawnZ"]//16*16
    def edit(command,count):
        response=s.command("we6 "+command,r"WorldEdit6 (changed|refused).*",15)
        if not re.search(r"WorldEdit6 changed="+str(count)+r"\b",response):
            raise AssertionError(response)
    def test(a,y,c,name):
        s.command(f"testforblock {x+a} {y} {z+c} minecraft:{name}",
                  r"successfully found|is at|matches|found the block")
    plate=f"{x+3} 99 {z+3} {x+8} 99 {z+8}"
    if not boot:
        edit(f"sphere iron_block 2 {x+6} 95 {z+6}",81)
        test(6,95,6,"iron_block")
        edit("undo",81)
        test(6,95,6,"air")
        edit("redo",81)
        edit(f"set {plate} glass",36)
        edit(f"replace {plate} glass gold_block",36)
        s.command(f"setblock {x+11} 99 {z+11} minecraft:chest",r"Block placed|successfully placed|block.*changed")
        s.command(f"we6 set {x+9} 99 {z+9} {x+12} 99 {z+12} stone","WorldEdit6 refused")
        s.command(f"we6 set {x} 256 {z} {x} 256 {z} stone","WorldEdit6 refused")
        s.command("we6 set 28000000 95 28000000 28000001 95 28000001 stone","WorldEdit6 refused")
    else:
        test(3,99,3,"gold_block")
        edit(f"set {plate} emerald_block",36)
        edit("undo",36)
    test(6,95,6,"iron_block")
    test(8,99,8,"gold_block")
    test(11,99,11,"chest")
    test(9,99,9,"air")
    status.check(s,version,boot)
    s.command("save-all","Saved the (game|world)")
    report={"sphere":81,"plate":36,"undo":True,"redo":not boot,"restart":bool(boot),"protected":"chest"}
    (s.path/f"editor-{boot}.json").write_text(json.dumps(report,indent=2))


def after_stop(path,boot):
    world=path/"world"
    level=region.template((world/"level.dat").read_bytes())["Data"]
    data=classic_snapshot(world,level["SpawnX"]//16*16,level["SpawnZ"]//16*16)
    if boot and data!=json.loads((path/"editor-0.json").read_bytes())["disk"]:
        raise AssertionError("Classic block map changed on restart")
    target=path/f"editor-{boot}.json"
    output=json.loads(target.read_bytes())
    output["disk"]=data
    target.write_text(json.dumps(output,indent=2))


def probe(s,version,boot):
    server.write_marker(s,version,boot)
    if version in ("1.7.10","1.12.2"):
        return classic(s,version,boot)
    run(s,version,boot)
