# Builds phone-server.apk with the Android SDK directly (aapt2 + javac + d8 +
# zipalign + apksigner), following the pattern from TailscaleRoot. Gradle would
# add a build system and a download for one small app.
#
#   pwsh -File build.ps1
#
# Output: phone-server.apk next to this script. debug.keystore is created on the
# first run and must stay stable so updates install over each other.

$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

if (-not (Test-Path (Join-Path $env:JAVA_HOME 'bin\javac.exe'))) {
    $env:JAVA_HOME = (Get-Item (Get-Command javac).Source).Directory.Parent.FullName
}

$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { 'C:\Users\alexz\AppData\Local\Android\Sdk' }
$bt = Join-Path $sdk 'build-tools\36.0.0'
$jar = Join-Path $sdk 'platforms\android-33\android.jar'
foreach ($p in @($bt, $jar)) { if (-not (Test-Path $p)) { throw "missing: $p" } }

$out = Join-Path $PSScriptRoot 'build'
Remove-Item $out -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force "$out\classes", "$out\dex", "$out\res", "$out\gen" | Out-Null

if (Test-Path res) {
    & (Join-Path $bt 'aapt2.exe') compile --dir res -o "$out\res\compiled.zip"
    if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile failed' }
}

$linkArgs = @(
    'link', '-o', "$out\unsigned.apk", '-I', $jar,
    '--manifest', 'AndroidManifest.xml',
    '--min-sdk-version', '26', '--target-sdk-version', '33',
    '--version-code', '1', '--version-name', '0.1',
    '--java', "$out\gen"
)
if (Test-Path "$out\res\compiled.zip") { $linkArgs += @('-R', "$out\res\compiled.zip") }
& (Join-Path $bt 'aapt2.exe') @linkArgs
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

$sources = @(Get-ChildItem -Recurse src -Filter *.java) + @(Get-ChildItem -Recurse "$out\gen" -Filter *.java) | ForEach-Object { $_.FullName }
& javac -source 8 -target 8 -bootclasspath $jar -d "$out\classes" $sources 2>&1 |
    Where-Object { $_ -notmatch 'bootstrap class path|source value 8|target value 8|obsolete' }
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

$classes = Get-ChildItem -Recurse "$out\classes" -Filter *.class | ForEach-Object { $_.FullName }
$argsFile = Join-Path $out 'd8.args'
@('--lib', $jar, '--min-api', '26', '--output', "$out\dex") + $classes | Set-Content $argsFile
& (Join-Path $env:JAVA_HOME 'bin\java.exe') -Xmx1024M `
    -cp (Join-Path $bt 'lib\d8.jar') com.android.tools.r8.D8 "@$argsFile"
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }

Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open("$out\unsigned.apk", 'Update')
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, "$out\dex\classes.dex", 'classes.dex', 'Optimal') | Out-Null

# Native libraries are bundled uncompressed and page-aligned so the installer
# extracts them into nativeLibraryDir with an executable file context.
$libDir = Join-Path $PSScriptRoot 'lib\arm64-v8a'
if (Test-Path $libDir) {
    foreach ($f in Get-ChildItem $libDir -File) {
        [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
            $zip, $f.FullName, "lib/arm64-v8a/$($f.Name)", 'NoCompression') | Out-Null
    }
}
$zip.Dispose()

& (Join-Path $bt 'zipalign.exe') -f -p 4 "$out\unsigned.apk" "$out\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'zipalign failed' }

if (-not (Test-Path debug.keystore)) {
    & keytool -genkeypair -keystore debug.keystore -alias app -keyalg RSA -keysize 2048 `
        -validity 10000 -storepass android -keypass android -dname 'CN=phone-server' | Out-Null
}

& (Join-Path $bt 'apksigner.bat') sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android `
    --out phone-server.apk "$out\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'apksigner failed' }

& (Join-Path $bt 'apksigner.bat') verify --print-certs phone-server.apk | Select-Object -First 3
Get-Item phone-server.apk | Select-Object Name, Length
