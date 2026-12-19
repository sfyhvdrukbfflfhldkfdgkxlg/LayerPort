"""Verify the installer can make a new offline copy using only catalog files from a previous test instance."""
import argparse
from pathlib import Path
import json
import subprocess

from installed import info
import server


def check(setup,source,lab):
    if lab.exists() or not (source/"Gearwork.json").is_file() or source==lab or source in lab.parents:
        raise ValueError("Supply the previous QA instance and a separate, new test directory")
    lab.mkdir(parents=True,exist_ok=False)
    root=lab/"复用测试 Copy"
    calls=[]
    def invoke(*args,expected=0):
        proc=subprocess.run([setup,*args],stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=1400)
        if proc.returncode!=expected:
            raise RuntimeError(f"Unexpected result {proc.returncode} {proc.stdout[-280:]}")
        calls.append(dict(action=args[0],code=proc.returncode))
        return proc.stdout
    invoke("--install",root,"--source",source,"--offline")
    invoke("--verify",root)
    invoke("--install",root,"--source",source,"--offline",expected=1)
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
    invoke("--verify",root,expected=1)
    if extra.read_bytes()!=b"not a mod" or extra.resolve().parent!=(root/"server/mods").resolve():
        raise AssertionError("Unexpected change to test input")
    extra.unlink()
    entry=version/"demo.args"
    original=entry.read_bytes()
    try:
        entry.write_bytes(original+b"\r\n")
        invoke("--verify",root,expected=1)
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
    args=cli.parse_args()
    check(args.setup.resolve(),args.source.resolve(),args.lab.resolve())
