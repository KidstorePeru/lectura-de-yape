const { test, describe } = require('node:test')
const assert = require('node:assert')
const { spawn } = require('node:child_process')
const fs = require('node:fs'), os = require('node:os'), path = require('node:path'), net = require('node:net')

const A = 'pg' + 'a'.repeat(40), B = 'pg' + 'b'.repeat(40)
const pausa = (ms) => new Promise((r) => setTimeout(r, ms))
const msg = (x) => x.padEnd(30, '_')

/** Cada prueba usa su propio servidor, así todas corren a la vez. */
function crear (puerto, entorno = {}) {
  const datos = fs.mkdtempSync(path.join(os.tmpdir(), 'pagos-')), U = `http://127.0.0.1:${puerto}`; let p
  const s = {
    U, puerto, datos, archivo: path.join(datos, 'mensajes.jsonl'), vivo: () => p.exitCode === null,
    async encender () {
      p = spawn(process.execPath, [path.join(__dirname, '..', 'servidor.js')], { env: { ...process.env, PORT: puerto, DATOS: datos, ...entorno } })
      for (let i = 0; i < 50; i++) { try { return assert.equal((await fetch(U + '/salud')).status, 200) } catch { await pausa(100) } }
      throw new Error('no enciende')
    },
    apagar: () => new Promise((r) => { if (p.exitCode !== null || p.signalCode) return r(); p.once('exit', r); p.kill() }),
    fin: async () => { await s.apagar(); fs.rmSync(datos, { recursive: true }) },
    enviar: (c, m, h = {}) => fetch(`${U}/${c}`, { method: 'POST', body: m, headers: { 'x-real-ip': '1.1.1.1', ...h } }),
    /** Lee hasta [n] mensajes o hasta [ms]. */
    async leer (c, n, consulta = 'since=all', ms = 700) {
      const ctl = new AbortController(), r = await fetch(`${U}/${c}/flujo?${consulta}`, { signal: ctl.signal }), out = []
      const t = setTimeout(() => ctl.abort(), ms); let b = ''
      try { for await (const d of r.body) { b += Buffer.from(d); const l = b.split('\n'); b = l.pop(); out.push(...l.filter(Boolean).map((x) => JSON.parse(x).message)); if (out.length >= n) break } } catch {}
      clearTimeout(t); ctl.abort(); return out
    },
    /** Petición escrita a mano, para direcciones que fetch no deja enviar. */
    crudo: (texto) => new Promise((r) => { const k = net.connect(puerto, '127.0.0.1', () => k.write(texto)); let b = ''; k.on('data', (d) => { b += d }); k.on('close', () => r(b.split('\r\n')[0])); k.on('error', () => r('error')) })
  }
  return s
}

let puerto = 18100
const prueba = (nombre, entorno, fn) => test(nombre, async () => {
  const s = crear(puerto++, entorno)
  try { await s.encender(); await fn(s) } finally { await s.fin() }
})

describe('servidor', { concurrency: 8 }, () => {
prueba('entrega al instante y separa canales', {}, async (s) => {
  const espera = s.leer(A, 1); await pausa(150)
  assert.equal((await s.enviar(A, msg('uno'))).status, 200)
  assert.deepEqual(await espera, [msg('uno')]); assert.deepEqual(await s.leer(B, 1), [])
})
prueba('la señal de vida solo llega en vivo o a quien la pide, y sobrevive a un reinicio', {}, async (s) => {
  assert.equal((await s.enviar(B, msg('viejo'), { cache: 'no' })).status, 200); await s.enviar(B, msg('latido'), { cache: 'no' })
  assert.deepEqual(await s.leer(B, 1), []); assert.deepEqual(await s.leer(B, 2, 'latido=1&since=all'), [msg('latido')])
  await s.apagar(); await s.encender(); assert.deepEqual(await s.leer(B, 2, 'latido=1&since=9999999999'), [msg('latido')])
})
prueba('la respuesta corta trae lo guardado y se cierra', {}, async (s) => {
  await s.enviar(A, msg('uno')); await s.enviar(A, msg('latido'), { cache: 'no' })
  const t = await (await fetch(`${s.U}/${A}/flujo?latido=1&corto=1&since=all`, { signal: AbortSignal.timeout(2_000) })).text()
  assert.deepEqual(t.split('\n').filter(Boolean).map((l) => JSON.parse(l).message), [msg('uno'), msg('latido')])
  assert.equal(await (await fetch(`${s.U}/${B}/flujo?corto=1`)).text(), '\n')
})
prueba('sobrevive a un reinicio y a una línea cortada', {}, async (s) => {
  await s.enviar(A, msg('uno')); await s.enviar(A, msg('dos')); await s.apagar(); fs.appendFileSync(s.archivo, '{"c":"pg'); await s.encender()
  assert.deepEqual(await s.leer(A, 2), [msg('uno'), msg('dos')])
  assert.deepEqual(await s.leer(A, 1, `since=${Math.floor(Date.now() / 1000) + 100}`), [])
})
prueba('rechaza lo que no corresponde', {}, async (s) => {
  assert.equal((await s.enviar(A, 'x'.repeat(5000))).status, 413); assert.equal((await s.enviar(A, 'hola <script>')).status, 400)
  assert.equal((await fetch(s.U + '/otro', { method: 'POST', body: msg('x') })).status, 405)
  for (const r of ['/../servidor.js', '/servidor.js', '/mensajes.jsonl', '/pg123/flujo', '/ver/../servidor.js']) assert.equal((await fetch(s.U + r)).status, 404)
})
prueba('ninguna dirección rara lo tumba', {}, async (s) => {
  for (const r of ['//', '///', '//[', 'http://[', '/%', '/%E0%A4%A', '/ver?%', '*', '/' + A + '/flujo?since=%%%', '/?' + 'a'.repeat(3000)]) {
    await Promise.race([s.crudo(`GET ${r} HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n`), pausa(300)])
    assert.ok(s.vivo(), `se cayó con ${r}`)
  }
  await s.crudo('BASURA\r\n\r\n'); await s.crudo(`POST /${A} HTTP/1.1\r\nHost: x\r\nContent-Length: 9\r\nConnection: close\r\n\r\ncorto\r\n\r\n\r\n`)
  assert.equal((await fetch(s.U + '/salud')).status, 200)
})
prueba('más de 250 mensajes pasan; una ráfaga abusiva se frena solo para esa IP', {}, async (s) => {
  const C = 'pg' + 'c'.repeat(40); let ok = 0, frenados = 0
  for (let i = 0; i < 300; i++) ok += (await s.enviar(C, msg('m' + i), { 'x-real-ip': '2.2.2.' + (i % 5) })).status === 200
  assert.equal(ok, 300)
  for (let i = 0; i < 200; i++) frenados += (await s.enviar(C, msg('n' + i), { 'x-real-ip': '9.9.9.9' })).status === 429
  assert.ok(frenados > 50); assert.equal((await s.enviar(A, msg('tres'))).status, 200)
})
prueba('con una red inestable entra la conexión nueva y se cierra la más antigua', {}, async (s) => {
  const D = 'pg' + 'd'.repeat(40), abiertas = []
  for (let i = 0; i < 41; i++) { const r = await fetch(`${s.U}/${D}/flujo?since=all`, { headers: { 'x-real-ip': '3.3.3.' + i } }); assert.equal(r.status, 200); abiertas.push(r.body.getReader()) }
  const cerrada = async (l) => { for (;;) { const r = await Promise.race([l.read(), pausa(500)]); if (!r) return false; if (r.done) return true } }
  assert.equal(await cerrada(abiertas[0]), true); assert.equal(await cerrada(abiertas[40]), false)
  for (const a of abiertas) a.cancel().catch(() => {})
})
prueba('en IPv6 el freno cuenta por red, no por dirección', {}, async (s) => {
  const C = 'pg' + 'e'.repeat(40), de = (ip, n) => Promise.all(Array.from({ length: n }, (_, i) => s.enviar(C, msg('v' + i), { 'x-real-ip': ip(i) }).then((r) => r.status === 429 ? 1 : 0))).then((l) => l.reduce((a, b) => a + b))
  assert.ok(await de((i) => `2001:db8:1:2::${i.toString(16)}`, 200) > 50); assert.equal(await de((i) => `2001:db8:${i.toString(16)}::1`, 200), 0)
})
prueba('cierra de forma limpia antes de que Railway corte', { PRISA: '600' }, async (s) => {
  const t = Date.now(), r = await fetch(`${s.U}/${A}/flujo?since=all`); for await (const _ of r.body);
  assert.ok(Date.now() - t > 1000 && Date.now() - t < 4000)
})
prueba('si el disco falla, igual entrega a quien escucha; sin nadie escuchando no confirma; y se recupera solo', { PRISA: '600' }, async (s) => {
  await s.enviar(A, msg('antes')); fs.rmSync(s.archivo); fs.mkdirSync(s.archivo); fs.writeFileSync(path.join(s.archivo, 'x'), '')
  assert.equal((await s.enviar(A, msg('nadie'))).status, 503)
  assert.equal((await (await fetch(s.U + '/salud')).json()).guardaEnDisco, false)
  const espera = s.leer(A, 2); await pausa(150); assert.equal((await s.enviar(A, msg('vivo'))).status, 200)
  assert.deepEqual(await espera, [msg('antes'), msg('vivo')])
  fs.rmSync(s.archivo, { recursive: true }); await pausa(400)
  assert.equal((await (await fetch(s.U + '/salud')).json()).guardaEnDisco, true)
  await s.apagar(); await s.encender(); assert.deepEqual(await s.leer(A, 2), [msg('antes'), msg('vivo')])
})
prueba('enciende aunque no pueda leer el disco', {}, async (s) => {
  await s.apagar(); fs.rmSync(s.archivo); fs.mkdirSync(s.archivo); fs.writeFileSync(path.join(s.archivo, 'x'), ''); await s.encender()
  assert.equal((await (await fetch(s.U + '/salud')).json()).guardaEnDisco, false)
})
prueba('si alguien lo llena, no se pierden los mensajes del canal que tiene un monitor conectado', { MAX_MB: '1' }, async (s) => {
  const ctl = new AbortController(), r = await fetch(`${s.U}/${A}/flujo?since=all`, { signal: ctl.signal }); assert.equal(r.status, 200)
  for (let i = 0; i < 10; i++) await s.enviar(A, msg('mio' + i).padEnd(4000, '_'))
  for (let i = 0; i < 500; i++) assert.equal((await s.enviar('pg' + (i % 60).toString(16).padStart(40, '0'), 'x'.repeat(4000), { 'x-real-ip': '4.4.4.' + (i % 10) })).status, 200)
  assert.equal((await s.leer(A, 10)).length, 10); ctl.abort()
})
prueba('si alguien lo llena mientras tu monitor está apagado, tampoco pierdes tus mensajes', { MAX_MB: '1' }, async (s) => {
  for (let i = 0; i < 60; i++) await s.enviar(A, msg('mio' + i).padEnd(345, '_'))
  for (let i = 0; i < 500; i++) assert.equal((await s.enviar('pg' + i.toString(16).padStart(40, '0'), 'x'.repeat(4000), { 'x-real-ip': '4.4.5.' + (i % 10) })).status, 200)
  assert.equal((await s.leer(A, 60)).length, 60); await s.apagar(); await s.encender(); assert.equal((await s.leer(A, 60)).length, 60)
})
prueba('mantiene libre la conexión del celular más que Railway', {}, async (s) => {
  const k = net.connect(s.puerto, '127.0.0.1'), pide = () => new Promise((r) => { k.once('data', (d) => r(String(d).split('\r\n')[0])); k.once('close', () => r('cerrada')); k.write('GET /salud HTTP/1.1\r\nHost: x\r\n\r\n') })
  assert.match(await pide(), /200/); await pausa(7000); assert.match(await pide(), /200/); k.destroy()
})
prueba('página de descarga', {}, async (s) => { const r = await fetch(s.U); assert.equal(r.status, 200); assert.match(await r.text(), /PagosLector\.apk/) })
prueba('apps', {}, async (s) => {
  for (const n of ['PagosLector.apk', 'PagosMonitor.apk']) {
    const r = await fetch(`${s.U}/${n}`), b = Buffer.from(await r.arrayBuffer()); assert.equal(r.status, 200)
    assert.ok(b.equals(fs.readFileSync(path.join(__dirname, '..', 'descargas', n)))); assert.match(r.headers.get('content-disposition'), new RegExp(`^attachment; filename="${n.replace('.apk', '')}-\\d+\\.\\d+\\.apk"$`))
    assert.equal((await fetch(`${s.U}/${n}`, { method: 'HEAD' })).headers.get('content-length'), String(b.length))
  }
})
prueba('versión web: protegida, comprimida y sin volver a bajar lo que no cambió', {}, async (s) => {
  const r = await fetch(s.U + '/ver'), html = await r.text(); assert.equal(r.status, 200); assert.match(r.headers.get('content-security-policy'), /script-src 'self'/)
  assert.equal(r.headers.get('content-encoding'), 'gzip'); assert.match(r.headers.get('cache-control'), /no-cache/)
  assert.equal((await fetch(s.U + '/ver', { headers: { 'if-none-match': r.headers.get('etag') } })).status, 304)
  const propias = [...html.matchAll(/"(\/ver\/[^"]+)"/g)].map((m) => m[1]); assert.ok(propias.length >= 5)
  for (const f of [...propias, '/ver/jsqr.js', '/ver/icono-512.png']) {
    const x = await fetch(s.U + f); assert.equal(x.status, 200, f); assert.equal(/immutable/.test(x.headers.get('cache-control')), f.includes('?v='), f)
  }
  assert.ok(propias.some((f) => /app\.js\?v=/.test(f)) && propias.some((f) => /estilo\.css\?v=/.test(f)))
})
})
