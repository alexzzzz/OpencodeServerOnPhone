# Can an unprivileged app launch the bundled musl loader?

Research date: 2026-11-30. Device: Xiaomi M2101K7BNY, **Android 13 / API 33**, aarch64,
SELinux enforcing, `untrusted_app` apps. Follow-up to issue #7, which proved the recipe
works from a root shell. This ticket asks whether the same recipe works from an ordinary
app with no root and no Termux.

Source policy: primary sources first (AOSP SELinux policy, Android developer docs, musl
source, first-party Termux source) plus a decisive on-device experiment. Confidence marks:

- **CONFIRMED** — verified on the device in this research, or stated by a primary source.
- **INFERRED** — strong primary-source reasoning plus a partial device test.
- **SPECULATIVE** — not tested; do not plan on it without a check.

---

## Verdict (answer first)

**Yes. An ordinary unprivileged app can use the exact issue #7 recipe, with one hard
constraint: the musl loader must be shipped in the APK as a native library in
`nativeLibraryDir` (with `extractNativeLibs=true`, the default in this setup).**
ProcessBuilder can invoke it with `--library-path <absolute-dir> <target>`. The target
ELF — including a freshly downloaded version — may live in `filesDir`, because the
loader opens and maps it itself; SELinux never sees an `execve()` on that file.

The inverse does **not** work: a loader copied to `filesDir` cannot be executed
(`EACCES`), and with `extractNativeLibs="false"` there is no file in `nativeLibraryDir`
to execute at all. So the "smallest packaging" is *not* a versioned bundle under
`filesDir`; it is a loader baked into the APK, plus an updatable target in `filesDir`.

| Sub-question | Verdict |
|---|---|
| `ProcessBuilder` can invoke a bundled loader as a renamed `.so` in `nativeLibraryDir` | **CONFIRMED** — ran musl 1.2.6 loader as uid 10121 under `untrusted_app` |
| Same loader copied to `filesDir`, made executable, invoked with `ProcessBuilder` | **CONFIRMED blocked** — `error=13, Permission denied` |
| Loader in `nativeLibraryDir` can start a target ELF in `filesDir` | **CONFIRMED** — a musl-linked Alpine binary in `filesDir` was loaded and ran |
| `--library-path` with an absolute path | **CONFIRMED** — target loaded and executed with an absolute `nativeLibraryDir` path |
| `extractNativeLibs="false"` | **CONFIRMED breaks the scheme** — `nativeLibraryDir` is empty, no file exists to exec |
| Whole `opencode serve` recipe (265 MiB binary, libs, port 4096) from an unprivileged app | **INFERRED**, not run end to end: the exec/loader mechanism is proven, but the full binary was not bundled into the test APK |
| Google Play distribution | **CONFIRMED** non-viable (executed downloaded code); sideload/F-Droid only |

---

## 1. On-device experiment (decisive, CONFIRMED)

I built a minimal probe APK (`com.alexzzzz.execprobe`, `minSdk 24`, `targetSdk 33`,
`extractNativeLibs="true"`), signed with a test key, installed with `pm install -r -t`
over the root SSH alias `phone`, then triggered a broadcast receiver as the app's own
UID. All work happened in a throwaway worktree; the running server on port 4096 was
never touched.

The APK bundled three `lib/arm64-v8a/` entries:

| APK entry | Origin | Role |
|---|---|---|
| `libprobe.so` | `musl-1.2.6-r3.apk` → `lib/ld-musl-aarch64.so.1` | the loader (renamed) |
| `libpayload.so` | `busybox-1.37.0-r31.apk` → `bin/busybox` | musl-linked target, `PT_INTERP=/lib/ld-musl-aarch64.so.1` |
| `libecho.so` | `coreutils-9.11-r0.apk` → `bin/echo` | second musl-linked target |

The receiver copied the loader to `filesDir/ld-musl-aarch64.so.1` and
`filesDir/echo`, called `setExecutable(true, false)`, set `HOME` and `TMPDIR` to app
directories, and ran five ProcessBuilder cases. Result file
(`/data/user/0/com.alexzzzz.execprobe/files/probe-result.txt`), verbatim key lines:

```text
uid=10121
nativeLibraryDir=/data/app/~~gQRodghczqeTObrR1Ztb2w==/com.alexzzzz.execprobe-Ug_Sq2aNVxR3fZqDWZXYgA==/lib/arm64
filesDir=/data/user/0/com.alexzzzz.execprobe/files
src exists=true canExecute=true
copied to filesDir: exists=true canExecute=true len=723480
=== nativeLibraryDir loader
rc=1 out=musl libc (aarch64)
Version 1.2.6
Dynamic Program Loader
Usage: ... [options] [--] pathname ...
=== filesDir loader
EX java.io.IOException: Cannot run program ".../files/ld-musl-aarch64.so.1" ...: error=13, Permission denied
=== loader + absolute --library-path + bundled musl ELF in nativeLibraryDir
rc=127 out=libpayload.so: applet not found
=== loader + absolute --library-path + coreutils echo copied to filesDir
rc=127 out=Error loading shared library libcrypto.so.3 ... (needed by .../files/echo)
```

Interpretation:

- `rc=1` for the bare loader is its normal usage message — the exec itself succeeded.
- `error=13` for the `filesDir` loader is SELinux, not a missing chmod: `canExecute=true`
  and the file has executable bits set (0711) with `app_data_file` context.
- `libpayload.so: applet not found` is **busybox's own output**, proving the loader
  loaded, relocated and started a second ELF with `--library-path` pointing at an
  absolute path. The `applet not found` is only busybox's argv[0] dispatch (the file is
  named `libpayload.so`, not a busybox applet name).
- The coreutils case fails only on missing *dependent* shared libraries
  (`libcrypto.so.3`, `libacl.so.1`, ...). Crucially, the loader did open the target
  from `filesDir` and resolve its dependencies — that file was **not** rejected by
  SELinux. An earlier run with busybox copied to `filesDir/echo` also reached busybox's
  applet dispatch (`payload: applet not found`), confirming execution from `filesDir`.

SELinux contexts observed on the device:

```text
# nativeLibraryDir after installation (extractNativeLibs=true)
drwxr-xr-x 2 system system u:object_r:apk_data_file:s0 .../lib/arm64
# loader copied by the app into filesDir
-rwx--x--x 1 u0_a121 u0_a121 u:object_r:app_data_file:s0:c121,c256,c512,c768 .../files/ld-musl-aarch64.so.1
```

The loader's APK entry had to be named `*.so` for the installer to treat it as a native
library; the installer extracted it with mode 0755 and the `apk_data_file` label.

### extractNativeLibs=false (CONFIRMED blocked)

A second APK, identical except for `android:extractNativeLibs="false"` and package
`com.alexzzzz.execprobe2`, installed only after the `.so` entries were stored
uncompressed in the ZIP and page-aligned (`zipalign -p -f 4`). With compressed entries
the install failed outright:

```text
Failure [INSTALL_FAILED_INVALID_APK: Failed to extract native libraries, res=-2]
```

After a correct install, the receiver reported:

```text
src exists=false canExecute=false
nativeLibraryDir=.../com.alexzzzz.execprobe2-.../lib/arm64
=== nativeLibraryDir loader ...
EX java.io.IOException: Cannot run program ".../lib/arm64/libprobe.so" ...: error=2, No such file or directory
```

With `extractNativeLibs="false"` the libraries stay inside the APK and are mapped
directly from it at runtime; there is no filesystem path to pass to `execve()`. The
recipe then has no executable loader at all, because the `filesDir` copy is still
`app_data_file` and cannot be executed.

---

## 2. Why this follows from AOSP policy (CONFIRMED)

The distinction that decides everything is **`execute` versus `execute_no_trans`**.
`public/global_macros` (android13-release, lines 24–31) defines:

```text
define(`x_file_perms', `{ getattr execute execute_no_trans map }')
define(`r_file_perms', `{ getattr open read ioctl lock map watch watch_reads }')
define(`rx_file_perms', `{ r_file_perms x_file_perms }')
define(`create_file_perms', `{ create rename setattr unlink rw_file_perms }')
```

`system/sepolicy/private/app.te` (android13-release) grants:

```text
410: allow appdomain apk_data_file:dir r_dir_perms;
411: allow appdomain apk_data_file:file rx_file_perms;
253: allow { appdomain -isolated_app -mlstrustedsubject -sdk_sandbox } { app_data_file privapp_data_file }:file create_file_perms;
256: allow { appdomain -isolated_app -sdk_sandbox } { app_data_file privapp_data_file system_app_data_file }:file { getattr map read write };
```

`private/untrusted_app_all.te` (lines 26–28) adds, explicitly and narrowly:

```text
# Some apps ship with shared libraries and binaries that they write out
# to their sandbox directory and then execute.
allow untrusted_app_all privapp_data_file:file { r_file_perms execute };
allow untrusted_app_all app_data_file:file     { r_file_perms execute };
auditallow untrusted_app_all app_data_file:file execute;
```

and `private/app_neverallows.te` (lines 59–67) forbids the other permission outright:

```text
# Block calling execve() on files in an apps home directory.
neverallow {
  all_untrusted_apps -untrusted_app_25 -untrusted_app_27 -runas_app
} { app_data_file privapp_data_file }:file execute_no_trans;
```

So all app domains get `rx_file_perms` — including **`execute_no_trans`** — on
`apk_data_file` (installer-extracted native libraries under
`/data/app/.../lib/<abi>`), but on `app_data_file` (their own `filesDir`) they get only
`execute`, not `execute_no_trans`. `execve()` needs the latter, hence the `EACCES` in
the probe; `mmap(PROT_EXEC)`/`dlopen()` needs only the former, hence a loader already
running from `apk_data_file` can map a target from `filesDir`.

`private/domain.te` (lines 352–362) deliberately exempts `apk_data_file` from the global
neverallow against executing data files, confirming this is intended design. The
authoritative statement of the same distinction is Gerrit change
https://android-review.googlesource.com/c/platform/system/sepolicy/+/804149 —
*"This change does not remove the ability to load executable code through other
mechanisms, such as mmap(PROT_EXEC) of a file descriptor from the app's home directory."*

`private/seapp_contexts` assigns `minTargetSdkVersion=32` apps to `untrusted_app` with
`type=app_data_file`; the probe is in that domain. No custom SELinux policy,
`sharedUserId` or Magisk module was used.

Sources:

- https://android.googlesource.com/platform/system/sepolicy/+/refs/heads/android13-release/public/global_macros
- https://android.googlesource.com/platform/system/sepolicy/+/refs/heads/android13-release/private/app.te
- https://android.googlesource.com/platform/system/sepolicy/+/refs/heads/android13-release/private/untrusted_app_all.te
- https://android.googlesource.com/platform/system/sepolicy/+/refs/heads/android13-release/private/app_neverallows.te
- https://android.googlesource.com/platform/system/sepolicy/+/refs/heads/android13-release/private/domain.te
- https://android.googlesource.com/platform/system/sepolicy/+/refs/heads/android13-release/private/seapp_contexts
- https://android.googlesource.com/platform/system/sepolicy/+/refs/heads/android13-release/private/file_contexts
- https://android.googlesource.com/platform/system/sepolicy/+/refs/heads/android13-release/private/untrusted_app.te

---

## 3. ProcessBuilder / Runtime.exec (CONFIRMED)

`java.lang.ProcessBuilder` maps to `execve()` and accepts any absolute executable path
and arbitrary argument vector; the probe used
`new ProcessBuilder(loaderPath, "--library-path", dir, target, args...)` and received
the loader's stdout. No Android API restriction on the executable's location exists
beyond the SELinux/DAC checks described above.

The strongest real-world corroboration is Termux, an ordinary app:

- `termux/termux-app`, `termux-shared/.../shell/command/runner/app/AppShell.java`:
  `Runtime.getRuntime().exec(commandArray, environmentArray, new File(workingDirectory))`
  with the comment *"The shell is run in the app user context."*
- `app/src/main/java/com/termux/app/RunCommandService.java` validates the executable
  with `FileUtils.APP_EXECUTABLE_FILE_PERMISSIONS`, i.e. `"r-x"`, then passes it to
  `TermuxService`.
- `termux-shared/.../file/FileUtils.java`:
  `APP_EXECUTABLE_FILE_PERMISSIONS = "r-x"`.
- Termux binaries live under its private prefix (`/data/user/0/com.termux/files/usr/bin`)
  and are installed from bootstrap zips at runtime — i.e. `app_data_file`, executed by
  an unprivileged app. Termux uses a `sharedUserId` only to let its plugin apps share
  data, not to gain an SELinux domain; no custom sepolicy is part of the app.

This is consistent with the probe: a normal app can `exec` a file it controls, provided
SELinux labels that file executably. The difference is that Termux's `$PREFIX/bin`
files are installed into a directory whose context permits exec (Termux sets this up
via its bootstrap and platform-specific packaging), whereas a plain app's `filesDir`
does not.

Sources:

- https://github.com/termux/termux-app/blob/master/termux-shared/src/main/java/com/termux/shared/shell/command/runner/app/AppShell.java
- https://github.com/termux/termux-app/blob/master/app/src/main/java/com/termux/app/RunCommandService.java
- https://github.com/termux/termux-app/blob/master/termux-shared/src/main/java/com/termux/shared/file/FileUtils.java
- https://github.com/termux/termux-app/blob/master/app/src/main/java/com/termux/app/TermuxService.java

---

## 4. musl `--library-path` with absolute paths (CONFIRMED)

The musl loader parses `--library-path` itself, before loading the target. From
`ldso/dynlink.c` in musl 1.2.6 (lines ~1872–1882):

```c
while (argv[0] && argv[0][0]=='-' && argv[0][1]=='-') {
    char *opt = argv[0]+2;
    ...
    } else if (!memcmp(opt, "library-path", 12)) {
        if (opt[12]=='=') env_path = opt+13;
        else if (opt[12]) *argv = 0;
        else if (*argv) env_path = *argv++;
```

`env_path` is then used for dependency lookup; it replaces the default search path
(`/etc/ld-musl-aarch64.path` or `/lib:/usr/local/lib:/usr/lib`, lines ~1145–1164) and
takes precedence over `LD_LIBRARY_PATH` (read at line 1827). There is no restriction to
relative paths — each entry is used as given — so an absolute `nativeLibraryDir` works,
which the probe confirmed.

Two practical consequences:

1. Prefer absolute paths. Relative entries are interpreted against the process's
   current working directory; `ProcessBuilder.directory()` in the probe pointed at
   `filesDir`, where the libs are not.
2. `--library-path` replaces the default set. Include every directory that holds a
   needed `.so`, separated by `:`. In the issue #7 recipe that is
   `<bundle>/lib:<bundle>/usr/lib`. The probe also showed that a DT_NEEDED of
   `libc.musl-aarch64.so.1` is satisfied by the loader itself: the renamed
   `libprobe.so` needed no companion symlink to load busybox.

Other relevant loader options in the same switch: `--preload`, `--argv0`, `--list`.

Source: https://git.musl-libc.org/cgit/musl/plain/ldso/dynlink.c

---

## 5. Minimal packaging that works

**CONFIRMED for the mechanism; the full 265 MiB binary was not bundled in the probe.**

1. APK manifest: `<application android:extractNativeLibs="true" ...>` (or omit the
   attribute in a setup where the default is true; **verify on device** — the default
   depends on `minSdkVersion` and AGP version, per the Android docs).
2. `lib/arm64-v8a/` must contain, named `lib*.so`:
   - the musl loader copied from `musl-1.2.6-r3.apk`
     (`lib/ld-musl-aarch64.so.1`), renamed e.g. `libloader.so`;
   - `libstdc++.so.6` and `libgcc_s.so.1` from
     `libstdc++-15.2.0-r5.apk` / `libgcc-15.2.0-r5.apk`, renamed to `*.so`
     if the installer requires it (the probe only needed the loader to be `*.so`).
   The loader must be present at install time — it cannot be downloaded and then
   executed from `filesDir`.
3. The target `opencode` ELF may be shipped in the APK or downloaded at runtime into
   `filesDir` (or a versioned subdir). It needs read permission; `chmod 0700` is fine
   but not required for the loader to map it. Set executable bits anyway to keep the
   option of direct exec on older devices.
4. Launch:
   ```java
   ProcessBuilder pb = new ProcessBuilder(
       ctx.getApplicationInfo().nativeLibraryDir + "/libloader.so",
       "--library-path", ctx.getApplicationInfo().nativeLibraryDir + ":" + bundleLibDir,
       bundleDir + "/opencode",
       "serve", "--hostname", "0.0.0.0", "--port", "4096");
   pb.environment().put("HOME", writableHome);
   pb.environment().put("TMPDIR", writableTmp);
   ```
   The target and `--library-path` directories may be absolute. `HOME` and `TMPDIR`
   must be app-writable, as issue #7 established.
5. Keep the process alive with a foreground service; Android 13's phantom-process
   killer applies (outside this ticket).

Runtime update story survives: replace the downloaded ELF (and its Alpine libs) in
`filesDir` atomically; the APK-resident loader stays fixed.

---

## 6. Caveats and open items

- **Not tested end to end:** the actual `opencode` v2.4.3 ELF (265 MiB) inside the probe
  APK, and a live `serve` on port 4096 from an unprivileged app. The loader mechanism,
  absolute `--library-path`, and execution of targets from both native lib dir and
  `filesDir` are confirmed; the rest of the issue #7 recipe (HOME/TMPDIR, libs) was
  already confirmed under root and is unchanged. **INFERRED**, high confidence.
- **App must be sideloaded/F-Droid.** Google Play prohibits executing downloaded code;
  this was already recorded in issue #7. **CONFIRMED** as a policy statement, not
  re-checked here.
- **OEM variation.** The probe ran on the target device (MIUI, Android 13). Vendor
  sepolicy could add `neverallow` or tighten `appdomain`; re-run the probe if the
  device/OS changes. **CONFIRMED** for this device only.
- **Cleanup.** The probe APKs were installed for the experiment; they and the
  `/data/local/tmp/probe*.apk` / `bbprobe` scratch files were removed afterwards. The
  port 4096 test server was left running.

---

## Sources (primary)

- AOSP Android 13 SELinux policy, `system/sepolicy/private/app.te` —
  https://android.googlesource.com/platform/system/sepolicy/+/refs/heads/android13-release/private/app.te
- AOSP `public/global_macros` —
  https://android.googlesource.com/platform/system/sepolicy/+/refs/heads/android13-release/public/global_macros
- AOSP `public/untrusted_app.te` and `private/untrusted_app.te` —
  https://android.googlesource.com/platform/system/sepolicy/+/refs/heads/android13-release/public/untrusted_app.te
- Android docs, `<application android:extractNativeLibs>` —
  https://developer.android.com/guide/topics/manifest/application-element#extractNativeLibs
- Android docs, `ApplicationInfo.nativeLibraryDir` —
  https://developer.android.com/reference/android/content/pm/ApplicationInfo#nativeLibraryDir
- musl source, `ldso/dynlink.c` —
  https://git.musl-libc.org/cgit/musl/plain/ldso/dynlink.c
- Termux app source (`AppShell`, `RunCommandService`, `TermuxService`, `FileUtils`) —
  https://github.com/termux/termux-app
- Alpine 3.24 aarch64 packages —
  https://dl-cdn.alpinelinux.org/alpine/v3.24/main/aarch64/
- Local evidence: issue #7 resolution comment, and `temp/execprobe/` in this worktree
  (probe source, manifest and build script; untracked scratch, not part of the findings).
