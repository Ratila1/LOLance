[CmdletBinding()]
param(
    [ValidateSet('all', 'rabbit-dedup', 'kafka-poison', 'kafka-dedup', 'delayed-digest', 'dlq-replay', 'tempo-trace', 'secret-audit', 'tg-429-retry', 'tg-5xx-cb-open', 'market-data-down', 'exchange-down', 'notification-restart', 'rabbit-restart')]
    [string]$Scenario = 'all',

    [string]$ApiKey = $env:LOLANCE_API_KEY,
    [string]$Email = $env:LOLANCE_EMAIL,
    [string]$Password = $env:LOLANCE_PASSWORD,
    [string]$AdminToken = $env:ADMIN_TOKEN,
    [string]$Ticker = '',

    [string]$BaseUrl = 'http://localhost:8084',
    [string]$ExchangeUrl = 'http://localhost:8081',
    [string]$RabbitMqUiUrl = 'http://localhost:15672',
    [string]$TempoUrl = 'http://localhost:3200',
    [string]$PrometheusUrl = 'http://localhost:9090',
    [string]$TelegramProxyUrl = 'http://localhost:18089',

    [int]$DupCount = 10,
    [switch]$IncludeBrokerRestart,
    [switch]$IncludeDisruptive,
    [switch]$VerifyAlerts,

    [string]$KafkaContainer = '',
    [string]$PostgresContainer = '',
    [string]$RabbitContainer = '',
    [string]$NotificationContainer = '',
    [string]$ExchangeContainer = '',
    [string]$MarketDataContainer = ''
)

$ErrorActionPreference = 'Stop'

$script:Checks = New-Object System.Collections.Generic.List[object]

function Add-CheckResult {
    param(
        [string]$Name,
        [ValidateSet('PASS', 'FAIL', 'WARN')]
        [string]$Status,
        [string]$Details
    )
    $color = 'Green'
    if ($Status -eq 'FAIL') { $color = 'Red' }
    elseif ($Status -eq 'WARN') { $color = 'Yellow' }
    Write-Host ("[{0}] {1} - {2}" -f $Status, $Name, $Details) -ForegroundColor $color
    $script:Checks.Add([PSCustomObject]@{
        Name    = $Name
        Status  = $Status
        Details = $Details
    })
}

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

function Find-DockerContainer {
    param([string]$Pattern, [string]$ExcludePattern = '')
    $names = & docker ps --format "{{.Names}}" 2>$null
    if ($LASTEXITCODE -ne 0 -or -not $names) {
        return ''
    }
    foreach ($name in $names) {
        $n = $name.Trim()
        if ($n -match $Pattern) {
            if ([string]::IsNullOrWhiteSpace($ExcludePattern) -or ($n -notmatch $ExcludePattern)) {
                return $n
            }
        }
    }
    return ''
}

function Get-PromMetricSum {
    param(
        [string]$Url,
        [string]$MetricName,
        [string]$LabelFilter = ''
    )
    $sum = 0.0
    $resp = Invoke-WebRequest -UseBasicParsing -Uri ($Url.TrimEnd('/') + '/actuator/prometheus') -TimeoutSec 5
    $lines = $resp.Content -split "`n"
    foreach ($line in $lines) {
        $t = $line.Trim()
        if ($t -eq '' -or $t.StartsWith('#')) { continue }
        if (-not ($t.StartsWith($MetricName + '{') -or $t.StartsWith($MetricName + ' '))) { continue }
        if (-not [string]::IsNullOrWhiteSpace($LabelFilter) -and ($t.IndexOf($LabelFilter) -lt 0)) { continue }
        $parts = $t -split '\s+'
        if ($parts.Length -ge 2) {
            $val = 0.0
            if ([double]::TryParse($parts[$parts.Length - 1], [System.Globalization.NumberStyles]::Float, [System.Globalization.CultureInfo]::InvariantCulture, [ref]$val)) {
                $sum += $val
            }
        }
    }
    return $sum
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

function Resolve-PlayerHeaders {
    param([string]$ExUrl, [string]$Key, [string]$UserEmail, [string]$UserPassword)
    if (-not [string]::IsNullOrWhiteSpace($Key)) {
        return @{ 'X-API-Key' = $Key.Trim() }
    }
    if (-not [string]::IsNullOrWhiteSpace($UserEmail) -and -not [string]::IsNullOrWhiteSpace($UserPassword)) {
        $body = @{ email = $UserEmail.Trim(); password = $UserPassword } | ConvertTo-Json -Compress
        $resp = Invoke-RestMethod -Uri ($ExUrl.TrimEnd('/') + '/api/auth/login') -Method Post -ContentType 'application/json' -Body $body -TimeoutSec 10
        if ([string]::IsNullOrWhiteSpace($resp.accessToken)) {
            throw "Login succeeded but accessToken was empty."
        }
        return @{ 'Authorization' = 'Bearer ' + $resp.accessToken }
    }
    throw "Provide -ApiKey or -Email/-Password of a Telegram-linked player for chaos tests."
}

function Invoke-PgScalar {
    param([string]$Container, [string]$User, [string]$Db, [string]$Sql)
    $out = & docker exec $Container psql -U $User -d $Db -tAc $Sql 2>$null
    if ($LASTEXITCODE -ne 0) {
        throw "psql failed in container $Container for SQL: $Sql"
    }
    if ($null -eq $out) { return '' }
    return ($out -join "`n").Trim()
}

function Send-KafkaRecord {
    param([string]$Container, [string]$Topic, [string]$Line)
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = 'docker'
    $psi.Arguments = "exec -i $Container /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server kafka:29092 --topic $Topic"
    $psi.RedirectStandardInput = $true
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.UseShellExecute = $false
    $proc = [System.Diagnostics.Process]::Start($psi)
    $proc.StandardInput.WriteLine($Line)
    $proc.StandardInput.Close()
    $proc.WaitForExit(15000) | Out-Null
    $stderr = $proc.StandardError.ReadToEnd()
    if ($proc.ExitCode -ne 0) {
        throw "kafka-console-producer failed (exit $($proc.ExitCode)): $stderr"
    }
}

function Publish-RabbitMessage {
    param(
        [string]$UiUrl,
        [string]$BasicAuthHeader,
        [string]$Exchange,
        [string]$RoutingKey,
        [hashtable]$PayloadObj,
        [int]$Attempt = 0,
        [string]$ExpirationMs = ''
    )
    $props = @{
        content_type  = 'application/json'
        delivery_mode = 2
        headers       = @{
            '__TypeId__' = 'io.lolance.notification.domain.SendNotification'
            'x-attempt'  = $Attempt
        }
    }
    if (-not [string]::IsNullOrWhiteSpace($ExpirationMs)) {
        $props['expiration'] = $ExpirationMs
    }
    $bodyObj = @{
        properties       = $props
        routing_key      = $RoutingKey
        payload          = ($PayloadObj | ConvertTo-Json -Compress -Depth 6)
        payload_encoding = 'string'
    }
    $bodyJson = $bodyObj | ConvertTo-Json -Compress -Depth 8
    $uri = $UiUrl.TrimEnd('/') + '/api/exchanges/%2F/' + $Exchange + '/publish'
    $resp = Invoke-RestMethod -Uri $uri -Method Post -Headers @{ 'Authorization' = $BasicAuthHeader } -ContentType 'application/json' -Body $bodyJson -TimeoutSec 10
    if (-not $resp.routed) {
        throw "RabbitMQ publish to $Exchange/$RoutingKey was NOT routed."
    }
}

function Place-MarketOrder {
    param([string]$ExUrl, [hashtable]$Headers, [string]$OrderTicker, [string]$Side, [int]$Qty, [string]$Traceparent = '')
    $h = @{}
    foreach ($k in $Headers.Keys) { $h[$k] = $Headers[$k] }
    $h['Idempotency-Key'] = "chaos-$($Side.ToLower())-$([Guid]::NewGuid().ToString())"
    if (-not [string]::IsNullOrWhiteSpace($Traceparent)) {
        $h['traceparent'] = $Traceparent
    }
    $body = @{
        ticker   = $OrderTicker
        side     = $Side
        type     = 'MARKET'
        quantity = $Qty
    } | ConvertTo-Json -Compress
    for ($attempt = 1; $attempt -le 3; $attempt++) {
        try {
            return Invoke-RestMethod -Uri ($ExUrl.TrimEnd('/') + '/api/orders') -Method Post -Headers $h -ContentType 'application/json' -Body $body -TimeoutSec 10
        } catch {
            $resp = $_.Exception.Response
            if ($null -ne $resp -and [int]$resp.StatusCode -eq 429 -and $attempt -lt 3) {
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
}

function Test-PrometheusAlertState {
    param([string]$PromUrl, [string]$AlertName, [int]$TimeoutSec = 2)
    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    $lastState = 'unknown'
    do {
        try {
            $rulesResp = Invoke-RestMethod -Uri ($PromUrl.TrimEnd('/') + '/api/v1/rules') -Method Get -TimeoutSec 5
            $group = $rulesResp.data.groups | Where-Object { $_.name -eq 'notification' } | Select-Object -First 1
            if ($group) {
                $rule = $group.rules | Where-Object { $_.name -eq $AlertName } | Select-Object -First 1
                if ($rule) {
                    $lastState = [string]$rule.state
                    if ($lastState -in @('pending', 'firing')) {
                        return $lastState
                    }
                }
            }
        } catch {
            $lastState = 'unreachable'
        }
        if ((Get-Date) -lt $deadline) {
            Start-Sleep -Seconds 3
        }
    } while ((Get-Date) -lt $deadline)
    return $lastState
}

function Wait-HttpHealthUp {
    param([string]$HealthUrl, [int]$TimeoutSec = 60)
    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    while ((Get-Date) -lt $deadline) {
        try {
            $h = Invoke-RestMethod -Uri $HealthUrl -Method Get -TimeoutSec 3
            if ($h.status -eq 'UP') {
                return $true
            }
        } catch {
            # still starting
        }
        Start-Sleep -Seconds 2
    }
    return $false
}

function Test-TelegramProxyActive {
    param([string]$NotifContainer, [string]$ProxyUrl)
    $envLines = & docker inspect --format "{{range .Config.Env}}{{println .}}{{end}}" $NotifContainer 2>$null
    $usesProxy = $false
    foreach ($l in $envLines) {
        if ($l -match '^TELEGRAM_API_BASE_URL=.*telegram-proxy') {
            $usesProxy = $true
            break
        }
    }
    if (-not $usesProxy) { return $false }
    try {
        $resp = Invoke-WebRequest -UseBasicParsing -Uri ($ProxyUrl.TrimEnd('/') + '/__admin/health') -TimeoutSec 3
        return ($resp.StatusCode -eq 200)
    } catch {
        return $false
    }
}

# --- Initialization ---
$runStartUtc = (Get-Date).ToUniversalTime().ToString('o')
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$deployEnv = Join-Path $repoRoot 'deploy\.env'

if ([string]::IsNullOrWhiteSpace($AdminToken)) {
    $AdminToken = Read-DotEnvValue -FilePath $deployEnv -Key 'ADMIN_TOKEN'
}
if ([string]::IsNullOrWhiteSpace($AdminToken)) {
    throw "ADMIN_TOKEN not provided and not found in deploy/.env."
}

$tgBotToken = Read-DotEnvValue -FilePath $deployEnv -Key 'TELEGRAM_BOT_TOKEN' ''
$rmqUser = Read-DotEnvValue -FilePath $deployEnv -Key 'RABBITMQ_USERNAME' 'lolance'
$rmqPass = Read-DotEnvValue -FilePath $deployEnv -Key 'RABBITMQ_PASSWORD' 'lolance'
$rmqAuth = 'Basic ' + [Convert]::ToBase64String([System.Text.Encoding]::ASCII.GetBytes("${rmqUser}:${rmqPass}"))

$dbUser = Read-DotEnvValue -FilePath $deployEnv -Key 'NOTIFICATION_DB_USER' 'lolance'
$dbName = Read-DotEnvValue -FilePath $deployEnv -Key 'NOTIFICATION_DB_NAME' 'notification'

if ([string]::IsNullOrWhiteSpace($KafkaContainer)) {
    $KafkaContainer = Find-DockerContainer -Pattern 'kafka' -ExcludePattern 'init|connect|debezium'
}
if ([string]::IsNullOrWhiteSpace($PostgresContainer)) {
    $PostgresContainer = Find-DockerContainer -Pattern 'notification-postgres'
}
if ([string]::IsNullOrWhiteSpace($RabbitContainer)) {
    $RabbitContainer = Find-DockerContainer -Pattern 'rabbitmq'
}
if ([string]::IsNullOrWhiteSpace($NotificationContainer)) {
    $NotificationContainer = Find-DockerContainer -Pattern 'notification' -ExcludePattern 'postgres'
}
if ([string]::IsNullOrWhiteSpace($ExchangeContainer)) {
    $ExchangeContainer = Find-DockerContainer -Pattern 'exchange' -ExcludePattern 'postgres'
}
if ([string]::IsNullOrWhiteSpace($MarketDataContainer)) {
    $MarketDataContainer = Find-DockerContainer -Pattern 'market-data'
}

if ([string]::IsNullOrWhiteSpace($KafkaContainer) -or [string]::IsNullOrWhiteSpace($PostgresContainer) -or [string]::IsNullOrWhiteSpace($RabbitContainer) -or [string]::IsNullOrWhiteSpace($NotificationContainer)) {
    throw "Could not auto-discover required Docker containers (kafka='$KafkaContainer', pg='$PostgresContainer', rabbit='$RabbitContainer', notif='$NotificationContainer'). Ensure compose stack is running."
}

$health = Invoke-RestMethod -Uri ($BaseUrl.TrimEnd('/') + '/actuator/health') -Method Get -TimeoutSec 5
if ($health.status -ne 'UP') {
    throw "notification-service health is $($health.status) (expected UP)"
}

$playerHeaders = Resolve-PlayerHeaders -ExUrl $ExchangeUrl -Key $ApiKey -UserEmail $Email -UserPassword $Password
$me = Invoke-RestMethod -Uri ($ExchangeUrl.TrimEnd('/') + '/api/me') -Method Get -Headers $playerHeaders -TimeoutSec 10
$playerId = [string]$me.playerId

$tgStatus = Invoke-RestMethod -Uri ($BaseUrl.TrimEnd('/') + '/api/telegram/status') -Method Get -Headers $playerHeaders -TimeoutSec 10
if (-not $tgStatus.linked) {
    throw "Player $playerId is NOT linked to Telegram. Link via /start <code> first."
}

$chatIdRaw = Invoke-PgScalar -Container $PostgresContainer -User $dbUser -Db $dbName -Sql "SELECT chat_id FROM telegram_links WHERE player_id = '$playerId';"
if ([string]::IsNullOrWhiteSpace($chatIdRaw)) {
    throw "No chat_id found in telegram_links for player_id=$playerId"
}
$chatId = [long]$chatIdRaw

if ([string]::IsNullOrWhiteSpace($Ticker)) {
    $Ticker = Discover-LiquidTicker -ExUrl $ExchangeUrl
}

# Ensure MY_TRADES subscription and get a real subscriptionId
$subBody = @{ type = 'MY_TRADES'; ticker = $Ticker } | ConvertTo-Json -Compress
try {
    $null = Invoke-WebRequest -UseBasicParsing -Uri ($BaseUrl.TrimEnd('/') + '/api/subscriptions') -Method Post -Headers $playerHeaders -ContentType 'application/json' -Body $subBody -TimeoutSec 10
} catch {
    $resp = $_.Exception.Response
    if ($null -eq $resp -or ([int]$resp.StatusCode -ne 409)) { throw }
}

$subs = Invoke-RestMethod -Uri ($BaseUrl.TrimEnd('/') + '/api/subscriptions') -Method Get -Headers $playerHeaders -TimeoutSec 10
$myTradesSub = $subs | Where-Object { $_.type -eq 'MY_TRADES' -and $_.active -eq $true } | Select-Object -First 1
if (-not $myTradesSub) {
    throw "Could not find active MY_TRADES subscription for player $playerId"
}
$subscriptionId = [string]$myTradesSub.id
$runTag = (Get-Date).ToUniversalTime().ToString('yyyyMMdd-HHmmss')
$proxyActive = Test-TelegramProxyActive -NotifContainer $NotificationContainer -ProxyUrl $TelegramProxyUrl

Write-Host "=== LOLance notification-service Chaos & Pitfalls Suite ($runTag) ===" -ForegroundColor Cyan
Write-Host "Player: $playerId | Ticker: $Ticker | ProxyActive: $proxyActive | VerifyAlerts: $VerifyAlerts" -ForegroundColor DarkCyan

# --- 1. RabbitMQ Deduplication ---
if ($Scenario -eq 'all' -or $Scenario -eq 'rabbit-dedup') {
    Write-Host "`n--- [Chaos] RabbitMQ Duplicate Delivery (x$DupCount) ---" -ForegroundColor Yellow
    $dedupBefore = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_dedup_skipped_total'
    $sentBefore = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_sent_total' -LabelFilter 'kind="NEWS",result="sent"'
    $notifId = "chaos-dedup-$runTag"

    $payload = @{
        notificationId = $notifId
        subscriptionId = $subscriptionId
        playerId       = $playerId
        chatId         = $chatId
        kind           = 'NEWS'
        text           = "<b>[CHAOS: RabbitMQ Dedup]</b> Sent $DupCount identical messages to notify.send - Telegram must receive exactly 1."
        digestDay      = $null
        createdAt      = $null
        attempt        = 0
    }

    for ($i = 1; $i -le $DupCount; $i++) {
        Publish-RabbitMessage -UiUrl $RabbitMqUiUrl -BasicAuthHeader $rmqAuth -Exchange 'notify.exchange' -RoutingKey 'send' -PayloadObj $payload -Attempt 0
    }

    $dedupDelta = 0
    $sentDelta = 0
    $dbStatus = ''
    for ($w = 0; $w -lt 15; $w++) {
        Start-Sleep -Seconds 1
        $dedupAfter = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_dedup_skipped_total'
        $sentAfter = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_sent_total' -LabelFilter 'kind="NEWS",result="sent"'
        $dbStatus = Invoke-PgScalar -Container $PostgresContainer -User $dbUser -Db $dbName -Sql "SELECT status FROM sent_notifications WHERE notification_id = '$notifId';"
        $dedupDelta = $dedupAfter - $dedupBefore
        $sentDelta = $sentAfter - $sentBefore
        if ($dbStatus -eq 'SENT' -and $dedupDelta -ge ($DupCount - 1) -and $sentDelta -ge 1) { break }
    }

    if ($dbStatus -eq 'SENT' -and $dedupDelta -ge ($DupCount - 1) -and $sentDelta -ge 1) {
        Add-CheckResult -Name 'rabbit-dedup' -Status 'PASS' -Details "status=$dbStatus, dedup_skipped_delta=$dedupDelta (expected >=$($DupCount - 1)), sent_delta=$sentDelta"
    } else {
        Add-CheckResult -Name 'rabbit-dedup' -Status 'FAIL' -Details "status=$dbStatus, dedup_skipped_delta=$dedupDelta, sent_delta=$sentDelta"
    }
}

# --- 2. Kafka Poison Pill -> .DLT (+ Alert check) ---
if ($Scenario -eq 'all' -or $Scenario -eq 'kafka-poison') {
    Write-Host "`n--- [Chaos] Kafka Poison Message -> trades.DLT ---" -ForegroundColor Yellow
    $dltBefore = Get-PromMetricSum -Url $BaseUrl -MetricName 'kafka_dlt_messages_total' -LabelFilter 'topic="trades"'
    $tradeSentBefore = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_sent_total' -LabelFilter 'kind="MY_TRADE",result="sent"'

    Send-KafkaRecord -Container $KafkaContainer -Topic 'trades' -Line "{broken-json-chaos-$runTag"
    $null = Place-MarketOrder -ExUrl $ExchangeUrl -Headers $playerHeaders -OrderTicker $Ticker -Side 'BUY' -Qty 1
    Start-Sleep -Milliseconds 300
    $null = Place-MarketOrder -ExUrl $ExchangeUrl -Headers $playerHeaders -OrderTicker $Ticker -Side 'SELL' -Qty 1

    $dltDelta = 0
    $tradeSentDelta = 0
    for ($w = 0; $w -lt 15; $w++) {
        Start-Sleep -Seconds 1
        $dltAfter = Get-PromMetricSum -Url $BaseUrl -MetricName 'kafka_dlt_messages_total' -LabelFilter 'topic="trades"'
        $tradeSentAfter = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_sent_total' -LabelFilter 'kind="MY_TRADE",result="sent"'
        $dltDelta = $dltAfter - $dltBefore
        $tradeSentDelta = $tradeSentAfter - $tradeSentBefore
        if ($dltDelta -ge 1 -and $tradeSentDelta -ge 2) { break }
    }

    if ($dltDelta -ge 1 -and $tradeSentDelta -ge 2) {
        Add-CheckResult -Name 'kafka-poison' -Status 'PASS' -Details "kafka_dlt_delta=$dltDelta, subsequent MY_TRADE sent_delta=$tradeSentDelta"
    } else {
        Add-CheckResult -Name 'kafka-poison' -Status 'FAIL' -Details "kafka_dlt_delta=$dltDelta, subsequent MY_TRADE sent_delta=$tradeSentDelta"
    }

    if ($VerifyAlerts -and $dltBefore -eq 0 -and $dltDelta -ge 1) {
        Write-Host "  Seeding second poison pill after 16s scrape so Prometheus increase()[2m] > 0 fires on fresh counter..." -ForegroundColor DarkCyan
        Start-Sleep -Seconds 16
        Send-KafkaRecord -Container $KafkaContainer -Topic 'trades' -Line "{broken-json-chaos-2-$runTag"
    }

    $alertTimeout = $(if ($VerifyAlerts) { 35 } else { 2 })
    $dltAlertState = Test-PrometheusAlertState -PromUrl $PrometheusUrl -AlertName 'NotificationKafkaDltMessages' -TimeoutSec $alertTimeout
    if ($dltAlertState -in @('pending', 'firing')) {
        Add-CheckResult -Name 'alert-kafka-dlt' -Status 'PASS' -Details "NotificationKafkaDltMessages state=$dltAlertState"
    } elseif (-not $VerifyAlerts) {
        Add-CheckResult -Name 'alert-kafka-dlt' -Status 'WARN' -Details "state=$dltAlertState (pass -VerifyAlerts to wait for Prometheus 30s rule evaluation)"
    } else {
        Add-CheckResult -Name 'alert-kafka-dlt' -Status 'FAIL' -Details "NotificationKafkaDltMessages remained '$dltAlertState'"
    }
}

# --- 3. Kafka Level-1 Deduplication ---
if ($Scenario -eq 'all' -or $Scenario -eq 'kafka-dedup') {
    Write-Host "`n--- [Pitfall] Kafka Redelivery Deduplication (notification_log + daily_stats) ---" -ForegroundColor Yellow
    $statsBeforeRaw = Invoke-PgScalar -Container $PostgresContainer -User $dbUser -Db $dbName -Sql "SELECT COALESCE(SUM(trades_count), 0) FROM daily_stats WHERE player_id = '$playerId';"
    $statsBefore = [long]$statsBeforeRaw
    $tradeSentBefore = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_sent_total' -LabelFilter 'kind="MY_TRADE",result="sent"'

    $evtId = [Guid]::NewGuid().ToString()
    $tradeId = [Guid]::NewGuid().ToString()
    $tradeEvent = @{
        eventId       = $evtId
        occurredAt    = (Get-Date).ToUniversalTime().ToString('o')
        schemaVersion = 1
        tradeId       = $tradeId
        sequence      = 9990001
        ticker        = $Ticker
        priceMinor    = 1000
        quantity      = 1
        buyerId       = $playerId
        sellerId      = '00000000-0000-0000-0000-000000000001'
        buyOrderId    = [Guid]::NewGuid().ToString()
        sellOrderId   = [Guid]::NewGuid().ToString()
        aggressorSide = 'BUY'
        kind          = 'DELISTING_SETTLEMENT'
    } | ConvertTo-Json -Compress

    for ($i = 1; $i -le 3; $i++) {
        Send-KafkaRecord -Container $KafkaContainer -Topic 'trades' -Line $tradeEvent
    }

    Start-Sleep -Seconds 5
    $statsAfterRaw = Invoke-PgScalar -Container $PostgresContainer -User $dbUser -Db $dbName -Sql "SELECT COALESCE(SUM(trades_count), 0) FROM daily_stats WHERE player_id = '$playerId';"
    $statsAfter = [long]$statsAfterRaw
    $statsDelta = $statsAfter - $statsBefore
    $tradeSentAfter = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_sent_total' -LabelFilter 'kind="MY_TRADE",result="sent"'
    $tradeSentDelta = $tradeSentAfter - $tradeSentBefore
    $processedCount = [int](Invoke-PgScalar -Container $PostgresContainer -User $dbUser -Db $dbName -Sql "SELECT COUNT(*) FROM processed_trade_stats WHERE event_id = '$evtId';")

    if ($statsDelta -eq 1 -and $processedCount -eq 1 -and $tradeSentDelta -eq 1) {
        Add-CheckResult -Name 'kafka-dedup' -Status 'PASS' -Details "3 identical Kafka events -> daily_stats_delta=$statsDelta, MY_TRADE sent_delta=$tradeSentDelta"
    } else {
        Add-CheckResult -Name 'kafka-dedup' -Status 'FAIL' -Details "daily_stats_delta=$statsDelta (exp 1), processed_count=$processedCount, MY_TRADE sent_delta=$tradeSentDelta (exp 1)"
    }
}

# --- 4. Delayed Digest Queue (TTL + DLX) ---
if ($Scenario -eq 'all' -or $Scenario -eq 'delayed-digest') {
    Write-Host "`n--- [Pitfall] Delayed Queue (notify.digest.delay 5s TTL -> DLX -> notify.send) ---" -ForegroundColor Yellow
    $delayNotifId = "chaos-delay-$runTag"
    $delayPayload = @{
        notificationId = $delayNotifId
        subscriptionId = $subscriptionId
        playerId       = $playerId
        chatId         = $chatId
        kind           = 'NEWS'
        text           = "<b>[CHAOS: Delayed Queue 5s]</b> Held 5s in notify.digest.delay and delivered via DLX to notify.send."
        digestDay      = $null
        createdAt      = $null
        attempt        = 0
    }

    Publish-RabbitMessage -UiUrl $RabbitMqUiUrl -BasicAuthHeader $rmqAuth -Exchange 'notify.exchange' -RoutingKey 'digest.delay' -PayloadObj $delayPayload -Attempt 0 -ExpirationMs '5000'
    Start-Sleep -Milliseconds 1500
    $earlyStatus = Invoke-PgScalar -Container $PostgresContainer -User $dbUser -Db $dbName -Sql "SELECT COALESCE((SELECT status FROM sent_notifications WHERE notification_id = '$delayNotifId'), 'WAITING');"

    $finalStatus = ''
    for ($w = 0; $w -lt 15; $w++) {
        Start-Sleep -Seconds 1
        $finalStatus = Invoke-PgScalar -Container $PostgresContainer -User $dbUser -Db $dbName -Sql "SELECT COALESCE((SELECT status FROM sent_notifications WHERE notification_id = '$delayNotifId'), 'MISSING');"
        if ($finalStatus -eq 'SENT') { break }
    }

    if ($earlyStatus -eq 'WAITING' -and $finalStatus -eq 'SENT') {
        Add-CheckResult -Name 'delayed-digest' -Status 'PASS' -Details "at 1.5s=$earlyStatus (delayed), at 7.5s=$finalStatus (delivered)"
    } else {
        Add-CheckResult -Name 'delayed-digest' -Status 'FAIL' -Details "at 1.5s=$earlyStatus, at 7.5s=$finalStatus"
    }
}

# --- 5. DLQ Inspection & Replay (+ Alert check) ---
if ($Scenario -eq 'all' -or $Scenario -eq 'dlq-replay') {
    Write-Host "`n--- [Pitfall] DLQ Inspection (/admin/dlq) & Replay (/admin/dlq/replay) ---" -ForegroundColor Yellow
    $dlqNotifId = "chaos-dlq-$runTag"
    $dlqPayload = @{
        notificationId = $dlqNotifId
        subscriptionId = $subscriptionId
        playerId       = $playerId
        chatId         = $chatId
        kind           = 'NEWS'
        text           = "<b>[CHAOS: DLQ Replay]</b> Routed to notify.dlq and replayed via POST /admin/dlq/replay!"
        digestDay      = $null
        createdAt      = $null
        attempt        = 5
    }

    Publish-RabbitMessage -UiUrl $RabbitMqUiUrl -BasicAuthHeader $rmqAuth -Exchange 'notify.retry.exchange' -RoutingKey 'dlq' -PayloadObj $dlqPayload -Attempt 5
    Start-Sleep -Seconds 1

    $adminHeaders = @{ 'X-Admin-Token' = $AdminToken }
    $dlqBefore = Invoke-RestMethod -Uri ($BaseUrl.TrimEnd('/') + '/admin/dlq?limit=10') -Method Get -Headers $adminHeaders -TimeoutSec 10
    $dlqGaugeBefore = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_dlq_size'

    if ($VerifyAlerts) {
        Write-Host "  Waiting up to 35s for NotificationDlqNotEmpty alert evaluation..." -ForegroundColor DarkCyan
        $dlqAlertState = Test-PrometheusAlertState -PromUrl $PrometheusUrl -AlertName 'NotificationDlqNotEmpty' -TimeoutSec 35
        if ($dlqAlertState -in @('pending', 'firing')) {
            Add-CheckResult -Name 'alert-dlq-not-empty' -Status 'PASS' -Details "NotificationDlqNotEmpty state=$dlqAlertState"
        } else {
            Add-CheckResult -Name 'alert-dlq-not-empty' -Status 'WARN' -Details "NotificationDlqNotEmpty state=$dlqAlertState (1m 'for' window may still be warming)"
        }
    }

    $replayResp = Invoke-RestMethod -Uri ($BaseUrl.TrimEnd('/') + '/admin/dlq/replay') -Method Post -Headers $adminHeaders -TimeoutSec 10
    Start-Sleep -Seconds 4

    $dlqAfter = Invoke-RestMethod -Uri ($BaseUrl.TrimEnd('/') + '/admin/dlq?limit=10') -Method Get -Headers $adminHeaders -TimeoutSec 10
    $dlqDbStatus = Invoke-PgScalar -Container $PostgresContainer -User $dbUser -Db $dbName -Sql "SELECT COALESCE((SELECT status FROM sent_notifications WHERE notification_id = '$dlqNotifId'), 'MISSING');"

    if ($dlqBefore.count -ge 1 -and $dlqGaugeBefore -ge 1 -and $replayResp.replayedCount -ge 1 -and $dlqAfter.count -eq 0 -and $dlqDbStatus -eq 'SENT') {
        Add-CheckResult -Name 'dlq-replay' -Status 'PASS' -Details "dlq_before=$($dlqBefore.count), replayed=$($replayResp.replayedCount), dlq_after=$($dlqAfter.count), status=$dlqDbStatus"
    } else {
        Add-CheckResult -Name 'dlq-replay' -Status 'FAIL' -Details "dlq_before=$($dlqBefore.count), gauge=$dlqGaugeBefore, replayed=$($replayResp.replayedCount), dlq_after=$($dlqAfter.count), status=$dlqDbStatus"
    }
}

# --- 6. End-to-End Tempo Trace Verification ---
if ($Scenario -eq 'all' -or $Scenario -eq 'tempo-trace') {
    Write-Host "`n--- [Observability] End-to-End OpenTelemetry Trace in Tempo ---" -ForegroundColor Yellow
    $traceId = ([Guid]::NewGuid().ToString('N'))
    $spanId = ([Guid]::NewGuid().ToString('N')).Substring(0, 16)
    $traceparent = "00-$traceId-$spanId-01"

    $adminHeaders = @{
        'X-Admin-Token' = $AdminToken
        'traceparent'   = $traceparent
    }
    $null = Invoke-RestMethod -Uri ($BaseUrl.TrimEnd('/') + '/admin/digest/run') -Method Post -Headers $adminHeaders -TimeoutSec 10

    Start-Sleep -Seconds 7
    $servicesFound = New-Object System.Collections.Generic.HashSet[string]
    $spanCount = 0
    $deadline = (Get-Date).AddSeconds(15)
    while ((Get-Date) -lt $deadline) {
        try {
            $traceResp = Invoke-RestMethod -Uri ($TempoUrl.TrimEnd('/') + "/api/traces/$traceId") -Method Get -TimeoutSec 5
            $spanCount = 0
            if ($traceResp.batches) {
                foreach ($b in $traceResp.batches) {
                    foreach ($attr in $b.resource.attributes) {
                        if ($attr.key -eq 'service.name' -and $attr.value.stringValue) {
                            [void]$servicesFound.Add([string]$attr.value.stringValue)
                        }
                    }
                    foreach ($ss in $b.scopeSpans) {
                        if ($ss.spans) { $spanCount += $ss.spans.Count }
                    }
                }
            }
            if ($servicesFound.Contains('notification-service') -and $spanCount -ge 2) { break }
        } catch {
            # Tempo may still be ingesting batch
        }
        Start-Sleep -Seconds 2
    }

    $svcList = ($servicesFound | Sort-Object) -join ', '
    $hasNotif = $servicesFound.Contains('notification-service')
    if ($hasNotif -and $spanCount -ge 2) {
        Add-CheckResult -Name 'tempo-trace' -Status 'PASS' -Details "traceId=$traceId spans=$spanCount services=[$svcList]"
    } else {
        Add-CheckResult -Name 'tempo-trace' -Status 'FAIL' -Details "traceId=$traceId spans=$spanCount services=[$svcList]"
    }
}

# --- 7. Telegram 429 Retry Ladder (via WireMock Proxy) ---
if ($Scenario -eq 'all' -or $Scenario -eq 'tg-429-retry') {
    Write-Host "`n--- [Chaos] Telegram 429 retry_after -> RabbitMQ Retry Queue ---" -ForegroundColor Yellow
    if (-not $proxyActive) {
        Add-CheckResult -Name 'tg-429-retry' -Status 'WARN' -Details "Skipped (telegram-proxy not active). Start with: docker compose -f deploy/docker-compose.yml -f deploy/docker-compose.loadtest.yml up -d telegram-proxy notification"
    } else {
        $stubId = ''
        try {
            $marker = "CHAOS-429-$runTag"
            $stubBody = @{
                priority              = 1
                scenarioName          = $marker
                requiredScenarioState = 'Started'
                newScenarioState      = 'Done'
                request               = @{
                    method         = 'POST'
                    urlPathPattern = '/bot[^/]+/sendMessage'
                    bodyPatterns   = @(@{ contains = $marker })
                }
                response              = @{
                    status   = 429
                    headers  = @{ 'Content-Type' = 'application/json' }
                    jsonBody = @{
                        ok          = $false
                        error_code  = 429
                        description = 'Too Many Requests'
                        parameters  = @{ retry_after = 3 }
                    }
                }
            } | ConvertTo-Json -Depth 8
            $stubResp = Invoke-RestMethod -Uri ($TelegramProxyUrl.TrimEnd('/') + '/__admin/mappings') -Method Post -ContentType 'application/json' -Body $stubBody -TimeoutSec 5
            $stubId = [string]$stubResp.id

            $retryBefore = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_retry_total'
            $notifId = "chaos-429-$runTag"
            $payload = @{
                notificationId = $notifId
                subscriptionId = $subscriptionId
                playerId       = $playerId
                chatId         = $chatId
                kind           = 'NEWS'
                text           = "<b>[CHAOS: 429 Retry]</b> $marker - first attempt hit 429 (retry_after=3s), retried via RabbitMQ and delivered!"
                digestDay      = $null
                createdAt      = $null
                attempt        = 0
            }
            Publish-RabbitMessage -UiUrl $RabbitMqUiUrl -BasicAuthHeader $rmqAuth -Exchange 'notify.exchange' -RoutingKey 'send' -PayloadObj $payload -Attempt 0

            $retryDelta = 0
            $dbStatus = ''
            for ($w = 0; $w -lt 15; $w++) {
                Start-Sleep -Seconds 1
                $retryDelta = (Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_retry_total') - $retryBefore
                $dbStatus = Invoke-PgScalar -Container $PostgresContainer -User $dbUser -Db $dbName -Sql "SELECT COALESCE((SELECT status FROM sent_notifications WHERE notification_id = '$notifId'), 'MISSING');"
                if ($retryDelta -ge 1 -and $dbStatus -eq 'SENT') { break }
            }

            if ($retryDelta -ge 1 -and $dbStatus -eq 'SENT') {
                Add-CheckResult -Name 'tg-429-retry' -Status 'PASS' -Details "retry_delta=$retryDelta, final_status=$dbStatus"
            } else {
                Add-CheckResult -Name 'tg-429-retry' -Status 'FAIL' -Details "retry_delta=$retryDelta, final_status=$dbStatus"
            }
        } finally {
            if (-not [string]::IsNullOrWhiteSpace($stubId)) {
                try { Invoke-RestMethod -Uri ($TelegramProxyUrl.TrimEnd('/') + "/__admin/mappings/$stubId") -Method Delete -TimeoutSec 5 | Out-Null } catch {}
            }
        }
    }
}

# --- 8. Telegram 5xx -> Circuit Breaker OPEN & Recovery (via WireMock Proxy) ---
if ($Scenario -eq 'all' -or $Scenario -eq 'tg-5xx-cb-open') {
    Write-Host "`n--- [Chaos] Telegram 5xx -> Resilience4j CircuitBreaker OPEN & Recovery ---" -ForegroundColor Yellow
    if (-not $proxyActive) {
        Add-CheckResult -Name 'tg-5xx-cb-open' -Status 'WARN' -Details "Skipped (telegram-proxy not active). Start with: docker compose -f deploy/docker-compose.yml -f deploy/docker-compose.loadtest.yml up -d telegram-proxy notification"
    } else {
        $stubId = ''
        $realNotifId = "chaos-cb-real-$runTag"
        $synIds = New-Object System.Collections.Generic.List[string]
        try {
            $marker = "CHAOS-CB-$runTag"
            $stubBody = @{
                priority = 1
                request  = @{
                    method         = 'POST'
                    urlPathPattern = '/bot[^/]+/sendMessage'
                    bodyPatterns   = @(@{ contains = $marker })
                }
                response = @{
                    status   = 500
                    headers  = @{ 'Content-Type' = 'application/json' }
                    jsonBody = @{ ok = $false; error_code = 500; description = 'Simulated Telegram 500' }
                }
            } | ConvertTo-Json -Depth 8
            $stubResp = Invoke-RestMethod -Uri ($TelegramProxyUrl.TrimEnd('/') + '/__admin/mappings') -Method Post -ContentType 'application/json' -Body $stubBody -TimeoutSec 5
            $stubId = [string]$stubResp.id

            $cbOpenBefore = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_circuit_breaker_open_total'

            for ($i = 1; $i -le 5; $i++) {
                $synId = "chaos-cb-syn-$i-$runTag"
                $synIds.Add($synId)
                $synPayload = @{
                    notificationId = $synId
                    subscriptionId = $subscriptionId
                    playerId       = $playerId
                    chatId         = (-900900 - $i)
                    kind           = 'NEWS'
                    text           = "$marker synthetic #$i"
                    digestDay      = $null
                    createdAt      = $null
                    attempt        = 0
                }
                Publish-RabbitMessage -UiUrl $RabbitMqUiUrl -BasicAuthHeader $rmqAuth -Exchange 'notify.exchange' -RoutingKey 'send' -PayloadObj $synPayload -Attempt 0
            }

            $realPayload = @{
                notificationId = $realNotifId
                subscriptionId = $subscriptionId
                playerId       = $playerId
                chatId         = $chatId
                kind           = 'NEWS'
                text           = "<b>[CHAOS: CircuitBreaker Recovery]</b> $marker - held during CB OPEN and delivered after recovery!"
                digestDay      = $null
                createdAt      = $null
                attempt        = 0
            }
            Publish-RabbitMessage -UiUrl $RabbitMqUiUrl -BasicAuthHeader $rmqAuth -Exchange 'notify.exchange' -RoutingKey 'send' -PayloadObj $realPayload -Attempt 0

            $cbStateOpen = 0
            for ($w = 0; $w -lt 12; $w++) {
                Start-Sleep -Seconds 1
                $cbStateOpen = Get-PromMetricSum -Url $BaseUrl -MetricName 'resilience4j_circuitbreaker_state' -LabelFilter 'name="telegram",state="open"'
                if ($cbStateOpen -eq 1) { break }
            }

            if ($VerifyAlerts -and $cbStateOpen -eq 1) {
                Write-Host "  Waiting up to 35s for NotificationTelegramCircuitBreakerOpen alert..." -ForegroundColor DarkCyan
                $cbAlertState = Test-PrometheusAlertState -PromUrl $PrometheusUrl -AlertName 'NotificationTelegramCircuitBreakerOpen' -TimeoutSec 35
                if ($cbAlertState -in @('pending', 'firing')) {
                    Add-CheckResult -Name 'alert-cb-open' -Status 'PASS' -Details "NotificationTelegramCircuitBreakerOpen state=$cbAlertState"
                } else {
                    Add-CheckResult -Name 'alert-cb-open' -Status 'WARN' -Details "NotificationTelegramCircuitBreakerOpen state=$cbAlertState"
                }
            }

            # Remove 500 fault stub so recovery can succeed
            Invoke-RestMethod -Uri ($TelegramProxyUrl.TrimEnd('/') + "/__admin/mappings/$stubId") -Method Delete -TimeoutSec 5 | Out-Null
            $stubId = ''

            $realStatus = ''
            for ($w = 0; $w -lt 75; $w++) {
                Start-Sleep -Seconds 1
                $realStatus = Invoke-PgScalar -Container $PostgresContainer -User $dbUser -Db $dbName -Sql "SELECT COALESCE((SELECT status FROM sent_notifications WHERE notification_id = '$realNotifId'), 'WAITING');"
                if ($realStatus -eq 'SENT') { break }
            }
            $cbOpenAfter = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_circuit_breaker_open_total'

            if ($cbStateOpen -eq 1 -and $realStatus -eq 'SENT') {
                Add-CheckResult -Name 'tg-5xx-cb-open' -Status 'PASS' -Details "CB opened=1, short_circuited_delta=$($cbOpenAfter - $cbOpenBefore), real_recovery_status=$realStatus"
            } else {
                Add-CheckResult -Name 'tg-5xx-cb-open' -Status 'FAIL' -Details "CB opened=$cbStateOpen, real_recovery_status=$realStatus"
            }
        } finally {
            if (-not [string]::IsNullOrWhiteSpace($stubId)) {
                try { Invoke-RestMethod -Uri ($TelegramProxyUrl.TrimEnd('/') + "/__admin/mappings/$stubId") -Method Delete -TimeoutSec 5 | Out-Null } catch {}
            }
            if ($synIds.Count -gt 0) {
                $idList = ($synIds | ForEach-Object { "'$_'" }) -join ','
                try { $null = Invoke-PgScalar -Container $PostgresContainer -User $dbUser -Db $dbName -Sql "DELETE FROM sent_notifications WHERE notification_id IN ($idList);" } catch {}
            }
        }
    }
}

# --- 9. Disruptive: exchange-service down (Caffeine cache, 503, digest retry recovery) ---
if ($Scenario -eq 'exchange-down' -or ($Scenario -eq 'all' -and $IncludeDisruptive)) {
    Write-Host "`n--- [Disruptive Chaos] exchange-service down -> Caffeine Cache, 503, Digest Retry Recovery ---" -ForegroundColor Yellow
    try {
        # Warm Caffeine cache
        $warmResp = Invoke-WebRequest -UseBasicParsing -Uri ($BaseUrl.TrimEnd('/') + '/api/subscriptions') -Method Get -Headers $playerHeaders -TimeoutSec 5
        $retryBefore = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_retry_total'
        $digestSentBefore = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_sent_total' -LabelFilter 'kind="DAILY_DIGEST",result="sent"'

        & docker stop $ExchangeContainer | Out-Null

        # Cached key still 200
        $cachedStatus = 0
        try {
            $cResp = Invoke-WebRequest -UseBasicParsing -Uri ($BaseUrl.TrimEnd('/') + '/api/subscriptions') -Method Get -Headers $playerHeaders -TimeoutSec 5
            $cachedStatus = [int]$cResp.StatusCode
        } catch {
            if ($_.Exception.Response) { $cachedStatus = [int]$_.Exception.Response.StatusCode }
        }

        # Uncached key returns 503 (not 500)
        $uncachedStatus = 0
        try {
            $uResp = Invoke-WebRequest -UseBasicParsing -Uri ($BaseUrl.TrimEnd('/') + '/api/subscriptions') -Method Get -Headers @{ 'X-API-Key' = "uncached-chaos-$runTag" } -TimeoutSec 5
            $uncachedStatus = [int]$uResp.StatusCode
        } catch {
            if ($_.Exception.Response) { $uncachedStatus = [int]$_.Exception.Response.StatusCode }
        }

        # Digest fails exchange lookup -> goes to retry
        $adminHeaders = @{ 'X-Admin-Token' = $AdminToken }
        $null = Invoke-RestMethod -Uri ($BaseUrl.TrimEnd('/') + '/admin/digest/run') -Method Post -Headers $adminHeaders -TimeoutSec 10
        $retryDelta = 0
        for ($w = 0; $w -lt 12; $w++) {
            Start-Sleep -Seconds 1
            $retryDelta = (Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_retry_total') - $retryBefore
            if ($retryDelta -ge 1) { break }
        }

        & docker start $ExchangeContainer | Out-Null
        $exUp = Wait-HttpHealthUp -HealthUrl ($ExchangeUrl.TrimEnd('/') + '/actuator/health') -TimeoutSec 60

        $digestSentDelta = 0
        for ($w = 0; $w -lt 20; $w++) {
            Start-Sleep -Seconds 1
            $digestSentDelta = (Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_sent_total' -LabelFilter 'kind="DAILY_DIGEST",result="sent"') - $digestSentBefore
            if ($digestSentDelta -ge 1) { break }
        }

        if ($cachedStatus -eq 200 -and $uncachedStatus -eq 503 -and $retryDelta -ge 1 -and $exUp -and $digestSentDelta -ge 1) {
            Add-CheckResult -Name 'exchange-down' -Status 'PASS' -Details "cached=$cachedStatus, uncached=$uncachedStatus, retry_delta=$retryDelta, recovered_digest_sent=$digestSentDelta"
        } else {
            Add-CheckResult -Name 'exchange-down' -Status 'FAIL' -Details "cached=$cachedStatus, uncached=$uncachedStatus, retry_delta=$retryDelta, exUp=$exUp, digest_sent=$digestSentDelta"
        }
    } finally {
        & docker start $ExchangeContainer | Out-Null
        $null = Wait-HttpHealthUp -HealthUrl ($ExchangeUrl.TrimEnd('/') + '/actuator/health') -TimeoutSec 60
    }
}

# --- 10. Disruptive: market-data-service down during digest ---
if ($Scenario -eq 'market-data-down' -or ($Scenario -eq 'all' -and $IncludeDisruptive)) {
    Write-Host "`n--- [Disruptive Chaos] market-data-service down -> Graceful Digest Degradation ---" -ForegroundColor Yellow
    if ([string]::IsNullOrWhiteSpace($MarketDataContainer)) {
        Add-CheckResult -Name 'market-data-down' -Status 'WARN' -Details 'market-data container not found'
    } else {
        try {
            $sentBefore = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_sent_total' -LabelFilter 'kind="DAILY_DIGEST",result="sent"'
            & docker stop $MarketDataContainer | Out-Null
            $adminHeaders = @{ 'X-Admin-Token' = $AdminToken }
            $null = Invoke-RestMethod -Uri ($BaseUrl.TrimEnd('/') + '/admin/digest/run') -Method Post -Headers $adminHeaders -TimeoutSec 10
            $sentDelta = 0
            for ($w = 0; $w -lt 20; $w++) {
                Start-Sleep -Seconds 1
                $sentAfter = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_sent_total' -LabelFilter 'kind="DAILY_DIGEST",result="sent"'
                $sentDelta = $sentAfter - $sentBefore
                if ($sentDelta -ge 1) { break }
            }
            if ($sentDelta -ge 1) {
                Add-CheckResult -Name 'market-data-down' -Status 'PASS' -Details "Digest delivered without market-data (sent_delta=$sentDelta)"
            } else {
                Add-CheckResult -Name 'market-data-down' -Status 'FAIL' -Details "Digest not delivered while market-data down (sent_delta=$sentDelta)"
            }
        } finally {
            & docker start $MarketDataContainer | Out-Null
            $null = Wait-HttpHealthUp -HealthUrl 'http://localhost:8083/actuator/health' -TimeoutSec 60
        }
    }
}

# --- 11. Disruptive: notification-service restart + stale SENDING lock (>60s) recovery ---
if ($Scenario -eq 'notification-restart' -or ($Scenario -eq 'all' -and $IncludeDisruptive)) {
    Write-Host "`n--- [Disruptive Chaos] notification-service Restart & Stale SENDING Lock (>60s) ---" -ForegroundColor Yellow
    $staleId = "chaos-stale-$runTag"
    $null = Invoke-PgScalar -Container $PostgresContainer -User $dbUser -Db $dbName -Sql "INSERT INTO sent_notifications (notification_id, subscription_id, player_id, chat_id, kind, text, status, attempt, created_at, updated_at) VALUES ('$staleId', '$subscriptionId', '$playerId', $chatId, 'NEWS', 'stale', 'SENDING', 0, now() - interval '90 seconds', now() - interval '90 seconds') ON CONFLICT DO NOTHING;"

    & docker restart $NotificationContainer | Out-Null
    $notifUp = Wait-HttpHealthUp -HealthUrl ($BaseUrl.TrimEnd('/') + '/actuator/health') -TimeoutSec 60

    if ($notifUp) {
        $stalePayload = @{
            notificationId = $staleId
            subscriptionId = $subscriptionId
            playerId       = $playerId
            chatId         = $chatId
            kind           = 'NEWS'
            text           = "<b>[CHAOS: Stale Lock Recovery]</b> Recovered stale SENDING lock (&gt;60s) after notification-service restart!"
            digestDay      = $null
            createdAt      = $null
            attempt        = 0
        }
        Publish-RabbitMessage -UiUrl $RabbitMqUiUrl -BasicAuthHeader $rmqAuth -Exchange 'notify.exchange' -RoutingKey 'send' -PayloadObj $stalePayload -Attempt 0
        Start-Sleep -Seconds 4
        $staleStatus = Invoke-PgScalar -Container $PostgresContainer -User $dbUser -Db $dbName -Sql "SELECT status FROM sent_notifications WHERE notification_id = '$staleId';"
        $dlqSize = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_dlq_size'

        if ($staleStatus -eq 'SENT' -and $dlqSize -eq 0) {
            Add-CheckResult -Name 'notification-restart' -Status 'PASS' -Details "Recovered UP, stale SENDING lock status=$staleStatus, DLQ=$dlqSize"
        } else {
            Add-CheckResult -Name 'notification-restart' -Status 'FAIL' -Details "staleStatus=$staleStatus, DLQ=$dlqSize"
        }
    } else {
        Add-CheckResult -Name 'notification-restart' -Status 'FAIL' -Details "notification-service did not become UP within 60s"
    }
}

# --- 12. Disruptive: RabbitMQ Broker Restart ---
if ($Scenario -eq 'rabbit-restart' -or $IncludeBrokerRestart -or ($Scenario -eq 'all' -and $IncludeDisruptive)) {
    Write-Host "`n--- [Disruptive Chaos] RabbitMQ Container Restart Recovery ---" -ForegroundColor Yellow
    $sentBefore = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_sent_total' -LabelFilter 'kind="DAILY_DIGEST",result="sent"'
    & docker restart $RabbitContainer | Out-Null
    if ($LASTEXITCODE -ne 0) {
        Add-CheckResult -Name 'rabbit-restart' -Status 'FAIL' -Details "docker restart $RabbitContainer failed"
    } else {
        $recovered = Wait-HttpHealthUp -HealthUrl ($BaseUrl.TrimEnd('/') + '/actuator/health') -TimeoutSec 60
        if ($recovered) {
            $adminHeaders = @{ 'X-Admin-Token' = $AdminToken }
            $null = Invoke-RestMethod -Uri ($BaseUrl.TrimEnd('/') + '/admin/digest/run') -Method Post -Headers $adminHeaders -TimeoutSec 10
            Start-Sleep -Seconds 4
            $sentAfter = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_sent_total' -LabelFilter 'kind="DAILY_DIGEST",result="sent"'
            Add-CheckResult -Name 'rabbit-restart' -Status 'PASS' -Details "RabbitMQ recovered, health=UP, DAILY_DIGEST sent_delta=$($sentAfter - $sentBefore)"
        } else {
            Add-CheckResult -Name 'rabbit-restart' -Status 'FAIL' -Details "notification-service did not return to UP within 60s after RabbitMQ restart"
        }
    }
}

# --- 13. Secret Leak Audit in Container Logs ---
if ($Scenario -eq 'all' -or $Scenario -eq 'secret-audit') {
    Write-Host "`n--- [Security] Log Secret-Leak Audit ---" -ForegroundColor Yellow
    $logs = (& docker logs --since $runStartUtc $NotificationContainer 2>&1) -join "`n"
    $leaks = New-Object System.Collections.Generic.List[string]

    if (-not [string]::IsNullOrWhiteSpace($tgBotToken) -and $logs.Contains($tgBotToken)) {
        $leaks.Add('TELEGRAM_BOT_TOKEN')
    }
    if (-not [string]::IsNullOrWhiteSpace($ApiKey) -and $logs.Contains($ApiKey)) {
        $leaks.Add('API_KEY')
    }
    if (-not [string]::IsNullOrWhiteSpace($AdminToken) -and $logs.Contains($AdminToken)) {
        $leaks.Add('ADMIN_TOKEN')
    }
    if ($logs.Contains([string]$chatId)) {
        $leaks.Add('UNMASKED_CHAT_ID')
    }

    if ($leaks.Count -eq 0) {
        Add-CheckResult -Name 'secret-audit' -Status 'PASS' -Details 'Zero secrets or unmasked chat_id found in notification-service logs'
    } else {
        Add-CheckResult -Name 'secret-audit' -Status 'FAIL' -Details ("Leaked in logs: " + ($leaks -join ', '))
    }
}

Write-Host "`n=== Chaos Summary ===" -ForegroundColor Cyan
$script:Checks | Format-Table -AutoSize
$failCount = ($script:Checks | Where-Object { $_.Status -eq 'FAIL' }).Count
if ($failCount -gt 0) {
    exit 1
}
exit 0
