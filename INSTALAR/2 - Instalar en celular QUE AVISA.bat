@echo off
title Instalar Pagos Monitor
set "ADB=C:\Android\sdk\platform-tools\adb.exe"
if not exist "%ADB%" (echo No encuentro ADB en C:\Android\sdk\platform-tools & pause & exit /b 1)
echo.
echo   INSTALAR "Pagos Monitor" EN EL CELULAR QUE RECIBE LOS AVISOS
echo.
echo   1. Conecta por USB SOLO ese celular.
echo   2. Activa "Depuracion USB" en Opciones de desarrollador.
echo   3. En el celular acepta "Permitir depuracion USB".
echo.
pause
"%ADB%" start-server >nul 2>&1
echo Esperando el celular...
"%ADB%" -d wait-for-usb-device
"%ADB%" -d install -r "%~dp0PagosMonitor.apk"
if errorlevel 1 (
  echo.
  echo   NO SE INSTALO. Lee el mensaje de arriba.
  echo   En Xiaomi, Redmi o POCO activa tambien "Instalar via USB" en Opciones de desarrollador.
  pause & exit /b 1
)
"%ADB%" -d shell monkey -p pe.pagos.monitor -c android.intent.category.LAUNCHER 1 >nul 2>&1
echo.
echo   LISTO. La app ya esta abierta en el celular.
pause
