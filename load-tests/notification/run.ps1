[CmdletBinding()]
param(
    [ValidateSet('e2e', 'api-load', 'tg-burst', 'all')]
    [string]$Scenario = 'e2e',

    [ValidateSet('ramp-up', 'fixed', 'spike', 'peak')]
    [string]$Profile = 'ramp-up',

    [ValidateSet('postman-perf', 'postman-collection')]
    [string]$LoadRunner = 'postman-perf',

    [int]$PeakVu = 15,
    [int]$BaseVu = 3,
    [int]$DurationMinutes = 1,
    [int]$LoadPlayers = 10,
    [int]$Iterations = 20,

    [int]$BurstCount = 9,

    [ValidateSet('mixed', 'digest', 'news', 'trades')]
    [string]$BurstMode = 'mixed',

    [string]$ApiKey = $env:LOLANCE_API_KEY,
    [string]$Email = $env:LOLANCE_EMAIL,
    [string]$Password = $env:LOLANCE_PASSWORD,
    [string]$AdminToken = $env:ADMIN_TOKEN,
    [string]$Ticker = '',

    [string]$BaseUrl = 'http://localhost:8084',
    [string]$ExchangeUrl = 'http://localhost:8081',
    [string]$HypeNewsUrl = 'http://localhost:8092',
    [string]$MarketDataUrl = 'http://localhost:8083',

    [int]$P95ThresholdMs = 500,
    [double]$MaxErrorRatePct = 1,
    [int]$WaitDrainSeconds = 15,
    [switch]$Force
)

$ErrorActionPreference = 'Stop'

function Get-RepoRoot {
    return (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
}

function Read-DotEnvValue {
    param(
        [string]$FilePath,
        [string]$Key
    )
    if (-not (Test-Path $FilePath)) {
        return ''
    }
    foreach ($line in (Get-Content -Path $FilePath -Encoding UTF8)) {
        $trimmed = $line.Trim()
        if ($trimmed -eq '' -or $trimmed.StartsWith('#')) {
            continue
        }
        $idx = $trimmed.IndexOf('=')
        if ($idx -le 0) {
            continue
        }
        $k = $trimmed.Substring(0, $idx).Trim()
        if ($k -eq $Key) {
            $v = $trimmed.Substring($idx + 1).Trim()
            if (($v.StartsWith('"') -and $v.EndsWith('"')) -or ($v.StartsWith("'") -and $v.EndsWith("'"))) {
                $v = $v.Substring(1, $v.Length - 2)
            }
            return $v
        }
    }
    return ''
}

function Write-Utf8NoBom {
    param(
        [string]$Path,
        [string]$Content
    )
    $enc = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllText($Path, $Content, $enc)
}

function Escape-YamlSingleQuoted {
    param([string]$Value)
    if ($null -eq $Value) {
        return "''"
    }
    return "'" + $Value.Replace("'", "''") + "'"
}

function Get-NotificationMetricsSnapshot {
    param([string]$Url)
    $metrics = @{}
    $names = @(
        'notification_kafka_consumed_total',
        'notification_rabbit_published_total',
        'notification_sent_total',
        'notification_rate_limited_total',
        'notification_retry_total',
        'notification_dedup_skipped_total',
        'notification_digest_enqueued_total',
        'notification_circuit_breaker_open_total',
        'notification_dlq_size',
        'notification_telegram_requests_total'
    )
    foreach ($n in $names) {
        $metrics[$n] = 0.0
    }
    try {
        $resp = Invoke-WebRequest -UseBasicParsing -Uri ($Url.TrimEnd('/') + '/actuator/prometheus') -TimeoutSec 5
        $lines = $resp.Content -split "`n"
        foreach ($line in $lines) {
            $t = $line.Trim()
            if ($t -eq '' -or $t.StartsWith('#')) {
                continue
            }
            foreach ($n in $names) {
                if ($t.StartsWith($n + '{') -or $t.StartsWith($n + ' ')) {
                    $parts = $t -split '\s+'
                    if ($parts.Length -ge 2) {
                        $val = 0.0
                        if ([double]::TryParse($parts[$parts.Length - 1], [System.Globalization.NumberStyles]::Float, [System.Globalization.CultureInfo]::InvariantCulture, [ref]$val)) {
                            $metrics[$n] = $metrics[$n] + $val
                        }
                    }
                    break
                }
            }
        }
    } catch {
        Write-Warning ("Could not fetch Prometheus metrics: " + $_.Exception.Message)
    }
    return $metrics
}

function Print-MetricsDelta {
    param(
        [hashtable]$Before,
        [hashtable]$After
    )
    Write-Host ""
    Write-Host "=== Notification Service Prometheus Metrics (Before -> After / Delta) ===" -ForegroundColor Cyan
    $ordered = @(
        'notification_kafka_consumed_total',
        'notification_rabbit_published_total',
        'notification_sent_total',
        'notification_telegram_requests_total',
        'notification_rate_limited_total',
        'notification_retry_total',
        'notification_dedup_skipped_total',
        'notification_digest_enqueued_total',
        'notification_circuit_breaker_open_total',
        'notification_dlq_size'
    )
    foreach ($name in $ordered) {
        $b = $Before[$name]
        $a = $After[$name]
        $d = $a - $b
        $line = "{0,-42} {1,8:N0} -> {2,8:N0}  (delta: {3:+#;-#;0})" -f $name, $b, $a, $d
        Write-Host $line
    }
}

function Discover-LiquidTicker {
    param([string]$ExUrl)
    $instruments = Invoke-RestMethod -Uri ($ExUrl.TrimEnd('/') + '/api/instruments') -Method Get -TimeoutSec 10
    if (-not $instruments -or $instruments.Count -eq 0) {
        throw "No instruments returned by exchange-service at $ExUrl"
    }
    foreach ($inst in $instruments) {
        if ($inst.status -ne 'TRADING') {
            continue
        }
        try {
            $ob = Invoke-RestMethod -Uri ($ExUrl.TrimEnd('/') + '/api/orderbook/' + $inst.ticker + '?depth=5') -Method Get -TimeoutSec 5
            if ($ob.bids -and $ob.bids.Count -gt 0 -and $ob.asks -and $ob.asks.Count -gt 0) {
                if ([long]$ob.asks[0].priceMinor -gt [long]$ob.bids[0].priceMinor) {
                    return $inst.ticker
                }
            }
        } catch {
            continue
        }
    }
    # Fallback to first TRADING instrument if none has two-sided spread right now
    foreach ($inst in $instruments) {
        if ($inst.status -eq 'TRADING') {
            return $inst.ticker
        }
    }
    throw "No TRADING instrument found on exchange-service."
}

function Resolve-PlayerAuth {
    param(
        [string]$ExUrl,
        [string]$Key,
        [string]$UserEmail,
        [string]$UserPassword
    )
    if (-not [string]::IsNullOrWhiteSpace($Key)) {
        return @{ apiKey = $Key.Trim(); accessToken = '' }
    }
    if (-not [string]::IsNullOrWhiteSpace($UserEmail) -and -not [string]::IsNullOrWhiteSpace($UserPassword)) {
        $loginBody = @{ email = $UserEmail.Trim(); password = $UserPassword } | ConvertTo-Json -Compress
        $resp = Invoke-RestMethod -Uri ($ExUrl.TrimEnd('/') + '/api/auth/login') -Method Post -ContentType 'application/json' -Body $loginBody -TimeoutSec 10
        if ([string]::IsNullOrWhiteSpace($resp.accessToken)) {
            throw "Login succeeded but accessToken was empty."
        }
        return @{ apiKey = ''; accessToken = $resp.accessToken }
    }
    throw @"
Player credentials required for '$Scenario' (to trigger notifications to your linked Telegram bot).
Pass either:
  -ApiKey "<your-player-api-key>"
or:
  -Email "<your-email>" -Password "<your-password>"
(Or set LOLANCE_API_KEY / LOLANCE_EMAIL + LOLANCE_PASSWORD env vars.)
"@
}

function Write-RuntimeEnvironment {
    param(
        [string]$Path,
        [hashtable]$Values
    )
    $lines = New-Object System.Collections.Generic.List[string]
    $lines.Add('name: Notification-Runtime')
    $lines.Add('values:')
    foreach ($entry in $Values.GetEnumerator()) {
        $isSecret = ($entry.Key -in @('adminToken', 'apiKey', 'userApiKey', 'accessToken', 'loadApiKey'))
        $typeStr = 'default'
        if ($isSecret) {
            $typeStr = 'secret'
        }
        $lines.Add('  - key: ' + $entry.Key)
        $lines.Add('    value: ' + (Escape-YamlSingleQuoted ([string]$entry.Value)))
        $lines.Add('    enabled: true')
        $lines.Add('    type: ' + $typeStr)
    }
    Write-Utf8NoBom -Path $Path -Content ($lines -join "`n")
}

function Ensure-PlayerSubscription {
    param(
        [string]$NotifUrl,
        [hashtable]$Headers,
        [string]$BodyJson
    )
    try {
        $null = Invoke-WebRequest -UseBasicParsing -Uri ($NotifUrl.TrimEnd('/') + '/api/subscriptions') -Method Post -Headers $Headers -ContentType 'application/json' -Body $BodyJson -TimeoutSec 10
    } catch {
        $resp = $_.Exception.Response
        if ($null -ne $resp -and ([int]$resp.StatusCode -eq 409)) {
            return
        }
        throw
    }
}

$repoRoot = Get-RepoRoot
$postmanCmd = Get-Command postman -ErrorAction SilentlyContinue
if ($null -eq $postmanCmd) {
    throw "Postman CLI ('postman') not found on PATH."
}

# 1. Health check
try {
    $health = Invoke-RestMethod -Uri ($BaseUrl.TrimEnd('/') + '/actuator/health') -Method Get -TimeoutSec 5
    if ($health.status -ne 'UP') {
        throw "notification-service health status is '$($health.status)' (expected UP)."
    }
} catch {
    throw "notification-service is not reachable at $BaseUrl. Ensure Docker stack is running. Error: $($_.Exception.Message)"
}

# 2. Admin token fallback from deploy/.env
if ([string]::IsNullOrWhiteSpace($AdminToken)) {
    $deployEnvPath = Join-Path $repoRoot 'deploy\.env'
    $AdminToken = Read-DotEnvValue -FilePath $deployEnvPath -Key 'ADMIN_TOKEN'
}
if ([string]::IsNullOrWhiteSpace($AdminToken)) {
    throw "ADMIN_TOKEN not provided and not found in deploy/.env."
}

# 3. Safety guard for tg-burst
if (($Scenario -eq 'tg-burst' -or $Scenario -eq 'all') -and $BurstCount -gt 30 -and -not $Force) {
    throw "BurstCount=$BurstCount exceeds 30 real Telegram messages to one chat (Telegram enforces ~20 msg/min per chat and returns 429). Pass -Force if you intentionally want to test 429/retry behavior."
}

# 4. Discover ticker if omitted
if ([string]::IsNullOrWhiteSpace($Ticker)) {
    $Ticker = Discover-LiquidTicker -ExUrl $ExchangeUrl
}

$runTag = (Get-Date).ToUniversalTime().ToString('yyyyMMdd-HHmmss')
$reportsDir = Join-Path $PSScriptRoot 'reports'
$tmpDir = Join-Path $PSScriptRoot '.tmp'
New-Item -ItemType Directory -Force -Path $reportsDir | Out-Null
New-Item -ItemType Directory -Force -Path $tmpDir | Out-Null

$tmpEnvPath = Join-Path $tmpDir 'runtime.environment.yaml'
$loadCsvPath = Join-Path $tmpDir 'load-players.csv'

$needsPlayerAuth = ($Scenario -in @('e2e', 'tg-burst', 'all'))
$playerAuth = @{ apiKey = ''; accessToken = '' }
if ($needsPlayerAuth) {
    $playerAuth = Resolve-PlayerAuth -ExUrl $ExchangeUrl -Key $ApiKey -UserEmail $Email -UserPassword $Password
}

Write-Host "Target: $BaseUrl | Exchange: $ExchangeUrl | HypeNews: $HypeNewsUrl | Ticker: $Ticker | Scenario: $Scenario" -ForegroundColor Green

$metricsBefore = Get-NotificationMetricsSnapshot -Url $BaseUrl
$overallExit = 0

try {
    $envValues = @{
        baseUrl       = $BaseUrl
        exchangeUrl   = $ExchangeUrl
        hypeNewsUrl   = $HypeNewsUrl
        marketDataUrl = $MarketDataUrl
        adminToken    = $AdminToken
        apiKey        = $playerAuth.apiKey
        userApiKey    = $playerAuth.apiKey
        accessToken   = $playerAuth.accessToken
        loadApiKey    = ''
        ticker        = $Ticker
        subscriptionId = ''
        runTag        = $runTag
        bestBid       = ''
        bestAsk       = ''
    }
    Write-RuntimeEnvironment -Path $tmpEnvPath -Values $envValues

    if ($Scenario -eq 'e2e' -or $Scenario -eq 'all') {
        Write-Host "`n>>> Running Scenario: e2e (Notification-E2E-Telegram)..." -ForegroundColor Yellow
        $e2eCol = Join-Path $repoRoot 'postman\collections\Notification-E2E-Telegram'
        $prevEap = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        & postman collection run $e2eCol -e $tmpEnvPath --no-report-events
        $e2eExit = $LASTEXITCODE
        $ErrorActionPreference = $prevEap
        if ($e2eExit -ne 0) {
            $overallExit = $e2eExit
            Write-Host "E2E collection run failed with exit code $e2eExit" -ForegroundColor Red
        }
    }

    if ($Scenario -eq 'api-load' -or $Scenario -eq 'all') {
        $effectivePlayers = $LoadPlayers
        if ($LoadRunner -eq 'postman-perf' -and $effectivePlayers -lt $PeakVu) {
            $effectivePlayers = $PeakVu
            Write-Host "Adjusted LoadPlayers to $effectivePlayers (>= PeakVu=$PeakVu) for full VU isolation." -ForegroundColor DarkYellow
        }
        Write-Host "`n>>> Preparing $effectivePlayers throwaway players for Scenario: api-load ($LoadRunner)..." -ForegroundColor Yellow
        $csvLines = New-Object System.Collections.Generic.List[string]
        $csvLines.Add('loadApiKey')
        $adminHeaders = @{ 'X-Admin-Token' = $AdminToken }
        $firstKey = ''
        for ($i = 1; $i -le $effectivePlayers; $i++) {
            $pBody = @{ displayName = "notif-load-$runTag-$i"; kind = 'HUMAN' } | ConvertTo-Json -Compress
            $pResp = Invoke-RestMethod -Uri ($ExchangeUrl.TrimEnd('/') + '/admin/players') -Method Post -Headers $adminHeaders -ContentType 'application/json' -Body $pBody -TimeoutSec 10
            if ([string]::IsNullOrWhiteSpace($pResp.apiKey)) {
                throw "Failed to create throwaway load player #$i"
            }
            if ($firstKey -eq '') {
                $firstKey = $pResp.apiKey
            }
            $csvLines.Add($pResp.apiKey)
        }
        Write-Utf8NoBom -Path $loadCsvPath -Content ($csvLines -join "`n")

        $envValues['loadApiKey'] = $firstKey
        Write-RuntimeEnvironment -Path $tmpEnvPath -Values $envValues

        $loadCol = Join-Path $repoRoot 'postman\collections\Notification-API-Load'

        if ($LoadRunner -eq 'postman-collection') {
            Write-Host ">>> Running Scenario: api-load via postman collection run (iterations=$Iterations, players=$effectivePlayers)..." -ForegroundColor Yellow
            $prevEap = $ErrorActionPreference
            $ErrorActionPreference = 'Continue'
            & postman collection run $loadCol -e $tmpEnvPath -d $loadCsvPath -n $Iterations --no-report-events
            $colExit = $LASTEXITCODE
            $ErrorActionPreference = $prevEap
            if ($colExit -ne 0) {
                $overallExit = $colExit
                Write-Host "API collection load run failed with exit code $colExit" -ForegroundColor Red
            }
        } else {
            $ndjsonPath = Join-Path $reportsDir ("api-load-$runTag.ndjson")

            $perfArgs = @(
                'performance', 'run', $loadCol,
                '-e', $tmpEnvPath,
                '--data-file', $loadCsvPath,
                '--load-profile', $Profile,
                '--peak-vu', "$PeakVu",
                '--duration', "$DurationMinutes",
                '--pass-if', "less_than(p95, $P95ThresholdMs)",
                '--pass-if', "less_than(error_rate, $MaxErrorRatePct)",
                '--output', 'ndjson'
            )
            if ($Profile -ne 'fixed') {
                $perfArgs += @('--base-vu', "$BaseVu")
            }

            Write-Host ">>> Running Scenario: api-load (profile=$Profile, peakVU=$PeakVu, duration=${DurationMinutes}m)..." -ForegroundColor Yellow
            $prevEap = $ErrorActionPreference
            $ErrorActionPreference = 'Continue'
            $ndjsonLines = & postman @perfArgs 2>&1
            $perfExit = $LASTEXITCODE
            $ErrorActionPreference = $prevEap
            $ndjsonText = ($ndjsonLines | ForEach-Object { $_.ToString() }) -join "`n"
            Write-Utf8NoBom -Path $ndjsonPath -Content $ndjsonText

            $errorLine = $ndjsonLines | ForEach-Object { $_.ToString() } | Where-Object { $_ -match '"event"\s*:\s*"error"' } | Select-Object -Last 1
            if ($errorLine) {
                Write-Host "Performance runner error: $errorLine" -ForegroundColor Red
                if ($errorLine -match 'critical system metrics breach: memory') {
                    Write-Host "Hint: Host RAM exceeded 95% (Docker stack + Postman DuckDB runner). Re-run with -LoadRunner postman-collection or lower Docker memory." -ForegroundColor DarkYellow
                }
            }

            $summaryLine = $ndjsonLines | ForEach-Object { $_.ToString() } | Where-Object { $_ -match '"event"\s*:\s*"summary"' } | Select-Object -Last 1
            if ($summaryLine) {
                try {
                    $summaryObj = $summaryLine | ConvertFrom-Json
                    Write-Host "=== Performance Summary ($ndjsonPath) ===" -ForegroundColor Cyan
                    Write-Host ($summaryObj | ConvertTo-Json -Depth 6)
                } catch {
                    Write-Host $summaryLine
                }
            } else {
                $lastProgress = $ndjsonLines | ForEach-Object { $_.ToString() } | Where-Object { $_ -match '"event"\s*:\s*"progress"' } | Select-Object -Last 1
                if ($lastProgress) {
                    Write-Host "Last progress: $lastProgress" -ForegroundColor DarkCyan
                }
                Write-Host "Performance output saved to $ndjsonPath"
            }

            if ($perfExit -ne 0) {
                $overallExit = $perfExit
                Write-Host "API load test failed or violated thresholds (exit code $perfExit)" -ForegroundColor Red
            }
        }
    }

    if ($Scenario -eq 'tg-burst' -or $Scenario -eq 'all') {
        Write-Host "`n>>> Preparing subscriptions for Scenario: tg-burst (mode=$BurstMode, count=$BurstCount)..." -ForegroundColor Yellow
        $authHeaders = @{}
        if (-not [string]::IsNullOrWhiteSpace($playerAuth.apiKey)) {
            $authHeaders['X-API-Key'] = $playerAuth.apiKey
        } else {
            $authHeaders['Authorization'] = 'Bearer ' + $playerAuth.accessToken
        }

        # Verify Telegram linked
        $tgStatus = Invoke-RestMethod -Uri ($BaseUrl.TrimEnd('/') + '/api/telegram/status') -Method Get -Headers $authHeaders -TimeoutSec 10
        if (-not $tgStatus.linked) {
            throw "Player account is NOT linked to Telegram. Link it in Telegram bot first (/start <code>)."
        }

        if ($BurstMode -eq 'mixed' -or $BurstMode -eq 'digest') {
            Ensure-PlayerSubscription -NotifUrl $BaseUrl -Headers $authHeaders -BodyJson '{"type":"DAILY_DIGEST"}'
        }
        if ($BurstMode -eq 'mixed' -or $BurstMode -eq 'news') {
            Ensure-PlayerSubscription -NotifUrl $BaseUrl -Headers $authHeaders -BodyJson '{"type":"NEWS"}'
        }
        if ($BurstMode -eq 'mixed' -or $BurstMode -eq 'trades') {
            $myTradesJson = '{"type":"MY_TRADES","ticker":"' + $Ticker + '"}'
            Ensure-PlayerSubscription -NotifUrl $BaseUrl -Headers $authHeaders -BodyJson $myTradesJson
        }

        $burstCol = Join-Path $repoRoot 'postman\collections\Notification-Telegram-Burst'
        $digestN = 0
        $newsN = 0
        $tradeN = 0
        switch ($BurstMode) {
            'digest' { $digestN = $BurstCount }
            'news'   { $newsN = $BurstCount }
            'trades' { $tradeN = $BurstCount }
            'mixed'  {
                $base = [int][Math]::Floor($BurstCount / 3)
                $rem = $BurstCount % 3
                $digestN = $base
                $newsN = $base
                $tradeN = $base
                if ($rem -ge 1) { $digestN++ }
                if ($rem -ge 2) { $newsN++ }
            }
        }
        if ($tradeN -gt 0 -and ($tradeN % 2 -eq 1)) {
            $tradeN++
            Write-Host "Adjusted trade burst count to $tradeN (even BUY/SELL pairs to keep share inventory balanced)." -ForegroundColor DarkYellow
        }

        if ($digestN -gt 0) {
            Write-Host ">>> Firing $digestN DAILY_DIGEST notifications..." -ForegroundColor Yellow
            $prevEap = $ErrorActionPreference
            $ErrorActionPreference = 'Continue'
            & postman collection run $burstCol -i "01 Burst Digest" -n $digestN -e $tmpEnvPath --no-report-events
            $dExit = $LASTEXITCODE
            $ErrorActionPreference = $prevEap
            if ($dExit -ne 0) { $overallExit = $dExit }
        }
        if ($newsN -gt 0) {
            Write-Host ">>> Firing $newsN NEWS notifications..." -ForegroundColor Yellow
            $prevEap = $ErrorActionPreference
            $ErrorActionPreference = 'Continue'
            & postman collection run $burstCol -i "02 Burst News" -n $newsN -e $tmpEnvPath --no-report-events
            $nExit = $LASTEXITCODE
            $ErrorActionPreference = $prevEap
            if ($nExit -ne 0) { $overallExit = $nExit }
        }
        if ($tradeN -gt 0) {
            Write-Host ">>> Firing $tradeN MY_TRADES notifications (200ms delay between orders)..." -ForegroundColor Yellow
            $prevEap = $ErrorActionPreference
            $ErrorActionPreference = 'Continue'
            & postman collection run $burstCol -i "03 Burst Trade" -n $tradeN --delay-request 200 -e $tmpEnvPath --no-report-events
            $tExit = $LASTEXITCODE
            $ErrorActionPreference = $prevEap
            if ($tExit -ne 0) { $overallExit = $tExit }
        }
    }

    if ($Scenario -in @('e2e', 'tg-burst', 'all') -and $WaitDrainSeconds -gt 0) {
        Write-Host "`nWaiting ${WaitDrainSeconds}s for news poller (5s) and Bucket4j Telegram delivery (1 msg/sec)..." -ForegroundColor DarkCyan
        Start-Sleep -Seconds $WaitDrainSeconds
    }

    $metricsAfter = Get-NotificationMetricsSnapshot -Url $BaseUrl
    Print-MetricsDelta -Before $metricsBefore -After $metricsAfter

    if ($Scenario -in @('e2e', 'tg-burst', 'all')) {
        try {
            $dlq = Invoke-RestMethod -Uri ($BaseUrl.TrimEnd('/') + '/admin/dlq?limit=5') -Method Get -Headers @{ 'X-Admin-Token' = $AdminToken } -TimeoutSec 5
            Write-Host ("DLQ count: " + $dlq.count)
            if ([long]$dlq.count -gt 0 -and $overallExit -eq 0) {
                $overallExit = 1
            }
        } catch {
            Write-Warning ("Could not inspect DLQ: " + $_.Exception.Message)
        }
    }

    Write-Host ""
    Write-Host "Observability UI:" -ForegroundColor Cyan
    Write-Host "  Grafana (LOLance Notification Service): http://localhost:3000"
    Write-Host "  RabbitMQ Management:                    http://localhost:15672"
    Write-Host "  Reports directory:                      $reportsDir"
}
finally {
    if (Test-Path $tmpDir) {
        Remove-Item -Path $tmpDir -Recurse -Force -ErrorAction SilentlyContinue
    }
}

exit $overallExit
