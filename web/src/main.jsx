import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import './index.css';
import App from './App.jsx';
import { APP_MODE } from './config';

createRoot(document.getElementById('root')).render(
  <StrictMode>
    <App />
  </StrictMode>
);

// Đăng ký Service Worker cho PWA: chỉ bản web đã build (app Android và Desktop đã có sẵn file trong máy)
if (import.meta.env.PROD && APP_MODE === 'web' && 'serviceWorker' in navigator) {
  window.addEventListener('load', () => {
    navigator.serviceWorker.register('/sw.js').catch(() => {
      // Bỏ qua nếu trình duyệt chặn SW ở môi trường thử nghiệm
    });
  });
}
