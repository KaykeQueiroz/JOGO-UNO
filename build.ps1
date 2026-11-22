$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
New-Item -ItemType Directory -Force -Path 'backend/build/classes' | Out-Null
$sourceFiles = Get-ChildItem 'backend/src/main/java' -Filter '*.java' -Recurse
& javac --release 21 -encoding UTF-8 -d backend/build/classes $sourceFiles.FullName
if ($LASTEXITCODE -ne 0) { throw 'Falha ao compilar o projeto.' }
Write-Host 'Compilação concluída.'
