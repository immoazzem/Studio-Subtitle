#!/usr/bin/env python3
"""Independent host checks of real Android UID, exact file bytes, lifecycle and classification.
The only package reachable here is a fresh, entirely offline QA application."""
import hashlib,json,os,re,subprocess,time
PK='com.studiosubtitle.creationqa';COMP=PK+'/'+PK+'.WitnessRun';SER='emulator-5554'
BODY=bytes((11*i+3)&255 for i in range(512));PIN=hashlib.sha256(BODY).hexdigest()
LABEL=os.urandom(32).hex()
def adb(*args,raw=False):
    p=subprocess.run(['adb','-s',SER,*args],capture_output=True,timeout=90)
    if p.returncode!=0:raise RuntimeError(f'adb {args[0]} failed: '+(p.stdout+p.stderr).decode(errors='replace')[:3000])
    return p.stdout if raw else p.stdout.decode().strip()
def force_stop():
    adb('shell','am','force-stop',PK)
    # No other app or process is signalled. pidof exit 1 means no such process.
    p=subprocess.run(['adb','-s',SER,'shell','pidof',PK],capture_output=True,timeout=15)
    assert p.returncode==1 and not p.stdout.strip() and not p.stderr.strip(),(p.returncode,p.stdout,p.stderr)
def invoke(phase,baseline=None):
    args=['shell','am','instrument','-w','-e','phase',phase,'-e','qaLabel',LABEL]
    if baseline is not None:args+=['-e','baseline',','.join(map(str,baseline))]
    output=adb(*args,COMP)
    matches=re.findall(r'^INSTRUMENTATION_RESULT: witness=(.+)$',output,re.M)
    if len(matches)!=1 or output.splitlines()[-1].strip()!='INSTRUMENTATION_CODE: -1':
        raise RuntimeError(output[:6000])
    data=json.loads(matches[0]); assert data['phase']==phase
    returned=data['current']
    assert returned['body']==PIN and returned['label']==LABEL and len(returned['row'])==14
    assert returned['row'][0]==0 and returned['row'][2]>0 and returned['row'][3]==1
    assert returned['row'][5]==data['uid']>=10000
    actual=adb('exec-out','run-as',PK,'cat','files/synthetic-witness/current.bin',raw=True)
    assert actual==BODY,('independent file read',len(actual))
    rows=adb('shell','run-as',PK,'ls','-1','files/synthetic-witness').splitlines()
    assert rows==['current.bin'],rows
    if 'before' in data: assert data['before']['body']==PIN and data['before']['label']==LABEL
    return data
def strict(r):
    return (r[0]==0 and r[1]>0 and r[2]>0 and r[3]==1 and r[4]&0o170000==0o100000 and r[5]>=0
        and r[6]==0 and 0<r[7]<=0xffffffff and r[8]==0 and r[9]&0x901==0x901 and r[10]>0
        and 0<r[11]<1000000000 and r[12]==r[2] and r[13]!=0)
def main():
    packages=adb('shell','cmd','package','list','packages','-U',PK)
    uid=int(re.fullmatch(r'package:'+re.escape(PK)+r'\s+uid:(\d+)',packages).group(1))
    one=invoke('create');old=one['before']['row']; assert old==one['current']['row']
    assert one['known']==int(strict(old)) and one['unknown']==0
    force_stop();two=invoke('reopen',old);assert two['current']['row']==old and two['known']==one['known'] and two['unknown']==0
    force_stop();three=invoke('refresh',old);new=three['current']['row']; assert three['before']['row']==old
    fields=(1,2,5,7,10,11,13)
    expected=2 if strict(old) and strict(new) and any(old[i]!=new[i] for i in fields) else 0
    assert three['unknown']==expected and expected!=1
    force_stop();four=invoke('reopen',new);assert four['current']['row']==new and four['unknown']==0 and four['known']==int(strict(new))
    pids=[x['pid'] for x in (one,two,three,four)];assert len(set(pids))==4
    assert {x['uid'] for x in (one,two,three,four)}=={uid}
    same=old[1:3]==new[1:3];gen_diff=old[6]==new[6]==0 and old[7]!=new[7]
    birth_diff=old[8]==new[8]==0 and old[9]&new[9]&0x800!=0 and old[10:12]!=new[10:12]
    qualified=bool(same and strict(old) and strict(new) and expected==2)
    print('ANDROID-CREATION '+json.dumps(dict(uid=uid,pids=pids,bytes=len(BODY),body_sha256=PIN,same_descriptive_label=True,old=old,reopened_original=two['current']['row'],new=new,reopened_new=four['current']['row'],same_dev_inode=same,generation_different=gen_diff,birthtime_different=birth_diff,known_original=one['known'],unknown_equal=two['unknown'],refresh_verdict=expected,observed_combined_distinction=qualified),sort_keys=True),flush=True)
    print('4/4 real app-UID instrumentation phases, 4 independent file readbacks; conditional capability only. Production publication and manual Pause HELD.',flush=True)
if __name__=='__main__':main()
