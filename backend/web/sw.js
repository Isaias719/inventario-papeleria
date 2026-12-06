// Service Worker mínimo para habilitar la instalación como Web App (PWA) en Edge/Chrome.
// Todas las peticiones van directo a internet (backend + Supabase).
self.addEventListener("install", () => {
  self.skipWaiting();
});

self.addEventListener("activate", (event) => {
  event.waitUntil(self.clients.claim());
});

self.addEventListener("fetch", (event) => {
  event.respondWith(fetch(event.request));
});
