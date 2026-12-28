// Service Worker cơ bản để trình duyệt di động (Android/iOS) nhận diện PWA và cài ra màn hình chính.
// Chỉ lưu phần giao diện (HTML, JS, CSS, icon). Dữ liệu đơn hàng và OTP luôn gọi thẳng Backend, không lưu lại.

const CACHE_NAME = 'smart-locker-shell-v2';
const SHELL_ASSETS = ['/', '/logo.png', '/icon-192.png', '/icon-512.png', '/manifest.json'];

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches.open(CACHE_NAME).then((cache) => cache.addAll(SHELL_ASSETS)).catch(() => {})
  );
  self.skipWaiting();
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches
      .keys()
      .then((keys) => Promise.all(keys.filter((k) => k !== CACHE_NAME).map((k) => caches.delete(k))))
      .then(() => self.clients.claim())
  );
});

self.addEventListener('fetch', (event) => {
  const { request } = event;
  const url = new URL(request.url);
  // Bỏ qua yêu cầu tới Backend (khác tên miền hoặc /api/) và mọi thao tác ghi dữ liệu
  if (request.method !== 'GET' || url.origin !== self.location.origin || url.pathname.startsWith('/api/')) {
    return;
  }
  event.respondWith(networkFirst(request));
});

// Ưu tiên bản mới nhất từ mạng; mất mạng thì dùng bản đã lưu để ứng dụng vẫn mở được
async function networkFirst(request) {
  const cache = await caches.open(CACHE_NAME);
  const isPage = request.mode === 'navigate';
  try {
    const response = await fetch(request);
    if (response.ok) await cache.put(isPage ? '/' : request, response.clone());
    return response;
  } catch {
    return (await cache.match(isPage ? '/' : request)) || Response.error();
  }
}
