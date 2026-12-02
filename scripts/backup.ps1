param([string]$EnvFile, [string]$Project, [string]$Output = 'backups')
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath (Split-Path -Parent $PSScriptRoot)
$compose = @('compose')
if ($EnvFile) { $compose += @('--env-file', $EnvFile) }
if ($Project) { $compose += @('-p', $Project) }
$name = 'hamburg-study-' + (Get-Date -Format 'yyyyMMdd-HHmmssfff') + '-' + [guid]::NewGuid().ToString('N').Substring(0,8) + '.dump'
$containerFile = "/tmp/$name"
$folder = New-Item -ItemType Directory -Force -Path $Output
$partial = Join-Path $folder.FullName "$name.partial"
try {
  & docker @compose exec -T postgres sh -ec 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc -f "$1" && pg_restore --list "$1" >/dev/null' sh $containerFile
  if ($LASTEXITCODE) { throw 'Datenbanksicherung fehlgeschlagen.' }
  & docker @compose cp "postgres:$containerFile" $partial
  if ($LASTEXITCODE -or (Get-Item -LiteralPath $partial).Length -lt 100) { throw 'Die Sicherungsdatei konnte nicht vollständig kopiert werden.' }
  Rename-Item -LiteralPath $partial -NewName $name
  Write-Output (Join-Path $folder.FullName $name)
} finally {
  & docker @compose exec -T postgres rm -f $containerFile
}
