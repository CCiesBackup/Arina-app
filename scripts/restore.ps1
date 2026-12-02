param(
  [Parameter(Mandatory)][string]$Dump,
  [Parameter(Mandatory)][ValidatePattern('^[a-z][a-z0-9_]{0,62}$')][string]$Database,
  [string]$EnvFile,
  [string]$Project
)
$ErrorActionPreference = 'Stop'
$source = (Resolve-Path -LiteralPath $Dump).Path
Set-Location -LiteralPath (Split-Path -Parent $PSScriptRoot)
$compose = @('compose')
if ($EnvFile) { $compose += @('--env-file', $EnvFile) }
if ($Project) { $compose += @('-p', $Project) }
$containerFile = '/tmp/restore-' + [guid]::NewGuid().ToString('N') + '.dump'
try {
  & docker @compose cp $source "postgres:$containerFile"
  if ($LASTEXITCODE) { throw 'Die Sicherungsdatei konnte nicht kopiert werden.' }
  & docker @compose exec -T postgres sh -ec 'pg_restore --list "$1" >/dev/null && createdb -U "$POSTGRES_USER" "$2" && pg_restore -U "$POSTGRES_USER" --single-transaction --exit-on-error --no-owner --no-acl -d "$2" "$1"' sh $containerFile $Database
  if ($LASTEXITCODE) { throw 'Wiederherstellung fehlgeschlagen. Falls eine leere Zieldatenbank angelegt wurde, muss sie separat geprüft werden.' }
  Write-Output "Wiederhergestellte Datenbank: $Database"
} finally {
  & docker @compose exec -T postgres rm -f $containerFile
}
