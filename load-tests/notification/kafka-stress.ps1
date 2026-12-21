[CmdletBinding()]
param(
    [int]$EventsPerSecond = 150,
    [int]$DurationSeconds = 20,
    [int]$VirtualChats = 60,
    [string]$StressTicker = 'K6STRS',

    [string]$BaseUrl = 'http://localhost:8084',
    [string]$TelegramProxyUrl = 'http://localhost:18089',
    [string]$PrometheusUrl = 'http://localhost:9090',

    [string]$KafkaContainer = '',
    [string]$PostgresContainer = '',
    [string]$NotificationContainer = '',
    [switch]$Force
)

$ErrorActionPreference = 'Stop'

function Read-DotEnvValue {
    param([string]$FilePath, [string]$Key, [string]$DefaultValue = '')
    if (-not (Test-Path $FilePath)) { return $DefaultValue }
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
            if (-not [string]::IsNullOrWhiteSpace($v)) { return $v }
        }
    }
    return $DefaultValue
}

function Find-DockerContainer {
    param([string]$Pattern, [string]$ExcludePattern = '')
    $names = & docker ps --format "{{.Names}}" 2>$null
    if ($LASTEXITCODE -ne 0 -or -not $names) { return '' }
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
    param([string]$Url, [string]$MetricName, [string]$LabelFilter = '')
    $sum = 0.0
    $resp = Invoke-WebRequest -UseBasicParsing -Uri ($Url.TrimEnd('/') + '/actuator/prometheus') -TimeoutSec 5
    foreach ($line in ($resp.Content -split "`n")) {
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

function Get-PromMetricMax {
    param([string]$Url, [string]$MetricName, [string]$LabelFilter = '')
    $maxVal = 0.0
    $resp = Invoke-WebRequest -UseBasicParsing -Uri ($Url.TrimEnd('/') + '/actuator/prometheus') -TimeoutSec 5
    foreach ($line in ($resp.Content -split "`n")) {
        $t = $line.Trim()
        if ($t -eq '' -or $t.StartsWith('#')) { continue }
        if (-not ($t.StartsWith($MetricName + '{') -or $t.StartsWith($MetricName + ' '))) { continue }
        if (-not [string]::IsNullOrWhiteSpace($LabelFilter) -and ($t.IndexOf($LabelFilter) -lt 0)) { continue }
        $parts = $t -split '\s+'
        if ($parts.Length -ge 2) {
            $val = 0.0
            if ([double]::TryParse($parts[$parts.Length - 1], [System.Globalization.NumberStyles]::Float, [System.Globalization.CultureInfo]::InvariantCulture, [ref]$val)) {
                if ($val -gt $maxVal) { $maxVal = $val }
            }
        }
    }
    return $maxVal
}

function Invoke-PgExec {
    param([string]$Container, [string]$User, [string]$Db, [string]$Sql)
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = 'docker'
    $psi.Arguments = "exec -i $Container psql -v ON_ERROR_STOP=1 -U $User -d $Db -tA"
    $psi.RedirectStandardInput = $true
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.UseShellExecute = $false
    $proc = [System.Diagnostics.Process]::Start($psi)
    $proc.StandardInput.Write($Sql)
    $proc.StandardInput.Close()
    $proc.WaitForExit(30000) | Out-Null
    $stdout = $proc.StandardOutput.ReadToEnd()
    $stderr = $proc.StandardError.ReadToEnd()
    if ($proc.ExitCode -ne 0) {
        throw "psql failed (exit $($proc.ExitCode)): $stderr"
    }
    return $stdout.Trim()
}

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$deployEnv = Join-Path $repoRoot 'deploy\.env'
$dbUser = Read-DotEnvValue -FilePath $deployEnv -Key 'NOTIFICATION_DB_USER' 'lolance'
$dbName = Read-DotEnvValue -FilePath $deployEnv -Key 'NOTIFICATION_DB_NAME' 'notification'

if ([string]::IsNullOrWhiteSpace($KafkaContainer)) {
    $KafkaContainer = Find-DockerContainer -Pattern 'kafka' -ExcludePattern 'init|connect|debezium'
}
if ([string]::IsNullOrWhiteSpace($PostgresContainer)) {
    $PostgresContainer = Find-DockerContainer -Pattern 'notification-postgres'
}
if ([string]::IsNullOrWhiteSpace($NotificationContainer)) {
    $NotificationContainer = Find-DockerContainer -Pattern 'notification' -ExcludePattern 'postgres'
}

if ([string]::IsNullOrWhiteSpace($KafkaContainer) -or [string]::IsNullOrWhiteSpace($PostgresContainer) -or [string]::IsNullOrWhiteSpace($NotificationContainer)) {
    throw "Missing required containers (kafka='$KafkaContainer', pg='$PostgresContainer', notification='$NotificationContainer')."
}

$health = Invoke-RestMethod -Uri ($BaseUrl.TrimEnd('/') + '/actuator/health') -Method Get -TimeoutSec 5
if ($health.status -ne 'UP') {
    throw "notification-service health is $($health.status) (expected UP)"
}

# Safety guard: never send synthetic -900xxx chat_ids to real api.telegram.org
$envLines = & docker inspect --format "{{range .Config.Env}}{{println .}}{{end}}" $NotificationContainer 2>$null
$senderMode = ''
$tgBaseUrl = ''
foreach ($l in $envLines) {
    if ($l -match '^NOTIFICATION_SENDER=(.*)$') { $senderMode = $Matches[1].Trim() }
    if ($l -match '^TELEGRAM_API_BASE_URL=(.*)$') { $tgBaseUrl = $Matches[1].Trim() }
}

$usingProxy = $false
if ($tgBaseUrl -match 'telegram-proxy') {
    try {
        $proxyHealth = Invoke-WebRequest -UseBasicParsing -Uri ($TelegramProxyUrl.TrimEnd('/') + '/__admin/health') -TimeoutSec 3
        if ($proxyHealth.StatusCode -eq 200) { $usingProxy = $true }
    } catch {
        $usingProxy = $false
    }
}

if ($senderMode -ne 'log' -and (-not $usingProxy) -and (-not $Force)) {
    throw @"
SAFETY BLOCK: notification-service is configured with NOTIFICATION_SENDER='$senderMode' and TELEGRAM_API_BASE_URL='$tgBaseUrl'.
Running high-throughput stress with synthetic chat_ids against real api.telegram.org will flood Telegram with 400 errors!
Start the WireMock proxy overlay first:
  docker compose -f deploy/docker-compose.yml -f deploy/docker-compose.loadtest.yml up -d telegram-proxy notification
Or pass -Force to override.
"@
}

Write-Host "=== LOLance Kafka High-Throughput Stress ===" -ForegroundColor Cyan
Write-Host "Target: ${EventsPerSecond} events/s x ${DurationSeconds}s = $($EventsPerSecond * $DurationSeconds) events | VirtualChats: $VirtualChats | Ticker: $StressTicker" -ForegroundColor DarkCyan
Write-Host "Sender: $senderMode | TelegramBase: $tgBaseUrl | ProxyActive: $usingProxy" -ForegroundColor DarkCyan

$playerIds = New-Object System.Collections.Generic.List[string]
$subIds = New-Object System.Collections.Generic.List[string]
$eventIds = New-Object System.Collections.Generic.List[string]
$sqlBuilder = New-Object System.Text.StringBuilder

for ($i = 1; $i -le $VirtualChats; $i++) {
    $playerUuid = [Guid]::NewGuid().ToString()
    $sid = [Guid]::NewGuid().ToString()
    $cid = -900000 - $i
    $playerIds.Add($playerUuid)
    $subIds.Add($sid)
    [void]$sqlBuilder.AppendLine("INSERT INTO telegram_links (player_id, chat_id, created_at, updated_at) VALUES ('$playerUuid', $cid, now(), now()) ON CONFLICT DO NOTHING;")
    [void]$sqlBuilder.AppendLine("INSERT INTO subscriptions (id, player_id, type, ticker, threshold_minor, one_shot, active, created_at, updated_at) VALUES ('$sid', '$playerUuid', 'MY_TRADES', '$StressTicker', NULL, false, true, now(), now());")
}

$totalProduced = 0
$overallExit = 0
$proc = $null

try {
    Write-Host "`n>>> Seeding $VirtualChats synthetic players & MY_TRADES subscriptions..." -ForegroundColor Yellow
    $null = Invoke-PgExec -Container $PostgresContainer -User $dbUser -Db $dbName -Sql $sqlBuilder.ToString()

    $consumedBefore = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_kafka_consumed_total' -LabelFilter 'topic="trades"'
    $rabbitBefore = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_rabbit_published_total'
    $sentBefore = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_sent_total' -LabelFilter 'result="sent"'
    $rateBefore = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_rate_limited_total'
    $dltBefore = Get-PromMetricSum -Url $BaseUrl -MetricName 'kafka_dlt_messages_total'

    Write-Host ">>> Streaming TradeExecuted events into Kafka topic 'trades'..." -ForegroundColor Yellow
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = 'docker'
    $psi.Arguments = "exec -i $KafkaContainer /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server kafka:29092 --topic trades"
    $psi.RedirectStandardInput = $true
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.UseShellExecute = $false
    $proc = [System.Diagnostics.Process]::Start($psi)

    $swTotal = [System.Diagnostics.Stopwatch]::StartNew()
    $seqBase = 88000000

    for ($sec = 1; $sec -le $DurationSeconds; $sec++) {
        $swSec = [System.Diagnostics.Stopwatch]::StartNew()
        for ($j = 0; $j -lt $EventsPerSecond; $j++) {
            $idx = ($totalProduced) % $VirtualChats
            $buyerId = $playerIds[$idx]
            $evtId = [Guid]::NewGuid().ToString()
            $tradeId = [Guid]::NewGuid().ToString()
            $eventIds.Add($evtId)
            $seq = $seqBase + $totalProduced
            $ts = (Get-Date).ToUniversalTime().ToString('o')
            $json = "{`"eventId`":`"$evtId`",`"occurredAt`":`"$ts`",`"schemaVersion`":1,`"tradeId`":`"$tradeId`",`"sequence`":$seq,`"ticker`":`"$StressTicker`",`"priceMinor`":1500,`"quantity`":1,`"buyerId`":`"$buyerId`",`"sellerId`":`"00000000-0000-0000-0000-000000000001`",`"buyOrderId`":`"$evtId`",`"sellOrderId`":`"$tradeId`",`"aggressorSide`":`"BUY`",`"kind`":`"DELISTING_SETTLEMENT`"}"
            $proc.StandardInput.WriteLine($json)
            $totalProduced++
        }
        $proc.StandardInput.Flush()
        $elapsedMs = $swSec.ElapsedMilliseconds
        $sleepMs = 1000 - $elapsedMs
        if ($sleepMs -gt 10) {
            Start-Sleep -Milliseconds $sleepMs
        }
        Write-Host ("  [{0,2}s/{1}s] produced={2} (~{3:N0} ev/s)" -f $sec, $DurationSeconds, $totalProduced, ($totalProduced / [Math]::Max(0.1, $swTotal.Elapsed.TotalSeconds)))
    }

    $proc.StandardInput.Close()
    $proc.WaitForExit(15000) | Out-Null
    $swTotal.Stop()
    $actualRps = $totalProduced / [Math]::Max(0.1, $swTotal.Elapsed.TotalSeconds)

    Write-Host "`n>>> Polling drain, Kafka lag, HikariCP, and global Bucket4j (up to 35s)..." -ForegroundColor Yellow
    $maxLag = 0.0
    $maxHikari = 0.0
    $finalLag = 0.0
    $consumedDelta = 0.0
    $sentDelta = 0.0
    $rateDelta = 0.0

    for ($w = 1; $w -le 18; $w++) {
        Start-Sleep -Seconds 2
        $consumedNow = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_kafka_consumed_total' -LabelFilter 'topic="trades"'
        $sentNow = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_sent_total' -LabelFilter 'result="sent"'
        $rateNow = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_rate_limited_total'
        $lagNow = Get-PromMetricMax -Url $BaseUrl -MetricName 'kafka_consumer_fetch_manager_records_lag_max'
        $hikariNow = Get-PromMetricMax -Url $BaseUrl -MetricName 'hikaricp_connections_active'

        $consumedDelta = $consumedNow - $consumedBefore
        $sentDelta = $sentNow - $sentBefore
        $rateDelta = $rateNow - $rateBefore
        $finalLag = $lagNow
        if ($lagNow -gt $maxLag) { $maxLag = $lagNow }
        if ($hikariNow -gt $maxHikari) { $maxHikari = $hikariNow }

        Write-Host ("  drain {0,2}s | consumed=+{1:N0}/{2} | sent=+{3:N0} | rateLimited=+{4:N0} | lag={5:N0} | hikariActive={6:N0}" -f ($w * 2), $consumedDelta, $totalProduced, $sentDelta, $rateDelta, $lagNow, $hikariNow)
        if ($consumedDelta -ge ($totalProduced * 0.99) -and $sentDelta -ge ($totalProduced * 0.95) -and $lagNow -eq 0) {
            break
        }
    }

    $rabbitDelta = (Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_rabbit_published_total') - $rabbitBefore
    $dlqSize = Get-PromMetricSum -Url $BaseUrl -MetricName 'notification_dlq_size'
    $dltDelta = (Get-PromMetricSum -Url $BaseUrl -MetricName 'kafka_dlt_messages_total') - $dltBefore

    Write-Host "`n=== Kafka Stress Results ===" -ForegroundColor Cyan
    Write-Host ("Produced        : {0} events in {1:N1}s ({2:N1} ev/s)" -f $totalProduced, $swTotal.Elapsed.TotalSeconds, $actualRps)
    Write-Host ("Kafka Consumed  : +{0:N0} | Rabbit Published: +{1:N0} | Delivered: +{2:N0}" -f $consumedDelta, $rabbitDelta, $sentDelta)
    Write-Host ("Rate Limited    : +{0:N0} | Peak Lag: {1:N0} (final: {2:N0}) | Peak Hikari Active: {3:N0}" -f $rateDelta, $maxLag, $finalLag, $maxHikari)
    Write-Host ("DLQ Size        : {0:N0} | Kafka DLT Delta: +{1:N0}" -f $dlqSize, $dltDelta)

    $passConsumed = ($consumedDelta -ge ($totalProduced * 0.95))
    $passDlt = ($dltDelta -eq 0)
    $passDlq = ($dlqSize -eq 0)
    $passRate = ($totalProduced -le (30 * $DurationSeconds)) -or ($rateDelta -gt 0) -or ($senderMode -eq 'log')

    if ($passConsumed -and $passDlt -and $passDlq -and $passRate) {
        Write-Host "[PASS] Kafka high-throughput stress passed all checks!" -ForegroundColor Green
    } else {
        Write-Host "[FAIL] Stress check failed: consumedOk=$passConsumed dltOk=$passDlt dlqOk=$passDlq rateLimiterOk=$passRate" -ForegroundColor Red
        $overallExit = 1
    }
}
finally {
    if ($null -ne $proc -and -not $proc.HasExited) {
        try { $proc.Kill() } catch {}
    }
    Write-Host "`n>>> Cleaning up synthetic stress data from Postgres..." -ForegroundColor DarkCyan
    if ($playerIds.Count -gt 0) {
        $pidList = ($playerIds | ForEach-Object { "'$_'" }) -join ','
        $cleanSql = @"
DELETE FROM sent_notifications WHERE player_id IN ($pidList);
DELETE FROM notification_log WHERE subscription_id IN (SELECT id FROM subscriptions WHERE player_id IN ($pidList));
DELETE FROM subscriptions WHERE player_id IN ($pidList);
DELETE FROM telegram_links WHERE player_id IN ($pidList);
DELETE FROM daily_stats WHERE player_id IN ($pidList);
"@
        if ($eventIds.Count -gt 0) {
            $eidList = ($eventIds | ForEach-Object { "'$_'" }) -join ','
            $cleanSql += "`nDELETE FROM processed_trade_stats WHERE event_id IN ($eidList);"
        }
        try {
            $null = Invoke-PgExec -Container $PostgresContainer -User $dbUser -Db $dbName -Sql $cleanSql
            Write-Host "Cleanup completed." -ForegroundColor DarkCyan
        } catch {
            Write-Warning ("Cleanup warning: " + $_.Exception.Message)
        }
    }
}

exit $overallExit
