@echo off
setlocal EnableExtensions EnableDelayedExpansion
call "%~dp0build.cmd" --java
if errorlevel 1 exit /b 1
set "CHAT_JAR=%~dp0..\dist\qingchat.jar"
if not exist "!CHAT_JAR!" (
    call "%~dp0build.cmd"
    if errorlevel 1 exit /b 1
)
if "%~1"=="--account" goto account
if "%~1"=="--demo-a" goto demoA
if "%~1"=="--demo-b" goto demoB
if "%~1"=="--demo-c" goto demoC
if "%~1"=="--auto" goto account
if "%~1"=="" (
    "%CHAT_JAVA%" -Dfile.encoding=UTF-8 -jar "!CHAT_JAR!" client --profile default
    exit /b !errorlevel!
)
set "PROFILE=%~1"
set "CLIENT_ARGS="
shift /1
:collectArguments
if "%~1"=="" goto runClient
set "CLIENT_ARGS=!CLIENT_ARGS! "%~1""
shift /1
goto collectArguments
:runClient
"%CHAT_JAVA%" -Dfile.encoding=UTF-8 -jar "!CHAT_JAR!" client --profile "!PROFILE!" !CLIENT_ARGS!
exit /b %errorlevel%

:account
set "ACCOUNT_MODE=client-account"
goto runAccount
:demoA
set "ACCOUNT_MODE=client-demo-a"
goto runAccount
:demoB
set "ACCOUNT_MODE=client-demo-b"
goto runAccount
:demoC
set "ACCOUNT_MODE=client-demo-c"
:runAccount
"%CHAT_JAVA%" -Dfile.encoding=UTF-8 -jar "!CHAT_JAR!" %ACCOUNT_MODE%
exit /b %errorlevel%
