<#
.SYNOPSIS
  Teste de carga para achar vazamento de memória na API.

.DESCRIPTION
  Sobe o jar já compilado (target/) na porta 8099, com o mesmo heap de produção (-Xmx1024m, SerialGC), contra o
  banco e o Redis locais do Docker. Manda rodadas de requisições (vitrine da Estante, configuração, 404 e 401, que
  passam pelos filtros de tráfego e de limite) e, depois de cada rodada, força a coleta de lixo e mede o heap que
  sobrou. Se a memória não volta (cresce mais que 32 MB ou 20% entre a primeira e a última rodada), falha.

  Roda sozinho ou pelo saude.ps1 na varredura completa (-Completo ou uma vez por semana). Devolve uma linha:
  "ok - ...", "pulado - ..." ou "FALHOU - ...".

.EXAMPLE
  .\scripts\carga-memoria.ps1
#>
param([string]$Out, [int]$Rounds = 3, [int]$PerRound = 3000, [int]$Port = 8099)

$ErrorActionPreference = "Stop"
$root = Split-Path $PSScriptRoot -Parent
$project = Split-Path $root -Parent
if (-not $Out) { $Out = Join-Path $project "booksmith-data\saude" }
New-Item -ItemType Directory -Force $Out | Out-Null
$portable = Join-Path $project "tools\jdk-25"
$javaHome = if ($env:JAVA_HOME) { $env:JAVA_HOME } elseif (Test-Path (Join-Path $portable "bin\java.exe")) { $portable } else { "C:\Program Files\Java\latest\jdk-25" }
$java = Join-Path $javaHome "bin\java.exe"
$jcmd = Join-Path $javaHome "bin\jcmd.exe"
$jstat = Join-Path $javaHome "bin\jstat.exe"

function Listening($port) {
    $client = New-Object Net.Sockets.TcpClient
    try { $client.Connect("127.0.0.1", $port); return $true } catch { return $false } finally { $client.Dispose() }
}

$jar = Get-ChildItem (Join-Path $root "target") -Filter "booksmith-app-*.jar" -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -notlike "*.original" } | Sort-Object LastWriteTime -Descending | Select-Object -First 1
if (-not $jar) { return "pulado - sem o jar em target/ (rode mvnw verify antes)" }
if (-not ((Listening 5432) -and (Listening 6379))) { return "pulado - banco ou Redis do Docker fora do ar" }
if (Listening $Port) { return "pulado - a porta $Port já está em uso" }

# A API de teste: o heap e o coletor de produção; limites por IP altos (a carga vem toda do mesmo endereço)
$info = New-Object Diagnostics.ProcessStartInfo
$info.FileName = $java
$info.Arguments = "-Xshare:off -Xms256m -Xmx1024m -XX:+UseSerialGC -jar `"$($jar.FullName)`""
$info.WorkingDirectory = $root
$info.UseShellExecute = $false
$info.RedirectStandardOutput = $true
$info.RedirectStandardError = $true
$info.CreateNoWindow = $true
$vars = @{
    SERVER_PORT = "$Port"; RATE_LIMIT_GENERAL_PER_MINUTE = "1000000"; RATE_LIMIT_AUTH_PER_MINUTE = "1000000";
    RATE_LIMIT_ACCOUNT_PER_MINUTE = "1000000"; MFA_REQUIRED = "false"; JAVA_TOOL_OPTIONS = "";
    GOOGLE_CLIENT_ID = $(if ($env:GOOGLE_CLIENT_ID) { $env:GOOGLE_CLIENT_ID } else { "dev-local" });
    GOOGLE_CLIENT_SECRET = $(if ($env:GOOGLE_CLIENT_SECRET) { $env:GOOGLE_CLIENT_SECRET } else { "dev-local" })
}
foreach ($k in $vars.Keys) { $info.EnvironmentVariables[$k] = $vars[$k] }
$log = Join-Path $Out "carga-api.log"
$process = [Diagnostics.Process]::Start($info)
# Esvazia a saída em segundo plano (senão o buffer enche e a API trava) e guarda no log
$outTask = $process.StandardOutput.ReadToEndAsync()
$errTask = $process.StandardError.ReadToEndAsync()

$base = "http://127.0.0.1:$Port"
$client = New-Object Net.Http.HttpClient
$client.Timeout = [TimeSpan]::FromSeconds(30)

function HeapAfterGc() {
    & $jcmd $process.Id GC.run 2>$null | Out-Null
    Start-Sleep -Milliseconds 500
    # jstat -gc: cabeçalho e valores em KB (vírgula decimal no Windows em português); usado = eden + sobreviventes + old gen
    $lines = @(& $jstat -gc $process.Id 2>$null | Where-Object { $_ -match '\S' -and $_ -notmatch 'JAVA_TOOL_OPTIONS' })
    $names = $lines[0].Trim() -split '\s+'
    $values = $lines[1].Trim() -split '\s+'
    $used = 0.0
    foreach ($column in "S0U", "S1U", "EU", "OU") {
        $at = [array]::IndexOf($names, $column)
        if ($at -ge 0) { $used += [double]::Parse($values[$at].Replace(',', '.'), [Globalization.CultureInfo]::InvariantCulture) }
    }
    return [math]::Round($used / 1024)
}

function Round($count) {
    $paths = @("/api/v1/shelf/status", "/api/v1/shelf/works", "/api/v1/shelf/works?q=farol", "/api/v1/auth/config",
        "/api/v1/shelf/works/nao-existe-carga", "/api/v1/books", "/actuator/health", "/api/v1/nao-existe")
    $errors = 0
    for ($i = 0; $i -lt $count; $i += 25) {
        $tasks = @()
        for ($j = $i; $j -lt [math]::Min($i + 25, $count); $j++) {
            $tasks += $client.GetAsync($base + $paths[$j % $paths.Count])
        }
        try { [Threading.Tasks.Task]::WaitAll([Threading.Tasks.Task[]]$tasks) } catch { }
        foreach ($t in $tasks) {
            if ($t.IsFaulted -or [int]$t.Result.StatusCode -ge 500) { $errors++ }
            if (-not $t.IsFaulted) { $t.Result.Dispose() }
        }
    }
    return $errors
}

try {
    $up = $false
    for ($i = 0; $i -lt 60 -and -not $process.HasExited; $i++) {
        try { if ((Invoke-RestMethod "$base/actuator/health" -TimeoutSec 2).status -eq "UP") { $up = $true; break } } catch { }
        Start-Sleep -Seconds 2
    }
    if (-not $up) { return "FALHOU - a API de teste não subiu (ver carga-api.log)" }

    $errors = Round 500                                   # aquecimento: classes, caches e conexões
    $heaps = @(HeapAfterGc)
    for ($r = 1; $r -le $Rounds; $r++) {
        $errors += Round $PerRound
        $heaps += HeapAfterGc
    }
    $first = $heaps[1]
    $last = $heaps[-1]
    $limit = [math]::Max(32, [math]::Round($first * 0.2))
    $summary = "heap depois da coleta: $($heaps -join ' -> ') MB em $($Rounds * $PerRound + 500) requisições"
    if ($errors -gt 0) { return "FALHOU - $errors respostas 5xx ou sem resposta na carga ($summary; ver carga-api.log)" }
    if ($last - $first -gt $limit) { return "FALHOU - a memória não voltou: cresceu $($last - $first) MB (limite $limit MB); $summary" }
    return "ok - $summary"
} finally {
    $client.Dispose()
    if (-not $process.HasExited) { $process.Kill(); $process.WaitForExit(10000) | Out-Null }
    try { ($outTask.Result + $errTask.Result) | Set-Content $log -Encoding UTF8 } catch { }
}
