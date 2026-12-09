$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
Write-Host ''
Write-Host '클라우드플레어에서 만든 API 토큰을 붙여 넣고 Enter를 누르세요.' -ForegroundColor Yellow
Write-Host '(붙여 넣어도 화면에 글자가 보이지 않는 게 정상이에요. 마우스 오른쪽 클릭이 붙여 넣기예요.)'
$sec = Read-Host '토큰' -AsSecureString
$env:CLOUDFLARE_API_TOKEN = [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($sec))
if (-not $env:CLOUDFLARE_API_TOKEN) { Write-Host '토큰이 비어 있어요. 다시 실행해 주세요.' -ForegroundColor Red; exit 1 }
$toml = Get-Content wrangler.toml -Raw
if ($toml -match 'REPLACE_ME') {
  Write-Host '사진 보관함(KV)을 만드는 중...' -ForegroundColor Cyan
  $out = (npx --yes wrangler@4 kv namespace create PHOTOS 2>&1 | Out-String)
  Write-Host $out
  $m = [regex]::Match($out, '"?id"?\s*[=:]\s*"([0-9a-f]{32})"')
  if (-not $m.Success) { Write-Host '보관함을 만들지 못했어요. 위 내용을 Claude에게 알려 주세요.' -ForegroundColor Red; exit 1 }
  $toml = $toml -replace 'REPLACE_ME', $m.Groups[1].Value
  [IO.File]::WriteAllText((Join-Path $PSScriptRoot 'wrangler.toml'), $toml)
}
Write-Host '서버를 올리는 중...' -ForegroundColor Cyan
npx --yes wrangler@4 deploy
Write-Host ''
Write-Host '끝났어요! 이 창은 닫아도 돼요.' -ForegroundColor Green
