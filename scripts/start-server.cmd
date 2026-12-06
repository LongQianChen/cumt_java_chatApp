@echo off
setlocal EnableExtensions
call "%~dp0build.cmd" --java
if errorlevel 1 exit /b 1
set "CHAT_JAR=%~dp0..\dist\qingchat.jar"
if not exist "%CHAT_JAR%" (
    call "%~dp0build.cmd"
    if errorlevel 1 exit /b 1
)
if "%~1"=="--ui" (
    "%CHAT_JAVA%" -Dfile.encoding=UTF-8 -jar "%CHAT_JAR%" server-ui
    exit /b
)
"%CHAT_JAVA%" -Dfile.encoding=UTF-8 -jar "%CHAT_JAR%" server %*
exit /b %errorlevel%
