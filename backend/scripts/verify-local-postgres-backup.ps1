param(
    [ValidatePattern('^[a-z0-9][a-z0-9_-]*$')]
    [string]$ProjectName,
    [string]$EnvFile,
    [string]$OutputDirectory = (Join-Path ([IO.Path]::GetTempPath()) 'crm-local-backups')
)

$ErrorActionPreference = 'Stop'
$compose = @('compose')
if ($ProjectName) { $compose += @('-p', $ProjectName) }
if ($EnvFile) { $compose += @('--env-file', (Resolve-Path -LiteralPath $EnvFile).Path) }
$outputPath = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputDirectory)

function Invoke-Compose {
    & docker @compose @args
    if ($LASTEXITCODE -ne 0) { throw "Docker Compose command failed with exit code $LASTEXITCODE" }
}

$id = [Guid]::NewGuid().ToString('N').Substring(0, 12)
$restoreDb = "crm_ops07_restore_$id"
$dumpPath = "/tmp/crm-ops07-$id.dump"
$archive = Join-Path $outputPath "crm-ops07-$id.dump"
$restoreCreated = $false
$dumpStarted = $false

$snapshotSql = @'
SELECT 'migration:' || version || ':' || success
FROM flyway_schema_history WHERE version IS NOT NULL
UNION ALL
SELECT 'state:' || state || ':' || count(*) FROM integration_events GROUP BY state
UNION ALL
SELECT 'lead-links:' || count(*) FROM integration_events e JOIN leads l ON l.id = e.lead_id
UNION ALL
SELECT 'activity-links:' || count(*) FROM integration_events e JOIN activities a ON a.id = e.activity_id
UNION ALL
SELECT 'leads:' || count(*) FROM leads
ORDER BY 1;
'@

Push-Location (Join-Path $PSScriptRoot '../..')
try {
    $config = Invoke-Compose config --format json | ConvertFrom-Json
    $profiles = $config.services.backend.environment.SPRING_PROFILES_ACTIVE -split ',' | ForEach-Object { $_.Trim() }
    if ('dev' -notin $profiles) { throw 'Use the local Compose project with the dev profile for this drill.' }
    if (Invoke-Compose ps --status running -q backend) {
        throw 'Stop the local backend before comparing the backup and restored database.'
    }
    if (!(Invoke-Compose ps --status running -q postgres)) {
        throw 'Start the local PostgreSQL service before running the backup drill.'
    }

    $sourceDb = $config.services.postgres.environment.POSTGRES_DB
    $dbUser = $config.services.postgres.environment.POSTGRES_USER
    if (!$sourceDb -or !$dbUser) { throw 'The Compose PostgreSQL database and user must be configured.' }
    New-Item -ItemType Directory -Path $outputPath -Force | Out-Null

    $before = @(Invoke-Compose exec -T postgres psql -X -v ON_ERROR_STOP=1 -At -U $dbUser -d $sourceDb -c $snapshotSql)
    $dumpStarted = $true
    Invoke-Compose exec -T postgres pg_dump -Fc -U $dbUser -d $sourceDb -f $dumpPath
    Invoke-Compose cp "postgres:${dumpPath}" $archive

    Invoke-Compose exec -T postgres createdb -U $dbUser --template=template0 $restoreDb
    $restoreCreated = $true
    Invoke-Compose exec -T postgres pg_restore --exit-on-error --single-transaction --no-owner --no-privileges -U $dbUser -d $restoreDb $dumpPath
    $after = @(Invoke-Compose exec -T postgres psql -X -v ON_ERROR_STOP=1 -At -U $dbUser -d $restoreDb -c $snapshotSql)
    if (Compare-Object -ReferenceObject $before -DifferenceObject $after) {
        throw "Restore verification did not match the source. Archive retained at $archive"
    }
    Write-Output 'Restore verified against migration history, event states, Lead count, and event links.'
    $after
    Write-Output "Backup archive: $archive"
} finally {
    try {
        if ($restoreCreated) {
            Invoke-Compose exec -T postgres dropdb -U $dbUser $restoreDb
        }
    } finally {
        try {
            if ($dumpStarted) { Invoke-Compose exec -T postgres rm -f -- $dumpPath }
        } finally {
            Pop-Location
        }
    }
}
