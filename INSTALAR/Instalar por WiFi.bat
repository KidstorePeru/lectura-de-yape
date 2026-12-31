@echo off
title Instalar por WiFi
set "ADB=C:\Android\sdk\platform-tools\adb.exe"
if not exist "%ADB%" (echo No encuentro ADB en C:\Android\sdk\platform-tools & pause & exit /b 1)
echo.
echo   INSTALAR PAGOS LECTOR POR WIFI, SIN CABLE (Android 11 o superior)
echo.
echo   El celular y esta PC deben estar en el mismo WiFi.
echo   1. En el celular: Ajustes, Opciones de desarrollador, Depuracion inalambrica. Activala.
echo   2. Entra ahi y toca "Vincular dispositivo con codigo de vinculacion".
echo.
set /p "VINC=  IP y puerto que sale JUNTO AL CODIGO (ej. 192.168.1.20:37123): "
set /p "COD=  Codigo de 6 numeros: "
"%ADB%" pair "%VINC%" "%COD%"
echo.
echo   Cierra esa ventana en el celular y mira la pantalla de Depuracion inalambrica.
set /p "CON=  IP y puerto que sale AHI (el puerto es distinto): "
"%ADB%" connect "%CON%"
"%ADB%" -s "%CON%" install -r "%~dp0PagosLector.apk"
if errorlevel 1 (echo. & echo   NO SE INSTALO. Lee el mensaje de arriba. & pause & exit /b 1)
"%ADB%" -s "%CON%" shell monkey -p pe.pagos.lector -c android.intent.category.LAUNCHER 1 >nul 2>&1
"%ADB%" disconnect "%CON%" >nul 2>&1
echo.
echo   LISTO. Ya puedes apagar "Depuracion inalambrica".
pause
