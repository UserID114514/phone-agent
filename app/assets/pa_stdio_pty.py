#!/usr/bin/python3
"""Pure pipe proxy between App's su stdio pipes and persistent paterm_core.py unix socket (inside chroot).
Both sides use the exact same frame format: [1 byte kind][4 byte BE len][payload].
Client sends 1 JSON handshake line (unframed) first: {"key":"default"} or {"key":..., "resume_id":...} or {"new":true}.
"""
import json, os, select, socket, subprocess, sys, time

CORE = '/usr/local/lib/paterm_core.py'
SOCK = '/run/pa_term/core.sock'
PIDF = '/run/pa_term/daemon.pid'


def ensure_core():
    # If socket exists and responds, reuse it; else start daemon detached
    if os.path.exists(SOCK):
        s = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        try:
            s.settimeout(0.8)
            s.connect(SOCK)
            s.close()
            return
        except Exception:
            try: os.unlink(SOCK)
            except Exception: pass
    os.makedirs('/run/pa_term', exist_ok=True)
    subprocess.Popen([sys.executable, CORE], stdin=subprocess.DEVNULL,
                     stdout=open('/tmp/paterm_core.log', 'ab'), stderr=subprocess.STDOUT,
                     start_new_session=True, cwd='/root')
    for _ in range(60):
        if os.path.exists(SOCK):
            time.sleep(0.15)
            return
        time.sleep(0.1)


def main():
    # Close file descriptors cleanly and set unbuffered stdout via os.write
    init_line = b''
    while not init_line.endswith(b'\n'):
        b = os.read(0, 1)
        if not b:
            return
        init_line += b

    ensure_core()
    s = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    for _ in range(20):
        try:
            s.connect(SOCK)
            break
        except Exception:
            time.sleep(0.1)
    s.sendall(init_line)

    # Bidirectional pipe <-> socket pump
    fds = [0, s.fileno()]
    while True:
        try:
            r, _, _ = select.select(fds, [], [], 30.0)
        except Exception:
            break
        if not r:
            continue
        if 0 in r:
            try:
                data = os.read(0, 65536)
            except Exception:
                break
            if not data:
                break
            try:
                s.sendall(data)
            except Exception:
                break
        if s.fileno() in r:
            try:
                data = s.recv(65536)
            except Exception:
                break
            if not data:
                break
            mv = memoryview(data)
            while mv:
                n = os.write(1, mv)
                mv = mv[n:]
    os._exit(0)


if __name__ == '__main__':
    main()
