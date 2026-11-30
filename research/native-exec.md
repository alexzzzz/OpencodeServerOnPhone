# Can a plain Android app execute the official OpenCode ARM64 binary (API 30, no Termux/root)?

Research date: 2026-11-30. Device: Xiaomi M2101K7BNY, Android 11 / API 30, aarch64.
Scope of the ticket: a normal Android app, **no Termux, proot, Docker, root shell or other
root use**, must download the binary at first launch, keep it updated itself, and serve
`0.0.0.0:4096`.

Source policy: primary sources first (official Android/AOSP docs and policy files, official
Google Play policy, official OpenCode docs/issues/releases, and the repos that actually ship
Android executables: Termux and agnostic-apollo). Every claim carries a confidence mark:

- **CONFIRMED** — official doc/AOSP policy or a working project demonstrates it.
- **REPORTED** — credible first-party tracker/community repo evidence, not tested on this device.
- **SPECULATIVE** — inference or isolated report; needs an on-device test.

---

## Verdict (answer first)

**Technically possible, but not by "download the official binary and exec it".** Two
independent blockers must be solved, and only one of them is an Android problem:

1. **OS/exec blocker — solvable.** On `targetSdk >= 29` an app cannot `execve()` a file in
   its own `filesDir` (SELinux removed `execute_no_trans` on `app_data_file`, W^X). A binary
   baked into the APK as `jniLibs/arm64-v8a/libopencode.so` *is* executable from
   `nativeLibraryDir`, but that forbids first-launch download. The technique that satisfies
   both requirements is **`/system/bin/linker64 <absolute-path-to-downloaded-ELF>`**, which
   the AOSP linker supports from Android 10 and for which `untrusted_app_all` has an explicit
   SELinux allow rule. **CONFIRMED** on API 30. It is not Google-Play-compliant; it is fine
   for a sideloaded/F-Droid/own-store app.
2. **Payload blocker — the real hard part.** The premise in the ticket is wrong: the
   upstream `opencode-linux-arm64-musl` binary is **dynamically linked**, not statically
   linked. A direct ELF parse of `@opencode/cli-linux-arm64-musl@2.4.3` confirms `ET_EXEC`
   (non-PIE), `PT_INTERP=/lib/ld-musl-aarch64.so.1`, `DT_NEEDED` = `libstdc++.so.6` +
   `libc.musl-aarch64.so.1`. Making it run on Android requires
   a whole runtime bundle (Alpine musl loader + `libstdc++` (no `libgcc_s` in `DT_NEEDED`), a DNS `LD_PRELOAD`
   shim, TLS cert paths, and — for Bun-based v1 — an HTTP proxy working around broken
   io_uring). A plain Android app (`hi77x`/`MAXTOON23` `opencode-android`) execs a native ELF from `nativeLibraryDir` via `ProcessBuilder`, but it ships a **custom Bun build**, not the official artifact. **No evidence of the official artifact being executed from a plain app was found.**
   That part is **SPECULATIVE**.

**Recommendation:** for the stated requirements (first-launch download, app-managed
updates, no Play Store constraint) use the **linker64 exec of a downloaded, versioned
runtime bundle in `filesDir`**. Updates are then an atomic directory swap — the cleanest
update story of any option. Treat the OpenCode runtime bundle as the main engineering
work, not the exec mechanism. If Google Play distribution is a requirement, the
requirements are mutually exclusive: the only Play-compliant options bake the binary into
an APK (updates only through Play) and cannot do a first-launch download from your own
server.

### Sub-question verdicts

| Sub-question | Verdict |
|---|---|
| `execve()` from `filesDir`, `targetSdk >= 29`, API 30 | **CONFIRMED blocked** by SELinux (`execute_no_trans` removed from `app_data_file`); `chmod 700` does not help. |
| `execve()` from `nativeLibraryDir`, any untrusted app | **CONFIRMED works** (`apk_data_file` is `rx_file_perms` for all `appdomain`); requires shipping the file in the APK named `*.so`. |
| `untrusted_app_27` via `targetSdk <= 28` | **CONFIRMED** execution from `filesDir` works, but **not Play-viable in 2026** (Play requires `targetSdk >= 36` from 2026-08-31). |
| Download at runtime and exec via `/system/bin/linker64` | **CONFIRMED** works on Android >= 10 for `untrusted_app*`; not Play-compliant; static binaries do **not** work with it. |
| Runtime download via Play on-demand feature module | **REPORTED**: lands in `filesDir/splitcompat` (`app_data_file`, exec denied) until the system installs the split to `/data/app`; unreliable/immediate exec not guaranteed. |
| Runtime download of a carrier APK + exec from its `nativeLibraryDir` | **LIKELY** (policy allows cross-app native-lib exec); needs `REQUEST_INSTALL_PACKAGES` and install UI; Play-noncompliant. |
| `dlopen()` of a downloaded `.so` from `filesDir` | **CONFIRMED** possible (execute permission retained) but requires a shared library with a callable entry point — not the official CLI. |
| `memfd_create` + `execveat` | **LIKELY blocked** for `untrusted_app_*`, but no explicit AOSP rule was found — treat as **SPECULATIVE**. |
| Official musl ARM64 binary "statically linked" | **CONFIRMED false** — dynamic, `PT_INTERP=/lib/ld-musl-aarch64.so.1`. |
| Keep server alive on Android 11 | **CONFIRMED mechanism**: FGS + wake lock + battery-exemption request. Child is untracked by ActivityManager and normally survives backgrounding. |
| Bind `0.0.0.0:4096` | **CONFIRMED** allowed with `INTERNET`; 4096 > 1024; LAN access implicit at `targetSdk 30`. |
| Official Android artifact / static ARM64 build | **CONFIRMED absent**: only glibc/musl ARM64 tarballs in v1.19.6 and v2.4.3; PR #60903 (native Android) is open draft. |
| Official artifact exe'd from a plain app | **SPECULATIVE**: only a custom-Bun community APK does this; no primary report for the official ELF. |

---

## 1. Why `filesDir` exec fails and `nativeLibraryDir` exec works

The definitive maintainer-grade write-up, with direct AOSP commits and policy files, is
`agnostic-apollo/Android-Docs`, *App Data File Execute Restrictions* (see Sources). Key
verbatim facts:

- Two SELinux file permissions matter: `execute` (needed by `dlopen()` / `mmap(PROT_EXEC)`)
  and `execute_no_trans` (needed by `execve()`, i.e. `ProcessBuilder`/`Runtime.exec`).
- AOSP commit `0dd738d8` removed `execute_no_trans` on `app_data_file` from `untrusted_app*`
  for `targetSdkVersion >= 29`, keeping `execute`. Bug `b/112357170`.
- The official Android 10 behaviour-change doc states: *"Untrusted apps that target Android
  10 cannot invoke `execve()` directly on files within the app's home directory."* It also
  explicitly preserves `dlopen()`: *"this change does not remove the ability to load
  executable code through other mechanisms ... functionality like `dlopen()` on files in an
  app's home directory continues to work."*
- The backward-compatibility domains keep both permissions: `untrusted_app_25`
  (`targetSdk <= 25`) and `untrusted_app_27` (`targetSdk 26-28`). Policy:
  `allow untrusted_app_27 app_data_file:file execute_no_trans;`
  and `neverallow { all_untrusted_apps -untrusted_app_25 -untrusted_app_27 -runas_app }
  { app_data_file privapp_data_file }:file execute_no_trans;`.
- Native libraries extracted at install time to `ApplicationInfo.nativeLibraryDir`
  (`/data/app/<pkg>/lib/<arch>`) carry `apk_data_file`, and `app.te` grants
  `allow appdomain apk_data_file:file rx_file_perms;`. `rx_file_perms` includes both
  `execute` and `execute_no_trans`. Files are `rwxr-xr-x`, owned by `system`, so W^X is
  satisfied. **Other apps' native libraries are executable too**, regardless of signing
  key or `sharedUserId`. The build tooling only packages files whose names end in `.so`
  (a build convention, not a verified installer check); use
  `jniLibs/arm64-v8a/libopencode.so` with `extractNativeLibs=true` /
  `useLegacyPackaging=true`. With `extractNativeLibs=false` there is **no extracted file
  path to exec** — the libraries load straight from the APK.
- The "Play Core on-demand feature module" route is *not* immediate: modules first land in
  `/data/data/<pkg>/files/splitcompat` with `app_data_file`, and exec is denied until the
  system installs the split under `/data/app` (which can be delayed and needs an app
  restart). Official Play docs confirm SplitCompat "emulates" installation and that module
  native code should be loaded via ReLinker. **REPORTED**, not a clean first-launch path.
- `memfd_create` + `execveat` / `mmap(PROT_EXEC)` from a memfd: **LIKELY blocked** for
  untrusted apps (the memfd would carry an app-domain type lacking `execute_no_trans`), but
  no explicit AOSP rule for memfd exec was found — **SPECULATIVE**, do not rely on it. What
  *is* confirmed is that `mmap(PROT_EXEC)` from an ordinary `filesDir` file is preserved.

A rooted device could patch SELinux (`supolicy --live "allow untrusted_app app_data_file
file execute_no_trans"`) — but the ticket forbids root use, so this is out of scope.
Device note: if APatch has left SELinux **permissive** (`getenforce` → `Permissive`), the
denial is logged but allowed and a direct `execve()` from `filesDir` would succeed even at
`targetSdk 30`. That is a device state, not an app capability; verify with `getenforce` and
do not design around it. **SPECULATIVE** for this specific phone.

## 2. The mechanism that satisfies first-launch download: system linker exec

Android 10 added support for invoking the dynamic linker directly with an executable path:

```sh
/system/bin/linker64 /data/data/<pkg>/files/opencode serve --hostname 0.0.0.0 --port 4096
```

Why it works: SELinux sees only `/system/bin/linker64` (context `system_linker_exec`) being
executed, not the `app_data_file`. AOSP evidence: bionic commit
`8f639a40966c630c64166d2657da3ee641303194` (`linker/linker_main.cpp`, Android 10) and
sepolicy commit `9ea8c0701d162ec40d30b079778723d908e0edca`, which added
`allow untrusted_app_all system_linker_exec:file execute_no_trans;` (the Chrome Crashpad
exemption). That policy is present in the Android 10.0.0_r1 tag, so it applies to all
Android >= 10 devices. **CONFIRMED.**

Important limitations (from the `termux-exec` technical docs, which implement this at
production scale):

- **Statically linked binaries will not work** through the linker; the linker needs a
  dynamic ELF. The official musl artifact is dynamic, so it fits this constraint — but its
  musl loader and libraries still have to be present and findable (see §3).
- The linker needs an **absolute path** to the ELF.
- `/proc/self/exe` and `/proc/<pid>/comm` report `linker64`, not the target program. Apps
  that inspect their own executable path must be patched or given the real path via an
  environment variable.
- Programs calling the raw `execve()` syscall (rather than the libc `exec*` wrappers) need
  patching; a plain Kotlin app calling `ProcessBuilder` is unaffected because it invokes
  `/system/bin/linker64` directly.
- **Not Google Play compliant** (see §5). Fine for sideload/F-Droid/own distribution.

Alternative with a similar effect: download a **carrier APK** whose entire payload is the
binary as `libopencode.so` in its `jniLibs`, install it with `PackageInstaller`, then exec
the ELF from that installed APK's `nativeLibraryDir`. Because `apk_data_file` is executable
by any `appdomain`, cross-app exec works and direct `execve()` (not the linker trick) can be
used, including for static binaries. Discover the path via
`PackageManager.getApplicationInfo(...).nativeLibraryDir`. **LIKELY**, not proven for this
exact flow; requires the `REQUEST_INSTALL_PACKAGES` permission and an install-consent UI,
and is likewise Play-noncompliant.

### Update story

| Distribution | First-launch download | App-managed updates | Play compliant |
|---|---|---|---|
| Binary baked in APK (`libopencode.so`) | No | No — only via a new APK release | Yes |
| Play on-demand feature module carrying the binary | Yes, from Play | Only via a new Play release; immediate exec unreliable | Yes |
| Carrier APK installed at runtime | Yes, from your server | Yes — install a new carrier APK version | No |
| **linker64 exec of a downloaded bundle in `filesDir`** | **Yes** | **Yes — replace/swap a versioned directory** | **No** |

The recommended linker64 path makes updates trivial: the app downloads a versioned bundle
(`opencode` ELF + musl loader + libs + shims + proxy implementation), verifies it, unpacks
it to `filesDir/runtimes/<version>/`, and points the supervisor at the new path. There is
no need to rewrite installed native libraries or reinstall an APK.

## 3. The real blocker: the official binary is not a drop-in ELF

**CONFIRMED by direct ELF parsing:** the `@opencode/cli-linux-arm64-musl@2.4.3` ELF is
`ET_EXEC` (non-PIE), AArch64, with `PT_INTERP=/lib/ld-musl-aarch64.so.1` and exactly two
`DT_NEEDED` entries: `libstdc++.so.6` and `libc.musl-aarch64.so.1` (no `libgcc_s.so.1`).
The glibc artifact (`opencode-linux-arm64`) does not run on Android as shipped. **CONFIRMED.**

**Version note:** `https://opencode.ai/update/api/latest` reports **2.4.3** as current (v2,
Node.js), while GitHub `/releases/latest` still returns `v1.19.6`; `/releases/tags/v2.4.3`
exists and is not marked prerelease. Both v1.19.6 and v2.4.3 ship only
`opencode-linux-arm64.tar.gz` and `opencode-linux-arm64-musl.tar.gz` — **no Android
artifact, no static binary** in either. Upstream PR #60903 ("native Android support") is
open **draft**, not merged, and relies on locally built `libopentui.so`/PTY. **CONFIRMED.**

To run the v1 (Bun-based) artifact on Android, the `opencode-termux-musl` project has to:

1. download Alpine's musl loader and musl-compiled `libstdc++`;
2. `patchelf --set-interpreter` to the installed musl loader;
3. build/load `libresolvefix.so`, an `LD_PRELOAD` shim that redirects `/etc/resolv.conf`
   reads and forwards `getaddrinfo()` to bionic's resolver (Android's `netd`) — musl's raw
   UDP DNS to port 53 does not work on Android;
4. run a local HTTP proxy on `127.0.0.1:8080` and set `HTTP_PROXY`/`HTTPS_PROXY`, because
   Bun's io_uring-based networking is unavailable/broken on Android and all outbound
   connections otherwise fail; `NO_PROXY=localhost,127.0.0.1` for local models;
5. set TLS CA cert paths, `TERM`, `OPENCODE_EXPERIMENTAL_DISABLE_FILEWATCHER=true` (v1),
   `OPENCODE_DISABLE_TUI_AUDIO=1`;
6. accept that the PTY helper is degraded/missing.

**Evidence quality per item:**

- **DNS shim: REPORTED** (community README only; no independent upstream confirmation).
- **io_uring: partly overstated.** A community README says Bun's io_uring is broken on
  Android; Bun's own issue #785 says older releases depended on it more heavily but not
  anymore. What **is CONFIRMED** is a related seccomp problem: `bun#30766` reproduces
  `close_range` → `SIGSYS` → exit 159 on Android 11 (kernel 4.9.227); the `bun#39775`
  fix PR was closed unmerged. Treat "io_uring fails" as REPORTED and "seccomp SIGSYS"
  as CONFIRMED. {95%}
- **Watcher: partly outdated.** The old "`@parcel/watcher` is x86_64-only" claim is
  contradicted by upstream #47612 (`@parcel/watcher@2.6.0` ships
  `@parcel/watcher-android-arm64`). For **v1**, `OPENCODE_EXPERIMENTAL_DISABLE_FILEWATCHER`
  is officially documented. For **v2**, issue #53417 says the real gates are
  `OPENCODE_FILEWATCHER_DISABLE` / `OPENCODE_DISABLE_FILEWATCHER` — the v1 name is **not
  confirmed** for v2.
- **PTY: CONFIRMED** — upstream #56456: the musl ARM64 server bundles a glibc
  `librust_pty`, `dlopen` fails, `POST /api/pty` returns 500.
- **TUI audio / TLS CA paths: REPORTED** — set by community wrappers, no matching env
  gate found in official v1.19.6/v2.4.3 sources.

All of this is **REPORTED** from Termux on Android 17 (Pixel 10); none of it was verified
on Android 11 or in a plain app. Two extra consequences for the plain-app design:

- The proxy in that project is a **Python script from Termux**. A plain app has no Python:
  the proxy must be reimplemented in Kotlin/Java or shipped as another downloaded native
  binary. This is new integration work, not a copy-paste step. **CONFIRMED** inference from
  the project requirements.
- Running a *musl-linked* ELF through bionic's `/system/bin/linker64` (or through the musl
  loader invoked via linker64) has no published precedent. Symbol/TLS/auxv differences may
  break it. **SPECULATIVE** — the first on-device test must be exactly this: invoke the
  downloaded musl loader via linker64, then the binary, with `LD_LIBRARY_PATH` pointing at
  the downloaded libs.

OpenCode v2 (Node.js based) is a different target: a newer community port
(`DEAD1nsane/opencode2-termux-musl`) runs v2.0.30 natively on Termux with patchelf + proxy,
but DNS still breaks — Node/c-ares does raw UDP DNS and `libresolvefix.so` does not help.
Upstream #47612 remains open asking for `android` in npm's OS list. Official docs describe
`opencode serve --hostname 0.0.0.0 --port 4096`, `OPENCODE_PASSWORD` (v2; v1 uses
`OPENCODE_SERVER_PASSWORD`), and `opencode pair`. Target **v2.4.3** — v1 docs point to v2
as latest — but decide v1 vs v2 explicitly before building the bundle: the porting work
differs. **REPORTED.**

## 4. Keeping the server alive and binding the port

- **Foreground service**: declare `FOREGROUND_SERVICE`, create a notification channel
  (API 26+), call `startForeground()` within ~5 s. FGS puts the process in the visible
  importance tier. Background-FGS-start restrictions and mandatory FGS *types* apply only
  to `targetSdk >= 31` / `>= 34` respectively, so they do not apply at `targetSdk 30`.
  **CONFIRMED.** Note the Play FGS policy if distribution via Play is ever attempted.
- **Wake lock**: `PARTIAL_WAKE_LOCK` keeps the CPU on with the screen off; release it on
  stop. Battery-optimization exemption
  (`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`) is the documented mechanism and is
  likely necessary for overnight uptime on MIUI. **CONFIRMED** mechanism, **LIKELY**
  necessary. This is a **one-time user action** the app must request.
- **Child survival**: a forked native child is not tracked by ActivityManager and normally
  survives the app being backgrounded. Force-stop of the package kills it; broken
  stdout/stderr pipes can SIGPIPE it, so redirect output to a file. On Android 12+ the
  phantom-process killer is a separate problem (not API 30). **LIKELY.**
- **Port**: `INTERNET` is sufficient; 4096 > 1024 so no `CAP_NET_BIND_SERVICE` issue; local
  network access is implicit up to `targetSdk 36` (`ACCESS_LOCAL_NETWORK` is only required
  from API 37 / Android 17). **CONFIRMED.** One isolated 2012 report claims binding only
  worked inside the ephemeral port range; treat as a low-confidence test item.

## 5. Distribution constraint (the reason this is not a Play app)

Official Play policy (verbatim): *"An app distributed via Google Play may not modify,
replace, or update itself using any method other than Google Play's update mechanism.
Likewise, an app may not download executable code (such as dex, JAR, .so files) from a
source other than Google Play."* The policy also lists *"Apps that install other apps on a
device without the user's prior consent"* as a violation. **CONFIRMED.** Also, since
2026-08-31 new apps and updates must target Android 16 / API 36 (extension to 2026-11-01),
so the `targetSdk <= 28` trick is not available on Play in 2026. **CONFIRMED.**

Therefore the first-launch-download + self-update design described here is for a
**sideloaded / F-Droid / own-store app**. This is a product decision the map must make.

## 6. Concrete recommended mechanism

1. Distribute the app outside Play. Keep `targetSdk` modern (30 is fine on the target
   device; 36 if wider compatibility is wanted — linker64 does not depend on target SDK).
2. At first launch, download a signed, versioned runtime bundle from the app's own server:
   the musl-linked `opencode` ELF, the Alpine musl loader + `libstdc++`/`libgcc_s`, the DNS
   shim (if v1), and a Kotlin/Java implementation of the local proxy (if v1).
3. Unpack to `filesDir/runtimes/<version>/`; keep an atomic pointer to the active version.
   Updates = download new version, verify, switch pointer, restart child. No APK install.
4. Start a foreground service; acquire a `PARTIAL_WAKE_LOCK`; request battery-exemption
   once (user action).
5. Launch with `ProcessBuilder("/system/bin/linker64", "<abs>/opencode", "serve",
   "--hostname", "0.0.0.0", "--port", "4096")`, with environment
   `LD_LIBRARY_PATH=<bundle>/lib`, `OPENCODE_PASSWORD=<secret>` (v2; v1 uses
   `OPENCODE_SERVER_PASSWORD`), `OPENCODE_EXPERIMENTAL_DISABLE_FILEWATCHER=true` (v1 only),
   TLS cert paths, and proxy env
   vars. Redirect stdout/stderr to a file; supervise via `Process.isAlive()` and restart.
6. Expose LAN/tailnet access with `INTERNET` only; clients use
   `opencode --server http://<phone-ip>:4096` or the web UI + `opencode pair`.

### On-device tests required before committing to this design

1. `getenforce` — is SELinux actually permissive on this APatch install? If yes, direct
   exec from `filesDir` may work and the linker trick is unnecessary (but fragile).
2. `/system/bin/linker64 <abs path to downloaded official musl ELF> --version` — does the
   bionic linker load a musl-linked binary at all?
3. Same via the Alpine musl loader with `LD_LIBRARY_PATH` set — confirm DNS/TLS/proxy.
4. `opencode serve --hostname 0.0.0.0 --port 4096` reachable from a LAN peer and over
   Tailscale; process survives screen-off and app backgrounding for a full night.
5. Confirm which OpenCode version (v1 Bun or v2 Node) the map targets; the runtime bundle
   differs substantially.

## Sources

**Android / AOSP / Google Play (official)**

1. https://developer.android.com/about/versions/10/behavior-changes-10#execute-permission
2. https://issuetracker.google.com/issues/128554619 (b/112357170)
3. https://cs.android.com/android/_/android/platform/system/sepolicy/+/0dd738d810532eb41ad8d90520156212ce756648
4. https://cs.android.com/android/_/android/platform/bionic/+/8f639a40966c630c64166d2657da3ee641303194
5. https://android.googlesource.com/platform/system/sepolicy/+/9ea8c0701d162ec40d30b079778723d908e0edca
5a. https://android.googlesource.com/platform/system/sepolicy/+/android-11.0.0_r1/public/app.te (`allow appdomain apk_data_file:file rx_file_perms;`)
5b. https://android.googlesource.com/platform/system/sepolicy/+/android-11.0.0_r1/public/global_macros (`x_file_perms` includes `execute` + `execute_no_trans`)
6. https://developer.android.com/reference/android/content/pm/ApplicationInfo#nativeLibraryDir
7. https://developer.android.com/guide/topics/manifest/application-element#extractNativeLibs
8. https://developer.android.com/develop/background-work/services/fgs
9. https://developer.android.com/training/monitoring-device-state/doze-standby
10. https://developer.android.com/privacy-and-security/local-network-permission
11. https://support.google.com/googleplay/android-developer/answer/9888379?hl=en
12. https://support.google.com/googleplay/android-developer/answer/11926878?hl=en
13. https://developer.android.com/guide/playcore/feature-delivery/on-demand

**Maintainer-grade Android exec documentation (AOSP-linked)**

14. https://github.com/agnostic-apollo/Android-Docs/blob/master/site/pages/en/projects/docs/apps/processes/app-data-file-execute-restrictions.md
15. https://github.com/termux/termux-exec-package/blob/master/site/pages/en/projects/docs/technical/index.md
16. https://github.com/termux/termux-exec-package/commit/2fe477505c28efb96c61d1a750cc84fdff68c35d
17. https://github.com/termux/termux-packages/wiki/Termux-and-Android-10
18. https://github.com/agnostic-apollo/TaskerAppFactory (working POC for APK-native-lib exec)

**OpenCode**

19. https://opencode.ai/docs/cli/web/ and https://opencode.ai/v2/docs/cli/web/ (`serve`, auth, `service`, ports)
20. https://github.com/DEAD1nsane/opencode-termux-musl (community port, Android 17; archived)
21. https://api.github.com/repos/anomalyco/opencode/releases/latest (v1.19.6) and https://api.github.com/repos/anomalyco/opencode/releases/tags/v2.4.3
22. https://opencode.ai/update/api/latest (reports current version 2.4.3)
23. https://registry.npmjs.org/@opencode/cli (no `android-arm64` optional package)
24. https://github.com/anomalyco/opencode/issues/47612 (Android npm target request, open)
25. https://github.com/anomalyco/opencode/pull/60903 (native Android support, open draft)
26. https://github.com/anomalyco/opencode/issues/56456 (PTY glibc `librust_pty` failure)
27. https://github.com/oven-sh/bun/issues/30766 (seccomp `close_range` SIGSYS on Android 11)
28. https://github.com/hi77x/opencode-android and https://github.com/MAXTOON23/opencode-android (plain app, custom Bun ELF from `nativeLibraryDir`)
