# How existing OpenCode clients connect to the Phone server

Snapshot: 2026-11-30. Question from issue #3: with a Phone server at `http://<phone>:4096` and shared HTTP Basic auth `opencode` / `opencode`, how does each existing client point at it, where does it store the URL and credential, and which address should the app show when both a Tailscale name and a changing LAN IP reach the phone?

Every fact below is marked **[C]** confirmed by a primary source (official docs or official source code) or direct read-only observation, or **[S]** speculative / inferred where the source does not state it outright. The current line is OpenCode **V2**; V1 docs are still online and are labelled as such. V1 details are included because they still apply to anyone on the older CLI.

## TL;DR

| Client | Where the server URL lives | Where the credential lives | Exact connection action |
| --- | --- | --- | --- |
| Official Android app (`ai.opencode.mobilecode`) | Encrypted keychain, `noBackupFilesDir/keychain/saved-servers.bin` (list) and `saved-server.bin` (last used). The visible `files/documents/initialized-inbox-servers.json` holds only server **IDs**, not URLs. | Same encrypted keychain files; never in plaintext JSON. | App UI: **Enter a Server Manually** → Name / Server address / Username `opencode` / Password `opencode` → Connect. Or scan/paste an `opencode pair` link. |
| Desktop (V2 Electron) | Server picker / server-address field; older builds persisted a default in `opencode.settings`. Current V2 Electron source has **no** `defaultServerUrl` key; persistence of a remote URL is unconfirmed. | Current desktop sidecar keeps `{url, password}` in memory only. Remote-server credential persistence unconfirmed. | Paste the `opencode pair` link into the app's server address field, or scan its QR code. |
| CLI V2 | Per invocation: `opencode --server <url>`; no persisted server file documented. | `OPENCODE_PASSWORD` env var; username always `opencode`. | `OPENCODE_PASSWORD=opencode opencode --server http://<phone>:4096` |
| CLI V1 | Per invocation: `opencode attach <url>` / `opencode run --attach <url>`; no persisted server file documented. | `--password` / `--username`, defaulting to `OPENCODE_SERVER_PASSWORD` / `OPENCODE_SERVER_USERNAME` (default `opencode`). | `opencode attach http://<phone>:4096 --username opencode --password opencode` |

No native client needs extra configuration for Basic auth: it is built in. The username is always `opencode` and only the password varies. **[C]** CORS only matters for a web client served from a different origin; `opencode --server`, the desktop app and the mobile app are not such clients. **[C]**

## Precondition: the Phone server must be reachable and password-fixed

- V2 foreground server: `OPENCODE_PASSWORD=opencode opencode serve --hostname 0.0.0.0 --port 4096`. `serve` reads `OPENCODE_PASSWORD` and otherwise generates a new password on every start; `--hostname 0.0.0.0` is required to listen beyond localhost. **[C]** ([web docs](https://opencode.ai/docs/cli/web/))
- V2 managed service: `opencode service set hostname 0.0.0.0`, `opencode service set port 4096`, `opencode service set password opencode`, then `opencode service start`. `opencode service set password` applies only to the managed service, not to a foreground `serve`. **[C]** ([same docs](https://opencode.ai/docs/cli/web/))
- V1: `opencode serve` / `opencode web` enable Basic auth with `OPENCODE_SERVER_PASSWORD`; username defaults to `opencode` and can be overridden with `OPENCODE_SERVER_USERNAME`. **[C]** ([V1 CLI](https://opencode.ai/v1/docs/cli.md))
- Verify from another machine: `curl -u opencode:opencode http://<phone>:4096/api/info`. **[C]** ([web docs](https://opencode.ai/docs/cli/web/))

## 1. Official app on the phone

### 1.1 Where the URL and credential are stored — confirmed from source and observed on the device

- The app declares `savedServer = SharedKey.keychain<OpenCodeServer?>("saved-server", null)` (last used server) and `savedServers = SharedKey.keychain<List<OpenCodeServer>>("saved-servers", emptyList())` (recent first). `keychain` storage writes to `noBackupFilesDir/keychain/<id>.bin` using AES-256-GCM with Android Keystore alias `opencode-keychain-v1`. **[C]** ([ServerSharedKeys.kt](https://raw.githubusercontent.com/anomalyco/opencode-android/dev/server/src/main/kotlin/ai/opencode/server/ServerSharedKeys.kt), [Shared.kt](https://raw.githubusercontent.com/anomalyco/opencode-android/dev/core/src/main/kotlin/ai/opencode/core/sharing/Shared.kt))
- The serialized `OpenCodeServer` has fields `url`, `username`, `password`, `alternateURLs`, `name`, `headers` (`name`, `value`) and `preferredURLs`. It builds `Basic` auth as base64(`username:password`); a blank username becomes `opencode`. **[C]** ([OpenCodeServer.kt](https://raw.githubusercontent.com/anomalyco/opencode-android/dev/server/src/main/kotlin/ai/opencode/server/OpenCodeServer.kt))
- `initialized-inbox-servers.json` is `SharedKey.fileStorage<Set<String>>(...)` — a JSON array of **server persistence IDs**, not a URL/password store. A persistence ID is the username plus sorted candidate URLs joined with `|`. **[C]** ([SharedKeys.kt](https://raw.githubusercontent.com/anomalyco/opencode-android/dev/core/src/main/kotlin/ai/opencode/core/sharing/SharedKeys.kt), [OpenCodeServer.kt](https://raw.githubusercontent.com/anomalyco/opencode-android/dev/server/src/main/kotlin/ai/opencode/server/OpenCodeServer.kt))
- Read-only observation on the phone through `ssh phone`:
  - `files/documents/initialized-inbox-servers.json` contains `["opencode|https://84458d9308099da0.bdi4olqj4fcj.opentunnel.xyz","opencode|http://alex-pc:4096"]` — two `username|url` IDs, matching the persistence-ID format above. **[C]**
  - `files/documents/last-viewed-sessions.json` is keyed by the same IDs, so different addresses are different saved servers with separate session pointers. **[C]**
  - `no_backup/keychain/saved-server.bin` and `saved-servers.bin` contain only binary ciphertext (`strings` returns no URL or password). `files/datastore/app-storage.preferences_pb` has UI/experiment flags only, no server credential. **[C]**

Practical consequence: there is no plaintext file to edit for a URL or password. Change the address through the app UI or re-pair; do not try to patch the JSON on the device. **[S]** inference from the confirmed storage model, not a documented warning.

### 1.2 Exact steps to add the Phone server manually (confirmed from app source)

1. First run: welcome screen → **Scan Pairing Code** → **Other Ways to Connect** → **Enter a Server Address**. On an installed app: **Enter a Server Manually** on the connection screen, or drawer title → server picker → add server. **[C]** ([WelcomeView.kt](https://raw.githubusercontent.com/anomalyco/opencode-android/dev/feature/settings/src/main/kotlin/ai/opencode/feature/settings/onboarding/WelcomeView.kt), [AppView.kt](https://raw.githubusercontent.com/anomalyco/opencode-android/dev/app/src/main/kotlin/ai/opencode/app/AppView.kt), [AppFeature.kt](https://raw.githubusercontent.com/anomalyco/opencode-android/dev/app/src/main/kotlin/ai/opencode/app/AppFeature.kt))
2. In the **New Server** sheet fill, in order: **Name** (optional), **Server address** (placeholder `http://192.168.1.20:4096`), **Username** (`opencode`), **Password** (`opencode`), optional custom **Headers**, then **Connect** / **Save and connect**. **[C]** ([strings.xml](https://raw.githubusercontent.com/anomalyco/opencode-android/dev/app/src/main/res/values/strings.xml), [AppFeatureServers.kt](https://raw.githubusercontent.com/anomalyco/opencode-android/dev/app/src/main/kotlin/ai/opencode/app/AppFeatureServers.kt))
3. On success the app writes `saved-server`, prepends to `savedServers` and marks the install paired; deleting a server deletes its keychain entry. **[C]** ([AppFeatureServers.kt](https://raw.githubusercontent.com/anomalyco/opencode-android/dev/app/src/main/kotlin/ai/opencode/app/AppFeatureServers.kt))
4. Pasting an `opencode pair` link into **Server address** is detected and runs pairing instead of plain entry. **[C]** ([AppFeatureServers.kt](https://raw.githubusercontent.com/anomalyco/opencode-android/dev/app/src/main/kotlin/ai/opencode/app/AppFeatureServers.kt))

The app is documented as a remote for OpenCode running elsewhere, and the Android README mentions "Enter a Server Manually works too"; neither the mobile page nor the README documents hosting the server on the phone itself. **[C]** ([mobile page](https://opencode.ai/mobile), [opencode-android](https://github.com/anomalyco/opencode-android)). Whether a manually entered address of the phone's own server (for example a loopback address) resolves from the app process depends on how the phone-side server is hosted and was not verified. **[S]**

## 2. Desktop on another computer

- Official docs: "OpenCode Desktop can either start its own local server (default) or connect to a server URL you configured"; the server picker's **Default server** section has **Clear**, and a `server` section in `opencode.json(c)` or `OPENCODE_PORT` can also change the local server. **[C]** ([V1 troubleshooting](https://opencode.ai/docs/en/troubleshooting))
- The V2 web doc says scanning the `opencode pair` QR code from the app, or pasting the link into its server address field, connects the app the same way; sessions last 30 days and changing the server password signs everyone out. **[C]** ([web docs](https://opencode.ai/docs/cli/web/))
- The documented reset locations for desktop saved state are `opencode.settings` (desktop settings, including the default server URL) and `opencode.global.dat` / `opencode.workspace.*.dat` (UI state such as recent servers), under: macOS `~/Library/Application Support/ai.opencode.desktop/`, Linux `~/.config/ai.opencode.desktop/`, Windows `%APPDATA%\ai.opencode.desktop\`. Beta/dev builds use `ai.opencode.desktop.beta` / `.dev`. **[C]** ([V1 troubleshooting](https://opencode.ai/docs/en/troubleshooting))
- Source check on current `dev` (v2.4.3): `opencode.settings` is tab-indented JSON at `path.join(electron.app.getPath("userData"), "opencode.settings")`, with userData set to `app.getPath("appData")/ai.opencode.desktop`. Its current keys contain window/zoom/spellcheck/service settings but **no** `defaultServerUrl`. **[C]** ([store.ts](https://raw.githubusercontent.com/anomalyco/opencode/dev/packages/desktop/src/main/storage/store.ts), [keys.ts](https://raw.githubusercontent.com/anomalyco/opencode/dev/packages/desktop/src/main/storage/keys.ts), [configure.ts](https://raw.githubusercontent.com/anomalyco/opencode/dev/packages/desktop/src/main/lifecycle/configure.ts))
- The old Tauri build did persist `defaultServerUrl` in `opencode.settings.dat` via "Set current server as default" in the server picker. **[C]** ([commit 02b7eb5](https://github.com/anomalyco/opencode/commit/02b7eb59f))
- Current desktop sidecar credentials `{url, password}` live in memory; only the URL is sent to the renderer and the main process injects `Basic opencode:<password>`. **[C]** ([sidecar-credentials.ts](https://raw.githubusercontent.com/anomalyco/opencode/dev/packages/desktop/src/main/service/sidecar-credentials.ts))
- Therefore: for V2 desktop today, use the `opencode pair` flow (QR or pasted link) and do not rely on a hand-edited `opencode.settings` key; whether the remote URL survives a restart in the current Electron build is **unconfirmed** — the old key is gone and no replacement key appears in current source. **[S]**

## 3. CLI on other computers

- V2: `opencode --server http://<phone>:4096`. `OPENCODE_PASSWORD` sets the server password and also supplies the password to the client; other HTTP clients use Basic auth with the fixed username `opencode`. **[C]** ([web docs](https://opencode.ai/docs/cli/web/))
  ```bash
  OPENCODE_PASSWORD=opencode opencode --server http://<phone>:4096
  ```
- V1: `opencode attach http://<phone>:4096` and `opencode run --attach http://<phone>:4096` take `--password/-p` (default `OPENCODE_SERVER_PASSWORD`) and `--username/-u` (default `OPENCODE_SERVER_USERNAME`, otherwise `opencode`). **[C]** ([V1 CLI](https://opencode.ai/v1/docs/cli.md))
  ```bash
  opencode attach http://<phone>:4096 --username opencode --password opencode
  ```
- The server URL is an invocation argument in both lines; no persisted CLI server file appears in the docs. Absence of a storage key was not exhaustively proven. **[C]/[S]**
- When the server only listens on localhost, the official SSH alternative is `ssh -L 4096:127.0.0.1:4096 <host>` and then point the client at `http://localhost:4096`. **[C]** ([web docs](https://opencode.ai/docs/cli/web/))

## 4. How the app should present the address (Tailscale name + changing LAN IP)

Recommended presentation, in priority order:

1. **Show one stable canonical address first: the Tailscale name** (for example `http://<phone-name>.<tailnet>.ts.net:4096` or the phone's Tailscale IP). It survives Wi-Fi changes and works away from home. Keep the LAN address as a clearly labelled secondary address, not the primary one. **[S]** recommendation; the source gives no product wording, but the data model and routing behaviour below support it.
2. **Prefer a pairing link/QR over manual entry when both addresses must work.** The app's pairing payload is `{"code","urls","name"?}`; `opencode pair` emits a link per address. The app stores all listed addresses in `alternateURLs` / `preferredURLs`, races every candidate against `/api/info`, and uses the first that answers. Tailscale addresses (`100.64–127/8`, `fd7a:115c:a1e0::/48`, `*.ts.net`) are classified as Tailscale and preferred addresses get a 1.5 s head start; a network-path change reconnects. **[C]** ([OpenCodePairingLink.kt](https://raw.githubusercontent.com/anomalyco/opencode-android/dev/server/src/main/kotlin/ai/opencode/server/OpenCodePairingLink.kt), [OpenCodeServer.kt](https://raw.githubusercontent.com/anomalyco/opencode-android/dev/server/src/main/kotlin/ai/opencode/server/OpenCodeServer.kt), [NetworkPath.kt](https://raw.githubusercontent.com/anomalyco/opencode-android/dev/server/src/main/kotlin/ai/opencode/server/retry/NetworkPath.kt), [2026-11-06 changelog entry](https://raw.githubusercontent.com/anomalyco/opencode-android/dev/feature/settings/src/main/kotlin/ai/opencode/feature/settings/whatsnew/entries/2026-11-06-02-server-addresses.kt))
3. **Say explicitly that manual entry is single-address.** The New Server sheet has no alternate-address field; `beginNewServer()` sets `alternateURLs` and `preferredURLs` empty. A manual LAN entry therefore stops working when the IP changes and must be re-entered or replaced. **[C]** ([AppFeatureServers.kt](https://raw.githubusercontent.com/anomalyco/opencode-android/dev/app/src/main/kotlin/ai/opencode/app/AppFeatureServers.kt))
4. **Do not present the two addresses as two independent manually added servers.** A different URL produces a different persistence ID and therefore a different saved server and session pointer (observed on the device), which fragments session history. **[C]** observation plus the persistence-ID source above.
5. The working address chosen at runtime is kept in memory only (`ServerLinkStore.active` keyed by persistence ID); it is not persisted as a "last successful address". **[C]** ([ServerLink.kt](https://raw.githubusercontent.com/anomalyco/opencode-android/dev/server/src/main/kotlin/ai/opencode/server/ServerLink.kt))
6. No mDNS discovery code was found in the Android app; it relies on saved addresses and `ConnectivityManager` path monitoring. **[S]** absence inferred from a full file-tree scan.

Suggested UI copy: label the primary entry "Tailscale — always available", offer "Add another address" / pairing for the LAN address, and warn "LAN address changes between Wi-Fi networks; add it through pairing so the app can switch automatically." **[S]**

## Confirmed vs speculative summary

- **Confirmed:** app URL/credential storage model and field names; on-device files and their contents; manual-entry UI fields; multi-address pairing and racing behaviour; CLI flags and env vars for V2 and V1; desktop settings file locations and current source keys; Basic auth username rule.
- **Unconfirmed / speculative:** whether the current V2 Electron desktop persists a remote server URL across restarts; whether a phone-hosted server is reachable from the app via loopback; the exact wording to use in the Control app's UI; whether `opencode pair` on an Android-hosted server actually advertises both Tailscale and LAN addresses (that depends on the server's bind/hostname configuration).

## Sources

- https://opencode.ai/docs/cli/web/ — V2 serve, auth, pairing, CORS, SSH, ports
- https://opencode.ai/v1/docs/cli.md — V1 attach/run, credentials, env vars
- https://opencode.ai/docs/en/troubleshooting — desktop server URL and app data paths
- https://opencode.ai/mobile — official mobile app as remote client
- https://github.com/anomalyco/opencode-android — official Android client
- https://raw.githubusercontent.com/anomalyco/opencode-android/dev/core/src/main/kotlin/ai/opencode/core/sharing/SharedKeys.kt
- https://raw.githubusercontent.com/anomalyco/opencode-android/dev/core/src/main/kotlin/ai/opencode/core/sharing/Shared.kt
- https://raw.githubusercontent.com/anomalyco/opencode-android/dev/server/src/main/kotlin/ai/opencode/server/ServerSharedKeys.kt
- https://raw.githubusercontent.com/anomalyco/opencode-android/dev/server/src/main/kotlin/ai/opencode/server/OpenCodeServer.kt
- https://raw.githubusercontent.com/anomalyco/opencode-android/dev/server/src/main/kotlin/ai/opencode/server/OpenCodePairingLink.kt
- https://raw.githubusercontent.com/anomalyco/opencode-android/dev/server/src/main/kotlin/ai/opencode/server/ServerLink.kt
- https://raw.githubusercontent.com/anomalyco/opencode-android/dev/server/src/main/kotlin/ai/opencode/server/retry/NetworkPath.kt
- https://raw.githubusercontent.com/anomalyco/opencode-android/dev/app/src/main/kotlin/ai/opencode/app/AppView.kt
- https://raw.githubusercontent.com/anomalyco/opencode-android/dev/app/src/main/kotlin/ai/opencode/app/AppFeature.kt
- https://raw.githubusercontent.com/anomalyco/opencode-android/dev/app/src/main/kotlin/ai/opencode/app/AppFeatureServers.kt
- https://raw.githubusercontent.com/anomalyco/opencode-android/dev/app/src/main/res/values/strings.xml
- https://raw.githubusercontent.com/anomalyco/opencode-android/dev/feature/settings/src/main/kotlin/ai/opencode/feature/settings/onboarding/WelcomeView.kt
- https://raw.githubusercontent.com/anomalyco/opencode/dev/packages/desktop/src/main/storage/store.ts
- https://raw.githubusercontent.com/anomalyco/opencode/dev/packages/desktop/src/main/storage/keys.ts
- https://raw.githubusercontent.com/anomalyco/opencode/dev/packages/desktop/src/main/lifecycle/configure.ts
- https://raw.githubusercontent.com/anomalyco/opencode/dev/packages/desktop/src/main/service/sidecar-credentials.ts
- https://github.com/anomalyco/opencode/commit/02b7eb59f
