@echo off
chcp 65001 >nul
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0CourseWatchManager.ps1" -Action menu
if errorlevel 1 (
  echo.
  echo 操作失败，请查看上面的错误信息。
  pause
)
