// Servidor de Avisos de Pago. Sin dependencias.
// Solo ve texto cifrado: guarda cada mensaje, lo entrega al instante y lo conserva 7 días.
const http = require('node:http')
const fs = require('node:fs')
const path = require('node:path')

const PUERTO = process.env.PORT || 8080
const CARPETA = process.env.RAILWAY_VOLUME_MOUNT_PATH || process.env.DATOS || null
const ARCHIVO = CARPETA && path.join(CARPETA, 'mensajes.jsonl')
const DIAS = 7
const MAX_MENSAJE = 4096
const MAX_TOTAL = 100 * 1024 * 1024
const MAX_CONEXIONES = 500
const MAX_POR_CANAL = 20
const DESCARGAS = path.join(__dirname, 'descargas')
const PAGINA = fs.readFileSync(path.join(__dirname, 'pagina.html'))

/** canal -> { mensajes: [{time,message}], bytes, oyentes:Set } */
const canales = new Map()
let total = 0
let conexiones = 0

const canalDe = (n) => {
  let c = canales.get(n)
  if (!c) canales.set(n, (c = { mensajes: [], bytes: 0, oyentes: new Set() }))
  return c
}
const quitarViejo = (c) => { const m = c.mensajes.shift(); c.bytes -= m.message.length; total -= m.message.length }
const agregar = (n, m) => {
  const c = canalDe(n)
  c.mensajes.push(m); c.bytes += m.message.length; total += m.message.length
  // Si alguien llena el servidor, pierde mensajes el canal que más ocupa, no el tuyo.
  while (total > MAX_TOTAL) quitarViejo([...canales.values()].reduce((a, b) => (b.bytes > a.bytes ? b : a)))
}
const limpiar = () => {
  const limite = Date.now() / 1000 - DIAS * 86400
  for (const [n, c] of canales) {
    while (c.mensajes.length && c.mensajes[0].time < limite) quitarViejo(c)
    if (!c.mensajes.length && !c.oyentes.size) canales.delete(n)
  }
}

if (ARCHIVO) {
  fs.mkdirSync(CARPETA, { recursive: true })
  if (fs.existsSync(ARCHIVO)) for (const l of fs.readFileSync(ARCHIVO, 'utf8').split('\n')) {
    try { const { c, time, message } = JSON.parse(l); agregar(c, { time, message }) } catch { /* línea cortada por un apagón */ }
  }
}
const compactar = () => {
  limpiar()
  if (!ARCHIVO) return
  const f = fs.openSync(ARCHIVO + '.nuevo', 'w')
  for (const [c, { mensajes }] of canales) for (const m of mensajes) fs.writeSync(f, JSON.stringify({ c, ...m }) + '\n')
  fs.fsyncSync(f); fs.closeSync(f)
  fs.renameSync(ARCHIVO + '.nuevo', ARCHIVO)
}
compactar()
setInterval(compactar, 6 * 3600_000).unref()

/** Freno contra abuso: 120 envíos seguidos y luego 2 por segundo por IP. No hay límite diario. */
const cupos = new Map()
const permitido = (ip) => {
  const t = Date.now(), c = cupos.get(ip) || { n: 120, t }
  c.n = Math.min(120, c.n + (t - c.t) / 500); c.t = t
  cupos.set(ip, c)
  return c.n >= 1 ? (c.n--, true) : false
}
setInterval(() => { for (const [ip, c] of cupos) if (Date.now() - c.t > 120_000) cupos.delete(ip) }, 60_000).unref()

const json = (res, codigo, o) => { res.writeHead(codigo, { 'content-type': 'application/json' }); res.end(JSON.stringify(o)) }

const publicar = (req, res, canal) => {
  if (!permitido(req.headers['x-real-ip'] || req.socket.remoteAddress)) return json(res, 429, { error: 'demasiados envíos seguidos' })
  let texto = '', largo = 0
  req.setEncoding('latin1')
  req.on('data', (d) => {
    largo += d.length
    if (largo > MAX_MENSAJE) { if (!res.headersSent) { res.setHeader('connection', 'close'); json(res, 413, { error: 'mensaje muy largo' }) } return }
    texto += d
  })
  req.on('end', () => {
    if (res.headersSent) return
    if (!/^[\w-]{20,}$/.test(texto)) return json(res, 400, { error: 'mensaje no válido' })
    const m = { time: Math.floor(Date.now() / 1000), message: texto }
    if (req.headers.cache !== 'no') {
      // Se escribe en disco antes de confirmar: el celular solo marca "enviado" si quedó guardado.
      try { if (ARCHIVO) fs.appendFileSync(ARCHIVO, JSON.stringify({ c: canal, ...m }) + '\n') } catch (e) {
        console.error('No se pudo guardar', e.code); return json(res, 503, { error: 'sin espacio' })
      }
      agregar(canal, m)
    }
    const linea = JSON.stringify({ event: 'message', ...m }) + '\n'
    for (const o of canales.get(canal)?.oyentes ?? []) o.write(linea)
    json(res, 200, { time: m.time })
  })
}

const escuchar = (req, res, canal, desde) => {
  const c = canalDe(canal)
  if (conexiones >= MAX_CONEXIONES || c.oyentes.size >= MAX_POR_CANAL) return json(res, 503, { error: 'demasiadas conexiones' })
  res.writeHead(200, { 'content-type': 'application/x-ndjson', 'cache-control': 'no-store', 'x-accel-buffering': 'no' })
  const min = desde === 'all' ? 0 : Number(desde) || 0
  res.write('\n' + c.mensajes.filter((m) => m.time >= min).map((m) => JSON.stringify({ event: 'message', ...m }) + '\n').join(''))
  conexiones++; c.oyentes.add(res)
  const vivo = setInterval(() => res.write('\n'), 20_000)
  res.on('error', () => {})
  res.on('close', () => { clearInterval(vivo); conexiones--; c.oyentes.delete(res) })
}

// Versión web de Pagos Monitor. Solo puede cargar código propio y hablar con este servidor.
const TIPOS = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8', '.json': 'application/manifest+json', '.png': 'image/png', '.txt': 'text/plain; charset=utf-8' }
const WEB = new Map(fs.readdirSync(path.join(__dirname, 'ver')).map((n) =>
  [n === 'index.html' ? '/ver' : '/ver/' + n, { tipo: TIPOS[path.extname(n)], datos: fs.readFileSync(path.join(__dirname, 'ver', n)) }]))
const SEGURIDAD = {
  'content-security-policy': "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; connect-src 'self'; manifest-src 'self'; media-src 'self' blob:; base-uri 'none'; form-action 'none'; frame-ancestors 'none'",
  'permissions-policy': 'camera=(self), microphone=(), geolocation=()', 'referrer-policy': 'no-referrer', 'cache-control': 'no-cache'
}

const APKS = { '/PagosLector.apk': 'PagosLector.apk', '/PagosMonitor.apk': 'PagosMonitor.apk' }

const servidor = http.createServer((req, res) => {
  const u = new URL(req.url, 'http://x')
  res.setHeader('x-content-type-options', 'nosniff'); res.setHeader('x-robots-tag', 'noindex')
  const canal = /^\/(pg[0-9a-f]{40})(\/flujo)?$/.exec(u.pathname)
  if (canal && !canal[2] && req.method === 'POST') return publicar(req, res, canal[1])
  if (canal?.[2] && req.method === 'GET') return escuchar(req, res, canal[1], u.searchParams.get('since') || 'all')
  if (req.method !== 'GET' && req.method !== 'HEAD') return json(res, 405, { error: 'no permitido' })
  if (u.pathname === '/salud') return json(res, 200, { ok: true, guardaEnDisco: !!ARCHIVO })
  if (u.pathname === '/') { res.writeHead(200, { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-cache' }); return res.end(PAGINA) }
  if (u.pathname === '/ver/') { res.writeHead(308, { location: '/ver' }); return res.end() }
  const web = WEB.get(u.pathname)
  if (web) { res.writeHead(200, { ...SEGURIDAD, 'content-type': web.tipo }); return res.end(web.datos) }
  const apk = APKS[u.pathname] && path.join(DESCARGAS, APKS[u.pathname])
  if (apk && fs.existsSync(apk)) {
    res.writeHead(200, { 'content-type': 'application/vnd.android.package-archive', 'content-length': fs.statSync(apk).size, 'cache-control': 'no-cache',
      'content-disposition': `attachment; filename="${path.basename(apk)}"` })
    return req.method === 'HEAD' ? res.end() : fs.createReadStream(apk).pipe(res)
  }
  json(res, 404, { error: 'no existe' })
})
servidor.listen(PUERTO, '0.0.0.0', () => console.log(`Listo en el puerto ${PUERTO}. Guarda en disco: ${ARCHIVO ? 'sí' : 'NO (agrega un volumen)'}`))
process.on('SIGTERM', () => { servidor.close(() => process.exit(0)); servidor.closeAllConnections() })
