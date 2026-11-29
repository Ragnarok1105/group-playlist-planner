$ErrorActionPreference = 'Stop'
Push-Location -LiteralPath $PSScriptRoot
try {
    New-Item -ItemType Directory -Force -Path out | Out-Null
    $sources = @(Get-ChildItem -LiteralPath src -Filter '*.java' | ForEach-Object FullName)
    & javac -encoding UTF-8 --release 21 -cp 'lib/gson-2.14.0.jar' -d out @sources
    if ($LASTEXITCODE -ne 0) { throw 'Compilation failed.' }
    & java -cp 'out;lib/gson-2.14.0.jar' Main
    if ($LASTEXITCODE -ne 0) { throw 'The app exited with an error.' }
} finally {
    Pop-Location
}
