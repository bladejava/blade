# Install Blade @BLADE_VERSION@ (Windows).
# Brings Blade and its bundled Java 27 runtime into %USERPROFILE%\.blade and installs `blade.cmd` into %USERPROFILE%\.blade\bin.
# Usage: irm https://bladejava.dev/install.ps1 | iex
$ErrorActionPreference = 'Stop'

$binDir = Join-Path $env:USERPROFILE '.blade\bin'
New-Item -ItemType Directory -Force -Path $binDir | Out-Null
$target = Join-Path $binDir 'blade.cmd'

$script = @'
@BLADE_CMD_SCRIPT@
'@

[System.IO.File]::WriteAllText($target, ($script -replace "`r?`n", "`r`n"), [System.Text.Encoding]::ASCII)

$userPath = [Environment]::GetEnvironmentVariable('Path', 'User')
if (-not $userPath) { $userPath = '' }
$entries = $userPath -split ';' | Where-Object { $_ -ne '' }
if ($entries -notcontains $binDir) {
    $newPath = ($entries + $binDir) -join ';'
    [Environment]::SetEnvironmentVariable('Path', $newPath, 'User')
}
if (($env:Path -split ';') -notcontains $binDir) {
    $env:Path = "$binDir;$env:Path"
}

& $target --version
if ($LASTEXITCODE -ne 0) {
    throw "blade --version failed with exit code $LASTEXITCODE"
}
Write-Host "Installed blade @BLADE_VERSION@ to $target. Next: blade new studio; cd studio; .\blade.cmd run"
