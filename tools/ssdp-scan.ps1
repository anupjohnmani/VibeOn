# ssdp-scan.ps1 — find UPnP/DLNA devices on your LAN (Windows PowerShell 5.1+ or PowerShell 7+)
#
# Usage:
#   powershell -ExecutionPolicy Bypass -File .\ssdp-scan.ps1
#   powershell -ExecutionPolicy Bypass -File .\ssdp-scan.ps1 -All     # list EVERY UPnP device, not just renderers
#
# What matters in the output: a device whose TYPE contains "MediaRenderer" and whose
# SERVICES include "AVTransport". That combination means the TV can be pushed to and
# remote-controlled over the network. A device that is only a "MediaServer" cannot.

param([switch]$All)

$ErrorActionPreference = 'Continue'

$st = if ($All) { 'ssdp:all' } else { 'urn:schemas-upnp-org:device:MediaRenderer:1' }

# SSDP requires CRLF line endings and a trailing blank line. Build it explicitly.
$msg = "M-SEARCH * HTTP/1.1`r`n" +
       "HOST: 239.255.255.250:1900`r`n" +
       "MAN: `"ssdp:discover`"`r`n" +
       "MX: 3`r`n" +
       "ST: $st`r`n`r`n"

Write-Host "Searching for: $st" -ForegroundColor Cyan
Write-Host "(make sure this PC is on the SAME Wi-Fi/subnet as the TV, and the TV is ON)`n"

$client = [System.Net.Sockets.UdpClient]::new()
$client.Client.SetSocketOption(
    [System.Net.Sockets.SocketOptionLevel]::Socket,
    [System.Net.Sockets.SocketOptionName]::ReuseAddress, $true)
$client.Client.Bind([System.Net.IPEndPoint]::new([System.Net.IPAddress]::Any, 0))
$client.Client.ReceiveTimeout = 1500

$multicast = [System.Net.IPEndPoint]::new([System.Net.IPAddress]::Parse('239.255.255.250'), 1900)
$bytes = [System.Text.Encoding]::ASCII.GetBytes($msg)

# Send three times — UDP multicast is lossy and some TVs ignore the first probe.
1..3 | ForEach-Object {
    [void]$client.Send($bytes, $bytes.Length, $multicast)
    Start-Sleep -Milliseconds 250
}

$seen = @{}
$deadline = (Get-Date).AddSeconds(8)

while ((Get-Date) -lt $deadline) {
    try {
        $remote = [System.Net.IPEndPoint]::new([System.Net.IPAddress]::Any, 0)
        $data = $client.Receive([ref]$remote)
        $text = [System.Text.Encoding]::ASCII.GetString($data)

        $loc = [regex]::Match($text, '(?im)^LOCATION:\s*(.+?)\s*$').Groups[1].Value
        $srv = [regex]::Match($text, '(?im)^SERVER:\s*(.+?)\s*$').Groups[1].Value
        $sth = [regex]::Match($text, '(?im)^ST:\s*(.+?)\s*$').Groups[1].Value

        if (-not $loc -or $seen.ContainsKey($loc)) { continue }
        $seen[$loc] = $true

        Write-Host "--- $($remote.Address) ---" -ForegroundColor Yellow
        Write-Host "  ST:       $sth"
        Write-Host "  SERVER:   $srv"
        Write-Host "  LOCATION: $loc"

        # Fetch the device description XML for the friendly name and the service list.
        try {
            $resp = Invoke-WebRequest -Uri $loc -TimeoutSec 5 -UseBasicParsing
            $xml  = [xml]$resp.Content
            $dev  = $xml.root.device
            Write-Host "  NAME:     $($dev.friendlyName)" -ForegroundColor Green
            Write-Host "  MODEL:    $($dev.manufacturer) $($dev.modelName) $($dev.modelNumber)"
            Write-Host "  TYPE:     $($dev.deviceType)"
            $svc = @($dev.serviceList.service | ForEach-Object { ($_.serviceType -split ':')[3] })
            Write-Host "  SERVICES: $($svc -join ', ')"
            if ($svc -contains 'AVTransport') {
                Write-Host "  >>> PUSHABLE: this device accepts play/pause/seek over the network." -ForegroundColor Green
            }
        } catch {
            Write-Host "  (couldn't fetch device description: $($_.Exception.Message))" -ForegroundColor DarkGray
        }
        Write-Host ""
    } catch [System.Net.Sockets.SocketException] {
        # Receive timeout — keep waiting until the deadline.
    } catch {
        Write-Host "  (parse error: $($_.Exception.Message))" -ForegroundColor DarkGray
    }
}

$client.Close()

if ($seen.Count -eq 0) {
    Write-Host "Nothing responded." -ForegroundColor Red
    if (-not $All) {
        Write-Host "Your TV is not advertising a DLNA MediaRenderer."
        Write-Host "Re-run with -All to see whether it advertises anything at all:"
        Write-Host "  powershell -ExecutionPolicy Bypass -File .\ssdp-scan.ps1 -All`n"
    } else {
        Write-Host "No UPnP devices found at all. Check that:"
        Write-Host "  - the TV is powered on (not standby) and on the same subnet"
        Write-Host "  - this PC is on Wi-Fi/LAN, not a VPN or a guest network"
        Write-Host "  - Windows Firewall isn't blocking the UDP reply (allow PowerShell if prompted)"
        Write-Host "  - your router has IGMP snooping / AP isolation off`n"
    }
} else {
    Write-Host "Found $($seen.Count) device(s)." -ForegroundColor Cyan
}
