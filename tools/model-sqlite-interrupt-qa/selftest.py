"""Host boundary checks only. The Android kill must still be observed on the emulator."""
import importlib.util
from copy import deepcopy
s=importlib.util.spec_from_file_location("obs","tools/model-readback-observer-qa/candidate_pull.py")
o=importlib.util.module_from_spec(s);s.loader.exec_module(o)
prefix="no_backup/studio-model-job-11111111-0000-0000-0000-000000000000/"
p=prefix+"qa-candidate.bin";f=prefix+"qa-explicit-retry.bin";d=prefix+"chunks.sqlite"
for name,exp in [(p,o.PART),(f,o.FULL),(d,(33878016,o.FULL[1]))]:o.validate_target(name,exp)
for name,exp in [(p,(10,o.PART[1])),(f,o.PART),(d,(40*(1<<20)+1,o.FULL[1])),
                 (prefix+"../chunks.sqlite",o.PART),("files/qa-candidate.bin",o.PART)]:
    try:o.validate_target(name,exp)
    except ValueError:pass
    else:raise AssertionError((name,exp))
def val(out):return dict(rc=0,out=out,err="")
p0=dict(adb=val("device"),stat=val(str(o.PART[0])+":16392:9:102"),sha=val(o.PART[1]+"  "+p))
normal=dict(relative=p,before=p0,after=deepcopy(p0),copy=val(""),count=o.PART[0],sha=o.PART[1])
assert not o.classify(normal,o.PART)
y=deepcopy(normal);y["copy"]["err"]="unexpected";assert "binary ADB command returned diagnostic stderr" in o.classify(y,o.PART)
y=deepcopy(normal);y["after"]["stat"]["err"]="unexpected";assert "after stat returned diagnostic stderr" in o.classify(y,o.PART)
print("11/11 additional host path/extent/transport-status contracts; Android verdict independent")
