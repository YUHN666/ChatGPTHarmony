param(
    [string]$Sdk = $env:ANDROID_HOME,
    [string]$Jdk = $env:JAVA_HOME,
    [switch]$Unsigned
)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
$root = Split-Path $PSScriptRoot
$dev = Join-Path $root '.build-tools\android'
if (!$Sdk) { $Sdk = $dev }
if (!$Jdk -or !(Test-Path "$Jdk\bin\javac.exe")) {
    $Jdk = Split-Path (Split-Path (Get-Command javac.exe).Source)
}
$tools = "$Sdk\build-tools\35.0.0"
$platform = "$Sdk\platforms\android-35\android.jar"
if (!(Test-Path $tools)) { $tools = "$Sdk\android-15" }
if (!(Test-Path $platform)) { $platform = "$Sdk\android-35\android.jar" }
if (!(Test-Path "$tools\aapt2.exe") -or !(Test-Path $platform)) {throw 'Install Android SDK Platform 35 and Build Tools 35.0.0.'}
$bin = "$Jdk\bin"
function Invoke-BuildTool([string]$program, [string[]]$arguments) {
    & $program @arguments
    if ($LASTEXITCODE -ne 0) {throw "Build failed: $program"}
}
$build = Join-Path $PSScriptRoot ('build\local-' + [guid]::NewGuid().ToString('N').Substring(0,8))
$dist = "$root\dist"
[void](New-Item -ItemType Directory -Force -Path "$build\classes","$build\gen","$build\dex",$dist)
$source = "$PSScriptRoot\app\src\main"
$cfg = Get-Content app\build.gradle -Raw
$version = [regex]::Match($cfg,"versionName '([^']+)'").Groups[1].Value
$number = [regex]::Match($cfg,'versionCode (\d+)').Groups[1].Value
$manifest = (Get-Content -Raw -Encoding UTF8 "$source\AndroidManifest.xml").Replace('<manifest ', '<manifest package="com.yhn.lightchat" ')
[IO.File]::WriteAllText("$build\AndroidManifest.xml",$manifest)
Invoke-BuildTool "$tools\aapt2.exe" @('compile','--dir',"$source\res",'-o',"$build\res.zip")
Invoke-BuildTool "$tools\aapt2.exe" @('link','-o',"$build\bare.apk",'-I',$platform,'--manifest',"$build\AndroidManifest.xml",'--java',"$build\gen",'--min-sdk-version','26','--target-sdk-version','35','--version-code',$number,'--version-name',$version,"$build\res.zip")
$sources = @(Get-ChildItem "$source\java","$build\gen" -Filter '*.java' -Recurse -File | ForEach-Object {$_.FullName})
Invoke-BuildTool "$bin\javac.exe" (@('-encoding','UTF-8','-source','8','-target','8','-Xlint:-options','-bootclasspath',"$platform;$tools\core-lambda-stubs.jar",'-d',"$build\classes")+$sources)
Invoke-BuildTool "$bin\jar.exe" @('cf',"$build\classes.jar",'-C',"$build\classes",'.')
Invoke-BuildTool "$bin\java.exe" @('-cp',"$tools\lib\d8.jar",'com.android.tools.r8.D8','--release','--lib',$platform,'--min-api','26','--output',"$build\dex","$build\classes.jar")
Invoke-BuildTool "$bin\jar.exe" @('uf',"$build\bare.apk",'-C',"$build\dex",'classes.dex')
Invoke-BuildTool 'python' @("$PSScriptRoot\prepare_python.py",'--jdk',$Jdk,'--out',"$build\pythonRuntime",'--apk',"$build\bare.apk")
Invoke-BuildTool "$tools\zipalign.exe" @('-f','-p','4',"$build\bare.apk","$build\aligned.apk")
$out="$dist\LightChat-Android-$version"
if ($Unsigned) {Copy-Item "$build\aligned.apk" "$out-unsigned.apk"; return}
# Signing material stays outside version control; Windows DPAPI binds the password to the local user.
$keyhome = "$PSScriptRoot\.sign"
[void](New-Item -Type Directory -Force -Path $keyhome)
$store = "$keyhome\lightchat.p12"
$secret = "$keyhome\signing.dpapi"
try {
    if (!(Test-Path $store) -and !(Test-Path $secret)) {
        $raw = New-Object byte[] 32
        $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
        $rng.GetBytes($raw)
        $rng.Dispose()
        $env:LIGHTCHAT_SIGN = [Convert]::ToBase64String($raw)
        ConvertTo-SecureString $env:LIGHTCHAT_SIGN -AsPlainText -Force | ConvertFrom-SecureString | Set-Content -Encoding ASCII $secret
        Invoke-BuildTool "$bin\keytool.exe" @('-genkeypair','-storetype','PKCS12','-keystore',$store,'-alias','lightchat','-keyalg','RSA','-keysize','3072','-validity','10000','-dname','CN=LightChat Android','-storepass:env','LIGHTCHAT_SIGN')
    } else {
        $pwdSecure = ConvertTo-SecureString (Get-Content $secret)
        $env:LIGHTCHAT_SIGN = [Net.NetworkCredential]::new('', $pwdSecure).Password
    }
    $signer="$tools\lib\apksigner.jar"
    Invoke-BuildTool "$bin\java.exe" @('-jar',$signer,'sign','--ks',$store,'--ks-pass','env:LIGHTCHAT_SIGN','--ks-key-alias','lightchat','--v4-signing-enabled','false','--out',"$build\signed.apk","$build\aligned.apk")
    Invoke-BuildTool "$bin\java.exe" @('-jar',$signer,'verify','--verbose',"$build\signed.apk")
    Copy-Item "$build\signed.apk" "$out.apk" -Force
    Get-FileHash "$out.apk" | Format-List
} finally {
    $env:LIGHTCHAT_SIGN=$null
}
