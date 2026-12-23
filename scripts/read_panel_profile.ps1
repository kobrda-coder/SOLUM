[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$ProbeUid,
    [string]$Python = 'python',
    [string]$Target = 'efr32bg22c224f512gm32',
    [int]$FrequencyHz = 15000
)

$ErrorActionPreference = 'Stop'

function Read-Word {
    param([uint32]$Address)
    $previousPreference = $ErrorActionPreference
    try {
        $ErrorActionPreference = 'Continue'
        $output = @(& $Python -m pyocd commander -t $Target --uid $ProbeUid -f $FrequencyHz -O auto_unlock=false -O scan_all_aps=false -O adi.v5.max_invalid_ap_count=0 -c ("read32 0x{0:x8} 4" -f $Address) -c 'reset' -c 'exit' 2>&1 | ForEach-Object { $_.ToString() })
        $code = $LASTEXITCODE
    }
    finally {
        $ErrorActionPreference = $previousPreference
    }
    if ($code -ne 0) { throw "pyOCD failed: $($output -join [Environment]::NewLine)" }
    $line = $output | Select-String '^[0-9a-fA-F]{8}:\s+[0-9a-fA-F]{8}' | Select-Object -First 1
    if (-not $line) {
        throw "Nepodarilo se precist 0x$('{0:x8}' -f $Address)."
    }
    $hex = ($line.Matches.Value -split '\s+')[1]
    return [uint32]::Parse($hex, [System.Globalization.NumberStyles]::HexNumber)
}

function Get-ByteLE {
    param([uint32]$Word, [int]$Index)
    return (($Word -shr ($Index * 8)) -band 0xFF)
}

$w08 = Read-Word 0x0FE00008
$w0C = Read-Word 0x0FE0000C
$w10 = Read-Word 0x0FE00010
$w14 = Read-Word 0x0FE00014

$ctrlType = Get-ByteLE $w08 1
$colorType = Get-ByteLE $w08 2
$xRes = (Get-ByteLE $w08 3) + ((Get-ByteLE $w0C 0) -shl 8)
$yRes = (Get-ByteLE $w0C 1) + ((Get-ByteLE $w0C 2) -shl 8)
$capa0 = Get-ByteLE $w10 2
$capa1 = Get-ByteLE $w10 3
$tagType = Get-ByteLE $w14 2

$ctrlName = switch ($ctrlType) {
    0x0D { 'CTRL_EPDVAR29' }
    0x0E { 'CTRL_EPDVAR43' }
    0x0F { 'CTRL_SSD/DUALSSD' }
    0x10 { 'CTRL_UC8179' }
    0x11 { 'CTRL_UC8159' }
    0x12 { 'CTRL_SSD/DUALSSD' }
    0x15 { 'CTRL_SSD/DUALSSD' }
    0x17 { 'CTRL_UCBWRY' }
    0x19 { 'CTRL_SSD/DUALSSD' }
    0x1A { 'CTRL_EPDVAR43' }
    0x1C { 'CTRL_JD (BWRY 1.6)' }
    0x1E { 'CTRL_JD (BWRY 2.2)' }
    0x20 { 'CTRL_JD (BWRY 2.9)' }
    0x25 { 'CTRL_JD (BWRY 11.6)' }
    0x2A { 'CTRL_INTERLEAVED (BWRY 4.3)' }
    0x2B { 'CTRL_JD (BWRY 4.2)' }
    0x2C { 'CTRL_JD (BWRY 7.5)' }
    default { 'nezname' }
}

$colorName = switch ($colorType) {
    0x00 { 'BW' }
    0x01 { 'BWR' }
    0x02 { 'BWY' }
    0x03 { 'BWRY' }
    default { 'nezname' }
}

$buttonsText = 'ne'
if ((($capa0 -band 0x80) -ne 0) -or (($capa1 -band 0x01) -ne 0)) {
    $buttonsText = 'ano'
}
$ledText = 'ne'
if (($capa1 -band 0x10) -ne 0) {
    $ledText = 'ano'
}

Write-Host ''
Write-Host '=== SOLUM USERDATA profil ===' -ForegroundColor Cyan
Write-Host ("ctrlType   : 0x{0:X2}  ({1})" -f $ctrlType, $ctrlName)
Write-Host ("colorType  : 0x{0:X2}  ({1})" -f $colorType, $colorName)
Write-Host ("xRes raw   : {0}" -f $xRes)
Write-Host ("yRes raw   : {0}" -f $yRes)
Write-Host ("tagType    : 0x{0:X2}" -f $tagType)
Write-Host ("cap0/cap1  : 0x{0:X2} / 0x{1:X2}" -f $capa0, $capa1)
Write-Host ("buttons    : {0}" -f $buttonsText)
Write-Host ("LED        : {0}" -f $ledText)
Write-Host ''
Write-Host 'Poznamka: OEPL pro ctrlType 0x20 pouziva JD driver a pro colorType 0x03 pocita se 4 barvami (BWRY).'
