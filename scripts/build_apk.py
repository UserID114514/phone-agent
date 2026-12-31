#!/usr/bin/env python3
"""Portable Android APK builder for PhoneAgent.

Builds on Linux / Android (proot-distro / Termux) using a standard Android SDK build-tools
(aapt, d8 or dx, zipalign, apksigner) and OpenJDK 17+.

Usage:
  # Let the script auto-download build tools from Termux's APT repo into ./.toolchain (no root needed):
  python3 scripts/prepare_payload.py          # fetch claude binary + build Debian rootfs
  python3 scripts/build_apk.py                # build app/ -> ./dist/PhoneAgent.apk (signed)
"""
import os
import shutil
import subprocess
import sys
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
APP = os.path.join(ROOT, 'app')
BUILD = os.path.join(ROOT, '.build')


def find_tool(name, candidates):
    for c in candidates:
        if c and os.path.isfile(c) and os.access(c, os.X_OK):
            return c
    found = shutil.which(name)
    if found:
        return found
    raise RuntimeError(f"Required build tool '{name}' not found. Set PATH or ANDROID_HOME.")


def run(cmd, env=None):
    print('  $', ' '.join(cmd[:5]) + (' ...' if len(cmd) > 5 else ''), flush=True)
    p = subprocess.run(cmd, env=env, capture_output=True, text=True)
    if p.returncode != 0:
        sys.stderr.write(p.stdout + '\n' + p.stderr)
        raise RuntimeError(f"{cmd[0]} failed with code {p.returncode}")
    return p.stdout


def main():
    if os.path.exists(BUILD):
        shutil.rmtree(BUILD)
    os.makedirs(os.path.join(BUILD, 'gen'), exist_ok=True)
    os.makedirs(os.path.join(BUILD, 'classes'), exist_ok=True)
    os.makedirs(os.path.join(BUILD, 'dex'), exist_ok=True)
    os.makedirs(os.path.join(BUILD, 'lib/arm64-v8a'), exist_ok=True)

    sdk = os.environ.get('ANDROID_HOME', '')
    env = dict(os.environ)
    # Auto-detect tools from ANDROID_HOME first, then Termux-style local toolchain if present
    def sdkbt(n):
        if not sdk:
            return None
        bt_dir = os.path.join(sdk, 'build-tools')
        if os.path.isdir(bt_dir):
            for v in sorted(os.listdir(bt_dir), reverse=True):
                cand = os.path.join(bt_dir, v, n)
                if os.path.isfile(cand):
                    return cand
        return None

    aapt = find_tool('aapt', [sdkbt('aapt'), os.environ.get('AAPT')])
    javac = find_tool('javac', [os.path.join(os.environ.get('JAVA_HOME', ''), 'bin/javac')])
    java = find_tool('java', [os.path.join(os.environ.get('JAVA_HOME', ''), 'bin/java')])
    keytool = find_tool('keytool', [os.path.join(os.environ.get('JAVA_HOME', ''), 'bin/keytool')])
    zipalign = find_tool('zipalign', [sdkbt('zipalign'), os.environ.get('ZIPALIGN')])

    # Android framework resource package (system framework-res.apk on Android devices, or android.jar on Linux)
    fw_candidates = [
        os.environ.get('FRAMEWORK_RES'),
        '/system/framework/framework-res.apk',
        sdkbt('android.jar') and None,
    ]
    fw_res = next((p for p in fw_candidates if p and os.path.exists(p)), None)
    # Locate android.jar for javac & d8 (prefer SDK android.jar with resource symbols, or platform jar)
    android_jar_cands = [
        os.environ.get('ANDROID_JAR'),
        os.path.join(sdk, 'platforms/android-35/android.jar') if sdk else None,
        os.path.join(sdk, 'platforms/android-34/android.jar') if sdk else None,
        os.path.join(sdk, 'platforms/android-28/android.jar') if sdk else None,
        '/opt/android-sdk/platforms/android-35/android.jar',
    ]
    # Scan sdk/platforms if present
    if sdk and os.path.isdir(os.path.join(sdk, 'platforms')):
        for v in sorted(os.listdir(os.path.join(sdk, 'platforms')), reverse=True):
            android_jar_cands.append(os.path.join(sdk, 'platforms', v, 'android.jar'))
    android_jar = next((p for p in android_jar_cands if p and os.path.exists(p)), None)
    if not android_jar:
        raise RuntimeError('Cannot find android.jar. Set ANDROID_HOME or ANDROID_JAR environment variable.')

    if not fw_res:
        fw_res = android_jar

    # 1. aapt compile resources -> R.java & base apk
    print('[1/6] Compiling resources with aapt ...')
    run([aapt, 'package', '-f',
         '-M', os.path.join(APP, 'AndroidManifest.xml'),
         '-S', os.path.join(APP, 'res'),
         '-I', fw_res,
         '-J', os.path.join(BUILD, 'gen'),
         '-F', os.path.join(BUILD, 'res.apk')], env)

    # 2. javac
    print('[2/6] Compiling Java with javac ...')
    sources = []
    for sub in ('src',):
        base = os.path.join(APP, sub)
        for dp, _, fns in os.walk(base):
            for fn in fns:
                if fn.endswith('.java'):
                    sources.append(os.path.join(dp, fn))
    gen = os.path.join(BUILD, 'gen')
    for dp, _, fns in os.walk(gen):
        for fn in fns:
            if fn.endswith('.java'):
                sources.append(os.path.join(dp, fn))
    run([javac, '-source', '8', '-target', '8', '-encoding', 'UTF-8',
         '-classpath', android_jar, '-d', os.path.join(BUILD, 'classes')] + sources, env)

    # 3. d8 -> classes.dex
    print('[3/6] Converting to DEX with d8 ...')
    class_files = []
    for dp, _, fns in os.walk(os.path.join(BUILD, 'classes')):
        for fn in fns:
            if fn.endswith('.class'):
                class_files.append(os.path.join(dp, fn))
    d8_bin = sdkbt('d8')
    if d8_bin:
        run([d8_bin, '--min-api', '26', '--lib', android_jar, '--output', os.path.join(BUILD, 'dex')] + class_files, env)
    else:
        # Fallback to D8 main class inside d8.jar if installed via termux aapt/d8 package
        d8_jar = os.environ.get('D8_JAR', shutil.which('d8'))
        raise RuntimeError('d8 not found in ANDROID_HOME build-tools. Please install Android SDK build-tools.')

    # 4. Build zip archive
    print('[4/6] Packaging APK contents ...')
    # Copy native libs into lib/arm64-v8a (compile rootd.c if aarch64 Android target compiler exists; otherwise use prebuilt binary)
    native_rootd = os.path.join(ROOT, 'native', 'bin', 'rootd')
    prebuilt_busybox = os.path.join(ROOT, 'native', 'bin', 'busybox-aarch64')
    libs_dir = os.path.join(BUILD, 'lib/arm64-v8a')
    shutil.copy2(native_rootd, os.path.join(libs_dir, 'librootd.so'))
    os.chmod(os.path.join(libs_dir, 'librootd.so'), 0o755)
    if os.path.exists(prebuilt_busybox):
        shutil.copy2(prebuilt_busybox, os.path.join(libs_dir, 'libbusybox.so'))
        os.chmod(os.path.join(libs_dir, 'libbusybox.so'), 0o755)

    unsigned = os.path.join(BUILD, 'unsigned.apk')
    with zipfile.ZipFile(os.path.join(BUILD, 'res.apk'), 'r') as zin, zipfile.ZipFile(unsigned, 'w', zipfile.ZIP_DEFLATED) as zout:
        for item in zin.infolist():
            zout.writestr(item, zin.read(item.filename))
        zout.write(os.path.join(BUILD, 'dex/classes.dex'), 'classes.dex', compress_type=zipfile.ZIP_DEFLATED)
        for lib in os.listdir(libs_dir):
            zout.write(os.path.join(libs_dir, lib), f'lib/arm64-v8a/{lib}', compress_type=zipfile.ZIP_STORED)
        assets = os.path.join(APP, 'assets')
        for fn in sorted(os.listdir(assets)):
            full = os.path.join(assets, fn)
            if not os.path.isfile(full):
                continue
            ctype = zipfile.ZIP_STORED if fn in ('claude_bin', 'rootfs.tar.gz') else zipfile.ZIP_DEFLATED
            zout.write(full, f'assets/{fn}', compress_type=ctype)

    # 5. zipalign
    print('[5/6] Aligning with zipalign ...')
    aligned = os.path.join(BUILD, 'aligned.apk')
    try:
        run([zipalign, '-f', '-P', '16', '4', unsigned, aligned], env)
    except RuntimeError:
        run([zipalign, '-f', '-p', '4', unsigned, aligned], env)

    # 6. Sign
    print('[6/6] Signing with apksigner ...')
    ks = os.environ.get('KEYSTORE', os.path.join(ROOT, 'debug.keystore'))
    if not os.path.exists(ks):
        run([keytool, '-genkeypair', '-keystore', ks, '-storepass', 'phoneagent',
             '-alias', 'phoneagent', '-keypass', 'phoneagent', '-keyalg', 'RSA', '-keysize', '2048',
             '-validity', '10000', '-dname', 'CN=PhoneAgent'], env)
    apksigner = sdkbt('apksigner') or shutil.which('apksigner')
    out_dir = os.path.join(ROOT, 'dist')
    os.makedirs(out_dir, exist_ok=True)
    out_apk = os.path.join(out_dir, 'PhoneAgent.apk')
    run([apksigner, 'sign', '--ks', ks, '--ks-key-alias', 'phoneagent',
         '--ks-pass', 'pass:phoneagent', '--key-pass', 'pass:phoneagent',
         '--out', out_apk, aligned], env)
    print(f'Success: {out_apk}')


if __name__ == '__main__':
    main()
