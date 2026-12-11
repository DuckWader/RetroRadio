param([string] $Python = 'python')

$ErrorActionPreference = 'Stop'
$project = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$dist = Join-Path $project 'build\playlist-editor-dist'
$work = Join-Path $project 'app\build\playlist-editor-pyinstaller'
$web = Join-Path $PSScriptRoot 'web'

& $Python -m PyInstaller --noconfirm --onedir --console --noupx `
    --name RetroRadio-Playlist-Editor `
    --distpath $dist --workpath $work --specpath $work `
    --add-data "$web;web" `
    (Join-Path $PSScriptRoot 'playlist_editor.py')
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Copy-Item (Join-Path $PSScriptRoot 'README.txt') (Join-Path $dist 'RetroRadio-Playlist-Editor\README.txt') -Force
Write-Output "Built: $dist\RetroRadio-Playlist-Editor\RetroRadio-Playlist-Editor.exe"
