'use strict'
// Versión web de Pagos Monitor. Los pagos se descifran aquí: el servidor nunca ve la clave ni los datos.
const $ = (id) => document.getElementById(id)
const guardado = (k, d) => { try { return JSON.parse(localStorage.getItem(k)) ?? d } catch { return d } }
const guardar = (k, v) => { try { localStorage.setItem(k, JSON.stringify(v)); return true } catch { return false } }
const el = (tag, clase, texto) => { const e = document.createElement(tag); if (clase) e.className = clase; if (texto != null) e.textContent = texto; return e }

/* ---------- Clave y descifrado (mismo esquema que Cripto.kt) ---------- */
const utf = new TextEncoder()
const deB64 = (s) => Uint8Array.from(atob(s.replace(/-/g, '+').replace(/_/g, '/')), (c) => c.charCodeAt(0))
async function abrirCodigo (codigo) {
  const m = /^PAGOS2-([\w-]{43})@(https?:\/\/[\w.:-]+)$/.exec((codigo || '').trim())
  if (!m) return { error: 'Ese código no es de Pagos Lector. Vuelve a copiarlo o escanéalo.' }
  if (m[2] !== location.origin) return { error: 'Ese código es de otro servidor. Actualiza Pagos Lector y vuelve a intentarlo.' }
  const base = await crypto.subtle.importKey('raw', deB64(m[1]), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign'])
  const derivar = async (uso) => new Uint8Array(await crypto.subtle.sign('HMAC', base, utf.encode(uso)))
  const canal = 'pg' + [...(await derivar('canal')).slice(0, 20)].map((b) => b.toString(16).padStart(2, '0')).join('')
  const clave = await crypto.subtle.importKey('raw', await derivar('cifrado'), 'AES-GCM', false, ['decrypt'])
  return {
    canal,
    descifrar: async (t) => {
      try {
        const b = deB64(t)
        return JSON.parse(new TextDecoder().decode(await crypto.subtle.decrypt({ name: 'AES-GCM', iv: b.slice(0, 12), additionalData: utf.encode(canal) }, clave, b.slice(12))))
      } catch { return null } // no fue creado con nuestra clave
    }
  }
}

/* ---------- Formato ---------- */
const soles = (c) => 'S/ ' + String(Math.floor(c / 100)).replace(/\B(?=(\d{3})+$)/g, ',') + '.' + String(c % 100).padStart(2, '0')
const hablado = (n) => {
  const s = Math.floor(n / 100), c = n % 100, a = s === 1 ? 'un sol' : s + ' soles', b = c === 1 ? 'un céntimo' : c + ' céntimos'
  return !c ? a : !s ? b : a + ' con ' + b
}
const frase = (p) => {
  if (p.tipo === 'prueba') return 'Prueba recibida. La conexión funciona.'
  if (p.tipo === 'oculto') return 'Atención. Llegó un aviso de Yape, pero no se pudo leer. Revisa la aplicación de Yape.'
  const n = (p.nombre || '').replace(/\*/g, '').trim().toLowerCase()
  return 'Yape recibido. ' + hablado(p.centimos) + (op.nombre && n ? ', de ' + n : '') + '.' + (op.codigo && p.codigo ? ' Código ' + [...p.codigo].join(', ') + '.' : '')
}
const hora = (t) => { const d = new Date(t), h = d.getHours(); return `${h % 12 || 12}:${String(d.getMinutes()).padStart(2, '0')} ${h < 12 ? 'am' : 'pm'}` }
const inicioDia = (t) => new Date(t).setHours(0, 0, 0, 0)
const restarDias = (n) => { const d = new Date(); d.setHours(0, 0, 0, 0); d.setDate(d.getDate() - n); return d.getTime() }
const nombreDia = (t) => {
  if (inicioDia(t) === restarDias(0)) return 'Hoy'
  if (inicioDia(t) === restarDias(1)) return 'Ayer'
  const s = new Intl.DateTimeFormat('es-PE', { weekday: 'long', day: 'numeric', month: 'long' }).format(t); return s[0].toUpperCase() + s.slice(1)
}
const hace = (t) => { const s = Math.max(0, (Date.now() - t) / 1000); return s < 60 ? 'hace un momento' : s < 3600 ? `hace ${Math.floor(s / 60)} min` : s < 86400 ? `hace ${Math.floor(s / 3600)} h` : `hace ${Math.floor(s / 86400)} d` }
const plano = (s) => (s || '').toLowerCase().normalize('NFD').replace(/\p{Mn}/gu, '')
const titulo = (p) => p.tipo === 'prueba' ? 'Aviso de prueba' : p.tipo === 'oculto' ? 'Aviso que no se pudo leer' : p.nombre || 'Sin nombre'

/* ---------- Datos ---------- */
const op = { voz: true, nombre: true, codigo: false, repetir: false, pantalla: true, ...guardado('opciones', {}) }
let pagos = guardado('pagos', [])
let vinculo = null, dias = 1, abierto = null, limite = 200
let conexion = 'conectando', conectadoDesde = 0, ultimoContacto = 0
let lector = guardado('lector', { senal: 0, bateria: -1, permiso: true })

/** Une con lo que haya guardado otra pestaña antes de escribir. */
function guardarPagos (cambiado) {
  const m = new Map(guardado('pagos', []).map((p) => [p.id, p]))
  for (const p of pagos) if (!m.has(p.id)) m.set(p.id, p)
  if (cambiado) m.set(cambiado.id, cambiado)
  pagos = [...m.values()].sort((a, b) => b.hora - a.hora).slice(0, 5000)
  // Si el navegador se queda sin espacio, se sueltan los más antiguos.
  for (let n = pagos.length; !guardar('pagos', pagos.slice(0, n)) && n > 50;) n = Math.floor(n * 0.8)
}
const esPago = (p) => p.tipo === 'pago'
function repetidos (l) {
  const visto = new Map(), r = new Set()
  for (const p of [...l].filter((p) => esPago(p) && p.codigo).sort((a, b) => a.hora - b.hora)) {
    const k = [p.nombre, p.centimos, p.codigo].join('|')
    if (visto.has(k) && p.hora - visto.get(k) < 600_000) r.add(p.id)
    visto.set(k, p.hora)
  }
  return r
}

/* ---------- Conexión ---------- */
let corte = null, turno = 0, intentos = 0, espera = 0
async function conectar () {
  const mio = ++turno
  clearTimeout(espera); corte?.abort(); corte = new AbortController()
  if (!vinculo) return
  const v = vinculo, señal = corte.signal, ultimo = guardado('ultimo', 0), inicio = Date.now()
  let bien = false
  if (conexion !== 'conectado') cambiar('conectando')
  try {
    const r = await fetch(`/${v.canal}/flujo?since=${ultimo ? ultimo - 120 : 'all'}`, { signal: señal, cache: 'no-store' })
    if (!r.ok) throw new Error(r.status)
    if (mio !== turno) return
    if (!conectadoDesde || Date.now() - ultimoContacto > 300_000) conectadoDesde = Date.now()
    ultimoContacto = Date.now(); cambiar('conectado')
    const lee = r.body.getReader(), txt = new TextDecoder(); let resto = ''
    for (;;) {
      const { done, value } = await lee.read()
      if (mio !== turno) return
      if (done) break
      ultimoContacto = Date.now()
      const l = (resto + txt.decode(value, { stream: true })).split('\n'); resto = l.pop()
      for (const x of l) if (x) await recibir(x, v)
    }
    bien = true
  } catch { /* se reintenta abajo */ }
  if (mio !== turno) return
  if (Date.now() - inicio > 30_000) intentos = 0
  if (bien && !intentos) { intentos++; return conectar() }
  cambiar('sin')
  espera = setTimeout(conectar, [1, 2, 5, 10, 20, 30][Math.min(intentos++, 5)] * 1000)
}
async function recibir (linea, v) {
  let m; try { m = JSON.parse(linea) } catch { return }
  const o = m.event === 'message' && await v.descifrar(m.message)
  if (!o || v !== vinculo) return
  lector.senal = Math.max(lector.senal, m.time * 1000)
  if (o.tipo === 'latido') { lector.bateria = o.bateria ?? -1; lector.permiso = o.permiso !== false }
  guardar('lector', lector)
  if (o.tipo !== 'latido' && o.id) {
    const nuevo = !pagos.some((p) => p.id === o.id)
    if (nuevo) {
      const p = { id: o.id, tipo: o.tipo, centimos: o.centimos || 0, nombre: o.nombre || null, codigo: o.codigo || null, hora: o.hora, texto: o.texto || '' }
      pagos.push(p); guardarPagos()
      if (Date.now() - p.hora < 600_000) anunciar(p)
    }
    if (m.time > guardado('ultimo', 0)) guardar('ultimo', m.time)
  }
  pintar()
}
const cambiar = (c) => { conexion = c; pintarEstado() }
const callado = () => conexion === 'conectado' && Date.now() - Math.max(lector.senal, conectadoDesde) > 75 * 60_000
const revisar = () => { if (vinculo && Date.now() - ultimoContacto > 45_000 && conexion !== 'conectando') { intentos = 0; conectar() } }
addEventListener('online', () => { intentos = 0; conectar() })
document.addEventListener('visibilitychange', () => { if (!document.hidden) { revisar(); despierta(); pintar() } })
addEventListener('storage', (e) => { if (e.key === 'pagos') { pagos = guardado('pagos', []); pintar() } if (e.key === 'vinculo') location.reload() })

/* ---------- Voz ---------- */
let audio = null, vozLista = false, turnoVoz = !navigator.locks, cola = Promise.resolve()
const vozEs = () => { const l = speechSynthesis.getVoices().filter((v) => /^es/i.test(v.lang)); return ['es-PE', 'es-US', 'es-MX', 'es-419'].map((i) => l.find((v) => v.lang.replace('_', '-') === i)).find(Boolean) || l[0] }
const hayHabla = 'speechSynthesis' in window
if (hayHabla) speechSynthesis.getVoices()
/** Los navegadores solo dejan sonar una página después de que la tocas. */
function activar () {
  audio ??= new (window.AudioContext || window.webkitAudioContext)()
  audio.resume()
  if (hayHabla && !vozLista) speechSynthesis.speak(new SpeechSynthesisUtterance(' '))
  vozLista = true
  // Con varias pestañas abiertas, solo una habla.
  if (navigator.locks && !turnoVoz) navigator.locks.request('voz', () => { turnoVoz = true; return new Promise(() => {}) })
  despierta(); pintarEstado()
}
function campana () {
  const t = audio.currentTime + 0.02
  for (const [f, d] of [[784, 0], [1175, 0.16]]) {
    const o = audio.createOscillator(), g = audio.createGain()
    o.frequency.value = f; g.gain.setValueAtTime(0.0001, t + d); g.gain.exponentialRampToValueAtTime(0.5, t + d + 0.01); g.gain.exponentialRampToValueAtTime(0.0001, t + d + 0.6)
    o.connect(g).connect(audio.destination); o.start(t + d); o.stop(t + d + 0.65)
  }
  return new Promise((r) => setTimeout(r, 700))
}
const hablar = (t) => new Promise((r) => {
  const v = hayHabla && vozEs(); if (!v) return r()
  const u = new SpeechSynthesisUtterance(t); u.voice = v; u.lang = v.lang
  const fin = setTimeout(() => { speechSynthesis.cancel(); r() }, 20_000)
  u.onend = u.onerror = () => { clearTimeout(fin); r() }
  window.dicho = u // evita que el navegador lo descarte antes de terminar
  speechSynthesis.speak(u)
})
const decir = (t) => { cola = cola.then(async () => { await audio.resume(); await campana(); if (t) await hablar(t) }).catch(() => {}) }
function anunciar (p) {
  if (!vozLista || !turnoVoz) return
  const t = op.voz ? frase(p) : null
  decir(t); if (t && op.repetir) decir(t)
}
let bloqueo = null
async function despierta () {
  if (!op.pantalla || !vinculo) { bloqueo?.release(); bloqueo = null; return }
  if (document.hidden || (bloqueo && !bloqueo.released)) return
  try { bloqueo = await navigator.wakeLock?.request('screen') } catch { /* ahorro de batería: el equipo no lo permite */ }
}

/* ---------- Pantallas ---------- */
const mostrar = (id) => { for (const x of ['vincular', 'pagos', 'ajustes']) $(x).hidden = x !== id; scrollTo(0, 0); if (id === 'ajustes') pintarAjustes() }
function pintarEstado () {
  const mal = !lector.permiso || callado()
  $('estado').textContent = conexion === 'conectando' ? 'Conectando…' : conexion === 'sin' ? 'Sin conexión' : mal ? 'Revisa el otro celular' : 'Esperando pagos'
  $('punto').className = conexion === 'conectado' && !mal ? 'bien' : ''
  $('mudo').classList.toggle('off', !op.voz); $('mudo').setAttribute('aria-label', op.voz ? 'Apagar la voz' : 'Encender la voz')
  $('mudo').querySelector('use').setAttribute('href', op.voz ? '#i-voz' : '#i-mudo')
  $('activarVoz').hidden = vozLista || !op.voz
  $('alerta').hidden = !mal
  if (mal) $('alerta').textContent = !lector.permiso ? 'El celular con Yape perdió el permiso para leer avisos. Abre Pagos Lector y actívalo.' : 'El celular con Yape no da señales hace más de una hora. Revisa que esté encendido y con internet.'
}
function fila (p, dobles) {
  const b = el('button', 'pago' + (esPago(p) && !p.listo && Date.now() - p.hora < 180_000 ? ' nuevo' : '')), a = el('span')
  a.append(el('b', '', titulo(p)), el('small', '', hora(p.hora) + (Date.now() - p.hora < 3_600_000 ? ' · ' + hace(p.hora) : '')))
  if (dobles.has(p.id)) a.append(el('small', 'd', 'Posible repetido'))
  if (p.listo) { const r = el('small', 'r'); r.innerHTML = '<svg aria-hidden="true"><use href="#i-ok"/></svg>'; r.append('Revisado'); a.append(r) }
  b.append(a)
  if (esPago(p)) { const m = el('span', 'm'); m.append(el('b', '', soles(p.centimos))); if (p.codigo) m.append(el('small', '', 'Código ' + p.codigo)); b.append(m) }
  b.onclick = () => abrir(p, dobles.has(p.id)); b.dataset.id = p.id
  return b
}
function pintar () {
  pintarEstado()
  const suma = (l) => soles(l.filter(esPago).reduce((a, p) => a + p.centimos, 0)), hoy = pagos.filter((p) => esPago(p) && inicioDia(p.hora) === restarDias(0))
  $('suma').textContent = suma(hoy); $('cuantos').textContent = hoy.length === 1 ? '1 pago' : hoy.length + ' pagos'
  const desde = restarDias(dias - 1), q = plano($('buscar').value.trim()), dobles = repetidos(pagos)
  const l = pagos.filter((p) => p.hora >= desde && (!q || plano(p.nombre).includes(q) || p.codigo === q || plano(soles(p.centimos)).replace(/,/g, '').includes(q))).sort((a, b) => b.hora - a.hora)
  const foco = document.activeElement?.dataset?.id, f = document.createDocumentFragment()
  if (!l.length) {
    const v = el('div', 'vacio'); v.append(el('b', '', q ? 'Ningún pago coincide' : 'Aún no hay pagos'), q ? 'Prueba con otro nombre o amplía los días.' : 'Cuando te yapeen, el pago aparecerá aquí.'); f.append(v)
  }
  let dia = null
  for (const p of l.slice(0, limite)) {
    const d = inicioDia(p.hora)
    if (d !== dia) { dia = d; const h = el('h2', 'dia'); h.append(el('span', '', nombreDia(d)), el('span', '', suma(l.filter((x) => inicioDia(x.hora) === d)))); f.append(h) }
    f.append(fila(p, dobles))
  }
  if (l.length > limite) { const m = el('button', 'b borde', 'Ver más'); m.onclick = () => { limite += 200; pintar() }; f.append(m) }
  $('lista').replaceChildren(f)
  if (foco) $('lista').querySelector(`[data-id="${CSS.escape(foco)}"]`)?.focus({ preventScroll: true })
}
function abrir (p, doble) {
  abierto = p; const c = $('contenido'); c.replaceChildren()
  if (esPago(p)) c.append(el('div', 'monto', soles(p.centimos)))
  c.append(el('div', 'nom', titulo(p)))
  if (p.codigo) { const d = el('div', 'cod', 'Código de seguridad'); d.append(el('b', '', p.codigo), 'Debe ser igual al que muestra el cliente en su Yape.'); c.append(d) }
  if (doble) c.append(el('p', 'error', 'Hay otro pago igual en los minutos anteriores. Compruébalo en la app de Yape.'))
  c.append(el('div', 's', `${nombreDia(p.hora)}, ${hora(p.hora)}`), el('div', 'txt', p.texto))
  $('marcar').textContent = p.listo ? 'Quitar revisado' : 'Marcar como revisado'
  $('detalle').showModal()
}
function pintarAjustes () {
  for (const i of document.querySelectorAll('[data-op]')) { i.checked = op[i.dataset.op]; i.disabled = !op.voz && ['nombre', 'codigo', 'repetir'].includes(i.dataset.op) }
  $('lector').textContent = lector.senal ? `Última señal ${hace(lector.senal)}` + (lector.bateria >= 0 ? ` · Batería ${lector.bateria}%` : '') : 'Todavía no da señales. Envía un aviso de prueba desde Pagos Lector.'
  $('sinVoz').hidden = hayHabla && !!vozEs()
}

/* ---------- Vincular ---------- */
let camara = null
const cerrarCamara = () => { camara?.getTracks().forEach((t) => t.stop()); camara = null; $('camara').hidden = true; $('escanear').textContent = 'Escanear código QR' }
async function usar (codigo) {
  const v = await abrirCodigo(codigo)
  $('error').textContent = v.error || ''
  if (v.error) return false
  cerrarCamara(); $('codigo').value = ''
  guardar('vinculo', codigo.trim()); vinculo = v; mostrar('pagos'); pintar(); activar(); conectar()
  return true
}
$('escanear').onclick = async () => {
  if (camara) return cerrarCamara()
  $('error').textContent = ''
  try { camara = await navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment' } }) } catch {
    $('error').textContent = 'No se pudo abrir la cámara. Dale permiso en el navegador o pega el código de texto.'; return
  }
  $('camara').hidden = false; $('escanear').textContent = 'Cerrar cámara'
  const v = $('video'), esta = camara, lienzo = el('canvas'), g = lienzo.getContext('2d', { willReadFrequently: true })
  v.srcObject = camara; await v.play()
  while (camara === esta) {
    if (v.videoWidth) {
      const e = Math.min(1, 640 / Math.max(v.videoWidth, v.videoHeight)); lienzo.width = v.videoWidth * e; lienzo.height = v.videoHeight * e
      g.drawImage(v, 0, 0, lienzo.width, lienzo.height)
      const q = jsQR(g.getImageData(0, 0, lienzo.width, lienzo.height).data, lienzo.width, lienzo.height, { inversionAttempts: 'dontInvert' })
      if (q?.data && await usar(q.data)) return
    }
    await new Promise((r) => setTimeout(r, 150))
  }
}
$('pegar').onsubmit = (e) => { e.preventDefault(); usar($('codigo').value) }

/* ---------- Botones ---------- */
const poner = (k, v) => { op[k] = v; guardar('opciones', op); pintarEstado() }
for (const [n, t] of [[1, 'Hoy'], [7, '7 días'], [30, '30 días'], [3650, 'Todo']]) {
  const b = el('button', '', t); b.setAttribute('aria-pressed', n === dias)
  b.onclick = () => { dias = n; limite = 200; for (const x of $('filtros').children) x.setAttribute('aria-pressed', x === b); pintar() }
  $('filtros').append(b)
}
$('buscar').oninput = pintar
$('activarVoz').onclick = () => { activar(); decir('Voz activada.') }
$('mudo').onclick = () => { poner('voz', !op.voz); if (op.voz) activar() }
$('abrirAjustes').onclick = () => { history.pushState({ a: 1 }, ''); mostrar('ajustes') }
$('volver').onclick = () => history.back()
addEventListener('popstate', () => { if (vinculo) mostrar('pagos') })
for (const i of document.querySelectorAll('[data-op]')) i.onchange = () => { poner(i.dataset.op, i.checked); if (i.dataset.op === 'voz' && i.checked) activar(); despierta(); pintarAjustes() }
$('probar').onclick = () => { activar(); decir('Yape recibido. 25 soles con 50 céntimos, de Juan Pérez.') }
$('marcar').onclick = () => { const p = { ...abierto, listo: !abierto.listo }; guardarPagos(p); $('detalle').close(); pintar() }
$('cerrar').onclick = () => $('detalle').close()
$('desvincular').onclick = () => $('confirmar').showModal()
$('noDesvincular').onclick = () => $('confirmar').close()
$('siDesvincular').onclick = () => { for (const k of ['vinculo', 'pagos', 'ultimo', 'lector']) localStorage.removeItem(k); location.replace('/ver') }
for (const d of document.querySelectorAll('dialog')) d.addEventListener('click', (e) => { if (e.target === d) d.close() })

/* ---------- Agregar a inicio ---------- */
const esApp = () => navigator.standalone === true || matchMedia('(display-mode: standalone)').matches
const esIphone = /iPhone|iPad|iPod/.test(navigator.userAgent) || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1)
let instalador = null
function pintarInstalar () {
  // En PC solo se ofrece si el navegador sabe hacerlo; en celular siempre hay un camino manual.
  const puede = !esApp() && (instalador || esIphone || /Android/.test(navigator.userAgent))
  for (const b of document.querySelectorAll('[data-instalar]')) b.hidden = !puede
  $('instalar').hidden = !puede || guardado('sinInstalar', false)
}
addEventListener('beforeinstallprompt', (e) => { e.preventDefault(); instalador = e; pintarInstalar() })
addEventListener('appinstalled', () => { instalador = null; guardar('sinInstalar', true); for (const b of document.querySelectorAll('[data-instalar]')) b.hidden = true; $('instalar').hidden = true })
for (const b of document.querySelectorAll('[data-instalar]')) b.onclick = async () => {
  if (instalador) { const i = instalador; instalador = null; await i.prompt(); await i.userChoice; return pintarInstalar() }
  $('listaPasos').replaceChildren(...(esIphone
    ? ['Abre esta página en Safari.', 'Toca el botón Compartir (el cuadrado con una flecha hacia arriba).', 'Elige "Agregar a inicio" y confirma.', 'Abre la app desde su ícono y vincúlala ahí con el QR: el iPhone la trata como un equipo aparte.']
    : ['Abre el menú del navegador (⋮ o ☰).', 'Elige "Agregar a pantalla principal" o "Instalar app".', 'Confirma. Si ya estás vinculado en este navegador, normalmente no tendrás que volver a hacerlo.']).map((t) => el('li', '', t)))
  $('pasos').showModal()
}
$('ahoraNo').onclick = () => { guardar('sinInstalar', true); pintarInstalar() }
$('entendido').onclick = () => $('pasos').close()
pintarInstalar()

setInterval(() => { revisar(); if (!document.hidden && !$('pagos').hidden) pintar(); if (!$('ajustes').hidden) pintarAjustes() }, 10_000)
;(async () => {
  const c = guardado('vinculo', null), v = c && await abrirCodigo(c)
  if (!v || v.error) { mostrar('vincular'); if (v?.error) $('error').textContent = v.error; return }
  vinculo = v; mostrar('pagos'); pintar(); despierta(); conectar()
})()
