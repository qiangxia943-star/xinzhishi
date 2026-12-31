<#
.SYNOPSIS
  微信公众号科研 本地更新投送脚本（无需公网服务器、无需管理员权限）。

.DESCRIPTION
  在电脑上启动一个极简 HTTP 服务，向手机提供：
    GET /version.json  更新清单（versionCode / versionName / apkSize / apkSha256 / changelog）
    GET /app.apk       APK 安装包（同时兼容 /新知识.apk、/xinzhishi.apk）
    GET /             简易说明页
  默认仅监听本机回环 127.0.0.1（安全且与应用明文策略一致）：
    ① 模拟器：在模拟器「我的 → 检查更新 / 本地升级 → PC 投送地址」填 http://10.0.2.2:<端口>
    ② USB 真机：先执行 adb reverse tcp:<端口> tcp:<端口>，再填 http://127.0.0.1:<端口>
    ③ 无线传包：直接使用「我的 → 检查更新 / 本地升级 → 方式二 选择本地 APK」
  下载后会校验 SHA-256、包名、版本号与签名证书指纹，再调起系统安装器。

  提示：
  - 脚本从 android/app/build.gradle.kts 自动读取 versionCode / versionName，并实时计算 APK 的 SHA-256；
  - 首次运行 Windows 防火墙可能询问是否允许专用网络访问，请选择「允许」；
  - 应用明文策略仅允许 127.0.0.1 / localhost / 10.0.2.2 / *.local；Wi-Fi 局域网 IP 的 HTTP 会被系统拦截，
    因此默认不推荐也无须使用 http://192.168.x.x:<端口>；确需其它地址请显式传 -BindAddress；
  - 按 Ctrl+C 或关闭窗口即可停止投送服务。

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File .\scripts\serve_update.ps1
  powershell -ExecutionPolicy Bypass -File .\scripts\serve_update.ps1 -Port 8765 -ApkPath ".\android\app\build\outputs\apk\debug\app-debug.apk"
#>
param(
    [int]$Port = 8765,
    [string]$ApkPath = '',
    [string]$BindAddress = '',
    [int]$AdvertiseVersionCode = 0,
    [string]$AdvertiseVersionName = '',
    [string]$Changelog = ''
)

$ErrorActionPreference = 'Stop'
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch {}
$scriptRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$projectRoot = Split-Path -Parent $scriptRoot
$gradleFile = Join-Path $projectRoot 'android\app\build.gradle.kts'
if ([string]::IsNullOrWhiteSpace($ApkPath)) {
    $ApkPath = Join-Path $projectRoot 'android\app\build\outputs\apk\debug\app-debug.apk'
}
if (-not (Test-Path -LiteralPath $ApkPath)) {
    Write-Host "[ERROR] 找不到 APK：$ApkPath" -ForegroundColor Red
    Write-Host "        请先在 android 目录运行 .\gradlew.bat assembleDebug 构建，或用 -ApkPath 指定 APK 路径。"
    exit 1
}
$apkFile = Get-Item -LiteralPath $ApkPath
$apkSize = $apkFile.Length
$apkBytes = [System.IO.File]::ReadAllBytes($apkFile.FullName)
$shaAlg = [System.Security.Cryptography.SHA256]::Create()
try {
    $hashBytes = $shaAlg.ComputeHash($apkBytes)
} finally {
    $shaAlg.Dispose()
}
$sha = (($hashBytes | ForEach-Object { $_.ToString('x2') }) -join '').ToLowerInvariant()

$versionCode = 0
$versionName = ''
if (Test-Path -LiteralPath $gradleFile) {
    $gradleText = [System.IO.File]::ReadAllText($gradleFile, [System.Text.Encoding]::UTF8)
    $mCode = [regex]::Match($gradleText, 'versionCode\s*=\s*(\d+)')
    $mName = [regex]::Match($gradleText, 'versionName\s*=\s*"([^"]+)"')
    if ($mCode.Success) { $versionCode = [int]$mCode.Groups[1].Value }
    if ($mName.Success) { $versionName = $mName.Groups[1].Value }
}
if ($AdvertiseVersionCode -gt 0) { $versionCode = $AdvertiseVersionCode }
if (-not [string]::IsNullOrWhiteSpace($AdvertiseVersionName)) { $versionName = $AdvertiseVersionName }
if ($versionCode -le 0) { $versionCode = 1 }
if ([string]::IsNullOrWhiteSpace($versionName)) { $versionName = '3.1.0' }
if ([string]::IsNullOrWhiteSpace($Changelog)) {
    $Changelog = "微信公众号科研 v$versionName 本地更新：Word 离线预览、三态主题、中文推荐与时间线导入时间视图"
}

$manifest = [ordered]@{
    versionCode = $versionCode
    versionName = $versionName
    apkUrl = 'app.apk'
    apkSize = [long]$apkSize
    apkSha256 = $sha
    changelog = $Changelog
    minSdk = 26
}
$manifestJson = $manifest | ConvertTo-Json -Depth 4
$manifestBytes = [System.Text.Encoding]::UTF8.GetBytes($manifestJson)

$indexHtml = @"
<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>新知识本地更新投送</title>
<style>body{font-family:sans-serif;background:#0a0e1a;color:#f0f1f3;padding:24px;line-height:1.7}a{color:#00d9c4}code{background:#1a1f33;padding:2px 6px;border-radius:6px}</style></head>
<body>
<h2>新知识 · 本地更新投送</h2>
<p>版本：<b>v$versionName（$versionCode）</b> · 大小：$([math]::Round($apkSize/1MB,2)) MB</p>
<p>SHA-256：<code>$sha</code></p>
<p>手机打开新知识 → 我的 → 检查更新 / 本地升级 → PC 投送地址，输入本页地址即可。</p>
<p><a href="/version.json">version.json</a> · <a href="/app.apk">下载 APK</a></p>
</body></html>
"@
$indexBytes = [System.Text.Encoding]::UTF8.GetBytes($indexHtml)

function Send-HttpResponse {
    param(
        [System.IO.Stream]$Stream,
        [int]$StatusCode,
        [string]$Reason,
        [string]$ContentType,
        [byte[]]$Body,
        [bool]$HeadOnly
    )
    $header = "HTTP/1.1 $StatusCode $Reason`r`nContent-Type: $ContentType`r`nContent-Length: $($Body.Length)`r`nCache-Control: no-store`r`nConnection: close`r`n`r`n"
    $headerBytes = [System.Text.Encoding]::ASCII.GetBytes($header)
    $Stream.Write($headerBytes, 0, $headerBytes.Length)
    if (-not $HeadOnly -and $Body.Length -gt 0) {
        $Stream.Write($Body, 0, $Body.Length)
    }
    $Stream.Flush()
}

# 默认严格监听本机回环 127.0.0.1：模拟器 10.0.2.2 与 USB adb reverse 均直接可用，且与应用明文策略一致。
# 可选 -BindAddress auto：自动选择本机私有局域网 IPv4，找不到时严格回退 127.0.0.1（绝不回退任意 IPv4）；
# 也可显式指定 -BindAddress <IP> / 0.0.0.0（需自行注意防火墙，且 Wi-Fi 明文 HTTP 会被应用 NSC 拦截）。
$ips = @()
try {
    foreach ($ni in [System.Net.NetworkInformation.NetworkInterface]::GetAllNetworkInterfaces()) {
        if ($ni.OperationalStatus.ToString() -ne 'Up') { continue }
        foreach ($ua in $ni.GetIPProperties().UnicastAddresses) {
            if ($ua.Address.AddressFamily.ToString() -ne 'InterNetwork') { continue }
            $addr = $ua.Address.IPAddressToString
            if ($addr -notlike '127.*' -and $addr -notlike '169.254.*') { $ips += $addr }
        }
    }
    $ips = @($ips | Select-Object -Unique)
} catch {
}
$bindIp = ''
if ([string]::IsNullOrWhiteSpace($BindAddress)) {
    $bindIp = '127.0.0.1'
} elseif ($BindAddress.Trim() -eq 'auto') {
    $priv = $ips | Where-Object { $_ -match '^(192\.168\.|10\.|172\.(1[6-9]|2[0-9]|3[01])\.)' } | Select-Object -First 1
    if ($priv) { $bindIp = $priv } else { $bindIp = '127.0.0.1' }
} else {
    $bindIp = $BindAddress.Trim()
    if ($bindIp -eq '0.0.0.0' -or $bindIp -eq '::') {
        Write-Host "[提示] 已显式指定 -BindAddress $bindIp：将监听所有网卡，请注意防火墙与局域网暴露面。" -ForegroundColor Yellow
    } elseif ($bindIp -ne '127.0.0.1' -and $bindIp -ne 'localhost' -and $bindIp -ne '::1') {
        Write-Host "[提示] 已显式指定非回环地址 $bindIp：Wi-Fi 明文 HTTP 会被应用 network_security_config 拦截；模拟器/真机仍建议 127.0.0.1 + adb reverse 或 10.0.2.2。" -ForegroundColor Yellow
    }
}

$listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Parse($bindIp), $Port)
try {
    $listener.Start()
} catch {
    Write-Host "[ERROR] 无法监听端口 $Port：$($_.Exception.Message)" -ForegroundColor Red
    Write-Host "        请换一个端口，例如 -Port 8766，或检查 -BindAddress（默认 127.0.0.1）。"
    exit 1
}
Write-Host ''
Write-Host '============================================================' -ForegroundColor Cyan
Write-Host '  新知识 · 本地更新投送服务已启动' -ForegroundColor Cyan
Write-Host "  版本：v$versionName（$versionCode） · $([math]::Round($apkSize/1MB,2)) MB"
Write-Host "  SHA-256：$sha"
Write-Host "  APK：$($apkFile.FullName)"
Write-Host "  监听地址：${bindIp}:$Port"
Write-Host ''
Write-Host '  在手机「新知识 → 我的 → 检查更新 / 本地升级 → PC 投送地址」使用：'
Write-Host "    ① 模拟器：http://10.0.2.2:$Port" -ForegroundColor Green
Write-Host "    ② USB 真机：先执行 adb reverse tcp:$Port tcp:$Port，再填 http://127.0.0.1:$Port" -ForegroundColor Green
Write-Host "    ③ 无线传包：直接走「方式二 · 选择本地 APK」选择手机中的新知识 APK 安装" -ForegroundColor Green
if ($bindIp -ne '127.0.0.1' -and $bindIp -ne 'localhost' -and $bindIp -ne '::1') {
    Write-Host "  当前监听：${bindIp}:$Port（非回环地址；如模拟器/真机无法连接，请用默认 127.0.0.1 或 adb reverse）"
}
Write-Host "  应用明文策略仅允许 localhost / 127.0.0.1 / 10.0.2.2 / *.local；Wi-Fi 局域网 IP 的 http:// 会被系统拦截，故不推荐无线 HTTP 投送。"
Write-Host "  高级用法：-BindAddress auto（自动私有 LAN IP，找不到严格回退 127.0.0.1）；-BindAddress 0.0.0.0（显式全网卡，注意防火墙）"
Write-Host '  按 Ctrl+C 停止服务。' -ForegroundColor Yellow
Write-Host '============================================================' -ForegroundColor Cyan
Write-Host ''

$apkSentKey = 'application/vnd.android.package-archive'
try {
    while ($true) {
        $client = $listener.AcceptTcpClient()
        try {
            $client.ReceiveTimeout = 5000
            $client.SendTimeout = 30000
            $stream = $client.GetStream()
            $reader = New-Object System.IO.StreamReader($stream, [System.Text.Encoding]::ASCII, $false, 4096, $true)
            $requestLine = $reader.ReadLine()
            if ([string]::IsNullOrWhiteSpace($requestLine)) { continue }
            while ($true) {
                $line = $reader.ReadLine()
                if ($null -eq $line -or $line -eq '') { break }
            }
            $parts = $requestLine.Split(' ')
            $method = if ($parts.Length -ge 1) { $parts[0].ToUpperInvariant() } else { 'GET' }
            $rawTarget = if ($parts.Length -ge 2) { $parts[1] } else { '/' }
            $pathOnly = ($rawTarget -split '\?')[0]
            try { $path = [System.Uri]::UnescapeDataString($pathOnly) } catch { $path = $pathOnly }
            $headOnly = ($method -eq 'HEAD')
            $ts = Get-Date -Format 'HH:mm:ss'

            if ($method -ne 'GET' -and $method -ne 'HEAD') {
                $body = [System.Text.Encoding]::UTF8.GetBytes('Method Not Allowed')
                Send-HttpResponse -Stream $stream -StatusCode 405 -Reason 'Method Not Allowed' -ContentType 'text/plain; charset=utf-8' -Body $body -HeadOnly $headOnly
                Write-Host "[$ts] $method $path -> 405"
            } elseif ($path -eq '/' -or $path -eq '/index.html') {
                Send-HttpResponse -Stream $stream -StatusCode 200 -Reason 'OK' -ContentType 'text/html; charset=utf-8' -Body $indexBytes -HeadOnly $headOnly
                Write-Host "[$ts] $method $path -> 200 (index)"
            } elseif ($path -eq '/version.json') {
                Send-HttpResponse -Stream $stream -StatusCode 200 -Reason 'OK' -ContentType 'application/json; charset=utf-8' -Body $manifestBytes -HeadOnly $headOnly
                Write-Host "[$ts] $method $path -> 200 (version.json v$versionName/$versionCode)"
            } elseif ($path -eq '/app.apk' -or $path -eq '/新知识.apk' -or $path -eq '/xinzhishi.apk') {
                Send-HttpResponse -Stream $stream -StatusCode 200 -Reason 'OK' -ContentType $apkSentKey -Body $apkBytes -HeadOnly $headOnly
                Write-Host "[$ts] $method $path -> 200 (APK $apkSize bytes)"
            } else {
                $body = [System.Text.Encoding]::UTF8.GetBytes('Not Found')
                Send-HttpResponse -Stream $stream -StatusCode 404 -Reason 'Not Found' -ContentType 'text/plain; charset=utf-8' -Body $body -HeadOnly $headOnly
                Write-Host "[$ts] $method $path -> 404"
            }
        } catch {
            Write-Host "[WARN] 处理请求失败：$($_.Exception.Message)" -ForegroundColor Yellow
        } finally {
            try { $client.Close() } catch {}
        }
    }
} finally {
    try { $listener.Stop() } catch {}
    Write-Host '投送服务已停止。'
}
