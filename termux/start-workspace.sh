#!/data/data/com.termux/files/usr/bin/bash
# Start the local workspace alongside the existing llama.cpp model router.
set -eu
HERE="$(CDPATH='' cd -- "$(dirname -- "$0")" && pwd)"
command -v python3 >/dev/null || { echo 'Install Python in Termux: pkg install python'; exit 1; }
umask 077
mkdir -p "$HOME/lc-workspace"
exec python3 "$HERE/workspace_server.py"
