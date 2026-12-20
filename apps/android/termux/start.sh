#!/data/data/com.termux/files/usr/bin/bash
# Started by the Pocket Agents app through Termux's RUN_COMMAND. Runs the agent server in the
# foreground of this Termux task so Termux keeps it (and its wake lock) alive.
APP_HOME="$HOME/.pocket-agents"
# shellcheck disable=SC1091
[ -f "$APP_HOME/config" ] && . "$APP_HOME/config"
DISTRO="${DISTRO:-ubuntu}"
PORT="${1:-3773}"
LOG="$APP_HOME/server.log"

if curl -s -o /dev/null --max-time 2 "http://127.0.0.1:${PORT}/"; then
  echo "Server already running on port ${PORT}."
  exit 0
fi

# Keep the log from growing forever.
[ -f "$LOG" ] && [ "$(stat -c %s "$LOG" 2>/dev/null || echo 0)" -gt 5000000 ] && mv -f "$LOG" "$LOG.1"

termux-wake-lock 2>/dev/null || true
echo "$$" > "$APP_HOME/proot.pid"
echo "[$(date '+%F %T')] starting on 127.0.0.1:${PORT} in ${DISTRO}" >> "$LOG"
exec proot-distro login "$DISTRO" --shared-tmp -- /bin/bash -lc \
  "echo \$\$ > /tmp/pocket-agents-server.pid; export T3CODE_NO_BROWSER=1; exec \"\$HOME/.local/bin/t3\" serve --host 127.0.0.1 --port ${PORT}" \
  >> "$LOG" 2>&1
