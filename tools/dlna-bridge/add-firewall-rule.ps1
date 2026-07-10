# ============================================================================
#  Opens Windows Firewall for the VibeOn DLNA Bridge (Private networks only).
#
#  Adds two inbound rules:
#    - UDP 1900  : SSDP discovery (the app's "Scan" finds the server)
#    - TCP <port>: device description, SOAP Browse, and video streaming
#
#  Right-click -> "Run with PowerShell". It self-elevates to Administrator.
#  To change the HTTP port, pass -Port:  powershell -File add-firewall-rule.ps1 -Port 9000
#  To remove the rules later:            powershell -File add-firewall-rule.ps1 -Remove
# ============================================================================

param(
    [int]$Port = 8200,
    [switch]$Remove
)

# --- Self-elevate to Administrator (firewall changes require it) -------------
$isAdmin = ([Security.Principal.WindowsPrincipal] `
    [Security.Principal.WindowsIdentity]::GetCurrent()
).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)

if (-not $isAdmin) {
    Write-Host "Requesting administrator rights..."
    $argList = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', "`"$PSCommandPath`"", '-Port', $Port)
    if ($Remove) { $argList += '-Remove' }
    Start-Process powershell.exe -Verb RunAs -ArgumentList $argList
    return
}

$ssdpName = 'VibeOn DLNA Bridge - SSDP (UDP 1900)'
$httpName = "VibeOn DLNA Bridge - HTTP (TCP $Port)"

# --- Remove mode ------------------------------------------------------------
if ($Remove) {
    foreach ($n in @($ssdpName, $httpName)) {
        if (Get-NetFirewallRule -DisplayName $n -ErrorAction SilentlyContinue) {
            Remove-NetFirewallRule -DisplayName $n
            Write-Host "Removed: $n"
        }
    }
    Write-Host "`nDone. Press Enter to close."
    [void](Read-Host)
    return
}

# --- Add (idempotent: replace any existing rule of the same name) -----------
function Set-Rule($name, $protocol, $port) {
    if (Get-NetFirewallRule -DisplayName $name -ErrorAction SilentlyContinue) {
        Remove-NetFirewallRule -DisplayName $name
    }
    New-NetFirewallRule -DisplayName $name `
        -Direction Inbound -Action Allow -Protocol $protocol -LocalPort $port `
        -Profile Private -Enabled True | Out-Null
    Write-Host "Added: $name"
}

Set-Rule $ssdpName 'UDP' 1900
Set-Rule $httpName 'TCP' $Port

Write-Host "`nFirewall opened for the VibeOn DLNA Bridge on Private networks."
Write-Host "Make sure your Wi-Fi is set to a 'Private' network in Windows Settings."
Write-Host "`nDone. Press Enter to close."
[void](Read-Host)
