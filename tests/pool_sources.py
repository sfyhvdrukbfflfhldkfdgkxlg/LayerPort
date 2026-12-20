"""Trace template-pool warnings back to jigsaw blocks in the locked, unmodified server mods."""
import argparse
from collections import Counter
import gzip
import io
import json
from pathlib import Path
import re
import zipfile

from pack_inventory import MODS, CASES, count
from receipt import require
import region


ROOT=Path(__file__).resolve().parents[1]
DEFAULT=ROOT/"docs/observations/setup-expedition-2612-server-alpha5.json"
TEMPLATE=re.compile(r"data/([^/]+)/structures?/(.+)\.nbt")
POOL=re.compile(r"data/([^/]+)/worldgen/template_pool/(.+)\.json")


def locate(raw,targets):
    """Only parse templates containing the literal pool ID. Confirm palette and block entity."""
    with gzip.GzipFile(fileobj=io.BytesIO(raw)) as stream:
        raw=stream.read((16<<20)+1)
    require(len(raw)<=16<<20,"Overlarge NBT template")
    if not any(key.encode() in raw for key in targets):
        return
    template=region.read_nbt(raw)
    palettes=template.get("palettes") or [template["palette"]]
    for row in template["blocks"]:
        tag=row.get("nbt",{})
        pool=tag.get("pool")
        if pool not in targets:
            continue
        require(all(0<=row["state"]<len(palette) and
                    palette[row["state"]]["Name"]=="minecraft:jigsaw" for palette in palettes),
                "Pool reference does not belong to a jigsaw block")
        pos=row["pos"]
        require(len(pos)==3 and all(0<=v<s for v,s in zip(pos,template["size"])),
                "Jigsaw block is outside template")
        yield pool,pos,tag.get("target","")


def trace(mods,record):
    case=CASES["expedition-2612-cross"]
    expected={MODS[k]["filename"]:MODS[k]["sha256"] for k in case["mods"]}
    require(record["target"]=="26.1.2" and record["status"]=="passed" and
            {f["name"]:f["sha256"] for f in record["inputs"] if f["role"]=="original"}==expected,
            "Expected the installed 26.1.2 server inputs")
    warnings=Counter()
    for log in record["logs"].values():
        warnings.update(log.get("empty_template_pools",{}))
    require(warnings,"No pool warnings recorded")
    definitions=set()
    blocks={pool:[] for pool in warnings}
    for key in case["mods"]:
        release=MODS[key]
        archive=mods/release["filename"]
        count(archive,release)
        with zipfile.ZipFile(archive) as z:
            for item in z.infolist():
                pool=POOL.fullmatch(item.filename)
                if pool:
                    definitions.add(":".join(pool.groups()))
                match=TEMPLATE.fullmatch(item.filename)
                if not match:
                    continue
                targets={p for p in warnings if p.startswith(match[1]+":")}
                if not targets:
                    continue
                require(item.file_size<=16<<20,"Overlarge compressed template")
                for name,pos,target in locate(z.read(item),targets):
                    blocks[name].append((key,match[2],pos,target))
    rows=["| 拼接池 | 运行警告 | 原包模板 | 模板内坐标 X Y Z | 目标 |",
          "| --- | ---: | --- | --- | --- |"]
    for pool in sorted(warnings):
        require(pool not in definitions,"Found a pool file. Inspect its contents: "+pool)
        require(blocks[pool],"No matching jigsaw blocks for "+pool)
        for idx,(key,name,pos,target) in enumerate(sorted(blocks[pool])):
            coords=" ".join(map(str,pos))
            label=f"`{pool}`" if not idx else "同上"
            num=str(warnings[pool]) if not idx else "同上"
            rows.append(f"| {label} | {num} | `{key}` · `{name}` | `{coords}` | `{target}` |")
    return "\n".join(rows)


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mods",type=Path,required=True)
    parser.add_argument("--check",action="store_true")
    args=parser.parse_args()
    output=trace(args.mods,json.loads(DEFAULT.read_bytes()))
    if args.check:
        require(output in (ROOT/"docs/Research.md").read_text(encoding="utf-8"),
                "Regenerate the jigsaw source table")
    print(output)
