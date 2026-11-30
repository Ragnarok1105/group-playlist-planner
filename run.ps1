param([switch]$Test, [string]$Config)
$ErrorActionPreference = 'Stop'
if ($Config) { $Config = (Resolve-Path -LiteralPath $Config).Path }
Push-Location -LiteralPath $PSScriptRoot
try {
    New-Item -ItemType Directory -Force -Path out | Out-Null
    $sources = @(Get-ChildItem -LiteralPath src -Filter '*.java' | ForEach-Object FullName)
    if ($Test) {
        $sources += @(Get-ChildItem -LiteralPath tests -Filter '*.java' | ForEach-Object FullName)
    }
    & javac -encoding UTF-8 --release 21 -cp 'lib/gson-2.14.0.jar' -d out @sources
    if ($LASTEXITCODE -ne 0) { throw 'Compilation failed.' }
    if ($Test) {
        foreach ($check in @('PlannerTest', 'GenreLookupTest', 'CurationTest', 'TerminalFlowTest', 'SpotifyPlaylistTest')) {
            & java -ea -cp 'out;lib/gson-2.14.0.jar' $check
            if ($LASTEXITCODE -ne 0) { throw "Checks failed: $check" }
        }
    } else {
        $appArgs = @()
        if ($Config) { $appArgs += $Config }
        & java -cp 'out;lib/gson-2.14.0.jar' Main @appArgs
        if ($LASTEXITCODE -ne 0) { throw 'The app exited with an error.' }
    }
} finally {
    Pop-Location
}
