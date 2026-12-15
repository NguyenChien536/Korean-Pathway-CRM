param(
    [ValidatePattern('^[a-z0-9][a-z0-9_-]*$')]
    [string]$ProjectName,
    [string]$EnvFile,
    [string]$DemoAdminPassword = 'Admin123!'
)

$ErrorActionPreference = 'Stop'
$compose = @('compose')
if ($ProjectName) { $compose += @('-p', $ProjectName) }
if ($EnvFile) { $compose += @('--env-file', (Resolve-Path -LiteralPath $EnvFile).Path) }

function Invoke-Compose {
    & docker @compose @args
    if ($LASTEXITCODE -ne 0) { throw "Docker Compose failed with exit code $LASTEXITCODE" }
}

function Send-Webhook([string]$Body) {
    $bytes = [Text.Encoding]::UTF8.GetBytes($Body)
    $signature = [BitConverter]::ToString($signer.ComputeHash($bytes)).Replace('-', '').ToLowerInvariant()
    $reply = Invoke-WebRequest -UseBasicParsing -Uri "$api/api/v1/webhooks/mock/leads" -Method Post `
        -ContentType 'application/json' -Headers @{ 'X-Webhook-Signature' = $signature } -Body $bytes
    if ($reply.StatusCode -ne 202) { throw 'Expected the mock webhook to return HTTP 202.' }
    $content = if ($reply.Content -is [byte[]]) {
        [Text.Encoding]::UTF8.GetString($reply.Content)
    } else {
        $reply.Content
    }
    ($content | ConvertFrom-Json).result
}

Push-Location (Join-Path $PSScriptRoot '../..')
try {
    $config = Invoke-Compose config --format json | ConvertFrom-Json
    $settings = $config.services.backend.environment
    $profiles = $settings.SPRING_PROFILES_ACTIVE -split ',' | ForEach-Object { $_.Trim() }
    if ('dev' -notin $profiles -or $settings.MOCK_WEBHOOK_ENABLED -ne 'true' -or
        $settings.MOCK_WEBHOOK_WORKER_ENABLED -ne 'true' -or !$settings.MOCK_WEBHOOK_SECRET) {
        throw 'Run the local dev Compose project with the mock webhook and worker enabled.'
    }
    $binding = Invoke-Compose port backend 8081
    if ($binding -notmatch '^127\.0\.0\.1:\d+$') {
        throw 'The demo expects the Compose backend to be published on 127.0.0.1.'
    }
    $api = "http://$binding/crm-korean"
    $health = Invoke-RestMethod -Uri "$api/actuator/health" -TimeoutSec 10
    if ($health.status -ne 'UP') { throw 'The local backend is not healthy.' }

    $login = @{ username = 'admin'; password = $DemoAdminPassword } | ConvertTo-Json -Compress
    $auth = Invoke-RestMethod -Uri "$api/api/v1/auth/token" -Method Post -ContentType 'application/json' -Body $login
    if (!$auth.result.accessToken) { throw 'Demo administrator login did not return an access token.' }

    $submission = @{
        accountId = 'portfolio-demo'
        externalKey = 'demo-' + [Guid]::NewGuid().ToString('N')
        fullName = 'Portfolio Demo Lead'
        phone = '+849' + (Get-Random -Minimum 10000000 -Maximum 100000000)
    } | ConvertTo-Json -Compress

    $signer = [Security.Cryptography.HMACSHA256]::new([Text.Encoding]::UTF8.GetBytes($settings.MOCK_WEBHOOK_SECRET))
    try {
        $first = Send-Webhook $submission
        $replay = Send-Webhook $submission
    } finally {
        $signer.Dispose()
    }
    if (!$first.eventId -or $first.duplicate -or !$replay.duplicate -or $replay.eventId -ne $first.eventId) {
        throw 'The initial delivery and replay did not resolve to exactly one accepted event.'
    }

    $eventId = [Guid]$first.eventId
    $database = $config.services.postgres.environment
    $query = "SELECT json_build_object('state', state, 'leadId', lead_id, 'reason', last_error_code) FROM integration_events WHERE id = '$eventId';"
    $event = $null
    for ($i = 0; $i -lt 20; $i++) {
        $event = Invoke-Compose exec -T postgres psql -X -v ON_ERROR_STOP=1 -At -U $database.POSTGRES_USER -d $database.POSTGRES_DB -c $query |
            ConvertFrom-Json
        if ($event.state -in @('DONE', 'REVIEW', 'DEAD')) { break }
        Start-Sleep -Seconds 1
    }
    if ($event.state -ne 'DONE' -or !$event.leadId) {
        throw "Expected a new Lead, event $eventId ended in state '$($event.state)' with reason '$($event.reason)'."
    }

    $lead = (Invoke-RestMethod -Uri "$api/api/v1/leads/$($event.leadId)" `
        -Headers @{ Authorization = "Bearer $($auth.result.accessToken)" }).result
    if ($lead.id -ne $event.leadId -or $lead.status -ne 'OPEN' -or $lead.assignedTo) {
        throw 'Expected an unassigned OPEN Lead visible to the demo administrator.'
    }
    "Webhook accepted and replayed with one event ID: $eventId"
    "Worker created an unassigned OPEN Lead: $($lead.id)"
    'System Admin read the Lead through the authenticated API.'
} finally {
    Pop-Location
}
