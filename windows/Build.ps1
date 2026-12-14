param([switch]$Verify)
$ErrorActionPreference = 'Stop'
$framework = Join-Path $env:WINDIR 'Microsoft.NET/Framework64/v4.0.30319'
$compiler = Join-Path $framework 'csc.exe'
if (!(Test-Path -LiteralPath $compiler)) {
    throw 'This build requires Windows x64 and .NET Framework 4.8.'
}
$repo = Split-Path -Parent $PSScriptRoot
$out = Join-Path $repo 'build/windows'
New-Item -ItemType Directory -Path $out -Force | Out-Null
$app = Join-Path $out 'OpenNote.exe'
$references = @(
    (Join-Path $framework 'System.Runtime.Serialization.dll')
    (Join-Path $framework 'System.IO.Compression.dll')
    (Join-Path $framework 'System.Net.Http.dll')
    (Join-Path $framework 'System.Security.dll')
    (Join-Path $framework 'System.Web.dll')
    (Join-Path $framework 'System.Web.Extensions.dll')
    (Join-Path $framework 'System.Xaml.dll')
    (Join-Path $framework 'WPF/WindowsBase.dll')
    (Join-Path $framework 'WPF/PresentationCore.dll')
    (Join-Path $framework 'WPF/PresentationFramework.dll')
)
$sources = Get-ChildItem -LiteralPath $PSScriptRoot -Filter '*.cs' -File | ForEach-Object FullName
$referenceArgs = $references | ForEach-Object { "/reference:$_" }
& $compiler /nologo /target:winexe /platform:x64 /optimize+ /codepage:65001 "/out:$app" @referenceArgs @sources
if ($LASTEXITCODE -ne 0) { throw "Windows build failed ($LASTEXITCODE)." }
if ($Verify) {
    $testFolder = Join-Path $out ('test-' + [Guid]::NewGuid().ToString('N'))
    $process = Start-Process -FilePath $app -ArgumentList @('--verify', ('"' + $testFolder + '"')) -WindowStyle Hidden -PassThru -Wait
    Get-Content -LiteralPath (Join-Path $testFolder 'result.txt')
    if ($process.ExitCode -ne 0) { throw 'Windows verification failed.' }
    Write-Output "Preview: $testFolder\window.png"
}
Write-Output $app
