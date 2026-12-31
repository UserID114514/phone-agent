#!/usr/bin/env python3
"""pa_bridge.py — runs inside chroot, manages persistent Claude Code stream-json session.

Listens on 127.0.0.1:8767 (one client = App session).
Commands from client (JSON lines):
  {"cmd":"config","env":"KEY=VAL\\nKEY2=VAL2"}   -> save env profile, apply to future claude processes
  {"cmd":"new_session"}                          -> (re)spawn claude process with current env
  {"cmd":"prompt","text":"..."}                  -> send user message
  {"cmd":"interrupt_text","text":"..."}          -> send control_request interrupt, then send user text
  {"cmd":"stop"}                                 -> kill current claude process
  {"cmd":"quit"}                                 -> kill claude and close client
"""
import json
import os
import select
import socket
import subprocess
import sys
import threading
import time

ENV_FILE = '/etc/pa_env'
CLAUDE_BIN = '/usr/local/bin/claude'
PORT = 8767


def load_env():
    env = dict(os.environ)
    env.update({
        'HOME': '/root',
        'PATH': '/usr/local/bin:/usr/bin:/bin',
        'TERM': 'xterm-256color',
        'LANG': 'C.UTF-8',
        'LC_ALL': 'C.UTF-8',
        'SHELL': '/bin/bash',
        'DISABLE_AUTOUPDATER': '1',
        'CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC': '1',
        'SSL_CERT_FILE': '/etc/ssl/certs/ca-certificates.crt',
        'IS_SANDBOX': '1',
        'CLAUDE_CODE_SKIP_VERSION_CHECK': '1',
    })
    if os.path.exists(ENV_FILE):
        try:
            for line in open(ENV_FILE, encoding='utf-8'):
                line = line.strip()
                if line and not line.startswith('#') and '=' in line:
                    k, v = line.split('=', 1)
                    if v != '':
                        env[k] = v
                    elif k in env:
                        del env[k]
        except Exception:
            pass
    if 'ANTHROPIC_BASE_URL' in env:
        b = env['ANTHROPIC_BASE_URL'].strip().rstrip('/')
        if b.endswith('/v1'):
            b = b[:-3].rstrip('/')
        env['ANTHROPIC_BASE_URL'] = b
    return env


def save_env(text):
    with open(ENV_FILE + '.tmp', 'w', encoding='utf-8') as f:
        f.write(text or '')
    os.chmod(ENV_FILE + '.tmp', 0o600)
    os.replace(ENV_FILE + '.tmp', ENV_FILE)


class ClaudeRunner:
    def __init__(self, send_cb):
        self.send_cb = send_cb
        self.proc = None
        self.lock = threading.RLock()
        self.reader_thread = None
        self.generation = 0

    def start(self):
        with self.lock:
            self._kill_locked()
            env = load_env()
            args = [
                CLAUDE_BIN, '-p',
                '--input-format', 'stream-json',
                '--output-format', 'stream-json',
                '--verbose',
                '--dangerously-skip-permissions',
                '--append-system-prompt',
                '你是运行在手机本地 Root chroot 环境中的 Claude Code。你可以直接操控这台 Android 手机：使用 `phone shot` 截图并用 Read 查看图片，使用 `phone ui` 获取控件文字与坐标，使用 `phone tap-text "文字"` 或 `phone tap x y` 点击，使用 `phone swipe` 滑动，`phone text "中文"` 输入中文，`phone open 包名` 打开应用，`phone root "命令"` 执行 Android root shell。操作前建议先截图确认当前屏幕，点击后重新截图验证结果。向用户简短汇报关键步骤即可。'
            ]
            self.proc = subprocess.Popen(
                args, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                env=env, cwd='/root', bufsize=0)
            self.generation += 1
            gen = self.generation
            t = threading.Thread(target=self._read_loop, args=(self.proc, gen), daemon=True)
            t.start()
            pm = env.get('PA_PERM_MODE', 'bypassPermissions')
            if pm:
                try:
                    p_in = self.proc.stdin
                    p_in.write((json.dumps({'type':'control_request','request_id':'pa_init_pm','request':{'subtype':'set_permission_mode','mode':pm}}) + '\n').encode('utf-8'))
                    p_in.flush()
                except Exception:
                    pass
            self.send_cb({'t': 'status', 'code': 2, 'label': '就绪 · 等待你的指令'})

    def _kill_locked(self):
        p = self.proc
        self.proc = None
        if p:
            try:
                p.kill()
                p.wait(timeout=3)
            except Exception:
                pass

    def _read_loop(self, proc, gen):
        buf = b''
        out_f = proc.stdout
        err_f = proc.stderr
        open_fds = [out_f.fileno(), err_f.fileno()]
        while True:
            try:
                r, _, _ = select.select(open_fds, [], [], 1.0)
            except Exception:
                break
            if not r:
                if proc.poll() is not None:
                    break
                continue
            for fd in r:
                try:
                    chunk = os.read(fd, 65536)
                except OSError:
                    chunk = b''
                if not chunk:
                    if fd in open_fds:
                        open_fds.remove(fd)
                    continue
                if fd == err_f.fileno():
                    sys.stderr.write(chunk.decode('utf-8', errors='replace'))
                    sys.stderr.flush()
                    continue
                buf += chunk
                while b'\n' in buf:
                    line, buf = buf.split(b'\n', 1)
                    if line.strip():
                        self._on_claude_json(line, gen)
            if not open_fds and proc.poll() is not None:
                break
        with self.lock:
            if gen == self.generation:
                self.send_cb({'t': 'status', 'code': 3, 'label': 'Claude 进程已退出'})

    def _on_claude_json(self, line, gen):
        try:
            d = json.loads(line.decode('utf-8', errors='replace'))
        except Exception:
            return
        if gen != self.generation:
            return
        typ = d.get('type')
        if typ == 'control_response':
            resp = d.get('response', {})
            st = resp.get('subtype')
            if st == 'success':
                r = resp.get('response', {})
                info = ''
                if isinstance(r, dict) and r.get('model'):
                    info = '已切换模型：' + str(r['model'])
                elif isinstance(r, dict) and r.get('mode'):
                    info = '权限模式已切换：' + str(r['mode'])
                self.send_cb({'t': 'status', 'code': 2, 'label': '就绪 · ' + (info if info else '指令已执行')})
            elif st == 'error':
                self.send_cb({'t': 'text', 'text': '设置未生效：' + str(resp.get('error', ''))})
            return
        if typ == 'assistant':
            msg = d.get('message', {})
            for c in msg.get('content', []):
                ct = c.get('type')
                if ct == 'tool_use':
                    name = c.get('name', '')
                    inp = c.get('input', {}) or {}
                    summary = ''
                    if name == 'Bash':
                        summary = str(inp.get('command', ''))[:140]
                    elif name in ('Read', 'Write', 'Edit'):
                        summary = str(inp.get('file_path', ''))[-90:]
                    elif 'command' in inp:
                        summary = str(inp.get('command'))[:120]
                    elif 'url' in inp:
                        summary = str(inp.get('url'))[:120]
                    else:
                        summary = json.dumps(inp, ensure_ascii=False)[:120]
                    self.send_cb({'t': 'tool', 'name': name, 'summary': summary})
                elif ct == 'text':
                    txt = c.get('text', '')
                    if txt and txt.strip():
                        self.send_cb({'t': 'text', 'text': txt.strip()})
        elif typ == 'result':
            self.send_cb({'t': 'result', 'is_error': bool(d.get('is_error', False)), 'text': str(d.get('result', ''))[:300]})

    def send_control(self, subtype, extra=None):
        with self.lock:
            if not self.proc or self.proc.poll() is not None:
                self.start()
            p = self.proc
        req = {'subtype': subtype}
        if extra:
            req.update(extra)
        obj = {'type': 'control_request', 'request_id': 'pa_' + str(int(time.time() * 1000)), 'request': req}
        try:
            p.stdin.write((json.dumps(obj, ensure_ascii=False) + '\n').encode('utf-8'))
            p.stdin.flush()
        except Exception as e:
            self.send_cb({'t': 'text', 'text': '控制指令发送失败：' + str(e)})

    def prompt(self, text):
        with self.lock:
            if not self.proc or self.proc.poll() is not None:
                self.start()
            p = self.proc
        obj = {'type': 'user', 'message': {'role': 'user', 'content': [{'type': 'text', 'text': text}]}}
        try:
            p.stdin.write((json.dumps(obj, ensure_ascii=False) + '\n').encode('utf-8'))
            p.stdin.flush()
        except Exception as e:
            self.send_cb({'t': 'status', 'code': 3, 'label': '发送失败，尝试重启会话'})

    def interrupt_with_text(self, text):
        with self.lock:
            p = self.proc
        if p and p.poll() is None:
            try:
                p.stdin.write(b'{"type":"control_request","request":{"subtype":"interrupt"}}\n')
                p.stdin.flush()
            except Exception:
                pass
        # Immediately deliver steering message (Claude queues it right after interrupt cancellation)
        self.prompt(text)

    def interrupt_only(self):
        with self.lock:
            p = self.proc
        if p and p.poll() is None:
            try:
                p.stdin.write(b'{"type":"control_request","request":{"subtype":"interrupt"}}\n')
                p.stdin.flush()
                self.send_cb({'t': 'status', 'code': 3, 'label': '已中断当前动作'})
            except Exception:
                pass

    def stop(self):
        with self.lock:
            self._kill_locked()
        self.send_cb({'t': 'status', 'code': 0, 'label': '已停止'})


def handle_client(conn):
    send_lock = threading.Lock()

    def send(obj):
        try:
            data = (json.dumps(obj, ensure_ascii=False) + '\n').encode('utf-8')
            with send_lock:
                conn.sendall(data)
        except Exception:
            pass

    runner = ClaudeRunner(send)
    buf = b''
    try:
        conn.settimeout(None)
        while True:
            r, _, _ = select.select([conn], [], [], 1.0)
            if r:
                chunk = conn.recv(65536)
                if not chunk:
                    break
                buf += chunk
                while b'\n' in buf:
                    line, buf = buf.split(b'\n', 1)
                    if not line.strip():
                        continue
                    try:
                        d = json.loads(line.decode('utf-8'))
                    except Exception:
                        continue
                    c = d.get('cmd')
                    if c == 'config':
                        save_env(d.get('env', ''))
                    elif c == 'new_session':
                        runner.start()
                    elif c == 'prompt':
                        runner.prompt(d.get('text', ''))
                    elif c == 'interrupt_text':
                        runner.interrupt_with_text(d.get('text', ''))
                    elif c == 'interrupt':
                        runner.interrupt_only()
                    elif c == 'set_model':
                        m = d.get('model', '')
                        if m:
                            # Persist into env file so future restarts also use it
                            try:
                                old = open(ENV_FILE, encoding='utf-8').read().splitlines() if os.path.exists(ENV_FILE) else []
                            except Exception:
                                old = []
                            out_lines = [l for l in old if not l.startswith('ANTHROPIC_MODEL=')] + ['ANTHROPIC_MODEL=' + m]
                            save_env('\n'.join(out_lines))
                            runner.send_control('set_model', {'model': m})
                    elif c == 'set_permission_mode':
                        mode = d.get('mode', 'default')
                        runner.send_control('set_permission_mode', {'mode': mode})
                    elif c == 'slash':
                        text = d.get('command', '').lstrip('/')
                        extra_args = d.get('args', '')
                        payload = '/' + text + ((' ' + extra_args) if extra_args else '')
                        runner.prompt(payload)
                    elif c == 'stop':
                        runner.stop()
                    elif c == 'quit':
                        runner.stop()
                        return
            else:
                pass
    except Exception as e:
        sys.stderr.write('bridge client err: %s\n' % e)
    finally:
        runner.stop()
        try:
            conn.close()
        except Exception:
            pass


def main():
    # Kill old instance on same port if any
    s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    try:
        s.bind(('127.0.0.1', PORT))
    except OSError:
        # Port in use: try graceful kill via fuser/pkill
        pass
        time.sleep(0.5)
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        s.bind(('127.0.0.1', PORT))
    s.listen(8)
    # Detach stdout/stderr from caller so launching shell returns immediately
    while True:
        conn, _ = s.accept()
        threading.Thread(target=handle_client, args=(conn,), daemon=True).start()


if __name__ == '__main__':
    main()
