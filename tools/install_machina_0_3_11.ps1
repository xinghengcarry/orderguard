$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$gameRoot = (Resolve-Path -LiteralPath (Join-Path $projectRoot '..\..\..')).Path
$artifactPath = Join-Path $projectRoot 'build\audit-checks\release-0.3.11-artifact.json'
$artifact = Get-Content -LiteralPath $artifactPath -Raw | ConvertFrom-Json
if ($artifact.status -ne 'PASS' -or $artifact.version -ne '0.3.11') { throw 'Artifact verification has not passed' }
$java17Log = Get-Content -LiteralPath (Join-Path $projectRoot 'build\workspace-build\machina-0.3.11-java17.log') -Raw
$java21Log = Get-Content -LiteralPath (Join-Path $projectRoot 'build\workspace-build\machina-0.3.11-compat-java21.log') -Raw
$transform17 = Get-Content -LiteralPath (Join-Path $projectRoot 'build\workspace-build\machina-0.3.11-transform-java17.log') -Raw
$transform21 = Get-Content -LiteralPath (Join-Path $projectRoot 'build\workspace-build\machina-0.3.11-transform-java21.log') -Raw
if ($java17Log -notmatch 'ALL CHECK GROUPS PASSED' -or $java17Log -notmatch 'ADDED DLC PASS \(155 checks; 2 professions, 22 installed talent IDs\)' -or $java17Log -notmatch 'INSTALLED MIXIN TARGET PASS \(118 signatures\)' -or $java21Log -notmatch 'ALL COMPAT CHECKS PASSED') { throw 'Required regression checks have not completed' }
if ($java17Log -notmatch 'MACHINA EVENT PASS \(152 checks; installed NodeStart and ManaSpent interfaces\)' -or $java21Log -notmatch 'MACHINA EVENT PASS \(152 checks; installed NodeStart and ManaSpent interfaces\)') { throw 'Mechanical event regression checks have not completed' }
if ($transform17 -notmatch 'SELF MIXIN TRANSFORM PASS \(63 actual targets' -or $transform21 -notmatch 'SELF MIXIN TRANSFORM PASS \(63 actual targets') { throw 'Actual Mixin transformation has not passed' }
$runningJava = @(Get-Process -Name java,javaw -ErrorAction SilentlyContinue)
if ($runningJava.Count -gt 0) { throw 'Java is running; finish tests or close the game before installing' }
$sourceJar = [IO.Path]::GetFullPath($artifact.jar)
$oldJar = Join-Path $gameRoot 'mods\immortal-DLC管理.0.3.10.jar'
$newJar = Join-Path $gameRoot 'mods\immortal-DLC管理.0.3.11.jar'
$pendingJar = $newJar + '.pending'
$backupRoot = Join-Path $gameRoot 'compat-audit\orderguard-machina-events-20261109'
$oldBackup = Join-Path $backupRoot 'immortal-DLC管理.0.3.10.jar'
$configPath = Join-Path $gameRoot 'config\orderguard.json'
foreach ($targetPath in @($sourceJar, $oldJar, $newJar, $pendingJar, $oldBackup, $configPath)) {
    $absolute = [IO.Path]::GetFullPath($targetPath)
    if (-not $absolute.StartsWith($gameRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) { throw "Target leaves workspace: $absolute" }
}
foreach ($freshPath in @($newJar, $pendingJar, $oldBackup)) {
    if (Test-Path -LiteralPath $freshPath) { throw "Destination already exists: $freshPath" }
}
if (-not (Test-Path -LiteralPath $oldJar)) { throw 'Expected installed 0.3.10 JAR is missing' }
if ((Get-FileHash -LiteralPath $sourceJar -Algorithm SHA256).Hash.ToLowerInvariant() -ne $artifact.sha256) { throw 'Release checksum mismatch' }
Add-Type -AssemblyName System.IO.Compression.FileSystem
function Get-OrderguardVersion([string]$jarPath) {
    $zip = [IO.Compression.ZipFile]::OpenRead($jarPath)
    try {
        $entry = $zip.GetEntry('META-INF/mods.toml')
        if ($null -eq $entry) { return '' }
        $reader = [IO.StreamReader]::new($entry.Open(), [Text.Encoding]::UTF8)
        try { $text = $reader.ReadToEnd() } finally { $reader.Dispose() }
        foreach ($section in [regex]::Matches($text, '(?ms)^\[\[mods\]\]\s*(.*?)(?=^\[|\z)')) {
            if ($section.Value -match '(?m)^\s*modId\s*=\s*"orderguard"') {
                return [regex]::Match($section.Value, '(?m)^\s*version\s*=\s*"([^"]+)"').Groups[1].Value
            }
        }
        return ''
    } finally { $zip.Dispose() }
}
if ((Get-OrderguardVersion $oldJar) -ne '0.3.10' -or (Get-OrderguardVersion $sourceJar) -ne '0.3.11') { throw 'Mod identity/version mismatch' }
$beforeMods = @(Get-Content -LiteralPath (Join-Path $backupRoot 'before\mods-sha256.json') -Raw | ConvertFrom-Json)
function Assert-OtherModsUnchanged {
    $expected = @($beforeMods | Where-Object { $_.name -ne 'immortal-DLC管理.0.3.10.jar' })
    $actual = @(Get-ChildItem -LiteralPath (Join-Path $gameRoot 'mods') -File -Filter '*.jar' | Where-Object { (Get-OrderguardVersion $_.FullName) -eq '' })
    if ($expected.Count -ne $actual.Count) { throw 'Other mod archive count changed' }
    foreach ($entry in $expected) {
        $path = Join-Path $gameRoot ('mods\' + $entry.name)
        if (-not (Test-Path -LiteralPath $path) -or (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash.ToLowerInvariant() -ne $entry.sha256) { throw "Other mod changed: $($entry.name)" }
    }
}
Assert-OtherModsUnchanged
$expectedOld = $beforeMods | Where-Object { $_.name -eq 'immortal-DLC管理.0.3.10.jar' }
if ((Get-FileHash -LiteralPath $oldJar -Algorithm SHA256).Hash.ToLowerInvariant() -ne $expectedOld.sha256) { throw 'Original OrderGuard changed since audit' }
$configHash = (Get-FileHash -LiteralPath $configPath -Algorithm SHA256).Hash
Copy-Item -LiteralPath $configPath -Destination (Join-Path $backupRoot 'config-at-install.json')
Copy-Item -LiteralPath $sourceJar -Destination $pendingJar
if ((Get-FileHash -LiteralPath $pendingJar -Algorithm SHA256).Hash.ToLowerInvariant() -ne $artifact.sha256) { throw 'Pending checksum mismatch' }
$oldMoved = $false
$newInstalled = $false
try {
    Move-Item -LiteralPath $oldJar -Destination $oldBackup
    $oldMoved = $true
    Move-Item -LiteralPath $pendingJar -Destination $newJar
    $newInstalled = $true
    $installed = @(Get-ChildItem -LiteralPath (Join-Path $gameRoot 'mods') -File -Filter '*.jar' | Where-Object { (Get-OrderguardVersion $_.FullName) -ne '' })
    if ($installed.Count -ne 1 -or (Get-OrderguardVersion $newJar) -ne '0.3.11') { throw 'Installed mod/version check failed' }
    if ((Get-FileHash -LiteralPath $configPath -Algorithm SHA256).Hash -ne $configHash) { throw 'Config changed during installation' }
    if ((Get-FileHash -LiteralPath $newJar -Algorithm SHA256).Hash.ToLowerInvariant() -ne $artifact.sha256) { throw 'Installed checksum mismatch' }
    Assert-OtherModsUnchanged
} catch {
    if ($newInstalled) { Move-Item -LiteralPath $newJar -Destination $pendingJar }
    if ($oldMoved) { Move-Item -LiteralPath $oldBackup -Destination $oldJar }
    throw
}
$record = [ordered]@{
    status = 'PASS'; installedAtUtc = [DateTimeOffset]::UtcNow.ToString('o'); version = '0.3.11'; installedJar = $newJar;
    sha256 = $artifact.sha256; oldJarBackup = $oldBackup; oldJarSha256 = (Get-FileHash -LiteralPath $oldBackup -Algorithm SHA256).Hash.ToLowerInvariant();
    onlyOneOrderguard = $true; configUnchanged = $true; configSha256 = $configHash.ToLowerInvariant(); savesModified = $false; otherModsUnchanged = $true;
    gameLaunched = $false; actualMixinTransformationJava17 = 'PASS'; actualMixinTransformationJava21 = 'PASS'; java17Checks = 'PASS'; java21CompatibilityChecks = 'PASS'; build = 'javac17 + ForgeAutoRenamingTool'
}
$record | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $backupRoot 'installation.json') -Encoding utf8
Write-Output 'INSTALL PASS: orderguard 0.3.11 installed; original JAR backed up; configuration preserved'

