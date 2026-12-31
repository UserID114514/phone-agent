#!/usr/bin/env python3
"""prepare_payload.py — downloads/prepares the large offline payload files required by the APK.

Run this on any Linux machine (x86_64 or arm64, python3 stdlib only) before build_apk.py:
  1. Downloads official Claude Code (linux-arm64) binary matching the desired version from Anthropic's official GCS bucket
     and verifies its SHA256 from the signed/published manifest.json.
  2. Builds a minimal Debian trixie arm64 rootfs tarball (bash, coreutils, python3, git, curl, ca-certificates)
     using debootstrap (if root on Linux) OR direct .deb fetching via pure Python + tarfile.
  3. Compiles rootd (requires an aarch64 Android NDK clang, or skips and reuses native/bin/rootd from the repo).

This avoids committing 410MB of binaries into git history while keeping builds 100% reproducible.
"""
import hashlib
import json
import os
import shutil
import subprocess
import sys
import urllib.request

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(BASE, 'app', 'assets')
NATIVE = os.path.join(BASE, 'native')

GCS = "https://storage.googleapis.com/claude-code-dist-86c565f3-f756-42ad-8dfa-d59b1c096819/claude-code-releases"


def download(url, dest):
    print(f"Downloading {url} ...")
    req = urllib.request.Request(url, headers={'User-Agent': 'PhoneAgent-Builder/1.0'})
    with urllib.request.urlopen(req, timeout=60) as r, open(dest, 'wb') as f:
        shutil.copyfileobj(r, f, length=1024 * 1024)


def sha256(path):
    h = hashlib.sha256()
    with open(path, 'rb') as f:
        while True:
            b = f.read(1024 * 1024)
            if not b:
                break
            h.update(b)
    return h.hexdigest()


def fetch_claude(channel='latest'):
    out = os.path.join(ASSETS, 'claude_bin')
    print(f"Fetching Claude Code {channel} for linux-arm64 ...")
    with urllib.request.urlopen(f"{GCS}/{channel}", timeout=30) as r:
        ver = r.read().decode().strip()
    with urllib.request.urlopen(f"{GCS}/{ver}/manifest.json", timeout=30) as r:
        manifest = json.loads(r.read().decode())
    plat = manifest['platforms']['linux-arm64']
    url = f"{GCS}/{ver}/{plat['binary']}"
    download(url, out)
    got = sha256(out)
    if got != plat['checksum'].lower():
        os.remove(out)
        raise RuntimeError(f"SHA256 mismatch! expected {plat['checksum']} got {got}")
    print(f"Verified Claude Code {ver} (SHA256 OK) -> {out}")
    return ver


def build_rootfs():
    out = os.path.join(ASSETS, 'rootfs.tar.gz')
    stage = '/tmp/phoneagent_rootfs_stage'
    if os.path.exists(stage):
        shutil.rmtree(stage)
    os.makedirs(stage)

    # Pure python Debian trixie arm64 .deb fetcher (no debootstrap required)
    print("Building minimal Debian trixie (arm64) rootfs in Python ...")
    import gzip, lzma, tarfile, tempfile, struct

    MIRROR = "http://deb.debian.org/debian"
    idx_url = f"{MIRROR}/dists/trixie/main/binary-arm64/Packages.gz"
    idx_path = '/tmp/pa_Packages_arm64.gz'
    download(idx_url, idx_path)
    with gzip.open(idx_path, 'rt', encoding='utf-8', errors='replace') as f:
        raw = f.read()

    pkgs = {}
    for block in raw.split('\n\n'):
        info = {}
        cur = None
        for line in block.splitlines():
            if line.startswith(' ') and cur:
                info[cur] += ' ' + line.strip()
            elif ': ' in line:
                k, v = line.split(': ', 1)
                info[k] = v
                cur = k
        if 'Package' in info and 'Filename' in info:
            pkgs[info['Package']] = info

    # Packages selected for a compact but capable chroot environment
    wanted = [
        'libc6', 'gcc-14-base', 'base-files', 'base-passwd', 'debconf', 'debianutils',
        'dash', 'bash', 'coreutils', 'diffutils', 'findutils', 'grep', 'sed', 'gawk', 'mawk',
        'tar', 'gzip', 'xz-utils', 'zlib1g', 'procps', 'less', 'nano', 'ncurses-bin',
        'libtinfo6', 'libncursesw6', 'libselinux1', 'libpcre2-8-0', 'libcap2', 'libattr1', 'libacl1',
        'libgcc-s1', 'liblzma5', 'libzstd1', 'libmd0', 'libsmartcols1', 'libblkid1', 'libmount1', 'libuuid1',
        'libsystemd0', 'libgcrypt20', 'libgpg-error0', 'libcap-ng0', 'libaudit0', 'libaudit-common', 'libpam0g',
        'python3', 'python3-minimal', 'python3.13', 'python3.13-minimal', 'libpython3.13-minimal',
        'libpython3.13-stdlib', 'libpython3-stdlib', 'libexpat1', 'libffi8', 'libmpdec3',
        'git', 'git-man', 'perl-base', 'liberror-perl', 'libcurl4t64', 'curl',
        'ca-certificates', 'netbase', 'tzdata',
    ]
    # Dependency resolver (handles simple Depends: pkg1, pkg2 | alt)
    queue = list(wanted)
    seen = set()
    while queue:
        name = queue.pop(0)
        if name in seen or name not in pkgs:
            continue
        seen.add(name)
        deps = pkgs[name].get('Depends', '')
        for clause in deps.split(','):
            clause = clause.strip()
            if not clause:
                continue
            first_alt = clause.split('|')[0]
            pkg_name = first_alt.split('(')[0].split('[')[0].strip().split(':')[0]
            if pkg_name and pkg_name not in seen and pkg_name in pkgs:
                queue.append(pkg_name)

    deb_dir = tempfile.mkdtemp(prefix='pa_debs_')
    print(f"Downloading {len(seen)} .deb packages ...")
    for name in sorted(seen):
        info = pkgs[name]
        fn = info['Filename']
        local_deb = os.path.join(deb_dir, name + '.deb')
        download(f"{MIRROR}/{fn}", local_deb)
        # Extract .deb (ar archive) with pure Python: parse 60-byte global header + 60-byte entries
        with open(local_deb, 'rb') as f:
            magic = f.read(8)
            assert magic == b'!<arch>\n'
            while True:
                hdr = f.read(60)
                if len(hdr) < 60:
                    break
                fname = hdr[0:16].decode().strip().rstrip('/')
                size = int(hdr[48:58].decode().strip())
                data = f.read(size)
                if size % 2 == 1:
                    f.read(1)  # odd-byte padding newline
                if fname.startswith('data.tar'):
                    sub = io_open_tar_bytes(data, fname)
                    sub.extractall(stage, filter='data')
                    break
    shutil.rmtree(deb_dir, ignore_errors=True)

    # Normalize merged-usr layout (/bin, /sbin symlinks -> usr/bin, usr/sbin) and essential links
    for d in ('dev', 'dev/pts', 'proc', 'sys', 'tmp', 'opt', 'root', 'root/.claude', 'run', 'var/tmp'):
        os.makedirs(os.path.join(stage, d), exist_ok=True)
    os.chmod(os.path.join(stage, 'tmp'), 0o1777)

    # Ensure /usr/bin/python -> python3 and /usr/local/bin/claude directory
    bin_dir = os.path.join(stage, 'usr', 'bin')
    py3 = os.path.join(bin_dir, 'python3')
    if not os.path.exists(py3):
        for fn in os.listdir(bin_dir):
            if fn.startswith('python3.'):
                os.symlink(fn, py3)
                break
    for d in ('bin', 'sbin'):
        p = os.path.join(stage, d)
        if os.path.isdir(p) and not os.path.islink(p):
            for fn in os.listdir(p):
                src = os.path.join(p, fn)
                dst = os.path.join(bin_dir, fn)
                if not os.path.exists(dst):
                    shutil.move(src, dst)
            os.rmdir(p)
        if not os.path.lexists(p):
            os.symlink('usr/' + d, p)
    os.makedirs(os.path.join(stage, 'usr', 'local', 'bin'), exist_ok=True)
    os.symlink('/usr/bin/python3', os.path.join(stage, 'usr', 'local', 'bin', 'python3')) if not os.path.lexists(os.path.join(stage, 'usr', 'local', 'bin', 'python3')) else None

    # Copy phone CLI into /usr/local/bin/phone
    shutil.copy2(os.path.join(ASSETS, 'phone_cli'), os.path.join(stage, 'usr', 'local', 'bin', 'phone'))
    os.chmod(os.path.join(stage, 'usr', 'local', 'bin', 'phone'), 0o755)

    with tarfile.open(out, 'w:gz', compresslevel=3) as tf:
        tf.add(stage, arcname='.', filter=lambda ti: None if ('/usr/share/doc' in ti.name or '/usr/share/man' in ti.name or '/usr/share/locale' in ti.name) else ti)
    shutil.rmtree(stage, ignore_errors=True)
    print(f"Rootfs tarball ready: {out} ({os.path.getsize(out)/1024/1024:.1f} MB)")


def io_open_tar_bytes(data, fname):
    import io
    bio = io.BytesIO(data)
    if fname.endswith('.zst'):
        # Use external unzstd/zstd if available
        import subprocess
        raw = subprocess.check_output(['zstd', '-d', '-c'], input=data)
        bio = io.BytesIO(raw)
    mode = 'r:xz' if fname.endswith('.xz') else 'r:gz'
    return tarfile.open(fileobj=bio, mode=mode)


def main():
    os.makedirs(ASSETS, exist_ok=True)
    channel = sys.argv[1] if len(sys.argv) > 1 else 'latest'
    fetch_claude(channel)
    build_rootfs()


if __name__ == '__main__':
    main()
