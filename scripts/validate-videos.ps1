param([string]$ControlUrl = 'http://127.0.0.1:18081', [switch]$Development)
$ErrorActionPreference = 'Stop'
$password = Read-Host 'Passwort der Studienleitung' -AsSecureString
$headers = @{'X-Study-Request' = '1'}
$body = @{password = [System.Net.NetworkCredential]::new('', $password).Password} | ConvertTo-Json
Remove-Variable password
Invoke-RestMethod "$ControlUrl/api/admin/login" -Method Post -Headers $headers -ContentType 'application/json' -Body $body -SessionVariable studyAuth | Out-Null
Remove-Variable body
$real = (-not $Development).ToString().ToLowerInvariant()
try {
  $result = Invoke-RestMethod "$ControlUrl/api/admin/videos/validate?real=$real" -Method Post -Headers $headers -WebSession $studyAuth
  $result | ConvertTo-Json -Depth 6
  if (-not $result.ready -and -not $Development) { exit 1 }
} finally {
  Invoke-RestMethod "$ControlUrl/api/admin/logout" -Method Post -Headers $headers -WebSession $studyAuth | Out-Null
}
