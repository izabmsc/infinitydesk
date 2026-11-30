@echo off
setlocal
cd /d "%~dp0"
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0criar-executavel.ps1"
if errorlevel 1 (
  echo Falha ao gerar o executavel. Consulte as mensagens acima.
  pause
  exit /b 1
)
pause
