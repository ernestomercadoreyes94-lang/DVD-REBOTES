# Compila y firma DvdRebote.apk sin Gradle (aapt2 + javac + d8 + zipalign + apksigner)
# Uso: powershell -ExecutionPolicy Bypass -File build.ps1 [-Destino carpeta]
param([string]$Destino = "$env:USERPROFILE\OneDrive\Desktop\DVD\apks", [switch]$NuevaLlave)

$here = $PSScriptRoot
$jdk  = Get-ChildItem "$env:LOCALAPPDATA\Programs\Microsoft" -Directory -Filter "jdk-*" | Sort-Object Name -Descending | Select-Object -First 1 -ExpandProperty FullName
$sdk  = "$env:LOCALAPPDATA\Android\Sdk"
$bt   = "$sdk\build-tools\35.0.0"
$jar  = "$sdk\platforms\android-35\android.jar"
$env:JAVA_HOME = $jdk
$env:Path = "$jdk\bin;$env:Path"
$out = "$here\build"

function Check($what) { if ($LASTEXITCODE -ne 0) { Write-Host "FALLO: $what" -ForegroundColor Red; exit 1 } }

if (Test-Path $out) { Remove-Item $out -Recurse -Force -Confirm:$false }
New-Item -ItemType Directory -Force $out, "$out\gen", "$out\classes", "$out\dex" | Out-Null

# Versión: cambia en cada compilación para que Android siempre actualice la app
$versionCode = [int]([DateTimeOffset]::UtcNow.ToUnixTimeSeconds() / 60)
$versionName = "5.0 (" + (Get-Date -Format "dd/MM/yyyy HH:mm") + ")"

# 1. Recursos y manifest
& "$bt\aapt2.exe" compile --dir "$here\res" -o "$out\res.zip"; Check "aapt2 compile"
& "$bt\aapt2.exe" link -o "$out\base.apk" -I $jar --manifest "$here\AndroidManifest.xml" `
    --min-sdk-version 26 --target-sdk-version 35 --version-code $versionCode --version-name $versionName `
    --java "$out\gen" "$out\res.zip"; Check "aapt2 link"

# 2. Java -> .class
$src = Get-ChildItem "$here\src", "$out\gen" -Recurse -Filter *.java | ForEach-Object FullName
& javac --release 11 -encoding UTF-8 -nowarn -classpath $jar -d "$out\classes" $src; Check "javac"

# 3. .class -> classes.dex
# (se empacan en un .jar: con muchas clases la lista ya no cabía en la línea de comandos de Windows)
& jar cf "$out\classes.jar" -C "$out\classes" .; Check "jar"
& "$bt\d8.bat" --release --min-api 26 --lib $jar --output "$out\dex" "$out\classes.jar"; Check "d8"

# 4. Meter classes.dex en la APK
Push-Location "$out\dex"
& "$bt\aapt.exe" add "$out\base.apk" classes.dex | Out-Null; $rc = $LASTEXITCODE
Pop-Location
$LASTEXITCODE = $rc; Check "aapt add"

# 5. Alinear y firmar
& "$bt\zipalign.exe" -f -p 4 "$out\base.apk" "$out\aligned.apk"; Check "zipalign"

# LA LLAVE: siempre la MISMA. Con otra llave el celular NO deja actualizar y hay que desinstalar
# (y al desinstalar se borran los códigos, las skins y las estadísticas). Por eso nunca se crea una sola.
# Se busca aquí y en Desktop\DVD\llave-android (la copia fija; nunca se sube a GitHub).
$llave = "$env:USERPROFILE\OneDrive\Desktop\DVD\llave-android"
$ksDir = if (Test-Path "$here\dvd.keystore") { $here } elseif (Test-Path "$llave\dvd.keystore") { $llave } else { $null }
if (-not $ksDir) {
    if (-not $NuevaLlave) {
        Write-Host "FALLO: no encontré dvd.keystore (ni en $here ni en $llave)." -ForegroundColor Red
        Write-Host "NO crees otra: con otra llave el celular no deja actualizar y hay que desinstalar (se borran los códigos y las estadísticas)." -ForegroundColor Red
        Write-Host "Copia dvd.keystore y keystore.properties a $llave. Solo si es la PRIMERA app de todas, usa -NuevaLlave." -ForegroundColor Yellow
        exit 1
    }
    $ksDir = $llave
    New-Item -ItemType Directory -Force $ksDir | Out-Null
    $chars = [char[]]'abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789'
    $pw = -join (1..24 | ForEach-Object { $chars[(Get-Random -Maximum $chars.Length)] })
    Set-Content -Path "$ksDir\keystore.properties" -Value "storePassword=$pw" -Encoding ASCII
    & keytool -genkeypair -keystore "$ksDir\dvd.keystore" -alias dvd -keyalg RSA -keysize 2048 -validity 10000 `
        -storepass $pw -keypass $pw -dname "CN=DVD Rebote" 2>$null | Out-Null; Check "keytool"
}
# que siempre haya una copia fija de la llave (por si se pierde esta carpeta)
if ($ksDir -eq $here -and -not (Test-Path "$llave\dvd.keystore")) {
    New-Item -ItemType Directory -Force $llave | Out-Null
    Copy-Item "$here\dvd.keystore", "$here\keystore.properties" $llave -Force
}
$pw = ((Get-Content "$ksDir\keystore.properties") -replace '^storePassword=', '').Trim()
& "$bt\apksigner.bat" sign --ks "$ksDir\dvd.keystore" --ks-pass "pass:$pw" --key-pass "pass:$pw" `
    --out "$out\DvdRebote.apk" "$out\aligned.apk"; Check "apksigner sign"
& "$bt\apksigner.bat" verify "$out\DvdRebote.apk"; Check "apksigner verify"

New-Item -ItemType Directory -Force $Destino | Out-Null
Copy-Item "$out\DvdRebote.apk" "$Destino\DvdRebote.apk" -Force
Write-Host ("APK lista: {0}\DvdRebote.apk ({1:N0} KB)" -f $Destino, ((Get-Item "$Destino\DvdRebote.apk").Length / 1KB)) -ForegroundColor Green
