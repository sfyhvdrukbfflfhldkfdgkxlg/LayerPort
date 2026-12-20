"""Exercise recovery paths without launching a game. Use --lab to audit a real test run."""
import argparse
import copy
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import chunk_batches as cb


class Recovery(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.base=Path(self.temp.name)
        self.lab=self.base/"runs"
        self.jar=self.base/"fixture.jar"
        self.jar.write_bytes(b"fixture")
        self.args=(self.lab,self.base,self.jar,self.base,True,[25,5])
        self.inputs=patch.dict(cb.CASES,{cb.CASE:{"mods":[]}})
        self.runtime=patch.object(cb,"runtime_identity",return_value={"java":"fixture"})
        for stub in (self.inputs,self.runtime,patch.object(cb,"print",create=True)):
            stub.start()
            self.addCleanup(stub.stop)

    def read(self):
        return json.loads((self.lab/"results.json").read_bytes())

    @staticmethod
    def fake(folder,*args):
        folder.mkdir()
        if folder.name=="trial-1":
            (folder/"interrupted").write_bytes(b"preserve")
            raise TimeoutError("interrupted")
        return {"world":{"full_chunks":25,"tavern":{"blocks":{"matched":1}}},
                "elapsed_s":1,"load_behind_ms":[]}

    def interrupt(self):
        with patch.object(cb,"observe",side_effect=self.fake),patch.object(cb,"audit_trial"):
            with self.assertRaises(TimeoutError):
                cb.compare(*self.args)
        self.assertEqual(len(self.read()["runs"]),1)

    def test_retry(self):
        self.interrupt()
        old=self.read()["runs"][0]
        with patch.object(cb,"observe",side_effect=self.fake) as start,patch.object(cb,"audit_trial") as audit:
            cb.compare(*self.args,resume=True)
            self.assertEqual(start.call_count,1)
            self.assertEqual(audit.call_count,2)
        self.assertEqual(self.read()["runs"][0],old)
        self.assertEqual(self.read()["runs"][1]["directory"],"trial-1-retry-1")
        self.assertEqual((self.lab/"trial-1/interrupted").read_bytes(),b"preserve")

    def test_mismatched_inputs(self):
        self.interrupt()
        with patch.object(cb,"observe") as start:
            with self.assertRaises(ValueError):
                cb.compare(*self.args[:-1],[5,25],resume=True)
            with patch.object(cb,"runtime_identity",return_value={"java":"changed"}):
                with self.assertRaises(ValueError):
                    cb.compare(*self.args,resume=True)
            self.jar.write_bytes(b"changed")
            with self.assertRaises(ValueError):
                cb.compare(*self.args,resume=True)
            start.assert_not_called()

    def test_no_consent(self):
        with self.assertRaises(ValueError):
            cb.compare(*self.args[:4],False,self.args[-1])
        self.assertFalse(self.lab.exists())

    def test_completed_resume_does_not_restart(self):
        self.interrupt()
        with patch.object(cb,"observe",side_effect=self.fake),patch.object(cb,"audit_trial"):
            cb.compare(*self.args,resume=True)
        before=(self.lab/"results.json").read_bytes()
        with patch.object(cb,"observe") as start,patch.object(cb,"audit_trial") as audit:
            cb.compare(*self.args,resume=True)
            start.assert_not_called()
            self.assertEqual(audit.call_count,2)
        self.assertEqual((self.lab/"results.json").read_bytes(),before)

    def test_invalid_measurement(self):
        original={"status":{"version":{"name":cb.TARGET,"protocol":775},"players":0,"ping_ms":1.0},
                  "exit":0,"batches":[{"chunks":25,"ticks":32,"elapsed_s":3.1}],
                  "ready_s":40.0,"elapsed_s":3.101,"behind_ms":[3018],"load_behind_ms":[3018]}
        cb.validate_measurement(original,25)
        for key,value in [("exit",False),("ready_s",float("nan")),("elapsed_s",5.5),
                          ("load_behind_ms",[9999]),("behind_ms",[True])]:
            with self.subTest(key=key),self.assertRaises(ValueError):
                cb.validate_measurement(dict(original,**{key:value}),25)
        for key,value in [("players",1),("ping_ms",float("inf")),("version",{})]:
            status=dict(original["status"],**{key:value})
            with self.subTest(key=key),self.assertRaises(ValueError):
                cb.validate_measurement(dict(original,status=status),25)

    def test_prior_audit_failure(self):
        self.interrupt()
        data=self.read()
        with patch.object(cb,"observe") as start,patch.object(cb,"audit_trial",side_effect=ValueError):
            with self.assertRaises(ValueError):
                cb.compare(*self.args,resume=True)
            start.assert_not_called()
        self.assertEqual(self.read(),data)
        data["runs"][0]["directory"]="../trial-0"
        with self.assertRaisesRegex(ValueError,"Unsafe trial folder"):
            cb.audit(self.lab,data,self.args[-1])


def real(lab):
    data=json.loads((lab/"results.json").read_bytes())
    order=[25,5,5,25]
    cb.audit(lab,data,order)
    cb.require(len(data["runs"])==len(order),"Four trials required")
    first=data["runs"][0]
    folder=lab/first.get("directory","trial-0")
    for field,change in (
            ("log hash",lambda r:r.update(log_sha256="0"*64)),
            ("save hash",lambda r:r.update(world_sha256="0"*64)),
            ("ticks",lambda r:r["batches"][0].update(ticks=r["batches"][0]["ticks"]+1)),
            ("lag",lambda r:(r["behind_ms"].append(123),r["load_behind_ms"].append(123))),
            ("layout",lambda r:r["world"]["tavern"].update(pieces=0))):
        changed=copy.deepcopy(first)
        change(changed)
        try:
            cb.audit_trial(folder,changed,25,data["inputs"])
        except ValueError as error:
            print("Rejected",field,str(error))
        else:
            raise AssertionError("Accepted changed "+field)


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--lab",type=Path)
    args=parser.parse_args()
    result=unittest.TextTestRunner().run(unittest.defaultTestLoader.loadTestsFromTestCase(Recovery))
    if not result.wasSuccessful():
        raise SystemExit(1)
    if args.lab:
        real(args.lab)
