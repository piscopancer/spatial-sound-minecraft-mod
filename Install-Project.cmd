@echo off
setlocal
cd /d "%~dp0"
set "dest=C:\dev\minecraft\Spatial Sound"
if exist "%dest%" (
  echo Destination exists. No files replaced.
  pause
  exit /b 1
)
robocopy "." "%dest%" /E /XD build .gradle .git run run-local run-preview .local-notes .lwjgl logs /XF *.log Install-Project.cmd /R:1 /W:1
if errorlevel 8 (
  echo Copy failed.
  pause
  exit /b 1
)
echo Open "%dest%" as Spatial Sound Minecraft Mod in Codex.
pause
