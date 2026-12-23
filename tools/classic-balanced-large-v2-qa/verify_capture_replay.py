"""Host-only synthetic CTA1 wire/replay verification; never imply native inference."""
import subprocess, sys, tempfile
from pathlib import Path
from cta1_capture import encode_cta1, write_new
from test_cta1_capture import CaptureTest as T

# Usage: python verify_capture_replay.py java -cp '<compiled classes>:<compiler/*>' com.studiosubtitle.WindowExportReplayCli model
if __name__=="__main__":
    assert len(sys.argv)>1
    command=sys.argv[1:]
    with tempfile.TemporaryDirectory() as d:
        p=Path(d)
        packet=encode_cta1(T.ids,-.1,.2,[.5]*6,T.path,200)
        write_new(p/"synthetic.cta1",packet)
        write_new(p/"truncated.cta1",packet[:-1])
        write_new(p/"empty.cta1",encode_cta1([],0,.1,[],[],200))
        write_new(p/"capped.cta1",encode_cta1([1]*444,0,.1,[],[],200))
        (p/"link.cta1").symlink_to(p/"synthetic.cta1")
        subprocess.run([sys.executable,"verify_window_export_fixture.py",*command,str(p/"synthetic.cta1"),"32000"],check=True)
        empty=subprocess.run([*command,str(p/"empty.cta1"),"32000"],capture_output=True,text=True,check=True)
        assert empty.stdout=="" and "status=EMPTY_DECODE cues=0" in empty.stderr
        for name,samples in [("synthetic.cta1",321),("truncated.cta1",32000),("capped.cta1",32000),("link.cta1",32000),("synthetic.cta1",48000)]:
            result=subprocess.run([*command,str(p/name),str(samples)],capture_output=True,text=True)
            assert result.returncode!=0 and not result.stdout,(name,samples,result)
        print("Synthetic replay: exact two-cue SRT, explicit empty decode, 5 invalid controls rejected without output.")
