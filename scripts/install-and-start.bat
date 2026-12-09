@echo off
setlocal
cd /d "%~dp0"
call :findadb
if not defined ADB (
  echo Could not find adb. Install Android platform-tools or put adb on your PATH.
  pause & exit /b 1
)
echo Using adb: %ADB%
"%ADB%" wait-for-device
"%ADB%" shell mkdir -p /data/local/tmp/touchfix
"%ADB%" push touchfix.jar /data/local/tmp/touchfix/touchfix.jar
"%ADB%" push start.sh /data/local/tmp/touchfix/start.sh
"%ADB%" push stop.sh /data/local/tmp/touchfix/stop.sh
"%ADB%" shell chmod 755 /data/local/tmp/touchfix/start.sh /data/local/tmp/touchfix/stop.sh
echo.
"%ADB%" shell sh /data/local/tmp/touchfix/start.sh
echo.
echo You can unplug the Rotate now. TouchFix keeps running until you stop it or reboot.
pause
exit /b 0

:findadb
where adb >nul 2>nul && (set "ADB=adb" & exit /b 0)
if exist "%USERPROFILE%\platform-tools\adb.exe" (set "ADB=%USERPROFILE%\platform-tools\adb.exe" & exit /b 0)
if exist "%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe" (set "ADB=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe" & exit /b 0)
for /d %%D in ("%LOCALAPPDATA%\Microsoft\WinGet\Packages\Google.PlatformTools*") do (
  if exist "%%D\platform-tools\adb.exe" set "ADB=%%D\platform-tools\adb.exe"
)
exit /b 0
