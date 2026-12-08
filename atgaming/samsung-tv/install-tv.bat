@echo off
rem AT-gaming Samsung TV - packs this folder and installs it on the TV (Tizen Studio must be installed).
rem Before: TV in developer mode, certificate profile created in Tizen Studio (see the guide).
chcp 65001 >nul
setlocal
set TIZEN=C:\tizen-studio\tools
if not exist "%TIZEN%\sdb.exe" (
  echo Tizen Studio not found in C:\tizen-studio. Edit the TIZEN line in this file.
  pause & exit /b 1
)
set /p TVIP=TV IP address (e.g. 10.0.0.12): 
set /p PROFILE=Certificate profile name in Tizen Studio (e.g. ATgaming): 

"%TIZEN%\sdb.exe" connect %TVIP%
if errorlevel 1 ( echo Could not connect to the TV. & pause & exit /b 1 )

set OUT=%~dp0..\at-gaming-tv-build
if exist "%OUT%" rmdir /s /q "%OUT%"
mkdir "%OUT%"
xcopy /e /q /y "%~dp0*" "%OUT%\" >nul
del "%OUT%\install-tv.bat" >nul 2>&1

call "%TIZEN%\ide\bin\tizen.bat" package -t wgt -s %PROFILE% -- "%OUT%"
if errorlevel 1 ( echo Packaging failed - check the profile name. & pause & exit /b 1 )

for /f "delims=" %%S in ('"%TIZEN%\sdb.exe" devices ^| findstr /i "%TVIP%"') do for /f "tokens=3" %%N in ("%%S") do set SERIAL=%%N
call "%TIZEN%\ide\bin\tizen.bat" install -n "AT-gaming Samsung TV.wgt" -t %SERIAL% -- "%OUT%"
if errorlevel 1 ( echo Install failed. & pause & exit /b 1 )

echo.
echo Installed. Find "AT-gaming Samsung TV" in the TV apps.
pause
