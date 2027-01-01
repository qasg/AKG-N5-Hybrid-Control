param([string]$Output='N5Control.exe')
$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
$dest=New-Item -Force -ItemType Directory 'N5Control-3.2'
$pkg=Join-Path $env:TEMP n5webview
if(!(Test-Path "$pkg/lib/net462/Microsoft.Web.WebView2.Core.dll")){
    $zip="$env:TEMP/n5webview.zip"
    $ver='1.0.2903.40'
    Invoke-WebRequest "https://api.nuget.org/v3-flatcontainer/microsoft.web.webview2/$ver/microsoft.web.webview2.$ver.nupkg" -OutFile $zip -UseBasicParsing
    if((Get-FileHash $zip).Hash -ne 'EF128016DD1E51C59178C827ED5B8AA3322C57AFA8675D930F8109505542AD74'){throw 'Unexpected WebView2 SDK'}
    Expand-Archive $zip $pkg -Force
}
Copy-Item "$pkg/lib/net462/Microsoft.Web.WebView2.Core.dll","$pkg/lib/net462/Microsoft.Web.WebView2.WinForms.dll","$pkg/runtimes/win-x64/native/WebView2Loader.dll","$pkg/LICENSE.txt","$pkg/NOTICE.txt" $dest
if((Get-FileHash Desktop/unicorn.dll).Hash -ne '010D85DCE84B8F6FFAEC3D5420F1B5F7768F859EB831BE574C7DA23E656EE8F1'){throw 'Unexpected Unicorn engine'}
Copy-Item Desktop/unicorn.dll,Desktop/*.txt $dest
& "$PSScriptRoot/Desktop/MakeIcon.ps1"
$refs=Get-ChildItem "$env:WINDIR\System32\WinMetadata" -Filter '*.winmd' | ForEach-Object { '/reference:'+$_.FullName }
$facades=foreach ($name in 'System.Runtime.WindowsRuntime','System.Runtime','System.Runtime.InteropServices.WindowsRuntime','System.Collections','System.Threading.Tasks') {
 $library=Get-ChildItem "$env:windir\Microsoft.NET\assembly\GAC_MSIL\$name" -Recurse -Filter "$name.dll" -ErrorAction SilentlyContinue | Select-Object -First 1
 if ($library) { '/reference:' + $library.FullName }
}
$web=Get-ChildItem $dest -Filter 'Microsoft.Web.*dll'|ForEach-Object {'/reference:'+$_.FullName}
$assets=Get-ChildItem ./Desktop -File | Where-Object {$_.Extension -in '.css','.html','.js','.dat'}|ForEach-Object {'/resource:'+$_.FullName+','+$_.Name}
$sources=Get-ChildItem ./Desktop -Filter '*.cs'|ForEach-Object {$_.FullName}
& "$env:windir\Microsoft.NET\Framework64\v4.0.30319\csc.exe" /nologo /codepage:65001 /optimize+ /target:winexe /win32icon:Desktop/N5.ico /platform:x64 /reference:System.Web.Extensions.dll @refs @facades @web @assets "/out:$dest\$Output" @sources BluetoothDevices.cs BleRace.cs
if($LASTEXITCODE){throw 'Build failed'}
