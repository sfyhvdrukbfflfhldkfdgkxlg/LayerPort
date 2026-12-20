#!/usr/bin/env python3
"""Package a clean, committed checkout and its complete tested executable for local delivery."""
import argparse
import hashlib
import io
import json
from pathlib import Path, PurePosixPath
import subprocess
import sys
import zipfile

ROOT=Path(__file__).parent.resolve()
sys.path.insert(0,str(ROOT/"tests"))
import evidence
import gearwork_receipt


def digest(b):
    return hashlib.sha256(b).hexdigest()


def git(*args):
    return subprocess.check_output(["git",*args],cwd=ROOT)


def validate_artifact(artifact):
    with zipfile.ZipFile(io.BytesIO(artifact)) as outer:
        if outer.testzip() is not None:
            raise ValueError("Invalid JAR")
        for path in outer.namelist():
            if not (path.startswith(("io/layerport/boot/","licenses/","lib/")) or
                    path in ("LICENSE","THIRD-PARTY-NOTICES.md","libraries.lock.json","META-INF/MANIFEST.MF")):
                raise ValueError("Unexpected archive content "+path)
        if json.loads(outer.read("libraries.lock.json"))!=json.loads((ROOT/"libraries.lock.json").read_bytes()):
            raise ValueError("Different dependency lock")
        for line in outer.read("lib/index").decode("ascii").splitlines():
            sha,name=line.split(" ",1)
            if digest(outer.read("lib/"+name))!=sha:
                raise ValueError("Bad inner jar "+name)
        with zipfile.ZipFile(io.BytesIO(outer.read("lib/layerport-core.jar"))) as core:
            if not {"layerport-api121.jar","layerport-api26.jar","layerport-api2612.jar"}<=set(core.namelist()):
                raise ValueError("Use the full --neo-api, --game26 and --game2612 build")
            for path in core.namelist():
                if path.endswith(".class") and not path.startswith("io/layerport/"):
                    raise ValueError(path)
            for spec in (ROOT/"src/main/resources").glob("*.json"):
                if json.loads(spec.read_bytes())!=json.loads(core.read(spec.name)):
                    raise ValueError("Outdated build "+spec.name)
            with zipfile.ZipFile(io.BytesIO(core.read("layerport-api121.jar"))) as adapter:
                if not all(name.startswith("org/layerport/v121/") and name.endswith(".class")
                           for name in adapter.namelist()):
                    raise ValueError("Unexpected third-party adapter content")
            for archive in ("layerport-api26.jar","layerport-api2612.jar"):
                with zipfile.ZipFile(io.BytesIO(core.read(archive))) as adapter:
                    if not all(name.startswith(("org/layerport/v121/","org/layerport/v26/")) and name.endswith(".class")
                               for name in adapter.namelist()):
                        raise ValueError("Unexpected content in "+archive)
                    if "org/layerport/v26/LegacyFeatures.class" not in adapter.namelist():
                        raise ValueError("Missing terrain implementation from "+archive)
            version=core.read("layerport.version").decode("ascii")
            if version!=evidence.server.VERSION:
                raise ValueError("Binary does not match the project VERSION")
            return version


def package(binary,out,installers=None):
    if git("status","--porcelain"):
        raise ValueError("A clean working tree is required for a release snapshot")
    commit=git("rev-parse","HEAD").decode("ascii").strip()
    evidence.verify(ROOT/"docs")
    subprocess.run([sys.executable,"tests/machine_checks.py"],cwd=ROOT,check=True)
    subprocess.run([sys.executable,"tests/receipt.py"],cwd=ROOT,check=True)
    subprocess.run([sys.executable,"tests/expedition_receipt.py"],cwd=ROOT,check=True)
    subprocess.run([sys.executable,"tests/dashboard.py","--check"],cwd=ROOT,check=True)
    subprocess.run([sys.executable,"tests/perfreport.py","--check"],cwd=ROOT,check=True)
    subprocess.run([sys.executable,"tests/chunk_checks.py"],cwd=ROOT,check=True)
    subprocess.run([sys.executable,"tests/receipt_checks.py","--gearwork-installers",installers or binary.parent],
                   cwd=ROOT,check=True)
    artifact=binary.read_bytes()
    version=validate_artifact(artifact)
    measured=json.loads(gearwork_receipt.OUT.read_bytes())
    if digest(artifact)!=measured["instance"]["loader_sha256"]:
        raise ValueError("Selected JAR is not the measured installer build")
    base="LayerPort-"+version
    if binary.name!="layerport-"+version+".jar":
        raise ValueError("Wrong executable filename")
    checksum=f"{digest(artifact)}  {binary.name}\n".encode("ascii")
    if binary.with_suffix(".jar.sha256").read_bytes()!=checksum:
        raise ValueError("Executable digest mismatch")
    entries={}
    with zipfile.ZipFile(io.BytesIO(git("archive","--format=zip","HEAD"))) as source:
        for name in source.namelist():
            if name.endswith("/"):
                continue
            path=PurePosixPath(name)
            if (path.is_absolute() or ".." in path.parts or path.suffix.lower() in
                {".jar",".zip",".class",".dll",".so",".mca",".dat",".nbt",".log",".hprof",".exe",".lzma"}
                or path.name in ("eula.txt","server.properties")):
                raise ValueError("Refusing to include "+name)
            entries[name]=source.read(name)
    entries["dist/"+binary.name]=artifact
    entries["dist/"+binary.name+".sha256"]=checksum
    entries["REVISION.txt"]=(commit+"\n").encode("ascii")
    entries["SHA256SUMS"]=("".join(f"{digest(blob)}  {name}\n" for name,blob in sorted(entries.items()))).encode("utf-8")
    buffer=io.BytesIO()
    with zipfile.ZipFile(buffer,"w") as archive:
        for path,body in sorted(entries.items()):
            info=zipfile.ZipInfo(base+"/"+path,(2026,1,1,0,0,0))
            info.create_system=3
            info.external_attr=0o100644<<16
            archive.writestr(info,body,zipfile.ZIP_STORED if path.endswith(".jar") else zipfile.ZIP_DEFLATED)
    data=buffer.getvalue()
    with zipfile.ZipFile(io.BytesIO(data)) as check:
        if check.testzip() is not None or any(check.read(base+"/"+p)!=b for p,b in entries.items()):
            raise ValueError("ZIP verification failed")
    out.mkdir(exist_ok=True,parents=True)
    files={binary.name:artifact,binary.name+".sha256":checksum,base+".zip":data,
           base+".zip.sha256":f"{digest(data)}  {base}.zip\n".encode("ascii")}
    for name,value in files.items():
        dest=out/name
        if dest.is_symlink() or dest.exists() and dest.read_bytes()!=value:
            raise FileExistsError("Choose a fresh destination, different file at "+str(dest))
    for name,value in files.items():
        dest=out/name
        if not dest.exists():
            with dest.open("xb") as stream:
                stream.write(value)
        if dest.read_bytes()!=value:
            raise IOError(dest)
        print(digest(value),name,len(value))
    print("Source revision",commit)


if __name__=="__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--out",required=True,type=Path)
    cli.add_argument("--artifact",type=Path,default=evidence.server.LOADER)
    cli.add_argument("--installers",type=Path,help="Directory with both measured Gearwork installers (defaults to the JAR directory)")
    args=cli.parse_args()
    package(args.artifact.resolve(),args.out.resolve(),args.installers)
