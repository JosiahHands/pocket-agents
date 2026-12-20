#!/bin/bash
# Runs inside the proot distro: installs the agent server (the `t3` CLI) and Claude Code.
# Prefers the server built from this fork's source (a GitHub release with a
# t3-*-linux-arm64.tar.gz asset), and falls back to the upstream T3 Code release.
set -euo pipefail

REPO="${POCKET_REPO:-JosiahHands/pocket-agents}"
BRANCH="${POCKET_BRANCH:-main}"
say() { printf '\n\033[1;35m==>\033[0m \033[1m%s\033[0m\n' "$*"; }

export DEBIAN_FRONTEND=noninteractive
if command -v apt-get >/dev/null 2>&1; then
  say "Installing base packages"
  apt-get update -y </dev/null
  apt-get install -y --no-install-recommends ca-certificates curl git tar gzip coreutils procps </dev/null
fi

installer="$(mktemp)"
curl -fsSL "https://raw.githubusercontent.com/${REPO}/${BRANCH}/scripts/install.sh" -o "$installer"

version="$(curl -fsSL "https://api.github.com/repos/${REPO}/releases?per_page=30" 2>/dev/null \
  | grep -o '"name": *"t3-[^"]*-linux-arm64\.tar\.gz"' \
  | head -n 1 \
  | sed -E 's/.*"t3-(.*)-linux-arm64\.tar\.gz"/\1/' || true)"

if [ -n "$version" ]; then
  say "Installing the Pocket Agents server ${version} (built from ${REPO})"
  T3CODE_VERSION="$version" \
    T3CODE_RELEASE_BASE_URL="https://github.com/${REPO}/releases/download" \
    sh "$installer" </dev/null
else
  say "No phone server build in ${REPO} yet; installing the upstream T3 Code server"
  sh "$installer" </dev/null
fi
rm -f "$installer"

if [ -z "${POCKET_SKIP_CLAUDE:-}" ] && ! command -v claude >/dev/null 2>&1 && [ ! -x "$HOME/.local/bin/claude" ]; then
  say "Installing Claude Code"
  curl -fsSL https://claude.ai/install.sh | bash || echo "Claude Code install failed; the app's Welcome page can retry it."
fi

grep -q '.local/bin' "$HOME/.profile" 2>/dev/null || echo 'export PATH="$HOME/.local/bin:$PATH"' >> "$HOME/.profile"
"$HOME/.local/bin/t3" --version
