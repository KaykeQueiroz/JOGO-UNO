@echo off
setlocal EnableDelayedExpansion
cd /d "%~dp0"
if not exist backend\build\classes mkdir backend\build\classes
(for /r backend\src %%f in (*.java) do (
  set "source=%%f"
  echo "!source:\=/!"
)) > backend\build\tests.txt
javac --release 21 -encoding UTF-8 -d backend\build\classes @backend\build\tests.txt
if errorlevel 1 exit /b 1
java -cp backend\build\classes uno.TesteJogo
if errorlevel 1 exit /b 1
java -cp backend\build\classes uno.TesteRede
if errorlevel 1 exit /b 1
node --test frontend/tests/interface.test.cjs
if errorlevel 1 exit /b 1
