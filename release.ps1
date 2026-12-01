# Publish a cgw release that `cgw update` and the install lines pick up. Run from this folder:
#
#     .\release.ps1            build and publish the version in pom.xml
#     .\release.ps1 -DryRun    build only
#
# A version X.Y.Z-label is a pre-release: its exe follows the beta channel of the update file. The update file goes into
# the site repository beside this one (..\ccsuite.github.io\update\cgw.json); commit and push it only after this script
# says every asset answered 200. Requires a clean, pushed working tree.
param([switch]$DryRun)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
$version = ([xml](Get-Content pom.xml)).project.version
$tag = "v$version"
$pre = $version -match '-'
$repo = 'ccsuite/cgwebproxy'
$update = Join-Path $PSScriptRoot '..\ccsuite.github.io\update\cgw.json'
$out = Join-Path $PSScriptRoot 'target\jr\release'
if (-not $DryRun -and @(git status --porcelain | Where-Object { $_ -match '^[ MADRCU?!]{2} ' })) { throw 'the working tree is not clean - commit and push first' }

$mvn = @('-q', '-Djrexe', '-Djr.source=url')
if ($pre) { $mvn += '-Djrexe.channel=beta' }
if (Test-Path $update) { $mvn += "-Djr.updateMergeFrom=$((Resolve-Path $update).Path)" }
& mvn @mvn clean verify
if ($LASTEXITCODE) { throw 'build failed' }
$assets = Get-ChildItem $out -File | Where-Object Name -ne 'cgw.update.json'
$assets | ForEach-Object { Write-Host ('  {0,-28} {1,7:N1} MB' -f $_.Name, ($_.Length / 1MB)) }
if ($DryRun) { Write-Host "dry run - nothing published. Assets are in $out"; return }

$base = "https://github.com/$repo/releases/download/$tag"
$notes = "Install on Windows, in cmd or PowerShell:`n`n    curl.exe -fLo cgw.exe $base/cgw.exe`n    .\cgw.exe install`n`nUpdate later with ``cgw update``."
if ($pre) { $notes += "`n`nThis is a pre-release (beta)." }
$notesFile = Join-Path $PSScriptRoot 'target\release-notes.md'
[IO.File]::WriteAllText($notesFile, $notes + "`n")
$flags = if ($pre) { @('--prerelease', '--latest=false') } else { @('--latest=true') }
# gh may print a notice on stderr, which must not stop the script; the exit code decides.
$prev = $ErrorActionPreference; $ErrorActionPreference = 'Continue'
& gh release create $tag @($assets.FullName) --repo $repo --title "cgw $version" --notes-file $notesFile --target (git rev-parse HEAD) @flags 2>&1 | ForEach-Object { "$_" } | Write-Host
$code = $LASTEXITCODE
$ErrorActionPreference = $prev
if ($code) { throw "gh release create failed ($code)" }
foreach ($a in $assets) {
    $status = (& curl.exe -s -L -o NUL -w '%{http_code}' "$base/$($a.Name)")
    if ($status -ne '200') { throw "$base/$($a.Name) answered $status - the site was NOT updated" }
}
Copy-Item (Join-Path $out 'cgw.update.json') $update -Force
Write-Host "release $tag published, every asset answered 200. Now commit and push the site repo."
