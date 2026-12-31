const { test, before, after } = require('node:test')
const assert = require('node:assert')
const { spawn } = require('node:child_process')
const fs = require('node:fs'), os = require('node:os'), path = require('node:path')

const P = 18099, U = `http://127.0.0.1:${P}`, A = 'pg' + 'a'.repeat(40), B = 'pg' + 'b'.repeat(40)
const datos = fs.mkdtempSync(path.join(os.tmpdir(), 'pagos-'))
let s
const encender = async () => {
  s = spawn(process.execPath, [path.join(__dirname, '..', 'servidor.js')], { env: { ...process.env, PORT: P, DATOS: datos } })
  for (let i = 0; i < 50; i++) { try { return assert.equal((await fetch(U + '/salud')).status, 200) } catch { await new Promise((r) => setTimeout(r, 100)) } }
  throw new Error('no enciende')
}
const apagar = () => new Promise((r) => { s.once('exit', r); s.kill() })
const enviar = (c, m, h = {}) => fetch(`${U}/${c}`, { method: 'POST', body: m, headers: { 'x-real-ip': '1.1.1.1', ...h } })
const leer = async (c, n, since = 'all') => {
  const ctl = new AbortController(), r = await fetch(`${U}/${c}/flujo?since=${since}`, { signal: ctl.signal }), out = []
  const t = setTimeout(() => ctl.abort(), 700); let b = ''
  try { for await (const d of r.body) { b += Buffer.from(d); const l = b.split('\n'); b = l.pop(); out.push(...l.filter(Boolean).map((x) => JSON.parse(x).message)); if (out.length >= n) break } } catch {}
  clearTimeout(t); ctl.abort(); return out
}
const msg = (x) => x.padEnd(30, '_')
before(encender)
after(async () => { await apagar(); fs.rmSync(datos, { recursive: true }) })

test('entrega al instante y separa canales', async () => {
  const espera = leer(A, 1); await new Promise((r) => setTimeout(r, 150))
  assert.equal((await enviar(A, msg('uno'))).status, 200)
  assert.deepEqual(await espera, [msg('uno')]); assert.deepEqual(await leer(B, 1), [])
})
test('la señal de vida no se guarda', async () => {
  assert.equal((await enviar(B, msg('latido'), { cache: 'no' })).status, 200); assert.deepEqual(await leer(B, 1), [])
})
test('sobrevive a un reinicio y a una línea cortada', async () => {
  await enviar(A, msg('dos')); await apagar(); fs.appendFileSync(path.join(datos, 'mensajes.jsonl'), '{"c":"pg'); await encender()
  assert.deepEqual(await leer(A, 2), [msg('uno'), msg('dos')])
  assert.deepEqual(await leer(A, 1, Math.floor(Date.now() / 1000) + 100), [])
})
test('rechaza lo que no corresponde', async () => {
  assert.equal((await enviar(A, 'x'.repeat(5000))).status, 413); assert.equal((await enviar(A, 'hola <script>')).status, 400)
  assert.equal((await fetch(U + '/otro', { method: 'POST', body: msg('x') })).status, 405)
  for (const r of ['/../servidor.js', '/servidor.js', '/mensajes.jsonl', '/pg123/flujo']) assert.equal((await fetch(U + r)).status, 404)
})
test('más de 250 mensajes pasan; una ráfaga abusiva se frena solo para esa IP', async () => {
  let ok = 0
  for (let i = 0; i < 300; i++) ok += (await enviar(B, msg('m' + i), { 'x-real-ip': '2.2.2.' + (i % 5) })).status === 200
  assert.equal(ok, 300)
  let frenados = 0
  for (let i = 0; i < 200; i++) frenados += (await enviar(B, msg('n' + i), { 'x-real-ip': '9.9.9.9' })).status === 429
  assert.ok(frenados > 50); assert.equal((await enviar(A, msg('tres'))).status, 200)
})
test('página', async () => { const r = await fetch(U); assert.equal(r.status, 200); assert.match(await r.text(), /PagosLector\.apk/) })
test('versión web con protección del navegador', async () => {
  const r = await fetch(U + '/ver'); assert.equal(r.status, 200); assert.match(r.headers.get('content-security-policy'), /script-src 'self'/)
  for (const f of ['app.js', 'estilo.css', 'jsqr.js', 'manifest.json', 'icono-192.png', 'icono-512.png']) assert.equal((await fetch(U + '/ver/' + f)).status, 200)
})
