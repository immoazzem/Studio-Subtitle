import numpy as np
from scipy.io import wavfile
from scipy.signal import get_window, resample_poly
from math import gcd
import subprocess, os
n=480000
bins=80
hop=160
fft=400
f=np.fft.rfftfreq(fft,1/16000)
m=(15+np.log(8.0)/(np.log(6.4)/27))*np.linspace(0,1,bins+2)
hz=np.where(m>=15,1000*np.exp(np.log(6.4)/27*(m-15)),200*m/3)
a,b,c=hz[:-2,None],hz[1:-1,None],hz[2:,None]
filters=(np.maximum(0,np.minimum((f-a)/(b-a),(c-f)/(c-b)))*2/(c-a)).astype(np.float32)
def extract(audio):
    audio=np.pad(audio,(0,n-len(audio)))
    reflected=np.pad(audio,(200,200),mode='reflect')
    frames=np.lib.stride_tricks.sliding_window_view(reflected,400)[::hop][:3000]
    power=(np.abs(np.fft.rfft(frames*get_window('hann',fft))).astype(np.float32)**2)
    logs=np.log10(np.maximum(1e-10,filters @ power.T))
    return (np.maximum(logs,logs.max()-8)+4)/4
rng=np.random.default_rng(39371)
t=np.arange(76482)/16000
fixtures={'silence':np.zeros(2047,np.float32),'mixed':((0.3*np.sin(2*np.pi*263*t)+0.02*rng.normal(size=len(t)))*(0.5+0.5*np.sin(2*np.pi*3*t))).astype(np.float32), 'full':rng.uniform(-0.5,0.5,n).astype(np.float32)}
if os.path.exists('ja-fixture.wav'):
    hz_rate,p=wavfile.read('ja-fixture.wav')
    p=p.astype(np.float32)/32768 if p.dtype==np.int16 else p.astype(np.float32)
    if p.ndim==2: p=p.mean(axis=1)
    common=gcd(hz_rate,16000)
    fixtures['speech']=resample_poly(p,16000//common,hz_rate//common)[:n]
for key,audio in fixtures.items():
    audio.astype('<f4').tofile(key+'.raw')
    target=extract(audio)
    subprocess.run(['java','-cp','front.jar:kt/kotlin-stdlib-2.0.21.jar','com.studiosubtitle.HostFrontendKt',key+'.raw',key+'.mel'],check=True)
    res=np.fromfile(key+'.mel',dtype='<f4').reshape(80,3000)
    err=float(np.max(abs(res-target)))
    print(key,'max feature error',err,flush=True)
    assert err < 1e-4
    target.astype('<f4').tofile(key+'.reference')
