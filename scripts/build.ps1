[CmdletBinding()]
param(
    [ValidateSet('big', 'small')][string]$Panel = 'big',
    [Parameter(Mandatory = $true)][string]$SdkPath,
    [Parameter(Mandatory = $true)][string]$ArmGccDir,
    [string]$CMake = 'cmake',
    [string]$Ninja = 'ninja'
)

$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
$name = if ($Panel -eq 'big') { 'Solum_big_v0_1' } else { 'solum_tag_fw_v0' }
$project = Join-Path $repo $name
$sdk = (Resolve-Path -LiteralPath $SdkPath).Path
$compilerRoot = (Resolve-Path -LiteralPath $ArmGccDir).Path
$compiler = Join-Path $compilerRoot 'bin\arm-none-eabi-gcc.exe'
if (-not (Test-Path -LiteralPath $compiler)) { throw "Missing ARM GCC: $compiler" }
if (-not (Test-Path (Join-Path $sdk 'bluetooth_le_host'))) {
    throw 'SdkPath must contain the exported SDK package directories, including bluetooth_le_host.'
}
$cmakeExe = (Get-Command $CMake -ErrorAction Stop).Source
$ninjaExe = (Get-Command $Ninja -ErrorAction Stop).Source
$env:ARM_GCC_DIR = $compilerRoot.Replace('\', '/')
$env:NINJA_EXE_PATH = $ninjaExe.Replace('\', '/')
$source = Join-Path $project 'cmake_gcc'
$build = Join-Path $source 'build'
& $cmakeExe -S $source -B $build -G 'Ninja Multi-Config' `
    '-DCMAKE_CONFIGURATION_TYPES=base' `
    "-DCMAKE_TOOLCHAIN_FILE=$source/toolchain.cmake" `
    "-DSOLUM_SDK_ROOT=$($sdk.Replace('\', '/'))"
if ($LASTEXITCODE -ne 0) { throw 'CMake configure failed' }
& $cmakeExe --build $build --config base --target $name
if ($LASTEXITCODE -ne 0) { throw 'Firmware build failed' }
Get-Item (Join-Path $build "base\$name.bin") | Select-Object FullName, Length
