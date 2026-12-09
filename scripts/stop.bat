@echo off
setlocal
set ADB=
where adb >nul 2>nul && set "ADB=adb"
if not defined ADB if exist "%USERPROFILE%\platform-tools\adb.exe" set "ADB=%USERPROFILE%\platform-tools\adb.exe"
if not defined ADB for /d %%D in ("%LOCALAPPDATA%\Microsoft\WinGet\Packages\Google.PlatformTools*") do if exist "%%D\platform-tools\adb.exe" set "ADB=%%D\platform-tools\adb.exe"
"%ADB%" shell sh /data/local/tmp/touchfix/stop.sh
pause
