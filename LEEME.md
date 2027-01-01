# Avisos de pago de Yape

| App | Dónde va | Qué hace |
|---|---|---|
| **Pagos Lector** (verde) | Celular que tiene Yape | Lee solo los avisos de Yape y los envía cifrados |
| **Pagos Monitor** (morado) | Celular donde quieres ver los pagos | Muestra monto, nombre, hora y código, y los lee en voz alta |

## Instalar sin cable

Abre en cada celular la dirección de tu servidor en Railway. Ahí están los botones de descarga y los pasos.

1. **Celular que recibe:** descarga Pagos Monitor y ábrelo.
2. **Celular con Yape:** descarga Pagos Lector, toca "Dar permiso", activa "Pagos Lector" y permite el uso de batería.
3. En Pagos Lector toca "Mostrar código QR" y escanéalo con Pagos Monitor. Ahí permite los avisos y el uso de batería.
4. Toca "Enviar aviso de prueba" y después haz un yapeo real de S/ 1.

Si el permiso sale bloqueado o en gris: intenta activarlo una vez y cierra el aviso de Android, toca
"Desbloquear el permiso" > menú ⋮ > "Permitir ajustes restringidos" (o "Permitir configuración restringida"), y
vuelve a "Dar permiso".

Play Protect puede bloquear Pagos Lector porque lee notificaciones. En ese caso instálalo desde la PC, sin cable, con
`INSTALAR/Instalar por WiFi.bat`. Ese archivo sirve para las dos apps.

En Yape, las notificaciones deben estar activadas. Puedes vincular más de un celular con el mismo QR.

## Actualizar

Descarga de nuevo las dos apps desde la misma página, instálalas encima y toca "Abrir". No se pierde nada ni hay que
volver a vincular. La versión se ve al final de la pantalla de Pagos Lector y de los Ajustes de Pagos Monitor.

La web se actualiza sola al abrirla. Si la dejas abierta varios días, te avisa con un botón.

## Si en 2027 el celular ya no deja instalarlas

Google va a exigir que toda app de Android esté registrada por quien la hizo. Ya empezó en cuatro países y en 2027
llega al resto por etapas; todavía no hay fecha para Perú. Cuando llegue, el navegador no dejará instalar ni actualizar
estas dos apps. Habrá dos salidas:

- Instalarlas desde la PC con `INSTALAR/Instalar por WiFi.bat`, que seguirá permitido.
- Registrarlas con Google: <https://developer.android.com/developer-verification>.

## Cambiar de celular

- **El que recibe los avisos:** instala Pagos Monitor en el nuevo y escanea el mismo QR.
- **El que tiene Yape:**
  1. Desinstala Pagos Lector del celular viejo. Si lo dejas, los demás equipos seguirán diciendo "Esperando pagos"
     sin recibir nada.
  2. Instala Pagos Lector en el nuevo y dale los permisos.
  3. El QR es otro: escanéalo en cada equipo, también en la web, desde Ajustes > "Vincular otro celular".
     El historial se conserva.

## Versión web

En la dirección de tu servidor, agrega `/ver`. Sirve en iPhone, tablet y PC. Se vincula con el mismo QR.

- La voz suena con la página abierta y a la vista. Cada vez que la abras, tócala una vez en cualquier parte.
- Con varias ventanas abiertas habla una sola: la última que tocaste.
- La primera vez muestra los pagos de los últimos 7 días. Después guarda los nuevos en ese navegador.
- "Revisado" se guarda en cada equipo por separado.
- **iPhone:** agrégala a tu inicio y vincúlala desde el ícono. Quita el modo silencio y pon
  Ajustes > Pantalla > Bloqueo automático en "Nunca".
- **PC:** instálala desde el botón que ofrece el navegador o déjala como pestaña fija.

## Para que no se cierre sola

Si un celular se reinicia, desbloquéalo una vez: recién ahí Android deja funcionar las apps.

En algunas marcas hay un ajuste extra, en los dos celulares:

- **Xiaomi / Redmi / POCO:** Info de la app > Inicio automático, activado. Batería: Sin restricciones.
- **Samsung:** Batería > Límites de uso en segundo plano > Apps que nunca se suspenden.
- **Huawei / Honor:** Batería > Inicio de aplicaciones > Gestionar manualmente, todo activado.
- **Oppo / Realme / Vivo:** Info de la app > Batería > Permitir actividad en segundo plano e inicio automático.

## Qué debes saber

- La app avisa lo que Yape notifica. No consulta tu saldo. Para montos grandes, confirma en Yape.
- Los avisos pasan por tu servidor en Railway, que solo ve texto cifrado. No hay límite diario de mensajes.
- Si el monitor pierde internet, al volver recupera los pagos de los últimos 7 días. Los que tienen más de
  10 minutos se anuncian juntos ("3 pagos llegaron con retraso") y quedan en la lista.
- El monitor avisa si se queda sin internet o sin espacio, si el otro celular no da señales en más de una hora o
  si perdió el permiso de lectura.
- Android deja de recibir avisos de una app cuando se juntan muchos sin borrar (25 o 50, según la versión). Por eso
  Pagos Lector deja en la barra solo los últimos 10 de Yape. Los pagos ya quedaron guardados.
- Si Yape cambia el texto de sus avisos, verás "Aviso que no se pudo leer" con el texto completo.
  En ese caso hay que ajustar `LectorYape.kt`.

## Guarda la carpeta `firma`

Contiene la firma privada de tus apps. Sin ella no se pueden actualizar sin desinstalarlas. No la compartas.

Por seguridad, Git no la sube al repositorio: haz una copia en otro lugar.

## Servidor en Railway

- Railway usa el `Dockerfile` de la raíz. No necesita variables ni otro archivo.
- **Agrega un volumen** al servicio, por ejemplo en `/datos`. Sin volumen, los pagos que el monitor aún no
  recibió se pierden cada vez que el servidor se reinicia.
- `/salud` responde `"guardaEnDisco": true` cuando el volumen está bien puesto, y la versión publicada.
- Opcional, en Settings del servicio: Healthcheck Path `/salud`, Restart Policy `Always` y
  Watch Paths `/servidor/**` y `/Dockerfile`.
- No actives "Serverless": el servidor debe estar siempre encendido.
- La dirección del servidor está en `gradle.properties`. Si cambia, hay que compilar de nuevo y volver a vincular.

## Publicar una versión nueva de las apps

1. Sube `versionCode` y `versionName` en `app/build.gradle.kts`, y el número en `servidor/pagina.html`.
2. Compila:

```powershell
$env:JAVA_HOME='C:\Android\jdk'; $env:GRADLE_USER_HOME='C:\Android\gradle-home'; C:\Android\gradle\bin\gradle.bat testEmisorReleaseUnitTest testReceptorReleaseUnitTest :app:assembleRelease
```

3. De `app/build/outputs/apk` copia `app-emisor-release.apk` como `PagosLector.apk` y `app-receptor-release.apk` como
   `PagosMonitor.apk`, en `INSTALAR/` y en `servidor/descargas/`.
4. Sube los cambios a GitHub: Railway publica solo.

Pruebas del servidor: `node --test servidor/prueba/servidor.test.js`
