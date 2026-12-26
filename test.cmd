@echo off
rem Runs every backend test, including all 225 made-up submissions.
setlocal
if exist D:\dev-tools\java\jdk-25 set "JAVA_HOME=D:\dev-tools\java\jdk-25"
if exist D:\dev-tools\maven set "MAVEN_USER_HOME=D:\dev-tools\maven"
if exist D:\dev-tools\tmp set "MAVEN_OPTS=-Djava.io.tmpdir=D:\dev-tools\tmp"
cd /d "%~dp0backend"
call "%~dp0backend\mvnw.cmd" -B -ntp test %*
