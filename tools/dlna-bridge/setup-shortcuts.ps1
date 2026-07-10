# ============================================================================
#  Creates a Desktop shortcut and an auto-start (logon) entry for the bridge.
#
#    Desktop shortcut : "VibeOn DLNA Bridge"  -> launches start-bridge.bat
#    Auto-start        : same shortcut in the Startup folder, started minimized,
#                        so the bridge runs automatically each time you log in.
#
#  No admin rights needed (per-user shortcuts only).
#
#  Run:    Right-click -> "Run with PowerShell"
#  Undo:   powershell -File setup-shortcuts.ps1 -Remove
# ============================================================================

param([switch]$Remove)

$ErrorActionPreference = 'Stop'

$dir       = Split-Path -Parent $MyInvocation.MyCommand.Path
$launcher  = Join-Path $dir 'start-bridge.bat'
$linkName  = 'VibeOn DLNA Bridge.lnk'
$desktop   = Join-Path ([Environment]::GetFolderPath('Desktop')) $linkName
$startup   = Join-Path ([Environment]::GetFolderPath('Startup')) $linkName

# A clean media/network icon from a stock Windows resource.
$iconRef   = "$env:SystemRoot\System32\imageres.dll,165"

function Remove-Link($path, $label) {
    if (Test-Path $path) {
        Remove-Item $path -Force
        Write-Host "Removed $label : $path"
    } else {
        Write-Host "Not present  $label : $path"
    }
}

if ($Remove) {
    Remove-Link $desktop 'desktop shortcut'
    Remove-Link $startup 'auto-start entry'
    Write-Host "`nDone. Press Enter to close."
    [void](Read-Host)
    return
}

if (-not (Test-Path $launcher)) {
    Write-Host "[ERROR] Launcher not found: $launcher"
    Write-Host "Run this script from the tools\dlna-bridge folder."
    [void](Read-Host)
    return
}

$shell = New-Object -ComObject WScript.Shell

# --- Desktop shortcut (normal window) ---------------------------------------
$lnk = $shell.CreateShortcut($desktop)
$lnk.TargetPath       = $launcher
$lnk.WorkingDirectory = $dir
$lnk.IconLocation     = $iconRef
$lnk.Description       = 'Start the VibeOn DLNA media bridge'
$lnk.WindowStyle      = 1   # normal
$lnk.Save()
Write-Host "Created desktop shortcut : $desktop"

# --- Auto-start at logon (minimized window) ---------------------------------
$auto = $shell.CreateShortcut($startup)
$auto.TargetPath       = $launcher
$auto.WorkingDirectory = $dir
$auto.IconLocation     = $iconRef
$auto.Description       = 'Auto-start the VibeOn DLNA media bridge at logon'
$auto.WindowStyle      = 7   # minimized
$auto.Save()
Write-Host "Created auto-start entry : $startup"

Write-Host "`nThe bridge will now start automatically when you log in (minimized"
Write-Host "to the taskbar). Make sure MEDIA_DIR in start-bridge.bat points at your"
Write-Host "videos folder. To undo: powershell -File setup-shortcuts.ps1 -Remove"
Write-Host "`nDone. Press Enter to close."
[void](Read-Host)
