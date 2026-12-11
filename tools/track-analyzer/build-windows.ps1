param([string] $Python = 'python', [string] $Dist = 'build/track-analyzer-dist')

$ErrorActionPreference = 'Stop'
$sslDirectory = & $Python -X utf8 -c 'import json, pathlib, ssl; print(json.dumps(str(pathlib.Path(ssl.__file__).parent)))' | ConvertFrom-Json
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
$denylist = Join-Path $sslDirectory 'codex-rejected-cas.pem'
$tlsOptions = @()
if (Test-Path -LiteralPath $denylist) {
    $tlsOptions = @('--add-data', "$($denylist):.", '--runtime-hook', (Join-Path $PSScriptRoot 'packaged_tls.py'))
}
& $Python -m PyInstaller --noconfirm --onedir --console --noupx --name RetroRadio-Analyzer `
    --distpath $Dist --workpath app/build/analysis-pyinstaller --specpath app/build/analysis-pyinstaller `
    @tlsOptions (Join-Path $PSScriptRoot 'analyzer.py')
exit $LASTEXITCODE
