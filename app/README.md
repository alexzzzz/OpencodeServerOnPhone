# Control app

Build with `pwsh -File build.ps1`. The APK is signed with `debug.keystore`; keep that key stable so updates install over each other.

The app does not call `su` itself — Android forbids `untrusted_app` from executing the root bridge. Instead an APatch module daemon at `/data/adb/modules/opencode-server/service.sh` runs as root and watches command files in the app's `filesDir`:

- `control` — app writes `start` or `stop`;
- `status` — daemon writes `running`, `starting` or `stopped`;
- `status.pid` — PID of the server process;
- `launch.sh` — app-generated command that execs the bundled musl loader and the downloaded ELF;
- `server.log` — server output.

The daemon restarts the server if it dies while the status is `running`. It binds `0.0.0.0:4096`, so the phone reaches it at `127.0.0.1:4096` and other machines over tailnet or LAN. The root daemon is required because OpenCode calls `getifaddrs()` for `/api/info` when bound to `0.0.0.0`, which is denied to an unprivileged app on Android 13.
