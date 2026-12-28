// Cấu hình đọc từ biến môi trường lúc build (file .env của Vite hoặc biến trên Vercel)

// 'web' (đủ 15 màn hình), 'mobile' (Android: S1–S9), 'desktop' (Electron: S1–S4 & S10–S15)
export const APP_MODE = import.meta.env.VITE_APP_MODE || 'web';
export const IS_MOBILE_APP = APP_MODE === 'mobile';
export const IS_DESKTOP_APP = APP_MODE === 'desktop';

export const DEMO_SERVER_URL = 'https://smart-locker-api-hy55.onrender.com';

// Nút đăng nhập nhanh bằng 4 tài khoản mẫu. Đặt VITE_SHOW_DEMO_LOGIN=false khi đã đổi mật khẩu tài khoản mẫu
export const SHOW_DEMO_LOGIN = import.meta.env.VITE_SHOW_DEMO_LOGIN !== 'false';
export const DEMO_PASSWORD = 'Locker@123';
