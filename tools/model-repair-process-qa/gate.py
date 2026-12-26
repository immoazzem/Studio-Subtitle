"""Loopback-only transport outlives the emulator's Studio process, including am force-stop."""
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from pathlib import Path
import os,sys,time
if os.getenv('GITHUB_REF')!='refs/heads/qa/model-repair-process-recovery':
    raise SystemExit('Isolated model-repair-process-recovery QA only')
case=sys.argv[1]; base=Path(sys.argv[2]); base.mkdir(exist_ok=True)
path='/translator' if case.startswith('translator') else '/speech'
size=393229 if path=='/translator' else 4194304
body=(b'T' if path=='/translator' else b'S')*size
if case.endswith('body'): body=body[:-1]+b'X'
release=base/'release'
class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path=='/qa-release':
            release.touch();self.send_response(204);self.end_headers();return
        if self.path=='/qa-count':
            log=base/'requests';d=log.read_bytes() if log.exists() else b''
            self.send_response(200);self.send_header('Content-Length',str(len(d)));self.end_headers();self.wfile.write(d);return
        neighbor=self.headers.get('X-Studio-QA-Neighbor')=='independent'
        with (base/'requests').open('a') as f: print(self.path+('#neighbor' if neighbor else ''),file=f)
        if self.path!=path: self.send_error(400);return
        if neighbor:
            data=b'Unrelated QA download, same URL but a different row and destination'
            self.send_response(200);self.send_header('Content-Length',str(len(data)));self.end_headers()
            self.wfile.write(data);return
        if case.endswith('http'):
            for _ in range(1500):
                if release.exists(): break
                time.sleep(.1)
            self.send_error(404);(base/'sent').touch();return
        self.send_response(200); self.send_header('Content-Type','application/octet-stream')
        self.send_header('Content-Length',str(size)); self.send_header('Connection','close');self.end_headers()
        self.wfile.write(body[:65536]);self.wfile.flush();print('MODEL_FIRST_CHUNK',case,flush=True)
        for _ in range(1500):
            if release.exists(): break
            time.sleep(.1)
        print('MODEL_GATE_RELEASE',case,release.exists(),flush=True)
        self.wfile.write(body[65536:]);self.wfile.flush();(base/'sent').touch();print('MODEL_COMPLETE',case,flush=True)
class Server(ThreadingHTTPServer): allow_reuse_address=True
Server(('127.0.0.1',37371),Handler).serve_forever()
