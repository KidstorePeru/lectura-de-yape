# Avisos de pago de Yape

| App | Dónde va | Qué hace |
|---|---|---|
| **Pagos Lector** (verde) | Celular que tiene Yape | Lee solo los avisos de Yape y los envía cifrados |
| **Pagos Monitor** (morado) | Celular donde quieres ver los pagos | Muestra monto, nombre, hora y código, y los lee en voz alta |

## Instalar sin cable

Abre en cada celular la dirección de tu servidor en Railway. Ahí están los botones de descarga y los pasos.

1. **Celular que recibe:** descarga Pagos Monitor, ábrelo y da los permisos.
2. **Celular con Yape:** descarga Pagos Lector, toca "Dar permiso" y permite el uso de batería.
   Si el permiso sale en gris: "Desbloquear el permiso" > menú ⋮ > "Permitir ajustes restringidos".
3. En Pagos Lector toca "Mostrar código QR" y escanéalo con Pagos Monitor.
4. Toca "Enviar aviso de prueba" y después haz un yapeo real de S/ 1.

Play Protect puede bloquear Pagos Lector porque lee notificaciones. En ese caso instálalo una sola vez con
`INSTALAR/Instalar por WiFi.bat`, desde la PC y sin cable.

En Yape, las notificaciones deben estar activadas. Puedes vincular más de un celular con el mismo QR.

## Versión web

En la dirección de tu servidor, agrega `/ver`. Sirve en iPhone, tablet y PC. Se vincula con el mismo QR.

- La voz solo suena con la página abierta, y hay que tocar "Activar voz" cada vez que se abre.
- La primera vez muestra los pagos de los últimos 7 días. Después guarda los nuevos en ese navegador.
- "Revisado" se guarda en cada equipo por separado.
- "Agregar a inicio" la pone en tu pantalla con su ícono. En iPhone, agrégala primero y vincúlala desde el ícono.

## Para que no se cierre sola

En algunas marcas hay un ajuste extra, en los dos celulares:

- **Xiaomi / Redmi / POCO:** Info de la app > Inicio automático, activado. Batería: Sin restricciones.
- **Samsung:** Batería > Límites de uso en segundo plano > Apps que nunca se suspenden.
- **Huawei / Honor:** Batería > Inicio de aplicaciones > Gestionar manualmente, todo activado.
- **Oppo / Realme / Vivo:** Info de la app > Batería > Permitir actividad en segundo plano e inicio automático.

## Qué debes saber

- La app avisa lo que Yape notifica. No consulta tu saldo. Para montos grandes, confirma en Yape.
- Los avisos pasan por tu servidor en Railway, que solo ve texto cifrado. No hay límite diario de mensajes.
- Si el monitor pierde internet, al volver recupera los pagos de los últimos 7 días.
- Si Yape cambia el texto de sus avisos, el pago aparecerá en Pagos Lector como "No es un pago recibido".
  En ese caso hay que ajustar `LectorYape.kt`.

## Guarda la carpeta `firma`

Contiene la firma privada de tus apps. Sin ella no se pueden actualizar sin desinstalarlas. No la compartas.

Por seguridad, Git no la sube al repositorio: haz una copia en otro lugar.

## Servidor en Railway

- Railway usa `railway.json` y `servidor/Dockerfile`. No necesita variables.
- **Agrega un volumen** al servicio, por ejemplo en `/datos`. Sin volumen, los pagos que el monitor aún no
  recibió se pierden cada vez que el servidor se reinicia.
- `/salud` responde `"guardaEnDisco": true` cuando el volumen está bien puesto.
- No actives "Serverless": el servidor debe estar siempre encendido.
- La dirección del servidor está en `gradle.properties`. Si cambia, hay que compilar de nuevo y volver a vincular.

## Volver a compilar

```powershell
$env:JAVA_HOME='C:\Android\jdk'; $env:GRADLE_USER_HOME='C:\Android\gradle-home'; C:\Android\gradle\bin\gradle.bat testEmisorReleaseUnitTest testReceptorReleaseUnitTest :app:assembleRelease
```

Pruebas del servidor: `node --test servidor/prueba/servidor.test.js`
