// Guarda la página para que abra sin internet. Los pagos nunca pasan por aquí.
// El servidor completa la versión y la lista: cada versión guarda su propio juego de archivos y borra el anterior.
const CACHE = 'pagos-__VERSION__'
const LISTA = __LISTA__
self.addEventListener('install', (e) => { self.skipWaiting(); e.waitUntil(caches.open(CACHE).then((c) => c.addAll(LISTA.map((u) => new Request(u, { cache: 'reload' }))))) })
self.addEventListener('activate', (e) => e.waitUntil((async () => {
  for (const k of await caches.keys()) if (k !== CACHE) await caches.delete(k)
  await self.clients.claim()
})()))
self.addEventListener('fetch', (e) => {
  const u = new URL(e.request.url)
  if (e.request.method !== 'GET' || u.origin !== location.origin) return
  if (u.pathname === '/ver') e.respondWith(pagina(e.request))
  else if (LISTA.includes(u.pathname + u.search)) e.respondWith(caches.match(e.request).then((r) => r || fetch(e.request)))
})
/** Siempre la última versión; la guardada solo si no hay internet o el servidor no responde bien. */
async function pagina (pedido) {
  const red = fetch(pedido)
  try {
    const r = await Promise.race([red, new Promise((_, no) => setTimeout(no, 4000))])
    if (r.ok) return r
  } catch { /* sin internet o muy lento */ }
  return (await caches.match('/ver')) || red
}
