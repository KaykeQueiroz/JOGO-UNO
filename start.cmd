@echo off
setlocal EnableDelayedExpansion
cd /d "%~dp0"
if not exist backend\build\classes mkdir backend\build\classes
(for /r backend\src\main\java %%f in (*.java) do (
  set "source=%%f"
  echo "!source:\=/!"
)) > backend\build\sources.txt
javac --release 21 -encoding UTF-8 -d backend\build\classes @backend\build\sources.txt
if errorlevel 1 (
  echo Instale um JDK 21 ou superior e confira o PATH.
  pause
  exit /b 1
)
java %* -cp backend\build\classes uno.Aplicacao
