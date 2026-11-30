@echo off
setlocal
cd /d "%~dp0"
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0preparar-ambiente.ps1"
if errorlevel 1 (
  echo.
  echo Nao foi possivel concluir a preparacao. Verifique a conexao e as mensagens acima.
  pause
  exit /b 1
)
echo.
pause
