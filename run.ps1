param([switch]$Test)
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
New-Item -ItemType Directory -Force -Path out | Out-Null
$sources = @(Get-ChildItem -LiteralPath src -Filter '*.java' | ForEach-Object FullName)
if ($Test) { $sources += (Join-Path $PSScriptRoot 'tests/PlannerTest.java') }
& javac --release 21 -cp 'lib/gson-2.14.0.jar' -d out @sources
if ($LASTEXITCODE -ne 0) { throw 'Compilation failed.' }
if ($Test) { & java -ea -cp 'out;lib/gson-2.14.0.jar' PlannerTest }
else { & java -cp 'out;lib/gson-2.14.0.jar' Main }
if ($LASTEXITCODE -ne 0) { throw 'Java exited with an error.' }
