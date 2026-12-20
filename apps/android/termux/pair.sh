#!/data/data/com.termux/files/usr/bin/bash
# Prints a fresh one-time pairing credential as JSON; the app reads it from Termux's result.
APP_HOME="$HOME/.pocket-agents"
# shellcheck disable=SC1091
[ -f "$APP_HOME/config" ] && . "$APP_HOME/config"
DISTRO="${DISTRO:-ubuntu}"
PORT="${1:-3773}"
exec proot-distro login "$DISTRO" --shared-tmp -- /bin/bash -lc \
  "\"\$HOME/.local/bin/t3\" auth pairing create --json --label 'Pocket Agents app' --ttl 10m --base-url http://127.0.0.1:${PORT}"
