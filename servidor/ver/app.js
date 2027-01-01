'use strict'
// Versión web de Pagos Monitor. Los pagos se descifran aquí: el servidor nunca ve la clave ni los datos.
const $ = (id) => document.getElementById(id)
const guardado = (k, d) => { try { return JSON.parse(localStorage.getItem(k)) ?? d } catch { return d } }
const guardar = (k, v) => { try { localStorage.setItem(k, JSON.stringify(v)); return true } catch { return false } }
const olvidar = (...l) => { try { for (const k of l) localStorage.removeItem(k) } catch { /* el navegador no deja guardar: no hay nada que borrar */ } }
/** El segundo toque de un doble toque caería en lo que acaba de aparecer debajo del dedo: se ignora. Uno en otro lugar, o que empieza más tarde, sí vale. */
let cambioEn = -1e9, dedo = [0, 0], donde = dedo, bajo = 0, encima = false, quedo = false, apretado = null, hecho = -1e9, subio = 0, rodoEn = -1e9
const cambio = () => { cambioEn = performance.now(); donde = dedo }
const segundoToque = (e) => bajo - cambioEn < 300 && Math.hypot(e.clientX - donde[0], e.clientY - donde[1]) < 40
const botonEn = (e) => document.elementFromPoint(e.clientX, e.clientY)?.closest('button,.op')
addEventListener('pointerdown', (e) => { bajo = e.timeStamp; encima = true; apretado = e.pointerType === 'mouse' ? null : botonEn(e) }, true)
for (const e of ['pointerup', 'pointercancel']) addEventListener(e, (x) => { encima = false; subio = x.timeStamp; if (quedo) { quedo = false; setTimeout(pintar, 60) } }, true)
addEventListener('click', (e) => {
  if (!e.detail) return // con el teclado no hay dobles toques
  if (bajo < hecho && e.timeStamp - hecho < 700) { e.stopPropagation(); e.preventDefault(); return } // ese toque ya se completó abajo
  if (segundoToque(e) && e.timeStamp - Math.max(subio, cambioEn) < 1_000) { e.stopPropagation(); e.preventDefault() }
  else dedo = [e.clientX, e.clientY]
}, true)
/** Si aprietas más de medio segundo, el celular lo toma como "mantener presionado" y no avisa del toque: el botón se hundiría sin hacer nada. Se completa al soltar. */
addEventListener('pointerup', (e) => {
  const b = apretado; apretado = null
  // Con la lista en movimiento, el dedo solo la frena: no es un toque.
  if (!b || e.timeStamp - bajo < 350 || rodoEn > bajo - 150 || segundoToque(e) || botonEn(e) !== b) return
  const llego = () => clearTimeout(t), t = setTimeout(() => { removeEventListener('click', llego, true); hecho = performance.now(); dedo = [e.clientX, e.clientY]; b.click() }, 100)
  addEventListener('click', llego, { capture: true, once: true })
}, true)
addEventListener('scroll', (e) => { rodoEn = e.timeStamp }, true)
/** Si algo se corriera con el dedo encima, se abriría otro pago o ninguno: se pinta cuando lo levantes. */
const conDedo = () => encima && performance.now() - bajo < 1_500 && (quedo = true)
const el = (tag, clase, t) => { const e = document.createElement(tag); if (clase) e.className = clase; if (t != null) e.textContent = t; return e }
const texto = (n, t) => { if (n.textContent !== t) n.textContent = t }
const pausa = (ms) => new Promise((r) => setTimeout(r, ms))
/** Espera a que algo termine, pero nunca más de [ms]: un sonido que no responde no puede trabar a los demás. */
const conTope = (p, ms) => Promise.race([Promise.resolve(p).catch(() => {}), pausa(ms)])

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
let desfase = 0, marca = 0
/** Hora del servidor: la de este equipo puede estar mal, y entonces un pago nuevo parecería viejo y no sonaría. */
const ahora = () => Date.now() + desfase
function ajustarReloj (r) {
  const d = Date.parse(r.headers.get('date')) - Date.now()
  desfase = Math.abs(d) > 5_000 ? d : 0; marca = Date.now() - performance.now()
}
/** Cambiaron la hora del equipo, o durmió: hay que volver a preguntarla. */
const relojMovido = () => marca && Math.abs(Date.now() - performance.now() - marca) > 5_000
const soles = (c) => 'S/ ' + String(Math.floor(c / 100)).replace(/\B(?=(\d{3})+$)/g, ',') + '.' + String(c % 100).padStart(2, '0')
const hablado = (n) => {
  const s = Math.floor(n / 100), c = n % 100, a = s === 1 ? 'un sol' : s + ' soles', b = c === 1 ? 'un céntimo' : c + ' céntimos'
  return !c ? a : !s ? b : a + ' con ' + b
}
/** Cuánto hace de un pago, aunque el reloj del celular con Yape esté mal: nunca menos de lo que lleva en el servidor. */
const edad = (p) => Math.max(0, ahora() - (p.llego || ahora()), ahora() - p.hora + lector.desfase)
/** Más de 10 minutos: ya no se lee, confundiría con uno recién llegado. */
const reciente = (p) => edad(p) < 600_000
const frase = (p) => {
  const min = Math.floor(edad(p) / 60_000)
  return (min >= 2 ? `Aviso atrasado, de hace ${min} minutos. ` : '') + fraseDe(p)
}
const fraseDe = (p) => {
  if (p.tipo === 'prueba') return 'Prueba recibida. La conexión funciona.'
  if (p.tipo === 'oculto') return 'Atención. Llegó un aviso de Yape, pero no se pudo leer. Revisa la aplicación de Yape.'
  const n = (p.nombre || '').replace(/\*/g, '').trim().toLowerCase()
  return 'Yape recibido. ' + hablado(p.centimos) + (op.nombre && n ? ', de ' + n : '') + '.' + (op.codigo && p.codigo ? ' Código ' + [...p.codigo].join(', ') + '.' : '')
}
/** Siempre en hora de Perú (UTC-5 todo el año), aunque la zona horaria de este equipo esté mal. */
const PERU = 5 * 3_600_000, DIA = 86_400_000
const hora = (t) => { const d = new Date(t - PERU), h = d.getUTCHours(); return `${h % 12 || 12}:${String(d.getUTCMinutes()).padStart(2, '0')} ${h < 12 ? 'am' : 'pm'}` }
const inicioDia = (t) => Math.floor((t - PERU) / DIA) * DIA + PERU
const restarDias = (n) => inicioDia(ahora()) - n * DIA
const nombreDia = (t) => {
  if (inicioDia(t) === restarDias(0)) return 'Hoy'
  if (inicioDia(t) === restarDias(1)) return 'Ayer'
  const s = new Intl.DateTimeFormat('es-PE', { weekday: 'long', day: 'numeric', month: 'long', timeZone: 'America/Lima' }).format(t).replace(',', ''); return s[0].toUpperCase() + s.slice(1)
}
const hace = (t) => { const s = Math.max(0, (ahora() - t) / 1000); return s < 60 ? 'hace un momento' : s < 3600 ? `hace ${Math.floor(s / 60)} min` : s < 86400 ? `hace ${Math.floor(s / 3600)} h` : `hace ${Math.floor(s / 86400)} d` }
const plano = (s) => (s || '').toLowerCase().normalize('NFD').replace(/\p{Mn}/gu, '')
const titulo = (p) => p.tipo === 'prueba' ? 'Aviso de prueba' : p.tipo === 'oculto' ? 'Aviso que no se pudo leer' : p.nombre || 'Sin nombre'

/* ---------- Datos ---------- */
const op = { voz: true, nombre: true, codigo: false, repetir: false, pantalla: true, ...guardado('opciones', {}) }
const leerPagos = () => { const l = guardado('pagos', []); return Array.isArray(l) ? l : [] }
let pagos = leerPagos(), dobles = repetidos(pagos)
/** Lo que esta pestaña ya revisó si debía anunciar. Otra pestaña puede guardar un pago antes, y aun así aquí debe sonar. */
const vistos = new Set(pagos.map((p) => p.id)), recibido = new Map()
/** Los que llegaron cuando su día ya había pasado, hasta que se vean en la lista. */
const deOtroDia = new Set()
let vinculo = null, dias = 1, abierto = null, limite = 200
let conexion = 'conectando', conectadoDesde = 0, ultimoContacto = 0, sinDesde = 0, tic = Date.now()
const lectorNuevo = { senal: 0, latido: 0, pago: 0, bateria: -1, permiso: true, vinculado: true, desfase: 0 }
let lector = { ...lectorNuevo, ...guardado('lector', {}) }, senalFiable = false

/** Une con lo que haya guardado otra pestaña antes de escribir. */
function guardarPagos (cambiado) {
  const m = new Map(leerPagos().map((p) => [p.id, p]))
  for (const p of pagos) if (!m.has(p.id)) m.set(p.id, p)
  if (cambiado) m.set(cambiado.id, cambiado)
  const l = [...m.values()].sort((a, b) => b.hora - a.hora), corte = l.length > 5000 && inicioDia(l[5000].hora)
  // Al llegar al tope se suelta el día más antiguo completo: a medias mostraría un total equivocado.
  pagos = corte && corte !== inicioDia(l[0].hora) ? l.filter((p) => inicioDia(p.hora) > corte) : l.slice(0, 5000); dobles = repetidos(pagos)
  // Si el navegador se queda sin espacio, se sueltan los más antiguos.
  for (let n = pagos.length; !guardar('pagos', pagos.slice(0, n)) && n > 50;) n = Math.floor(n * 0.8)
}
function esPago (p) { return p.tipo === 'pago' }
function repetidos (l) {
  const visto = new Map(), r = new Set()
  for (const p of l.filter((p) => esPago(p) && p.codigo).sort((a, b) => a.hora - b.hora)) {
    const k = [p.nombre, p.centimos, p.codigo].join('|')
    if (visto.has(k) && p.hora - visto.get(k) < 600_000) r.add(p.id)
    visto.set(k, p.hora)
  }
  return r
}

/* ---------- Conexión ---------- */
/** Una página que quedó abierta varios días no se entera sola de que hay una versión nueva. */
const version = /[?&]v=(\w+)/.exec(document.currentScript?.src || '')?.[1]
let corte = null, turno = 0, intentos = 0, espera = 0, desdeIntento = 0, mudas = 0, cortas = 0, yaAbrio = false
/** Hora del servidor al vincular: lo que ya estaba ahí es historial, aunque sea de hace un minuto, y no se anuncia. */
let vinculadoEn = guardado('vinculadoEn', 0)
async function conectar () {
  const mio = ++turno, vigente = () => mio === turno
  clearTimeout(espera); corte?.abort()
  if (!vinculo) return
  const v = vinculo, c = corte = new AbortController(), ultimo = guardado('ultimo', 0)
  // Algunos antivirus de PC retienen la respuesta hasta que termina, y la normal nunca termina: entonces se pregunta cada 5 s.
  const corto = mudas > 1
  let abierta = 0; desdeIntento = Date.now()
  if (conexion !== 'conectado') cambiar('conectando')
  const gracia = setTimeout(() => { if (vigente() && !abierta) cambiar('conectando') }, 4_000)
  const tope = setTimeout(() => c.abort(), [10, 20, 40][intentos % 3] * 1000) // en una red muy lenta, 10 s no alcanzan
  try {
    const r = await fetch(`/${v.canal}/flujo?latido=1&since=${ultimo ? ultimo - 120 : 'all'}${corto ? '&corto=1' : ''}`, { signal: c.signal, cache: 'no-store' })
    if (!r.ok || !r.body) throw new Error(r.status)
    const actual = r.headers.get('x-version'); if (version && actual && actual !== version) $('nueva').hidden = false
    ajustarReloj(r); if (!ultimo && !vinculadoEn) guardar('vinculadoEn', vinculadoEn = ahora())
    const lee = r.body.getReader(), txt = new TextDecoder(); let resto = ''
    for (;;) {
      const { done, value } = await lee.read()
      if (!vigente()) return
      if (done) break
      clearTimeout(tope); if (!corto) mudas = cortas = 0
      // Las reconexiones breves no cuentan: si no, nunca se notaría que el otro celular está callado.
      if (!conectadoDesde || Date.now() - ultimoContacto > 300_000) conectadoDesde = ahora()
      ultimoContacto = Date.now()
      const l = (resto + txt.decode(value, { stream: true })).split('\n'); resto = l.pop()
      yaAbrio ||= performance.now() > 60_000 // se abrió sin internet y lleva rato esperando: lo que llega ahora sí es "con retraso"
      await recibir(l.filter(Boolean), v)
      if (!vigente()) return
      if (!abierta) abierta = Date.now()
      if (conexion !== 'conectado') cambiar('conectado')
      yaAbrio ||= alDia() // lo pendiente puede llegar en varios trozos: mientras tanto, no es "con retraso"
    }
    if (corto && abierta && vigente()) {
      intentos = 0
      if (!cortas++) { mudas = 1; return conectar() } // quizá solo había mala señal: se prueba una vez más la normal
      espera = setTimeout(conectar, 5_000); return
    }
  } catch { /* se reintenta abajo */ } finally { clearTimeout(tope); clearTimeout(gracia) }
  if (!vigente()) return
  if (!abierta) mudas++
  // El servidor renueva cada conexión a los 14 min. Si venía bien, se retoma al instante y sin alarmar.
  if (abierta && Date.now() - abierta > 5_000) { intentos = 0; return conectar() }
  cambiar('sin')
  espera = setTimeout(conectar, [1, 2, 5, 10, 20, 30][Math.min(intentos++, 5)] * 1000)
}
/** Guarda y dibuja una sola vez por bloque: la primera carga puede traer cientos de pagos. */
async function recibir (lineas, v) {
  const nuevos = []; let ultimo = guardado('ultimo', 0), hubo = false
  for (const x of lineas) {
    let m; try { m = JSON.parse(x) } catch { continue }
    const o = m.event === 'message' && await v.descifrar(m.message)
    if (v !== vinculo) return
    if (!o) continue
    hubo = true; lector.senal = Math.max(lector.senal, m.time * 1000)
    if (o.tipo === 'latido') {
      senalFiable = true; alDiaEn = 0
      if (m.time < lector.latido) continue // el servidor repite el último en cada conexión
      const d = (o.hora || m.time * 1000) - m.time * 1000
      Object.assign(lector, { latido: m.time, bateria: o.bateria ?? -1, permiso: o.permiso !== false, vinculado: o.vinculado !== false, desfase: Math.abs(d) > 60_000 ? d : 0 }); continue
    }
    if (!o.id) continue
    ultimo = Math.max(ultimo, m.time); if (o.tipo === 'pago') lector.pago = Math.max(lector.pago, m.time)
    if (pagos.some((p) => p.id === o.id)) continue
    nuevos.push({ id: o.id, tipo: o.tipo, centimos: o.centimos || 0, nombre: o.nombre || null, codigo: o.codigo || null, hora: o.hora || m.time * 1000, llego: m.time * 1000, texto: o.texto || '' })
  }
  if (!hubo) return
  if (nuevos.length) { pagos = pagos.concat(nuevos); guardarPagos() }
  // Primero se guarda y después se avanza el marcador: si algo falla, el pago se vuelve a pedir.
  guardar('ultimo', ultimo); guardar('lector', lector); avisarNuevos(); pintar()
}
/** Anuncia lo que falta, del más antiguo al más nuevo, lo haya recibido esta pestaña o lo haya guardado otra. */
function avisarNuevos () {
  for (const p of pagos.filter((p) => !vistos.has(p.id)).reverse()) {
    vistos.add(p.id)
    if (p.llego < vinculadoEn - 2_000) continue // ya estaba antes de vincular: no es nuevo
    recibido.set(p.id, Date.now()); if (p.tipo !== 'prueba' && p.hora < restarDias(0)) deOtroDia.add(p.id)
    if (reciente(p)) anunciar(p); else if (yaAbrio && p.tipo !== 'prueba') anunciarTarde()
  }
}
/** La señal del otro celular llega al final de lo pendiente. Recién conectado o recién despierto todavía viene en camino: se la espera antes de alarmar. */
let alDiaEn = Infinity
const alDia = () => conexion === 'conectado' && performance.now() > alDiaEn && Date.now() - ultimoContacto < 60_000
function cambiar (c) {
  alDiaEn = c === 'conectado' ? Math.min(alDiaEn, performance.now() + 10_000) : Infinity
  conexion = c; sinDesde = c === 'conectado' ? 0 : sinDesde || Date.now(); pintarEstado()
}
const callado = () => alDia() && ahora() - (senalFiable ? lector.senal : Math.max(lector.senal, conectadoDesde)) > 75 * 60_000
/** Despierta una conexión que quedó muerta: el equipo durmió, cambió de red o el navegador pausó la página. */
function revisar (silencio = 45_000) {
  if (!vinculo) return
  if (conexion === 'conectado' && relojMovido()) { cambiar('conectando'); return conectar() }
  if (Date.now() - (conexion === 'conectado' ? ultimoContacto : desdeIntento) < silencio) return
  intentos = 0; cambiar('conectando'); conectar()
}
function alVolver () {
  if (document.hidden) return
  if (conexion === 'sin') { intentos = 0; conectar() } else revisar(25_000)
  // En iPhone, al volver a la página el sonido puede quedar mudo aunque diga que funciona.
  if (esIphone && audio) conTope(audio.suspend(), 500).then(() => audio.resume()).catch(() => {})
  if (suena()) pedirTurno() // la voz sale de la ventana que estás mirando
  despierta(); pintar()
}
document.addEventListener('visibilitychange', alVolver)
// Con "Atrás", el navegador puede devolver la página tal como estaba, incluso una que ya se desvinculó: se carga de nuevo.
addEventListener('pageshow', (e) => e.persisted ? location.reload() : alVolver())
addEventListener('online', () => { intentos = 0; conectar() })
addEventListener('offline', () => { if (vinculo) cambiar('sin') })
addEventListener('storage', (e) => {
  if (e.key === 'vinculo' || e.key === null) { vinculo = null; turno++; corte?.abort(); location.reload() }
  if (e.key === 'pagos') { pagos = leerPagos(); dobles = repetidos(pagos); avisarNuevos(); pintar() }
  if (e.key === 'opciones') { const voz = op.voz; Object.assign(op, guardado('opciones', {})); if (voz && !op.voz) callar(); despierta(); pintarEstado(); pintarAjustes() }
})

/* ---------- Voz ---------- */
const esIphone = /iPhone|iPad|iPod/.test(navigator.userAgent) || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1)
const hayHabla = 'speechSynthesis' in window
let audio = null, trabadoEn = 0, hablaLista = false, sinHabla = false, turnoVoz = !navigator.locks, peticion = 0, tanda = 0, enCola = 0, tarde = 0, cola = Promise.resolve()
const suena = () => audio?.state === 'running', vozSuena = () => op.voz && suena() && turnoVoz
/** Las voces en español. Primero las del propio equipo: responden al instante y el nombre del cliente no sale a internet. Luego, español de América. */
function vocesEs () {
  const zonas = ['es-PE', 'es-US', 'es-MX', 'es-419'], zona = (v) => zonas.indexOf(v.lang.replace('_', '-'))
  const nota = (v) => (v.localService ? 0 : 100) + (zona(v) < 0 ? 9 : zona(v))
  return speechSynthesis.getVoices().filter((v) => /^es/i.test(v.lang)).sort((a, b) => nota(a) - nota(b))
}
if (hayHabla) { speechSynthesis.getVoices(); speechSynthesis.addEventListener?.('voiceschanged', () => pintarAjustes()) }

/** Los navegadores solo dejan sonar una página después de que la tocas: en iPhone, debe llamarse dentro del toque. */
function activar (toque = true) {
  try {
    // En iPhone, sin esto el interruptor de silencio también apaga los avisos.
    if (navigator.audioSession) navigator.audioSession.type = 'playback'
    if (suena()) trabadoEn = 0
    else if (audio && toque) {
      // Un toque anterior no logró reanudarlo: se cambia por uno nuevo.
      if (trabadoEn && performance.now() - trabadoEn > 1_000) { audio.onstatechange = null; audio.close().catch(() => {}); audio = null; trabadoEn = 0 } else trabadoEn ||= performance.now()
    }
    if (!audio) {
      audio = new (window.AudioContext || window.webkitAudioContext)()
      audio.onstatechange = () => { if (suena() && !document.hidden) pedirTurno(); pintarEstado() }
    }
    audio.resume().catch(() => {})
  } catch { /* navegador sin este audio: queda la voz */ }
  if (toque && esIphone && hayHabla && !hablaLista) { const u = new SpeechSynthesisUtterance(' '); u.volume = 0; u.onstart = u.onend = () => { hablaLista = true }; speechSynthesis.speak(u) }
  pedirTurno(toque); despierta(); pintarEstado()
}
// Cualquier toque en la página deja lista la voz; el botón "Activar voz" queda para quien solo la mira.
document.addEventListener('click', () => { if (vinculo) suena() && (hablaLista || !esIphone) ? (pedirTurno(), despierta()) : activar() }, true)
/** Con varias pestañas abiertas habla una sola: la última que tocaste. Si se cierra, sigue otra. */
function pedirTurno (quitar = true) {
  if (!navigator.locks) return
  const mia = ++peticion; let dado = false
  navigator.locks.request('voz', quitar ? { steal: true } : {}, () => {
    if (mia !== peticion) return
    dado = turnoVoz = true; pintarEstado(); return new Promise(() => {})
  }).catch(() => {
    if (mia !== peticion) return
    if (!dado) { turnoVoz = true; return } // el navegador no reparte turnos: mejor dos voces que ninguna
    turnoVoz = false; pintarEstado(); pedirTurno(false) // otra ventana lo tomó: a la fila, por si la cierran
  })
}
function campana () {
  return new Promise((listo) => {
    const t = audio.currentTime + 0.01
    for (const [f, d] of [[784, 0], [1175, 0.16]]) {
      const o = audio.createOscillator(), g = audio.createGain()
      o.frequency.value = f; g.gain.setValueAtTime(0.0001, t + d); g.gain.exponentialRampToValueAtTime(0.5, t + d + 0.01); g.gain.exponentialRampToValueAtTime(0.0001, t + d + 0.55)
      o.connect(g).connect(audio.destination); o.start(t + d); o.stop(t + d + 0.55); o.onended = d ? listo : null
    }
    setTimeout(listo, 1_500)
  })
}
/** Una frase. Resuelve 'bien', 'prohibida' (falta tocar la página) o 'trabada' (el motor de voz no responde). */
const pronunciar = (t, v, plazo) => new Promise((listo) => {
  const u = new SpeechSynthesisUtterance(t), fin = (r) => { clearTimeout(tope); listo(r) }
  // Las voces por internet a veces suenan sin avisar que empezaron: a esas se les deja decir la frase entera.
  let tope = v && !v.localService ? setTimeout(fin, 6_000 + t.length * 100, 'bien') : setTimeout(fin, plazo, 'trabada')
  if (v) u.voice = v
  u.lang = v ? v.lang.replace('_', '-') : esIphone ? 'es-MX' : 'es-US'
  u.onstart = () => { clearTimeout(tope); tope = setTimeout(() => { speechSynthesis.cancel(); fin('bien') }, 5_000 + t.length * 150) }
  u.onend = () => fin('bien')
  u.onerror = (e) => fin(e.error === 'not-allowed' ? 'prohibida' : 'trabada')
  window.dicho = u // evita que el navegador lo descarte antes de terminar
  if (speechSynthesis.paused) speechSynthesis.resume()
  speechSynthesis.speak(u)
})
async function hablar (t) {
  const esta = tanda
  if (sinEspanol()) return false
  // Con la lista vacía el navegador aún no cargó sus voces, pero ya puede hablar si se le dice el idioma.
  // En iPhone no se fija la voz: la que el sistema usa por defecto es mejor que la primera de la lista.
  const voces = vocesEs(), elegidas = esIphone ? [null, voces[0]] : [voces[0], voces[1] || voces[0]]
  // En PC el motor de voz es uno solo para todas las ventanas: otra puede estar terminando su frase, y cortarla anularía las dos.
  const turnos = esIphone ? null : await conTope(navigator.locks?.query?.(), 500), yo = turnos?.held?.find((x) => x.name === 'voz')?.clientId
  const otra = turnos?.pending?.some((x) => x.name === 'voz' && x.clientId !== yo)
  if (esta !== tanda) return true
  for (const v of elegidas) {
    const r = await pronunciar(t, v, otra ? 20_000 : 4_000)
    if (r === 'bien') hablaLista = true
    if (esta !== tanda) return true // la silenciaron a propósito
    if (r !== 'trabada') { sinHabla = false; return r === 'bien' }
    speechSynthesis.cancel(); await pausa(300)
  }
  sinHabla = suena(); return false // antes del primer toque es normal que no hable
}
/** Un aviso a la vez. [texto] se pide justo antes de sonar: null = solo la campana, false = ya no viene al caso. Devuelve lo que se oyó: 'voz', 'campana' o ''. */
function decir (texto) {
  const esta = tanda; enCola++
  return (cola = cola.then(async () => {
    const t = esta === tanda && texto()
    if (t === false) return ''
    if (!suena()) await conTope(audio?.resume(), 1_000)
    const campanazo = suena(); if (campanazo) await campana()
    return t && esta === tanda && await hablar(t) ? 'voz' : campanazo ? 'campana' : ''
  }).catch(() => '').finally(() => { enCola--; pintarEstado() }))
}
function anunciar (p) {
  if (!turnoVoz || !audio) return
  // Si cumplió los 10 minutos esperando su turno (el equipo se durmió), va con los atrasados: se cuenta sin hacer esperar a los nuevos.
  decir(() => { if (reciente(p)) return op.voz ? frase(p) : null; if (p.tipo !== 'prueba') anunciarTarde(); return false })
  // La repetición se omite si ya espera otro pago: si no, en hora punta los avisos se irían atrasando.
  if (op.voz && op.repetir) decir(() => enCola === 1 && op.voz && reciente(p) && frase(p))
}
/** Estuvo sin internet o dormida: los de hace más de 10 minutos se anuncian juntos, sin leer cada uno. */
function anunciarTarde () {
  if (!turnoVoz || !audio || tarde++) return
  decir(() => { const n = tarde; tarde = 0; return !op.voz ? null : n === 1 ? 'Un pago llegó con retraso. Míralo en la lista.' : n + ' pagos llegaron con retraso. Míralos en la lista.' })
}
/** Corta la frase que está sonando y las que esperan. */
function callar () { tanda++; tarde = 0; if (hayHabla) speechSynthesis.cancel() }
/** Mientras suena, el botón lo dice y no acepta otro toque: así se ve que respondió y las voces no se acumulan. */
async function sonarCon (b, t) {
  if (b.getAttribute('aria-busy') === 'true') return
  const aviso = $('sinSonido'), esta = tanda
  b.setAttribute('aria-busy', 'true'); b.textContent = 'Sonando…'; aviso.hidden = true
  activar(); const r = await decir(() => t)
  b.removeAttribute('aria-busy'); pintarAjustes()
  texto(aviso, r ? 'Sonó la campana, pero este equipo no leyó en voz alta. Toca otra vez "Probar voz"; si sigue igual, cierra y vuelve a abrir el navegador.' : 'No se pudo reproducir el sonido. Sube el volumen y toca otra vez "Probar voz".')
  aviso.hidden = r === 'voz' || esta !== tanda || (r && (!t || !$('sinVoz').hidden))
}
let bloqueo = null, pidiendoPantalla = false
async function despierta () {
  if (!op.pantalla || !vinculo) { bloqueo?.release().catch(() => {}); bloqueo = null; return }
  if (document.hidden || pidiendoPantalla || (bloqueo && !bloqueo.released)) return
  pidiendoPantalla = true
  try { bloqueo = await navigator.wakeLock?.request('screen') } catch { /* ahorro de batería: el equipo no lo permite */ }
  pidiendoPantalla = false; pintarAjustes()
  if (!op.pantalla || !vinculo) despierta() // lo apagaron mientras tanto
}

/* ---------- Pantallas ---------- */
const mostrar = (id) => { $('cargando').hidden = true; for (const x of ['vincular', 'pagos', 'ajustes']) $(x).hidden = x !== id; scrollTo(0, 0); if (id === 'ajustes') pintarAjustes() }
/** Lo que puede impedir enterarse de un pago, en palabras simples; '' = todo bien. Con [tic] atrasado, el equipo acaba de despertar: ese rato no cuenta. */
const problemaDeConexion = () => sinDesde && Date.now() - sinDesde > 300_000 && Date.now() - tic < 90_000 ? 'Este equipo no logra conectarse hace más de 5 minutos. Revisa su internet; si otras páginas sí abren, el problema es del servidor. Los pagos aparecerán al volver.'
  : !lector.vinculado ? 'En Pagos Lector crearon un código nuevo. Para seguir recibiendo pagos, ve a Ajustes y toca "Vincular otro celular".'
    : !lector.permiso && lector.pago <= lector.latido ? 'El celular con Yape no puede leer los avisos. Abre Pagos Lector en ese celular y activa el permiso.'
      : callado() ? 'El celular con Yape no da señales hace más de una hora. Revisa que esté encendido y con internet. Si ahí reinstalaste Pagos Lector, vuelve a vincular.'
        : Math.abs(lector.desfase) > 300_000 ? 'La fecha o la hora del celular con Yape está mal. Corrígela en los ajustes de ese celular.' : ''
const problemaDelEquipo = () => Math.abs(desfase) > 300_000 ? 'La fecha o la hora de este equipo está mal. Corrígela en sus ajustes.'
  : op.voz && sinEspanol() ? 'Este equipo no tiene una voz en español: solo sonará la campana.'
    : op.voz && sinHabla ? 'La voz de este equipo no responde: por ahora solo suena la campana. Cierra y vuelve a abrir el navegador.'
      : sinGuardar ? 'Este navegador no permite guardar datos: tendrás que vincular cada vez que abras la página.' : ''
let sinGuardar = false, avisado = ''
/** La lista vacía solo significa que el navegador todavía no cargó sus voces. */
const sinEspanol = () => !hayHabla || (!vocesEs().length && speechSynthesis.getVoices().length > 0)
function pintarEstado () {
  if (conDedo()) return
  const grave = problemaDeConexion(), aviso = grave || problemaDelEquipo()
  texto($('estado'), conexion === 'conectando' ? 'Conectando…' : conexion === 'sin' ? 'Sin conexión' : aviso ? 'Hay algo que revisar' : 'Esperando pagos')
  $('punto').className = conexion === 'conectado' && !aviso ? 'bien' : ''
  $('mudo').classList.toggle('off', !op.voz); $('mudo').setAttribute('aria-label', vozSuena() ? 'Apagar la voz' : 'Encender la voz')
  $('mudo').querySelector('use').setAttribute('href', vozSuena() ? '#i-voz' : '#i-mudo')
  $('activarVoz').hidden = suena() && turnoVoz
  texto($('activarVoz'), !suena() ? 'Sin sonido. Toca para activarlo' : 'La voz suena en otra ventana. Usarla aquí')
  $('alerta').hidden = !aviso; texto($('alerta'), aviso)
  // Quien confía en la voz no mira la pantalla: el problema también se dice, una sola vez.
  if (!grave && alDia()) avisado = ''
  else if (grave && grave !== avisado && suena() && turnoVoz) { avisado = grave; decir(() => op.voz ? 'Atención. ' + grave.split('. ')[0] + '.' : null) }
}
/** Deja en la lista estas piezas sin tocar las que siguen igual: si se reemplazaran, un toque a medias se perdería. */
const puestas = new Map()
function colocar (piezas) {
  const claves = new Set(piezas.map((p) => p.clave)), lista = $('lista')
  for (const [k, n] of puestas) if (!claves.has(k)) { n.remove(); puestas.delete(k) }
  let sigue = lista.firstChild
  for (const { clave, crear, vestir } of piezas) {
    let n = puestas.get(clave); if (!n) puestas.set(clave, n = crear())
    vestir?.(n)
    if (n === sigue) sigue = n.nextSibling; else lista.insertBefore(n, sigue)
  }
}
function vestirPago (b, p) {
  const firma = `${!!p.listo} ${dobles.has(p.id)}`
  if (b.firma !== firma) {
    b.firma = firma; b.cuando = el('small')
    const a = el('span'); a.append(el('b', '', titulo(p)))
    if (p.tipo === 'oculto') a.append(el('span', 'crudo', p.texto))
    a.append(b.cuando)
    if (dobles.has(p.id)) a.append(el('small', 'd', 'Posible repetido'))
    if (p.listo) { const r = el('small', 'r'); r.innerHTML = '<svg aria-hidden="true"><use href="#i-ok"/></svg>'; r.append('Revisado'); a.append(r) }
    b.replaceChildren(a)
    if (esPago(p)) { const m = el('span', 'm'); m.append(el('b', '', soles(p.centimos))); if (p.codigo) m.append(el('small', '', 'Código ' + p.codigo)); b.append(m) }
  }
  texto(b.cuando, hora(p.hora) + (ahora() - p.hora < 3_600_000 ? ' · ' + hace(p.hora) : ''))
  b.classList.toggle('nuevo', !p.listo && esNuevo(p))
}
/** Llegó en los últimos 3 minutos, aunque el pago sea de antes. */
const esNuevo = (p) => esPago(p) && (edad(p) < 180_000 || recibido.get(p.id) > Date.now() - 180_000)
function pintar () {
  if (conDedo()) return
  pintarEstado()
  const esteDia = restarDias(0), hoy = pagos.filter((p) => esPago(p) && inicioDia(p.hora) === esteDia)
  texto($('suma'), soles(hoy.reduce((a, p) => a + p.centimos, 0))); texto($('cuantos'), hoy.length === 1 ? '1 pago' : hoy.length + ' pagos')
  const desde = restarDias(dias - 1), q = plano($('buscar').value.trim()).replace(/\s+/g, ' ').replace(/^cod(igo|\.)? ?(?=\d)/, '')
  // Como se ve ("S/ 1,250.50"), sin comas o con coma decimal ("25,50").
  const monto = q.replace(/\s/g, '').replace(/,(?=\d{3})/g, '').replace(',', '.')
  const l = pagos.filter((p) => p.hora >= desde && (!q || plano(p.tipo === 'oculto' ? p.texto : p.nombre).includes(q) || p.codigo === q || (monto && esPago(p) && plano(soles(p.centimos)).replace(/[,\s]/g, '').includes(monto))))
  const sumas = new Map(); for (const p of l) sumas.set(inicioDia(p.hora), (sumas.get(inicioDia(p.hora)) || 0) + (esPago(p) ? p.centimos : 0))
  const piezas = []; let dia = null
  if (q && pagos.some((p) => esNuevo(p) && !l.includes(p))) piezas.push({ clave: 'otros', crear: () => { const b = el('button', 'b borde', 'Llegó un pago nuevo. Quitar la búsqueda'); b.onclick = () => { $('buscar').value = ''; pintar(); cambio() }; return b } })
  // La lista abre en "Hoy": sin esto, los que llegaron tarde y son de ayer parecerían perdidos.
  // Se dibuja hasta el último de ellos, aunque haya más de 200 antes: si no, se daría por visto sin estar en la lista.
  l.forEach((p, i) => { if (deOtroDia.delete(p.id)) limite = Math.max(limite, i + 1) })
  const antes = q ? 0 : pagos.filter((p) => deOtroDia.has(p.id) && !p.listo).length
  if (antes) piezas.push({ clave: 'antes', crear: () => { const b = el('button', 'b borde'); b.onclick = () => { const p = pagos.find((p) => deOtroDia.has(p.id) && !p.listo); $('filtros').children[dias < 7 ? 1 : 3].click(); puestas.get(p?.id)?.scrollIntoView({ block: 'center' }); cambio() }; return b }, vestir: (b) => texto(b, antes === 1 ? 'Llegó un pago de otro día. Verlo' : `Llegaron ${antes} pagos de otros días. Verlos`) })
  if (!l.length) piezas.push({ clave: 'vacio', crear: () => el('div', 'vacio'), vestir: (n) => n.replaceChildren(el('b', '', q ? 'Ningún pago coincide' : dias === 1 ? 'Hoy aún no hay pagos' : 'Aún no hay pagos'), q ? 'Prueba con otro nombre o amplía los días.' : 'Cuando te yapeen, el pago aparecerá aquí.') })
  for (const p of l.slice(0, limite)) {
    const d = inicioDia(p.hora)
    if (d !== dia) {
      dia = d; piezas.push({ clave: 'dia' + d, crear: () => { const h = el('h2', 'dia'); h.append(el('span'), el('span')); return h }, vestir: (h) => { texto(h.firstChild, nombreDia(d)); texto(h.lastChild, soles(sumas.get(d))) } })
    }
    piezas.push({ clave: p.id, crear: () => { const b = el('button', 'pago'); b.onclick = () => abrir(p.id); return b }, vestir: (b) => vestirPago(b, p) })
  }
  if (l.length > limite) piezas.push({ clave: 'mas', crear: () => { const m = el('button', 'b borde', 'Ver más'); m.onclick = () => { limite += 200; pintar(); cambio() }; return m } })
  colocar(piezas)
}
function abrir (id) {
  const p = pagos.find((x) => x.id === id), c = $('contenido'); if (!p) return
  abierto = id; c.replaceChildren()
  if (esPago(p)) c.append(el('div', 'monto', soles(p.centimos)))
  c.append(el('div', 'nom', titulo(p)))
  if (p.codigo) { const d = el('div', 'cod', 'Código de seguridad'); d.append(el('b', '', p.codigo), 'Debe ser igual al que muestra el cliente en su Yape.'); c.append(d) }
  if (dobles.has(id)) c.append(el('p', 'error', 'Hay otro pago igual en los minutos anteriores. Compruébalo en la app de Yape.'))
  c.append(el('div', 's', `${nombreDia(p.hora)}, ${hora(p.hora)}`), el('div', 'txt', p.texto))
  $('marcar').textContent = p.listo ? 'Quitar revisado' : 'Marcar como revisado'
  $('detalle').showModal(); cambio()
}
function pintarAjustes () {
  for (const i of document.querySelectorAll('[data-op]')) { i.checked = op[i.dataset.op]; i.disabled = !op.voz && ['nombre', 'codigo', 'repetir'].includes(i.dataset.op) }
  texto($('lector'), lector.senal ? `Última señal ${hace(lector.senal)}` + (lector.bateria >= 0 ? ` · Batería ${lector.bateria}%` : '') : 'Todavía no da señales. Envía un aviso de prueba desde Pagos Lector.')
  $('sinVoz').hidden = !sinEspanol()
  if ($('probar').getAttribute('aria-busy') !== 'true') texto($('probar'), op.voz ? 'Probar voz' : 'Probar campana')
  $('silencio').hidden = !esIphone
  $('sinPantalla').hidden = !op.pantalla || esIphone || pidiendoPantalla || !!(bloqueo && !bloqueo.released)
}

/* ---------- Vincular ---------- */
let camara = null, abriendo = false
const botonCamara = (t) => { $('escanear').textContent = t }
const cerrarCamara = () => { camara?.getTracks().forEach((t) => t.stop()); camara = null; $('camara').hidden = true; botonCamara('Escanear código QR') }
/** El lector de QR pesa más que todo lo demás junto: se baja solo si hay que vincular. */
let lectorQR = null
const cargarLector = () => lectorQR ||= window.jsQR ? Promise.resolve() : new Promise((bien, mal) => {
  const s = el('script'), no = () => { clearTimeout(tope); s.remove(); lectorQR = null; mal(new Error('jsqr')) }, tope = setTimeout(no, 15_000)
  s.src = '/ver/jsqr.js'; s.onload = () => { clearTimeout(tope); bien() }; s.onerror = no; document.head.append(s)
})
async function usar (codigo) {
  const v = await abrirCodigo(codigo)
  $('error').textContent = v.error || ''
  if (v.error) return false
  cerrarCamara(); $('codigo').value = ''
  // Otro celular: su historial se pide completo.
  if (guardado('vinculo', null) !== codigo.trim()) { olvidar('ultimo', 'lector', 'vinculadoEn'); vinculadoEn = 0 }
  lector = { ...lectorNuevo }; senalFiable = false; conectadoDesde = 0
  sinGuardar = !guardar('vinculo', codigo.trim()); navigator.storage?.persist?.().catch(() => {})
  vinculo = v; mostrar('pagos'); pintar(); activar(); conectar()
  return true
}
$('escanear').onclick = async () => {
  if (abriendo) return
  if (camara) return cerrarCamara()
  abriendo = true; $('error').textContent = ''; botonCamara('Abriendo la cámara…'); activar()
  try {
    camara = await navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment', width: { ideal: 1280 }, height: { ideal: 720 } } })
    await cargarLector()
  } catch (e) {
    cerrarCamara(); abriendo = false
    $('error').textContent = e.message === 'jsqr' ? 'No se pudo cargar el lector de QR. Revisa tu internet y vuelve a intentarlo.' : 'No se pudo abrir la cámara. Dale permiso en el navegador o pega el código de texto.'
    return
  }
  abriendo = false
  if (vinculo) return cerrarCamara() // mientras abría, lo vincularon pegando el código
  $('camara').hidden = false; botonCamara('Cerrar cámara'); cambio()
  const v = $('video'), esta = camara, lienzo = el('canvas'), g = lienzo.getContext('2d', { willReadFrequently: true })
  esta.getTracks()[0].onended = () => { if (camara === esta) cerrarCamara() }
  v.srcObject = esta; v.play().catch(() => {})
  while (camara === esta) {
    if (v.videoWidth) {
      const e = Math.min(1, 640 / Math.max(v.videoWidth, v.videoHeight)); lienzo.width = v.videoWidth * e; lienzo.height = v.videoHeight * e
      g.drawImage(v, 0, 0, lienzo.width, lienzo.height)
      const q = jsQR(g.getImageData(0, 0, lienzo.width, lienzo.height).data, lienzo.width, lienzo.height, { inversionAttempts: 'dontInvert' })
      if (q?.data && await usar(q.data)) return
    }
    await pausa(150)
  }
}
$('pegar').onsubmit = (e) => { e.preventDefault(); activar(); usar($('codigo').value) }

/* ---------- Botones ---------- */
const poner = (k, v) => { op[k] = v; guardar('opciones', op); pintarEstado() }
for (const [n, t] of [[1, 'Hoy'], [7, '7 días'], [30, '30 días'], [3650, 'Todo']]) {
  const b = el('button', '', t); b.setAttribute('aria-pressed', n === dias)
  b.onclick = () => { dias = n; limite = 200; for (const x of $('filtros').children) x.setAttribute('aria-pressed', x === b); pintar(); cambio() }
  $('filtros').append(b)
}
$('buscar').oninput = () => { limite = 200; pintar() }
$('nueva').onclick = () => location.reload()
$('activarVoz').onclick = () => { activar(); cambio(); decir(() => op.voz ? 'Voz activada.' : null) }
// Si se ve mudo porque el navegador aún no lo deja sonar, tocarlo lo activa: no cambia lo que elegiste.
$('mudo').onclick = () => { if (!op.voz || vozSuena()) poner('voz', !op.voz); op.voz ? activar() : callar() }
$('abrirAjustes').onclick = () => { history.pushState({ ajustes: true }, ''); mostrar('ajustes') }
$('volver').onclick = () => { if ($('ajustes').hidden) return; mostrar('pagos'); cambio(); if (history.state?.ajustes) history.back() }
const pantallaActual = () => history.state?.ajustes ? 'ajustes' : 'pagos'
addEventListener('popstate', () => { if (vinculo) mostrar(pantallaActual()) })
for (const i of document.querySelectorAll('[data-op]')) i.onchange = () => { poner(i.dataset.op, i.checked); if (i.dataset.op === 'voz') i.checked ? activar() : callar(); despierta(); pintarAjustes() }
// Suena igual que sonará un pago con las opciones elegidas.
$('probar').onclick = () => sonarCon($('probar'), op.voz ? 'Prueba de voz. ' + fraseDe({ tipo: 'pago', centimos: 2550, nombre: 'Juan Pérez', codigo: '427' }) : null)
$('marcar').onclick = () => { const p = pagos.find((x) => x.id === abierto); if (p) guardarPagos({ ...p, listo: !p.listo }); $('detalle').close(); pintar() }
$('cerrar').onclick = () => $('detalle').close()
$('desvincular').onclick = () => { $('confirmar').showModal(); cambio() }
$('noDesvincular').onclick = () => $('confirmar').close()
const soltar = (...claves) => { vinculo = null; turno++; corte?.abort(); olvidar(...claves); location.replace('/ver') }
$('siVincular').onclick = () => soltar('vinculo', 'ultimo', 'lector', 'vinculadoEn')
$('siDesvincular').onclick = () => soltar('vinculo', 'ultimo', 'lector', 'vinculadoEn', 'pagos')
// Solo se cierra al tocar fuera: el borde interior y los huecos entre botones también cuentan como "dialog".
for (const d of document.querySelectorAll('dialog')) { d.addEventListener('close', cambio); d.addEventListener('click', (e) => {
  const r = d.getBoundingClientRect()
  if (e.target === d && (e.clientY < r.top || e.clientY > r.bottom || e.clientX < r.left || e.clientX > r.right)) d.close()
}) }
// Los navegadores tardan una décima en mostrar un botón presionado, y un toque corto ni se nota: aquí se hunde en cuanto lo tocas.
const levantar = () => { for (const b of document.querySelectorAll('.toca')) b.classList.remove('toca') }
document.addEventListener('pointerdown', (e) => { levantar(); e.target.closest?.('.b,.ic,.filtros button')?.classList.add('toca') })
for (const e of ['pointerup', 'pointercancel', 'blur']) addEventListener(e, levantar, true)

/* ---------- Agregar a inicio ---------- */
const esApp = () => navigator.standalone === true || matchMedia('(display-mode: standalone)').matches
let instalador = null, instalando = false
function pintarInstalar () {
  // En PC solo se ofrece si el navegador sabe hacerlo; en celular siempre hay un camino manual.
  const puede = !esApp() && (instalador || esIphone || /Android/.test(navigator.userAgent))
  for (const b of document.querySelectorAll('[data-instalar]')) b.hidden = !puede
  $('instalar').hidden = !puede || guardado('sinInstalar', false)
  $('primero').hidden = !esIphone || esApp()
}
addEventListener('beforeinstallprompt', (e) => { e.preventDefault(); instalador = e; pintarInstalar() })
addEventListener('appinstalled', () => { instalador = null; guardar('sinInstalar', true); for (const b of document.querySelectorAll('[data-instalar]')) b.hidden = true; $('instalar').hidden = true })
for (const b of document.querySelectorAll('[data-instalar]')) b.onclick = async () => {
  if (instalando) return
  if (instalador) {
    const i = instalador; instalador = null; instalando = true
    try { await i.prompt(); await i.userChoice } catch { /* el navegador no quiso mostrarlo: quedan los pasos a mano */ } finally { instalando = false }
    return pintarInstalar()
  }
  $('listaPasos').replaceChildren(...(esIphone
    ? ['Abre esta página en Safari.', 'Toca Compartir (el cuadrado con una flecha hacia arriba). Si no lo ves, toca ••• y ahí aparece.', 'Baja, elige "Agregar a inicio" y confirma.', 'Abre la app desde su ícono y vincúlala ahí con el QR: el iPhone la trata como un equipo aparte.']
    : ['Abre el menú del navegador (⋮ o ☰).', 'Elige "Agregar a la pantalla principal" o "Instalar app".', 'Toca "Instalar" y confirma. Si ya estás vinculado en este navegador, normalmente no tendrás que volver a hacerlo.']).map((t) => el('li', '', t)))
  $('pasos').showModal(); cambio()
}
$('ahoraNo').onclick = () => { guardar('sinInstalar', true); pintarInstalar(); cambio() }
$('entendido').onclick = () => $('pasos').close()
pintarInstalar()
// Deja la página guardada en el equipo: abre aunque no haya internet y muestra los pagos que ya tenía.
navigator.serviceWorker?.register('/ver/sw.js', { scope: '/ver' }).catch(() => {})

setInterval(() => {
  // Si el equipo durmió, ese rato no cuenta como "sin conexión".
  if (sinDesde && Date.now() - tic > 90_000) sinDesde = Date.now()
  tic = Date.now(); revisar(); despierta(); if (audio && !suena() && !document.hidden) audio.resume().catch(() => {}); if (vinculo) document.hidden || $('pagos').hidden ? pintarEstado() : pintar(); if (!$('ajustes').hidden) pintarAjustes()
}, 10_000)
;(async () => {
  const c = guardado('vinculo', null), v = c && await abrirCodigo(c)
  // Al desvincular, el navegador conserva la marca de "estoy en Ajustes": la flecha Volver regresaría ahí.
  if (!v || v.error) { history.replaceState(null, ''); mostrar('vincular'); cargarLector().catch(() => {}); if (v?.error) $('error').textContent = v.error; return }
  vinculo = v; mostrar(pantallaActual()); pintar()
  // Abierta desde su ícono, Android la deja sonar sin tocarla. En los demás casos queda esperando el primer toque.
  if (!esIphone) activar(false)
  despierta(); conectar()
})()
