[CmdletBinding()]
param(
    [ValidateSet('load', 'chaos', 'kafka-stress', 'full')]
    [string]$Mode = 'load',

    [ValidateSet('smoke', 'load', 'stress', 'soak')]
    [string]$Profile = 'load',

    [string]$ApiKey = $env:LOLANCE_API_KEY,
    [string]$Email = $env:LOLANCE_EMAIL,
    [string]$Password = $env:LOLANCE_PASSWORD,
    [string]$AdminToken = $env:ADMIN_TOKEN,
    [string]$Ticker = '',

    [int]$LoadPlayers = 25,
    [int]$BurstCount = 6,
    [int]$DashboardPort = 5665,
    [switch]$OpenDashboard,
    [switch]$OpenK6Dashboard,
    [switch]$ForceBurst,
    [switch]$IncludeBrokerRestart,
    [switch]$IncludeDisruptive,
    [switch]$IncludeKafkaStress,
    [switch]$VerifyAlerts,
    [switch]$Cleanup,
    [switch]$DisablePrometheusRemoteWrite,

    [string]$BaseUrl = 'http://localhost:8084',
    [string]$ExchangeUrl = 'http://localhost:8081',
    [string]$HypeNewsUrl = 'http://localhost:8092',
    [string]$RabbitMqUiUrl = 'http://localhost:15672',
    [string]$PrometheusUrl = 'http://localhost:9090',
    [string]$TempoUrl = 'http://localhost:3200',
    [string]$TelegramProxyUrl = 'http://localhost:18089'
)

$ErrorActionPreference = 'Stop'

function Read-DotEnvValue {
    param([string]$FilePath, [string]$Key, [string]$DefaultValue = '')
    if (-not (Test-Path $FilePath)) {
        return $DefaultValue
    }
    foreach ($line in (Get-Content -Path $FilePath -Encoding UTF8)) {
        $trimmed = $line.Trim()
        if ($trimmed -eq '' -or $trimmed.StartsWith('#')) { continue }
        $idx = $trimmed.IndexOf('=')
        if ($idx -le 0) { continue }
        $k = $trimmed.Substring(0, $idx).Trim()
        if ($k -eq $Key) {
            $v = $trimmed.Substring($idx + 1).Trim()
            if (($v.StartsWith('"') -and $v.EndsWith('"')) -or ($v.StartsWith("'") -and $v.EndsWith("'"))) {
                $v = $v.Substring(1, $v.Length - 2)
            }
            if (-not [string]::IsNullOrWhiteSpace($v)) {
                return $v
            }
        }
    }
    return $DefaultValue
}

function Get-NotificationMetricsSnapshot {
    param([string]$Url)
    $metrics = @{}
    $names = @(
        'notification_kafka_consumed_total',
        'notification_rabbit_published_total',
        'notification_sent_total',
        'notification_telegram_requests_total',
        'notification_rate_limited_total',
        'notification_retry_total',
        'notification_dedup_skipped_total',
        'notification_digest_enqueued_total',
        'notification_circuit_breaker_open_total',
        'notification_dlq_size',
        'kafka_dlt_messages_total'
    )
    foreach ($n in $names) { $metrics[$n] = 0.0 }
    try {
        $resp = Invoke-WebRequest -UseBasicParsing -Uri ($Url.TrimEnd('/') + '/actuator/prometheus') -TimeoutSec 5
        foreach ($line in ($resp.Content -split "`n")) {
            $t = $line.Trim()
            if ($t -eq '' -or $t.StartsWith('#')) { continue }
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
    param([hashtable]$Before, [hashtable]$After)
    Write-Host "`n=== Notification Service Prometheus Metrics (Before -> After / Delta) ===" -ForegroundColor Cyan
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
        'notification_dlq_size',
        'kafka_dlt_messages_total'
    )
    foreach ($name in $ordered) {
        $b = $Before[$name]
        $a = $After[$name]
        $d = $a - $b
        Write-Host ("{0,-42} {1,8:N0} -> {2,8:N0}  (delta: {3:+#;-#;0})" -f $name, $b, $a, $d)
    }
}

function Discover-LiquidTicker {
    param([string]$ExUrl)
    $instruments = Invoke-RestMethod -Uri ($ExUrl.TrimEnd('/') + '/api/instruments') -Method Get -TimeoutSec 10
    foreach ($inst in $instruments) {
        if ($inst.status -ne 'TRADING') { continue }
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
    foreach ($inst in $instruments) {
        if ($inst.status -eq 'TRADING') { return $inst.ticker }
    }
    throw "No TRADING instrument found on $ExUrl"
}

function Resolve-PlayerAuth {
    param([string]$ExUrl, [string]$Key, [string]$UserEmail, [string]$UserPassword)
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
    return @{ apiKey = ''; accessToken = '' }
}

function Test-PrometheusRemoteWrite {
    param([string]$PromUrl)
    try {
        $null = Invoke-WebRequest -UseBasicParsing -Uri ($PromUrl.TrimEnd('/') + '/api/v1/write') -Method Post -Body '' -TimeoutSec 3
        return $true
    } catch {
        $resp = $_.Exception.Response
        if ($null -ne $resp) {
            $code = [int]$resp.StatusCode
            if ($code -ne 404 -and $code -ne 405) {
                return $true
            }
        }
        return $false
    }
}

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$deployEnv = Join-Path $repoRoot 'deploy\.env'
$reportsDir = Join-Path $PSScriptRoot 'reports'
New-Item -ItemType Directory -Force -Path $reportsDir | Out-Null

if ($Mode -in @('load', 'full')) {
    $k6Cmd = Get-Command k6 -ErrorAction SilentlyContinue
    if ($null -eq $k6Cmd) {
        throw "k6 CLI ('k6') not found on PATH."
    }
}

try {
    $health = Invoke-RestMethod -Uri ($BaseUrl.TrimEnd('/') + '/actuator/health') -Method Get -TimeoutSec 5
    if ($health.status -ne 'UP') {
        throw "notification-service health status is '$($health.status)' (expected UP)."
    }
} catch {
    throw "notification-service is not reachable at $BaseUrl. Ensure Docker stack is running. Error: $($_.Exception.Message)"
}

if ([string]::IsNullOrWhiteSpace($AdminToken)) {
    $AdminToken = Read-DotEnvValue -FilePath $deployEnv -Key 'ADMIN_TOKEN'
}
if ([string]::IsNullOrWhiteSpace($AdminToken)) {
    throw "ADMIN_TOKEN not provided and not found in deploy/.env."
}

$notifSender = Read-DotEnvValue -FilePath $deployEnv -Key 'NOTIFICATION_SENDER' 'log'
if ($notifSender -ne 'telegram' -and $Mode -ne 'kafka-stress') {
    Write-Warning "deploy/.env has NOTIFICATION_SENDER=$notifSender (not 'telegram'). Messages will go to logs instead of Telegram!"
}

$playerAuth = Resolve-PlayerAuth -ExUrl $ExchangeUrl -Key $ApiKey -UserEmail $Email -UserPassword $Password
$hasUserAuth = (-not [string]::IsNullOrWhiteSpace($playerAuth.apiKey)) -or (-not [string]::IsNullOrWhiteSpace($playerAuth.accessToken))

if (-not $hasUserAuth) {
    if ($Mode -in @('chaos', 'full')) {
        throw "Mode '$Mode' requires -ApiKey or -Email/-Password of a Telegram-linked player."
    }
    if ($Mode -eq 'load') {
        Write-Warning "No -ApiKey or -Email/-Password provided. Live Telegram pipeline scenario will be skipped; running API + Security load only."
    }
}

if ([string]::IsNullOrWhiteSpace($Ticker) -and $Mode -ne 'kafka-stress') {
    $Ticker = Discover-LiquidTicker -ExUrl $ExchangeUrl
}

$runTag = (Get-Date).ToUniversalTime().ToString('yyyyMMdd-HHmmss')
$k6DashUrl = "http://127.0.0.1:$DashboardPort"
$grafanaUrl = "http://localhost:3000/d/lolance-notification?refresh=5s"

$promRwEnabled = $false
if (-not $DisablePrometheusRemoteWrite -and $Mode -in @('load', 'full')) {
    $promRwEnabled = Test-PrometheusRemoteWrite -PromUrl $PrometheusUrl
}

Write-Host ""
Write-Host "================ Real-Time Observation Panel ================" -ForegroundColor Cyan
if ($Mode -in @('load', 'full')) {
    Write-Host "  k6 Live Web Dashboard : $k6DashUrl" -ForegroundColor Green
    Write-Host "  Prometheus RemoteWrite: $promRwEnabled" -ForegroundColor DarkCyan
}
Write-Host "  Grafana Dashboard     : $grafanaUrl" -ForegroundColor Green
Write-Host "  RabbitMQ Management   : $RabbitMqUiUrl" -ForegroundColor Green
Write-Host "  Grafana Tempo Traces  : http://localhost:3000/explore" -ForegroundColor Green
Write-Host "  Telegram Bot          : Watch live notifications arrive!" -ForegroundColor Yellow
Write-Host "=============================================================" -ForegroundColor Cyan
Write-Host "Mode: $Mode | Profile: $Profile | Ticker: $Ticker | RunTag: $runTag" -ForegroundColor DarkCyan

if ($OpenDashboard) {
    Start-Process $grafanaUrl | Out-Null
    Start-Process $RabbitMqUiUrl | Out-Null
    Start-Process 'http://localhost:3000/explore' | Out-Null
}
if ($OpenK6Dashboard -and ($Mode -in @('load', 'full'))) {
    Write-Host "Note: Closing the $k6DashUrl browser tab lets k6 finish its graceful shutdown." -ForegroundColor DarkYellow
    Start-Process $k6DashUrl | Out-Null
}

$metricsBefore = Get-NotificationMetricsSnapshot -Url $BaseUrl
$overallExit = 0
$loadKeys = New-Object System.Collections.Generic.List[string]

if ($Mode -in @('load', 'full')) {
    Write-Host "`n================ PHASE 1: k6 Load ($Profile) ================" -ForegroundColor Cyan
    Write-Host ">>> Provisioning $LoadPlayers throwaway players for isolated API load..." -ForegroundColor Yellow
    $adminHeaders = @{ 'X-Admin-Token' = $AdminToken }
    for ($i = 1; $i -le $LoadPlayers; $i++) {
        $pBody = @{ displayName = "k6-notif-$runTag-$i"; kind = 'HUMAN' } | ConvertTo-Json -Compress
        $pResp = $null
        for ($attempt = 1; $attempt -le 5; $attempt++) {
            try {
                $pResp = Invoke-RestMethod -Uri ($ExchangeUrl.TrimEnd('/') + '/admin/players') -Method Post -Headers $adminHeaders -ContentType 'application/json' -Body $pBody -TimeoutSec 10
                break
            } catch {
                $resp = $_.Exception.Response
                if ($null -ne $resp -and [int]$resp.StatusCode -eq 429 -and $attempt -lt 5) {
                    $waitSec = 1
                    $retryHeader = $resp.Headers['Retry-After']
                    $parsed = 0
                    if ($retryHeader -and [int]::TryParse([string]$retryHeader, [ref]$parsed) -and $parsed -gt 0) {
                        $waitSec = $parsed
                    }
                    Start-Sleep -Seconds $waitSec
                    continue
                }
                throw
            }
        }
        if ($null -eq $pResp -or [string]::IsNullOrWhiteSpace($pResp.apiKey)) {
            throw "Failed to create throwaway load player #$i"
        }
        $loadKeys.Add($pResp.apiKey)
        if ($i -lt $LoadPlayers) {
            Start-Sleep -Milliseconds 120
        }
    }

    $htmlReport = Join-Path $reportsDir "k6-$runTag.html"
    $jsonReport = Join-Path $reportsDir "k6-$runTag.json"
    $k6Script = Join-Path $PSScriptRoot 'k6\notification-load.js'

    $env:K6_WEB_DASHBOARD = 'true'
    $env:K6_WEB_DASHBOARD_HOST = '127.0.0.1'
    $env:K6_WEB_DASHBOARD_PORT = "$DashboardPort"
    $env:K6_WEB_DASHBOARD_EXPORT = $htmlReport

    $env:BASE_URL = $BaseUrl
    $env:EXCHANGE_URL = $ExchangeUrl
    $env:HYPE_NEWS_URL = $HypeNewsUrl
    $env:TICKER = $Ticker
    $env:PROFILE = $Profile
    $env:LOAD_API_KEYS = ($loadKeys -join ',')
    $env:USER_API_KEY = $playerAuth.apiKey
    $env:USER_ACCESS_TOKEN = $playerAuth.accessToken
    $env:ADMIN_TOKEN = $AdminToken
    $env:BURST_COUNT = "$BurstCount"
    $env:FORCE_BURST = $(if ($ForceBurst) { 'true' } else { 'false' })
    $env:RUN_TAG = $runTag
    $env:REPORT_JSON_PATH = $jsonReport

    $k6Args = @('run')
    if ($promRwEnabled) {
        $env:K6_PROMETHEUS_RW_SERVER_URL = ($PrometheusUrl.TrimEnd('/') + '/api/v1/write')
        $env:K6_PROMETHEUS_RW_TREND_STATS = 'p(95),p(99),avg,max'
        $env:K6_PROMETHEUS_RW_PUSH_INTERVAL = '2s'
        $k6Args += @('-o', 'experimental-prometheus-rw')
    }
    $k6Args += $k6Script

    Write-Host ">>> Starting k6 (profile=$Profile). Open $k6DashUrl in your browser!" -ForegroundColor Yellow
    $prevEap = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    & k6 @k6Args
    $k6Exit = $LASTEXITCODE
    $ErrorActionPreference = $prevEap

    if ($k6Exit -ne 0) {
        $overallExit = $k6Exit
        Write-Host "k6 exited with code $k6Exit" -ForegroundColor Red
    }
    Write-Host "k6 HTML Report : $htmlReport" -ForegroundColor Cyan
    Write-Host "k6 JSON Summary: $jsonReport" -ForegroundColor Cyan
}

if ($Mode -in @('chaos', 'full')) {
    Write-Host "`n================ PHASE 2: Chaos-Day & Observability ================" -ForegroundColor Cyan
    $chaosScript = Join-Path $PSScriptRoot 'chaos-notification.ps1'
    $chaosParams = @{
        Scenario         = 'all'
        AdminToken       = $AdminToken
        Ticker           = $Ticker
        BaseUrl          = $BaseUrl
        ExchangeUrl      = $ExchangeUrl
        RabbitMqUiUrl    = $RabbitMqUiUrl
        PrometheusUrl    = $PrometheusUrl
        TempoUrl         = $TempoUrl
        TelegramProxyUrl = $TelegramProxyUrl
    }
    if (-not [string]::IsNullOrWhiteSpace($ApiKey)) { $chaosParams['ApiKey'] = $ApiKey }
    if (-not [string]::IsNullOrWhiteSpace($Email)) { $chaosParams['Email'] = $Email }
    if (-not [string]::IsNullOrWhiteSpace($Password)) { $chaosParams['Password'] = $Password }
    if ($IncludeBrokerRestart) { $chaosParams['IncludeBrokerRestart'] = $true }
    if ($IncludeDisruptive) { $chaosParams['IncludeDisruptive'] = $true }
    if ($VerifyAlerts) { $chaosParams['VerifyAlerts'] = $true }

    & $chaosScript @chaosParams
    $chaosExit = $LASTEXITCODE
    if ($chaosExit -ne 0 -and $overallExit -eq 0) {
        $overallExit = $chaosExit
    }
}

if ($Mode -eq 'kafka-stress' -or ($Mode -eq 'full' -and $IncludeKafkaStress)) {
    Write-Host "`n================ PHASE 3: Kafka Throughput Stress ================" -ForegroundColor Cyan
    $stressScript = Join-Path $PSScriptRoot 'kafka-stress.ps1'
    & $stressScript -BaseUrl $BaseUrl -TelegramProxyUrl $TelegramProxyUrl -PrometheusUrl $PrometheusUrl
    $stressExit = $LASTEXITCODE
    if ($stressExit -ne 0 -and $overallExit -eq 0) {
        $overallExit = $stressExit
    }
}

if ($Cleanup -and $loadKeys.Count -gt 0) {
    Write-Host "`n>>> Cleaning up subscriptions for $($loadKeys.Count) throwaway load players..." -ForegroundColor DarkCyan
    foreach ($lk in $loadKeys) {
        try {
            $subs = Invoke-RestMethod -Uri ($BaseUrl.TrimEnd('/') + '/api/subscriptions') -Method Get -Headers @{ 'X-API-Key' = $lk } -TimeoutSec 5
            foreach ($s in $subs) {
                Invoke-WebRequest -UseBasicParsing -Uri ($BaseUrl.TrimEnd('/') + "/api/subscriptions/$($s.id)") -Method Delete -Headers @{ 'X-API-Key' = $lk } -TimeoutSec 5 | Out-Null
            }
        } catch {
            continue
        }
    }
}

$metricsAfter = Get-NotificationMetricsSnapshot -Url $BaseUrl
Print-MetricsDelta -Before $metricsBefore -After $metricsAfter

exit $overallExit
