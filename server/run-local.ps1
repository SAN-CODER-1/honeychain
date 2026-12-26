# Local development helper (Windows PowerShell).
# Loads the gitignored .env file into THIS process, then starts Spring Boot.
# Values are never printed. Run from any directory: & "D:\honey chain\honeychain-server\run-local.ps1"

$envFile = Join-Path $PSScriptRoot '.env'
if (-not (Test-Path $envFile)) {
    Write-Error "Missing $envFile. Copy .env.example to .env and fill in the four values."
    exit 1
}

$required = @('DB_URL', 'DB_USER', 'DB_PASSWORD', 'SUPABASE_URL')
$values = @{}

foreach ($rawLine in Get-Content $envFile) {
    $line = $rawLine.Trim()
    if (-not $line -or $line.StartsWith('#')) { continue }

    $separator = $line.IndexOf('=')
    if ($separator -lt 1) { continue }

    $key = $line.Substring(0, $separator).Trim()
    $value = $line.Substring($separator + 1).Trim()

    # Strip one layer of matching quotes if present.
    if ($value.Length -ge 2) {
        $first = $value[0]
        $last = $value[$value.Length - 1]
        if (($first -eq '"' -and $last -eq '"') -or ($first -eq "'" -and $last -eq "'")) {
            $value = $value.Substring(1, $value.Length - 2)
        }
    }
    $values[$key] = $value
}

foreach ($key in $required) {
    if (-not $values.ContainsKey($key) -or [string]::IsNullOrWhiteSpace($values[$key])) {
        Write-Error "Missing or empty '$key' in .env"
        exit 1
    }
    [Environment]::SetEnvironmentVariable($key, $values[$key], 'Process')
}

Write-Host "Loaded from .env (values hidden): $($required -join ', ')"

# Local-only ESP32 simulator seeding endpoint (dashboard Device Simulator page).
# Never enable this for production deployments.
if ([string]::IsNullOrWhiteSpace($env:DEVICE_SIMULATOR_ENABLED)) {
    $env:DEVICE_SIMULATOR_ENABLED = 'true'
}

Set-Location $PSScriptRoot
& mvn spring-boot:run
exit $LASTEXITCODE
