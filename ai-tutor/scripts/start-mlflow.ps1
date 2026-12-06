param(
    [int]$Port = 5000,
    [string]$StateDirectory = 'E:\Projects\OnlineEducationPlatform\mlflow'
)

$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
if (-not (Test-Path 'E:\')) {
    throw 'Drive E: is required for the default MLflow data and uv cache locations.'
}
New-Item -ItemType Directory -Force -Path $StateDirectory | Out-Null
$env:UV_CACHE_DIR = 'E:\Caches\OnlineEducationPlatform\uv-ragas'
$env:UV_LINK_MODE = 'copy'
$env:PYTHONIOENCODING = 'utf-8'
New-Item -ItemType Directory -Force -Path $env:UV_CACHE_DIR | Out-Null
Push-Location $StateDirectory
try {
    uv run --project $projectRoot --locked --group eval mlflow server --host 127.0.0.1 --port $Port
} finally {
    Pop-Location
}
