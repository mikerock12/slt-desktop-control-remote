param(
    [string]$Configuration = "Release"
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$project = Join-Path $root "windows\SltDesktopControlRemote.Host\SltDesktopControlRemote.Host.csproj"
$publishDir = Join-Path $root "dist\win-x64"

dotnet publish $project -c $Configuration -r win-x64 --self-contained true -o $publishDir
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$iscc = Get-Command ISCC.exe -ErrorAction SilentlyContinue
if (-not $iscc) {
    $candidate = "${env:ProgramFiles(x86)}\Inno Setup 6\ISCC.exe"
    if (Test-Path $candidate) {
        $iscc = $candidate
    } else {
        $userCandidate = "$env:LOCALAPPDATA\Programs\Inno Setup 6\ISCC.exe"
        if (Test-Path $userCandidate) {
            $iscc = $userCandidate
        } else {
            throw "Inno Setup 6 não encontrado. Instale JRSoftware.InnoSetup e execute novamente."
        }
    }
}

& $iscc (Join-Path $root "windows\SltDesktopControlRemote.Installer.iss")
exit $LASTEXITCODE
