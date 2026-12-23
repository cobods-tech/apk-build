self.addEventListener("install", event => {
  event.waitUntil((async () => {
    const cache = await caches.open("gl-isolation-cache");
    await cache.put("/gl-sw-installed", new Response("installed"));
    await self.skipWaiting();
  })());
});
self.addEventListener("activate", event => {
  event.waitUntil(self.clients.claim());
});
