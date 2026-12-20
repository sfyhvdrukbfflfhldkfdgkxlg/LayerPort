"""Reject altered measurements in memory. No game files or Java runtime required."""
import argparse
from contextlib import redirect_stdout
from copy import deepcopy
from io import StringIO
from pathlib import Path
from unittest.mock import patch

import create_output
import expedition_receipt as receipt
import perfreport as perf
from receipt import read


def verify(installers=None):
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
    expected=24 if installers else 18
    if len(set(bad))!=expected:
        raise AssertionError("Incomplete negative controls")
    print("Rejected",len(bad),"alterations")


if __name__=="__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--installers",type=Path,help="Also check six changes against the published JAR and EXE")
    verify(cli.parse_args().installers)
