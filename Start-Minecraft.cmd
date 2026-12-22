@echo off
cd /d "%~dp0"
echo 1  Far Sound + Spatial Sound
echo 2  Spatial Sound
echo 3  Far Sound
echo 4  Far Sound + Sound Physics Remastered
choice /c 1234 /n /m "Mode [1-4]? "
set mode=Both
if errorlevel 2 set mode=Spatial
if errorlevel 3 set mode=Far
if errorlevel 4 set mode=SPR
pwsh -NoProfile -ExecutionPolicy Bypass -File studio.ps1 -Mode %mode%
if errorlevel 1 pause
