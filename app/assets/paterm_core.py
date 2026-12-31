#!/usr/bin/python3
"""paterm_core.py — persistent multi-session PTY owner for official Claude Code TUI inside chroot.
All clients (main terminal via stdio bridge, floating overlay helper, history lister) attach to
Unix socket /run/pa_term/core.sock — they are ALL root processes inside chroot, so SELinux never blocks them.

Frame format both directions: 1 byte kind + 4-byte BE length + payload (kind 0 = raw PTY bytes, kind 1 = JSON control).
"""
import fcntl
import glob
import json
import os
import pty
import select
import signal
import socket
import struct
import subprocess
import sys
import termios
import threading
import time

RUN_DIR = '/run/pa_term'
SOCK = os.path.join(RUN_DIR, 'core.sock')
PIDF = os.path.join(RUN_DIR, 'daemon.pid')
os.makedirs(RUN_DIR, exist_ok=True)
try:
    os.chmod(RUN_DIR, 0o1777)
except Exception:
    pass

KEYS = {
    'ESC': b'\x1b', 'TAB': b'\t', 'SHIFT_TAB': b'\x1b[Z', 'ENTER': b'\r', 'BACKSPACE': b'\x7f',
    'CTRLC': b'\x03', 'CTRLU': b'\x15', 'UP': b'\x1b[A', 'DOWN': b'\x1b[B', 'LEFT': b'\x1b[D', 'RIGHT': b'\x1b[C',
}


class Session:
    def __init__(self, key, resume_id=None, new=False, rows=40, cols=62):
        self.key = key
        self.lock = threading.RLock()
        self.clients = set()
        self.out_buf = bytearray()
        self.max_buf = 180 * 1024
        self.log_file = os.path.join('/root/.pa_live_sessions', key + '.raw')
        self.resume_id = resume_id
        self.rows = rows
        self.cols = cols
        self.alive = False
        self.last_activity = time.time()
        self.title = None
        if resume_id and not new and os.path.exists(self.log_file):
            try:
                # When reattaching to a saved log of a non-running session, we restart PTY with --resume for context
                pass
            except Exception:
                pass
        self.spawn(resume_id=resume_id if not new else None)

    def spawn(self, resume_id=None):
        env = dict(os.environ)
        env.update({
            'TERM': 'xterm-256color', 'COLORTERM': 'truecolor',
            'HOME': '/root', 'PATH': '/usr/local/bin:/usr/bin:/bin',
            'LANG': 'C.UTF-8', 'LC_ALL': 'C.UTF-8',
            'IS_SANDBOX': '1', 'DISABLE_AUTOUPDATER': '1',
            'CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC': '1',
            'SSL_CERT_FILE': '/etc/ssl/certs/ca-certificates.crt',
            'XDG_RUNTIME_DIR': '/run/pa_term',
            'CLAUDE_CODE_TMPDIR': '/tmp/claude-uid0',
            'CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC': '1',
        })
        env_file = '/etc/pa_env'
        if os.path.exists(env_file):
            for ln in open(env_file, encoding='utf-8'):
                ln = ln.strip()
                if ln and not ln.startswith('#') and '=' in ln:
                    k, v = ln.split('=', 1)
                    env[k] = v
        if 'ANTHROPIC_BASE_URL' in env and env['ANTHROPIC_BASE_URL']:
            b = env['ANTHROPIC_BASE_URL'].strip().rstrip('/')
            if b.endswith('/v1'): b = b[:-3].rstrip('/')
            env['ANTHROPIC_BASE_URL'] = b

        cmd = ['/usr/local/bin/claude', '--dangerously-skip-permissions']
        if resume_id:
            cmd += ['--resume', resume_id]
        self.resume_id = resume_id

        pid, fd = pty.fork()
        if pid == 0:
            try: os.chdir('/root')
            except Exception: pass
            os.execvpe(cmd[0], cmd, env)
            os._exit(127)
        self.proc_pid = pid
        self.fd = fd
        self.alive = True
        try:
            fcntl.ioctl(fd, termios.TIOCSWINSZ, struct.pack('HHHH', self.rows, self.cols, 0, 0))
        except Exception:
            pass
        flags = fcntl.fcntl(fd, fcntl.F_GETFL)
        fcntl.fcntl(fd, fcntl.F_SETFL, flags | os.O_NONBLOCK)
        t = threading.Thread(target=self._read_loop, daemon=True)
        t.start()
        self.meta_save()

    def meta_save(self):
        p = f'/root/.pa_live_sessions/{self.key}.json'
        try:
            json.dump({'key': self.key, 'title': self.title, 'resume_id': self.resume_id, 'ts': int(self.last_activity), 'alive': self.alive},
                      open(p, 'w', encoding='utf-8'), ensure_ascii=False)
        except Exception:
            pass

    def _read_loop(self):
        while self.alive:
            try:
                r, _, _ = select.select([self.fd], [], [], 1.5)
            except Exception:
                break
            if not r:
                try:
                    wp, _ = os.waitpid(self.proc_pid, os.WNOHANG)
                    if wp == self.proc_pid:
                        break
                except ChildProcessError:
                    break
                continue
            try:
                data = os.read(self.fd, 65536)
            except OSError:
                break
            if not data:
                break
            self.last_activity = time.time()
            with self.lock:
                self.out_buf.extend(data)
                if len(self.out_buf) > self.max_buf:
                    del self.out_buf[:len(self.out_buf) - self.max_buf]
                # Persist raw output to disk (bounded to ~1.5MB per session)
                try:
                    if not hasattr(self, '_lf_pos') or self._lf_pos > 1500000:
                        with open(self.log_file, 'wb') as lf:
                            lf.write(bytes(self.out_buf))
                        self._lf_pos = len(self.out_buf)
                    else:
                        with open(self.log_file, 'ab') as lf:
                            lf.write(data)
                        self._lf_pos += len(data)
                except Exception:
                    pass
            self.broadcast(0, data)
        self.alive = False
        self.meta_save()
        self.broadcast(1, json.dumps({'type': 'exited', 'key': self.key}).encode('utf-8'))

    def write(self, data):
        if not self.alive:
            return
        mv = memoryview(data)
        while mv:
            try:
                n = os.write(self.fd, mv)
                mv = mv[n:]
            except BlockingIOError:
                select.select([], [self.fd], [], 0.5)
            except Exception:
                break

    def resize(self, r, c):
        self.rows, self.cols = r, c
        try:
            fcntl.ioctl(self.fd, termios.TIOCSWINSZ, struct.pack('HHHH', r, c, 0, 0))
        except Exception:
            pass

    def broadcast(self, kind, payload):
        frame = bytes([kind]) + struct.pack('>I', len(payload)) + payload
        with self.lock:
            dead = []
            for c in list(self.clients):
                try:
                    c.sendall(frame)
                except Exception:
                    dead.append(c)
            for d in dead:
                self.clients.discard(d)


sessions = {}
sessions_lock = threading.RLock()


def get_or_create(key, resume_id=None, new=False):
    with sessions_lock:
        if not new and not resume_id and key in sessions and sessions[key].alive:
            return sessions[key]
        if new:
            # Unique new session key
            key = 's' + str(int(time.time() * 1000))
        s = Session(key, resume_id=resume_id, new=new)
        sessions[key] = s
        return s


def send_json(conn, obj):
    payload = json.dumps(obj, ensure_ascii=False).encode('utf-8')
    conn.sendall(b'\x01' + struct.pack('>I', len(payload)) + payload)


def list_history():
    out = []
    # Merge PTY-live session logs & native Claude .jsonl transcripts
    files = glob.glob('/root/.claude/projects/*/*.jsonl')
    for f in files:
        sid = os.path.splitext(os.path.basename(f))[0]
        try:
            st = os.stat(f)
            title = None
            first_user = None
            with open(f, 'rb') as fp:
                head = fp.read(65536).decode('utf-8', errors='replace')
                for line in head.splitlines():
                    try: d = json.loads(line)
                    except Exception: continue
                    msg = d.get('message') or {}
                    content = msg.get('content')
                    txt = ''
                    if isinstance(content, str):
                        txt = content
                    elif isinstance(content, list):
                        for c in content:
                            if isinstance(c, dict) and c.get('type') == 'text':
                                txt = c.get('text', '')
                                break
                    txt = txt.strip()
                    if not txt or txt.startswith('<') or 'system-reminder' in txt[:60] or 'Bash(' in txt[:10]:
                        continue
                    if d.get('type') == 'user' or msg.get('role') == 'user':
                        first_user = txt[:90].replace('\n', ' ')
                        break
            out.append({
                'session_id': sid,
                'title': title or first_user or ('会话 ' + sid[:8]),
                'ts': int(st.st_mtime * 1000),
                'running': False,
            })
        except Exception:
            continue
    # Mark currently running sessions in paterm
    with sessions_lock:
        for k, s in list(sessions.items()):
            if s.alive and s.resume_id:
                for it in out:
                    if it['session_id'] == s.resume_id:
                        it['running'] = True
    out.sort(key=lambda x: -x['ts'])
    return out[:120]


def handle_conn(conn):
    s = None
    try:
        # Handshake JSON line
        line = b''
        while not line.endswith(b'\n'):
            b = conn.recv(1)
            if not b: return
            line += b
        init = json.loads(line.decode('utf-8'))
        key = init.get('key') or 'default'
        s = get_or_create(key, resume_id=init.get('resume_id'), new=bool(init.get('new')))
        with s.lock:
            s.clients.add(conn)
            replay = b''
            # If session was freshly spawned for resume, it will produce fresh output naturally
            if len(s.out_buf) > 0:
                replay = bytes(s.out_buf)
        send_json(conn, {'type': 'meta', 'key': s.key, 'resume_id': s.resume_id})
        if replay:
            conn.sendall(b'\x00' + struct.pack('>I', len(replay)) + replay)

        while True:
            hdr = recv_exact(conn, 5)
            if not hdr: break
            kind = hdr[0]
            mlen = struct.unpack('>I', hdr[1:5])[0]
            if mlen > 16 * 1024 * 1024: break
            payload = recv_exact(conn, mlen) if mlen > 0 else b''
            if payload is None: break

            if kind == 0:
                s.write(payload)
            elif kind == 1:
                try: msg = json.loads(payload.decode('utf-8'))
                except Exception: continue
                c = msg.get('cmd')
                if c == 'attach':
                    with s.lock: s.clients.discard(conn)
                    key = msg.get('key', 'default')
                    s = get_or_create(key)
                    with s.lock:
                        s.clients.add(conn)
                        replay = bytes(s.out_buf)
                    send_json(conn, {'type': 'meta', 'key': s.key, 'resume_id': s.resume_id})
                    if replay:
                        conn.sendall(b'\x00' + struct.pack('>I', len(replay)) + replay)
                elif c == 'new':
                    with s.lock: s.clients.discard(conn)
                    s = get_or_create('new', new=True)
                    with s.lock:
                        s.clients.add(conn)
                    send_json(conn, {'type': 'meta', 'key': s.key, 'resume_id': None, 'new': True})
                elif c == 'resume':
                    with s.lock: s.clients.discard(conn)
                    sid = msg.get('session_id')
                    s = get_or_create('r_' + sid[:18], resume_id=sid, new=True)
                    with s.lock: s.clients.add(conn)
                    send_json(conn, {'type': 'meta', 'key': s.key, 'resume_id': sid})
                elif c == 'history':
                    send_json(conn, {'type': 'history', 'items': list_history()})
                elif c == 'resize':
                    s.resize(int(msg.get('rows', 36)), int(msg.get('cols', 96)))
                elif c == 'key':
                    k = KEYS.get(str(msg.get('key', '')).upper())
                    if k: s.write(k)
                elif c == 'interrupt':
                    s.write(b'\x1b')
                elif c == 'text_then_enter':
                    # Clean injection for overlay 插话: Esc to interrupt if needed then paste text & Enter
                    if msg.get('interrupt'):
                        s.write(b'\x1b')
                        time.sleep(0.25)
                    s.write(msg.get('text', '').encode('utf-8'))
                    time.sleep(0.12)
                    s.write(b'\r')
                elif c == 'env':
                    with open('/etc/pa_env.tmp', 'w', encoding='utf-8') as f:
                        f.write(msg.get('env', ''))
                    os.chmod('/etc/pa_env.tmp', 0o600)
                    os.replace('/etc/pa_env.tmp', '/etc/pa_env')
                    send_json(conn, {'type': 'env_saved'})
    except Exception:
        pass
    finally:
        if s is not None:
            with s.lock:
                s.clients.discard(conn)
        try: conn.close()
        except Exception: pass


def recv_exact(conn, n):
    buf = b''
    while len(buf) < n:
        try:
            c = conn.recv(n - len(buf))
        except Exception:
            return None
        if not c: return None
        buf += c
    return buf


def main():
    signal.signal(signal.SIGCHLD, signal.SIG_DFL)
    # Create server socket without killing existing live daemon on same socket if it's alive!
    if os.path.exists(SOCK):
        # Check if someone is listening
        probe = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        try:
            probe.settimeout(0.8)
            probe.connect(SOCK)
            probe.close()
            # Already alive: write its pid? Exit so we don't break live sessions.
            return
        except Exception:
            try: os.unlink(SOCK)
            except Exception: pass

    s = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    s.bind(SOCK)
    os.chmod(SOCK, 0o600)
    open(PIDF, 'w').write(str(os.getpid()))
    s.listen(32)
    while True:
        conn, _ = s.accept()
        threading.Thread(target=handle_conn, args=(conn,), daemon=True).start()


if __name__ == '__main__':
    main()
