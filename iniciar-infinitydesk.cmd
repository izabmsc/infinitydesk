@echo off
setlocal
cd /d "%~dp0"
set "INFINITY_JAVA="
for /d %%D in ("%~dp0.tools\java\*") do if exist "%%~fD\bin\java.exe" set "INFINITY_JAVA=%%~fD\bin\java.exe"
if not defined INFINITY_JAVA goto prepare
if not exist "%~dp0target\classes\br\com\infinitydesk\InfinityDeskApp.class" goto prepare
if not exist "%~dp0.runtime\javafx\javafx-controls-21.0.5-win.jar" goto prepare
"%INFINITY_JAVA%" "-Dinfinitydesk.data=%~dp0.runtime" --module-path "%~dp0.runtime\javafx" --add-modules javafx.controls -cp "%~dp0target\classes" br.com.infinitydesk.Launcher
if errorlevel 1 (
  echo O aplicativo encerrou com um erro. Consulte a mensagem acima.
  pause
)
exit /b
:prepare
echo O ambiente ainda precisa ser preparado. Execute preparar-ambiente.cmd nesta pasta.
pause
exit /b 1
