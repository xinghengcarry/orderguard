$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$gameRoot = (Resolve-Path -LiteralPath (Join-Path $projectRoot '..\..\..')).Path
$artifactPath = Join-Path $projectRoot 'build\audit-checks\release-0.3.8-artifact.json'
$artifact = Get-Content -LiteralPath $artifactPath -Raw | ConvertFrom-Json
if ($artifact.status -ne 'PASS' -or $artifact.version -ne '0.3.8') { throw 'Artifact verification has not passed' }
$java17Log = Get-Content -LiteralPath (Join-Path $projectRoot 'build\workspace-build\compat-focused-0.3.8-java17.log') -Raw
$java21Log = Get-Content -LiteralPath (Join-Path $projectRoot 'build\workspace-build\compat-focused-0.3.8-java21.log') -Raw
if ($java17Log -notmatch 'ALL COMPAT CHECKS PASSED' -or $java21Log -notmatch 'ALL COMPAT CHECKS PASSED' -or $java17Log -notmatch 'MIXIN COVERAGE PASS \(56 checks\)' -or $java21Log -notmatch 'MIXIN COVERAGE PASS \(56 checks\)') { throw 'Required compatibility check groups have not completed' }
$runningJava = @(Get-Process -Name java,javaw -ErrorAction SilentlyContinue)
if ($runningJava.Count -gt 0) { throw 'Java is running; finish tests or close the game before installing' }
$sourceJar = [IO.Path]::GetFullPath($artifact.jar)
$oldJar = Join-Path $gameRoot 'mods\immortal-DLC管理.0.3.7.jar'
$newJar = Join-Path $gameRoot 'mods\immortal-DLC管理.0.3.8.jar'
$pendingJar = $newJar + '.pending'
$backupRoot = Join-Path $gameRoot 'compat-audit\orderguard-compat-0.3.8'
$oldBackup = Join-Path $backupRoot 'immortal-DLC管理.0.3.7.jar'
$configPath = Join-Path $gameRoot 'config\orderguard.json'
foreach ($targetPath in @($sourceJar, $oldJar, $newJar, $pendingJar, $oldBackup, $configPath)) {
    $absolute = [IO.Path]::GetFullPath($targetPath)
    if (-not $absolute.StartsWith($gameRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) { throw "Target leaves workspace: $absolute" }
}
foreach ($freshPath in @($newJar, $pendingJar, $oldBackup)) {
    if (Test-Path -LiteralPath $freshPath) { throw "Destination already exists: $freshPath" }
}
if (-not (Test-Path -LiteralPath $oldJar)) { throw 'Expected installed 0.3.7 JAR is missing' }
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
if ((Get-OrderguardVersion $oldJar) -ne '0.3.7' -or (Get-OrderguardVersion $sourceJar) -ne '0.3.8') { throw 'Mod identity/version mismatch' }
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
    if ($installed.Count -ne 1 -or (Get-OrderguardVersion $newJar) -ne '0.3.8') { throw 'Installed mod/version check failed' }
    if ((Get-FileHash -LiteralPath $configPath -Algorithm SHA256).Hash -ne $configHash) { throw 'Config changed during installation' }
    if ((Get-FileHash -LiteralPath $newJar -Algorithm SHA256).Hash.ToLowerInvariant() -ne $artifact.sha256) { throw 'Installed checksum mismatch' }
} catch {
    if ($newInstalled) { Move-Item -LiteralPath $newJar -Destination $pendingJar }
    if ($oldMoved) { Move-Item -LiteralPath $oldBackup -Destination $oldJar }
    throw
}
$record = [ordered]@{
    status = 'PASS'; installedAtUtc = [DateTimeOffset]::UtcNow.ToString('o'); version = '0.3.8'; installedJar = $newJar;
    sha256 = $artifact.sha256; oldJarBackup = $oldBackup; oldJarSha256 = (Get-FileHash -LiteralPath $oldBackup -Algorithm SHA256).Hash.ToLowerInvariant();
    onlyOneOrderguard = $true; configUnchanged = $true; configSha256 = $configHash.ToLowerInvariant(); savesModified = $false;
    gameLaunched = $false; java17Checks = 'PASS'; java21CompatibilityChecks = 'PASS'; build = 'javac17 + ForgeAutoRenamingTool'
}
$record | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $backupRoot 'installation.json') -Encoding utf8
Write-Output 'INSTALL PASS: orderguard 0.3.8 installed; original JAR backed up; configuration preserved'
