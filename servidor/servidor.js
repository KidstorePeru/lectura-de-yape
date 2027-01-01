// Servidor de Avisos de Pago. Sin dependencias.
// Solo ve texto cifrado: guarda cada mensaje, lo entrega al instante y lo conserva 7 días.
const http = require('node:http')
const fs = require('node:fs')
const path = require('node:path')
const zlib = require('node:zlib')
const { createHash } = require('node:crypto')

const PUERTO = process.env.PORT || 8080
const CARPETA = process.env.RAILWAY_VOLUME_MOUNT_PATH || process.env.DATOS || null
const ARCHIVO = CARPETA && path.join(CARPETA, 'mensajes.jsonl')
const MB = 1024 * 1024
const DIAS = 7
const MAX_MENSAJE = 4096
const MAX_TOTAL = (Number(process.env.MAX_MB) || 50) * MB
const MAX_CANAL = MAX_TOTAL / 20 // 2.5 MB: unos 5000 pagos por semana
const MAX_CONEXIONES = 1000
const MAX_POR_CANAL = 40
const MAX_POR_IP = 40
/** Solo para las pruebas automáticas: divide las esperas. */
const PRISA = Number(process.env.PRISA) || 1
/** Railway corta toda conexión a los 15 min. Se cierra antes y de forma limpia: el monitor vuelve a entrar al instante. */
const DURACION = 14 * 60_000 / PRISA

/** canal -> { mensajes: [{time,message}], latido: última señal de vida, bytes, oyentes } */
const canales = new Map()
const conexiones = new Set()
let total = 0

const canalDe = (n) => {
  let c = canales.get(n)
  if (!c) canales.set(n, (c = { mensajes: [], latido: null, bytes: 0, oyentes: new Set() }))
  return c
}
const sumar = (c, n) => { c.bytes += n; total += n }
const peso = (m) => m.message.length + 150 // su texto y lo que ocupa guardarlo
const quitarViejo = (c) => {
  if (c.mensajes.length) sumar(c, -peso(c.mensajes.shift()))
  else if (c.latido) { sumar(c, -peso(c.latido)); c.latido = null }
}
/** Si alguien llena el servidor, pierden mensajes primero los canales más nuevos que nadie escucha. El tuyo está desde antes y tiene un monitor conectado. */
const hacerSitio = () => {
  const l = [...canales.values()].filter((c) => c.bytes).reverse()
  for (const c of [...l.filter((c) => !c.oyentes.size), ...l.filter((c) => c.oyentes.size)]) while (c.bytes) { if (total <= MAX_TOTAL * 0.95) return; quitarViejo(c) }
}
const agregar = (n, m, latido) => {
  const c = canalDe(n)
  if (!latido) c.mensajes.push(m)
  else { if (c.latido) sumar(c, -peso(c.latido)); c.latido = m }
  sumar(c, peso(m))
  while (c.bytes > MAX_CANAL) quitarViejo(c)
  if (total > MAX_TOTAL) hacerSitio()
}
const limpiar = () => {
  const limite = Date.now() / 1000 - DIAS * 86400
  for (const [n, c] of canales) {
    while (c.mensajes.length && c.mensajes[0].time < limite) quitarViejo(c)
    if (!c.mensajes.length && c.latido?.time < limite) quitarViejo(c)
    if (!c.bytes && !c.oyentes.size) canales.delete(n)
  }
}

/* ---------- Disco: si falla, el servidor sigue entregando desde la memoria ---------- */
let disco = !!ARCHIVO
let tamano = 0
const fallaDisco = (e) => { if (disco) console.error('No se pudo guardar en disco:', e.code || e.message); disco = false }
const anotar = (o) => {
  if (!ARCHIVO) return true
  if (!disco) return false
  // 'flush': el pago se confirma cuando ya está en el disco, no en la memoria del sistema. Con texto en vez de Buffer, Node lo ignora.
  try { const l = Buffer.from(JSON.stringify(o) + '\n'); fs.appendFileSync(ARCHIVO, l, { flush: !o.l }); tamano += l.length; return true } catch (e) { fallaDisco(e); return false }
}
/** Por partes: así un archivo grande no agota la memoria al arrancar. */
let leido = false, desde = 0, resto = '', fallas = 0
const recuperar = () => {
  const f = fs.openSync(ARCHIVO, 'r'), b = Buffer.alloc(MB), cargar = (l) => { try { const { c, time, message, l: latido } = JSON.parse(l); agregar(c, { time, message }, latido) } catch { /* línea cortada por un apagón */ } }
  let n
  try { while ((n = fs.readSync(f, b, 0, MB, desde))) { desde += n; const l = (resto + b.toString('latin1', 0, n)).split('\n'); resto = l.pop(); l.forEach(cargar) } } finally { fs.closeSync(f) }
  cargar(resto)
}
/** Nunca se reescribe el archivo sin haberlo leído entero: si la lectura falla, cada minuto sigue desde donde se quedó, hasta 10 veces. */
const compactar = () => {
  if (ARCHIVO && !leido) try { fs.mkdirSync(CARPETA, { recursive: true }); if (fs.existsSync(ARCHIVO)) recuperar(); leido = true } catch (e) { leido = ++fallas >= 10; return fallaDisco(e) }
  limpiar()
  if (!ARCHIVO) return
  try {
    const f = fs.openSync(ARCHIVO + '.nuevo', 'w')
    try {
      let b = ''
      const linea = (o) => { b += JSON.stringify(o) + '\n'; if (b.length > MB) { fs.writeFileSync(f, Buffer.from(b)); b = '' } }
      for (const [c, { mensajes, latido }] of canales) { for (const m of mensajes) linea({ c, ...m }); if (latido) linea({ c, ...latido, l: 1 }) }
      fs.writeFileSync(f, Buffer.from(b)); fs.fsyncSync(f)
    } finally { fs.closeSync(f) }
    fs.renameSync(ARCHIVO + '.nuevo', ARCHIVO)
    tamano = fs.statSync(ARCHIVO).size; disco = true
  } catch (e) { fallaDisco(e) }
}
compactar()
setInterval(compactar, 6 * 3600_000).unref()
setInterval(() => { if (ARCHIVO && !disco) compactar() }, 60_000 / PRISA).unref()

/* ---------- Freno contra abuso: 120 seguidos y luego 2 por segundo por IP (al descargar las apps, 20 y luego 1 cada 30 s). No hay límite diario ---------- */
const cupos = new Map()
/** En IPv6 cada casa tiene millones de direcciones: se cuenta por red (sus primeros 4 grupos). */
const ipDe = (req) => {
  const ip = String(req.headers['x-real-ip'] || req.socket.remoteAddress)
  if (!ip.includes(':') || ip.includes('.')) return ip
  const [a, b] = ip.split('::').map((t) => t.split(':').filter(Boolean))
  return [...a, ...(b ? Array(Math.max(0, 8 - a.length - b.length)).fill('0').concat(b) : [])].slice(0, 4).join(':')
}
const permitido = (quien, tope = 120, cada = 500) => {
  const t = Date.now(), c = cupos.get(quien) || { n: tope, t }
  c.n = Math.min(tope, c.n + (t - c.t) / cada); c.t = t
  cupos.set(quien, c)
  return c.n >= 1 ? (c.n--, true) : false
}
setInterval(() => { for (const [q, c] of cupos) if (Date.now() - c.t > 600_000) cupos.delete(q) }, 60_000).unref()

const json = (res, codigo, o) => { res.writeHead(codigo, { 'content-type': 'application/json', 'cache-control': 'no-store' }); res.end(JSON.stringify(o)) }

const publicar = (req, res, canal) => {
  if (!permitido(ipDe(req))) return json(res, 429, { error: 'demasiados envíos seguidos' })
  let texto = '', largo = 0
  req.setEncoding('latin1')
  req.on('error', () => {})
  req.on('data', (d) => {
    largo += d.length
    if (largo > MAX_MENSAJE) { if (!res.headersSent) { res.setHeader('connection', 'close'); json(res, 413, { error: 'mensaje muy largo' }) } return }
    texto += d
  })
  req.on('end', () => {
    if (res.headersSent) return
    if (!/^[\w-]{20,}$/.test(texto)) return json(res, 400, { error: 'mensaje no válido' })
    const m = { time: Math.floor(Date.now() / 1000), message: texto }, latido = req.headers.cache === 'no', c = canalDe(canal)
    // Se escribe en disco antes de confirmar. Sin disco y sin nadie escuchando no se confirma: el celular lo guarda y lo reintenta.
    if (!anotar({ c: canal, ...m, ...(latido && { l: 1 }) }) && !c.oyentes.size) return json(res, 503, { error: 'sin espacio' })
    agregar(canal, m, latido)
    const linea = JSON.stringify({ event: 'message', ...m }) + '\n'
    for (const o of c.oyentes) escribir(o, linea)
    json(res, 200, { time: m.time })
    if (tamano > 2 * MAX_TOTAL) compactar()
  })
}

/* ---------- Conexiones de los monitores ---------- */
/** Un celular que dejó de leer no puede llenar la memoria. */
const escribir = (o, t) => { if (o.res.writableLength > 2 * MAX_CANAL) cerrar(o); else o.res.write(t) }
const cerrar = (o) => {
  if (!conexiones.delete(o)) return
  clearInterval(o.vivo); clearTimeout(o.fin); o.c.oyentes.delete(o)
  if (!o.c.bytes && !o.c.oyentes.size) canales.delete(o.canal)
  if (!o.res.destroyed) { o.res.end(); setTimeout(() => o.res.destroy(), 5_000).unref() }
}
/** Lo guardado desde esa hora. La última señal de vida va al final: así el monitor sabe de inmediato si el otro celular lleva horas callado. */
const guardados = (c, desde, conLatido) => {
  const min = desde === 'all' ? 0 : Number(desde) || 0, l = c ? c.mensajes.filter((m) => m.time >= min) : []
  if (conLatido && c?.latido) l.push(c.latido)
  return '\n' + l.map((m) => JSON.stringify({ event: 'message', ...m }) + '\n').join('')
}
// Si un intermediario lo comprimiera, podría guardarse los avisos hasta juntar más.
const FLUJO = { 'content-type': 'application/x-ndjson', 'cache-control': 'no-store, no-transform', 'x-accel-buffering': 'no' }
const escuchar = (req, res, canal, desde, conLatido, corto) => {
  const ip = ipDe(req)
  if (!permitido('oye ' + ip)) return json(res, 429, { error: 'demasiadas conexiones seguidas' })
  // Algunos antivirus retienen la respuesta hasta que termina: a esos equipos se les responde y se cierra, y vuelven a preguntar.
  if (corto) { res.writeHead(200, FLUJO); return res.end(guardados(canales.get(canal), desde, conLatido)) }
  // Una red inestable deja conexiones muertas: se cierra la más antigua en vez de rechazar al celular.
  if (canales.get(canal)?.oyentes.size >= MAX_POR_CANAL) cerrar([...canales.get(canal).oyentes][0])
  const suyas = [...conexiones].filter((o) => o.ip === ip)
  if (suyas.length >= MAX_POR_IP) cerrar(suyas[0])
  if (conexiones.size >= MAX_CONEXIONES) cerrar([...conexiones].find((o) => !o.c.bytes) || [...conexiones][0]) // primero las de canales inventados
  const c = canalDe(canal), o = { res, c, canal, ip }
  res.on('error', () => {})
  res.on('close', () => cerrar(o))
  res.writeHead(200, FLUJO); res.write(guardados(c, desde, conLatido))
  conexiones.add(o); c.oyentes.add(o)
  o.vivo = setInterval(() => escribir(o, '\n'), 20_000)
  o.fin = setTimeout(() => cerrar(o), DURACION)
}

/* ---------- Página de descarga y versión web ---------- */
const TIPOS = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8', '.json': 'application/manifest+json', '.png': 'image/png', '.txt': 'text/plain; charset=utf-8' }
const SEGURIDAD = {
  'content-security-policy': "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; connect-src 'self'; manifest-src 'self'; worker-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'",
  'permissions-policy': 'camera=(self), geolocation=()', 'referrer-policy': 'no-referrer'
}
const leer = (...p) => fs.readFileSync(path.join(__dirname, ...p))
const huella = (d) => createHash('sha256').update(d).digest('hex').slice(0, 12)
const preparar = (datos, tipo, cabeceras) => ({ datos, huella: huella(datos), gz: /^text|json/.test(tipo) ? zlib.gzipSync(datos, { level: 9 }) : null, cabeceras: { 'content-type': tipo, ...cabeceras } })

const pagina = leer('pagina.html')
const RUTAS = new Map([['/', preparar(pagina, TIPOS['.html'], { 'content-security-policy': "default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'" })]])
// Bajan con la versión en el nombre: si en el celular quedó guardada la anterior, no se confunden.
const version = /Versión ([\d.]*\d)/.exec(pagina)?.[1]
for (const n of ['PagosLector', 'PagosMonitor']) if (fs.existsSync(path.join(__dirname, 'descargas', n + '.apk')))
  RUTAS.set(`/${n}.apk`, preparar(leer('descargas', n + '.apk'), 'application/vnd.android.package-archive', { 'content-disposition': `attachment; filename="${n}${version ? '-' + version : ''}.apk"` }))
// El código y el estilo llevan su huella en la dirección: una versión nueva nunca se mezcla con una vieja guardada.
const web = Object.fromEntries(fs.readdirSync(path.join(__dirname, 'ver')).map((n) => [n, leer('ver', n)]))
const conHuella = (n) => `/ver/${n}?v=${huella(web[n])}`
FLUJO['x-version'] = huella(web['app.js']) // una página abierta hace días se entera así de que hay otra más nueva
web['index.html'] = Buffer.from(web['index.html'].toString().replace(/\/ver\/(app\.js|estilo\.css)/g, (_, n) => conHuella(n)))
if (web['sw.js']) {
  const lista = ['/ver', conHuella('app.js'), conHuella('estilo.css'), '/ver/manifest.json', '/ver/icono-192.png']
  web['sw.js'] = Buffer.from(web['sw.js'].toString().replace('__LISTA__', JSON.stringify(lista)).replace('__VERSION__', huella(Buffer.concat(['index.html', 'app.js', 'estilo.css', 'manifest.json', 'icono-192.png'].map((n) => web[n])))))
}
for (const [n, datos] of Object.entries(web)) RUTAS.set(n === 'index.html' ? '/ver' : '/ver/' + n, preparar(datos, TIPOS[path.extname(n)], { ...SEGURIDAD, ...(n === 'sw.js' && { 'service-worker-allowed': '/ver' }) }))

const servir = (req, res, r, version) => {
  const h = { ...r.cabeceras, etag: `W/"${r.huella}"`, vary: 'accept-encoding', 'cache-control': version === r.huella ? 'public, max-age=31536000, immutable' : 'no-cache' }
  if (req.headers['if-none-match']?.includes(r.huella)) { res.writeHead(304, h); return res.end() }
  const gz = r.gz && /\bgzip\b/.test(req.headers['accept-encoding'] || ''), d = gz ? r.gz : r.datos
  res.writeHead(200, { ...h, 'content-length': d.length, ...(gz && { 'content-encoding': 'gzip' }) }); res.end(d)
}

const atender = (req, res) => {
  const [ruta, consulta = ''] = req.url.split('?', 2), q = new URLSearchParams(consulta)
  res.setHeader('x-content-type-options', 'nosniff'); res.setHeader('x-robots-tag', 'noindex')
  const canal = /^\/(pg[0-9a-f]{40})(\/flujo)?$/.exec(ruta)
  if (canal && !canal[2] && req.method === 'POST') return publicar(req, res, canal[1])
  if (canal?.[2] && req.method === 'GET') return escuchar(req, res, canal[1], q.get('since') || 'all', q.has('latido'), q.has('corto'))
  if (req.method !== 'GET' && req.method !== 'HEAD') return json(res, 405, { error: 'no permitido' })
  if (ruta === '/salud') return json(res, 200, { ok: true, guardaEnDisco: disco, version: (process.env.RAILWAY_GIT_COMMIT_SHA || '').slice(0, 7) })
  if (ruta === '/ver/') { res.writeHead(308, { location: '/ver' }); return res.end() }
  const r = RUTAS.get(ruta)
  if (ruta.endsWith('.apk') && !permitido('baja ' + ipDe(req), 20, 30_000)) return json(res, 429, { error: 'demasiadas descargas seguidas' })
  return r ? servir(req, res, r, q.get('v')) : json(res, 404, { error: 'no existe' })
}
const servidor = http.createServer((req, res) => {
  try { atender(req, res) } catch (e) {
    console.error('Error al atender', req.method, e)
    if (res.headersSent) res.destroy(); else json(res, 500, { error: 'error interno' })
  }
})
// Más que los 60 s que Railway guarda una conexión libre: si el servidor la cierra antes, ese envío falla con un 502.
servidor.keepAliveTimeout = 120_000
servidor.on('error', (e) => { console.error(e); process.exit(1) })
servidor.listen(PUERTO, '0.0.0.0', () => console.log(`Listo en el puerto ${PUERTO}. Guarda en disco: ${ARCHIVO ? (disco ? 'sí' : 'NO, el disco falla') : 'NO (agrega un volumen)'}`))
// Un error imprevisto no debe dejar a todos sin avisos.
process.on('uncaughtException', (e) => console.error('Error imprevisto', e))
process.on('SIGTERM', () => {
  servidor.close(() => process.exit(0))
  for (const o of conexiones) cerrar(o)
  setTimeout(() => process.exit(0), 3_000).unref()
})
