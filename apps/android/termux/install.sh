#!/data/data/com.termux/files/usr/bin/bash
# Pocket Agents: one-time setup, run inside Termux.
#
#   curl -fsSL https://raw.githubusercontent.com/JosiahHands/pocket-agents/main/apps/android/termux/install.sh | bash
#
# Environment:
#   POCKET_REPO          GitHub repo to install from (default: JosiahHands/pocket-agents)
#   POCKET_BRANCH        branch for the helper scripts (default: main)
#   POCKET_DISTRO        proot-distro alias the server runs in (default: ubuntu)
#   POCKET_SKIP_CLAUDE=1 don't install Claude Code inside the distro
set -euo pipefail

REPO="${POCKET_REPO:-JosiahHands/pocket-agents}"
BRANCH="${POCKET_BRANCH:-main}"
DISTRO="${POCKET_DISTRO:-ubuntu}"
APP_HOME="$HOME/.pocket-agents"
RAW="https://raw.githubusercontent.com/${REPO}/${BRANCH}"

say() { printf '\n\033[1;35m==>\033[0m \033[1m%s\033[0m\n' "$*"; }
fail() { printf '\033[1;31merror:\033[0m %s\n' "$*" >&2; exit 1; }

[ -d /data/data/com.termux/files/usr ] || fail "run this inside Termux, not inside a proot distro."

say "Installing Termux packages"
pkg install -y proot-distro curl termux-tools

say "Letting the Pocket Agents app start commands in Termux"
mkdir -p "$HOME/.termux"
props="$HOME/.termux/termux.properties"
touch "$props"
if grep -Eq '^[[:space:]]*#?[[:space:]]*allow-external-apps' "$props"; then
  sed -i -E 's/^[[:space:]]*#?[[:space:]]*allow-external-apps.*/allow-external-apps = true/' "$props"
else
  printf '\nallow-external-apps = true\n' >> "$props"
fi
termux-reload-settings >/dev/null 2>&1 || true

if proot-distro login "$DISTRO" -- true >/dev/null 2>&1; then
  say "Using the existing '$DISTRO' distro"
else
  say "Installing the '$DISTRO' distro (one time, a few minutes)"
  proot-distro install "$DISTRO"
fi

say "Installing helper scripts into $APP_HOME"
mkdir -p "$APP_HOME"
for script in start.sh pair.sh stop.sh server-install.sh; do
  curl -fsSL "$RAW/apps/android/termux/$script" -o "$APP_HOME/$script"
  chmod 700 "$APP_HOME/$script"
done
cat > "$APP_HOME/config" <<CONFIG
DISTRO=$DISTRO
REPO=$REPO
CONFIG

say "Installing the agent server inside '$DISTRO'"
# The distro can't see Termux's home, so the script goes in on stdin.
proot-distro login "$DISTRO" --shared-tmp -- env \
  POCKET_REPO="$REPO" POCKET_BRANCH="$BRANCH" POCKET_SKIP_CLAUDE="${POCKET_SKIP_CLAUDE:-}" \
  /bin/bash -s < "$APP_HOME/server-install.sh"

cat <<DONE

$(printf '\033[1;32m')All set.$(printf '\033[0m')

  1. Open the Pocket Agents app. It starts the server and pairs itself.
  2. Sign in to an agent once: in the app's Welcome page tap "Set up", or run
       proot-distro login $DISTRO -- claude
  3. Android 12+ may kill long-running agents. If threads die in the background, turn on
     Developer options > "Disable child process restrictions" (see the README).

Server log: $APP_HOME/server.log
DONE
