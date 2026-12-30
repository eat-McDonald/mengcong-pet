param(
    [int]$VersionCode = 182,
    [string]$VersionName = '3.0.28.7',
    [string]$OutName = 'mengcong-v3.0.28.7-fix.apk'
)
$ErrorActionPreference = 'Continue'
$ROOT = Split-Path -Parent $MyInvocation.MyCommand.Path
$APP  = Join-Path $ROOT 'app'
$BT   = Join-Path $ROOT 'dl\bt\android-14'
$JARD = Join-Path $ROOT 'dl\pf\android-34\android.jar'
$JDK  = Join-Path $ROOT 'dl\jdk\zulu17.70.201-ca-jdk17.0.21.1-win_x64'
$BUILD= Join-Path $ROOT 'build'
$ZJAR = Join-Path $ROOT 'dl\lib\zxing-core-3.5.3.jar'
$env:JAVA_HOME = $JDK
$env:PATH = "$JDK\bin;$BT;$env:PATH"

if (Test-Path $BUILD) { Remove-Item $BUILD -Recurse -Force }
New-Item -ItemType Directory -Force -Path "$BUILD\gen","$BUILD\classes","$BUILD\dex" | Out-Null

Write-Host '[1/7] aapt2 compile'
& "$BT\aapt2.exe" compile --dir "$APP\res" -o "$BUILD\res.zip"
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile failed' }

Write-Host '[2/7] aapt2 link'
& "$BT\aapt2.exe" link -o "$BUILD\app-unsigned.apk" -I $JARD `
    --manifest "$APP\AndroidManifest.xml" -R "$BUILD\res.zip" `
    -A "$APP\assets" -0 ttf `
    --java "$BUILD\gen" --min-sdk-version 26 --target-sdk-version 34 `
    --version-code $VersionCode --version-name $VersionName --auto-add-overlay
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

Write-Host '[3/7] javac'
$srcs = Get-ChildItem -Path "$APP\src" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
$rjava = Get-ChildItem -Path "$BUILD\gen" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
# 源文件走 @argfile：目录层级深时命令行容易超过 Windows 8191 字符上限
# argfile 里反斜杠会被当转义符，统一换成正斜杠并加引号（兼容带空格的路径）
$q  = { param($x) '"' + ($x -replace '\\', '/') + '"' }
$qf = { param($x) ($x -replace '\\', '/') }
Set-Content -Path "$BUILD\javac-srcs.txt" -Value (@($srcs + $rjava) | ForEach-Object { & $q $_ }) -Encoding Default
& "$JDK\bin\javac.exe" -encoding UTF-8 -source 8 -target 8 -nowarn -bootclasspath $JARD -cp $ZJAR -d "$BUILD\classes" "@$BUILD\javac-srcs.txt" 2> "$BUILD\javac.err"
if ($LASTEXITCODE -ne 0) { Get-Content "$BUILD\javac.err" | Write-Host; throw 'javac failed' }
if ((Get-Item "$BUILD\javac.err").Length -gt 0) { Get-Content "$BUILD\javac.err" -TotalCount 10 | Write-Host }

Write-Host '[4/7] d8'
$clss = Get-ChildItem -Path "$BUILD\classes" -Recurse -Filter *.class | ForEach-Object { $_.FullName }
# class 文件同样走 @argfile，否则换台电脑/目录放深一点就会报「命令行太长」
# d8 的 argfile 不认引号，只能写不带引号的正斜杠路径（因此工程路径尽量不要带空格）
$d8lines = @('--lib', (& $qf $JARD), '--min-api', '26', '--release', '--output', (& $qf "$BUILD\dex")) + ($clss | ForEach-Object { & $qf $_ }) + @((& $qf $ZJAR))
Set-Content -Path "$BUILD\d8-args.txt" -Encoding Default -Value $d8lines
& "$BT\d8.bat" "@$BUILD\d8-args.txt"
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }

# 7-Zip 位置：先找常用安装路径，再找 PATH，避免换电脑后路径不同导致打包失败
$SEVEN = @(
    'C:\Program Files\7-Zip\7z.exe',
    "${env:ProgramFiles(x86)}\7-Zip\7z.exe"
) | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $SEVEN) {
    $c7 = Get-Command 7z.exe -ErrorAction SilentlyContinue
    if ($c7) { $SEVEN = $c7.Source }
}
if (-not $SEVEN) { throw '未找到 7-Zip(7z.exe)，请安装 7-Zip 或把 7z.exe 放进 PATH 后重试' }

Write-Host '[5/7] package dex'
Push-Location "$BUILD\dex"
& $SEVEN a -tzip "$BUILD\app-unsigned.apk" classes.dex | Out-Null
Pop-Location

Write-Host '[6/7] zipalign'
& "$BT\zipalign.exe" -f -p 4 "$BUILD\app-unsigned.apk" "$BUILD\app-aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'zipalign failed' }

Write-Host '[7/7] sign'
$KS = Join-Path $ROOT 'pet.jks'
if (-not (Test-Path $KS)) {
    & "$JDK\bin\keytool.exe" -genkeypair -keystore $KS -alias pet -keyalg RSA -keysize 2048 `
        -validity 10000 -storetype PKCS12 -storepass pet123456 -keypass pet123456 `
        -dname "CN=Pet Raccoon, OU=Car, O=Pet, L=Zhongshan, ST=Guangdong, C=CN" | Out-Null
}
$OUTDIR = Join-Path $ROOT 'out'
New-Item -ItemType Directory -Force -Path $OUTDIR | Out-Null
# ASCII 输出名：脚本无 BOM，旧版 shell 按 ANSI 读会把中文文件名读乱
$OUT = Join-Path $OUTDIR $OutName
& "$BT\apksigner.bat" sign --ks $KS --ks-pass pass:pet123456 --key-pass pass:pet123456 `
    --out $OUT "$BUILD\app-aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'apksigner failed' }

& "$BT\apksigner.bat" verify --print-certs $OUT | Select-Object -First 3
Get-Item $OUT | Select-Object Name, Length, FullName | Format-List







