@echo off
setlocal EnableExtensions DisableDelayedExpansion
call "%~dp0scripts\start-client.cmd" --account
set "LAUNCH_EXIT=%errorlevel%"
if not "%LAUNCH_EXIT%"=="0" pause
exit /b %LAUNCH_EXIT%
