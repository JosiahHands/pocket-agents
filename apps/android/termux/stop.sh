#!/data/data/com.termux/files/usr/bin/bash
# Stops the server that start.sh launched, by the PIDs it recorded (never by name).
APP_HOME="$HOME/.pocket-agents"
# shellcheck disable=SC1091
[ -f "$APP_HOME/config" ] && . "$APP_HOME/config"
DISTRO="${DISTRO:-ubuntu}"

proot-distro login "$DISTRO" --shared-tmp -- /bin/bash -c \
  'pid="$(cat /tmp/pocket-agents-server.pid 2>/dev/null)"; [ -n "$pid" ] && kill "$pid" 2>/dev/null; rm -f /tmp/pocket-agents-server.pid' || true

if [ -f "$APP_HOME/proot.pid" ]; then
  pid="$(cat "$APP_HOME/proot.pid")"
  for _ in 1 2 3 4 5 6 7 8 9 10; do
    kill -0 "$pid" 2>/dev/null || break
    sleep 1
  done
  kill "$pid" 2>/dev/null || true
  rm -f "$APP_HOME/proot.pid"
fi
termux-wake-unlock 2>/dev/null || true
echo "[$(date '+%F %T')] stopped" >> "$APP_HOME/server.log"
echo "Stopped."
