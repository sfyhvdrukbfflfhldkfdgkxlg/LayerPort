"""Read the two chests in Create's precision-mechanism GameTest after the server has exited."""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import re
import zipfile

import region

TEST="TestProcessing.precisionMechanismCrafting"
TEMPLATE="create:gametest/processing/precision_mechanism_crafting"
RESULT="create:precision_mechanism"
INPUT="create:golden_sheet"
LOCK=json.loads((Path(__file__).parent/"mods.lock.json").read_bytes())["cr21"]


def require(value,message):
    if not value:
        raise ValueError(message)


def sha(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream,"sha256").hexdigest()


def items(chest):
    result=Counter()
    for stack in chest["Items"]:
        require(stack["count"]>0,"Invalid item count")
        result[stack["id"]]+=stack["count"]
    return dict(result)


def snapshot(run):
    """Inspect the locked layout for the 1.21.1 terrain pack in its isolated world."""
    world=run/"world"
    jar=run/"mods"/LOCK["filename"]
    require(sha(jar)==LOCK["sha256"],"Unexpected Create build")
    tests=json.loads((run/"gametests.json").read_bytes())
    require(tests[TEST]["template"]==TEMPLATE,"Unexpected test template")
    with zipfile.ZipFile(jar) as z:
        raw=z.read("data/create/structure/"+TEMPLATE.split(":",1)[1]+".nbt")
        template=region.template(raw)
        recipe=json.loads(z.read("data/create/recipe/sequenced_assembly/precision_mechanism.json"))
    weights={stack["id"]:stack.get("chance",1) for stack in recipe["results"]}
    original=[b for b in template["blocks"] if template["palette"][b["state"]]["Name"]=="minecraft:chest"]
    require(len(original)==2,"Unexpected test container layout")
    paths=sorted((world/"region").glob("r.*.*.mca"))
    hits=[]
    for path in paths:
        _,rx,rz,_=path.name.split(".")
        with path.open("rb") as f:
            index=f.read(4096)
        for i in range(1024):
            if index[4*i:4*i+4]==bytes(4):
                continue
            chunk=region.chunk(world,int(rx)*32+i%32,int(rz)*32+i//32)
            hits.extend(b for b in chunk.get("block_entities",[]) if b.get("id")=="minecraft:structure_block"
                        and b.get("name")==TEMPLATE)
    require(len(hits)==1,"Expected precisely one saved assembly structure")
    origin=hits[0]
    require(origin["rotation"]==origin["mirror"]=="NONE" and origin["mode"]=="LOAD","Rotated or invalid layout")
    anchor=[origin[k] for k in "xyz"]
    chests=[]
    for block in original:
        pos=[anchor[i]+origin["pos"+axis]+block["pos"][i] for i,axis in enumerate("XYZ")]
        x,y,z=pos
        chunk=region.chunk(world,x//16,z//16)
        require(region.block_name(chunk,x,y,z)=="minecraft:chest","Missing saved chest")
        saved,=(b for b in chunk["block_entities"] if [b[k] for k in "xyz"]==pos and b["id"]=="minecraft:chest")
        chests.append(dict(position=pos,before=items(block["nbt"]),after=items(saved)))
    source,=(c for c in chests if c["before"])
    output,=(c for c in chests if not c["before"])
    files={path.name:sha(path) for path in paths if any(
        path.name=="r.%d.%d.mca"%(c["position"][0]//512,c["position"][2]//512) for c in chests)}
    return dict(template_sha256=hashlib.sha256(raw).hexdigest(),region_sha256=files,structure=anchor,
                source=source,output=output,weights=weights)


def verify(row,tests):
    """Preserve the original verdict even if every sheet yielded the primary item."""
    source,output,weights=row["source"],row["output"],row["weights"]
    require(source["before"]=={INPUT:16} and source["after"]=={} and output["before"]=={},
            "Input chest was not consumed")
    for chest,expected in ((source,[5,3,5]),(output,[11,3,1])):
        require(len(chest["position"])==len(row["structure"])==3 and
                [p-q for p,q in zip(chest["position"],row["structure"])]==expected,"Wrong chest position")
    regions={"r.%d.%d.mca"%(c["position"][0]//512,c["position"][2]//512) for c in (source,output)}
    require(set(row["region_sha256"])==regions,"Wrong region files")
    require(len(weights)==9 and weights[RESULT]==120 and sum(weights.values())==150,"Changed result pool")
    require(row["region_sha256"] and all(re.fullmatch(r"[a-f0-9]{64}",h) for h in
            [row["template_sha256"],*row["region_sha256"].values()]),"Missing assembly hashes")
    actual=output["after"]
    require(set(actual)<=set(weights) and all(type(n) is int and n>0 for n in actual.values())
            and sum(actual.values())==16,"Missing or unknown output")
    report,=tests[TEST]["reports"]
    if report["result"]=="PASS":
        require(0<actual.get(RESULT,0)<16,"Successful test requires a primary and a secondary output")
    else:
        require(report["result"]=="FAIL" and actual=={RESULT:16} and
                "No matching items" in report["reason"],"Unexpected upstream failure")


if __name__=="__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("run",type=Path)
    args=cli.parse_args()
    result=snapshot(args.run)
    verify(result,json.loads((args.run/"gametests.json").read_bytes()))
    data=(json.dumps(result,sort_keys=True,indent=2)+"\n").encode()
    file=args.run/"assembly-0.json"
    if file.exists():
        require(file.read_bytes()==data,"Saved test fixture has changed")
    else:
        with file.open("xb") as f:
            f.write(data)
    print("Saved assembly output",result["output"]["after"])
