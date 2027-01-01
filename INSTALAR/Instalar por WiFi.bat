@echo off
title Instalar por WiFi
set "ADB=C:\Android\sdk\platform-tools\adb.exe"
if not exist "%ADB%" (echo No encuentro ADB en C:\Android\sdk\platform-tools & pause & exit /b 1)
echo.
echo   INSTALAR POR WIFI, SIN CABLE (Android 11 o superior)
echo.
echo   1 = Pagos Lector, para el celular que tiene Yape
echo   2 = Pagos Monitor, para el celular que recibe los avisos
echo.
choice /C 12 /N /M "  Presiona 1 o 2: "
if errorlevel 2 (set "APP=PagosMonitor" & set "PAQ=pe.pagos.monitor") else (set "APP=PagosLector" & set "PAQ=pe.pagos.lector")
echo.
echo   El celular y esta PC deben estar en el mismo WiFi.
echo   1. En el celular: Ajustes, Opciones de desarrollador, Depuracion inalambrica. Activala.
echo   2. Entra ahi y toca "Vincular dispositivo con codigo de vinculacion".
echo.
set /p "VINC=  IP y puerto que sale JUNTO AL CODIGO (ej. 192.168.1.20:37123): "
set /p "COD=  Codigo de 6 numeros: "
"%ADB%" pair "%VINC%" "%COD%" >"%TEMP%\pagos-adb.txt" 2>&1
findstr /C:"Successfully paired" "%TEMP%\pagos-adb.txt" >nul
if errorlevel 1 (echo. & echo   NO SE VINCULO. El codigo dura poco: pide uno nuevo en el celular y vuelve a abrir este archivo. & type "%TEMP%\pagos-adb.txt" & pause & exit /b 1)
echo.
echo   Cierra esa ventana en el celular y mira la pantalla de Depuracion inalambrica.
set /p "CON=  IP y puerto que sale AHI (el puerto es distinto): "
"%ADB%" connect "%CON%" >"%TEMP%\pagos-adb.txt" 2>&1
findstr /C:"connected to" "%TEMP%\pagos-adb.txt" >nul
if errorlevel 1 (echo. & echo   NO SE CONECTO. Revisa que sea el puerto de la pantalla principal y no el del codigo. & type "%TEMP%\pagos-adb.txt" & pause & exit /b 1)
echo   Instalando...
"%ADB%" -s "%CON%" install -r "%~dp0%APP%.apk"
if errorlevel 1 (echo. & echo   NO SE INSTALO. Lee el mensaje de arriba. & echo   En Xiaomi, Redmi o POCO activa tambien "Instalar via USB" en Opciones de desarrollador. & pause & exit /b 1)
"%ADB%" -s "%CON%" shell monkey -p %PAQ% -c android.intent.category.LAUNCHER 1 >nul 2>&1
"%ADB%" disconnect "%CON%" >nul 2>&1
echo.
echo   LISTO. Ya puedes apagar "Depuracion inalambrica".
pause
