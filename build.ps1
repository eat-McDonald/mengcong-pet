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
    -A "$APP\assets" `
    --java "$BUILD\gen" --min-sdk-version 26 --target-sdk-version 34 `
    --version-code 175 --version-name 3.0.28 --auto-add-overlay
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

Write-Host '[3/7] javac'
$srcs = Get-ChildItem -Path "$APP\src" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
$rjava = Get-ChildItem -Path "$BUILD\gen" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
& "$JDK\bin\javac.exe" -encoding UTF-8 -source 8 -target 8 -nowarn -bootclasspath $JARD -cp $ZJAR -d "$BUILD\classes" @($srcs + $rjava) 2> "$BUILD\javac.err"
if ($LASTEXITCODE -ne 0) { Get-Content "$BUILD\javac.err" | Write-Host; throw 'javac failed' }
if ((Get-Item "$BUILD\javac.err").Length -gt 0) { Get-Content "$BUILD\javac.err" -TotalCount 10 | Write-Host }

Write-Host '[4/7] d8'
$clss = Get-ChildItem -Path "$BUILD\classes" -Recurse -Filter *.class | ForEach-Object { $_.FullName }
& "$BT\d8.bat" --lib $JARD --min-api 26 --release --output "$BUILD\dex" @($clss + $ZJAR)
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }

Write-Host '[5/7] package dex'
Push-Location "$BUILD\dex"
& "C:\Program Files\7-Zip\7z.exe" a -tzip "$BUILD\app-unsigned.apk" classes.dex | Out-Null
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
$OUTDIR = 'C:\Users\admin\Desktop\萌宠apk'
New-Item -ItemType Directory -Force -Path $OUTDIR | Out-Null
$OUT = Join-Path $OUTDIR '萌宠-v3.0.28.apk'
& "$BT\apksigner.bat" sign --ks $KS --ks-pass pass:pet123456 --key-pass pass:pet123456 `
    --out $OUT "$BUILD\app-aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'apksigner failed' }

& "$BT\apksigner.bat" verify --print-certs $OUT | Select-Object -First 3
Get-Item $OUT | Select-Object Name, Length, FullName | Format-List







