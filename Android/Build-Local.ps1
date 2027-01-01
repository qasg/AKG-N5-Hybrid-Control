$ErrorActionPreference='Stop'
$d=$PSScriptRoot
$t=Join-Path $env:TEMP 'n5-android-tools'
$p="$d\app\src\main"
$jdk=(Get-ChildItem "$t\jdk" -Directory | Select-Object -First 1).FullName
$env:JAVA_HOME=$jdk
$b="$t\build\android-15"
$verCode=100
$verName='1.0.90'
$outApk="$d\N5-Accessory-Native-$verName.apk"
New-Item -Force -ItemType Directory "$t\native-classes" | Out-Null
Remove-Item -Recurse -Force "$t\native-classes\*" -ErrorAction SilentlyContinue
(Get-Content -Raw "$p\AndroidManifest.xml").Replace('<manifest ','<manifest package="local.n5panel" ') | Set-Content "$t\AndroidManifest.xml"
& "$jdk\bin\javac.exe" -encoding UTF-8 --release 8 -classpath "$t\android.jar;$t\xposed.jar" -d "$t\native-classes" "$p\java\local\n5panel\Entry.java" "$p\java\local\n5panel\N5CaseScene.java" "$p\java\local\n5panel\CasePose.java" "$p\java\local\n5panel\RaceLink.java" "$p\java\local\n5panel\NativeVolumeTiles.java" "$p\java\local\n5panel\N5EqProfiles.java" "$p\java\com\airoha\libNativePeq\NativePeq.java"
if ($LASTEXITCODE) {throw 'javac'}
& "$jdk\bin\jar.exe" cf "$t\native-classes.jar" -C "$t\native-classes" .
& "$b\d8.bat" --lib "$t\android.jar" --classpath "$t\xposed.jar" --min-api 31 --output $t "$t\native-classes.jar"
if ($LASTEXITCODE) {throw 'd8'}
& "$b\aapt2.exe" compile --dir "$p\res" -o "$t\resources.zip"
& "$b\aapt2.exe" link -I "$t\android.jar" --manifest "$t\AndroidManifest.xml" --version-code $verCode --version-name $verName --min-sdk-version 31 --target-sdk-version 35 -A "$p\assets" -o "$t\unsigned.apk" "$t\resources.zip"
if ($LASTEXITCODE) {throw 'aapt'}
& "$jdk\bin\jar.exe" uf "$t\unsigned.apk" -C $t classes.dex
$libDir=Join-Path $t 'lib\arm64-v8a'
New-Item -ItemType Directory -Path $libDir -Force | Out-Null
Copy-Item "$p\jniLibs\arm64-v8a\libnative-peq.so" $libDir -Force
& "$jdk\bin\jar.exe" uf "$t\unsigned.apk" -C $t lib/arm64-v8a/libnative-peq.so
& "$b\zipalign.exe" -f 4 "$t\unsigned.apk" "$t\aligned.apk"
& "$b\apksigner.bat" sign --ks "$t\n5-debug.jks" --ks-pass pass:android --out $outApk "$t\aligned.apk"
if ($LASTEXITCODE) {throw 'sign'}
& "$b\apksigner.bat" verify $outApk
if ($LASTEXITCODE) {throw 'verify'}
Get-FileHash -Algorithm SHA256 -LiteralPath $outApk | Format-List Path,Hash


























