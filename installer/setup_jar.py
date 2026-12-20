"""Build a deterministic native Java installer using exactly the same locked plan as the EXE."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import subprocess
import tempfile
import zipfile
import zlib

HERE=Path(__file__).resolve().parent


def sha(data):
    return hashlib.sha256(data).hexdigest()


def read_exe(path):
    # The build machine can also import the project-owned catalog from a
    # previously shipped signed-off build. Never execute the Windows program.
    binary=path.read_bytes()
    sig=path.with_suffix(".exe.sha256").read_text(encoding="ascii").strip()
    if sig!=sha(binary)+"  "+path.name: raise ValueError("Check EXE digest")
    return embedded_catalog(binary)


def embedded_catalog(binary):
    """Read the single compressed catalog from an already authenticated project EXE."""
    cursor=0
    catalogs=[]
    while True:
        cursor=binary.find(b"\x1f\x8b\x08\x00\x00\x00\x00\x00",cursor)
        if cursor<0:break
        reader=zlib.decompressobj(31)
        try:
            raw=reader.decompress(binary[cursor:],16*1024*1024+1)
            if reader.eof and len(raw)<=16*1024*1024 and raw.startswith(b'{"id":"') and "files" in json.loads(raw):
                catalogs.append(raw)
        except (zlib.error,ValueError):
            pass
        cursor+=1
    if len(catalogs)!=1: raise ValueError("Expected one embedded LayerPort plan")
    return catalogs[0]


def build(payload,loader,out):
    info=json.loads(payload)
    fingerprint=sha(payload)
    binary=loader.read_bytes()
    matches=[r for r in info["files"] if r["kind"]=="embedded"]
    if {r["path"] for r in matches}!={info["loader"],"server/"+loader.name}:
        raise ValueError("Wrong loader file")
    for row in matches:
        if row["sha"]!=sha(binary) or row["size"]!=len(binary):
            raise ValueError("Loader differs from locked plan")
    # Keep the loader byte-for-byte, including its own dependency notices.
    files={"setup/loader.jar":binary,"setup/catalog.json":payload,
           "META-INF/MANIFEST.MF":("Manifest-Version: 1.0\r\nMain-Class: io.layerport.setup.Setup\r\n"+
            "Implementation-Version: "+info["version"]+"\r\n\r\n").encode("ascii")}
    with zipfile.ZipFile(io.BytesIO(binary)) as z:
        gson,=[name for name in z.namelist() if name.startswith('lib/gson-') and name.endswith('.jar')]
        library=z.read(gson)
        if not any(row.split()==[sha(library),Path(gson).name] for row in z.read("lib/index").decode().splitlines()):
            raise ValueError("Loader library mismatch")
        for k in ("LICENSE","THIRD-PARTY-NOTICES.md","licenses/Apache-2.0.txt"):
            files[k]=z.read(k) if k in z.namelist() else (HERE.parent/k).read_bytes()
    with zipfile.ZipFile(io.BytesIO(library)) as z:
        for name in z.namelist():
            if name.startswith("com/google/gson/") and name.endswith(".class"):files[name]=z.read(name)
    if "com/google/gson/Gson.class" not in files: raise ValueError("Missing Gson")
    with tempfile.TemporaryDirectory() as work:
        root=Path(work)
        (root/"gson.jar").write_bytes(library)
        src=root/"PlanIdentity.java"
        src.write_text("package io.layerport.setup;\nfinal class PlanIdentity {\n"
                       '    static final String SHA256="'+fingerprint+'";\n}\n',encoding="ascii")
        subprocess.run(["javac","--release","8","-proc:none","-Xlint:-options","-encoding","UTF-8","-g:source,lines","-cp","gson.jar",
                        "-d",".",str(src),*map(str,sorted((HERE/"java").glob("*.java")))],cwd=root,check=True)
        for f in (root/"io").rglob("*.class"):files[f.relative_to(root).as_posix()]=f.read_bytes()
    if out.suffix.lower()!=".jar" or out.resolve()==loader.resolve():
        raise ValueError("Choose a separate output JAR")
    out.parent.mkdir(parents=True,exist_ok=True)
    with zipfile.ZipFile(out,"w") as archive:
        for name,body in sorted(files.items(),key=lambda kv:(kv[0]!="META-INF/MANIFEST.MF",kv[0])):
            entry=zipfile.ZipInfo(name)
            entry.create_system=3
            entry.external_attr=0o100644<<16
            archive.writestr(entry,body,compress_type=zipfile.ZIP_STORED if name.endswith(".jar") else zipfile.ZIP_DEFLATED,
                             compresslevel=9)
    digest=sha(out.read_bytes())
    out.with_suffix(".jar.sha256").write_bytes((digest+"  "+out.name+"\n").encode("ascii"))
    print(info["pack"],fingerprint,digest,out.name,flush=True)


if __name__=="__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--setup",type=Path,required=True,help="Existing project EXE with adjacent .sha256")
    cli.add_argument("--loader",type=Path,required=True)
    cli.add_argument("--out",type=Path)
    args=cli.parse_args()
    build(read_exe(args.setup),args.loader,args.out or args.setup.with_suffix(".jar"))
