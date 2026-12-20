# Pocket Agents

**Run coding agents on your Android phone.** Pocket Agents puts the full T3 Code experience
(Claude Code, Codex, OpenCode and more in one fast interface) on a Pixel, with the agents running
on the phone itself rather than on a computer you control remotely.

> **Unofficial.** Pocket Agents is an unofficial fork based on the
> [T3 Code](https://github.com/pingdotgg/t3code) source code. It is not affiliated with,
> endorsed by, or maintained by T3 Tools, Inc. See [TRADEMARK.md](TRADEMARK.md).

## How it works

The upstream desktop app is the T3 web client plus a local server it starts for you. Pocket
Agents does the same thing on Android:

| Piece | Where it runs | What it is |
| --- | --- | --- |
| **Agent server** (`t3`) | Ubuntu in [proot-distro](https://github.com/termux/proot-distro), inside [Termux](https://termux.dev) | The unchanged T3 Code server, built for linux-arm64 from this repo by [`pocket-server.yml`](.github/workflows/pocket-server.yml) |
| **Agents** | Same Ubuntu | Claude Code, Codex, etc., installed and signed in like on any Linux box |
| **App** ([`apps/android`](apps/android)) | Android | A small native shell around the T3 web client: it starts the server through Termux, pairs itself, and handles the keyboard, back button, file uploads, microphone, downloads and links |

Everything else (threads, diffs, worktrees, terminal, settings) is the T3 Code web UI, unchanged.

## Install on your Pixel

1. **Install Termux** from [F-Droid](https://f-droid.org/packages/com.termux/) or
   [GitHub releases](https://github.com/termux/termux-app/releases). The Play Store build lacks
   the command API the app uses.
2. **Run the installer in Termux** (one time, takes a few minutes):

   ```bash
   curl -fsSL https://raw.githubusercontent.com/JosiahHands/pocket-agents/main/apps/android/termux/install.sh | bash
   ```

   It installs `proot-distro` and Ubuntu (it reuses an existing `ubuntu` distro), the agent server
   and Claude Code, and turns on `allow-external-apps` so the app can start the server.
3. **Install the app:** download `PocketAgents.apk` from the
   [latest Android release](https://github.com/JosiahHands/pocket-agents/releases/tag/android-latest) and open it.
4. **Open Pocket Agents.** Allow it to run commands in Termux. It starts the server, pairs, and
   opens the UI. Then sign in to an agent from the Welcome page, or run
   `proot-distro login ubuntu -- claude` in Termux.

### Keep agents alive in the background

Android 12+ kills "phantom" child processes, which long agent runs are made of. On Android 14+
turn on **Settings → System → Developer options → Disable child process restrictions**. On
Android 12–13, run once from a computer with adb:

```bash
adb shell "settings put global settings_enable_monitor_phantom_procs false"
```

Also set Termux's battery usage to **Unrestricted**.

### Everyday use

- Long-press the app icon for **Server and pairing**, **Pair again** and **Restart the agent server**.
- The server log is at `~/.pocket-agents/server.log` in Termux. To start or stop it by hand, run
  `~/.pocket-agents/start.sh` and `~/.pocket-agents/stop.sh`.
- **Server address** in the app points it at a T3 server on another machine (LAN or Tailscale)
  instead. Paste a link from `t3 pair` there.

## Build it yourself

- **APK:** `cd apps/android && gradle assembleRelease` (JDK 17, Android SDK 35). CI builds it on
  every change and publishes it to the `android-latest` release, signed with the key in the
  `POCKET_KEYSTORE_B64` and `POCKET_KEYSTORE_PASSWORD` secrets.
- **Phone server:** run the *Phone server (linux-arm64)* workflow. It builds the `t3` CLI archive
  from this repo's source on an arm64 runner, with the web client rebranded by
  [`apps/android/scripts/rebrand-web.sh`](apps/android/scripts/rebrand-web.sh), and publishes a
  `v<version>-pocket.<n>` release. The Termux installer picks the newest one automatically and
  falls back to the upstream release if there is none.

## Staying in sync with upstream

Fork-specific code lives in `apps/android/`, the two `pocket-*.yml` workflows and this README.
Upstream's own workflows (which target its private runners and deploys) are removed. Branding is
applied at build time, so the rest of the tree matches upstream and merges cleanly.

## License

MIT, as upstream; see [LICENSE](LICENSE). The license covers the source code only, not T3 Tools'
trademarks; see [TRADEMARK.md](TRADEMARK.md).
