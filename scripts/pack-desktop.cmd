@echo off
rem Desktop packaging entry (cmd / double-click).
rem All logic lives in pack-desktop.ps1 (path probing is only reliable in PowerShell);
rem this file just forwards arguments. Keep comments ASCII: cmd decodes .cmd in the
rem system codepage, so UTF-8 Chinese comments here get garbled and break parsing.
rem
rem   pack-desktop.cmd                      full build + jpackage
rem   pack-desktop.cmd -SkipBuild           jpackage only (resources / CSS / JS changes)
rem   pack-desktop.cmd -SkipBuild -Clean    also remove leftover CodeTui.old.* dirs
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0pack-desktop.ps1" %*
exit /b %ERRORLEVEL%
