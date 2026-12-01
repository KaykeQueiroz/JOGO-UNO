$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
& ./build.ps1
$testFiles = Get-ChildItem 'backend/src/test/java' -Filter '*.java' -Recurse
& javac --release 21 -encoding UTF-8 -cp backend/build/classes -d backend/build/classes $testFiles.FullName
if ($LASTEXITCODE -ne 0) { throw 'Falha ao compilar os testes.' }
& java -cp backend/build/classes uno.TesteJogo
if ($LASTEXITCODE -ne 0) { throw 'Falha nos testes.' }
& java -cp backend/build/classes uno.TesteRede
if ($LASTEXITCODE -ne 0) { throw 'Falha nos testes de rede.' }
& node --test frontend/tests/interface.test.cjs
if ($LASTEXITCODE -ne 0) { throw 'Falha nos testes da interface.' }
