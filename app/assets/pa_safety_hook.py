#!/usr/bin/env python3
"""PreToolUse safety hook for PhoneAgent.
Blocks catastrophic commands that could brick/root-wipe the device or leak lockscreen passwords.
Input: JSON on stdin {"tool_name":..., "tool_input":...}
Output: exit 0 = allow; print JSON {"hookSpecificOutput":{"hookEventName":"PreToolUse","permissionDecision":"deny","permissionDecisionReason":"..."}} to block.
"""
import json
import re
import sys

def main():
    try:
        raw = sys.stdin.read()
        d = json.loads(raw) if raw.strip() else {}
    except Exception:
        return
    tool = d.get('tool_name', '')
    inp = d.get('tool_input', {}) or {}
    cmd = ''
    if tool == 'Bash':
        cmd = str(inp.get('command', ''))

    DENY = [
        (r'\brm\s+(-[a-zA-Z]*[rf][a-zA-Z]*\s+)+(/|/\*|/data\b|/data/adb\b|/system\b|/vendor\b|/sdcard\s*$|~\s*$)', '禁止删除系统根目录/关键分区/整块存储'),
        (r'\bmkfs\.', '禁止格式化磁盘分区（会导致变砖）'),
        (r'\bdd\s+.*of=/dev/(block|mmcblk)', '禁止用 dd 覆盖块设备分区'),
        (r'\b(fastboot|flash|flash_img)\b', '禁止刷写分区镜像'),
        (r'\b(pm\s+uninstall|pm\s+disable-user|pm\s+disable)\b.*(android|systemui|com\.android\.settings|com\.phoneagent\.app)', '禁止卸载或禁用系统核心组件/本工具自身'),
        (r'(/data/adb/(ksud|modules|ksu)|/data/local/pa_root/usr/local/bin/claude)\b.*\brm\s+-rf', '禁止删除 Root 组件或 Claude 本体'),
        (r'(magisk|ksud)\b.*--uninstall', '禁止卸载 Root 管理器'),
    ]
    for pat, why in DENY:
        if re.search(pat, cmd):
            out = {
                'hookSpecificOutput': {
                    'hookEventName': 'PreToolUse',
                    'permissionDecision': 'deny',
                    'permissionDecisionReason': f'[PhoneAgent 安全护栏拦截] {why}。如确需执行请先征求机主明确确认并说明后果。'
                }
            }
            print(json.dumps(out, ensure_ascii=False))
            return

if __name__ == '__main__':
    main()
