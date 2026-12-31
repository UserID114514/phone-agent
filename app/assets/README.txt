Large offline assets `claude_bin` (334MB official linux-arm64 binary) and `rootfs.tar.gz` (~69MB Debian rootfs)
are NOT stored in git history (exceeds GitHub 100MB per-file limit). Build them via:
  python3 scripts/prepare_payload.py
