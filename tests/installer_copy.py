"""Verify the installer can make a new offline copy using only catalog files from a previous test instance."""
import argparse
from pathlib import Path
import json
import subprocess

from installed import info
from setup_formats import decode
import server


def check(setup,source,lab,*,timeout=1400):
    if timeout<=0:
        raise ValueError("The per-command timeout must be positive")
    if lab.exists() or not (source/"Gearwork.json").is_file() or source==lab or source in lab.parents:
        raise ValueError("Supply the previous QA instance and a separate, new test directory")
    lab.mkdir(parents=True,exist_ok=False)
    root=lab/"复用测试 Copy"
    calls=[]
    def invoke(*args,diagnostic=None):
        proc=subprocess.run([setup,*args],stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=timeout)
        expected=1 if diagnostic else 0
        if proc.returncode!=expected or (diagnostic and diagnostic not in decode(proc.stdout)):
            raise RuntimeError(f"Unexpected result {proc.returncode} {decode(proc.stdout)[-280:]}")
        call=dict(action=args[0],code=proc.returncode)
        if diagnostic:
            call["diagnostic"]=diagnostic
        calls.append(call)
        return proc.stdout
    invoke("--install",root,"--source",source,"--offline")
    invoke("--verify",root)
    invoke("--install",root,"--source",source,"--offline",diagnostic="已有安装完成的实例")
    version,jar=info(root)
    if any((root/src).exists() for src in ("server/world","server/eula.txt","server/logs","server/trial.json",
               "hmcl.json","hmclversion.cfg","accounts.json",".minecraft/launcher_accounts.json")):
        raise AssertionError("Non-package data copied")
    if any((version/f).exists() for f in ("saves","logs","trial.json","verify.log","config")):
        raise AssertionError("Runtime client data copied")
    # Change only this fixture. A complete instance must not be overwritten,
    # even if it now has an unrecognized file or incorrect binary.
    extra=root/"server/mods/extra-for-test.jar"
    with extra.open("xb") as f:
        f.write(b"not a mod")
    invoke("--verify",root,diagnostic="清单外的模组")
    if extra.read_bytes()!=b"not a mod" or extra.resolve().parent!=(root/"server/mods").resolve():
        raise AssertionError("Unexpected change to test input")
    extra.unlink()
    entry=version/"demo.args"
    original=entry.read_bytes()
    try:
        entry.write_bytes(original+b"\r\n")
        invoke("--verify",root,diagnostic="demo.args")
    finally:
        entry.write_bytes(original)
    invoke("--verify",root)
    manifest=json.loads((root/"Gearwork.json").read_bytes())
    summary=dict(setup=server.sha(setup),loader=server.sha(jar),pack=manifest["pack"],
                 source_has_test_world=(source/"server/world/level.dat").exists(),
                 source_has_eula=(source/"server/eula.txt").exists(),
                 source_has_client_trial=any((source/".minecraft/versions").glob("*/trial.json")),
                 client=manifest["client"],server=manifest["server"],calls=calls)
    (lab/"copy.json").write_text(json.dumps(summary,indent=2),encoding="ascii")
    print("Installer reuse and negative checks passed",summary,flush=True)


if __name__=="__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--setup",type=Path,required=True)
    cli.add_argument("--source",type=Path,required=True)
    cli.add_argument("--lab",type=Path,required=True)
    cli.add_argument("--timeout",type=int,default=1400,help="Maximum seconds per installer operation on the test drive")
    args=cli.parse_args()
    check(args.setup.resolve(),args.source.resolve(),args.lab.resolve(),timeout=args.timeout)
