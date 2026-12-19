"""Verify independent Windows installers against a fresh disposable copy, without starting the game."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import zipfile


def run(cmd, *args, expected_error=None):
    raw=subprocess.run([*cmd,*args],stdout=subprocess.PIPE,stderr=subprocess.STDOUT,stdin=subprocess.DEVNULL)
    try:
        log=raw.stdout.decode("utf-8").strip()
    except UnicodeDecodeError:
        log=raw.stdout.decode("gb18030","replace").strip()
    if expected_error is None:
        if raw.returncode:
            raise RuntimeError(log[-580:])
    elif not raw.returncode or expected_error not in log:
        raise AssertionError((expected_error,raw.returncode,log[-580:]))
    return log


def check(args):
    with zipfile.ZipFile(args.jar) as archive:
        if any(s.lower().endswith(".exe") for s in archive.namelist()):
            raise ValueError("Unexpected embedded EXE")
        payload=archive.read("setup/catalog.json")
        catalog=json.loads(payload)
        loader=hashlib.sha256(archive.read("setup/loader.jar")).hexdigest()
    jar=[args.java,"-Dfile.encoding=UTF-8","-Dstdout.encoding=UTF-8","-Dstderr.encoding=UTF-8",
         "-jar",args.jar.resolve()]
    exe=[args.exe.resolve()]
    desc=run(jar,"--info")
    if run(exe,"--info")!=desc or hashlib.sha256(payload).hexdigest() not in desc:
        raise AssertionError("Catalog mismatch")
    print(desc,flush=True)
    if args.info_only:
        return
    if not args.lab:
        raise ValueError("Supply a new --lab, or use --info-only")
    lab=args.lab.resolve()
    lab.mkdir(parents=True,exist_ok=False)
    root=lab/"测试 Install"
    source=["--source",args.source.resolve(),"--offline"] if args.source else []
    run(jar,"--install",root,*source)
    meta=json.loads((root/"Gearwork.json").read_bytes())
    version=root/".minecraft/versions"/meta["id"]
    if meta["loader_sha256"]!=loader or meta["id"]!=catalog["id"]:
        raise AssertionError("Unexpected installed loader")
    if any(p.exists() for p in (root/"server/eula.txt",root/"server/world",root/"hmcl.json",
                                root/"accounts.json",version/"saves")):
        raise AssertionError("Unexpected user files")
    for cmd in (jar,exe):
        run(cmd,"--verify",root)
    run(jar,"--install",root,*source,expected_error="已有完整实例")
    extra=root/"server/mods/extra-test-only.jar"
    with extra.open("xb") as out:
        out.write(b"unexpected archive")
    try:
        run(jar,"--verify",root,expected_error="清单之外的模组")
    finally:
        extra.rename(lab/"extra-test-only.txt")
    demo=version/"demo.args"
    original=demo.read_bytes()
    try:
        demo.write_bytes(original+b"changed")
        run(jar,"--verify",root,expected_error="demo.args")
    finally:
        demo.write_bytes(original)
    run(jar,"--verify",root)
    print("Both formats verified. Altered args, extra mod and overwrite rejected.",flush=True)


if __name__=="__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--jar",type=Path,required=True)
    cli.add_argument("--exe",type=Path,required=True)
    cli.add_argument("--java",default="java")
    cli.add_argument("--info-only",action="store_true")
    cli.add_argument("--lab",type=Path)
    cli.add_argument("--source",type=Path)
    check(cli.parse_args())
