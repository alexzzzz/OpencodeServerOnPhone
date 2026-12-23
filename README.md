# OpenCode Server on Phone

An Android control app that runs an [OpenCode](https://opencode.ai) server on a
rooted phone and keeps it reachable from other devices over Tailscale or the
local network.

This is a personal tool built for one specific phone and setup. It is published
as a reference, not as a plug-and-play app: the server address and credentials
are constants in `MainActivity.java`, and the root side must be installed by
hand.

## What it does

- **Start and stop** the Phone server from a single screen and see whether it is
  running.
- **Show connection details** — the server address and credentials are on
  screen, with a button that copies them to the clipboard.
- **Update the server binary** — checks the latest OpenCode CLI version,
  downloads the official `opencode-linux-arm64-musl` release, verifies its
  SHA-256 checksum, and keeps one previous version for rollback.
- **Keep running in the background** — runs as a foreground service and
  restarts the server if it exits while it should be running.

## How it works

The app never calls `su`. On a rooted Android phone an unprivileged app cannot
run the root bridge directly, so a small daemon installed as an APatch module at
`/data/adb/modules/opencode-server/service.sh` runs as root and watches command
files in the app's private storage.

The daemon starts the downloaded OpenCode ELF through the bundled musl loader
and restarts it if it dies. The server listens on `0.0.0.0:4096`. Root is
required because OpenCode calls `getifaddrs()` for `/api/info` when bound to
`0.0.0.0`, and Android 13 denies that call to unprivileged apps.

The file contract between the app and the daemon is described in
[`app/README.md`](app/README.md).

## Requirements

- An arm64 Android phone with root (developed on Android 13 with APatch).
- The root daemon from `app/service.sh` installed at
  `/data/adb/modules/opencode-server/service.sh`.
- For building: PowerShell 7, a JDK with `javac`, and Android SDK build-tools
  36.0.0 plus platform `android-33`.

## Build

```
pwsh -File app/build.ps1
```

The script uses the Android SDK directly (`aapt2`, `javac`, `d8`, `zipalign`,
`apksigner`) and writes `app/phone-server.apk`. The APK is signed with the
bundled `app/debug.keystore`; keep that key stable so new builds install over
the previous ones.

## Install

```
adb install -r app/phone-server.apk
```

On first launch the app asks to disable battery optimizations for itself. On
Xiaomi phones also enable autostart and lock the app in the recent apps list,
otherwise Android may stop the server in the background.

Before using it on another phone, change the address and credential constants
at the top of `app/src/com/alexz/phoneserver/MainActivity.java`.

## Project layout

- `app/` — the Android control app: Java sources, resources, bundled arm64 musl
  libs, build script and the root daemon `service.sh`.
- `GLOSSARY.md` — terms used in the project.
- `AGENTS.md` — notes for coding agents working on the repository.

## License

WTFPL v2 — see [`LICENSE`](LICENSE).
