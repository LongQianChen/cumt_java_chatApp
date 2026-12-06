@echo off
setlocal EnableExtensions DisableDelayedExpansion
call "%~dp0..\scripts\run.cmd" client-demo-a
set "LAUNCH_EXIT=%errorlevel%"
if not "%LAUNCH_EXIT%"=="0" pause
exit /b %LAUNCH_EXIT%
