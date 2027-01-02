# Puts FireSky on a Fire TV from a Windows computer, and switches on everything it needs. Safe to run again.
#
#   irm https://raw.githubusercontent.com/jeffersonaaron25/firesky-launcher/main/setup.ps1 | iex
#
# It asks for the TV's address. Saved as a file, it also takes the address, and an APK of your own:
#   .\setup.ps1 192.168.1.50 -Apk FireSky.apk
# -Replace removes a FireSky that can't be updated in place (signed with another key) without asking.
#
# Needs a computer on the same network as the TV, with ADB debugging on in the TV's Developer options.
# Android's adb tool is downloaded from Google into .firesky in your user folder if it isn't here.
# The same steps as setup.sh, which is for a Mac or Linux.
param([string]$Tv = '', [string]$Apk = '', [switch]$Replace)

function Install-FireSky([string]$Tv, [string]$Apk, [bool]$Replace) {
    $repo = 'jeffersonaaron25/firesky-launcher'
    $pkg = 'com.firesky.launcher'
    $dir = if ($env:FIRESKY_DIR) { $env:FIRESKY_DIR } else { Join-Path $HOME '.firesky' }
    $wait = if ($env:FIRESKY_WAIT) { [double]$env:FIRESKY_WAIT } else { 3 }
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    # Older Windows needs telling to use the encryption GitHub and Google ask for. The progress bar makes downloads crawl.
    [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
    $ProgressPreference = 'SilentlyContinue'

    # 1. adb: one already on this computer, or Google's own, fetched once.
    $adb = (Get-Command adb -ErrorAction SilentlyContinue | Select-Object -First 1).Source
    foreach ($d in @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, $(if ($env:LOCALAPPDATA) { Join-Path $env:LOCALAPPDATA 'Android\Sdk' }), $dir)) {
        if (-not $adb -and $d -and (Test-Path (Join-Path $d 'platform-tools\adb.exe'))) { $adb = Join-Path $d 'platform-tools\adb.exe' }
    }
    if (-not $adb) {
        Write-Host "Getting Android's adb tool from Google..."
        $zip = Join-Path $dir 'platform-tools.zip'
        try { Invoke-WebRequest -UseBasicParsing 'https://dl.google.com/android/repository/platform-tools-latest-windows.zip' -OutFile $zip }
        catch { throw "Couldn't download adb from Google. Is this computer online?" }
        Expand-Archive -Force $zip $dir
        Remove-Item $zip
        $adb = Join-Path $dir 'platform-tools\adb.exe'
    }

    # adb talks on both streams, and older PowerShell takes anything on the second for a failure. Only its exit code is.
    function Invoke-Adb {
        $ErrorActionPreference = 'Continue'
        $lines = & $adb @args 2>&1 | ForEach-Object { "$_" }
        $script:adbOk = $LASTEXITCODE -eq 0
        return ($lines -join "`n").Trim()
    }
    function Invoke-Tv([string]$command) { Invoke-Adb -s $Tv shell $command }

    # 2. FireSky: the latest release, unless you brought your own.
    if (-not $Apk) {
        Write-Host 'Downloading the latest FireSky...'
        $Apk = Join-Path $dir 'FireSky.apk'
        try { Invoke-WebRequest -UseBasicParsing "https://github.com/$repo/releases/latest/download/FireSky.apk" -OutFile $Apk }
        catch { throw "Couldn't download FireSky from https://github.com/$repo/releases. Is this computer online?" }
    }
    if (-not (Test-Path $Apk)) { throw "There's no APK at $Apk." }

    # 3. The TV.
    if (-not $Tv) {
        Write-Host ''
        Write-Host 'On the TV, turn on ADB debugging: Settings > My Fire TV > Developer options > ADB debugging.'
        Write-Host "No Developer options? Go to Settings > My Fire TV > About and select the TV's name 7 times."
        Write-Host "The TV's address is under Settings > My Fire TV > About > Network."
        $Tv = Read-Host "The TV's IP address"
    }
    $Tv = $Tv -replace '\s', ''
    if (-not $Tv) { throw 'No address given.' }
    if ($Tv -notmatch ':') { $Tv = "${Tv}:5555" }
    Invoke-Adb connect $Tv | Out-Null
    $state = ''; $told = $false
    for ($i = 0; $i -lt 45; $i++) {
        $state = Invoke-Adb -s $Tv get-state
        if ($state -eq 'device') { break }
        if ($state -match 'unauthorized') {
            if (-not $told) { Write-Host 'Look at the TV: choose "Always allow from this computer", then OK.'; $told = $true }
        } else { Invoke-Adb connect $Tv | Out-Null }
        Start-Sleep -Seconds 2
    }
    if ($state -ne 'device') { throw "Can't reach the TV at $Tv. Check the address, that ADB debugging is on, and that this computer is on the same network." }

    # 4. Install. A copy signed with a different key (an older build of your own) has to go first.
    Write-Host 'Installing FireSky...'
    $out = Invoke-Adb -s $Tv install -r $Apk
    if (-not $adbOk) {
        if ($out -match 'UPDATE_INCOMPATIBLE|signatures do not match') {
            if (-not $Replace) {
                $yes = Read-Host "The FireSky on the TV can't be updated in place. Remove it and install this one? What it has learned starts over. [y/N]"
                if ($yes -notmatch '^[yY]') { return }
            }
            Invoke-Adb -s $Tv uninstall $pkg | Out-Null
            $out = Invoke-Adb -s $Tv install $Apk
        }
        if (-not $adbOk) { throw $out }
    }

    # 5. What Fire TV only grants over ADB. Each is worth having by itself, so one this TV refuses is
    # mentioned at the end and never keeps the Home button from being set up.
    Write-Host 'Switching on what FireSky needs...'
    $listener = "$pkg/$pkg.MediaListener"
    $missing = @()
    $grants = @(
        @("appops set $pkg GET_USAGE_STATS allow", 'a familiar app first at the time you use it'),
        @("pm grant $pkg android.permission.READ_EXTERNAL_STORAGE", "Kodi's Continue card"),
        @("pm grant $pkg android.permission.READ_LOGS", "the quickest Home, and Netflix's Continue list"),
        @("pm grant $pkg android.permission.WRITE_SECURE_SETTINGS", 'mending the Home button from the TV'),
        @("appops set $pkg REQUEST_INSTALL_PACKAGES allow", 'installing its own updates'),
        @("cmd notification allow_listener $listener", 'Continue for most apps, and music')
    )
    foreach ($g in $grants) { Invoke-Tv $g[0] | Out-Null; if (-not $adbOk) { $missing += $g[1] } }

    # Home handling: an accessibility service. Any older entry for this app is replaced, and nobody else's is touched.
    $homeKey = "$pkg/.HomeKey"
    $get = 'settings get secure enabled_accessibility_services'
    $others = @((Invoke-Tv $get) -split ':' | ForEach-Object { $_.Trim() } | Where-Object { $_ -and $_ -ne 'null' -and -not $_.StartsWith("$pkg/") })
    $put = "settings put secure enabled_accessibility_services '$(($others + $homeKey) -join ':')'"
    function Test-HomeKey { $now = Invoke-Tv $get; return ($now.Contains($homeKey) -or $now.Contains("$pkg/$pkg.HomeKey")) }

    # Compiled now, as a fresh install is slow until it is. Without this it only runs slower.
    Write-Host 'Getting it ready to be quick (about a minute)...'
    Invoke-Tv "cmd package compile -m speed -f $pkg" | Out-Null
    # The running app keeps its old code until it restarts. That also drops Home handling and the media
    # listener, sometimes seconds later, so Home has to still be there on two checks in a row.
    Invoke-Tv "am force-stop $pkg" | Out-Null
    Invoke-Tv $put | Out-Null
    Invoke-Tv 'settings put secure accessibility_enabled 1' | Out-Null
    $held = 0
    for ($i = 0; $i -lt 10 -and $held -lt 2; $i++) {
        Start-Sleep -Milliseconds ([int]($wait * 1000))
        if (Test-HomeKey) { $held++ } else { $held = 0; Invoke-Tv $put | Out-Null }
    }
    Invoke-Tv "cmd notification disallow_listener $listener" | Out-Null
    Invoke-Tv "cmd notification allow_listener $listener" | Out-Null

    # If Amazon's home is showing now, FireSky opens over it, so the next Home press doesn't wait for a fresh start.
    if ((Invoke-Tv 'dumpsys window') -match 'mCurrentFocus[^\n]*com\.amazon\.tv\.launcher') { Invoke-Tv "am start -n $pkg/.MainActivity" | Out-Null }

    if ($missing) {
        Write-Host "This TV didn't allow everything. FireSky works, without:"
        $missing | ForEach-Object { Write-Host "  - $_" }
    }
    if ($held -lt 2) { throw "FireSky is installed, but Home handling didn't stay on. Run this again, or ask for help on GitHub: https://github.com/$repo/issues" }
    Write-Host "Done. Press Home on the remote. FireSky's settings are in the Settings tile's options: hold OK on it."
}

# An error is said in plain words, and never closes the window this was pasted into.
try { Install-FireSky $Tv $Apk ([bool]$Replace) }
catch {
    Write-Host $_.Exception.Message -ForegroundColor Yellow
    if ($env:FIRESKY_TEST) { exit 1 }
}
