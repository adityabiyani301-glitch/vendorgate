@echo off
rem Starts the whole app on this computer. Close this window to stop it.
setlocal
title VendorGate
if exist D:\dev-tools\java\jdk-25 set "JAVA_HOME=D:\dev-tools\java\jdk-25"
if exist D:\dev-tools\maven set "MAVEN_USER_HOME=D:\dev-tools\maven"
if exist D:\dev-tools\tmp set "MAVEN_OPTS=-Djava.io.tmpdir=D:\dev-tools\tmp"
if exist D:\dev-tools\local-db set "LOCAL_DB_DIR=D:\dev-tools\local-db"

if not exist "%~dp0frontend\node_modules" call npm.cmd --prefix "%~dp0frontend" install
echo Building the website...
call npm.cmd --prefix "%~dp0frontend" run build || goto :failed

echo.
echo Starting. When you see "Started LocalApplication", open http://localhost:8080
echo.
cd /d "%~dp0backend"
rem The app leaves this note when it has ended itself and has to start again.
set "START_AGAIN=%~dp0backend\target\start-again.txt"
:run
if exist "%START_AGAIN%" del "%START_AGAIN%"
call "%~dp0backend\mvnw.cmd" -q -ntp spring-boot:test-run
if exist "%START_AGAIN%" goto :run
goto :eof

:failed
echo The website could not be built. The message above says why.
pause
