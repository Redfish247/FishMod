param([ValidateSet('alpha', 'beta')][string]$Channel = 'alpha')
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
Set-Location $root

$props = Get-Content "$root\versions\26.2\gradle.properties"
$jarLine = $props | Where-Object { $_ -match '^mod_version=.+-26\.2$' } | Select-Object -First 1
$relLine = $props | Where-Object { $_ -match '^modrinth_version=\d+(\.\d+)*$' } | Select-Object -First 1
if (-not $jarLine -or -not $relLine) { Write-Output "ABORT: mod_version or modrinth_version missing in versions/26.2/gradle.properties"; exit 1 }
$null = $jarLine -match '^mod_version=(.+)-26\.2$'
$jar = $Matches[1]
$p = @(($relLine -replace '^modrinth_version=', '') -split '\.') + @('0', '0') | Select-Object -First 3
$mm = "$($p[0]).$($p[1])"

$prev = git tag --list "modrinth-*-$Channel" --sort=-creatordate | Select-Object -First 1
if ($prev -and (git rev-list -n 1 $prev) -eq (git rev-parse HEAD)) { Write-Output "ABORT: nothing new since $prev, run /deploy first"; exit 1 }
$n = [int]$p[2]
foreach ($t in git tag --list "modrinth-$mm.*") { if ($t -match '\.(\d+)-(alpha|beta)$' -and [int]$Matches[1] -gt $n) { $n = [int]$Matches[1] } }
$ver = "$mm.$('{0:D2}' -f ($n + 1))"
$num = "$ver-$Channel"
$name = "FishMod $ver $((Get-Culture).TextInfo.ToTitleCase($Channel))"

$range = if ($prev) { "$prev..HEAD" } else { 'HEAD~15..HEAD' }
$log = @(git log --no-merges --format='- %s' $range | Where-Object { $_ -notmatch '^- Ship ' })
if ($log.Count -eq 0) { $log = @('- Small fixes') }
$env:CHANGELOG = ((@("**$name**, not a full release (jar $jar).", '') + $log) -join "`n")

$gp = @("-Pmodrinth_channel=$Channel", "-Pmodrinth_version=$num", "-Pmodrinth_name=$name")
& "$root\gradlew.bat" -q ':26.2:modrinth' @gp
if ($LASTEXITCODE -ne 0) { Write-Output "ABORT: 26.2 upload failed, nothing published"; exit 1 }
& "$root\gradlew.bat" -q -Pwith263 ':26.3:modrinth' @gp
if ($LASTEXITCODE -ne 0) { Write-Output "ABORT: 26.3 upload failed ($num 26.2 is already up)"; exit 1 }

git tag "modrinth-$num"
Write-Output "UPLOADED $name ($num, jar $jar, 26.2 + 26.3, $($log.Count) changes): https://modrinth.com/mod/fishmod/version/$num"
