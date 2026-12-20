"""Count top-level resources in hash-verified original mods. This is not a compatibility test."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import zipfile

HERE=Path(__file__).resolve().parent
CASES=json.loads((HERE/"cases.json").read_bytes())
MODS=json.loads((HERE/"mods.lock.json").read_bytes())
COUNTERS=[
    re.compile(r".+\.class"),
    re.compile(r".+\.jar"),
    re.compile(r"(?:assets|data)/[^/]+/structures?/.+\.nbt"),
    re.compile(r"data/[^/]+/worldgen/.+\.json"),
    re.compile(r"data/[^/]+/worldgen/biome/.+\.json"),
    re.compile(r"data/[^/]+/worldgen/template_pool/.+\.json"),
]


def count(archive, release):
    with archive.open("rb") as source:
        if archive.stat().st_size!=release["size"] or hashlib.file_digest(source,"sha256").hexdigest()!=release["sha256"]:
            raise ValueError("Original file differs from the lock: "+archive.name)
        source.seek(0)
        with zipfile.ZipFile(source) as mod:
            names={entry.filename for entry in mod.infolist() if not entry.is_dir()}
    return [sum(1 for path in names if pattern.fullmatch(path)) for pattern in COUNTERS]


def table(case, folder):
    rows=["| 原包与发行页 | 字节码类 | 内含 JAR | 结构 NBT | 世界生成 JSON | 其中群系 | 其中拼接池 |",
          "| --- | ---: | ---: | ---: | ---: | ---: | ---: |"]
    for key in CASES[case]["mods"]:
        mod=MODS[key]
        counts=count(folder/mod["filename"],mod)
        link=f"https://modrinth.com/mod/{mod['slug']}/version/{mod['release']}"
        label=mod["name"].replace("|",r"\|")
        rows.append(f"| [{label}]({link}) | "+" | ".join(map(str,counts))+" |")
    return "\n".join(rows)


if __name__=="__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--case",choices=CASES,default="expedition-2612-cross-client")
    cli.add_argument("--mods",type=Path,required=True,help="Originals cache or an installed mods directory")
    cli.add_argument("--check",type=Path,help="Check the table against a Markdown document")
    args=cli.parse_args()
    output=table(args.case,args.mods)
    if args.check:
        if output not in args.check.read_text(encoding="utf-8"):
            raise ValueError("Archived package table differs from the measured archives")
        print("Verified",args.case,len(CASES[args.case]["mods"]),"locked archives")
    else:
        print(output)
