#!/usr/bin/python3
"""PhoneAgent MCP Server (stdio, MCP 2024-11-05 JSON-RPC).
Runs inside chroot as root. Calls Android bionic tools directly (screencap, input, wm, dumpsys, am, uiautomator).
No rootd daemon, no sockets, no intermediate processes.
"""
import base64
import json
import os
import re
import shlex
import subprocess
import sys
import xml.etree.ElementTree as ET

ANDROID_ENV = dict(os.environ)
ANDROID_ENV.update({
    'PATH': '/system/bin:/system/xbin:' + os.environ.get('PATH', ''),
    'ANDROID_ROOT': '/system',
    'ANDROID_DATA': '/data',
    'ANDROID_ART_ROOT': '/apex/com.android.art',
    'ANDROID_I18N_ROOT': '/apex/com.android.i18n',
    'ANDROID_TZDATA_ROOT': '/apex/com.android.tzdata',
    'EXTERNAL_STORAGE': '/sdcard',
    'ANDROID_STORAGE': '/storage',
    'BOOTCLASSPATH': '/apex/com.android.art/javalib/core-oj.jar:/apex/com.android.art/javalib/core-libart.jar:/apex/com.android.art/javalib/okhttp.jar:/apex/com.android.art/javalib/bouncycastle.jar:/apex/com.android.art/javalib/apache-xml.jar:/system/framework/framework.jar:/system/framework/framework-graphics.jar:/system/framework/framework-location.jar:/system/framework/ext.jar:/system/framework/telephony-common.jar:/system/framework/voip-common.jar:/system/framework/ims-common.jar:/system/framework/tcmiface.jar:/system/framework/qcom.fmradio.jar:/system/framework/QPerformance.jar:/system/framework/UxPerformance.jar:/system/framework/WfdCommon.jar:/system/framework/oplus-framework.jar:/system/framework/subsystem-framework.jar:/apex/com.android.i18n/javalib/core-icu4j.jar',
})


def run_android(args, timeout=25):
    p = subprocess.run(args, env=ANDROID_ENV, capture_output=True, timeout=timeout)
    return p.returncode, p.stdout, p.stderr


def screen_size():
    rc, out, _ = run_android(['/system/bin/wm', 'size'])
    m = re.search(r'(\d+)x(\d+)', out.decode(errors='replace'))
    return (int(m.group(1)), int(m.group(2))) if m else (1080, 2400)


def current_focus():
    rc, out, _ = run_android(['/system/bin/dumpsys', 'window'])
    for line in out.decode(errors='replace').splitlines():
        if 'mCurrentFocus' in line:
            return line.strip()
    return ''


def screenshot_b64():
    path = '/tmp/pa_mcp_shot.png'
    try:
        os.unlink(path)
    except Exception:
        pass
    rc, out, err = run_android(['/system/bin/screencap', '-p', path], timeout=20)
    try:
        data = open(path, 'rb').read()
    except Exception:
        return None
    if len(data) < 64:
        # Fallback to stdout
        rc, out, _ = run_android(['/system/bin/screencap', '-p'], timeout=20)
        data = out
    return base64.b64encode(data).decode('ascii')


def dump_nodes():
    rc, out, _ = run_android(['/system/bin/sh', '-c',
                              'rm -f /data/local/tmp/.pa_ui.xml; uiautomator dump /data/local/tmp/.pa_ui.xml >/dev/null 2>&1; cat /data/local/tmp/.pa_ui.xml; rm -f /data/local/tmp/.pa_ui.xml'], timeout=30)
    txt = out.decode('utf-8', errors='replace')
    i = txt.find('<hierarchy')
    if i < 0:
        i = txt.find('<?xml')
    nodes = []
    if i >= 0:
        try:
            root = ET.fromstring(txt[i:])
            for el in root.iter('node'):
                t = el.get('text') or ''
                desc = el.get('content-desc') or ''
                cls = (el.get('class') or '').split('.')[-1]
                pwd = el.get('password') == 'true'
                clickable = el.get('clickable') == 'true'
                m = re.findall(r'\d+', el.get('bounds') or '')
                if len(m) != 4:
                    continue
                x1, y1, x2, y2 = map(int, m)
                if x2 <= x1 or y2 <= y1:
                    continue
                cx, cy = (x1 + x2) // 2, (y1 + y2) // 2
                lbl = '' if pwd else (t or desc)
                if lbl or clickable:
                    nodes.append((cx, cy, clickable, lbl[:40], cls, '' if pwd else t, '' if pwd else desc))
        except Exception:
            pass
    return nodes


def input_unicode_via_app(text):
    # Write text to file readable by root, notify PhoneAgent app via root am broadcast
    path = '/data/local/tmp/.pa_unicode_input.txt'
    with open(path, 'w', encoding='utf-8') as f:
        f.write(text)
    os.chmod(path, 0o644)
    run_android(['/system/bin/am', 'broadcast', '-n', 'com.phoneagent.app/.BridgeReceiver',
                 '-a', 'com.phoneagent.IME_COMMIT', '--es', 'path', path], timeout=10)
    import time
    time.sleep(1.6)
    try:
        os.unlink(path)
    except Exception:
        pass


TOOLS = [
    {
        'name': 'phone_screenshot',
        'description': '截取当前 Android 手机屏幕并返回图片（你能直接看到图像内容）以及当前屏幕分辨率与前台应用。操作手机前先调用它看清屏幕。',
        'inputSchema': {'type': 'object', 'properties': {}},
    },
    {
        'name': 'phone_ui_tree',
        'description': '读取当前屏幕的无障碍控件树，返回每个可见文字/可点击按钮的屏幕像素中心坐标 (x,y)。用于精准按文字点击按钮。',
        'inputSchema': {'type': 'object', 'properties': {}},
    },
    {
        'name': 'phone_tap',
        'description': '点击手机屏幕坐标 (x, y)，或者传 text 参数按按钮上的文字点击（优先传 text 更准）。',
        'inputSchema': {
            'type': 'object',
            'properties': {
                'x': {'type': 'integer', 'description': '像素 X 坐标'},
                'y': {'type': 'integer', 'description': '像素 Y 坐标'},
                'text': {'type': 'string', 'description': '要点击的按钮文字（传此参数时忽略 x,y）'},
            },
        },
    },
    {
        'name': 'phone_swipe',
        'description': '在屏幕上滑动（用于翻页、下拉列表等）。',
        'inputSchema': {
            'type': 'object',
            'properties': {
                'x1': {'type': 'integer'}, 'y1': {'type': 'integer'},
                'x2': {'type': 'integer'}, 'y2': {'type': 'integer'},
                'duration_ms': {'type': 'integer', 'description': '滑动时长毫秒，默认 350'},
            },
            'required': ['x1', 'y1', 'x2', 'y2'],
        },
    },
    {
        'name': 'phone_type_text',
        'description': '在当前聚焦的输入框输入文字，完全支持中文、空格、Emoji 和英文（不会弹出软键盘）。调用前请确保输入框已点击聚焦。',
        'inputSchema': {
            'type': 'object',
            'properties': {'text': {'type': 'string', 'description': '要输入的文字'}},
            'required': ['text'],
        },
    },
    {
        'name': 'phone_key',
        'description': '发送按键：BACK(返回)、HOME(桌面)、ENTER(回车)、POWER(电源)、APP_SWITCH(最近任务)、BACKSPACE(退格) 等。',
        'inputSchema': {
            'type': 'object',
            'properties': {'key': {'type': 'string', 'description': '按键名，例如 BACK / HOME / ENTER'}},
            'required': ['key'],
        },
    },
    {
        'name': 'phone_open_app',
        'description': '启动 Android 应用（传包名如 com.android.settings，或 URL）。',
        'inputSchema': {
            'type': 'object',
            'properties': {'package': {'type': 'string', 'description': '包名或 https:// 链接'}},
            'required': ['package'],
        },
    },
    {
        'name': 'android_root_shell',
        'description': '在真实 Android 系统环境（非 chroot）中以 root (uid=0) 执行 Shell 命令（如 settings、dumpsys、pm 等）。',
        'inputSchema': {
            'type': 'object',
            'properties': {'command': {'type': 'string'}},
            'required': ['command'],
        },
    },
]


def handle_tool(name, args):
    try:
        if name == 'phone_screenshot':
            b64 = screenshot_b64()
            w, h = screen_size()
            foc = current_focus()
            info = f'当前屏幕分辨率: {w}x{h}，前台窗口: {foc}'
            content = [{'type': 'text', 'text': info}]
            if b64:
                content.append({'type': 'image', 'data': b64, 'mimeType': 'image/png'})
            return {'content': content, 'isError': b64 is None}

        elif name == 'phone_ui_tree':
            nodes = dump_nodes()
            w, h = screen_size()
            lines = [f'屏幕 {w}x{h}，共 {len(nodes)} 个可交互/可见节点：']
            for cx, cy, cl, lbl, cls, _, _ in nodes[:150]:
                if not lbl and not cl:
                    continue
                tag = '[可点]' if cl else ''
                lines.append(f'({cx},{cy}) {tag} {lbl}')
            return {'content': [{'type': 'text', 'text': '\n'.join(lines)}], 'isError': False}

        elif name == 'phone_tap':
            if args.get('text'):
                target = str(args['text'])
                nodes = dump_nodes()
                matches = [n for n in nodes if n[5] == target or n[6] == target]
                if not matches:
                    matches = [n for n in nodes if target.lower() in n[3].lower() and n[3]]
                if not matches:
                    return {'content': [{'type': 'text', 'text': f'未找到文字为「{target}」的控件，请先调用 phone_screenshot 或 phone_ui_tree 查看屏幕'}], 'isError': True}
                matches.sort(key=lambda n: (not n[2], len(n[3])))
                cx, cy = matches[0][0], matches[0][1]
                run_android(['/system/bin/input', 'tap', str(cx), str(cy)])
                return {'content': [{'type': 'text', 'text': f'已点击「{matches[0][3]}」({cx},{cy})'}], 'isError': False}
            else:
                x, y = int(args.get('x', 0)), int(args.get('y', 0))
                run_android(['/system/bin/input', 'tap', str(x), str(y)])
                return {'content': [{'type': 'text', 'text': f'已点击坐标 ({x},{y})'}], 'isError': False}

        elif name == 'phone_swipe':
            ms = int(args.get('duration_ms', 350))
            run_android(['/system/bin/input', 'swipe', str(int(args['x1'])), str(int(args['y1'])), str(int(args['x2'])), str(int(args['y2'])), str(ms)], timeout=15)
            return {'content': [{'type': 'text', 'text': '滑动完成'}], 'isError': False}

        elif name == 'phone_type_text':
            text = args.get('text', '')
            if text and text.isascii() and all(c.isalnum() or c in '._-/:=@%+*' for c in text):
                run_android(['/system/bin/input', 'text', text])
            else:
                input_unicode_via_app(text)
            return {'content': [{'type': 'text', 'text': '文本已输入'}], 'isError': False}

        elif name == 'phone_key':
            k = str(args.get('key', 'BACK')).upper()
            if k.isdigit():
                code = k
            else:
                code = 'KEYCODE_' + (k if not k.startswith('KEYCODE_') else k[8:])
            run_android(['/system/bin/input', 'keyevent', code])
            return {'content': [{'type': 'text', 'text': f'已发送按键 {code}'}], 'isError': False}

        elif name == 'phone_open_app':
            pkg = args.get('package', '')
            if pkg.startswith('http'):
                run_android(['/system/bin/am', 'start', '-a', 'android.intent.action.VIEW', '-d', pkg])
            else:
                run_android(['/system/bin/sh', '-c', f'monkey -p {shlex.quote(pkg)} -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1'])
            import time
            time.sleep(1.5)
            return {'content': [{'type': 'text', 'text': '已请求启动，当前前台: ' + current_focus()}], 'isError': False}

        elif name == 'android_root_shell':
            # Android namespace shell via mount namespace entry of PID 1: use nsenter or just run in Android system context
            cmd = args.get('command', '')
            rc, out, err = run_android(['/system/bin/sh', '-c', cmd], timeout=60)
            return {'content': [{'type': 'text', 'text': (out + err).decode('utf-8', errors='replace')[:12000]}], 'isError': rc != 0}
    except Exception as e:
        return {'content': [{'type': 'text', 'text': '执行异常: ' + str(e)}], 'isError': True}
    return {'content': [{'type': 'text', 'text': 'unknown tool'}], 'isError': True}


def send(obj):
    sys.stdout.write(json.dumps(obj, ensure_ascii=False) + '\n')
    sys.stdout.flush()


def main():
    for line in sys.stdin:
        if not line.strip():
            continue
        try:
            msg = json.loads(line)
        except Exception:
            continue
        mid = msg.get('id')
        method = msg.get('method')
        if method == 'initialize':
            send({
                'jsonrpc': '2.0', 'id': mid,
                'result': {
                    'protocolVersion': '2024-11-05',
                    'capabilities': {'tools': {}},
                    'serverInfo': {'name': 'phone-agent-android', 'version': '2.0.0'},
                },
            })
        elif method == 'tools/list':
            send({'jsonrpc': '2.0', 'id': mid, 'result': {'tools': TOOLS}})
        elif method == 'tools/call':
            params = msg.get('params', {})
            result = handle_tool(params.get('name', ''), params.get('arguments') or {})
            send({'jsonrpc': '2.0', 'id': mid, 'result': result})
        elif mid is not None and method and method.startswith('ping'):
            send({'jsonrpc': '2.0', 'id': mid, 'result': {}})


if __name__ == '__main__':
    main()
