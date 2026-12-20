"""Reject altered measurements in memory. No game files or Java runtime required."""
import argparse
import base64
from contextlib import redirect_stdout
from copy import deepcopy
import hashlib
from io import StringIO
import json
from pathlib import Path
from unittest.mock import patch
import zipfile

import create_output
import expedition_receipt as receipt
import gearwork_receipt as gearwork
import perfreport as perf
from receipt import read


def check_guide(folder,rejects):
    """Alter the bundled text in memory, recomputing file hashes so the content checks must catch it."""
    with zipfile.ZipFile(folder/(gearwork.STEM+".jar")) as archive:
        plan=json.loads(archive.read("setup/catalog.json"))
    gearwork.verify_guide(plan)

    def wrong_side(text):
        mods=json.loads(text)
        next(row for row in mods if not row["server"])["server"]=True
        return json.dumps(mods)

    for label,name,change in [
        ("wrong guide release","0-工坊手册.html",lambda s:s.replace("/version/","/unlisted/",1)),
        ("client mod on server","mods.lock.json",wrong_side),
        ("changed server defaults","server/server.properties",lambda s:s.replace("online-mode=true","online-mode=false")),
        ("EULA setting in script","3-Server.cmd",lambda s:s+"\necho eula=true\n"),
    ]:
        modified=deepcopy(plan)
        entry=next(row for row in modified["files"] if row["path"]==name)
        content=change(base64.b64decode(entry["data"]).decode("utf-8")).encode("utf-8")
        sha=hashlib.sha256(content).hexdigest()
        if entry["sha"]==sha:
            raise AssertionError("Fixture did not change "+name)
        entry.update(size=len(content),data=base64.b64encode(content).decode("ascii"),sha=sha)
        rejects(label,lambda:gearwork.verify_guide(modified))


def verify(installers=None,gearwork_installers=None):
    root=Path(__file__).resolve().parents[1]
    bad=[]
    def rejects(label,fn):
        try:
            with redirect_stdout(StringIO()):fn()
        except (ValueError,AssertionError) as exc:
            bad.append(label)
            print('Rejected',label,str(exc)[:112])
            return
        raise AssertionError('False positive '+label)

    docs=root/'docs'
    data=read(docs/'installation-2612.json')
    archive=read(docs/'installation-2612-alpha4.json')
    bench=read(docs/'benchmark-2612.json')
    receipt.verify(data)
    if installers:
        receipt.verify_installers(installers,data)
    perf.check_carpet(bench)
    perf.format_report(bench)
    for field in (['jar_sha256','exe_sha256','catalog_sha256','instance','files','bytes'] if installers else []):
        test=deepcopy(data)
        test[field]=data[field]+1 if field in ('files','bytes') else archive[field]
        rejects(field,lambda:receipt.verify_installers(installers,test))
    for label,mutate in [
        ('piston mismatch',lambda b:b['fabric612']['runs'][1]['scarpet']['piston_x'].pop()),
        ('lost log',lambda b:b['layerport']['runs'].pop()),
        ('other Fabric',lambda b:b['fabric612'].update(profile_sha256='0'*64)),
        ('other build',lambda b:b['layerport'].update(loader_sha256=archive['instance']['loader_sha256'])),
        ('missing original',lambda b:b['layerport']['mods'].popitem()),
        ('duplicate boot',lambda b:b['layerport']['runs'].__setitem__(2,b['layerport']['runs'][0])),
        ('server logged errors',lambda b:b['fabric612']['runs'][0]['errors'].append('test failure')),
    ]:
        copy=deepcopy(bench)
        mutate(copy)
        rejects(label,lambda:(perf.check_carpet(copy),perf.format_report(copy)))
    for label,filename,alter in [
        ('swapped loader','gearwork-33-gametests-alpha5',lambda r:r.update(loader_sha256=archive['instance']['loader_sha256'])),
        ('wrong chest','gearwork-33-gametests-alpha5',lambda r:r['observations']['assembly-0']['source']['position'].__setitem__(0,3)),
        ('manufactured pass','gearwork-33-assembly-alpha5-failure',lambda r:r['observations']['gametests'][create_output.TEST]['reports'][0].update(result='PASS')),
        ('rendering markers','expedition-2612-shader-alpha5',lambda r:r['observations']['rendering'].update(markers=[0,0])),
        ('wrong menu','gearwork-33-demo-alpha5',lambda r:r['observations']['machine']['transmitter'].update(channel=0)),
        ('false packet match','gearwork-33-packets-alpha5',lambda r:r['observations']['network-0'].update(test='different')),
        ('wrong version','expedition-26-towns-alpha5',lambda r:r.update(target='26.1.2')),
        ('missing backport','setup-expedition-2612-server-alpha5',lambda r:r['plan'].pop('backports')),
        ('missing pool warnings','setup-expedition-2612-server-alpha5',lambda r:r['logs']['boot-0.log'].pop('empty_template_pools')),
        ('vanishing keys','setup-expedition-2612-server-alpha5',lambda r:r['observations']['keys-1'].pop()),
        ('no repair','tavern-2612-keys-alpha5',lambda r:r['observations']['sunlight-0'].update(day=100)),
    ]:
        def altered(path):
            current=read(path)
            if path.stem==filename:alter(current)
            return current
        with patch.object(receipt,'read',side_effect=altered):
            rejects(label,lambda:receipt.verify(data))
    delivered=read(gearwork.OUT)
    gearwork.verify(delivered)
    if gearwork_installers:
        gearwork.verify_installers(gearwork_installers,delivered)
        check_guide(gearwork_installers,rejects)
    for label,alter in [
        ("gearwork wrong pack",lambda r:r["instance"].update(pack="gearwork-33")),
        ("gearwork wrong loader",lambda r:r["instance"].update(loader_sha256="1"*64)),
        ("gearwork changed catalog",lambda r:r.update(catalog_sha256="a"*64)),
        ("gearwork changed executable",lambda r:r.update(exe_sha256="2"*64)),
        ("gearwork changed installer JAR",lambda r:r.update(jar_sha256="3"*64)),
        ("gearwork failed copy",lambda r:r["copy"]["calls"][3].update(code=0)),
        ("gearwork unverified copy",lambda r:r["copy_verified"].pop()),
        ("gearwork missing runtime",lambda r:r["java_installer"].pop("17")),
        ("gearwork incorrect runtime",lambda r:r["java_installer"]["8"].update(release="21.0.1")),
        ("gearwork changed info",lambda r:r["java_installer"]["21"]["tests"][0].update(log_sha256="4"*64)),
        ("gearwork failed Java verification",lambda r:r["java_installer"]["25"]["tests"][1].update(exit=1)),
        ("gearwork wrong diagnostic",lambda r:r["copy"]["calls"][2].update(diagnostic="missing source")),
        ("gearwork absent launcher",lambda r:r["launcher"].update(result="")),
        ("gearwork inconsistent clean copy",lambda r:r["clean"]["exe"].update(manifest_sha256="0"*64)),
        ("gearwork missing negative test",lambda r:r["rejected"].pop()),
        ("gearwork missing offline test",lambda r:r.update(source="download")),
        ("gearwork unused source",lambda r:r["copy"].update(source_has_client_trial=False)),
        ("gearwork missing online JAR",lambda r:r["downloads"].pop("jar")),
        ("gearwork wrong download path",lambda r:r["downloads"]["exe"].update(source="offline")),
        ("gearwork same installer twice",lambda r:r["downloads"].update(jar=r["downloads"]["exe"])),
        ("gearwork changed online manifest",lambda r:r["downloads"]["jar"]["clean"].update(manifest_sha256="0"*64)),
        ("gearwork missing cross-check",lambda r:r["downloads"]["exe"]["verified"].pop()),
        ("gearwork online build mismatch",lambda r:r["downloads"]["jar"].update(catalog_sha256="0"*64)),
        ("gearwork guard missing",lambda r:r["guards"]["rejected"]["exe"].pop("same-directory")),
        ("gearwork guard wrong build",lambda r:r["guards"].update(jar_sha256="9"*64)),
        ("gearwork changed API input",lambda r:r["downloads"]["jar"]["build"]["inputs"].update(manifest_sha256="1"*64)),
        ("gearwork missing processor log",lambda r:r["downloads"]["exe"]["build"]["logs"].update(files=9)),
        ("gearwork changed processor output",lambda r:next(iter(r["downloads"]["jar"]["processor_logs"].values())).update(sorted_sha256="4"*64)),
        ("gearwork changed processor digest",lambda r:next(iter(r["downloads"]["exe"]["processor_logs"].values())).update(sha256="2"*64)),
        ("gearwork missing install log",lambda r:r["downloads"]["jar"].pop("install_log_sha256")),
        ("gearwork extra build output",lambda r:r["downloads"]["exe"]["build"]["full"].update(files=9999)),
    ]:
        copy=deepcopy(delivered)
        alter(copy)
        rejects(label,lambda:gearwork.verify(copy))
    expected=49+(6 if installers else 0)+(4 if gearwork_installers else 0)
    if len(set(bad))!=expected:
        raise AssertionError("Incomplete negative controls")
    print("Rejected",len(bad),"alterations")


if __name__=="__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--installers",type=Path,help="Also check six changes against the Expedition 26.1.2 JAR and EXE")
    cli.add_argument("--gearwork-installers",type=Path,help="Check both Gearwork 39 installers and four bundled text changes")
    args=cli.parse_args()
    verify(args.installers,args.gearwork_installers)
